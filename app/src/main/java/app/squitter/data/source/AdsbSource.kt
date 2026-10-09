package app.squitter.data.source

import app.squitter.domain.Aircraft
import kotlinx.serialization.json.JsonObject

/** Worldwide lists some providers offer in addition to area queries. */
sealed interface GlobalQuery {
    data object Military : GlobalQuery
    data object Ladd : GlobalQuery
    data object Pia : GlobalQuery
    data class Squawk(val squawk: String) : GlobalQuery
    data class Type(val typeCode: String) : GlobalQuery
}

/**
 * A provider of live aircraft. Implementations must be safe to call from any coroutine;
 * callers are responsible for respecting [minRequestIntervalMs].
 */
interface AdsbSource {
    val id: String
    val displayName: String
    /** Attribution text that must be shown while this source's data is on screen. */
    val attribution: String
    /** Minimum time between two requests to stay within the provider's rate limit. */
    val minRequestIntervalMs: Long
    /** Largest radius the area endpoint accepts. */
    val maxRadiusNm: Int

    suspend fun aircraftNear(lat: Double, lon: Double, radiusNm: Int): List<Aircraft>
    suspend fun byHex(hex: String): List<Aircraft>
    suspend fun byCallsign(callsign: String): List<Aircraft>
    suspend fun byRegistration(registration: String): List<Aircraft>

    fun supports(query: GlobalQuery): Boolean = false
    suspend fun global(query: GlobalQuery): List<Aircraft> = throw UnsupportedOperationException()

    /** The provider's full JSON record for one aircraft, for the raw-data view. */
    suspend fun rawByHex(hex: String): JsonObject? = null
}

/** Thrown when the provider asks us to slow down (HTTP 429). */
class RateLimitedException(val retryAfterMs: Long?) : Exception("Rate limited")
