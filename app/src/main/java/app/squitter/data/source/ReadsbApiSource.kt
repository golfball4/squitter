package app.squitter.data.source

import app.squitter.data.model.AircraftDto
import app.squitter.data.model.Altitude
import app.squitter.data.model.ReadsbResponse
import app.squitter.domain.Aircraft
import app.squitter.domain.PositionSource
import java.util.Locale
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.GET
import retrofit2.http.Url

private interface ReadsbApi {
    @GET
    suspend fun get(@Url path: String): ReadsbResponse
}

/**
 * Any ADSBx-v2 compatible ("readsb re-api" style) HTTP API. The concrete providers only
 * differ in base URL, path layout, limits and attribution.
 */
class ReadsbApiSource(
    override val id: String,
    override val displayName: String,
    override val attribution: String,
    override val minRequestIntervalMs: Long,
    override val maxRadiusNm: Int,
    baseUrl: String,
    private val paths: Paths,
    client: OkHttpClient,
    json: Json,
    private val clock: () -> Long = System::currentTimeMillis,
) : AdsbSource {

    data class Paths(
        val point: (lat: String, lon: String, radiusNm: Int) -> String,
        val hex: (String) -> String,
        val callsign: (String) -> String,
        val registration: (String) -> String,
    )

    private val api = Retrofit.Builder()
        .baseUrl(baseUrl)
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(ReadsbApi::class.java)

    override suspend fun aircraftNear(lat: Double, lon: Double, radiusNm: Int) =
        fetch(paths.point(lat.coord(), lon.coord(), radiusNm.coerceIn(1, maxRadiusNm)))

    override suspend fun byHex(hex: String) = fetch(paths.hex(hex.lowercase(Locale.ROOT)))
    override suspend fun byCallsign(callsign: String) = fetch(paths.callsign(callsign.uppercase(Locale.ROOT)))
    override suspend fun byRegistration(registration: String) =
        fetch(paths.registration(registration.uppercase(Locale.ROOT)))

    private suspend fun fetch(path: String): List<Aircraft> {
        val response = try {
            api.get(path)
        } catch (e: HttpException) {
            if (e.code() == 429) {
                val retryAfter = e.response()?.headers()?.get("Retry-After")?.toLongOrNull()
                throw RateLimitedException(retryAfter?.times(1000))
            }
            // Lookup endpoints answer 404 for "nothing found" on some servers.
            if (e.code() == 404) return emptyList()
            throw e
        }
        val receivedAt = clock()
        return response.all.mapNotNull { it.toDomain(receivedAt) }
    }

    private fun Double.coord() = String.format(Locale.ROOT, "%.4f", this)

    companion object {
        /** adsb.lol: open API, ODbL data, dynamic rate limits. */
        fun adsbLol(client: OkHttpClient, json: Json) = ReadsbApiSource(
            id = "adsb.lol",
            displayName = "adsb.lol",
            attribution = "Aircraft data © adsb.lol contributors (ODbL)",
            minRequestIntervalMs = 2_000,
            maxRadiusNm = 250,
            baseUrl = "https://api.adsb.lol/",
            paths = Paths(
                point = { lat, lon, r -> "v2/point/$lat/$lon/$r" },
                hex = { "v2/hex/$it" },
                callsign = { "v2/callsign/$it" },
                registration = { "v2/reg/$it" },
            ),
            client = client,
            json = json,
        )

        /** adsb.fi open data: 1 request/second, personal non-commercial use, attribution required. */
        fun adsbFi(client: OkHttpClient, json: Json) = ReadsbApiSource(
            id = "adsb.fi",
            displayName = "adsb.fi",
            attribution = "Aircraft data from adsb.fi (adsb.fi)",
            minRequestIntervalMs = 1_100,
            maxRadiusNm = 250,
            baseUrl = "https://opendata.adsb.fi/api/",
            paths = Paths(
                point = { lat, lon, r -> "v3/lat/$lat/lon/$lon/dist/$r" },
                hex = { "v2/hex/$it" },
                callsign = { "v2/callsign/$it" },
                registration = { "v2/registration/$it" },
            ),
            client = client,
            json = json,
        )
    }
}

internal fun AircraftDto.toDomain(receivedAtMillis: Long): Aircraft? {
    val lat = lat ?: return null
    val lon = lon ?: return null
    val flags = dbFlags ?: 0
    val ageMs = ((seenPos ?: seen ?: 0.0) * 1000).toLong()
    return Aircraft(
        hex = hex.trim().lowercase(Locale.ROOT),
        callsign = flight?.trim()?.takeIf { it.isNotEmpty() },
        registration = r?.trim()?.takeIf { it.isNotEmpty() },
        typeCode = t?.trim()?.takeIf { it.isNotEmpty() },
        typeDescription = desc?.trim()?.takeIf { it.isNotEmpty() },
        operator = ownOp?.trim()?.takeIf { it.isNotEmpty() },
        lat = lat,
        lon = lon,
        altitudeFt = (altBaro as? Altitude.Feet)?.value ?: altGeom,
        onGround = altBaro == Altitude.Ground,
        groundSpeedKt = gs,
        trackDeg = track ?: calcTrack ?: trueHeading ?: magHeading,
        verticalRateFpm = baroRate ?: geomRate,
        squawk = squawk,
        emergencyStatus = emergency,
        category = category,
        source = positionSource(),
        isMilitary = flags and 1 != 0,
        isInteresting = flags and 2 != 0,
        isPia = flags and 4 != 0,
        isLadd = flags and 8 != 0,
        positionTimeMillis = receivedAtMillis - ageMs,
    )
}

private fun AircraftDto.positionSource(): PositionSource = when {
    type == "mlat" || mlat?.contains("lat") == true -> PositionSource.MLAT
    type?.startsWith("tisb") == true || tisb?.contains("lat") == true -> PositionSource.TISB
    type?.startsWith("adsr") == true -> PositionSource.ADSR
    type?.startsWith("adsb") == true -> PositionSource.ADSB
    type == "mode_s" -> PositionSource.MODE_S
    else -> PositionSource.OTHER
}
