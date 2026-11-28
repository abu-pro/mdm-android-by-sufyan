package com.sufyan.mdm

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.sufyan.mdm.ui.AppRoot
import com.sufyan.mdm.ui.MdmTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The manager (and the bridge's TLS init) live in MdmApplication so
        // the foreground service and boot receiver share the same instance.
        val app = application as MdmApplication
        val downloadManager = app.downloadManager

        handleIncomingIntent(intent, app)

        setContent {
            MdmTheme {
                AppRoot(downloadManager)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent, application as MdmApplication)
    }

    /**
     * Share-sheet / "Open with MDM" capture (Feature Round): a shared text
     * or a magnet: VIEW intent becomes a pending link the downloads screen
     * offers in the Add dialog — nothing is downloaded without the user
     * confirming there.
     */
    private fun handleIncomingIntent(intent: Intent?, app: MdmApplication) {
        if (intent == null) return
        val candidate: String? = when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                when {
                    text.startsWith("magnet:?", ignoreCase = true) -> text
                    else -> LinkGrabber.extractUrls(text).firstOrNull()
                }
            }
            Intent.ACTION_VIEW -> {
                val data = intent.dataString?.trim().orEmpty()
                data.takeIf {
                    it.startsWith("magnet:?", ignoreCase = true) ||
                        it.startsWith("http", ignoreCase = true)
                }
            }
            else -> null
        }
        if (!candidate.isNullOrBlank()) {
            app.pendingLink.value = candidate
        }
    }
}
