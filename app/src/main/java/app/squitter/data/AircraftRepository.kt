package app.squitter.data

import app.squitter.data.source.AdsbSource
import app.squitter.data.source.GlobalQuery
import app.squitter.data.source.RateLimitedException
import app.squitter.domain.Aircraft
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

data class AreaResult(val aircraft: List<Aircraft>, val source: AdsbSource)

/**
 * Talks to an ordered list of [AdsbSource]s: the first is preferred, later ones are
 * fallbacks used when an earlier one fails. Every request is throttled per source so we
 * never exceed a provider's rate limit, no matter how often callers ask.
 */
class AircraftRepository(
    private val sources: List<AdsbSource>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    init {
        require(sources.isNotEmpty())
    }

    private class Throttle {
        val mutex = Mutex()
        var nextAllowedAt = 0L
    }

    private val throttles = sources.associate { it.id to Throttle() }

    /** Index of the source that last answered; we stick with a working fallback for a while. */
    @Volatile private var activeIndex = 0
    @Volatile private var fallbackSince = 0L

    val primary: AdsbSource get() = sources.first()

    suspend fun aircraftNear(lat: Double, lon: Double, radiusNm: Int): AreaResult {
        // Periodically retry the preferred source after falling back.
        if (activeIndex != 0 && clock() - fallbackSince > PRIMARY_RETRY_MS) activeIndex = 0
        var lastError: Exception? = null
        val start = activeIndex
        for (offset in sources.indices) {
            val i = (start + offset) % sources.size
            val source = sources[i]
            try {
                val list = throttled(source) { source.aircraftNear(lat, lon, radiusNm) }
                if (i != activeIndex) {
                    activeIndex = i
                    fallbackSince = clock()
                }
                return AreaResult(list, source)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is RateLimitedException) backOff(source, e.retryAfterMs ?: RATE_LIMIT_BACKOFF_MS)
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("No source available")
    }

    /** Worldwide list (military, LADD, squawk, type) from the first source that offers it. */
    suspend fun global(query: GlobalQuery): List<Aircraft> {
        var lastError: Exception? = null
        for (source in sources.filter { it.supports(query) }) {
            try {
                return throttled(source) { source.global(query) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is RateLimitedException) backOff(source, e.retryAfterMs ?: RATE_LIMIT_BACKOFF_MS)
                lastError = e
            }
        }
        throw lastError ?: UnsupportedOperationException("No source supports $query")
    }

    /** Raw record from a specific source, e.g. adsb.fi for its owner/year fields. Null if unknown. */
    suspend fun rawByHexFrom(sourceId: String, hex: String): JsonObject? {
        val source = sources.firstOrNull { it.id == sourceId } ?: return null
        return throttled(source) { source.rawByHex(hex) }
    }

    suspend fun rawByHex(hex: String): JsonObject? {
        val source = sources[activeIndex]
        return throttled(source) { source.rawByHex(hex) }
    }

    /** Looks up one aircraft wherever it is, e.g. a selected aircraft that left the map area. */
    suspend fun byHex(hex: String): Aircraft? =
        lookup(sources[activeIndex]) { byHex(hex) }.firstOrNull { it.hex == hex.lowercase(Locale.ROOT) }

    /**
     * Search by callsign, registration or hex. Exact lookups run against the API; the
     * caller can merge these with prefix matches from what is already on the map.
     */
    suspend fun search(rawQuery: String): List<Aircraft> = coroutineScope {
        val query = rawQuery.trim().uppercase(Locale.ROOT)
        if (query.length < 2) return@coroutineScope emptyList()
        val source = sources[activeIndex]
        val lookups = buildList {
            if (HEX.matches(query)) add(async { lookup(source) { byHex(query) } })
            if (CALLSIGN.matches(query)) add(async { lookup(source) { byCallsign(query) } })
            if (REGISTRATION.matches(query)) add(async { lookup(source) { byRegistration(query) } })
        }
        lookups.flatMap { it.await() }.distinctBy { it.hex }
    }

    private suspend fun lookup(source: AdsbSource, block: suspend AdsbSource.() -> List<Aircraft>) = try {
        throttled(source) { source.block() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    private suspend fun <T> throttled(source: AdsbSource, block: suspend () -> T): T {
        val throttle = throttles.getValue(source.id)
        throttle.mutex.withLock {
            val wait = throttle.nextAllowedAt - clock()
            if (wait > 0) delay(wait)
            throttle.nextAllowedAt = clock() + source.minRequestIntervalMs
        }
        return block()
    }

    private fun backOff(source: AdsbSource, ms: Long) {
        val throttle = throttles.getValue(source.id)
        throttle.nextAllowedAt = maxOf(throttle.nextAllowedAt, clock() + ms)
    }

    companion object {
        private const val PRIMARY_RETRY_MS = 60_000L
        private const val RATE_LIMIT_BACKOFF_MS = 10_000L
        private val HEX = Regex("^~?[0-9A-F]{6}$")
        private val CALLSIGN = Regex("^[A-Z0-9]{2,8}$")
        private val REGISTRATION = Regex("^[A-Z0-9-]{2,10}$")
    }
}
