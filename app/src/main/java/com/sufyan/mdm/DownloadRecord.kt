package com.sufyan.mdm

/** UI-level status of a download. */
object DlStatus {
    const val QUEUED = "queued"
    const val PROBING = "probing"
    const val DOWNLOADING = "downloading"
    const val PAUSED = "paused"
    const val COMPLETED = "completed"
    const val FAILED = "failed"

    /** Statuses in which the engine is (or may be) actively working. */
    val ACTIVE = setOf(QUEUED, PROBING, DOWNLOADING)
}

/** What kind of download a record is (persisted as [DownloadRecord.kind]). */
object DlKind {
    const val HTTP = "http"
    const val TORRENT = "torrent"
    const val VIDEO = "video"
}

/**
 * One download as the app tracks it. Persisted to downloads.json.
 * [nativeId] is only valid for the current process lifetime; it is re-acquired
 * via nativeStart (idempotent per destination) after an app restart.
 *
 * Torrent records ([kind] = [DlKind.TORRENT]): [url] is the source — a magnet
 * link, or the path of the .torrent file the app copied into its own storage.
 * [destPath] starts as the downloads dir and becomes the torrent's own folder
 * once the first snapshot reports it. [upSpeed], [peersLive], [peersSeen] and
 * [uploaded] are live-only torrent figures.
 *
 * Video records ([kind] = [DlKind.VIDEO]): [url] is the video page URL.
 * [destPath] starts as the record's private working folder
 * (downloads/video-<localId>) and becomes the finished file's path on
 * completion. [quality] is the Settings quality cap chosen at add time
 * ("360" / "720" / "best"). Video downloads are run by yt-dlp (VideoEngine),
 * not by the Rust bridge, so [nativeId] is never used for them.
 */
data class DownloadRecord(
    val localId: String,
    var url: String,               // var: "Update link" (J4) repoints a record at a fresh URL
    val headersJson: String = "",
    var destPath: String,
    var fileName: String,
    var status: String = DlStatus.QUEUED,
    var size: Long = -1L,          // total bytes, -1 = unknown
    var downloaded: Long = 0L,     // bytes downloaded so far
    var speed: Long = 0L,          // bytes/sec, live only
    var speedLimit: Long = 0L,     // bytes/sec, 0 = unlimited
    var error: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    var nativeId: Long = -1L,
    val kind: String = DlKind.HTTP,
    var connections: Int = 0,      // max connections, 0 = engine default (8); HTTP only
    var activeConnections: Int = -1, // live connections from the snapshot; -1 = not known yet
    var maxConnections: Int = 0,   // cap reported by the bridge snapshot; 0 = not reported
    var upSpeed: Long = 0L,        // torrent upload bytes/sec, live only
    var uploaded: Long = 0L,       // torrent bytes uploaded, live only
    var peersLive: Int = -1,       // torrent peers connected, -1 = unknown
    var peersSeen: Int = -1,       // torrent peers seen, -1 = unknown
    var quality: String = "",      // video only: "360" / "720" / "best"
    // ---- Feature Round (v1.1.0) additions ----
    var completedAt: Long = 0L,    // epoch ms when the download completed; 0 = not completed
    var autoExtract: Boolean = false, // HTTP only: extract the archive when it completes
    var extractedTo: String = "",  // folder the archive was extracted into ("" = not extracted)
    var retryCount: Int = 0,       // auto-retry attempts already used for the current failure
    var formatId: String = "",     // video only: exact yt-dlp format id; "" = quality-cap selector
    var audioOnly: Boolean = false, // video only: extract audio instead of downloading video
    var audioFormat: String = "",  // video audio-only: "mp3", or "" = original audio stream
    var sourceUrl: String = ""     // debrid: the original host link when [url] is the unrestricted direct link
)
