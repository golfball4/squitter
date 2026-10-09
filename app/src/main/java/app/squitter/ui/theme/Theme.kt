package app.squitter.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object SquitterColors {
    val Background = Color(0xFF0E1116)
    val Surface = Color(0xFF161A21)
    val SurfaceHigh = Color(0xFF1F242D)
    val Accent = Color(0xFFFFC94A)
    val Military = Color(0xFF7FD17F)
    val Emergency = Color(0xFFFF4D4D)
    val Mlat = Color(0xFF6FB7FF)
    val OnSurfaceMuted = Color(0xFF9AA3AF)
}

private val DarkScheme = darkColorScheme(
    primary = SquitterColors.Accent,
    onPrimary = Color(0xFF1A1300),
    secondary = SquitterColors.Mlat,
    background = SquitterColors.Background,
    onBackground = Color(0xFFE6E9EE),
    surface = SquitterColors.Surface,
    onSurface = Color(0xFFE6E9EE),
    surfaceVariant = SquitterColors.SurfaceHigh,
    onSurfaceVariant = SquitterColors.OnSurfaceMuted,
    surfaceContainer = SquitterColors.Surface,
    surfaceContainerHigh = SquitterColors.SurfaceHigh,
    surfaceContainerLow = SquitterColors.Surface,
    error = SquitterColors.Emergency,
)

/** Dark-first: the app always uses the dark scheme for now. */
@Composable
fun SquitterTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkScheme, content = content)
}
