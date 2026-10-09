package app.squitter.alerts

import app.squitter.data.settings.AlertSettings
import app.squitter.data.settings.Geofence
import app.squitter.data.settings.GeoPoint
import app.squitter.data.settings.WatchItem
import app.squitter.data.settings.WatchKind
import app.squitter.domain.Aircraft
import app.squitter.domain.Geo
import app.squitter.domain.HoldingDetector
import app.squitter.domain.Interesting
import app.squitter.domain.TrailStore
import java.util.Locale

enum class AlertKind { EMERGENCY, WATCHLIST, GEOFENCE, OVERHEAD, HOLDING, LOW_ALTITUDE }

data class AlertEvent(
    val kind: AlertKind,
    /** Stable key used for de-duplication. */
    val key: String,
    val title: String,
    val body: String,
    val hex: String,
    /** Play a sound / vibrate (overhead chime, emergencies). */
    val loud: Boolean,
)

/** What one check cycle observed. */
data class Observation(
    val now: Long,
    /** Where "near me" is; null when neither device location nor home is known. */
    val center: GeoPoint?,
    /** Aircraft around [center]. */
    val nearby: List<Aircraft>,
    /** Worldwide emergencies (only fetched when emergency alerts are set to "anywhere"). */
    val worldwideEmergencies: List<Aircraft> = emptyList(),
    /** Results of the watchlist lookups, keyed by watch item. */
    val watchHits: Map<WatchItem, List<Aircraft>> = emptyMap(),
    /** Aircraft around geofences with a fixed centre, keyed by fence name. */
    val fenceAircraft: Map<String, List<Aircraft>> = emptyMap(),
)

/**
 * Turns observations into alerts. Every rule fires when an aircraft *enters* its condition,
 * and the same aircraft won't fire the same rule again until [cooldownMs] has passed, so a
 * plane circling at the edge of a fence doesn't spam.
 */
class AlertEngine(private val cooldownMs: Long = 30 * 60_000L) {
    private val inside = HashMap<String, Set<String>>()
    private val lastFired = HashMap<String, Long>()
    private val trails = TrailStore(maxAgeMs = 20 * 60_000L)

    fun evaluate(settings: AlertSettings, obs: Observation): List<AlertEvent> {
        trails.record(obs.nearby, obs.now)
        val out = ArrayList<AlertEvent>()

        // Emergencies.
        if (settings.emergencies.enabled) {
            val pool = (obs.nearby + obs.worldwideEmergencies).distinctBy { it.hex }
            val hits = pool.filter { ac ->
                ac.emergency != null && within(obs.center, ac, settings.emergencies.radiusNm?.toDouble())
            }
            enter("emergency", hits, obs.now) { ac ->
                AlertEvent(
                    AlertKind.EMERGENCY, "emergency:${ac.hex}:${ac.squawk}",
                    "Squawk ${ac.squawk ?: ""} ${ac.emergency!!.label}".trim() + " · ${title(ac)}",
                    describe(ac, obs.center), ac.hex, loud = true,
                )
            }.let(out::addAll)
        }

        // Watchlist.
        for (item in settings.watchlist) {
            val pool = (obs.watchHits[item].orEmpty() + obs.nearby).distinctBy { it.hex }
            val hits = pool.filter { matches(item, it) && within(obs.center, it, item.radiusNm?.toDouble()) }
            enter("watch:${item.kind}:${item.value}", hits, obs.now, cooldown = 2 * 3600_000L) { ac ->
                AlertEvent(
                    AlertKind.WATCHLIST, "watch:${item.value}:${ac.hex}",
                    "${item.label.ifBlank { item.value }} is ${if (item.radiusNm != null) "nearby" else "flying"}",
                    "${title(ac)} · ${describe(ac, obs.center)}", ac.hex, loud = true,
                )
            }.let(out::addAll)
        }

        // Geofences.
        for (fence in settings.geofences) {
            val center = if (fence.aroundMe) obs.center else fence.center
            val pool = if (fence.aroundMe) obs.nearby else obs.fenceAircraft[fence.name].orEmpty()
            val hits = if (center == null) emptyList() else pool.filter { inFence(fence, center, it) }
            enter("fence:${fence.name}", hits, obs.now) { ac ->
                AlertEvent(
                    AlertKind.GEOFENCE, "fence:${fence.name}:${ac.hex}",
                    "${title(ac)} entered ${fence.name}",
                    describe(ac, center), ac.hex, loud = true,
                )
            }.let(out::addAll)
        }

        val center = obs.center
        if (center != null) {
            // Overhead.
            val o = settings.overhead
            if (o.notify || o.sound) {
                val hits = obs.nearby.filter { ac ->
                    !ac.onGround && (ac.altitudeFt ?: Int.MAX_VALUE) <= o.maxAltitudeFt &&
                        Geo.distanceNm(center.lat, center.lon, ac.lat, ac.lon) <= o.radiusNm &&
                        (!o.interestingOnly || Interesting.isInteresting(ac))
                }
                enter("overhead", hits, obs.now) { ac ->
                    AlertEvent(
                        AlertKind.OVERHEAD, "overhead:${ac.hex}",
                        "Overhead: ${title(ac)}",
                        listOfNotNull(Interesting.reason(ac), describe(ac, center)).joinToString(" · "),
                        ac.hex, loud = o.sound,
                    )
                }.let(out::addAll)
            }

            // Holding / circling within 40 nm.
            if (settings.holding) {
                val hits = obs.nearby.filter { ac ->
                    Geo.distanceNm(center.lat, center.lon, ac.lat, ac.lon) <= 40 && HoldingDetector.isCircling(trails.trail(ac.hex))
                }
                enter("holding", hits, obs.now, cooldown = 3600_000L) { ac ->
                    AlertEvent(AlertKind.HOLDING, "holding:${ac.hex}", "${title(ac)} is circling nearby", describe(ac, center), ac.hex, loud = false)
                }.let(out::addAll)
            }

            // Low altitude.
            val low = settings.lowAltitude
            if (low.enabled) {
                val hits = obs.nearby.filter { ac ->
                    !ac.onGround && (ac.altitudeFt ?: Int.MAX_VALUE) <= low.maxAltitudeFt &&
                        Geo.distanceNm(center.lat, center.lon, ac.lat, ac.lon) <= low.radiusNm
                }
                enter("low", hits, obs.now) { ac ->
                    AlertEvent(AlertKind.LOW_ALTITUDE, "low:${ac.hex}", "Low flyer: ${title(ac)}", describe(ac, center), ac.hex, loud = false)
                }.let(out::addAll)
            }
        }
        return out
    }

    /** Fires for aircraft newly inside a rule (and out of cooldown). */
    private fun enter(rule: String, hits: List<Aircraft>, now: Long, cooldown: Long = cooldownMs, make: (Aircraft) -> AlertEvent): List<AlertEvent> {
        val previous = inside[rule].orEmpty()
        val current = hits.map { it.hex }.toSet()
        inside[rule] = current
        return hits.filter { it.hex !in previous }.mapNotNull { ac ->
            val event = make(ac)
            val last = lastFired[event.key]
            if (last != null && now - last < cooldown) return@mapNotNull null
            lastFired[event.key] = now
            event
        }
    }

    companion object {
        fun matches(item: WatchItem, ac: Aircraft): Boolean {
            val v = item.value.trim().uppercase(Locale.ROOT).removePrefix("~")
            return when (item.kind) {
                WatchKind.HEX -> ac.hex.uppercase(Locale.ROOT).removePrefix("~") == v
                WatchKind.REGISTRATION -> ac.registration?.uppercase(Locale.ROOT)?.replace("-", "") == v.replace("-", "")
                WatchKind.CALLSIGN -> ac.callsign?.uppercase(Locale.ROOT)?.startsWith(v) == true
                WatchKind.TYPE -> ac.typeCode?.uppercase(Locale.ROOT) == v
            }
        }

        fun inFence(fence: Geofence, center: GeoPoint, ac: Aircraft): Boolean {
            if (Geo.distanceNm(center.lat, center.lon, ac.lat, ac.lon) > fence.radiusNm) return false
            if (fence.militaryOnly && !ac.isMilitary) return false
            if (fence.maxAltitudeFt != null && (ac.onGround || (ac.altitudeFt ?: Int.MAX_VALUE) > fence.maxAltitudeFt)) return false
            val types = fence.types.split(',', ' ').map { it.trim().uppercase(Locale.ROOT) }.filter { it.isNotEmpty() }
            if (types.isNotEmpty() && types.none { ac.typeCode?.uppercase(Locale.ROOT)?.startsWith(it) == true }) return false
            return true
        }

        private fun within(center: GeoPoint?, ac: Aircraft, radiusNm: Double?): Boolean =
            radiusNm == null || (center != null && Geo.distanceNm(center.lat, center.lon, ac.lat, ac.lon) <= radiusNm)

        private fun title(ac: Aircraft) = ac.callsign ?: ac.registration ?: ac.hex.uppercase(Locale.ROOT)

        private fun describe(ac: Aircraft, center: GeoPoint?): String = buildList {
            ac.typeCode?.let(::add)
            add(if (ac.onGround) "on ground" else ac.altitudeFt?.let { "%,d ft".format(Locale.US, it) } ?: "alt ?")
            if (center != null) {
                val d = Geo.distanceNm(center.lat, center.lon, ac.lat, ac.lon)
                val brg = Geo.bearing(center.lat, center.lon, ac.lat, ac.lon)
                add("%.0f nm %s".format(Locale.US, d, compass(brg)))
            }
        }.joinToString(" · ")

        fun compass(deg: Double): String = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(((deg + 22.5) % 360) / 45).toInt()]
    }
}
