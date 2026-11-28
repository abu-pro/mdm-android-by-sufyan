package com.sufyan.mdm

import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File

/**
 * Third engine path (besides the Rust HTTP engine and mdm-torrent): video
 * downloads via yt-dlp, using the youtube-dl-android library — embedded
 * CPython + the yt-dlp zipapp + an ffmpeg build for merging the separate
 * video/audio streams yt-dlp prefers.
 *
 * [download] BLOCKS for the whole download and must run on a background
 * thread. Progress is derived from yt-dlp's own output: the total size of
 * the record's working folder (real bytes on disk, .part files included),
 * the per-file total parsed out of progress lines, and the output file
 * name from "Destination:" / "Merging formats into" lines.
 */
object VideoEngine {

    private const val TAG = "VideoEngine"

    /** Live figures for one in-flight video download. */
    data class Progress(
        val downloadedBytes: Long,
        val totalBytes: Long,  // -1 = unknown
        val fileName: String?  // real output name once yt-dlp reveals it
    )

    data class Outcome(val ok: Boolean, val error: String = "")

    /**
     * yt-dlp -f selector for a Settings quality value. Best video+audio up
     * to the height cap (merged by ffmpeg), falling back to a single-file
     * format under the cap, then to anything.
     */
    fun formatSelector(quality: String): String = when (quality) {
        "360" -> "bv*[height<=360]+ba/b[height<=360]/bv*+ba/b"
        "best" -> "bv*+ba/b"
        else -> "bv*[height<=720]+ba/b[height<=720]/bv*+ba/b" // "720" + default
    }

    /** Kill the yt-dlp process started under [processId], if still running. */
    fun destroy(processId: String) {
        try {
            YoutubeDL.getInstance().destroyProcessById(processId)
        } catch (t: Throwable) {
            Log.w(TAG, "destroyProcessById($processId) failed", t)
        }
    }

    /**
     * Download [url] into [folder] (created if needed). [processId] is the
     * id [destroy] kills by — the manager passes the record's localId.
     * A re-run into the same folder continues partial (.part) files where
     * yt-dlp supports it, which is what Resume means for video.
     */
    fun download(
        processId: String,
        url: String,
        folder: File,
        quality: String,
        speedLimit: Long,
        onProgress: (Progress) -> Unit
    ): Outcome {
        if (!folder.exists()) folder.mkdirs()
        val request = YoutubeDLRequest(url)
        request.addOption("--no-playlist")
        request.addOption("-f", formatSelector(quality))
        request.addOption("-o", File(folder, "%(title)s.%(ext)s").absolutePath)
        if (speedLimit > 0) request.addOption("--limit-rate", speedLimit)
        return try {
            val response = YoutubeDL.getInstance().execute(request, processId) { percent, _, line ->
                onProgress(parseProgress(folder, percent, line))
            }
            if (response.exitCode == 0) {
                Outcome(true)
            } else {
                Outcome(false, "yt-dlp exited with code ${response.exitCode}")
            }
        } catch (e: Exception) {
            // Also the path a user pause takes: destroyProcessById makes
            // execute throw. The manager's generation/status checks sort
            // out whether this outcome should be shown as a failure.
            Outcome(false, e.message ?: "yt-dlp failed")
        }
    }

    /**
     * The finished media file in [folder]: the largest file that is not a
     * partial/state leftover. Null when the folder holds no finished file.
     */
    fun findFinalFile(folder: File): File? =
        folder.walkTopDown()
            .filter { it.isFile }
            .filter {
                !it.name.endsWith(".part") &&
                    !it.name.endsWith(".ytdl") &&
                    !it.name.endsWith(".tmp") &&
                    !it.name.endsWith(".temp")
            }
            .maxByOrNull { it.length() }

    // ------------------------------------------------------------------

    private val totalRe = Regex("""of\s+~?\s*([\d.]+)\s*(B|KiB|MiB|GiB|TiB)""")

    private fun parseProgress(folder: File, percent: Float, line: String): Progress {
        var total = -1L
        totalRe.find(line)?.let { m ->
            val value = m.groupValues[1].toDoubleOrNull()
            val mult = when (m.groupValues[2]) {
                "KiB" -> 1024L
                "MiB" -> 1024L * 1024
                "GiB" -> 1024L * 1024 * 1024
                "TiB" -> 1024L * 1024 * 1024 * 1024
                else -> 1L
            }
            if (value != null) total = (value * mult).toLong()
        }

        var name: String? = null
        when {
            line.contains("Destination: ") ->
                name = line.substringAfterLast("Destination: ")
                    .substringAfterLast('/').trim()
            line.contains("Merging formats into") ->
                name = line.substringAfter("Merging formats into")
                    .trim().trim('"').substringAfterLast('/')
        }

        val downloaded = folderBytes(folder)
        // No explicit total in this line: estimate it from yt-dlp's percent
        // for the file currently downloading. It wobbles when a second
        // stream starts; the completion values replace it exactly.
        if (total <= 0 && percent > 0.5f && downloaded > 0) {
            total = (downloaded * 100.0 / percent).toLong()
        }
        return Progress(downloaded, total, name)
    }

    private fun folderBytes(folder: File): Long = try {
        folder.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    } catch (e: Exception) {
        0L
    }
}
