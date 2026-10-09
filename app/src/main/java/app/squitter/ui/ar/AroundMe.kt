package app.squitter.ui.ar

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.squitter.AppContainer
import app.squitter.data.settings.GeoPoint
import app.squitter.domain.Aircraft
import app.squitter.domain.Geo
import app.squitter.domain.predictedPosition
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

/** An aircraft as seen from the user: compass bearing (true), elevation angle and distance. */
data class Sighting(val aircraft: Aircraft, val bearingDeg: Double, val elevationDeg: Double, val distanceNm: Double)

private const val EARTH_RADIUS_M = 6_371_000.0

fun sightings(aircraft: Collection<Aircraft>, me: GeoPoint, now: Long): List<Sighting> = aircraft.mapNotNull { ac ->
    if (ac.onGround) return@mapNotNull null
    val (lat, lon) = ac.predictedPosition(now)
    val dNm = Geo.distanceNm(me.lat, me.lon, lat, lon)
    val dM = dNm * 1852.0
    // Account for the curve of the earth hiding distant aircraft lower on the horizon.
    val altM = (ac.altitudeFt ?: return@mapNotNull null) * 0.3048 - dM * dM / (2 * EARTH_RADIUS_M)
    Sighting(ac, Geo.bearing(me.lat, me.lon, lat, lon), Math.toDegrees(atan2(altM, dM)), dNm)
}

/** Device location (or home) and live aircraft around it, refreshed every few seconds. */
@Composable
fun rememberAroundMe(container: AppContainer, radiusNm: Int = 40): Pair<GeoPoint?, List<Aircraft>> {
    val settings by container.settings.settings.collectAsState()
    val home = settings.homeLocation
    val location by produceState<GeoPoint?>(container.location.lastKnown() ?: home) {
        container.location.updates(minTimeMs = 2_000, minDistanceM = 10f).collect { value = it }
    }
    val aircraft = remember { mutableStateOf<List<Aircraft>>(emptyList()) }
    LaunchedEffect(location != null) {
        while (true) {
            val me = location
            if (me != null) {
                try {
                    aircraft.value = container.repository.aircraftNear(me.lat, me.lon, radiusNm).aircraft
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
            delay(3_000)
        }
    }
    return location to aircraft.value
}

/** Device orientation from the rotation-vector sensor. */
class Orientation(
    /** Row-major 3×3 matrix mapping device axes to world (east, magnetic north, up). */
    val matrix: FloatArray,
) {
    /** Compass heading of where the phone points, true north, degrees. */
    fun heading(declination: Float): Double {
        val m = matrix
        // Camera axis (-Z) in world coords; when the phone lies flat use the top edge (+Y) instead.
        val cx = -m[2]; val cy = -m[5]; val cz = -m[8]
        val (x, y) = if (kotlin.math.abs(cz) > 0.8f) m[1] to m[4] else cx to cy
        return (Math.toDegrees(atan2(x.toDouble(), y.toDouble())) + declination + 360) % 360
    }

    /** World direction (true bearing/elevation) → device coordinates (x right, y up, z out of the screen). */
    fun toDevice(bearingDeg: Double, elevationDeg: Double, declination: Float): FloatArray {
        val b = Math.toRadians(bearingDeg - declination)
        val e = Math.toRadians(elevationDeg)
        val w = floatArrayOf((cos(e) * sin(b)).toFloat(), (cos(e) * cos(b)).toFloat(), sin(e).toFloat())
        val m = matrix
        return floatArrayOf(
            m[0] * w[0] + m[3] * w[1] + m[6] * w[2],
            m[1] * w[0] + m[4] * w[1] + m[7] * w[2],
            m[2] * w[0] + m[5] * w[1] + m[8] * w[2],
        )
    }
}

@Composable
fun rememberOrientation(): State<Orientation?> {
    val context = LocalContext.current
    val state = remember { mutableStateOf<Orientation?>(null) }
    DisposableEffect(context) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
        val smoothed = FloatArray(9)
        var first = true
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val r = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(r, event.values)
                // Light low-pass filter to steady the labels.
                for (i in 0 until 9) smoothed[i] = if (first) r[i] else smoothed[i] * 0.8f + r[i] * 0.2f
                first = false
                state.value = Orientation(smoothed.copyOf())
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sensor?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME) }
        onDispose { sm.unregisterListener(listener) }
    }
    return state
}

fun declinationAt(me: GeoPoint?): Float =
    me?.let { GeomagneticField(it.lat.toFloat(), it.lon.toFloat(), 0f, System.currentTimeMillis()).declination } ?: 0f

