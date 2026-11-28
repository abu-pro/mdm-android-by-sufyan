package com.sufyan.mdm

import java.io.File
import java.net.URI

/** Where a pasted URL should go: the fast HTTP engine, or yt-dlp. */
enum class LinkRoute { HTTP, VIDEO }

/**
 * Fix Round 1 routing: a pasted video-page link must never "complete" as
 * a saved web page. Decision order for an http(s) URL:
 *
 * 1. Direct file link (known file extension in the path) → HTTP engine,
 *    untouched — zips, mp4s, pdfs and friends stay on the fast path.
 * 2. A well-known video/media host → VIDEO (yt-dlp).
 * 3. Anything else (a page URL with no file extension) → VIDEO as well:
 *    yt-dlp supports 1000+ sites and is the real authority on whether a
 *    page holds a downloadable video; if it finds nothing, its own clear
 *    error is what the record shows — never a saved web page.
 *
 * The HTTP completion guard in DownloadManager is the safety net behind
 * this: a finished HTTP download whose bytes are an HTML page (and whose
 * URL was not a direct file link) is marked Failed, not Completed.
 */
object LinkRouting {

    /** Host suffixes of well-known video/media page sites (subdomains match). */
    private val VIDEO_HOST_SUFFIXES = listOf(
        "youtube.com", "youtu.be", "youtube-nocookie.com",
        "vimeo.com", "dailymotion.com", "dai.ly",
        "tiktok.com", "instagram.com",
        "facebook.com", "fb.watch", "fb.com",
        "twitter.com", "x.com",
        "twitch.tv", "streamable.com",
        "bilibili.com", "b23.tv", "nicovideo.jp", "nico.ms",
        "soundcloud.com", "mixcloud.com", "bandcamp.com",
        "rumble.com", "bitchute.com", "odysee.com",
        "vk.com", "ok.ru", "rutube.ru",
        "youku.com", "iqiyi.com", "weibo.com",
        "reddit.com", "v.redd.it",
        "loom.com", "aparat.com", "vevo.com", "d.tube",
        "archive.org", "vidio.com", "veoh.com", "wistia.com"
    )

    /**
     * Extensions that mark a URL as a direct file link. Page extensions
     * (html, htm, php, asp, aspx, jsp) are deliberately absent.
     */
    private val DIRECT_FILE_EXTENSIONS = setOf(
        "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst", "lz4",
        "apk", "aab", "xapk", "exe", "msi", "dmg", "iso", "img", "deb", "rpm",
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "odt", "ods", "odp", "epub", "mobi", "azw3", "cbz", "cbr",
        "mp4", "mkv", "webm", "avi", "mov", "wmv", "flv", "mpg", "mpeg",
        "m4v", "3gp", "ts", "m2ts",
        "mp3", "m4a", "wav", "flac", "ogg", "opus", "aac", "wma",
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "avif", "heic",
        "torrent", "nzb", "json", "xml", "csv", "txt", "md",
        "jar", "gguf", "safetensors", "onnx", "bin"
    )

    /** Containers that count as "a real video file" for a finished video download. */
    val VIDEO_FILE_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mov", "avi", "flv", "wmv",
        "mpg", "mpeg", "m4v", "3gp", "ts", "m2ts"
    )

    val AUDIO_FILE_EXTENSIONS = setOf(
        "mp3", "m4a", "opus", "ogg", "wav", "flac", "aac", "wma", "aiff"
    )

    val IMAGE_FILE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "avif"
    )

    fun route(rawUrl: String): LinkRoute {
        val url = rawUrl.trim()
        if (!url.startsWith("http://", ignoreCase = true) &&
            !url.startsWith("https://", ignoreCase = true)
        ) {
            return LinkRoute.HTTP
        }
        if (hasDirectFileExtension(url)) return LinkRoute.HTTP
        // Known video host or any other page-like URL: yt-dlp decides.
        return LinkRoute.VIDEO
    }

    fun isVideoHost(rawUrl: String): Boolean {
        val host = hostOf(rawUrl) ?: return false
        return VIDEO_HOST_SUFFIXES.any { host == it || host.endsWith(".$it") }
    }

    fun hasDirectFileExtension(rawUrl: String): Boolean {
        val path = try {
            URI(rawUrl.trim()).path
        } catch (e: Exception) {
            null
        } ?: return false
        val lastSegment = path.substringAfterLast('/')
        return extensionOf(lastSegment) in DIRECT_FILE_EXTENSIONS
    }

    fun hostOf(rawUrl: String): String? = try {
        URI(rawUrl.trim()).host?.lowercase()
    } catch (e: Exception) {
        null
    }

    fun extensionOf(name: String): String =
        name.substringAfterLast('.', "").lowercase()

    /**
     * Sniff a downloaded file's first bytes: does it look like an HTML
     * page? Tolerant of a BOM and leading whitespace; an XHTML page
     * (an `<?xml` prolog with an <html> root) also counts.
     */
    fun isWebPageFile(file: File): Boolean {
        return try {
            if (!file.isFile || file.length() == 0L) return false
            val buf = ByteArray(1024)
            val read = file.inputStream().use { it.read(buf) }
            if (read <= 0) return false
            val text = String(buf, 0, read, Charsets.UTF_8)
                .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                .lowercase()
            text.startsWith("<!doctype html") ||
                text.startsWith("<html") ||
                (text.startsWith("<?xml") && text.contains("<html"))
        } catch (e: Exception) {
            false
        }
    }
}
