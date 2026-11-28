package com.sufyan.mdm

import android.app.Application
import android.util.Log
import com.sufyan.mdmbridge.NativeBridge
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Owns the single [DownloadManager] for the whole process, so the UI, the
 * foreground service and the boot receiver all share one orchestration layer
 * (and one persisted record list).
 */
class MdmApplication : Application() {

    lateinit var downloadManager: DownloadManager
        private set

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
        // Keep the bundled yt-dlp fresh: sites break old extractors often.
        // Runtime-only (never at build time), best effort, off the main thread.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val status = YoutubeDL.getInstance().updateYoutubeDL(this@MdmApplication)
                Log.i(TAG, "yt-dlp update: $status")
            } catch (t: Throwable) {
                Log.w(TAG, "yt-dlp update failed (bundled version still usable)", t)
            }
        }

        Notifications.createChannels(this)
        downloadManager = DownloadManager(this)
    }

    private companion object {
        const val TAG = "MdmApp"
    }
}
