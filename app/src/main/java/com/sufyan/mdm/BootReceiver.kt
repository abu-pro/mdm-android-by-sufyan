package com.sufyan.mdm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * After a reboot, restores persisted unfinished downloads. The
 * [DownloadManager] (created in [MdmApplication.onCreate], which runs before
 * this receiver) has already re-registered them in the paused state — nothing
 * downloads on boot unless the user enabled "Auto-resume after restart".
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        // The daily scheduler alarm does not survive a reboot: re-arm it.
        Scheduler.arm(context)
        val app = context.applicationContext as? MdmApplication ?: return
        val manager = app.downloadManager
        if (!manager.hasUnfinished()) return

        DownloadService.start(context)

        val prefs = context.getSharedPreferences(SettingsPrefs.NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(SettingsPrefs.KEY_AUTO_RESUME, false)) {
            // Runs before the service's onStartCommand (same main looper), so
            // the service sees active downloads and stays in the foreground.
            manager.resumeUnfinished()
        }
    }
}
