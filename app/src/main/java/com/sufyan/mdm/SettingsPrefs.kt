package com.sufyan.mdm

/** SharedPreferences keys for app settings (file [NAME]). */
object SettingsPrefs {
    const val NAME = "mdm_settings"
    const val KEY_DEFAULT_LIMIT_KB = "default_speed_limit_kb"

    /** Default max connections for new HTTP downloads; 0 = engine default (8). */
    const val KEY_DEFAULT_CONNECTIONS = "default_connections"

    /** Boot receiver: resume paused downloads automatically after a restart. Default OFF. */
    const val KEY_AUTO_RESUME = "auto_resume_after_restart"

    /** Copy finished files into the public Download folder automatically. Default OFF. */
    const val KEY_AUTO_EXPORT = "auto_export_completed"

    /** The first-download battery-optimization nudge has been shown once. */
    const val KEY_BATTERY_NUDGE_SHOWN = "battery_nudge_shown"

    /** Video quality cap for yt-dlp downloads: "360" / "720" / "best". Default "720". */
    const val KEY_VIDEO_QUALITY = "video_quality"
}
