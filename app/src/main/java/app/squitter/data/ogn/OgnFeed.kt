package app.squitter.data.ogn

import app.squitter.domain.Aircraft
import app.squitter.domain.Geo
import app.squitter.domain.PositionSource
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** The area we ask the OGN servers about. */
data class OgnArea(val lat: Double, val lon: Double, val radiusKm: Int) {
    val filter: String get() = String.format(Locale.ROOT, "r/%.3f/%.3f/%d", lat, lon, radiusKm)

    fun differsEnoughFrom(other: OgnArea): Boolean {
        val movedKm = Geo.distanceNm(lat, lon, other.lat, other.lon) * 1.852
        return movedKm > other.radiusKm * 0.3 || abs(radiusKm - other.radiusKm) > other.radiusKm * 0.3
    }
}

/**
 * Read-only APRS-IS connection to the Open Glider Network (aprs.glidernet.org:14580).
 * Logs in with passcode -1 and a range filter, follows the area with `#filter` commands,
 * and reconnects with backoff.
 */
class OgnClient(
    private val host: String = "aprs.glidernet.org",
    private val port: Int = 14580,
    private val version: String,
) {
    /** Unique-ish read-only login; OGN asks clients not to share a callsign. */
    private val callsign = "SQT" + Random.nextInt(10_000, 99_999)

    fun beacons(area: StateFlow<OgnArea?>): Flow<OgnBeacon> = channelFlow {
        var backoffMs = 5_000L
        while (isActive) {
            val start = area.filterNotNull().first()
            try {
                session(start, area) { send(it) }
                backoffMs = 5_000L
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
            }
            delay(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(120_000L)
        }
        awaitClose()
    }.flowOn(Dispatchers.IO)

    private suspend fun session(start: OgnArea, area: StateFlow<OgnArea?>, onBeacon: suspend (OgnBeacon) -> Unit) = coroutineScope {
        val socket = Socket()
        // Closing the socket is the only way to unblock a pending read when we're cancelled.
        val closer = launch { try { awaitCancellation() } finally { runCatching { socket.close() } } }
        try {
            socket.connect(InetSocketAddress(host, port), 15_000)
            socket.soTimeout = 120_000 // the server sends a keepalive comment every ~20 s
            val writer = socket.getOutputStream().bufferedWriter(Charsets.US_ASCII)
            val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            writer.write("user $callsign pass -1 vers Squitter $version filter ${start.filter}\r\n")
            writer.flush()

            val sender = launch {
                var current = start
                var lastKeepalive = System.currentTimeMillis()
                while (isActive) {
                    delay(2_000)
                    val wanted = area.value
                    if (wanted != null && wanted.differsEnoughFrom(current)) {
                        writer.write("#filter ${wanted.filter}\r\n")
                        writer.flush()
                        current = wanted
                    }
                    if (System.currentTimeMillis() - lastKeepalive > 240_000) {
                        writer.write("#keepalive\r\n")
                        writer.flush()
                        lastKeepalive = System.currentTimeMillis()
                    }
                }
            }
            while (currentCoroutineContext().isActive) {
                val line = reader.readLine() ?: break
                OgnAprsParser.parse(line)?.let { onBeacon(it) }
            }
            sender.cancel()
        } finally {
            closer.cancel()
            runCatching { socket.close() }
        }
    }
}

/**
 * Turns OGN beacons into [Aircraft] while applying OGN's data-usage rules:
 * - devices broadcasting the no-tracking or stealth flag are never shown;
 * - devices whose owner set "tracked = N" in the DDB are never shown;
 * - devices without "identified = Y" in the DDB (including those not registered at all) are
 *   shown anonymously, under a pseudonymous id that can't be traced back to the device.
 */
class OgnMapper(private val secret: String = UUID.randomUUID().toString()) {

    fun toAircraft(b: OgnBeacon, ddb: DeviceDatabase, today: LocalDate = LocalDate.now(ZoneOffset.UTC)): Aircraft? {
        if (b.noTrack || b.stealth) return null
        if (b.aircraftType == OgnAircraftType.STATIC) return null
        val entry = ddb.lookup(b.address, b.addressType)
        if (entry != null && !entry.isTracked) return null
        val identified = entry?.isIdentified == true

        val hex = when {
            !identified -> "ogn-" + pseudonym(b.address, today)
            b.addressType == OgnAddressType.ICAO -> b.address.lowercase(Locale.ROOT)
            else -> "ogn-" + b.address.lowercase(Locale.ROOT)
        }
        val registration = entry?.registration?.takeIf { identified && it.isNotBlank() }
        val cn = entry?.cn?.takeIf { identified && it.isNotBlank() }
        val model = entry?.model?.takeIf { identified && it.isNotBlank() && !it.equals("Unknown", true) }
        val gs = b.groundSpeedKt
        val climb = b.climbFpm
        val onGround = b.aircraftType == OgnAircraftType.GROUND ||
            (b.aircraftType != OgnAircraftType.BALLOON && gs != null && gs <= 2.0 && abs(climb ?: 0) < 60)
        return Aircraft(
            hex = hex,
            callsign = cn ?: registration,
            registration = registration,
            typeCode = when (b.aircraftType) {
                OgnAircraftType.GLIDER -> "GLID"
                OgnAircraftType.BALLOON -> "BALL"
                OgnAircraftType.AIRSHIP -> "SHIP"
                else -> null
            },
            typeDescription = model ?: b.aircraftType.label,
            operator = null,
            lat = b.lat,
            lon = b.lon,
            altitudeFt = if (b.aircraftType == OgnAircraftType.GROUND) null else b.altitudeFt,
            onGround = onGround,
            groundSpeedKt = gs,
            trackDeg = b.trackDeg,
            verticalRateFpm = climb,
            squawk = null,
            emergencyStatus = null,
            category = categoryOf(b.aircraftType),
            source = when {
                b.protocol.startsWith("OGFLR") -> PositionSource.FLARM
                b.protocol == "OGNFNT" -> PositionSource.FANET
                else -> PositionSource.OGN
            },
            isMilitary = false,
            isInteresting = false,
            isPia = false,
            isLadd = false,
            positionTimeMillis = b.timeMillis,
            rawText = if (identified) b.raw else null,
        )
    }

    /** Stable for the day, different every day and per install, not reversible. */
    fun pseudonym(address: String, day: LocalDate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$secret|$day|$address".toByteArray())
        return digest.take(3).joinToString("") { "%02x".format(it) }
    }

    companion object {
        fun categoryOf(type: OgnAircraftType): String? = when (type) {
            OgnAircraftType.GLIDER -> "B1"
            OgnAircraftType.BALLOON, OgnAircraftType.AIRSHIP -> "B2"
            OgnAircraftType.PARACHUTE -> "B3"
            OgnAircraftType.HANG_GLIDER, OgnAircraftType.PARAGLIDER -> "B4"
            OgnAircraftType.UAV -> "B6"
            OgnAircraftType.HELICOPTER -> "A7"
            OgnAircraftType.TOW_PLANE, OgnAircraftType.POWERED, OgnAircraftType.DROP_PLANE -> "A1"
            OgnAircraftType.JET -> "A2"
            OgnAircraftType.GROUND -> "C1"
            else -> null
        }
    }
}

/** Thrown when the device database can't be loaded: without it we can't honour privacy flags. */
class OgnUnavailableException : Exception("OGN device database unavailable")

/** Live OGN traffic for an area, as snapshots every ~1.5 s. */
class OgnFeed(
    private val client: OgnClient,
    private val ddb: OgnDdbRepository,
    private val mapper: OgnMapper = OgnMapper(),
) {
    fun traffic(area: StateFlow<OgnArea?>): Flow<List<Aircraft>> = flow {
        val db = ddb.load() ?: throw OgnUnavailableException()
        val latest = LinkedHashMap<String, Aircraft>()
        var lastEmit = 0L
        emit(emptyList())
        client.beacons(area).collect { beacon ->
            mapper.toAircraft(beacon, db)?.let { latest[it.hex] = it }
            val now = System.currentTimeMillis()
            if (now - lastEmit >= 1_500) {
                // OGN asks apps not to keep stale positions around; drop after 10 minutes of silence.
                latest.values.removeAll { now - it.positionTimeMillis > STALE_MS }
                emit(latest.values.toList())
                lastEmit = now
            }
        }
    }

    companion object {
        const val STALE_MS = 10 * 60_000L
        const val ATTRIBUTION = "Gliders & FLARM © Open Glider Network (ODbL)"
    }
}
