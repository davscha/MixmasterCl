package de.davscha.mixmastercl.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Farben angelehnt an MixMeister Fusion: dunkles Grau, blaue/grüne Spuren, oranger Abspielkopf. */
object FusionColors {
    val Background = Color(0xFF1B1E24)
    val Panel = Color(0xFF242832)
    val PanelLight = Color(0xFF2E3340)
    val Header = Color(0xFF14161B)
    val Grid = Color(0xFF3A4050)
    val LaneA = Color(0xFF2F6FB5)
    val LaneB = Color(0xFF3C9A5F)
    val WaveA = Color(0xFF9CC8FF)
    val WaveB = Color(0xFFA6E8BC)
    val Transition = Color(0x33FFD54F)
    val Volume = Color(0xFFFFD54F)
    val Playhead = Color(0xFFFF8A1F)
    val Accent = Color(0xFFFF8A1F)
    val Text = Color(0xFFE6E9EF)
    val TextDim = Color(0xFF9AA3B2)
    val Selected = Color(0xFF3B4A66)
}

@Composable
fun MixTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = FusionColors.Accent,
            onPrimary = Color.Black,
            secondary = FusionColors.LaneA,
            background = FusionColors.Background,
            surface = FusionColors.Panel,
            surfaceVariant = FusionColors.PanelLight,
            onSurface = FusionColors.Text,
            onBackground = FusionColors.Text,
        ),
        content = content,
    )
}

fun formatTime(seconds: Double): String {
    val s = seconds.coerceAtLeast(0.0).toLong()
    return "%d:%02d".format(s / 60, s % 60)
}

fun formatBpm(bpm: Double): String = "%.2f".format(bpm)
