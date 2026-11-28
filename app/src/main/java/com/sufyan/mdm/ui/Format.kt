package com.sufyan.mdm.ui

import java.text.DateFormat
import java.util.Date

/** "45.0 MB" style formatting; negative (unknown) renders as an em dash. */
fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "—"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (unit == 0) "$bytes B" else String.format("%.1f %s", value, units[unit])
}

fun formatSpeed(bytesPerSec: Long): String = "${formatBytes(bytesPerSec)}/s"

/** "~3 min left" style ETA; null when it can't be estimated. */
fun formatEta(sizeBytes: Long, downloadedBytes: Long, speedBytesPerSec: Long): String? {
    if (sizeBytes <= 0 || speedBytesPerSec <= 0) return null
    val remaining = sizeBytes - downloadedBytes
    if (remaining <= 0) return null
    val seconds = remaining / speedBytesPerSec
    return "~${formatDuration(seconds)} left"
}

/** Compact duration: "45 s", "3 min", "1 h 12 min", "2 d 3 h". */
fun formatDuration(totalSeconds: Long): String {
    if (totalSeconds < 60) return "$totalSeconds s"
    val minutes = totalSeconds / 60
    if (minutes < 60) return "$minutes min"
    val hours = minutes / 60
    if (hours < 24) {
        val m = minutes % 60
        return if (m > 0) "$hours h $m min" else "$hours h"
    }
    val days = hours / 24
    val h = hours % 24
    return if (h > 0) "$days d $h h" else "$days d"
}

/** "28 Nov 2026, 21:34" style timestamp; em dash for unset (0). */
fun formatDateTime(epochMs: Long): String {
    if (epochMs <= 0) return "—"
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        .format(Date(epochMs))
}
