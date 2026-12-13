package io.github.coder747_8i.flightplan.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Cockpit colors: magenta for the route and the next waypoint, Garmin style. */
object Cockpit {
    val magenta = Color(0xFFFF3FB4)
    val magentaDay = Color(0xFFD4148C)
    val cyan = Color(0xFF22D3EE)
    val amber = Color(0xFFFFB020)
    val green = Color(0xFF34D399)
    val red = Color(0xFFF05252)
    /** the data strip and bottom bar stay dark in both modes, like an instrument */
    val bar = Color(0xF20B0F14)
    val barText = Color(0xFFF2F5F8)
    val barLabel = Color(0xFF8C98A6)
}

private val Day = lightColorScheme(
    primary = Color(0xFFD4148C), onPrimary = Color.White,
    secondary = Color(0xFF2C63B8),
    surface = Color(0xFFF7F7F5), onSurface = Color(0xFF15191E),
    surfaceVariant = Color(0xFFE9EAEC), onSurfaceVariant = Color(0xFF4A535E),
    background = Color(0xFFF7F7F5),
)
private val Night = darkColorScheme(
    primary = Color(0xFFFF3FB4), onPrimary = Color.Black,
    secondary = Color(0xFF6EA3FF),
    surface = Color(0xFF12171D), onSurface = Color(0xFFE6EAF0),
    surfaceVariant = Color(0xFF1C232B), onSurfaceVariant = Color(0xFFA2ADBA),
    background = Color(0xFF0B0F14),
)

@Composable
fun FlightTheme(night: Boolean, content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (night) Night else Day, content = content)
