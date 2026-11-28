package com.sufyan.mdm.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.StatFs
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.sufyan.mdm.BatteryOptimization
import com.sufyan.mdm.Categories
import com.sufyan.mdm.Debrid
import com.sufyan.mdm.DlKind
import com.sufyan.mdm.DlStatus
import com.sufyan.mdm.DownloadManager
import com.sufyan.mdm.DownloadRecord
import com.sufyan.mdm.DownloadService
import com.sufyan.mdm.Exporter
import com.sufyan.mdm.GrabbedLink
import com.sufyan.mdm.Headers
import com.sufyan.mdm.LinkGrabber
import com.sufyan.mdm.LinkRoute
import com.sufyan.mdm.LinkRouting
import com.sufyan.mdm.MdmApplication
import com.sufyan.mdm.ProbeResult
import com.sufyan.mdm.SettingsPrefs
import com.sufyan.mdm.VideoEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class StatusFilter(val label: String) {
    ALL("All"), ACTIVE("Active"), PAUSED("Paused"), COMPLETED("Completed"), FAILED("Failed")
}

private enum class SortOrder(val label: String) {
    NEWEST("Newest first"), OLDEST("Oldest first"), NAME("Name"), SIZE("Size")
}

@Composable
fun DownloadsScreen(
    manager: DownloadManager,
    onOpenDetails: (DownloadRecord) -> Unit
) {
    val records by manager.records.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember {
        context.getSharedPreferences(SettingsPrefs.NAME, Context.MODE_PRIVATE)
    }
    val app = remember { context.applicationContext as MdmApplication }

    var showAdd by remember { mutableStateOf(false) }
    var addInitialUrl by remember { mutableStateOf("") }
    var limitTarget by remember { mutableStateOf<DownloadRecord?>(null) }
    var showBatteryNudge by remember { mutableStateOf(false) }
    var showGrabber by remember { mutableStateOf(false) }
    var magnetToConfirm by remember { mutableStateOf<String?>(null) }
    var clipboardOffer by remember { mutableStateOf<String?>(null) }

    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf(StatusFilter.ALL) }
    var categoryFilter by remember { mutableStateOf<String?>(null) }
    var sortOrder by remember { mutableStateOf(SortOrder.NEWEST) }

    // Returning to the app: settings (queue cap, Wi-Fi-only) may have changed.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) manager.onAppForeground()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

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

    // Shared / "Open with" links land in MdmApplication.pendingLink.
    val pendingLink by app.pendingLink.collectAsState()
    LaunchedEffect(pendingLink) {
        val link = pendingLink ?: return@LaunchedEffect
        app.consumePendingLink()
        if (link.startsWith("magnet:?", ignoreCase = true)) {
            magnetToConfirm = link
        } else {
            addInitialUrl = link
            showAdd = true
        }
    }

    // Clipboard offer (once per distinct link): Android lets a foreground
    // app read the clipboard, so offer — never silently download.
    LaunchedEffect(Unit) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip
                ?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
            val found = LinkGrabber.extractUrls(text).firstOrNull()
            if (found != null &&
                found != prefs.getString(SettingsPrefs.KEY_LAST_CLIP_OFFER, "")
            ) {
                prefs.edit().putString(SettingsPrefs.KEY_LAST_CLIP_OFFER, found).apply()
                clipboardOffer = found
            }
        } catch (e: Exception) {
            // Clipboard unavailable — the offer is a nicety, not a feature gate.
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

    fun startHttp(
        url: String,
        name: String,
        probedSize: Long,
        connections: Int,
        headersJson: String,
        startPaused: Boolean,
        autoExtract: Boolean
    ) {
        val token = prefs.getString(SettingsPrefs.KEY_DEBRID_TOKEN, "").orEmpty()
        if (token.isNotBlank() && Debrid.isKnownHost(url)) {
            // Real-Debrid first: unlock the host link, then download the
            // direct link with the normal engine. Any failure falls back
            // to downloading the link as-is.
            scope.launch {
                val un = Debrid.unrestrict(token, url)
                if (un.ok) {
                    manager.addDownload(
                        url = un.download,
                        requestedName = un.fileName.ifBlank { name },
                        headersJson = headersJson,
                        speedLimit = prefs.getLong(SettingsPrefs.KEY_DEFAULT_LIMIT_KB, 0L) * 1024L,
                        probedSize = if (un.size > 0) un.size else probedSize,
                        connections = connections,
                        startPaused = startPaused,
                        autoExtract = autoExtract,
                        sourceUrl = url
                    )
                    Toast.makeText(context, "Unlocked via Real-Debrid", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(
                        context,
                        "Real-Debrid: ${un.error} — downloading directly",
                        Toast.LENGTH_LONG
                    ).show()
                    manager.addDownload(
                        url = url,
                        requestedName = name,
                        headersJson = headersJson,
                        speedLimit = prefs.getLong(SettingsPrefs.KEY_DEFAULT_LIMIT_KB, 0L) * 1024L,
                        probedSize = probedSize,
                        connections = connections,
                        startPaused = startPaused,
                        autoExtract = autoExtract
                    )
                }
                afterAdd()
            }
        } else {
            manager.addDownload(
                url = url,
                requestedName = name,
                headersJson = headersJson,
                speedLimit = prefs.getLong(SettingsPrefs.KEY_DEFAULT_LIMIT_KB, 0L) * 1024L,
                probedSize = probedSize,
                connections = connections,
                startPaused = startPaused,
                autoExtract = autoExtract
            )
            afterAdd()
        }
    }

    val filtered = remember(records, query, statusFilter, categoryFilter, sortOrder) {
        val q = query.trim()
        records
            .filter {
                q.isEmpty() ||
                    it.fileName.contains(q, ignoreCase = true) ||
                    it.url.contains(q, ignoreCase = true)
            }
            .filter {
                when (statusFilter) {
                    StatusFilter.ALL -> true
                    StatusFilter.ACTIVE -> it.status in DlStatus.ACTIVE
                    StatusFilter.PAUSED -> it.status == DlStatus.PAUSED
                    StatusFilter.COMPLETED -> it.status == DlStatus.COMPLETED
                    StatusFilter.FAILED -> it.status == DlStatus.FAILED
                }
            }
            .filter { categoryFilter == null || Categories.of(it) == categoryFilter }
            .sortedWith(
                when (sortOrder) {
                    SortOrder.NEWEST -> compareByDescending { it.addedAt }
                    SortOrder.OLDEST -> compareBy { it.addedAt }
                    SortOrder.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.fileName }
                    SortOrder.SIZE -> compareByDescending { it.size }
                }
            )
    }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(onClick = {
                addInitialUrl = ""
                showAdd = true
            }) {
                Icon(Icons.Filled.Add, contentDescription = "Add download")
            }
        }
    ) { padding ->
        if (records.isEmpty()) {
            Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Filled.Download,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "No downloads yet",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Tap + to add a link, magnet, .torrent file or video.\n" +
                            "Links you share to MDM land here too.",
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        } else {
            val active = records.filter { it.status in DlStatus.ACTIVE }
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (active.isNotEmpty()) {
                    AggregateSpeedStrip(active)
                }
                ListHeader(
                    total = records.size,
                    activeCount = active.size,
                    freeBytes = freeSpaceBytes(manager),
                    query = query,
                    onQueryChange = { query = it },
                    onOpenGrabber = { showGrabber = true }
                )
                FilterRows(
                    statusFilter = statusFilter,
                    onStatusFilter = { statusFilter = it },
                    categoryFilter = categoryFilter,
                    onCategoryFilter = { categoryFilter = it },
                    sortOrder = sortOrder,
                    onSortOrder = { sortOrder = it }
                )
                if (filtered.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "Nothing matches this filter.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(filtered, key = { it.localId }) { record ->
                            DownloadItem(
                                record = record,
                                manager = manager,
                                onOpenDetails = { onOpenDetails(record) },
                                onSpeedLimit = { limitTarget = record },
                                onExport = {
                                    scope.launch {
                                        val result =
                                            Exporter.exportToPublicDownloads(context, record)
                                        Toast.makeText(
                                            context, result.message, Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        AddDownloadDialog(
            onDismiss = { showAdd = false },
            onProbe = { url -> manager.probe(url) },
            onFetchFormats = { url ->
                withContext(Dispatchers.IO) { VideoEngine.fetchFormats(url) }
            },
            initialUrl = addInitialUrl,
            initialConnections = prefs.getInt(SettingsPrefs.KEY_DEFAULT_CONNECTIONS, 0),
            initialQuality = prefs.getString(SettingsPrefs.KEY_VIDEO_QUALITY, "720") ?: "720",
            defaultUserAgent = prefs.getString(SettingsPrefs.KEY_DEFAULT_UA, "").orEmpty(),
            onStart = { url, name, probedSize, connections, headersJson, startPaused, autoExtract ->
                startHttp(url, name, probedSize, connections, headersJson, startPaused, autoExtract)
                showAdd = false
            },
            onBatchAdd = { urls, headersJson ->
                val defaultKb = prefs.getLong(SettingsPrefs.KEY_DEFAULT_LIMIT_KB, 0L)
                val quality = prefs.getString(SettingsPrefs.KEY_VIDEO_QUALITY, "720") ?: "720"
                var started = 0
                for (u in urls) {
                    when {
                        u.startsWith("magnet:?", ignoreCase = true) ->
                            manager.addTorrent(u, "")
                        LinkRouting.route(u) == LinkRoute.VIDEO ->
                            manager.addVideo(u, quality, defaultKb * 1024L)
                        else -> manager.addDownload(
                            url = u,
                            requestedName = "",
                            headersJson = headersJson,
                            speedLimit = defaultKb * 1024L,
                            connections = prefs.getInt(SettingsPrefs.KEY_DEFAULT_CONNECTIONS, 0)
                        )
                    }
                    started++
                }
                if (started > 0) afterAdd()
                showAdd = false
            },
            onStartMagnet = { magnet, startPaused ->
                manager.addTorrent(magnet, "", startPaused)
                showAdd = false
                afterAdd()
            },
            onStartVideo = { videoUrl, quality, formatId, audioOnly, audioFormat, startPaused ->
                val defaultKb = prefs.getLong(SettingsPrefs.KEY_DEFAULT_LIMIT_KB, 0L)
                manager.addVideo(
                    url = videoUrl,
                    quality = quality,
                    speedLimit = defaultKb * 1024L,
                    formatId = formatId,
                    audioOnly = audioOnly,
                    audioFormat = audioFormat,
                    startPaused = startPaused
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

    if (showGrabber) {
        LinkGrabberDialog(
            onDismiss = { showGrabber = false },
            onProbe = { url -> manager.probe(url) },
            onAddLinks = { links ->
                val defaultKb = prefs.getLong(SettingsPrefs.KEY_DEFAULT_LIMIT_KB, 0L)
                val quality = prefs.getString(SettingsPrefs.KEY_VIDEO_QUALITY, "720") ?: "720"
                for (link in links) {
                    if (LinkRouting.route(link.url) == LinkRoute.VIDEO) {
                        manager.addVideo(link.url, quality, defaultKb * 1024L)
                    } else {
                        manager.addDownload(
                            url = link.url,
                            requestedName = link.name,
                            speedLimit = defaultKb * 1024L,
                            connections = prefs.getInt(SettingsPrefs.KEY_DEFAULT_CONNECTIONS, 0)
                        )
                    }
                }
                if (links.isNotEmpty()) afterAdd()
                showGrabber = false
            }
        )
    }

    magnetToConfirm?.let { magnet ->
        AlertDialog(
            onDismissRequest = { magnetToConfirm = null },
            title = { Text("Add this torrent?") },
            text = {
                Text(
                    "A magnet link was shared to MDM. Its name and size come " +
                        "from the swarm once it starts.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    manager.addTorrent(magnet, "")
                    magnetToConfirm = null
                    afterAdd()
                }) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { magnetToConfirm = null }) { Text("Cancel") }
            }
        )
    }

    clipboardOffer?.let { link ->
        AlertDialog(
            onDismissRequest = { clipboardOffer = null },
            title = { Text("Link on clipboard") },
            text = {
                Text(
                    link,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboardOffer = null
                    addInitialUrl = link
                    showAdd = true
                }) { Text("Add download") }
            },
            dismissButton = {
                TextButton(onClick = { clipboardOffer = null }) { Text("Ignore") }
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

private fun freeSpaceBytes(manager: DownloadManager): Long = try {
    StatFs(manager.downloadDir().absolutePath).availableBytes
} catch (e: Exception) {
    -1L
}

@Composable
private fun ListHeader(
    total: Int,
    activeCount: Int,
    freeBytes: Long,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenGrabber: () -> Unit
) {
    Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                buildString {
                    append("$total download${if (total == 1) "" else "s"}")
                    if (activeCount > 0) append(" • $activeCount active")
                    if (freeBytes >= 0) append(" • ${formatBytes(freeBytes)} free")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onOpenGrabber) {
                Icon(Icons.Filled.Link, contentDescription = "Link grabber")
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            label = { Text("Search downloads") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun FilterRows(
    statusFilter: StatusFilter,
    onStatusFilter: (StatusFilter) -> Unit,
    categoryFilter: String?,
    onCategoryFilter: (String?) -> Unit,
    sortOrder: SortOrder,
    onSortOrder: (SortOrder) -> Unit
) {
    Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (f in StatusFilter.entries) {
                FilterChip(
                    selected = statusFilter == f,
                    onClick = { onStatusFilter(f) },
                    label = { Text(f.label) }
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = categoryFilter == null,
                onClick = { onCategoryFilter(null) },
                label = { Text("All types") }
            )
            for (c in Categories.ALL) {
                FilterChip(
                    selected = categoryFilter == c,
                    onClick = { onCategoryFilter(if (categoryFilter == c) null else c) },
                    label = { Text(c) }
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        OptionSelector(
            options = SortOrder.entries.map { it to it.label },
            selected = sortOrder,
            onSelect = onSortOrder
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
            .padding(start = 12.dp, end = 12.dp, top = 12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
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

/** The icon a download wears: by kind first, then by category. */
fun kindIcon(record: DownloadRecord): ImageVector = when (record.kind) {
    DlKind.TORRENT -> Icons.Filled.CloudDownload
    DlKind.VIDEO -> Icons.Filled.Movie
    else -> when (Categories.of(record)) {
        Categories.VIDEO -> Icons.Filled.Movie
        Categories.MUSIC -> Icons.Filled.MusicNote
        Categories.COMPRESSED -> Icons.Filled.FolderZip
        Categories.DOCUMENTS -> Icons.Filled.Description
        Categories.PROGRAMS -> Icons.Filled.Apps
        Categories.IMAGES -> Icons.Filled.Image
        else -> Icons.Filled.InsertDriveFile
    }
}

@Composable
private fun DownloadItem(
    record: DownloadRecord,
    manager: DownloadManager,
    onOpenDetails: () -> Unit,
    onSpeedLimit: () -> Unit,
    onExport: () -> Unit
) {
    val context = LocalContext.current
    Card(
        onClick = onOpenDetails,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    kindIcon(record),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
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
                        if (record.audioOnly) "AUDIO" else "VIDEO",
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
            if (record.status == DlStatus.FAILED && record.retryCount > 0) {
                Text(
                    "Auto-retry attempt ${record.retryCount} scheduled",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
            if (record.extractedTo.isNotBlank()) {
                Text(
                    "Extracted to ${java.io.File(record.extractedTo).name}/",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
        record.sourceUrl.isNotBlank() ->
            (hostOf(record.sourceUrl) ?: record.sourceUrl) to record.sourceUrl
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
    val eta = if (record.status == DlStatus.DOWNLOADING) {
        formatEta(record.size, record.downloaded, record.speed)?.let { " • $it" } ?: ""
    } else {
        ""
    }
    if (record.kind == DlKind.VIDEO) {
        val what = if (record.audioOnly) "Audio" else "Video"
        return when (record.status) {
            DlStatus.QUEUED -> "$what • Queued • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}"
            DlStatus.PROBING -> "$what • Starting…"
            DlStatus.DOWNLOADING ->
                "$what • Downloading • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}$percent$eta"
            DlStatus.PAUSED ->
                "$what • Paused • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}$percent"
            DlStatus.COMPLETED -> "$what • Completed • ${formatBytes(record.size)}"
            DlStatus.FAILED -> "$what • Failed • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}"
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
                "Downloading • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}$percent$peers$eta"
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
            "Downloading • ${formatBytes(record.downloaded)} / ${formatBytes(record.size)}$percent$eta"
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
    onFetchFormats: suspend (String) -> VideoEngine.FormatList,
    initialUrl: String,
    initialConnections: Int,
    initialQuality: String,
    defaultUserAgent: String,
    onStart: (url: String, name: String, probedSize: Long, connections: Int, headersJson: String, startPaused: Boolean, autoExtract: Boolean) -> Unit,
    onBatchAdd: (urls: List<String>, headersJson: String) -> Unit,
    onStartMagnet: (magnet: String, startPaused: Boolean) -> Unit,
    onPickTorrentFile: () -> Unit,
    onStartVideo: (url: String, quality: String, formatId: String, audioOnly: Boolean, audioFormat: String, startPaused: Boolean) -> Unit
) {
    var mode by remember {
        mutableStateOf(
            if (initialUrl.startsWith("magnet:?", ignoreCase = true)) {
                AddMode.MAGNET
            } else {
                AddMode.LINK
            }
        )
    }
    var url by remember { mutableStateOf(initialUrl) }
    var name by remember { mutableStateOf("") }
    var magnet by remember {
        mutableStateOf(if (initialUrl.startsWith("magnet:?", ignoreCase = true)) initialUrl else "")
    }
    var videoUrl by remember { mutableStateOf("") }
    var connections by remember { mutableStateOf(initialConnections) }
    var probing by remember { mutableStateOf(false) }
    var probeInfo by remember { mutableStateOf("") }
    var probedSize by remember { mutableStateOf(-1L) }
    var probedWebPage by remember { mutableStateOf(false) }
    var startPaused by remember { mutableStateOf(false) }
    var autoExtract by remember { mutableStateOf(false) }
    // Advanced (J1/J2): per-download Referer / User-Agent / Cookie / headers.
    var showAdvanced by remember { mutableStateOf(false) }
    var referer by remember { mutableStateOf("") }
    var userAgent by remember { mutableStateOf(defaultUserAgent) }
    var cookie by remember { mutableStateOf("") }
    var extraHeaders by remember { mutableStateOf("") }
    // Video choices (E3/E5): quality cap, exact format, audio-only.
    var videoQuality by remember { mutableStateOf(initialQuality) }
    var formats by remember { mutableStateOf<VideoEngine.FormatList?>(null) }
    var fetchingFormats by remember { mutableStateOf(false) }
    var selectedFormatId by remember { mutableStateOf("") }
    var audioOnly by remember { mutableStateOf(false) }
    var audioFormat by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun headersJson(): String = Headers.build(referer, userAgent, cookie, extraHeaders)

    fun runProbe() {
        val u = url.trim()
        if (u.isBlank() || probing) return
        probing = true
        probeInfo = ""
        scope.launch {
            val result = onProbe(u)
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

    // A link handed in from outside (share/clipboard) is probed at once,
    // so its real name and size are on screen before Start (B15).
    LaunchedEffect(initialUrl) {
        if (initialUrl.isNotBlank() &&
            !initialUrl.startsWith("magnet:?", ignoreCase = true)
        ) {
            runProbe()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add download") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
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
                        val urlsInField = LinkGrabber.extractUrls(url)
                        val isBatch = urlsInField.size > 1
                        val routedToVideo = !isBatch &&
                            trimmedUrl.startsWith("http", ignoreCase = true) &&
                            (probedWebPage || LinkRouting.route(trimmedUrl) == LinkRoute.VIDEO)
                        OutlinedTextField(
                            value = url,
                            onValueChange = {
                                url = it
                                probedWebPage = false
                            },
                            label = { Text("URL — or paste several links at once") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (isBatch) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "${urlsInField.size} links found — Start adds every one " +
                                    "of them (videos and magnets route themselves).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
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
                        if (!routedToVideo && !isBatch) {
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
                            Spacer(Modifier.height(6.dp))
                            CheckRow(
                                checked = autoExtract,
                                onCheckedChange = { autoExtract = it },
                                label = "Extract when done (zip / tar)"
                            )
                        }
                        if (probeInfo.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Text(probeInfo, style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.height(6.dp))
                        TextButton(onClick = { showAdvanced = !showAdvanced }) {
                            Text(if (showAdvanced) "Advanced ▾" else "Advanced ▸")
                        }
                        if (showAdvanced) {
                            OutlinedTextField(
                                value = referer,
                                onValueChange = { referer = it },
                                label = { Text("Referer (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = userAgent,
                                onValueChange = { userAgent = it },
                                label = { Text("User-Agent (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = cookie,
                                onValueChange = { cookie = it },
                                label = { Text("Cookie (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = extraHeaders,
                                onValueChange = { extraHeaders = it },
                                label = { Text("Extra headers — one \"Name: value\" per line") },
                                modifier = Modifier.fillMaxWidth()
                            )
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
                            onValueChange = {
                                videoUrl = it
                                formats = null
                                selectedFormatId = ""
                            },
                            label = { Text("Video page URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Downloads the video itself with yt-dlp (YouTube " +
                                "and many other sites), merged with ffmpeg.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Quality cap",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        OptionSelector(
                            options = VIDEO_QUALITY_OPTIONS,
                            selected = videoQuality,
                            onSelect = { videoQuality = it }
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Audio only",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = audioOnly,
                                onCheckedChange = { audioOnly = it }
                            )
                        }
                        if (audioOnly) {
                            OptionSelector(
                                options = listOf(
                                    "" to "Original audio",
                                    "mp3" to "MP3 (converted)"
                                ),
                                selected = audioFormat,
                                onSelect = { audioFormat = it }
                            )
                        }
                        if (!audioOnly) {
                            Spacer(Modifier.height(10.dp))
                            OutlinedButtonRow(
                                enabled = videoUrl.trim().startsWith("http", ignoreCase = true) &&
                                    !fetchingFormats,
                                label = if (fetchingFormats) "Reading formats…" else "Choose exact format…",
                                onClick = {
                                    fetchingFormats = true
                                    scope.launch {
                                        formats = onFetchFormats(videoUrl.trim())
                                        fetchingFormats = false
                                    }
                                }
                            )
                            formats?.let { list ->
                                Spacer(Modifier.height(8.dp))
                                if (!list.ok) {
                                    Text(
                                        list.error,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                } else {
                                    if (list.title.isNotBlank()) {
                                        Text(
                                            list.title,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(Modifier.height(6.dp))
                                    }
                                    FormatChoiceRow(
                                        label = "Auto — best under the quality cap",
                                        selected = selectedFormatId.isEmpty(),
                                        onClick = { selectedFormatId = "" }
                                    )
                                    for (f in list.formats.take(24)) {
                                        FormatChoiceRow(
                                            label = formatLabel(f),
                                            selected = selectedFormatId == f.id,
                                            onClick = { selectedFormatId = f.id }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (mode != AddMode.FILE) {
                    Spacer(Modifier.height(8.dp))
                    CheckRow(
                        checked = startPaused,
                        onCheckedChange = { startPaused = it },
                        label = "Add paused (don't start yet)"
                    )
                }
            }
        },
        confirmButton = {
            when (mode) {
                AddMode.LINK -> TextButton(
                    enabled = url.isNotBlank(),
                    onClick = {
                        val urlsInField = LinkGrabber.extractUrls(url)
                        if (urlsInField.size > 1) {
                            onBatchAdd(urlsInField, headersJson())
                        } else {
                            val u = url.trim()
                            // Fix Round 1 routing: video pages and other page
                            // URLs go to the yt-dlp engine, never the HTTP
                            // engine (which would save the web page itself).
                            if (probedWebPage || LinkRouting.route(u) == LinkRoute.VIDEO) {
                                onStartVideo(u, videoQuality, "", false, "", startPaused)
                            } else {
                                onStart(
                                    u, name.trim(), probedSize, connections,
                                    headersJson(), startPaused, autoExtract
                                )
                            }
                        }
                    }
                ) {
                    Text("Start")
                }
                AddMode.MAGNET -> TextButton(
                    enabled = magnet.trim().startsWith("magnet:?", ignoreCase = true),
                    onClick = { onStartMagnet(magnet.trim(), startPaused) }
                ) {
                    Text("Start")
                }
                AddMode.FILE -> TextButton(onClick = onPickTorrentFile) {
                    Text("Choose file")
                }
                AddMode.VIDEO -> TextButton(
                    enabled = videoUrl.trim().startsWith("http", ignoreCase = true),
                    onClick = {
                        onStartVideo(
                            videoUrl.trim(), videoQuality, selectedFormatId,
                            audioOnly, audioFormat, startPaused
                        )
                    }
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
                        onClick = { runProbe() }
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
private fun CheckRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    label: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun OutlinedButtonRow(enabled: Boolean, label: String, onClick: () -> Unit) {
    androidx.compose.material3.OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(label)
    }
}

@Composable
private fun FormatChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 4.dp)
    ) {
        androidx.compose.material3.RadioButton(selected = selected, onClick = onClick)
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun formatLabel(f: VideoEngine.VideoFormat): String = buildString {
    when {
        f.hasVideo && f.height > 0 -> append("${f.height}p")
        f.hasVideo -> append("Video")
        else -> append("Audio only")
    }
    append(" • ${f.ext}")
    if (f.note.isNotBlank()) append(" • ${f.note}")
    if (f.size > 0) append(" • ${formatBytes(f.size)}")
    if (f.hasVideo && !f.hasAudio) append(" • video only (audio merged in)")
}

/** Which grabber bucket a link falls in. */
private enum class GrabFilter(val label: String) {
    ALL("All"), FILES("Files"), VIDEO("Video pages"), PAGES("Pages")
}

private fun grabFilterOf(link: GrabbedLink): GrabFilter = when {
    LinkRouting.hasDirectFileExtension(link.url) -> GrabFilter.FILES
    LinkRouting.isVideoHost(link.url) -> GrabFilter.VIDEO
    else -> GrabFilter.PAGES
}

@Composable
private fun LinkGrabberDialog(
    onDismiss: () -> Unit,
    onProbe: suspend (String) -> ProbeResult,
    onAddLinks: (List<GrabbedLink>) -> Unit
) {
    var pageUrl by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var links by remember { mutableStateOf<List<GrabbedLink>>(emptyList()) }
    var checked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var filter by remember { mutableStateOf(GrabFilter.ALL) }
    var sizes by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    val scope = rememberCoroutineScope()

    fun fetch() {
        val u = pageUrl.trim()
        if (u.isBlank() || loading) return
        loading = true
        error = ""
        scope.launch {
            val result = LinkGrabber.fetchLinks(u)
            loading = false
            result.onSuccess { found ->
                links = found
                checked = found.map { it.url }.toSet()
                sizes = emptyMap()
                if (found.isEmpty()) {
                    error = "No links found on that page."
                } else {
                    // Probe the direct files for their sizes, in the
                    // background; video/page links are skipped (the video
                    // engine reports their size when they download).
                    for (link in found.take(60)) {
                        if (LinkRouting.hasDirectFileExtension(link.url)) {
                            val p = onProbe(link.url)
                            if (p.ok && p.size > 0) {
                                sizes = sizes + (link.url to p.size)
                            }
                        }
                    }
                }
            }.onFailure {
                error = it.message ?: "Could not read that page"
            }
        }
    }

    val visible = links.filter { filter == GrabFilter.ALL || grabFilterOf(it) == filter }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Link grabber") },
        text = {
            Column {
                OutlinedTextField(
                    value = pageUrl,
                    onValueChange = { pageUrl = it },
                    label = { Text("Web page URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedButton(
                    onClick = { fetch() },
                    enabled = pageUrl.isNotBlank() && !loading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (loading) "Reading page…" else "Fetch links")
                }
                if (error.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (links.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (f in GrabFilter.entries) {
                            FilterChip(
                                selected = filter == f,
                                onClick = { filter = f },
                                label = { Text(f.label) }
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${checked.size} of ${links.size} selected",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        items(visible, key = { it.url }) { link ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        checked = if (link.url in checked) {
                                            checked - link.url
                                        } else {
                                            checked + link.url
                                        }
                                    }
                                    .padding(vertical = 2.dp)
                            ) {
                                Checkbox(
                                    checked = link.url in checked,
                                    onCheckedChange = { on ->
                                        checked = if (on) {
                                            checked + link.url
                                        } else {
                                            checked - link.url
                                        }
                                    }
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        link.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        buildString {
                                            append(hostOf(link.url) ?: link.url)
                                            sizes[link.url]?.let { append(" • ${formatBytes(it)}") }
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = checked.isNotEmpty(),
                onClick = { onAddLinks(links.filter { it.url in checked }) }
            ) {
                Text("Add ${checked.size}")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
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
