package com.sufyan.mdm

import android.app.Application
import android.util.Log
import com.sufyan.mdmbridge.NativeBridge
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File

/**
 * Owns the single [DownloadManager] for the whole process, so the UI, the
 * foreground service and the boot receiver all share one orchestration layer
 * (and one persisted record list).
 */
class MdmApplication : Application() {

    lateinit var downloadManager: DownloadManager
        private set

    /**
     * A link handed to the app from outside (share sheet / "Open with"):
     * MainActivity drops it here, the downloads screen picks it up and
     * opens the Add dialog prefilled (or offers the torrent for magnets).
     */
    val pendingLink = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    fun consumePendingLink(): String? {
        val value = pendingLink.value
        pendingLink.value = null
        return value
    }

    override fun onCreate() {
        super.onCreate()

        // Hand the application Context to rustls-platform-verifier before any
        // download or probe runs (required by the bridge's TLS stack).
        try {
            NativeBridge.nativeInitTls(this)
        } catch (t: Throwable) {
            Log.e(TAG, "nativeInitTls failed", t)
        }

        // Video engine: unpack the embedded Python + yt-dlp and the ffmpeg
        // binary (youtube-dl-android). Failures here only disable the Video
        // add mode; the other engines are unaffected.
        //
        // INVARIANT (Fix Round 1): the yt-dlp that runs is always the one
        // bundled with the library (0.18.1: yt-dlp 2025.11.12 on embedded
        // Python 3.12 — a pair upstream ships together). The app must NEVER
        // call updateYoutubeDL: v1.0.0 did, and the runtime update fetched
        // a yt-dlp requiring Python 3.11+ while the old library embedded
        // Python 3.8, bricking video downloads with an ImportError.
        // The library only copies the bundled yt-dlp out of the APK when
        // the extracted file is missing, so delete any previously extracted
        // (possibly auto-updated) copy first — init then restores the
        // bundled one. A 3 MB copy at startup; correctness is worth it.
        deleteExtractedYtdlp()
        try {
            YoutubeDL.getInstance().init(this)
        } catch (t: Throwable) {
            Log.e(TAG, "YoutubeDL init failed", t)
        }
        try {
            FFmpeg.getInstance().init(this)
        } catch (t: Throwable) {
            Log.e(TAG, "FFmpeg init failed", t)
        }

        Notifications.createChannels(this)
        downloadManager = DownloadManager(this)
    }

    /**
     * Remove the extracted yt-dlp binary (library layout:
     * `<base>/youtubedl-android/yt-dlp/yt-dlp`) so YoutubeDL.init re-copies
     * the bundled one from the APK. Both historical base dirs are checked:
     * noBackupFilesDir (current) and filesDir (older library versions).
     */
    private fun deleteExtractedYtdlp() {
        val rel = "youtubedl-android/yt-dlp/yt-dlp"
        for (base in listOf(noBackupFilesDir, filesDir)) {
            try {
                val f = File(base, rel)
                if (f.exists() && f.delete()) {
                    Log.i(TAG, "Removed extracted yt-dlp at ${f.absolutePath} (bundled copy will be restored)")
                }
            } catch (t: Throwable) {
                Log.w(TAG, "yt-dlp cleanup failed for $base", t)
            }
        }
    }

    private companion object {
        const val TAG = "MdmApp"
    }
}
