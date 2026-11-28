package com.sufyan.mdm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.Calendar

/**
 * The simple scheduler (comparison item C3, mobile form): at a user-set
 * time of day, start everything waiting or paused — the "download
 * overnight" preset. One daily alarm via AlarmManager
 * (setAndAllowWhileIdle: no exact-alarm permission needed; the start may
 * land a few minutes late under Doze, which is fine for overnight runs).
 */
object Scheduler {

    const val ACTION_FIRE = "com.sufyan.mdm.action.SCHEDULE_FIRE"
    private const val REQUEST_CODE = 4711

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(SettingsPrefs.KEY_SCHEDULE_ENABLED, false)

    /** (Re)arm the daily alarm from the current settings; no-op when disabled. */
    fun arm(context: Context) {
        if (!isEnabled(context)) {
            cancel(context)
            return
        }
        val p = prefs(context)
        val hour = p.getInt(SettingsPrefs.KEY_SCHEDULE_HOUR, 2)
        val minute = p.getInt(SettingsPrefs.KEY_SCHEDULE_MINUTE, 0)
        val trigger = nextTriggerMillis(hour, minute, System.currentTimeMillis())
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pendingIntent(context))
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pendingIntent(context))
    }

    /** The next local [hour]:[minute] strictly after [now] (today or tomorrow). */
    fun nextTriggerMillis(hour: Int, minute: Int, now: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ScheduleReceiver::class.java).setAction(ACTION_FIRE)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(SettingsPrefs.NAME, Context.MODE_PRIVATE)
}

/** Fired by the scheduler alarm: start the queue, then re-arm for tomorrow. */
class ScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Scheduler.ACTION_FIRE) return
        val app = context.applicationContext as? MdmApplication ?: return
        // Start the foreground service first so the process stays alive
        // while the downloads it is about to resume run.
        DownloadService.start(context)
        app.downloadManager.startAllWaiting()
        Scheduler.arm(context) // daily: re-arm for the next day
    }
}
