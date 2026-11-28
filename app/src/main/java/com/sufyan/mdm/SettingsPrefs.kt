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

    // ---- Feature Round (v1.1.0) ----

    /** Max downloads running at once; 0 = unlimited. Extra adds wait as Queued. */
    const val KEY_MAX_SIMULTANEOUS = "max_simultaneous_downloads"

    /** Global combined speed cap for HTTP downloads, in KB/s; 0 = no cap. */
    const val KEY_GLOBAL_CAP_KB = "global_speed_cap_kb"

    /** Pause/hold downloads while the connection is metered (mobile data). Default OFF. */
    const val KEY_WIFI_ONLY = "wifi_only_downloads"

    /** Scheduler: start waiting/paused downloads at a set time of day. Default OFF. */
    const val KEY_SCHEDULE_ENABLED = "schedule_enabled"
    const val KEY_SCHEDULE_HOUR = "schedule_hour"
    const val KEY_SCHEDULE_MINUTE = "schedule_minute"

    /** Auto-retry failed downloads with backoff. Default OFF. */
    const val KEY_AUTO_RETRY = "auto_retry_failed"

    /** Extract every finished archive automatically. Default OFF. */
    const val KEY_AUTO_EXTRACT_ALL = "auto_extract_all"

    /** Real-Debrid API token. Stored only in these prefs; never logged or sent anywhere else. */
    const val KEY_DEBRID_TOKEN = "realdebrid_token"

    /** Default User-Agent applied to new HTTP downloads that set none of their own. */
    const val KEY_DEFAULT_UA = "default_user_agent"

    /** The last clipboard link the app offered to add (so it asks once per link). */
    const val KEY_LAST_CLIP_OFFER = "last_clipboard_offer"
}
