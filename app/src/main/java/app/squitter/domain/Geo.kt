package app.squitter.domain

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    const val EARTH_RADIUS_NM = 3440.065
    private const val DEG = PI / 180.0

    /** Great-circle distance in nautical miles. */
    fun distanceNm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = (lat2 - lat1) * DEG
        val dLon = (lon2 - lon1) * DEG
        val a = sin(dLat / 2).let { it * it } +
            cos(lat1 * DEG) * cos(lat2 * DEG) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_RADIUS_NM * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** Destination point after travelling [distanceNm] along initial [bearingDeg]. */
    fun destination(lat: Double, lon: Double, bearingDeg: Double, distanceNm: Double): Pair<Double, Double> {
        val d = distanceNm / EARTH_RADIUS_NM
        val brg = bearingDeg * DEG
        val lat1 = lat * DEG
        val lon1 = lon * DEG
        val lat2 = asin(sin(lat1) * cos(d) + cos(lat1) * sin(d) * cos(brg))
        val lon2 = lon1 + atan2(sin(brg) * sin(d) * cos(lat1), cos(d) - sin(lat1) * sin(lat2))
        val normLon = ((lon2 / DEG + 540.0) % 360.0) - 180.0
        return lat2 / DEG to normLon
    }

    /** Signed smallest difference b - a in degrees, in (-180, 180]. */
    fun angleDelta(a: Double, b: Double): Double {
        var d = (b - a) % 360.0
        if (d > 180) d -= 360
        if (d <= -180) d += 360
        return d
    }
}

/**
 * Dead-reckons where an aircraft is at [nowMillis] from its last reported position, speed
 * and track. Extrapolation is capped so stale aircraft don't fly off on their own.
 */
fun Aircraft.predictedPosition(nowMillis: Long, maxExtrapolationMs: Long = 30_000): Pair<Double, Double> {
    val speed = groundSpeedKt
    val track = trackDeg
    if (onGround && (speed ?: 0.0) < 1.0 || speed == null || track == null || speed <= 0.0) return lat to lon
    val dtMs = (nowMillis - positionTimeMillis).coerceIn(0, maxExtrapolationMs)
    val distanceNm = speed * dtMs / 3_600_000.0
    return Geo.destination(lat, lon, track, distanceNm)
}
