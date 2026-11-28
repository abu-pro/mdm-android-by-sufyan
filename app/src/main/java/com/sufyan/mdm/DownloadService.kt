package com.sufyan.mdm

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.sufyan.mdm.ui.formatSpeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service that owns download orchestration while any download is
 * active. The engine-facing work stays in [DownloadManager] (held by
 * [MdmApplication]); this service observes its record flow to drive the
 * progress notification, post completion notifications, run auto-export, and
 * stop itself when nothing is active anymore.
 */
class DownloadService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var observeJob: Job? = null

    /** Last status seen per localId, to detect completion transitions. */
    private val prevStatuses = HashMap<String, String>()
    private var lastProgressUpdateMs = 0L
    private var isForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService() contract: go foreground immediately.
        goForeground(
            Notifications.progressNotification(
                this, activeCount = 0, percent = null, line = "Preparing downloads…"
            )
        )
        observeDownloads()
        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------------

    private fun observeDownloads() {
        if (observeJob?.isActive == true) return
        val manager = (application as MdmApplication).downloadManager
        observeJob = serviceScope.launch {
            manager.records.collect { list ->
                // Completion transitions first (also fires auto-export), so a
                // download that finishes is reported even as the service stops.
                for (record in list) {
                    val prev = prevStatuses[record.localId]
                    if (prev != null && prev != DlStatus.COMPLETED &&
                        record.status == DlStatus.COMPLETED
                    ) {
                        onDownloadCompleted(record)
                    }
                    prevStatuses[record.localId] = record.status
                }
                prevStatuses.keys.retainAll(list.map { it.localId }.toSet())

                val active = list.filter { it.status in DlStatus.ACTIVE }
                if (active.isEmpty()) {
                    if (isForeground) {
                        @Suppress("DEPRECATION")
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        isForeground = false
                    }
                    stopSelf()
                } else {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastProgressUpdateMs >= PROGRESS_UPDATE_MS) {
                        lastProgressUpdateMs = now
                        goForeground(buildProgressNotification(active))
                    }
                }
            }
        }
    }

    private fun buildProgressNotification(active: List<DownloadRecord>): Notification {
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
        val line = buildString {
            append("${active.size} active • ${formatSpeed(totalSpeed)}")
            if (percent != null) append(" • $percent%")
        }
        return Notifications.progressNotification(this, active.size, percent, line)
    }

    private fun onDownloadCompleted(record: DownloadRecord) {
        try {
            NotificationManagerCompat.from(this).notify(
                Notifications.completionId(record.localId),
                Notifications.completionNotification(this, record)
            )
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted — the completion is still in the list.
            Log.w(TAG, "Completion notification suppressed", e)
        }

        val prefs = getSharedPreferences(SettingsPrefs.NAME, Context.MODE_PRIVATE)
        // Torrents finish into a folder of files, not one exportable file.
        if (record.kind != DlKind.TORRENT &&
            prefs.getBoolean(SettingsPrefs.KEY_AUTO_EXPORT, false)
        ) {
            serviceScope.launch {
                val result = Exporter.exportToPublicDownloads(this@DownloadService, record)
                Log.i(TAG, "Auto-export ${record.fileName}: ${result.message}")
            }
        }

        // Feature Round: auto-extract a finished archive (per-download
        // choice, or the Settings-wide toggle).
        if (record.kind == DlKind.HTTP &&
            (record.autoExtract || prefs.getBoolean(SettingsPrefs.KEY_AUTO_EXTRACT_ALL, false)) &&
            ArchiveExtractor.isSupportedArchive(record.fileName)
        ) {
            val manager = (application as MdmApplication).downloadManager
            serviceScope.launch {
                val result = manager.extractArchive(record)
                Log.i(TAG, "Auto-extract ${record.fileName}: ${result.message}")
            }
        }
    }

    private fun goForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                Notifications.PROGRESS_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(Notifications.PROGRESS_ID, notification)
        }
        isForeground = true
    }

    companion object {
        private const val TAG = "MdmService"
        private const val PROGRESS_UPDATE_MS = 900L

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, DownloadService::class.java)
            )
        }
    }
}
