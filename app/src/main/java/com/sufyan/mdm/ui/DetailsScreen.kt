package com.sufyan.mdm.ui

import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.sufyan.mdm.ArchiveExtractor
import com.sufyan.mdm.Categories
import com.sufyan.mdm.Checksums
import com.sufyan.mdm.DlKind
import com.sufyan.mdm.DlStatus
import com.sufyan.mdm.DownloadManager
import com.sufyan.mdm.DownloadRecord
import com.sufyan.mdm.DownloadService
import com.sufyan.mdm.Exporter
import com.sufyan.mdm.Headers
import com.sufyan.mdm.LinkRouting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Per-download details (Feature Round): everything the list card can't
 * show — full source, server host, live connection figures, dates, the
 * request headers, a live speed graph, checksum verification, and the
 * actions that belong to one download (open/share, extract, update link).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailsScreen(
    manager: DownloadManager,
    localId: String,
    onBack: () -> Unit
) {
    val records by manager.records.collectAsState()
    val record = records.firstOrNull { it.localId == localId }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showUpdateLink by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Details", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        if (record == null) {
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                Text("This download is no longer in the list.")
            }
            return@Scaffold
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // ---- header ----
            Row {
                Icon(
                    kindIcon(record),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 2.dp)
                )
                Spacer(Modifier.padding(6.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        record.fileName,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        statusLabel(record),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (record.status in DlStatus.ACTIVE || record.status == DlStatus.PAUSED) {
                val progress = if (record.size > 0) {
                    (record.downloaded.toFloat() / record.size.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Text(
                    buildString {
                        append("${formatBytes(record.downloaded)} of ${formatBytes(record.size)}")
                        if (record.size > 0) {
                            append(" • ${(record.downloaded * 100 / record.size)}%")
                        }
                        formatEta(record.size, record.downloaded, record.speed)?.let {
                            append(" • $it")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // ---- speed graph ----
            if (record.status in DlStatus.ACTIVE) {
                SpeedGraphCard(samples = manager.speedHistoryOf(record.localId))
            }

            // ---- facts ----
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(
                    Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Download", style = MaterialTheme.typography.titleSmall)
                    DetailRow("Type", kindLabel(record))
                    DetailRow("Category", Categories.of(record))
                    DetailRow("Status", statusLabel(record))
                    if (record.size > 0) DetailRow("Size", formatBytes(record.size))
                    DetailRow("Downloaded", formatBytes(record.downloaded))
                    if (record.kind == DlKind.HTTP) {
                        val max = when {
                            record.connections > 0 -> record.connections
                            record.maxConnections > 0 -> record.maxConnections
                            else -> 8
                        }
                        DetailRow(
                            "Connections",
                            if (record.activeConnections >= 0 && record.status == DlStatus.DOWNLOADING) {
                                "${record.activeConnections} active of $max max"
                            } else {
                                "Max $max"
                            }
                        )
                    }
                    if (record.speedLimit > 0) {
                        DetailRow("Speed limit", formatSpeed(record.speedLimit))
                    }
                    DetailRow("Added", formatDateTime(record.addedAt))
                    if (record.completedAt > 0) {
                        DetailRow("Completed", formatDateTime(record.completedAt))
                    }
                    if (record.kind == DlKind.VIDEO) {
                        DetailRow(
                            "Video choice",
                            when {
                                record.audioOnly ->
                                    "Audio only" +
                                        if (record.audioFormat == "mp3") " (MP3)" else " (original)"
                                record.formatId.isNotBlank() -> "Format ${record.formatId}"
                                else -> "Up to ${record.quality.ifBlank { "720" }}p"
                            }
                        )
                    }
                    if (record.kind == DlKind.TORRENT) {
                        if (record.peersLive >= 0) {
                            DetailRow("Peers", "${record.peersLive} connected, ${record.peersSeen} seen")
                        }
                        DetailRow("Uploaded", formatBytes(record.uploaded))
                        if (record.downloaded > 0 && record.size > 0) {
                            val ratio = record.uploaded.toDouble() / record.size.toDouble()
                            DetailRow("Share ratio", String.format("%.2f", ratio))
                        }
                    }
                    if (record.extractedTo.isNotBlank()) {
                        DetailRow("Extracted to", record.extractedTo)
                    }
                    if (!record.error.isNullOrBlank()) {
                        DetailRow("Error", record.error!!)
                    }
                }
            }

            // ---- source ----
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(
                    Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Source", style = MaterialTheme.typography.titleSmall)
                    LinkRouting.hostOf(record.url)?.let { DetailRow("Server", it) }
                    SelectionContainer {
                        Text(
                            if (record.kind == DlKind.TORRENT &&
                                record.url.startsWith("magnet:", ignoreCase = true)
                            ) {
                                "Magnet link"
                            } else {
                                record.url
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (record.sourceUrl.isNotBlank()) {
                        Text(
                            "Via Real-Debrid from:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        SelectionContainer {
                            Text(record.sourceUrl, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    val headers = Headers.parse(record.headersJson)
                    if (headers.isNotEmpty()) {
                        Text(
                            "Request headers",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        for ((k, v) in headers) {
                            DetailRow(k, v)
                        }
                    }
                    Text(
                        "Saved to",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SelectionContainer {
                        Text(record.destPath, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // ---- actions ----
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (record.status) {
                    DlStatus.DOWNLOADING, DlStatus.PROBING, DlStatus.QUEUED -> {
                        OutlinedButton(onClick = { manager.pause(record) }) {
                            Icon(Icons.Filled.Pause, contentDescription = null)
                            Spacer(Modifier.padding(3.dp))
                            Text("Pause")
                        }
                    }
                    DlStatus.PAUSED, DlStatus.FAILED -> {
                        Button(onClick = {
                            manager.resume(record)
                            DownloadService.start(context)
                        }) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null)
                            Spacer(Modifier.padding(3.dp))
                            Text("Resume")
                        }
                    }
                }
                if (record.status == DlStatus.COMPLETED && record.kind != DlKind.TORRENT) {
                    OutlinedButton(onClick = { openFile(context, record) }) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null)
                        Spacer(Modifier.padding(3.dp))
                        Text("Open")
                    }
                    OutlinedButton(onClick = { shareFile(context, record) }) {
                        Icon(Icons.Filled.Share, contentDescription = null)
                        Spacer(Modifier.padding(3.dp))
                        Text("Share")
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (record.status == DlStatus.COMPLETED && record.kind != DlKind.TORRENT) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            val result = Exporter.exportToPublicDownloads(context, record)
                            Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                        }
                    }) {
                        Icon(Icons.Filled.UploadFile, contentDescription = null)
                        Spacer(Modifier.padding(3.dp))
                        Text("Export")
                    }
                }
                if (record.status == DlStatus.COMPLETED &&
                    record.kind == DlKind.HTTP &&
                    ArchiveExtractor.isSupportedArchive(record.fileName) &&
                    record.extractedTo.isBlank()
                ) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            val result = manager.extractArchive(record)
                            Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                        }
                    }) {
                        Icon(Icons.Filled.Download, contentDescription = null)
                        Spacer(Modifier.padding(3.dp))
                        Text("Extract")
                    }
                }
                if ((record.kind == DlKind.HTTP || record.kind == DlKind.VIDEO) &&
                    (record.status == DlStatus.PAUSED || record.status == DlStatus.FAILED)
                ) {
                    OutlinedButton(onClick = { showUpdateLink = true }) {
                        Icon(Icons.Filled.Link, contentDescription = null)
                        Spacer(Modifier.padding(3.dp))
                        Text("Update link")
                    }
                }
                OutlinedButton(onClick = {
                    manager.remove(record)
                    onBack()
                }) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                    Spacer(Modifier.padding(3.dp))
                    Text("Remove")
                }
            }

            // ---- checksum ----
            if (record.status == DlStatus.COMPLETED && record.kind == DlKind.HTTP) {
                ChecksumCard(record = record)
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showUpdateLink && record != null) {
        UpdateLinkDialog(
            record = record,
            onDismiss = { showUpdateLink = false },
            onApply = { newUrl ->
                manager.updateLink(record, newUrl)
                showUpdateLink = false
                Toast.makeText(
                    context,
                    "Link updated — Resume continues from what's already downloaded",
                    Toast.LENGTH_LONG
                ).show()
            }
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Live speed history as a small gold line chart. */
@Composable
private fun SpeedGraphCard(samples: List<Long>) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Speed history", style = MaterialTheme.typography.titleSmall)
                val peak = samples.maxOrNull() ?: 0L
                Text(
                    "peak ${formatSpeed(peak)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(8.dp))
            if (samples.size < 2) {
                Text(
                    "Collecting samples…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val lineColor = MaterialTheme.colorScheme.primary
                val gridColor = MaterialTheme.colorScheme.outlineVariant
                Canvas(Modifier.fillMaxWidth().height(72.dp)) {
                    val max = (samples.maxOrNull() ?: 1L).coerceAtLeast(1L).toFloat()
                    // Two faint grid lines (50% / 100%).
                    for (frac in listOf(0.5f, 1.0f)) {
                        val y = size.height * (1f - frac)
                        drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    }
                    val path = Path()
                    val stepX = size.width / (samples.size - 1).coerceAtLeast(1)
                    samples.forEachIndexed { i, v ->
                        val x = i * stepX
                        val y = size.height - (v.toFloat() / max) * size.height
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, lineColor, style = Stroke(width = 2.5f))
                }
            }
        }
    }
}

@Composable
private fun ChecksumCard(record: DownloadRecord) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var algorithm by remember(record.localId) { mutableStateOf("SHA-256") }
    var computed by remember(record.localId) { mutableStateOf("") }
    var computing by remember(record.localId) { mutableStateOf(false) }
    var expected by remember(record.localId) { mutableStateOf("") }
    var verdict by remember(record.localId) { mutableStateOf("") }

    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Verify checksum", style = MaterialTheme.typography.titleSmall)
            OptionSelector(
                options = Checksums.ALGORITHMS.map { it to it },
                selected = algorithm,
                onSelect = {
                    algorithm = it
                    computed = ""
                    verdict = ""
                }
            )
            OutlinedButton(
                enabled = !computing,
                onClick = {
                    computing = true
                    verdict = ""
                    scope.launch {
                        computed = try {
                            withContext(Dispatchers.IO) {
                                Checksums.hash(File(record.destPath), algorithm)
                            }
                        } catch (e: Exception) {
                            ""
                        }
                        computing = false
                        if (computed.isEmpty()) {
                            Toast.makeText(
                                context, "Could not read the file", Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (computing) "Computing…" else "Compute $algorithm")
            }
            if (computed.isNotEmpty()) {
                SelectionContainer {
                    Text(computed, style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(
                    value = expected,
                    onValueChange = { expected = it; verdict = "" },
                    label = { Text("Expected hash (paste)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    enabled = expected.isNotBlank(),
                    onClick = {
                        verdict = if (Checksums.matches(computed, expected)) {
                            "✓ Match — the file is intact"
                        } else {
                            "✗ No match — the file differs from that hash"
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Verify")
                }
                if (verdict.isNotEmpty()) {
                    Text(
                        verdict,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (verdict.startsWith("✓")) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun UpdateLinkDialog(
    record: DownloadRecord,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit
) {
    var url by remember(record.localId) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Update link") },
        text = {
            Column {
                Text(
                    "Paste the fresh link for the same file. What's already " +
                        "downloaded is kept — the download continues from " +
                        "there when you resume (the engine checks the new " +
                        "link serves the same file first).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("New link") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = url.trim().startsWith("http", ignoreCase = true),
                onClick = { onApply(url.trim()) }
            ) {
                Text("Update")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

private fun statusLabel(record: DownloadRecord): String = when (record.status) {
    DlStatus.QUEUED -> "Queued"
    DlStatus.PROBING -> if (record.kind == DlKind.TORRENT) "Fetching metadata…" else "Probing…"
    DlStatus.DOWNLOADING -> "Downloading"
    DlStatus.PAUSED -> "Paused"
    DlStatus.COMPLETED -> "Completed"
    DlStatus.FAILED -> "Failed"
    else -> record.status
}

private fun kindLabel(record: DownloadRecord): String = when (record.kind) {
    DlKind.TORRENT -> "Torrent"
    DlKind.VIDEO -> if (record.audioOnly) "Audio (yt-dlp)" else "Video (yt-dlp)"
    else -> "File (multi-connection)"
}

private fun fileUri(context: android.content.Context, record: DownloadRecord): android.net.Uri? {
    val file = File(record.destPath)
    if (!file.isFile) return null
    return try {
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    } catch (e: Exception) {
        null
    }
}

private fun mimeOf(record: DownloadRecord): String =
    MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(LinkRouting.extensionOf(record.fileName))
        ?: "application/octet-stream"

private fun openFile(context: android.content.Context, record: DownloadRecord) {
    val uri = fileUri(context, record)
    if (uri == null) {
        Toast.makeText(context, "File no longer exists", Toast.LENGTH_LONG).show()
        return
    }
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mimeOf(record))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(intent)
    } catch (e: Exception) {
        Toast.makeText(context, "No app can open this file", Toast.LENGTH_LONG).show()
    }
}

private fun shareFile(context: android.content.Context, record: DownloadRecord) {
    val uri = fileUri(context, record)
    if (uri == null) {
        Toast.makeText(context, "File no longer exists", Toast.LENGTH_LONG).show()
        return
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeOf(record)
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(intent, "Share ${record.fileName}"))
    } catch (e: Exception) {
        Toast.makeText(context, "Sharing isn't available", Toast.LENGTH_LONG).show()
    }
}
