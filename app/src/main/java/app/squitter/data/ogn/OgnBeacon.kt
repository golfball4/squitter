package app.squitter.data.ogn

import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale

/** OGN aircraft categories, from the type bits of the `id` field. */
enum class OgnAircraftType(val label: String) {
    UNKNOWN("Unknown"),
    GLIDER("Glider"),
    TOW_PLANE("Tow plane"),
    HELICOPTER("Helicopter"),
    PARACHUTE("Parachute"),
    DROP_PLANE("Drop plane"),
    HANG_GLIDER("Hang glider"),
    PARAGLIDER("Paraglider"),
    POWERED("Powered aircraft"),
    JET("Jet"),
    UFO("Unknown"),
    BALLOON("Balloon"),
    AIRSHIP("Airship"),
    UAV("Drone"),
    GROUND("Ground vehicle"),
    STATIC("Static obstacle"),
}

/** How the device identifies itself, from the address-type bits. */
enum class OgnAddressType(val ddbCode: Char?) { RANDOM(null), ICAO('I'), FLARM('F'), OGN('O') }

/** One aircraft position report from the OGN APRS stream. */
data class OgnBeacon(
    val callsign: String,
    /** APRS destination, which names the protocol: OGFLR (FLARM), OGNFNT (FANET), OGNTRK, OGPAW… */
    val protocol: String,
    val timeMillis: Long,
    val lat: Double,
    val lon: Double,
    val trackDeg: Double?,
    val groundSpeedKt: Double?,
    val altitudeFt: Int,
    val address: String,
    val addressType: OgnAddressType,
    val aircraftType: OgnAircraftType,
    val stealth: Boolean,
    val noTrack: Boolean,
    val climbFpm: Int?,
    val turnRate: Double?,
    val raw: String,
)

/**
 * Parses OGN APRS position beacons, e.g.
 * `FLRDDA5BA>OGFLR,qAS,LFMX:/160829h4415.41N/00600.03E'342/049/A=005524 !W52! id0ADDA5BA -454fpm -1.1rot 8.8dB`.
 * Receiver beacons, status lines and server comments return null.
 */
object OgnAprsParser {
    private val POSITION = Regex(
        """^([A-Za-z0-9-]{3,12})>([A-Z0-9]+),[^:]*:[/@](\d{6})h(\d{2})(\d{2}\.\d{2})([NS])(.)(\d{3})(\d{2}\.\d{2})([EW])(.)(?:(\d{3})/(\d{3}))?/A=(-?\d{5,6})(.*)$""",
    )
    private val EXTRA_PRECISION = Regex("""!W(\d)(\d)!""")
    private val ID = Regex("""\bid([0-9A-Fa-f]{2})([0-9A-Fa-f]{6})\b""")
    private val CLIMB = Regex("""([+-]\d+)fpm""")
    private val TURN = Regex("""([+-]\d+(?:\.\d+)?)rot""")

    /** Protocols that relay data we already get elsewhere, or aren't aircraft. */
    private val IGNORED_PROTOCOLS = setOf("OGADSB", "OGADSL", "OGNSDR", "OGNSXR", "APRS", "OGNDVS")

    fun parse(line: String, now: Long = System.currentTimeMillis()): OgnBeacon? {
        if (line.isEmpty() || line[0] == '#') return null
        val m = POSITION.matchEntire(line.trimEnd()) ?: return null
        val g = m.groupValues
        val protocol = g[2]
        if (protocol in IGNORED_PROTOCOLS) return null
        val comment = g[15]
        val id = ID.find(comment) ?: return null // receivers and weather stations carry no id
        val flags = id.groupValues[1].toInt(16)

        val precision = EXTRA_PRECISION.find(comment)
        val latExtra = precision?.groupValues?.get(1)?.toDouble()?.div(1000.0) ?: 0.0
        val lonExtra = precision?.groupValues?.get(2)?.toDouble()?.div(1000.0) ?: 0.0
        var lat = g[4].toDouble() + (g[5].toDouble() + latExtra) / 60.0
        if (g[6] == "S") lat = -lat
        var lon = g[8].toDouble() + (g[9].toDouble() + lonExtra) / 60.0
        if (g[10] == "W") lon = -lon
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null

        val course = g[12].takeIf { it.isNotEmpty() }?.toInt()
        val speed = g[13].takeIf { it.isNotEmpty() }?.toInt()
        return OgnBeacon(
            callsign = g[1],
            protocol = protocol,
            timeMillis = beaconTime(g[3], now),
            lat = lat,
            lon = lon,
            // APRS uses 000 for "unknown" course and 360 for north.
            trackDeg = course?.takeIf { it in 1..360 }?.let { (it % 360).toDouble() },
            groundSpeedKt = speed?.toDouble(),
            altitudeFt = g[14].toInt(),
            address = id.groupValues[2].uppercase(Locale.ROOT),
            addressType = OgnAddressType.entries[flags and 0x03],
            aircraftType = OgnAircraftType.entries[(flags shr 2) and 0x0F],
            stealth = flags and 0x80 != 0,
            noTrack = flags and 0x40 != 0,
            climbFpm = CLIMB.find(comment)?.groupValues?.get(1)?.toIntOrNull(),
            turnRate = TURN.find(comment)?.groupValues?.get(1)?.toDoubleOrNull(),
            raw = line.trimEnd(),
        )
    }

    /** HHMMSS (UTC) → epoch millis, choosing the day that puts it closest to [now]. */
    private fun beaconTime(hhmmss: String, now: Long): Long {
        val time = runCatching {
            LocalTime.of(hhmmss.substring(0, 2).toInt(), hhmmss.substring(2, 4).toInt(), hhmmss.substring(4, 6).toInt())
        }.getOrNull() ?: return now
        val today = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), ZoneOffset.UTC).toLocalDate()
        return listOf(today.minusDays(1), today, today.plusDays(1))
            .map { it.atTime(time).toInstant(ZoneOffset.UTC).toEpochMilli() }
            .minBy { kotlin.math.abs(it - now) }
    }
}
