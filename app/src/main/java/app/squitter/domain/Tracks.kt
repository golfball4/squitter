package app.squitter.domain

import kotlin.math.abs

/** One historical position of an aircraft. */
data class TrackPoint(
    val timeMillis: Long,
    val lat: Double,
    val lon: Double,
    val altitudeFt: Int?,
    val onGround: Boolean,
    val groundSpeedKt: Double?,
    val trackDeg: Double?,
    val verticalRateFpm: Int? = null,
)

fun Aircraft.toTrackPoint() = TrackPoint(positionTimeMillis, lat, lon, altitudeFt, onGround, groundSpeedKt, trackDeg, verticalRateFpm)

/**
 * Remembers recent positions of every aircraft we have seen, built from successive polls.
 * Not thread-safe; owned by the view model.
 */
class TrailStore(
    private val maxAgeMs: Long = 20 * 60_000L,
    private val maxPoints: Int = 400,
) {
    private val trails = HashMap<String, ArrayDeque<TrackPoint>>()

    fun record(aircraft: Collection<Aircraft>, now: Long) {
        for (ac in aircraft) {
            val trail = trails.getOrPut(ac.hex) { ArrayDeque() }
            val last = trail.lastOrNull()
            // Skip duplicates (same report seen in two polls).
            if (last != null && last.timeMillis >= ac.positionTimeMillis) continue
            trail.addLast(ac.toTrackPoint())
            while (trail.size > maxPoints) trail.removeFirst()
        }
        val cutoff = now - maxAgeMs
        val it = trails.values.iterator()
        while (it.hasNext()) {
            val trail = it.next()
            while (trail.isNotEmpty() && trail.first().timeMillis < cutoff) trail.removeFirst()
            if (trail.isEmpty()) it.remove()
        }
    }

    fun trail(hex: String): List<TrackPoint> = trails[hex]?.toList().orEmpty()

    fun all(): Map<String, List<TrackPoint>> = trails.mapValues { it.value.toList() }
}

/** Merges a fetched historical trace with live points, ordered by time, without duplicates. */
fun mergeTracks(history: List<TrackPoint>, live: List<TrackPoint>): List<TrackPoint> {
    if (history.isEmpty()) return live
    val lastHistory = history.last().timeMillis
    return history + live.filter { it.timeMillis > lastHistory }
}

/**
 * Detects holding patterns / orbits: an aircraft whose track has turned through at least
 * [minTurnDeg] degrees in total, in one direction, within the window.
 */
object HoldingDetector {
    fun isCircling(points: List<TrackPoint>, windowMs: Long = 12 * 60_000L, minTurnDeg: Double = 540.0): Boolean {
        if (points.size < 6) return false
        val end = points.last().timeMillis
        val recent = points.filter { it.timeMillis >= end - windowMs && it.trackDeg != null && !it.onGround }
        if (recent.size < 6) return false
        var total = 0.0
        for (i in 1 until recent.size) {
            total += Geo.angleDelta(recent[i - 1].trackDeg!!, recent[i].trackDeg!!)
        }
        return abs(total) >= minTurnDeg
    }
}
