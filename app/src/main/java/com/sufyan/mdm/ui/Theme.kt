package com.sufyan.mdm.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** House style: gold on dark — deep charcoal-brown surfaces, gold accents. */
private val Gold = Color(0xFFD4AF37)
private val GoldLight = Color(0xFFE5C766)
private val GoldDim = Color(0xFF8A6D2F)

private val MdmColors = darkColorScheme(
    primary = Gold,
    onPrimary = Color(0xFF1A1405),
    primaryContainer = Color(0xFF3A2F10),
    onPrimaryContainer = GoldLight,
    secondary = GoldLight,
    onSecondary = Color(0xFF1A1405),
    secondaryContainer = Color(0xFF2E2712),
    onSecondaryContainer = Color(0xFFF2EAD0),
    tertiary = Color(0xFF9CC5A1),
    onTertiary = Color(0xFF0C1A0E),
    background = Color(0xFF120E07),
    onBackground = Color(0xFFF2EAD0),
    surface = Color(0xFF1D1810),
    onSurface = Color(0xFFF2EAD0),
    surfaceVariant = Color(0xFF2A2314),
    onSurfaceVariant = Color(0xFFCFC39F),
    surfaceContainerLowest = Color(0xFF0D0A05),
    surfaceContainerLow = Color(0xFF17130C),
    surfaceContainer = Color(0xFF1D1810),
    surfaceContainerHigh = Color(0xFF282114),
    surfaceContainerHighest = Color(0xFF332A18),
    outline = Color(0xFF5A4C2A),
    outlineVariant = Color(0xFF3A311C),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF2B0A08),
    errorContainer = Color(0xFF4A1512),
    onErrorContainer = Color(0xFFFFDAD4)
)

/** The dim gold used for card borders and dividers in the house style. */
val MdmGoldDim: Color = GoldDim

@Composable
fun MdmTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = MdmColors, content = content)
}
