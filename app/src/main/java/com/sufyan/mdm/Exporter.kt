package com.sufyan.mdm

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

data class ExportResult(val ok: Boolean, val message: String)

/**
 * Copies a finished download into the public Download folder so other apps
 * (gallery, file managers, share targets) can see it. API 29+ goes through
 * MediaStore (no storage permission); API 26–28 falls back to a direct copy
 * into the public directory (needs WRITE_EXTERNAL_STORAGE, declared with
 * maxSdkVersion 28).
 */
object Exporter {

    suspend fun exportToPublicDownloads(
        context: Context,
        record: DownloadRecord
    ): ExportResult = withContext(Dispatchers.IO) {
        val src = File(record.destPath)
        if (!src.exists()) {
            return@withContext ExportResult(false, "File no longer exists")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportViaMediaStore(context, src, record.fileName)
        } else {
            exportLegacy(src, record.fileName)
        }
    }

    private fun exportViaMediaStore(context: Context, src: File, displayName: String): ExportResult {
        val resolver = context.contentResolver
        val mime = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(displayName.substringAfterLast('.', ""))
            ?: "application/octet-stream"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: return ExportResult(false, "Could not create file in Downloads")
        return try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("No output stream")
            out.use { o -> src.inputStream().use { it.copyTo(o) } }
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            ExportResult(true, "Exported to Download/$displayName")
        } catch (e: Exception) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Exception) {
                // best effort cleanup of the pending entry
            }
            ExportResult(false, "Export failed: ${e.message ?: "unknown error"}")
        }
    }

    @Suppress("DEPRECATION")
    private fun exportLegacy(src: File, displayName: String): ExportResult {
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!dir.exists()) dir.mkdirs()
        val dest = uniqueFile(dir, displayName)
        return try {
            src.inputStream().use { input -> dest.outputStream().use { input.copyTo(it) } }
            ExportResult(true, "Exported to Download/${dest.name}")
        } catch (e: Exception) {
            ExportResult(false, "Export failed: ${e.message ?: "unknown error"}")
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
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
}
