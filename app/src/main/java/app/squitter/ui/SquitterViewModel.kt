package app.squitter.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.squitter.data.AircraftRepository
import app.squitter.data.SavedCamera
import app.squitter.data.photo.AircraftPhoto
import app.squitter.data.photo.AircraftPhotoSource
import app.squitter.domain.Aircraft
import app.squitter.domain.Geo
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The part of the world the map currently shows. */
data class Viewport(val lat: Double, val lon: Double, val radiusNm: Double, val zoom: Double)

data class FeedStatus(
    val sourceName: String? = null,
    val attribution: String? = null,
    val lastUpdateMillis: Long = 0,
    val error: String? = null,
    /** True when the visible area is larger than the API's maximum radius. */
    val areaTruncated: Boolean = false,
)

data class SearchState(
    val query: String = "",
    val active: Boolean = false,
    val loading: Boolean = false,
    val results: List<Aircraft> = emptyList(),
)

sealed interface PhotoState {
    data object None : PhotoState
    data object Loading : PhotoState
    data class Loaded(val photo: AircraftPhoto) : PhotoState
}

data class UiState(
    /** Latest snapshot keyed by hex. Replaced as a whole on every poll. */
    val aircraft: Map<String, Aircraft> = emptyMap(),
    val selectedHex: String? = null,
    /** Last known data of the selected aircraft, even if it has left the polled area. */
    val selected: Aircraft? = null,
    val selectedInView: Boolean = true,
    val following: Boolean = false,
    val status: FeedStatus = FeedStatus(),
    val photo: PhotoState = PhotoState.None,
    val search: SearchState = SearchState(),
) {
    val emergencies: List<Aircraft>
        get() = aircraft.values.filter { it.emergency != null }.sortedBy { it.emergency }
}

class SquitterViewModel(
    private val repository: AircraftRepository,
    private val photos: AircraftPhotoSource,
    /** Where the map starts. */
    val initialCamera: SavedCamera,
    private val saveCamera: (SavedCamera) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val _state = MutableStateFlow(UiState(status = FeedStatus(sourceName = repository.primary.displayName, attribution = repository.primary.attribution)))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val viewport = MutableStateFlow<Viewport?>(null)
    private val foreground = MutableStateFlow(false)
    private val searchQuery = MutableStateFlow("")

    init {
        viewModelScope.launch { pollWhileForeground() }
        viewModelScope.launch { searchLoop() }
        viewModelScope.launch { photoLoop() }
    }

    /** Loads the photo for whichever aircraft is selected; switching selection cancels the old load. */
    private suspend fun photoLoop() {
        state.map { it.selectedHex to (it.selected?.registration) }
            .distinctUntilChangedBy { it.first }
            .collectLatest { (hex, registration) ->
                if (hex == null) {
                    _state.update { it.copy(photo = PhotoState.None) }
                    return@collectLatest
                }
                _state.update { it.copy(photo = PhotoState.Loading) }
                val photo = photos.photoFor(hex, registration)
                _state.update { s ->
                    if (s.selectedHex != hex) s
                    else s.copy(photo = photo?.let { PhotoState.Loaded(it) } ?: PhotoState.None)
                }
            }
    }

    // region Map / lifecycle input

    fun onForegroundChanged(isForeground: Boolean) {
        foreground.value = isForeground
    }

    fun onViewportChanged(newViewport: Viewport, settled: Boolean) {
        viewport.value = newViewport
        if (settled) saveCamera(SavedCamera(newViewport.lat, newViewport.lon, newViewport.zoom))
    }

    // endregion

    // region Selection / follow

    fun select(hex: String?) {
        _state.update { s ->
            if (hex == null) {
                s.copy(selectedHex = null, selected = null, following = false)
            } else {
                val ac = s.aircraft[hex] ?: s.search.results.firstOrNull { it.hex == hex }
                s.copy(selectedHex = hex, selected = ac, selectedInView = ac != null, following = s.following && s.selectedHex == hex)
            }
        }
    }

    fun setFollowing(follow: Boolean) {
        _state.update { it.copy(following = follow && it.selectedHex != null) }
    }

    // endregion

    // region Search

    fun onSearchActiveChanged(active: Boolean) {
        _state.update { it.copy(search = if (active) it.search.copy(active = true) else SearchState()) }
        if (!active) searchQuery.value = ""
    }

    fun onSearchQueryChanged(query: String) {
        searchQuery.value = query
        _state.update { s ->
            s.copy(search = s.search.copy(query = query, results = localMatches(query, s.aircraft.values), loading = query.trim().length >= 2))
        }
    }

    fun onSearchResultChosen(aircraft: Aircraft) = focusOn(aircraft)

    /** Select an aircraft and fly the map to it (search results, emergency alerts). */
    fun focusOn(aircraft: Aircraft) {
        _state.update { s ->
            s.copy(
                search = SearchState(),
                selectedHex = aircraft.hex,
                selected = s.aircraft[aircraft.hex] ?: aircraft,
                selectedInView = true,
                following = true,
            )
        }
        searchQuery.value = ""
    }

    @OptIn(FlowPreview::class)
    private suspend fun searchLoop() {
        searchQuery.debounce(400).collectLatest { query ->
            if (query.trim().length < 2) {
                _state.update { it.copy(search = it.search.copy(loading = false)) }
                return@collectLatest
            }
            val remote = try {
                repository.search(query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            _state.update { s ->
                if (s.search.query != query) return@update s
                val local = localMatches(query, s.aircraft.values)
                val merged = (remote + local).distinctBy { it.hex }
                s.copy(search = s.search.copy(results = merged, loading = false))
            }
        }
    }

    private fun localMatches(rawQuery: String, aircraft: Collection<Aircraft>): List<Aircraft> {
        val q = rawQuery.trim().uppercase(Locale.ROOT)
        if (q.isEmpty()) return emptyList()
        fun score(a: Aircraft): Int? {
            val fields = listOfNotNull(a.callsign, a.registration, a.hex.uppercase(Locale.ROOT))
                .map { it.uppercase(Locale.ROOT) }
            return when {
                fields.any { it == q } -> 0
                fields.any { it.startsWith(q) } -> 1
                fields.any { it.replace("-", "").startsWith(q.replace("-", "")) } -> 2
                q.length >= 3 && fields.any { it.contains(q) } -> 3
                else -> null
            }
        }
        return aircraft.mapNotNull { a -> score(a)?.let { a to it } }
            .sortedWith(compareBy({ it.second }, { it.first.callsign ?: it.first.registration ?: it.first.hex }))
            .take(30)
            .map { it.first }
    }

    // endregion

    // region Polling

    private suspend fun pollWhileForeground() {
        foreground.collectLatest { fg ->
            if (fg) pollLoop()
        }
    }

    /**
     * Polls the visible area. The loop never restarts on camera moves (which would spam the
     * API while panning or following); instead a significant viewport change just ends the
     * wait early. The repository enforces each provider's minimum request interval.
     */
    private suspend fun pollLoop() {
        var lastPolled: Viewport? = null
        while (true) {
            val vp = viewport.value ?: viewport.first { it != null }!!
            poll(vp)
            lastPolled = vp
            withTimeoutOrNull(POLL_INTERVAL_MS) {
                viewport.first { it != null && movedSignificantly(lastPolled, it) }
                delay(SETTLE_MS) // let a fling/zoom settle before asking again
            }
        }
    }

    private fun movedSignificantly(old: Viewport?, new: Viewport): Boolean {
        if (old == null) return true
        val moved = Geo.distanceNm(old.lat, old.lon, new.lat, new.lon)
        return moved > old.radiusNm * 0.25 || new.radiusNm > old.radiusNm * 1.3
    }

    private suspend fun poll(vp: Viewport) {
        val maxRadius = repository.primary.maxRadiusNm
        // Ask a little beyond the visible area so aircraft don't pop in at the edges.
        val radius = (vp.radiusNm * 1.1).toInt().coerceIn(5, maxRadius)
        try {
            val result = repository.aircraftNear(vp.lat, vp.lon, radius)
            val byHex = result.aircraft.associateByTo(LinkedHashMap()) { it.hex }
            val selectedHex = _state.value.selectedHex
            if (selectedHex != null && selectedHex !in byHex) {
                repository.byHex(selectedHex)?.let { byHex[it.hex] = it }
            }
            _state.update { s ->
                val selected = s.selectedHex?.let { byHex[it] } ?: s.selected?.takeIf { it.hex == s.selectedHex }
                s.copy(
                    aircraft = byHex,
                    selected = selected,
                    selectedInView = s.selectedHex == null || s.selectedHex in byHex,
                    status = FeedStatus(
                        sourceName = result.source.displayName,
                        attribution = result.source.attribution,
                        lastUpdateMillis = clock(),
                        error = null,
                        areaTruncated = vp.radiusNm > maxRadius,
                    ),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(status = it.status.copy(error = "Can't reach the feed, retrying…", areaTruncated = vp.radiusNm > maxRadius)) }
        }
    }

    // endregion

    companion object {
        const val POLL_INTERVAL_MS = 3_000L
        private const val SETTLE_MS = 300L
    }
}
