package com.sufyan.mdm

/**
 * Desktop-style categories (comparison item B1, mobile form): a download's
 * category is derived from its kind and file type — Torrents and Videos by
 * kind, the rest by file extension. Used for the list filter chips; nothing
 * is persisted, the category always follows the record's current name/kind
 * (a torrent's real name only arrives with its metadata).
 */
object Categories {
    const val GENERAL = "General"
    const val COMPRESSED = "Compressed"
    const val DOCUMENTS = "Documents"
    const val MUSIC = "Music"
    const val PROGRAMS = "Programs"
    const val VIDEO = "Video"
    const val IMAGES = "Images"
    const val TORRENTS = "Torrents"

    /** Filter-chip order on the downloads screen. */
    val ALL = listOf(GENERAL, VIDEO, MUSIC, DOCUMENTS, COMPRESSED, PROGRAMS, IMAGES, TORRENTS)

    fun of(record: DownloadRecord): String = when (record.kind) {
        DlKind.TORRENT -> TORRENTS
        DlKind.VIDEO -> VIDEO
        else -> byExtension(LinkRouting.extensionOf(record.fileName))
    }

    fun byExtension(ext: String): String = when (ext) {
        "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst", "lz4",
        "cab", "arj" -> COMPRESSED
        "mp3", "m4a", "wav", "flac", "ogg", "opus", "aac", "wma", "aiff",
        "mid", "midi" -> MUSIC
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods",
        "odp", "epub", "mobi", "azw3", "txt", "md", "rtf", "csv", "json",
        "xml" -> DOCUMENTS
        "apk", "aab", "xapk", "exe", "msi", "dmg", "iso", "img", "deb",
        "rpm", "jar", "gguf", "safetensors", "onnx", "bin" -> PROGRAMS
        "mp4", "mkv", "webm", "avi", "mov", "wmv", "flv", "mpg", "mpeg",
        "m4v", "3gp", "ts", "m2ts" -> VIDEO
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "avif",
        "heic" -> IMAGES
        else -> GENERAL
    }
}
