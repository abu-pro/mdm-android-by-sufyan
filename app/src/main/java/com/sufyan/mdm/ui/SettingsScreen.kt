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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.sufyan.mdm.BatteryOptimization
import com.sufyan.mdm.Debrid
import com.sufyan.mdm.Scheduler
import com.sufyan.mdm.SettingsPrefs
import kotlinx.coroutines.launch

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

        Text("Simultaneous downloads", style = MaterialTheme.typography.titleMedium)
        Text(
            "How many downloads run at once. Extra downloads wait in the " +
                "list as Queued and start as slots free up.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        var maxSimultaneous by remember {
            mutableStateOf(prefs.getInt(SettingsPrefs.KEY_MAX_SIMULTANEOUS, 0))
        }
        OptionSelector(
            options = listOf(
                0 to "Unlimited",
                1 to "1", 2 to "2", 3 to "3", 4 to "4", 6 to "6", 8 to "8"
            ),
            selected = maxSimultaneous,
            onSelect = { value ->
                maxSimultaneous = value
                prefs.edit()
                    .putInt(SettingsPrefs.KEY_MAX_SIMULTANEOUS, value)
                    .apply()
            }
        )

        HorizontalDivider()

        Text("Total speed cap", style = MaterialTheme.typography.titleMedium)
        Text(
            "One ceiling shared by all HTTP downloads together (split " +
                "evenly between them). Video downloads take it at start; " +
                "torrents are not covered. Per-download limits still apply " +
                "underneath it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        var capText by remember {
            val stored = prefs.getLong(SettingsPrefs.KEY_GLOBAL_CAP_KB, 0L)
            mutableStateOf(if (stored > 0) stored.toString() else "")
        }
        OutlinedTextField(
            value = capText,
            onValueChange = { capText = it.filter { c -> c.isDigit() } },
            label = { Text("Total KB/s (blank or 0 = no cap)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = {
                prefs.edit()
                    .putLong(SettingsPrefs.KEY_GLOBAL_CAP_KB, capText.toLongOrNull() ?: 0L)
                    .apply()
                savedNote = "Saved."
            }
        ) {
            Text("Save cap")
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
        OptionSelector(
            options = CONNECTION_OPTIONS,
            selected = defaultConnections,
            onSelect = { value ->
                defaultConnections = value
                prefs.edit()
                    .putInt(SettingsPrefs.KEY_DEFAULT_CONNECTIONS, value)
                    .apply()
            }
        )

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
        OptionSelector(
            options = VIDEO_QUALITY_OPTIONS,
            selected = videoQuality,
            onSelect = { value ->
                videoQuality = value
                prefs.edit()
                    .putString(SettingsPrefs.KEY_VIDEO_QUALITY, value)
                    .apply()
            }
        )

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
        var wifiOnly by remember {
            mutableStateOf(prefs.getBoolean(SettingsPrefs.KEY_WIFI_ONLY, false))
        }
        ToggleRow(
            title = "Wi-Fi only",
            subtitle = "Hold downloads while the connection is metered (mobile " +
                "data). Running downloads pause and resume by themselves " +
                "when an unmetered connection returns.",
            checked = wifiOnly,
            onCheckedChange = {
                wifiOnly = it
                prefs.edit().putBoolean(SettingsPrefs.KEY_WIFI_ONLY, it).apply()
            }
        )
        var autoRetry by remember {
            mutableStateOf(prefs.getBoolean(SettingsPrefs.KEY_AUTO_RETRY, false))
        }
        ToggleRow(
            title = "Auto-retry failed downloads",
            subtitle = "Retry a failed download automatically with growing " +
                "pauses (30 s up to 8 min, at most 5 times).",
            checked = autoRetry,
            onCheckedChange = {
                autoRetry = it
                prefs.edit().putBoolean(SettingsPrefs.KEY_AUTO_RETRY, it).apply()
            }
        )
        var autoExtractAll by remember {
            mutableStateOf(prefs.getBoolean(SettingsPrefs.KEY_AUTO_EXTRACT_ALL, false))
        }
        ToggleRow(
            title = "Auto-extract archives",
            subtitle = "Extract every finished zip / tar / tar.gz download " +
                "into a folder beside it. (Per-download choice exists too.)",
            checked = autoExtractAll,
            onCheckedChange = {
                autoExtractAll = it
                prefs.edit().putBoolean(SettingsPrefs.KEY_AUTO_EXTRACT_ALL, it).apply()
            }
        )

        HorizontalDivider()

        Text("Scheduler", style = MaterialTheme.typography.titleMedium)
        Text(
            "Start everything waiting or paused at a set time every day — " +
                "the overnight-downloads preset. The start can land a few " +
                "minutes late while the phone dozes.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        var scheduleOn by remember {
            mutableStateOf(prefs.getBoolean(SettingsPrefs.KEY_SCHEDULE_ENABLED, false))
        }
        ToggleRow(
            title = "Start downloads at a set time",
            subtitle = "Daily, at the time below.",
            checked = scheduleOn,
            onCheckedChange = {
                scheduleOn = it
                prefs.edit().putBoolean(SettingsPrefs.KEY_SCHEDULE_ENABLED, it).apply()
                Scheduler.arm(context)
            }
        )
        if (scheduleOn) {
            var schedHour by remember {
                mutableStateOf(prefs.getInt(SettingsPrefs.KEY_SCHEDULE_HOUR, 2))
            }
            var schedMinute by remember {
                mutableStateOf(prefs.getInt(SettingsPrefs.KEY_SCHEDULE_MINUTE, 0))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Hour", style = MaterialTheme.typography.bodySmall)
                    OptionSelector(
                        options = (0..23).map { h -> h to String.format("%02d", h) },
                        selected = schedHour,
                        onSelect = { value ->
                            schedHour = value
                            prefs.edit()
                                .putInt(SettingsPrefs.KEY_SCHEDULE_HOUR, value)
                                .apply()
                            Scheduler.arm(context)
                        }
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text("Minute", style = MaterialTheme.typography.bodySmall)
                    OptionSelector(
                        options = listOf(0, 15, 30, 45).map { m ->
                            m to String.format("%02d", m)
                        },
                        selected = schedMinute,
                        onSelect = { value ->
                            schedMinute = value
                            prefs.edit()
                                .putInt(SettingsPrefs.KEY_SCHEDULE_MINUTE, value)
                                .apply()
                            Scheduler.arm(context)
                        }
                    )
                }
            }
        }

        HorizontalDivider()

        Text("Real-Debrid", style = MaterialTheme.typography.titleMedium)
        Text(
            "With an API token from your Real-Debrid account, links from " +
                "file hosts it supports (Rapidgator, Nitroflare, 1fichier, …) " +
                "are unlocked automatically and downloaded directly. The " +
                "token is stored only on this phone and sent only to " +
                "Real-Debrid.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val settingsScope = rememberCoroutineScope()
        var debridToken by remember {
            mutableStateOf(prefs.getString(SettingsPrefs.KEY_DEBRID_TOKEN, "") ?: "")
        }
        var debridNote by remember { mutableStateOf("") }
        OutlinedTextField(
            value = debridToken,
            onValueChange = { debridToken = it.trim(); debridNote = "" },
            label = { Text("API token (blank = off)") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    prefs.edit()
                        .putString(SettingsPrefs.KEY_DEBRID_TOKEN, debridToken)
                        .apply()
                    debridNote = "Saved."
                }
            ) {
                Text("Save token")
            }
            Button(
                enabled = debridToken.isNotBlank(),
                onClick = {
                    debridNote = "Checking…"
                    val token = debridToken
                    settingsScope.launch {
                        val account = Debrid.user(token)
                        debridNote = if (account.ok) {
                            "Connected: ${account.username}" +
                                if (account.premium) " (premium)" else " (free account)"
                        } else {
                            account.error
                        }
                    }
                }
            ) {
                Text("Test")
            }
        }
        if (debridNote.isNotEmpty()) {
            Text(debridNote, style = MaterialTheme.typography.bodySmall)
        }

        HorizontalDivider()

        Text("Default User-Agent", style = MaterialTheme.typography.titleMedium)
        Text(
            "Sent with new downloads that don't set their own (some hosts " +
                "only serve particular browsers). Blank = the engine's own.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        var defaultUa by remember {
            mutableStateOf(prefs.getString(SettingsPrefs.KEY_DEFAULT_UA, "") ?: "")
        }
        OutlinedTextField(
            value = defaultUa,
            onValueChange = { defaultUa = it },
            label = { Text("User-Agent (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = {
                prefs.edit()
                    .putString(SettingsPrefs.KEY_DEFAULT_UA, defaultUa.trim())
                    .apply()
                savedNote = "Saved."
            }
        ) {
            Text("Save")
        }

        HorizontalDivider()

        Text("Engine", style = MaterialTheme.typography.titleMedium)
        InfoRow("Connections per download", "Pick per download (default 8)")
        InfoRow("Max connections (engine hard cap)", "128")
        InfoRow("Download engine", "mdm-engine (Rust), via JNI bridge")
        InfoRow("Torrent engine", "mdm-torrent (librqbit), via JNI bridge")
        InfoRow("Video engine", "yt-dlp + ffmpeg (youtube-dl-android)")
        InfoRow("App version", "1.1.0")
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
