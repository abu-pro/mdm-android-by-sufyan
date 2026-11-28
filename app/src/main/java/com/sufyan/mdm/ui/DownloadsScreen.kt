package com.sufyan.mdm.ui

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sufyan.mdm.BatteryOptimization
import com.sufyan.mdm.DlKind
import com.sufyan.mdm.DlStatus
import com.sufyan.mdm.DownloadManager
import com.sufyan.mdm.DownloadRecord
import com.sufyan.mdm.DownloadService
import com.sufyan.mdm.Exporter
import com.sufyan.mdm.LinkRoute
import com.sufyan.mdm.LinkRouting
import com.sufyan.mdm.ProbeResult
import com.sufyan.mdm.SettingsPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DownloadsScreen(manager: DownloadManager) {
    val records by manager.records.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember {
        context.getSharedPreferences(SettingsPrefs.NAME, Context.MODE_PRIVATE)
    }
    var showAdd by remember { mutableStateOf(false) }
    var limitTarget by remember { mutableStateOf<DownloadRecord?>(null) }
    var showBatteryNudge by remember { mutableStateOf(false) }

    // After any add (link or torrent): the foreground service owns the
    // download from here on, and the one-time battery nudge may apply.
    fun afterAdd() {
        DownloadService.start(context)
        if (!BatteryOptimization.isIgnoring(context) &&
            !prefs.getBoolean(SettingsPrefs.KEY_BATTERY_NUDGE_SHOWN, false)
        ) {
            showBatteryNudge = true
        }
    }

    // SAF picker for .torrent files: the chosen file is copied into app
    // storage first (the bridge needs a real path), then added.
    val torrentFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val imported = withContext(Dispatchers.IO) { manager.importTorrentFile(uri) }
                if (imported != null) {
                    manager.addTorrent(imported.first, imported.second)
                    afterAdd()
                } else {
                    Toast.makeText(
                        context,
                        "Could not read that .torrent file",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(onClick = { showAdd = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Add download")
            }
        }
    ) { padding ->
        if (records.isEmpty()) {
            Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "No downloads yet.\nTap + to add a link, magnet, .torrent file or video.",
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            val active = records.filter { it.status in DlStatus.ACTIVE }
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (active.isNotEmpty()) {
                    AggregateSpeedStrip(active)
                }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(records, key = { it.localId }) { record ->
                        DownloadItem(
                            record = record,
                            manager = manager,
                            onSpeedLimit = { limitTarget = record },
                            onExport = {
                                scope.launch {
                                    val result = Exporter.exportToPublicDownloads(context, record)
                                    Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showAdd) {
        AddDownloadDialog(
            onDismiss = { showAdd = false },
            onProbe = { url -> manager.probe(url) },
            initialConnections = prefs.getInt(SettingsPrefs.KEY_DEFAULT_CONNECTIONS, 0),
            onStart = { url, name, probedSize, connections ->
                val defaultKb = prefs.getLong(SettingsPrefs.KEY_DEFAULT_LIMIT_KB, 0L)
                manager.addDownload(
                    url = url,
                    requestedName = name,
                    speedLimit = defaultKb * 1024L,
                    probedSize = probedSize,
                    connections = connections
                )
                showAdd = false
                afterAdd()
            },
            onStartMagnet = { magnet ->
                manager.addTorrent(magnet, "")
                showAdd = false
                afterAdd()
            },
            onStartVideo = { videoUrl ->
                val defaultKb = prefs.getLong(SettingsPrefs.KEY_DEFAULT_LIMIT_KB, 0L)
                val quality = prefs.getString(SettingsPrefs.KEY_VIDEO_QUALITY, "720") ?: "720"
                manager.addVideo(
                    url = videoUrl,
                    quality = quality,
                    speedLimit = defaultKb * 1024L
                )
                showAdd = false
                afterAdd()
            },
            onPickTorrentFile = {
                showAdd = false
                torrentFileLauncher.launch(arrayOf("application/x-bittorrent", "*/*"))
            }
        )
    }

    if (showBatteryNudge) {
        AlertDialog(
            onDismissRequest = {
                prefs.edit().putBoolean(SettingsPrefs.KEY_BATTERY_NUDGE_SHOWN, true).apply()
                showBatteryNudge = false
            },
            title = { Text("Battery optimization is on") },
            text = {
                Text(
                    "Android may stop downloads when the app is in the background. " +
                        "Allow unrestricted battery use so downloads keep running?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        prefs.edit()
                            .putBoolean(SettingsPrefs.KEY_BATTERY_NUDGE_SHOWN, true)
                            .apply()
                        showBatteryNudge = false
                        context.startActivity(BatteryOptimization.requestIntent(context))
                    }
                ) { Text("Allow") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        prefs.edit()
                            .putBoolean(SettingsPrefs.KEY_BATTERY_NUDGE_SHOWN, true)
                            .apply()
                        showBatteryNudge = false
                    }
                ) { Text("Not now") }
            }
        )
    }

    limitTarget?.let { record ->
        SpeedLimitDialog(
            record = record,
            onDismiss = { limitTarget = null },
            onApply = { kb ->
                manager.setSpeedLimit(record, kb * 1024L)
                limitTarget = null
            }
        )
    }
}

/**
 * Aggregate speed meter pinned above the list while anything is active
 * (Fix Round 1): total current speed across all active downloads, the
 * active count, and an overall percent when every size is known — the
 * same figures the foreground-service notification shows.
 */
@Composable
private fun AggregateSpeedStrip(active: List<DownloadRecord>) {
    val totalSpeed = active.sumOf { it.speed }
    val percent = if (active.all { it.size > 0 }) {
        val totalSize = active.sumOf { it.size }
        if (totalSize > 0) {
            (active.sumOf { it.downloaded } * 100 / totalSize).toInt()
        } else {
            null
        }
    } else {
        null
    }
    Card(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Filled.Speed,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Total speed",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    formatSpeed(totalSpeed),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                buildString {
                    append("${active.size} active")
                    if (percent != null) append(" • $percent%")
                },
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun DownloadItem(
    record: DownloadRecord,
    manager: DownloadManager,
    onSpeedLimit: () -> Unit,
    onExport: () -> Unit
) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    record.fileName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (record.kind == DlKind.TORRENT) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "TORRENT",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (record.kind == DlKind.VIDEO) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "VIDEO",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(Modifier.height(8.dp))

            // Live speed meter: big and first, while bytes are moving.
            if (record.status == DlStatus.DOWNLOADING) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Speed,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        speedHeadline(record),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            if (record.status in DlStatus.ACTIVE || record.status == DlStatus.PAUSED) {
                val progress = if (record.size > 0) {
                    (record.downloaded.toFloat() / record.size.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
            }

            Text(
                detailText(record),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            SourceLine(record)
            if (record.status == DlStatus.FAILED && !record.error.isNullOrBlank()) {
                Text(
                    record.error!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (record.speedLimit > 0) {
                Text(
                    "Limit: ${formatSpeed(record.speedLimit)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (record.kind == DlKind.HTTP) {
                connectionsText(record)?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (record.status) {
                    DlStatus.DOWNLOADING, DlStatus.PROBING, DlStatus.QUEUED -> {
                        IconButton(onClick = { manager.pause(record) }) {
                            Icon(Icons.Filled.Pause, contentDescription = "Pause")
                        }
                    }
                    DlStatus.PAUSED, DlStatus.FAILED -> {
                        IconButton(onClick = {
                            manager.resume(record)
                            DownloadService.start(context)
                        }) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Resume")
                        }
                    }
                }
                if (record.status == DlStatus.COMPLETED && record.kind != DlKind.TORRENT) {
                    IconButton(onClick = onExport) {
                        Icon(
                            Icons.Filled.UploadFile,
                            contentDescription = "Export to Downloads"
                        )
                    }
                }
                if (record.kind == DlKind.HTTP) {
                    IconButton(onClick = onSpeedLimit) {
                        Icon(Icons.Filled.Speed, contentDescription = "Speed limit")
                    }
                }
                IconButton(onClick = { manager.remove(record) }) {
                    Icon(Icons.Filled.Delete, contentDescription = "Remove")
                }
            }
        }
    }
}

/** The big live-speed figure on an active item (torrents show both ways). */
private fun speedHeadline(record: DownloadRecord): String =
    if (record.kind == DlKind.TORRENT) {
        "↓ ${formatSpeed(record.speed)} • ↑ ${formatSpeed(record.upSpeed)}"
    } else {
        formatSpeed(record.speed)
    }

/**
 * Where a download comes from: the URL's host day-to-day; tap to expand to
 * the full address (long magnet links and URLs stay readable collapsed).
 */
@Composable
private fun SourceLine(record: DownloadRecord) {
    var expanded by remember(record.localId) { mutableStateOf(false) }
    val (short, full) = sourceTexts(record)
    Text(
        text = if (expanded) "Source: $full" else "Source: $short",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (expanded) Int.MAX_VALUE else 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
    )
}

private fun sourceTexts(record: DownloadRecord): Pair<String, String> =
    when {
        record.kind == DlKind.TORRENT &&
            record.url.startsWith("magnet:", ignoreCase = true) ->
            "Magnet link" to record.url
        record.kind == DlKind.TORRENT ->
            "Torrent file: ${java.io.File(record.url).name}" to record.url
        else -> (hostOf(record.url) ?: record.url) to record.url
    }

private fun hostOf(url: String): String? =
    try {
        java.net.URI(url).host
    } catch (e: Exception) {
        null
    }

/**
 * The connections line for HTTP items, from real snapshot data only: the
 * live count of connections at work while downloading, and the cap the
 * download runs under (the user's choice, else the bridge-reported cap,
 * else the engine's documented default of 8).
 */
private fun connectionsText(record: DownloadRecord): String? {
    val max = when {
        record.connections > 0 -> record.connections
        record.maxConnections > 0 -> record.maxConnections
        else -> 8
    }
    return when {
        record.status == DlStatus.DOWNLOADING && record.activeConnections >= 0 ->
            "Connections: ${record.activeConnections} active of $max max"
        record.status in DlStatus.ACTIVE || record.status == DlStatus.PAUSED ->
            "Max connections: $max"
        else -> null
    }
}

private fun detailText(record: DownloadRecord): String {
    val percent = if (record.size > 0) {
        " • ${(record.downloaded * 100 / record.size)}%"
    } else {
        ""
    }
    if (record.kind == DlKind.VIDEO) {
        return when (record.status) {
            DlStatus.QUEUED -> "Video • Queued • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}"
            DlStatus.PROBING -> "Video • Starting…"
            DlStatus.DOWNLOADING ->
                "Video • Downloading • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}$percent"
            DlStatus.PAUSED ->
                "Video • Paused • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}$percent"
            DlStatus.COMPLETED -> "Video • Completed • ${formatBytes(record.size)}"
            DlStatus.FAILED -> "Video • Failed • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}"
            else -> record.status
        }
    }
    if (record.kind == DlKind.TORRENT) {
        val peers = if (record.peersLive >= 0) {
            " • Peers: ${record.peersLive}" +
                if (record.peersSeen > record.peersLive) " (${record.peersSeen} seen)" else ""
        } else {
            ""
        }
        return when (record.status) {
            DlStatus.QUEUED -> "Queued • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}"
            DlStatus.PROBING ->
                "Fetching metadata / checking… • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}"
            DlStatus.DOWNLOADING ->
                "Downloading • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}$percent$peers"
            DlStatus.PAUSED ->
                "Paused • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}$percent$peers"
            DlStatus.COMPLETED ->
                "Completed • ${formatBytes(record.size)} • Uploaded ${formatBytes(record.uploaded)}"
            DlStatus.FAILED -> "Failed • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}"
            else -> record.status
        }
    }
    return when (record.status) {
        DlStatus.QUEUED -> "Queued • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}"
        DlStatus.PROBING -> "Probing… • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}"
        DlStatus.DOWNLOADING ->
            "Downloading • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}$percent"
        DlStatus.PAUSED ->
            "Paused • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}$percent"
        DlStatus.COMPLETED -> "Completed • ${formatBytes(record.size)}"
        DlStatus.FAILED -> "Failed • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}"
        else -> record.status
    }
}

private enum class AddMode { LINK, MAGNET, FILE, VIDEO }

@Composable
private fun AddDownloadDialog(
    onDismiss: () -> Unit,
    onProbe: suspend (String) -> ProbeResult,
    initialConnections: Int,
    onStart: (url: String, name: String, probedSize: Long, connections: Int) -> Unit,
    onStartMagnet: (magnet: String) -> Unit,
    onPickTorrentFile: () -> Unit,
    onStartVideo: (url: String) -> Unit
) {
    var mode by remember { mutableStateOf(AddMode.LINK) }
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var magnet by remember { mutableStateOf("") }
    var videoUrl by remember { mutableStateOf("") }
    var connections by remember { mutableStateOf(initialConnections) }
    var probing by remember { mutableStateOf(false) }
    var probeInfo by remember { mutableStateOf("") }
    var probedSize by remember { mutableStateOf(-1L) }
    var probedWebPage by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add download") },
        text = {
            Column {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = mode == AddMode.LINK,
                        onClick = { mode = AddMode.LINK },
                        label = { Text("Link") }
                    )
                    FilterChip(
                        selected = mode == AddMode.MAGNET,
                        onClick = { mode = AddMode.MAGNET },
                        label = { Text("Magnet") }
                    )
                    FilterChip(
                        selected = mode == AddMode.FILE,
                        onClick = { mode = AddMode.FILE },
                        label = { Text(".torrent") }
                    )
                    FilterChip(
                        selected = mode == AddMode.VIDEO,
                        onClick = { mode = AddMode.VIDEO },
                        label = { Text("Video") }
                    )
                }
                Spacer(Modifier.height(12.dp))
                when (mode) {
                    AddMode.LINK -> {
                        val trimmedUrl = url.trim()
                        val routedToVideo = trimmedUrl.startsWith("http", ignoreCase = true) &&
                            (probedWebPage || LinkRouting.route(trimmedUrl) == LinkRoute.VIDEO)
                        OutlinedTextField(
                            value = url,
                            onValueChange = {
                                url = it
                                probedWebPage = false
                            },
                            label = { Text("URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (routedToVideo) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                if (LinkRouting.isVideoHost(trimmedUrl)) {
                                    "Video page detected — this downloads the video " +
                                        "itself, not the web page."
                                } else {
                                    "This link is a web page, not a direct file — " +
                                        "the video engine will try to extract the media from it."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (!routedToVideo) {
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it },
                                label = { Text("File name (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "Connections",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(6.dp))
                            OptionSelector(
                                options = CONNECTION_OPTIONS,
                                selected = connections,
                                onSelect = { connections = it }
                            )
                        }
                        if (probeInfo.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Text(probeInfo, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    AddMode.MAGNET -> {
                        OutlinedTextField(
                            value = magnet,
                            onValueChange = { magnet = it },
                            label = { Text("Magnet link") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "The torrent's name and size come from the swarm; " +
                                "fetching them can take a little while.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    AddMode.FILE -> {
                        Text(
                            "Pick a .torrent file. It is copied into the app's " +
                                "storage so the torrent can be resumed later.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    AddMode.VIDEO -> {
                        OutlinedTextField(
                            value = videoUrl,
                            onValueChange = { videoUrl = it },
                            label = { Text("Video page URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Downloads the video itself with yt-dlp (YouTube " +
                                "and many other sites). Quality is capped in " +
                                "Settings — 720p by default.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (mode) {
                AddMode.LINK -> TextButton(
                    enabled = url.isNotBlank(),
                    onClick = {
                        val u = url.trim()
                        // Fix Round 1 routing: video pages and other page
                        // URLs go to the yt-dlp engine, never the HTTP
                        // engine (which would save the web page itself).
                        if (probedWebPage || LinkRouting.route(u) == LinkRoute.VIDEO) {
                            onStartVideo(u)
                        } else {
                            onStart(u, name.trim(), probedSize, connections)
                        }
                    }
                ) {
                    Text("Start")
                }
                AddMode.MAGNET -> TextButton(
                    enabled = magnet.trim().startsWith("magnet:?", ignoreCase = true),
                    onClick = { onStartMagnet(magnet.trim()) }
                ) {
                    Text("Start")
                }
                AddMode.FILE -> TextButton(onClick = onPickTorrentFile) {
                    Text("Choose file")
                }
                AddMode.VIDEO -> TextButton(
                    enabled = videoUrl.trim().startsWith("http", ignoreCase = true),
                    onClick = { onStartVideo(videoUrl.trim()) }
                ) {
                    Text("Start")
                }
            }
        },
        dismissButton = {
            Row {
                if (mode == AddMode.LINK) {
                    TextButton(
                        enabled = url.isNotBlank() && !probing,
                        onClick = {
                            probing = true
                            probeInfo = ""
                            scope.launch {
                                val result = onProbe(url.trim())
                                probing = false
                                if (result.ok) {
                                    probedSize = result.size
                                    probedWebPage = result.webPage
                                    if (result.fileName.isNotBlank() && name.isBlank()) {
                                        name = result.fileName
                                    }
                                    probeInfo = buildString {
                                        append("Size: ${formatBytes(result.size)}")
                                        if (result.fileName.isNotBlank()) {
                                            append("\nFile: ${result.fileName}")
                                        }
                                        if (result.webPage) {
                                            append("\nThis URL is a web page — Start will download it as a video.")
                                        }
                                    }
                                } else {
                                    probeInfo = "Probe failed: ${result.error}"
                                }
                            }
                        }
                    ) {
                        Text(if (probing) "Checking…" else "Check")
                    }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun SpeedLimitDialog(
    record: DownloadRecord,
    onDismiss: () -> Unit,
    onApply: (kbPerSec: Long) -> Unit
) {
    var kbText by remember {
        mutableStateOf(
            if (record.speedLimit > 0) (record.speedLimit / 1024).toString() else ""
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Speed limit") },
        text = {
            OutlinedTextField(
                value = kbText,
                onValueChange = { kbText = it.filter { c -> c.isDigit() } },
                label = { Text("KB/s (blank or 0 = unlimited)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { onApply(kbText.toLongOrNull() ?: 0L) }) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
