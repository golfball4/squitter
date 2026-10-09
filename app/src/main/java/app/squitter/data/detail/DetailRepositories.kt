package app.squitter.data.detail

import android.util.LruCache
import app.squitter.data.getText
import app.squitter.domain.Geo
import app.squitter.domain.TrackPoint
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient

/**
 * Full flight history of one aircraft from adsb.lol's tar1090 traces (same files the
 * adsb.lol map uses): trace_full holds the day so far, trace_recent the last minutes.
 */
class TraceRepository(private val client: OkHttpClient, private val json: Json) {

    suspend fun trace(hex: String): List<TrackPoint> = coroutineScope {
        val h = hex.lowercase(Locale.ROOT)
        val dir = h.takeLast(2)
        val full = async { fetch("https://adsb.lol/data/traces/$dir/trace_full_$h.json") }
        val recent = async { fetch("https://adsb.lol/data/traces/$dir/trace_recent_$h.json") }
        val a = full.await()
        val b = recent.await()
        val lastFull = a.lastOrNull()?.timeMillis ?: Long.MIN_VALUE
        a + b.filter { it.timeMillis > lastFull }
    }

    private suspend fun fetch(url: String): List<TrackPoint> = try {
        client.getText(url)?.let { parseTrace(json, it) }.orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    companion object {
        /** Parses a tar1090 trace file: `timestamp` (s) plus rows of [dt, lat, lon, alt|"ground", gs, track, flags, vrate, …]. */
        fun parseTrace(json: Json, text: String): List<TrackPoint> {
            val root = json.parseToJsonElement(text).jsonObject
            val base = root["timestamp"]?.jsonPrimitive?.doubleOrNull ?: return emptyList()
            val rows = root["trace"] as? JsonArray ?: return emptyList()
            return rows.mapNotNull { row ->
                val r = row as? JsonArray ?: return@mapNotNull null
                fun num(i: Int) = (r.getOrNull(i) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull
                val dt = num(0) ?: return@mapNotNull null
                val lat = num(1) ?: return@mapNotNull null
                val lon = num(2) ?: return@mapNotNull null
                val altEl = r.getOrNull(3) as? JsonPrimitive
                val onGround = altEl?.isString == true && altEl.content == "ground"
                TrackPoint(
                    timeMillis = ((base + dt) * 1000).toLong(),
                    lat = lat,
                    lon = lon,
                    altitudeFt = if (onGround) null else altEl?.intOrNull ?: altEl?.doubleOrNull?.toInt(),
                    onGround = onGround,
                    groundSpeedKt = num(4),
                    trackDeg = num(5),
                    verticalRateFpm = num(7)?.toInt(),
                )
            }
        }
    }
}

@Serializable
data class RouteAirport(
    val name: String? = null,
    val icao: String? = null,
    val iata: String? = null,
    val location: String? = null,
    @SerialName("countryiso2") val country: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
) {
    val code: String get() = iata ?: icao ?: "?"
}

data class FlightRoute(
    val callsign: String,
    val airports: List<RouteAirport>,
    /** False when the aircraft is nowhere near this route (stale or reused callsign). */
    val plausible: Boolean,
) {
    val origin: RouteAirport? get() = airports.firstOrNull()
    val destination: RouteAirport? get() = airports.lastOrNull()
}

/** Callsign → route from the VRS standing data that adsb.lol publishes. */
class RouteRepository(private val client: OkHttpClient, private val json: Json) {
    @Serializable
    private data class Dto(
        val callsign: String? = null,
        @SerialName("_airports") val airports: List<RouteAirport> = emptyList(),
    )

    private object Missing
    private val cache = LruCache<String, Any>(200)

    suspend fun route(callsign: String, lat: Double, lon: Double): FlightRoute? {
        val cs = callsign.trim().uppercase(Locale.ROOT)
        if (cs.length < 3) return null
        val cached = cache.get(cs)
        val dto: Dto = when {
            cached === Missing -> null
            cached is Dto -> cached
            else -> try {
                val text = client.getText("https://vrs-standing-data.adsb.lol/routes/${cs.take(2)}/$cs.json")
                val parsed = text?.let { runCatching { json.decodeFromString(Dto.serializer(), it) }.getOrNull() }
                cache.put(cs, parsed ?: Missing)
                parsed
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // transient: not cached
            }
        } ?: return null
        if (dto.airports.size < 2) return null
        return FlightRoute(cs, dto.airports, plausible(dto.airports, lat, lon))
    }

    companion object {
        /** True if the position lies roughly along one of the route's legs. */
        fun plausible(airports: List<RouteAirport>, lat: Double, lon: Double): Boolean {
        val pts = airports.mapNotNull { a -> a.lat?.let { la -> a.lon?.let { lo -> la to lo } } }
        if (pts.size < 2) return true
        return pts.zipWithNext().any { (a, b) ->
            val direct = Geo.distanceNm(a.first, a.second, b.first, b.second)
            val via = Geo.distanceNm(a.first, a.second, lat, lon) + Geo.distanceNm(lat, lon, b.first, b.second)
            via <= direct * 1.25 + 120
        }
    }
    }
}

/** Airframe facts beyond what the live feed carries. */
data class AircraftInfo(
    val manufacturer: String? = null,
    val model: String? = null,
    val owner: String? = null,
    val operatorCode: String? = null,
    val yearBuilt: Int? = null,
    val description: String? = null,
)

/**
 * Combines hexdb.io (manufacturer, model, registered owner) with the FAA-derived owner and
 * year that adsb.fi includes for many aircraft.
 */
class AircraftInfoRepository(
    private val client: OkHttpClient,
    private val json: Json,
    /** Looks the aircraft up on adsb.fi (respecting its rate limit). */
    private val adsbFiRecord: suspend (hex: String) -> JsonObject?,
) {
    @Serializable
    private data class HexDb(
        @SerialName("Manufacturer") val manufacturer: String? = null,
        @SerialName("Type") val type: String? = null,
        @SerialName("RegisteredOwners") val owners: String? = null,
        @SerialName("OperatorFlagCode") val operatorFlag: String? = null,
    )

    private val cache = LruCache<String, AircraftInfo>(200)

    suspend fun info(hex: String): AircraftInfo = cache.get(hex) ?: coroutineScope {
        val hexDb = async {
            try {
                client.getText("https://hexdb.io/api/v1/aircraft/${hex.uppercase(Locale.ROOT)}")
                    ?.let { runCatching { json.decodeFromString(HexDb.serializer(), it) }.getOrNull() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        val fi = async {
            try {
                adsbFiRecord(hex)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        val h = hexDb.await()
        val record = fi.await()?.get("ac")?.jsonArray?.firstOrNull()?.jsonObject
        fun str(key: String) = (record?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        AircraftInfo(
            manufacturer = h?.manufacturer?.takeIf { it.isNotBlank() },
            model = h?.type?.takeIf { it.isNotBlank() },
            owner = str("ownOp") ?: h?.owners?.takeIf { it.isNotBlank() },
            operatorCode = h?.operatorFlag?.takeIf { it.isNotBlank() },
            yearBuilt = str("year")?.toIntOrNull(),
            description = str("desc"),
        ).also { cache.put(hex, it) }
    }
}
