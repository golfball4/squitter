package app.squitter.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.squitter.data.settings.AltitudeUnit
import app.squitter.domain.AltitudeColors
import app.squitter.ui.sheets.ChoiceChips
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Gradient legend for altitude colouring. */
@Composable
fun AltitudeLegend(modifier: Modifier = Modifier) {
    val fmt = LocalFormat.current
    val stops = AltitudeColors.STOPS
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
            val maxAlt = stops.last().first.toFloat()
            drawRect(
                Brush.horizontalGradient(
                    colorStops = stops.map { (alt, c) -> alt / maxAlt to Color(c) }.toTypedArray(),
                    startX = 0f,
                    endX = size.width,
                ),
                topLeft = Offset.Zero,
                size = size,
            )
        }
        Spacer(Modifier.height(2.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(0, 10_000, 20_000, 30_000, 40_000).forEach { ft ->
                val text = if (fmt.units.altitude == AltitudeUnit.METERS) "${(ft * Format.FT_TO_M / 1000).toInt()}km" else "${ft / 1000}k"
                Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Timeline controls shown while replaying history. */
@Composable
fun PlaybackBar(
    playback: PlaybackState,
    bounds: LongRange,
    onPlayPause: (Boolean) -> Unit,
    onSeek: (Long) -> Unit,
    onSpeed: (Int) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val zone = ZoneId.systemDefault()
    val time = Instant.ofEpochMilli(playback.timeMillis).atZone(zone)
    Surface(modifier, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f), shadowElevation = 8.dp) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledIconButton(onClick = { onPlayPause(!playback.playing) }, enabled = !playback.loading) {
                    if (playback.loading) {
                        CircularProgressIndicator(Modifier.padding(8.dp), strokeWidth = 2.dp)
                    } else if (playback.playing) {
                        Icon(AppIcons.Pause, contentDescription = "Pause")
                    } else {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Play")
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(time.format(DateTimeFormatter.ofPattern("EEE d MMM · HH:mm:ss")), style = MaterialTheme.typography.titleMedium)
                    Text(
                        playback.error ?: if (playback.loading) "Downloading ~20 MB of history…" else "Replay · adsb.lol history",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (playback.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onExit) { Icon(Icons.Filled.Close, contentDescription = "Exit replay") }
            }
            // Scrub within ±3 hours of the current time, within what's available.
            val windowStart = maxOf(bounds.first, playback.timeMillis - 3 * 3600_000L)
            val windowEnd = minOf(bounds.last, windowStart + 6 * 3600_000L)
            Slider(
                value = playback.timeMillis.toFloat(),
                onValueChange = { onSeek(it.toLong()) },
                valueRange = windowStart.toFloat()..windowEnd.toFloat().coerceAtLeast(windowStart + 1f),
            )
            ChoiceChips(listOf(1, 10, 30, 60, 120), playback.speed, { "${it}×" }, onSpeed)
        }
    }
}

/** Dark translucent rounded container used for floating chips. */
fun Modifier.floatingChip(color: Color) = this.clip(RoundedCornerShape(16.dp)).background(color)
