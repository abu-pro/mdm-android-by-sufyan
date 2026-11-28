package com.sufyan.mdm.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** House style: gold on dark. */
private val Gold = Color(0xFFD4AF37)
private val GoldLight = Color(0xFFE5C766)

private val MdmColors = darkColorScheme(
    primary = Gold,
    onPrimary = Color(0xFF1A1405),
    secondary = GoldLight,
    onSecondary = Color(0xFF1A1405),
    background = Color(0xFF141109),
    onBackground = Color(0xFFF2EAD0),
    surface = Color(0xFF211C10),
    onSurface = Color(0xFFF2EAD0),
    surfaceVariant = Color(0xFF2C2513),
    onSurfaceVariant = Color(0xFFCFC39F),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF2B0A08)
)

@Composable
fun MdmTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = MdmColors, content = content)
}
