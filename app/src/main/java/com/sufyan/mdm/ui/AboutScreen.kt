package com.sufyan.mdm.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp

@Composable
fun AboutScreen() {
    val context = LocalContext.current
    val repoUrl = "https://github.com/anefzaoui/misterdownloadmanager"

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("MDM by Sufyan", style = MaterialTheme.typography.headlineSmall)
        Text(
            "A multi-connection download manager for Android, powered by the " +
                "Mister Download Manager Rust engine — with torrent support " +
                "and yt-dlp video downloads.",
            style = MaterialTheme.typography.bodyMedium
        )

        Text("Credits", style = MaterialTheme.typography.titleMedium)
        // Exact attribution required by the project's credit arrangement / GPL-3.0.
        Text(
            "Based on Mister Download Manager by Ahmed Nefzaoui — licensed under GPL-3.0",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            repoUrl,
            style = MaterialTheme.typography.bodyMedium.copy(
                color = MaterialTheme.colorScheme.primary,
                textDecoration = TextDecoration.Underline
            ),
            modifier = Modifier.clickable {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(repoUrl)))
            }
        )
        Text(
            "Android port by Sufyan",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "Video downloads powered by yt-dlp, via the youtube-dl-android library.",
            style = MaterialTheme.typography.bodyMedium
        )
    }
}
