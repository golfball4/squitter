package app.squitter.ui.ar

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.squitter.AppContainer
import app.squitter.domain.Aircraft
import app.squitter.domain.AltitudeColors
import app.squitter.domain.Geo
import app.squitter.ui.ScreenScaffold
import app.squitter.ui.sheets.AircraftRow
import app.squitter.ui.theme.SquitterColors
import kotlin.math.cos
import kotlin.math.sin

/** Point the phone at a plane: a radar scope that turns with you, and what's in front. */
@Composable
fun CompassScreen(container: AppContainer, onBack: () -> Unit, onChoose: (Aircraft) -> Unit) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    LaunchedEffect(Unit) {
        if (!container.location.hasPermission()) launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    val (me, aircraft) = rememberAroundMe(container)
    val orientation by rememberOrientation()
    val declination = remember(me) { declinationAt(me) }
    val heading = orientation?.heading(declination) ?: 0.0
    val now = System.currentTimeMillis()
    val seen = if (me != null) sightings(aircraft, me, now) else emptyList()
    val ahead = seen.filter { kotlin.math.abs(Geo.angleDelta(heading, it.bearingDeg)) <= 15 }.sortedBy { it.distanceNm }
    val rangeNm = 40.0

    ScreenScaffold("What's that plane?", onBack) { padding ->
        LazyColumn(Modifier.padding(padding)) {
            item {
                Column(Modifier.padding(horizontal = 20.dp)) {
                    Text(
                        if (me == null) "Waiting for location… (or set a home location in Settings)"
                        else "Facing %03.0f° %s · hold the phone flat or point it at the sky".format(heading, app.squitter.alerts.AlertEngine.compass(heading)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Canvas(Modifier.fillMaxWidth().aspectRatio(1f).padding(20.dp)) {
                    val c = Offset(size.width / 2, size.height / 2)
                    val radius = size.minDimension / 2
                    val grid = Color(0x44FFFFFF)
                    listOf(0.25f, 0.5f, 0.75f, 1f).forEach { f -> drawCircle(grid, radius * f, c, style = Stroke(1.dp.toPx())) }
                    // The wedge you're facing.
                    drawArc(
                        SquitterColors.Accent.copy(alpha = 0.16f), startAngle = -90f - 15f, sweepAngle = 30f, useCenter = true,
                        topLeft = Offset(c.x - radius, c.y - radius), size = androidx.compose.ui.geometry.Size(radius * 2, radius * 2),
                    )
                    rotate(-heading.toFloat(), c) {
                        // North marker.
                        drawContext.canvas.nativeCanvas.drawText(
                            "N", c.x - 5.dp.toPx(), c.y - radius + 14.dp.toPx(),
                            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.RED; textSize = 14.dp.toPx() },
                        )
                        seen.forEach { s ->
                            if (s.distanceNm > rangeNm) return@forEach
                            val r = (s.distanceNm / rangeNm).toFloat() * radius
                            val a = Math.toRadians(s.bearingDeg)
                            val p = Offset(c.x + (r * sin(a)).toFloat(), c.y - (r * cos(a)).toFloat())
                            val inFront = s in ahead
                            drawCircle(Color(AltitudeColors.colorFor(s.aircraft.altitudeFt, false)), if (inFront) 6.dp.toPx() else 4.dp.toPx(), p)
                        }
                    }
                    drawCircle(Color.White, 4.dp.toPx(), c)
                }
                Text(
                    if (ahead.isEmpty()) "Nothing in front of you within 15°" else "In front of you",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
            items(ahead, key = { it.aircraft.hex }) { s ->
                AircraftRow(s.aircraft, me?.lat, me?.lon, reason = "%.0f° up".format(s.elevationDeg)) { onChoose(s.aircraft) }
            }
        }
    }
}
