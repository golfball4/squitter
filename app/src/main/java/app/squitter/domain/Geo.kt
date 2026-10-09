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

    /** Initial great-circle bearing from point 1 to point 2, degrees 0..360. */
    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = lat1 * DEG
        val p2 = lat2 * DEG
        val dl = (lon2 - lon1) * DEG
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (atan2(y, x) / DEG + 360.0) % 360.0
    }

    /** Points along the great circle from 1 to 2 (inclusive), for drawing routes. */
    fun greatCircle(lat1: Double, lon1: Double, lat2: Double, lon2: Double, segments: Int = 64): List<Pair<Double, Double>> {
        val total = distanceNm(lat1, lon1, lat2, lon2)
        if (total < 1.0) return listOf(lat1 to lon1, lat2 to lon2)
        val p1 = lat1 * DEG; val l1 = lon1 * DEG; val p2 = lat2 * DEG; val l2 = lon2 * DEG
        val d = total / EARTH_RADIUS_NM
        val out = ArrayList<Pair<Double, Double>>(segments + 1)
        var prevLon = lon1
        for (i in 0..segments) {
            val f = i.toDouble() / segments
            val a = sin((1 - f) * d) / sin(d)
            val b = sin(f * d) / sin(d)
            val x = a * cos(p1) * cos(l1) + b * cos(p2) * cos(l2)
            val y = a * cos(p1) * sin(l1) + b * cos(p2) * sin(l2)
            val z = a * sin(p1) + b * sin(p2)
            val lat = atan2(z, sqrt(x * x + y * y)) / DEG
            var lon = atan2(y, x) / DEG
            // Keep the line continuous across the antimeridian.
            while (lon - prevLon > 180) lon -= 360
            while (lon - prevLon < -180) lon += 360
            prevLon = lon
            out += lat to lon
        }
        return out
    }

    /** Closed ring approximating a circle of [radiusNm] around a point, as (lat, lon). */
    fun circle(lat: Double, lon: Double, radiusNm: Double, segments: Int = 72): List<Pair<Double, Double>> =
        (0..segments).map { i -> destination(lat, lon, i * 360.0 / segments, radiusNm) }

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
