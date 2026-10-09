package app.squitter.data.photo

import android.util.LruCache
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/** A photo of a specific airframe plus the credit its terms require us to show. */
data class AircraftPhoto(
    val imageUrl: String,
    val width: Int?,
    val height: Int?,
    val photographer: String,
    /** Page on the provider's site; the image must link here. */
    val linkUrl: String,
    val providerName: String,
)

interface AircraftPhotoSource {
    /** Returns null when the provider has no photo of this airframe. */
    suspend fun photoFor(hex: String, registration: String?): AircraftPhoto?
}

/**
 * Planespotters.net photo API, the same source ADS-B Exchange uses. Free, no key, one
 * photo per airframe. Terms: credit the photographer next to the image, link the image to
 * the photo page from the response, don't paywall it, and send a User-Agent with a
 * contact URL (our shared OkHttp client does). Requests only happen when the user opens an
 * aircraft, and results (including "no photo") are cached for the session.
 */
class PlanespottersPhotoSource(
    private val client: OkHttpClient,
    private val json: Json,
) : AircraftPhotoSource {

    @Serializable
    private data class Response(val photos: List<Photo> = emptyList())

    @Serializable
    private data class Photo(
        val thumbnail: Thumb? = null,
        @SerialName("thumbnail_large") val thumbnailLarge: Thumb? = null,
        val link: String? = null,
        val photographer: String? = null,
    )

    @Serializable
    private data class Thumb(val src: String, val size: Size? = null)

    @Serializable
    private data class Size(val width: Int? = null, val height: Int? = null)

    private object Missing

    private val cache = LruCache<String, Any>(300)
    private val mutex = Mutex()

    override suspend fun photoFor(hex: String, registration: String?): AircraftPhoto? {
        val key = hex.lowercase(Locale.ROOT)
        cache.get(key)?.let { return it as? AircraftPhoto }
        // One request at a time keeps us well clear of their burst throttling.
        return mutex.withLock {
            cache.get(key)?.let { return@withLock it as? AircraftPhoto }
            try {
                val photo = fetch("hex/$key")
                    ?: registration?.takeIf { it.isNotBlank() }?.let { fetch("reg/${it.uppercase(Locale.ROOT)}") }
                cache.put(key, photo ?: Missing)
                photo
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // network trouble: don't cache, try again next time the aircraft is opened
            }
        }
    }

    /** Null when there is no photo; throws on network or server errors. */
    private suspend fun fetch(path: String): AircraftPhoto? {
        val request = Request.Builder().url("https://api.planespotters.net/pub/photos/$path").build()
        val body = withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                if (response.code == 404) return@withContext null
                if (!response.isSuccessful) throw java.io.IOException("HTTP ${response.code}")
                response.body.string()
            }
        } ?: return null
        val photo = runCatching { json.decodeFromString(Response.serializer(), body) }.getOrNull()
            ?.photos?.firstOrNull() ?: return null
        val thumb = photo.thumbnailLarge ?: photo.thumbnail ?: return null
        val link = photo.link ?: return null
        return AircraftPhoto(
            imageUrl = thumb.src,
            width = thumb.size?.width,
            height = thumb.size?.height,
            photographer = photo.photographer?.takeIf { it.isNotBlank() } ?: "Unknown",
            linkUrl = link,
            providerName = "Planespotters.net",
        )
    }
}
