package com.sufyan.mdm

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
        val downloadManager = (application as MdmApplication).downloadManager

        setContent {
            MdmTheme {
                AppRoot(downloadManager)
            }
        }
    }
}
