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

    /** One downloadable format of a video page, from yt-dlp's format list. */
    data class VideoFormat(
        val id: String,
        val ext: String,
        val height: Int,          // 0 = audio-only or unknown
        val hasVideo: Boolean,
        val hasAudio: Boolean,
        val size: Long,           // bytes, -1 = unknown (estimate included)
        val note: String          // e.g. "1080p60 HDR" / codec summary
    )

    data class FormatList(
        val ok: Boolean,
        val title: String = "",
        val formats: List<VideoFormat> = emptyList(),
        val error: String = ""
    )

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

    /**
     * The selector for one download: an exact format id the user picked
     * (plus the best audio to merge, when the format itself is silent), an
     * audio-only extraction, or the quality-cap selector.
     */
    fun selectorFor(formatId: String, audioOnly: Boolean, quality: String): String = when {
        audioOnly -> "ba/b"
        formatId.isNotBlank() -> "$formatId+ba/$formatId/b"
        else -> formatSelector(quality)
    }

    /**
     * List a page's formats without downloading (yt-dlp --dump-single-json).
     * BLOCKS on yt-dlp startup — background thread only.
     */
    fun fetchFormats(url: String): FormatList {
        val request = YoutubeDLRequest(url)
        request.addOption("--no-playlist")
        request.addOption("--dump-single-json")
        return try {
            val response = YoutubeDL.getInstance().execute(request, null)
            if (response.exitCode != 0 || response.out.isBlank()) {
                FormatList(false, error = "yt-dlp could not read that page (exit ${response.exitCode})")
            } else {
                parseFormats(response.out)
            }
        } catch (e: Exception) {
            FormatList(false, error = e.message ?: "yt-dlp failed")
        }
    }

    internal fun parseFormats(jsonText: String): FormatList {
        return try {
            val root = org.json.JSONObject(jsonText)
            val formats = ArrayList<VideoFormat>()
            val arr = root.optJSONArray("formats")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val f = arr.getJSONObject(i)
                    val vcodec = f.optString("vcodec", "none")
                    val acodec = f.optString("acodec", "none")
                    val size = when {
                        !f.isNull("filesize") -> f.optLong("filesize", -1L)
                        !f.isNull("filesize_approx") -> f.optLong("filesize_approx", -1L)
                        else -> -1L
                    }
                    formats.add(
                        VideoFormat(
                            id = f.optString("format_id", ""),
                            ext = f.optString("ext", ""),
                            height = f.optInt("height", 0),
                            hasVideo = vcodec.isNotEmpty() && vcodec != "none",
                            hasAudio = acodec.isNotEmpty() && acodec != "none",
                            size = size,
                            note = f.optString("format_note", "")
                        )
                    )
                }
            }
            // Best first: video by height desc, then combined, then audio.
            formats.sortWith(
                compareByDescending<VideoFormat> { it.hasVideo }
                    .thenByDescending { it.height }
                    .thenByDescending { it.size }
            )
            FormatList(
                ok = formats.isNotEmpty(),
                title = root.optString("title", ""),
                formats = formats,
                error = if (formats.isEmpty()) "No formats found on that page" else ""
            )
        } catch (e: Exception) {
            FormatList(false, error = "Could not parse yt-dlp's answer")
        }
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
        formatId: String = "",
        audioOnly: Boolean = false,
        audioFormat: String = "",
        onProgress: (Progress) -> Unit
    ): Outcome {
        if (!folder.exists()) folder.mkdirs()
        val request = YoutubeDLRequest(url)
        request.addOption("--no-playlist")
        request.addOption("-f", selectorFor(formatId, audioOnly, quality))
        if (audioOnly) {
            // Keep the original stream, or convert to MP3 with the bundled
            // ffmpeg when the user picked MP3.
            request.addOption("--extract-audio")
            if (audioFormat == "mp3") {
                request.addOption("--audio-format", "mp3")
                request.addOption("--audio-quality", "0")
            }
        }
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
