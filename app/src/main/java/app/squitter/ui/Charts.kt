package app.squitter.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.squitter.domain.TrackPoint
import app.squitter.ui.theme.SquitterColors

/** Altitude and ground speed over the flight so far, from the trace. */
@Composable
fun FlightProfileCharts(track: List<TrackPoint>, modifier: Modifier = Modifier) {
    val fmt = LocalFormat.current
    val points = track
    if (points.size < 3) return
    Column(modifier) {
        LineChart(
            title = "Altitude",
            values = points.map { (if (it.onGround) 0 else it.altitudeFt)?.toDouble() },
            times = points.map { it.timeMillis },
            color = SquitterColors.Accent,
            label = { fmt.altitude(it.toInt()) },
        )
        Spacer(Modifier.height(12.dp))
        LineChart(
            title = "Ground speed",
            values = points.map { it.groundSpeedKt },
            times = points.map { it.timeMillis },
            color = SquitterColors.Mlat,
            label = { fmt.speed(it) },
        )
    }
}

@Composable
private fun LineChart(
    title: String,
    values: List<Double?>,
    times: List<Long>,
    color: Color,
    label: (Double) -> String,
) {
    val present = values.filterNotNull()
    if (present.size < 2) return
    val max = present.max()
    val min = minOf(present.min(), 0.0)
    val t0 = times.first()
    val t1 = times.last().coerceAtLeast(t0 + 1)
    val grid = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f)
    Row {
        Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 0.6.sp, modifier = Modifier.weight(1f))
        Text("max ${label(max)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(4.dp))
    Canvas(Modifier.fillMaxWidth().height(72.dp)) {
        val range = (max - min).takeIf { it > 0 } ?: 1.0
        fun x(t: Long) = (t - t0).toFloat() / (t1 - t0) * size.width
        fun y(v: Double) = size.height - ((v - min) / range).toFloat() * size.height
        for (i in 0..2) {
            val gy = size.height * i / 2
            drawLine(grid, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
        }
        val path = Path()
        var started = false
        values.forEachIndexed { i, v ->
            if (v == null) return@forEachIndexed
            val px = x(times[i])
            val py = y(v)
            if (!started) { path.moveTo(px, py); started = true } else path.lineTo(px, py)
        }
        drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
        val fill = Path().apply {
            addPath(path)
            lineTo(x(times.last()), size.height)
            lineTo(x(times.first()), size.height)
            close()
        }
        drawPath(fill, color.copy(alpha = 0.12f))
    }
}
