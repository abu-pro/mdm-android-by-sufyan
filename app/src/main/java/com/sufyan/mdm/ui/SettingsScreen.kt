package com.sufyan.mdm.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.sufyan.mdm.BatteryOptimization
import com.sufyan.mdm.SettingsPrefs

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences(SettingsPrefs.NAME, Context.MODE_PRIVATE)
    }
    var kbText by remember {
        val stored = prefs.getLong(SettingsPrefs.KEY_DEFAULT_LIMIT_KB, 0L)
        mutableStateOf(if (stored > 0) stored.toString() else "")
    }
    var savedNote by remember { mutableStateOf("") }

    var batteryExempt by remember { mutableStateOf(BatteryOptimization.isIgnoring(context)) }
    var autoResume by remember {
        mutableStateOf(prefs.getBoolean(SettingsPrefs.KEY_AUTO_RESUME, false))
    }
    var autoExport by remember {
        mutableStateOf(prefs.getBoolean(SettingsPrefs.KEY_AUTO_EXPORT, false))
    }

    // The battery-exemption dialog happens outside the app; re-check on resume.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryExempt = BatteryOptimization.isIgnoring(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Default speed limit", style = MaterialTheme.typography.titleMedium)
        Text(
            "Applied to new downloads. Existing downloads keep their own limit.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = kbText,
            onValueChange = {
                kbText = it.filter { c -> c.isDigit() }
                savedNote = ""
            },
            label = { Text("KB/s (blank or 0 = unlimited)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = {
                prefs.edit()
                    .putLong(SettingsPrefs.KEY_DEFAULT_LIMIT_KB, kbText.toLongOrNull() ?: 0L)
                    .apply()
                savedNote = "Saved."
            }
        ) {
            Text("Save")
        }
        if (savedNote.isNotEmpty()) {
            Text(savedNote, style = MaterialTheme.typography.bodySmall)
        }

        HorizontalDivider()

        Text("Default connections", style = MaterialTheme.typography.titleMedium)
        Text(
            "Max simultaneous connections for new downloads. The engine " +
                "opens fewer for small files; Default is its own choice (8).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        var defaultConnections by remember {
            mutableStateOf(prefs.getInt(SettingsPrefs.KEY_DEFAULT_CONNECTIONS, 0))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((value, label) in listOf(
                0 to "Default", 1 to "1", 4 to "4", 8 to "8", 16 to "16", 32 to "32"
            )) {
                FilterChip(
                    selected = defaultConnections == value,
                    onClick = {
                        defaultConnections = value
                        prefs.edit()
                            .putInt(SettingsPrefs.KEY_DEFAULT_CONNECTIONS, value)
                            .apply()
                    },
                    label = { Text(label) }
                )
            }
        }

        HorizontalDivider()

        Text("Video quality", style = MaterialTheme.typography.titleMedium)
        Text(
            "Highest quality yt-dlp may fetch for Video downloads. Separate " +
                "video and audio streams are merged with ffmpeg.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        var videoQuality by remember {
            mutableStateOf(prefs.getString(SettingsPrefs.KEY_VIDEO_QUALITY, "720") ?: "720")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((value, label) in listOf(
                "360" to "360p", "720" to "720p", "best" to "Best"
            )) {
                FilterChip(
                    selected = videoQuality == value,
                    onClick = {
                        videoQuality = value
                        prefs.edit()
                            .putString(SettingsPrefs.KEY_VIDEO_QUALITY, value)
                            .apply()
                    },
                    label = { Text(label) }
                )
            }
        }

        HorizontalDivider()

        Text("Background downloads", style = MaterialTheme.typography.titleMedium)
        Text(
            if (batteryExempt) {
                "Battery: unrestricted — downloads can keep running in the background."
            } else {
                "Battery optimization is ON for this app — Android may stop " +
                    "downloads when the app is in the background."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!batteryExempt) {
            Button(
                onClick = {
                    context.startActivity(BatteryOptimization.requestIntent(context))
                }
            ) {
                Text("Allow unrestricted battery use")
            }
        }

        HorizontalDivider()

        Text("Automation", style = MaterialTheme.typography.titleMedium)
        ToggleRow(
            title = "Auto-resume after restart",
            subtitle = "Resume paused downloads automatically when the phone restarts.",
            checked = autoResume,
            onCheckedChange = {
                autoResume = it
                prefs.edit().putBoolean(SettingsPrefs.KEY_AUTO_RESUME, it).apply()
            }
        )
        ToggleRow(
            title = "Auto-export completed files",
            subtitle = "Copy every finished download into the public Download folder.",
            checked = autoExport,
            onCheckedChange = {
                autoExport = it
                prefs.edit().putBoolean(SettingsPrefs.KEY_AUTO_EXPORT, it).apply()
            }
        )

        HorizontalDivider()

        Text("Engine", style = MaterialTheme.typography.titleMedium)
        InfoRow("Connections per download", "Pick per download (default 8)")
        InfoRow("Max connections (engine hard cap)", "128")
        InfoRow("Download engine", "mdm-engine (Rust), via JNI bridge")
        InfoRow("Torrent engine", "mdm-torrent (librqbit), via JNI bridge")
        InfoRow("Video engine", "yt-dlp + ffmpeg (youtube-dl-android)")
        InfoRow("App version", "0.4.0")
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
