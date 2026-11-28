package com.sufyan.mdm

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Environment
import com.sufyan.mdmbridge.NativeBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Result of a nativeProbe call. */
data class ProbeResult(
    val ok: Boolean,
    val finalUrl: String = "",
    val size: Long = -1L,
    val fileName: String = "",
    val webPage: Boolean = false,
    val error: String = ""
)

/**
 * Owns all download orchestration: the record list, native bridge calls,
 * progress polling and persistence. Deliberately UI-free so Phase 3 can move
 * it into a foreground service without rework.
 */
class DownloadManager(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = DownloadStore(appContext)

    private val _records = MutableStateFlow<List<DownloadRecord>>(emptyList())
    val records: StateFlow<List<DownloadRecord>> = _records

    /** Bumped on every start/pause/remove so stale nativeWait results are ignored. */
    private val generations = ConcurrentHashMap<String, Int>()
    private var pollJob: Job? = null

    private val prefs by lazy {
        appContext.getSharedPreferences(SettingsPrefs.NAME, Context.MODE_PRIVATE)
    }

    // ---- Feature Round: queue slots, network hold, speed history, caps ----

    private val slotLock = Any()

    /** localIds currently occupying a simultaneous-download slot. */
    private val liveSlots = ConcurrentHashMap.newKeySet<String>()

    /** localIds that asked to start but are waiting for a free slot (status QUEUED). */
    private val waitingIds = ConcurrentHashMap.newKeySet<String>()

    /** localIds paused by the Wi-Fi-only policy; auto-resumed when unmetered. */
    private val networkHeld = ConcurrentHashMap.newKeySet<String>()

    /** Recent speed samples (bytes/s) per record, for the details graph. */
    private val speedHistory = ConcurrentHashMap<String, ArrayDeque<Long>>()

    /** The global-cap share last applied per HTTP record (absent = own limit rules). */
    private val appliedCaps = ConcurrentHashMap<String, Long>()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = onNetworkChanged()
        override fun onLost(network: Network) = onNetworkChanged()
        override fun onCapabilitiesChanged(
            network: Network,
            caps: NetworkCapabilities
        ) = onNetworkChanged()
    }

    init {
        val loaded = store.load()
        for (r in loaded) {
            // The process that owned these downloads is gone; anything that was
            // active is now effectively paused and can be resumed from disk state.
            if (r.status in DlStatus.ACTIVE) r.status = DlStatus.PAUSED
            r.speed = 0
            r.nativeId = -1
        }
        _records.value = loaded
        persist()
        try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE)
                as ConnectivityManager
            cm.registerDefaultNetworkCallback(networkCallback)
        } catch (e: Exception) {
            // No callback: the Wi-Fi-only gate still reads live capabilities
            // at every start; only the mid-download pause reaction is lost.
        }
    }

    // ------------------------------------------------------------------ paths

    /** App-specific external Downloads dir: a real path, no permission needed. */
    fun downloadDir(): File {
        val dir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(appContext.filesDir, "Downloads")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    // ------------------------------------------------------- queue & policy

    /**
     * The gate every engine start passes through (Feature Round):
     * Wi-Fi-only hold first, then the simultaneous-downloads cap. Returns
     * true when the caller may start the engine now; otherwise the record
     * has been parked (PAUSED = network-held, QUEUED = waiting for a slot)
     * and will be started by [promoteWaiting] / the network watcher.
     */
    private fun passStartGate(record: DownloadRecord): Boolean {
        if (networkBlocked()) {
            networkHeld.add(record.localId)
            if (record.status != DlStatus.PAUSED) {
                record.status = DlStatus.PAUSED
                emit()
                persist()
            }
            return false
        }
        networkHeld.remove(record.localId)
        if (!tryAcquireSlot(record)) {
            waitingIds.add(record.localId)
            record.status = DlStatus.QUEUED
            emit()
            persist()
            return false
        }
        waitingIds.remove(record.localId)
        return true
    }

    private fun tryAcquireSlot(record: DownloadRecord): Boolean {
        val cap = prefs.getInt(SettingsPrefs.KEY_MAX_SIMULTANEOUS, 0)
        synchronized(slotLock) {
            if (record.localId in liveSlots) return true
            if (cap <= 0 || liveSlots.size < cap) {
                liveSlots.add(record.localId)
                return true
            }
            return false
        }
    }

    private fun releaseSlot(record: DownloadRecord) {
        if (liveSlots.remove(record.localId)) {
            appliedCaps.remove(record.localId)
            promoteWaiting()
        }
    }

    /** Start slot-waiting records (oldest first) while slots are free. */
    fun promoteWaiting() {
        val waiting = _records.value
            .filter { it.localId in waitingIds && it.status == DlStatus.QUEUED }
            .sortedBy { it.addedAt }
        for (r in waiting) {
            when (r.kind) {
                DlKind.TORRENT -> startTorrentRecord(r)
                DlKind.VIDEO -> startVideoRecord(r)
                else -> startRecord(r)
            }
        }
    }

    /** Scheduler entry point: resume everything paused/failed and fill the queue. */
    fun startAllWaiting() {
        for (r in _records.value) {
            if (r.status == DlStatus.PAUSED || r.status == DlStatus.FAILED) {
                resume(r)
            }
        }
        promoteWaiting()
    }

    /** Called when the UI returns to the foreground: settings may have changed. */
    fun onAppForeground() {
        refreshNetworkPolicy()
        promoteWaiting()
    }

    // ------------------------------------------------------------- network

    private fun wifiOnlyOn(): Boolean =
        prefs.getBoolean(SettingsPrefs.KEY_WIFI_ONLY, false)

    private fun unmeteredNow(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return true
        val caps = cm.getNetworkCapabilities(network) ?: return true
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun networkBlocked(): Boolean = wifiOnlyOn() && !unmeteredNow()

    private fun onNetworkChanged() {
        if (!wifiOnlyOn()) return
        if (unmeteredNow()) {
            val held = networkHeld.toList()
            networkHeld.clear()
            for (id in held) {
                _records.value.firstOrNull { it.localId == id }
                    ?.takeIf { it.status == DlStatus.PAUSED }
                    ?.let { resume(it) }
            }
        } else {
            for (r in _records.value.filter { it.status in DlStatus.ACTIVE }) {
                pauseInternal(r, byNetwork = true)
            }
        }
    }

    /** Re-apply the Wi-Fi-only policy (e.g. the toggle was just flipped). */
    fun refreshNetworkPolicy() {
        if (!wifiOnlyOn()) {
            // Policy off: anything it held may run again.
            val held = networkHeld.toList()
            networkHeld.clear()
            for (id in held) {
                _records.value.firstOrNull { it.localId == id }
                    ?.takeIf { it.status == DlStatus.PAUSED }
                    ?.let { resume(it) }
            }
            return
        }
        onNetworkChanged()
    }

    // --------------------------------------------------------- global cap

    private fun globalCapBytes(): Long =
        prefs.getLong(SettingsPrefs.KEY_GLOBAL_CAP_KB, 0L) * 1024L

    /**
     * Distribute the Settings "total speed cap" across the running HTTP
     * downloads (each gets an equal share, never above its own limit) and
     * push changes through nativeSetSpeedLimit. Called once a second from
     * the poll loop. Torrents have no per-torrent bridge limit call, so
     * the cap covers HTTP (live) and video (at start) only.
     */
    private fun applyGlobalCap() {
        val cap = globalCapBytes()
        val httpActive = _records.value.filter {
            it.kind == DlKind.HTTP && it.status in DlStatus.ACTIVE && it.nativeId > 0
        }
        if (cap <= 0L) {
            for (r in httpActive) {
                val prev = appliedCaps.remove(r.localId)
                if (prev != null && prev != r.speedLimit) {
                    val id = r.nativeId
                    val own = r.speedLimit
                    scope.launch { NativeBridge.nativeSetSpeedLimit(id, own) }
                }
            }
            return
        }
        if (httpActive.isEmpty()) return
        val share = (cap / httpActive.size).coerceAtLeast(1024L)
        for (r in httpActive) {
            val eff = if (r.speedLimit > 0) minOf(r.speedLimit, share) else share
            if (appliedCaps[r.localId] != eff) {
                appliedCaps[r.localId] = eff
                val id = r.nativeId
                scope.launch { NativeBridge.nativeSetSpeedLimit(id, eff) }
            }
        }
    }

    /** The rate a video download starts under: its own limit vs the global cap. */
    private fun effectiveVideoLimit(record: DownloadRecord): Long {
        val cap = globalCapBytes()
        return when {
            cap > 0 && record.speedLimit > 0 -> minOf(record.speedLimit, cap)
            cap > 0 -> cap
            else -> record.speedLimit
        }
    }

    // ------------------------------------------------------- speed history

    private fun sampleSpeed(record: DownloadRecord) {
        val dq = speedHistory.getOrPut(record.localId) { ArrayDeque() }
        synchronized(dq) {
            dq.addLast(record.speed)
            while (dq.size > MAX_SPEED_SAMPLES) dq.removeFirst()
        }
    }

    /** Recent speed samples (bytes/s, oldest first) for the details graph. */
    fun speedHistoryOf(localId: String): List<Long> =
        speedHistory[localId]?.let { dq -> synchronized(dq) { dq.toList() } }
            ?: emptyList()

    // ---------------------------------------------------------- auto-retry

    /**
     * Schedule an automatic retry of a freshly failed download (Settings
     * toggle): backoff 30 s, 1 min, 2 min, 4 min, 8 min, at most
     * [MAX_AUTO_RETRIES] times. The retry fires only if the record is
     * still failed with the same attempt count (a manual resume or remove
     * in between cancels it silently).
     */
    private fun maybeScheduleRetry(record: DownloadRecord) {
        if (!prefs.getBoolean(SettingsPrefs.KEY_AUTO_RETRY, false)) return
        if (record.retryCount >= MAX_AUTO_RETRIES) return
        record.retryCount += 1
        persist()
        val attempt = record.retryCount
        val delayMs = minOf(30_000L * (1L shl (attempt - 1)), 480_000L)
        scope.launch {
            delay(delayMs)
            val cur = _records.value.firstOrNull { it.localId == record.localId }
                ?: return@launch
            if (cur.status == DlStatus.FAILED && cur.retryCount == attempt) {
                resume(cur, resetRetry = false)
            }
        }
    }

    // ------------------------------------------------------------------ probe

    /** Blocking network probe — runs on Dispatchers.IO. */
    suspend fun probe(url: String, headersJson: String = ""): ProbeResult =
        withContext(Dispatchers.IO) {
            try {
                val json = JSONObject(NativeBridge.nativeProbe(url, headersJson))
                if (json.optBoolean("ok")) {
                    ProbeResult(
                        ok = true,
                        finalUrl = json.optString("finalUrl", url),
                        size = if (json.isNull("size")) -1L else json.optLong("size", -1L),
                        fileName = json.optString("fileName", ""),
                        webPage = json.optBoolean("webPage", false)
                    )
                } else {
                    ProbeResult(ok = false, error = json.optString("error", "Probe failed"))
                }
            } catch (e: Exception) {
                ProbeResult(ok = false, error = e.message ?: "Probe failed")
            }
        }

    // ------------------------------------------------------------------ add

    fun addDownload(
        url: String,
        requestedName: String,
        headersJson: String = "",
        speedLimit: Long = 0L,
        probedSize: Long = -1L,
        connections: Int = 0,
        startPaused: Boolean = false,
        autoExtract: Boolean = false,
        sourceUrl: String = ""
    ) {
        val name = sanitizeFileName(requestedName.ifBlank { fileNameFromUrl(url) })
        val dest = uniqueDestFile(name)
        val record = DownloadRecord(
            localId = UUID.randomUUID().toString(),
            url = url,
            headersJson = headersJson,
            destPath = dest.absolutePath,
            fileName = dest.name,
            status = DlStatus.QUEUED,
            size = probedSize,
            speedLimit = speedLimit,
            connections = connections,
            autoExtract = autoExtract,
            sourceUrl = sourceUrl
        )
        _records.value = _records.value + record
        persist()
        if (startPaused) {
            record.status = DlStatus.PAUSED
            emit()
            persist()
        } else {
            startRecord(record)
        }
    }

    /**
     * Add a torrent from [source]: a magnet link, or the path of a .torrent
     * file inside app storage (see [importTorrentFile]). The record's [url]
     * keeps the source so the torrent can be re-registered after a restart;
     * its real name/folder arrive with the first snapshot.
     */
    fun addTorrent(source: String, displayName: String, startPaused: Boolean = false) {
        val record = DownloadRecord(
            localId = UUID.randomUUID().toString(),
            url = source,
            destPath = downloadDir().absolutePath,
            fileName = displayName.ifBlank {
                if (source.startsWith("magnet:", ignoreCase = true)) {
                    magnetDisplayName(source)
                } else {
                    File(source).name
                }
            },
            status = DlStatus.QUEUED,
            kind = DlKind.TORRENT
        )
        _records.value = _records.value + record
        persist()
        if (startPaused) {
            record.status = DlStatus.PAUSED
            emit()
            persist()
        } else {
            startTorrentRecord(record)
        }
    }

    /**
     * Add a video download from a video page [url] (YouTube etc.). yt-dlp
     * runs it (see [startVideoRecord]); [quality] is the Settings cap chosen
     * at add time and [speedLimit] the Settings default limit, applied via
     * yt-dlp's --limit-rate. The record's destPath is its private working
     * folder until completion replaces it with the finished file's path.
     */
    fun addVideo(
        url: String,
        quality: String,
        speedLimit: Long = 0L,
        formatId: String = "",
        audioOnly: Boolean = false,
        audioFormat: String = "",
        startPaused: Boolean = false
    ) {
        val localId = UUID.randomUUID().toString()
        val record = DownloadRecord(
            localId = localId,
            url = url,
            destPath = File(downloadDir(), "video-$localId").absolutePath,
            fileName = if (audioOnly) "Audio download" else "Video download",
            status = DlStatus.QUEUED,
            speedLimit = speedLimit,
            kind = DlKind.VIDEO,
            quality = quality,
            formatId = formatId,
            audioOnly = audioOnly,
            audioFormat = audioFormat
        )
        _records.value = _records.value + record
        persist()
        if (startPaused) {
            record.status = DlStatus.PAUSED
            emit()
            persist()
        } else {
            startVideoRecord(record)
        }
    }

    /** A video record's working folder — deterministic from its localId. */
    private fun videoFolder(record: DownloadRecord): File =
        File(downloadDir(), "video-${record.localId}")

    /**
     * Copy a SAF-picked .torrent file into app storage (filesDir/torrents) —
     * the bridge needs a real filesystem path, and the copy must outlive the
     * picker grant so the torrent can be re-added after a restart.
     * Returns (path, display name), or null if the copy failed.
     */
    fun importTorrentFile(uri: android.net.Uri): Pair<String, String>? {
        val resolver = appContext.contentResolver
        var displayName = "download.torrent"
        try {
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    cursor.getString(idx)?.let { displayName = it }
                }
            }
        } catch (e: Exception) {
            // fall back to the generic name
        }
        val dir = File(appContext.filesDir, "torrents")
        if (!dir.exists()) dir.mkdirs()
        val dest = uniqueFileIn(dir, sanitizeFileName(displayName))
        return try {
            resolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { input.copyTo(it) }
            } ?: return null
            dest.absolutePath to dest.name
        } catch (e: Exception) {
            null
        }
    }

    // ------------------------------------------------------------------ control

    /**
     * Pause. HTTP: nativeCancel — connections close, resume state stays on
     * disk. Torrent: nativeTorrentCancel — mdm-torrent's real pause; the
     * torrent stays in the session with its data. Video: the yt-dlp process
     * is killed; partial files stay in the working folder and a later
     * resume re-runs yt-dlp into the same folder to continue them.
     */
    fun pause(record: DownloadRecord) = pauseInternal(record, byNetwork = false)

    internal fun pauseInternal(record: DownloadRecord, byNetwork: Boolean) {
        if (byNetwork) {
            networkHeld.add(record.localId)
        } else {
            networkHeld.remove(record.localId)
        }
        waitingIds.remove(record.localId)
        bumpGeneration(record.localId)
        record.status = DlStatus.PAUSED
        record.speed = 0
        record.upSpeed = 0
        record.activeConnections = -1
        emit()
        persist()
        releaseSlot(record)
        if (record.kind == DlKind.VIDEO) {
            scope.launch { VideoEngine.destroy(record.localId) }
            return
        }
        val id = record.nativeId
        if (id > 0) {
            scope.launch {
                if (record.kind == DlKind.TORRENT) {
                    NativeBridge.nativeTorrentCancel(id)
                } else {
                    NativeBridge.nativeCancel(id)
                }
            }
        }
    }

    /**
     * Resume. HTTP goes via nativeStart: it is idempotent per destination
     * and continues from the on-disk resume state (also the correct path
     * after an app restart, when the old native id no longer exists).
     * Torrents resume in the session when their id is still registered,
     * and otherwise re-register through startTorrentRecord (the session
     * itself persisted the torrent, so nothing starts over).
     */
    fun resume(record: DownloadRecord, resetRetry: Boolean = true) {
        if (record.status == DlStatus.COMPLETED) return
        record.error = null
        if (resetRetry) record.retryCount = 0
        record.completedAt = 0
        record.status = DlStatus.QUEUED
        emit()
        persist()
        if (record.kind == DlKind.TORRENT) {
            val id = record.nativeId
            if (id > 0) {
                // The in-session resume bypasses startTorrentRecord, so it
                // passes the same start gate here.
                if (!passStartGate(record)) return
                val gen = bumpGeneration(record.localId)
                scope.launch {
                    val ok = try {
                        NativeBridge.nativeTorrentResume(id)
                    } catch (e: Exception) {
                        false
                    }
                    if (!isCurrent(record, gen)) return@launch
                    if (ok) {
                        record.status = DlStatus.DOWNLOADING
                        emit()
                        persist()
                        ensurePolling()
                    } else {
                        // The bridge lost the id (e.g. its registry was
                        // reset): fall back to a full re-register.
                        startTorrentRecord(record)
                    }
                }
            } else {
                startTorrentRecord(record)
            }
        } else if (record.kind == DlKind.VIDEO) {
            // Re-run yt-dlp into the same working folder; partial files
            // from the paused run are continued where yt-dlp supports it.
            startVideoRecord(record)
        } else {
            startRecord(record)
        }
    }

    fun remove(record: DownloadRecord) {
        bumpGeneration(record.localId)
        waitingIds.remove(record.localId)
        networkHeld.remove(record.localId)
        speedHistory.remove(record.localId)
        val id = record.nativeId
        _records.value = _records.value.filterNot { it.localId == record.localId }
        persist()
        releaseSlot(record)
        scope.launch {
            if (record.kind == DlKind.VIDEO) {
                // Kill yt-dlp if it is running and delete the whole
                // working folder — partials and the finished file alike
                // (the finished file lives inside it).
                VideoEngine.destroy(record.localId)
                try {
                    videoFolder(record).deleteRecursively()
                } catch (e: Exception) {
                    // best effort
                }
            } else if (record.kind == DlKind.TORRENT) {
                // Pause it in the session and forget the record. The
                // torrent's downloaded data is NOT deleted: mdm-torrent
                // keeps it in the session's care, and deleting a folder of
                // partially-shared data from under it would corrupt the
                // session's bookkeeping.
                if (id > 0) NativeBridge.nativeTorrentCancel(id)
            } else {
                if (id > 0) NativeBridge.nativeCancel(id)
                deleteDownloadFiles(record.destPath)
            }
        }
    }

    /** True if any record still needs bytes (paused or active). */
    fun hasUnfinished(): Boolean =
        _records.value.any { it.status == DlStatus.PAUSED || it.status in DlStatus.ACTIVE }

    /** Resume every paused record (used by the boot auto-resume setting). */
    fun resumeUnfinished() {
        for (record in _records.value.filter { it.status == DlStatus.PAUSED }) {
            resume(record)
        }
    }

    /**
     * Point a paused/failed download at a fresh link (comparison item J4 —
     * file-host links expire constantly). The destination stays the same,
     * so an HTTP download keeps its on-disk resume state: the engine
     * verifies the new link serves the same file (ETag/date/size) before
     * continuing, and refuses rather than mixing two files. A video
     * download simply re-runs yt-dlp with the new address.
     */
    fun updateLink(record: DownloadRecord, newUrl: String) {
        val url = newUrl.trim()
        if (url.isEmpty() || url == record.url) return
        if (record.status in DlStatus.ACTIVE) pause(record)
        record.url = url
        record.error = null
        record.retryCount = 0
        record.completedAt = 0
        record.status = DlStatus.PAUSED
        emit()
        persist()
    }

    /** Re-emit + persist after an out-of-band record change (extraction, …). */
    fun touch(record: DownloadRecord) {
        emit()
        persist()
    }

    /** Extract a completed archive now; records where it landed on success. */
    suspend fun extractArchive(record: DownloadRecord): ArchiveExtractor.Result =
        withContext(Dispatchers.IO) {
            val result = ArchiveExtractor.extract(File(record.destPath))
            if (result.ok && result.outDir != null) {
                record.extractedTo = result.outDir.absolutePath
                touch(record)
            }
            result
        }

    fun setSpeedLimit(record: DownloadRecord, bytesPerSec: Long) {
        // The bridge exposes no per-torrent limit call in this phase; the UI
        // hides the action for torrents.
        if (record.kind == DlKind.TORRENT) return
        if (record.kind == DlKind.VIDEO) {
            // yt-dlp has no live rate knob: the stored value is passed as
            // --limit-rate on the next start/resume.
            record.speedLimit = bytesPerSec
            emit()
            persist()
            return
        }
        record.speedLimit = bytesPerSec
        emit()
        persist()
        val id = record.nativeId
        if (id > 0 && record.status in DlStatus.ACTIVE) {
            scope.launch { NativeBridge.nativeSetSpeedLimit(id, bytesPerSec) }
        }
    }

    // ------------------------------------------------------------------ internals

    private fun startRecord(record: DownloadRecord) {
        if (!passStartGate(record)) return
        val gen = bumpGeneration(record.localId)
        scope.launch {
            val id = try {
                NativeBridge.nativeStartWithOptions(
                    record.url,
                    record.destPath,
                    record.headersJson,
                    record.connections,
                    record.speedLimit
                )
            } catch (e: Exception) {
                -1L
            }
            if (id <= 0L) {
                releaseSlot(record)
                if (isCurrent(record, gen)) {
                    record.status = DlStatus.FAILED
                    record.error = lastErrorSafe()
                    record.speed = 0
                    emit()
                    persist()
                    maybeScheduleRetry(record)
                }
                return@launch
            }
            record.nativeId = id
            if (record.speedLimit > 0) {
                NativeBridge.nativeSetSpeedLimit(id, record.speedLimit)
            }
            if (isCurrent(record, gen) && record.status in DlStatus.ACTIVE) {
                record.status = DlStatus.DOWNLOADING
                emit()
                persist()
            }
            ensurePolling()
            awaitOutcome(record, gen, id)
        }
    }

    /**
     * Register (or re-register) a torrent with the bridge and start it.
     * nativeTorrentStart BLOCKS — for a magnet it waits for swarm metadata
     * (up to ~2 min) — so the record sits in PROBING meanwhile; everything
     * here runs on Dispatchers.IO. There is no nativeWait for torrents:
     * completion is observed through snapshot polling instead.
     */
    private fun startTorrentRecord(record: DownloadRecord) {
        if (!passStartGate(record)) return
        val gen = bumpGeneration(record.localId)
        if (record.status in DlStatus.ACTIVE) {
            record.status = DlStatus.PROBING
            emit()
        }
        scope.launch {
            val id = try {
                NativeBridge.nativeTorrentStart(record.url, downloadDir().absolutePath)
            } catch (e: Exception) {
                -1L
            }
            if (!isCurrent(record, gen)) {
                // Paused or removed while the start was blocked on swarm
                // metadata: honor it — pause what was just started.
                if (id > 0L) {
                    try {
                        NativeBridge.nativeTorrentCancel(id)
                    } catch (e: Exception) {
                        // best effort
                    }
                }
                return@launch
            }
            if (id <= 0L) {
                record.status = DlStatus.FAILED
                record.error = lastErrorSafe()
                record.speed = 0
                emit()
                persist()
                releaseSlot(record)
                maybeScheduleRetry(record)
                return@launch
            }
            record.nativeId = id
            if (record.status in DlStatus.ACTIVE) {
                record.status = DlStatus.DOWNLOADING
                emit()
                persist()
            }
            ensurePolling()
        }
    }

    /**
     * Run (or re-run) a video download through yt-dlp. VideoEngine.download
     * blocks for the whole transfer, so this lives on Dispatchers.IO like
     * the other engines; its progress callback feeds the record directly
     * (there is no snapshot polling for video — nativeId stays -1, so the
     * poll loop skips these records). Completion swaps destPath from the
     * working folder to the finished file, which is what makes the normal
     * Export action and completion notification work unchanged.
     */
    private fun startVideoRecord(record: DownloadRecord) {
        if (!passStartGate(record)) return
        val gen = bumpGeneration(record.localId)
        val folder = videoFolder(record)
        if (record.status in DlStatus.ACTIVE) {
            record.status = DlStatus.DOWNLOADING
            emit()
            persist()
        }
        scope.launch {
            var lastEmitMs = 0L
            var lastBytes = 0L
            var lastSpeedMs = System.currentTimeMillis()
            val outcome = VideoEngine.download(
                processId = record.localId,
                url = record.url,
                folder = folder,
                quality = record.quality.ifBlank { "720" },
                speedLimit = effectiveVideoLimit(record),
                formatId = record.formatId,
                audioOnly = record.audioOnly,
                audioFormat = record.audioFormat
            ) { progress ->
                if (isCurrent(record, gen) && record.status in DlStatus.ACTIVE) {
                    val now = System.currentTimeMillis()
                    // Speed from folder-byte deltas, refreshed ~1×/second.
                    if (now - lastSpeedMs >= 1000) {
                        val dtSec = (now - lastSpeedMs) / 1000.0
                        if (dtSec > 0) {
                            record.speed =
                                ((progress.downloadedBytes - lastBytes) / dtSec)
                                    .toLong().coerceAtLeast(0)
                        }
                        lastBytes = progress.downloadedBytes
                        lastSpeedMs = now
                        sampleSpeed(record)
                    }
                    record.downloaded = progress.downloadedBytes
                    if (progress.totalBytes > 0) record.size = progress.totalBytes
                    progress.fileName?.let {
                        if (it.isNotBlank()) record.fileName = it
                    }
                    if (now - lastEmitMs >= 700) {
                        lastEmitMs = now
                        emit()
                    }
                }
            }
            if (!isCurrent(record, gen)) return@launch
            // A pause during the run already set the visible state; the
            // killed process's failure outcome belongs to that pause.
            if (record.status == DlStatus.PAUSED) return@launch
            if (outcome.ok) {
                val finalFile = VideoEngine.findFinalFile(folder)
                val wantedExtensions = if (record.audioOnly) {
                    LinkRouting.AUDIO_FILE_EXTENSIONS
                } else {
                    LinkRouting.VIDEO_FILE_EXTENSIONS
                }
                if (finalFile == null) {
                    record.status = DlStatus.FAILED
                    record.error = "yt-dlp finished but no output file was found"
                } else if (
                    LinkRouting.extensionOf(finalFile.name) in wantedExtensions
                ) {
                    record.destPath = finalFile.absolutePath
                    record.fileName = finalFile.name
                    record.size = finalFile.length()
                    record.downloaded = finalFile.length()
                    record.status = DlStatus.COMPLETED
                    record.completedAt = System.currentTimeMillis()
                    record.error = null
                } else if (record.audioOnly) {
                    val ext = LinkRouting.extensionOf(finalFile.name)
                    record.status = DlStatus.FAILED
                    record.error =
                        "yt-dlp finished, but the result (.$ext) is not an audio file."
                } else {
                    // Fix Round 1: yt-dlp "succeeded" but produced no video
                    // (an audio-only page, a thumbnail, …). That is a
                    // failure with a clear reason, never a Completed video.
                    val ext = LinkRouting.extensionOf(finalFile.name)
                    record.status = DlStatus.FAILED
                    record.error = when {
                        ext in LinkRouting.IMAGE_FILE_EXTENSIONS ->
                            "Only an image/thumbnail was downloaded — no video found on that page."
                        ext in LinkRouting.AUDIO_FILE_EXTENSIONS ->
                            "Only audio was found on that page — there is no video stream to download."
                        else ->
                            "yt-dlp finished, but the result (.$ext) is not a video file."
                    }
                }
            } else {
                record.status = DlStatus.FAILED
                record.error = outcome.error.ifBlank { "Video download failed" }
            }
            record.speed = 0
            emit()
            persist()
            releaseSlot(record)
            if (record.status == DlStatus.FAILED) maybeScheduleRetry(record)
        }
    }

    /**
     * True when a finished HTTP download is really a web page: the pasted
     * URL was not a direct file link, yet the bytes on disk are HTML.
     */
    private fun isWebPageResult(record: DownloadRecord): Boolean =
        !LinkRouting.hasDirectFileExtension(record.url) &&
            LinkRouting.isWebPageFile(File(record.destPath))

    /** nativeWait blocks for the whole download — always on Dispatchers.IO. */
    private suspend fun awaitOutcome(record: DownloadRecord, gen: Int, id: Long) {
        val outcomeJson = try {
            NativeBridge.nativeWait(id)
        } catch (e: Exception) {
            """{"ok":false,"status":"error","error":"wait failed: ${e.message}"}"""
        }
        if (!isCurrent(record, gen)) return
        // If the user paused meanwhile, the outcome belongs to the pause, not a failure.
        if (record.status == DlStatus.PAUSED) return
        var permanentFailure = false
        try {
            val json = JSONObject(outcomeJson)
            if (json.optBoolean("ok") && json.optString("status") == "done") {
                if (isWebPageResult(record)) {
                    // Safety net behind the add-time routing (Fix Round 1):
                    // the "file" is a web page. Fail it loudly and remove
                    // the junk instead of presenting a saved web page as a
                    // completed download.
                    record.status = DlStatus.FAILED
                    record.error = "This link downloaded a web page, not a file. " +
                        "Video pages are downloaded as videos automatically — " +
                        "paste the link again and it will be routed to the video engine."
                    record.downloaded = 0
                    permanentFailure = true
                    deleteDownloadFiles(record.destPath)
                } else {
                    record.status = DlStatus.COMPLETED
                    record.completedAt = System.currentTimeMillis()
                    val sz = if (json.isNull("size")) -1L else json.optLong("size", -1L)
                    if (sz >= 0) {
                        record.size = sz
                        record.downloaded = sz
                    }
                    record.error = null
                }
            } else {
                record.status = DlStatus.FAILED
                record.error = json.optString("error", "Download failed")
            }
        } catch (e: Exception) {
            record.status = DlStatus.FAILED
            record.error = "Unparseable outcome"
        }
        record.speed = 0
        emit()
        persist()
        releaseSlot(record)
        if (record.status == DlStatus.FAILED && !permanentFailure) {
            maybeScheduleRetry(record)
        }
    }

    private fun ensurePolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (true) {
                val active = _records.value.filter {
                    it.status in DlStatus.ACTIVE && it.nativeId > 0
                }
                if (active.isEmpty()) break
                var changed = false
                for (rec in active) {
                    if (pollSnapshot(rec)) changed = true
                    if (rec.status in DlStatus.ACTIVE) sampleSpeed(rec)
                }
                applyGlobalCap()
                if (changed) emit()
                delay(1000)
            }
        }
    }

    /** Returns true if the snapshot changed anything worth re-rendering. */
    private fun pollSnapshot(record: DownloadRecord): Boolean {
        if (record.kind == DlKind.TORRENT) return pollTorrentSnapshot(record)
        val raw = try {
            NativeBridge.nativeSnapshot(record.nativeId)
        } catch (e: Exception) {
            return false
        }
        val json = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return false
        }
        if (!json.optBoolean("ok")) return false
        // Never override a state the user just chose (e.g. paused) with a stale snapshot.
        if (record.status !in DlStatus.ACTIVE) return false

        var changed = false
        val newDownloaded = json.optLong("downloaded", record.downloaded)
        if (newDownloaded != record.downloaded) {
            record.downloaded = newDownloaded
            changed = true
        }
        if (!json.isNull("size")) {
            val newSize = json.optLong("size", -1L)
            if (newSize != record.size) {
                record.size = newSize
                changed = true
            }
        }
        val newSpeed = json.optLong("speed", 0L)
        if (newSpeed != record.speed) {
            record.speed = newSpeed
            changed = true
        }
        // Live connection count + the cap the bridge reports (Fix Round 1:
        // the item now shows how many connections are actually at work).
        val conns = json.optJSONArray("connections")
        if (conns != null && conns.length() != record.activeConnections) {
            record.activeConnections = conns.length()
            changed = true
        }
        if (!json.isNull("maxConnections")) {
            val cap = json.optInt("maxConnections", 0)
            if (cap != record.maxConnections) {
                record.maxConnections = cap
                changed = true
            }
        }
        val mapped = when (json.optString("state")) {
            "probing" -> DlStatus.PROBING
            "downloading", "verifying", "merging", "completing" -> DlStatus.DOWNLOADING
            "done" -> DlStatus.COMPLETED
            "failed" -> DlStatus.FAILED
            "cancelled" -> DlStatus.PAUSED
            else -> record.status // "stopping" and anything unknown: keep current
        }
        if (mapped != record.status) {
            record.status = mapped
            if (mapped == DlStatus.FAILED) {
                record.error = json.optString("error", "").ifEmpty { record.error }
            }
            if (mapped == DlStatus.COMPLETED && record.completedAt == 0L) {
                record.completedAt = System.currentTimeMillis()
            }
            if (mapped in listOf(DlStatus.COMPLETED, DlStatus.FAILED, DlStatus.PAUSED)) {
                record.speed = 0
                record.activeConnections = -1
                persist()
                releaseSlot(record)
                if (mapped == DlStatus.FAILED) maybeScheduleRetry(record)
            }
            changed = true
        }
        return changed
    }

    /** Torrent twin of [pollSnapshot]: reads nativeTorrentSnapshot. */
    private fun pollTorrentSnapshot(record: DownloadRecord): Boolean {
        val raw = try {
            NativeBridge.nativeTorrentSnapshot(record.nativeId)
        } catch (e: Exception) {
            return false
        }
        val json = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return false
        }
        if (!json.optBoolean("ok")) return false
        if (record.status !in DlStatus.ACTIVE) return false

        var changed = false
        fun <T> setIf(new: T, old: T, apply: (T) -> Unit): Boolean {
            return if (new != old) {
                apply(new)
                true
            } else {
                false
            }
        }
        // The torrent's real name and folder arrive with the metadata.
        val name = json.optString("name", "")
        if (name.isNotBlank()) {
            changed = setIf(name, record.fileName) { record.fileName = it } || changed
        }
        val folder = json.optString("file", "")
        if (folder.isNotBlank()) {
            changed = setIf(folder, record.destPath) { record.destPath = it } || changed
        }
        changed = setIf(json.optLong("downloaded", record.downloaded), record.downloaded) {
            record.downloaded = it
        } || changed
        if (!json.isNull("size")) {
            val newSize = json.optLong("size", -1L)
            if (newSize > 0) {
                changed = setIf(newSize, record.size) { record.size = it } || changed
            }
        }
        changed = setIf(json.optLong("speed", 0L), record.speed) { record.speed = it } || changed
        changed = setIf(json.optLong("upSpeed", 0L), record.upSpeed) { record.upSpeed = it } ||
            changed
        changed = setIf(json.optLong("uploaded", 0L), record.uploaded) { record.uploaded = it } ||
            changed
        changed = setIf(json.optInt("peersLive", -1), record.peersLive) { record.peersLive = it } ||
            changed
        changed = setIf(json.optInt("peersSeen", -1), record.peersSeen) { record.peersSeen = it } ||
            changed

        val mapped = when (json.optString("state")) {
            "checking" -> DlStatus.PROBING
            "downloading" -> DlStatus.DOWNLOADING
            "done" -> DlStatus.COMPLETED
            "failed" -> DlStatus.FAILED
            "paused" -> DlStatus.PAUSED
            else -> record.status
        }
        if (mapped != record.status) {
            record.status = mapped
            if (mapped == DlStatus.FAILED) {
                record.error = if (json.isNull("error")) {
                    record.error
                } else {
                    json.optString("error", "").ifEmpty { record.error }
                }
            }
            if (mapped == DlStatus.COMPLETED && record.completedAt == 0L) {
                record.completedAt = System.currentTimeMillis()
            }
            if (mapped in listOf(DlStatus.COMPLETED, DlStatus.FAILED, DlStatus.PAUSED)) {
                record.speed = 0
                record.upSpeed = 0
                persist()
                releaseSlot(record)
                if (mapped == DlStatus.FAILED) maybeScheduleRetry(record)
            }
            changed = true
        }
        return changed
    }

    private fun deleteDownloadFiles(destPath: String) {
        val candidates = listOf(
            destPath,
            "$destPath.mdm.part",
            "$destPath.mdm.json",
            "$destPath.mdmbridge.json"
        )
        for (p in candidates) {
            try {
                File(p).delete()
            } catch (e: Exception) {
                // best effort
            }
        }
    }

    private fun uniqueFileIn(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            candidate = File(dir, "$base ($i)$ext")
            if (!candidate.exists()) return candidate
            i++
        }
    }

    /** A magnet's dn= display name, decoded; a placeholder when it has none. */
    private fun magnetDisplayName(magnet: String): String {
        val dn = magnet.substringAfter("dn=", "")
            .substringBefore('&')
        if (dn.isNotBlank()) {
            try {
                return URLDecoder.decode(dn, "UTF-8")
            } catch (e: Exception) {
                // keep the placeholder below
            }
        }
        return "Magnet download"
    }

    private fun uniqueDestFile(name: String): File {
        val dir = downloadDir()
        val used = _records.value.map { it.destPath }.toSet()
        var candidate = File(dir, name)
        if (!candidate.exists() && candidate.absolutePath !in used) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            candidate = File(dir, "$base ($i)$ext")
            if (!candidate.exists() && candidate.absolutePath !in used) return candidate
            i++
        }
    }

    private fun bumpGeneration(localId: String): Int {
        val next = (generations[localId] ?: 0) + 1
        generations[localId] = next
        return next
    }

    private fun isCurrent(record: DownloadRecord, gen: Int): Boolean =
        generations[record.localId] == gen &&
            _records.value.any { it.localId == record.localId }

    private fun lastErrorSafe(): String = try {
        NativeBridge.nativeLastError().ifBlank { "Unknown error" }
    } catch (e: Exception) {
        "Unknown error"
    }

    private fun emit() {
        _records.value = _records.value.toList()
    }

    private fun persist() {
        store.save(_records.value)
    }

    companion object {
        private const val MAX_SPEED_SAMPLES = 90
        private const val MAX_AUTO_RETRIES = 5

        fun sanitizeFileName(raw: String): String {
            var name = raw.trim().substringAfterLast('/').substringAfterLast('\\')
            name = name.substringBefore('?').substringBefore('#')
            name = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            if (name.isBlank() || name == "." || name == "..") name = "download.bin"
            return name
        }

        fun fileNameFromUrl(url: String): String {
            val raw = url.substringBefore('?').substringBefore('#')
                .trimEnd('/').substringAfterLast('/')
            val decoded = try {
                URLDecoder.decode(raw, "UTF-8")
            } catch (e: Exception) {
                raw
            }
            return sanitizeFileName(decoded)
        }
    }
}
