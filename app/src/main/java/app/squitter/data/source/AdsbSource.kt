package app.squitter.data.source

import app.squitter.domain.Aircraft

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
}

/** Thrown when the provider asks us to slow down (HTTP 429). */
class RateLimitedException(val retryAfterMs: Long?) : Exception("Rate limited")
