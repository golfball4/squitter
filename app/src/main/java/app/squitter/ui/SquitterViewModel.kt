package app.squitter.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.squitter.data.AircraftRepository
import app.squitter.data.SavedCamera
import app.squitter.data.SeenTypesStore
import app.squitter.data.detail.AircraftInfo
import app.squitter.data.detail.AircraftInfoRepository
import app.squitter.data.detail.FlightRoute
import app.squitter.data.detail.RouteRepository
import app.squitter.data.detail.TraceRepository
import app.squitter.data.location.LocationProvider
import app.squitter.data.ogn.OgnArea
import app.squitter.data.ogn.OgnFeed
import app.squitter.data.overlay.OverlayRepository
import app.squitter.data.photo.AircraftPhoto
import app.squitter.data.photo.AircraftPhotoSource
import app.squitter.data.playback.HistoryChunk
import app.squitter.data.playback.PlaybackRepository
import app.squitter.data.settings.AppSettings
import app.squitter.data.settings.GeoPoint
import app.squitter.data.settings.InMemorySettings
import app.squitter.data.settings.SettingsRepository
import app.squitter.data.settings.TrailMode
import app.squitter.data.source.GlobalQuery
import app.squitter.domain.Aircraft
import app.squitter.domain.FilterMatcher
import app.squitter.domain.Geo
import app.squitter.domain.TrackPoint
import app.squitter.domain.TrailStore
import app.squitter.domain.mergeTracks
import app.squitter.ui.map.OverlayData
import app.squitter.ui.map.RenderFrame
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The part of the world the map currently shows. */
data class Viewport(
    val lat: Double,
    val lon: Double,
    val radiusNm: Double,
    val zoom: Double,
    val south: Double = lat - 1,
    val west: Double = lon - 1,
    val north: Double = lat + 1,
    val east: Double = lon + 1,
) {
    fun contains(la: Double, lo: Double): Boolean =
        la in south..north && if (west <= east) lo in west..east else lo >= west || lo <= east
}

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

/** Extra information about the selected aircraft, loaded on demand. */
data class DetailState(
    val photo: PhotoState = PhotoState.None,
    val route: FlightRoute? = null,
    val info: AircraftInfo? = null,
    /** Flight history (trace + live points), oldest first. */
    val track: List<TrackPoint> = emptyList(),
    val trackLoading: Boolean = false,
)

data class PlaybackState(
    val timeMillis: Long,
    val playing: Boolean = false,
    /** Seconds of history per real second. */
    val speed: Int = 10,
    val loading: Boolean = true,
    val error: String? = null,
    val chunkStart: Long = 0,
    val chunkEnd: Long = 0,
)

/** Something tapped on the map that isn't an aircraft (METAR, TFR, airport). */
data class MapFeatureInfo(val title: String, val body: String)

/** One-off camera moves requested by the UI or view model. */
sealed interface CameraCommand {
    data class FlyTo(val lat: Double, val lon: Double, val zoom: Double? = null) : CameraCommand
}

data class UiState(
    /** Latest area snapshot keyed by hex. Replaced as a whole on every poll. */
    val aircraft: Map<String, Aircraft> = emptyMap(),
    /** Worldwide military (when enabled), merged under the area snapshot. */
    val worldwide: Map<String, Aircraft> = emptyMap(),
    /** Open Glider Network traffic (FLARM/FANET), merged under ADS-B. */
    val ogn: Map<String, Aircraft> = emptyMap(),
    /** Null when OGN is off or fine; otherwise why it isn't showing. */
    val ognError: String? = null,
    val selectedHex: String? = null,
    /** Last known data of the selected aircraft, even if it has left the polled area. */
    val selected: Aircraft? = null,
    val selectedInView: Boolean = true,
    val following: Boolean = false,
    val status: FeedStatus = FeedStatus(),
    val detail: DetailState = DetailState(),
    val search: SearchState = SearchState(),
    val settings: AppSettings = AppSettings(),
    val worldwideMilitary: Boolean = false,
    val myLocation: GeoPoint? = null,
    val playback: PlaybackState? = null,
    val featureInfo: MapFeatureInfo? = null,
    /** Bumped on every poll so map trails know when to rebuild. */
    val trailsVersion: Long = 0,
) {
    /** Everything live (area + worldwide), before the user's filter. */
    val allAircraft: Collection<Aircraft>
        get() = if (worldwide.isEmpty() && ogn.isEmpty()) aircraft.values else (ogn + worldwide + aircraft).values

    /** Data credits for what's on screen. */
    val attribution: String?
        get() = listOfNotNull(status.attribution, OgnFeed.ATTRIBUTION.takeIf { ogn.isNotEmpty() }).joinToString(" · ").ifEmpty { null }

    val emergencies: List<Aircraft>
        get() = allAircraft.filter { it.emergency != null }.sortedBy { it.emergency }

    val filterActive: Boolean get() = settings.filter.isActive

    /** Range rings are centred on the user, or their home location as a fallback. */
    val ringsCenter: GeoPoint?
        get() = if (settings.map.rangeRings) myLocation ?: settings.homeLocation else null
}

class SquitterViewModel(
    private val repository: AircraftRepository,
    private val photos: AircraftPhotoSource?,
    /** Where the map starts. */
    val initialCamera: SavedCamera,
    private val saveCamera: (SavedCamera) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val settingsRepo: SettingsRepository = InMemorySettings(),
    private val traces: TraceRepository? = null,
    private val routes: RouteRepository? = null,
    private val info: AircraftInfoRepository? = null,
    private val overlays: OverlayRepository? = null,
    private val history: PlaybackRepository? = null,
    private val location: LocationProvider? = null,
    private val seenTypes: SeenTypesStore? = null,
    private val ogn: OgnFeed? = null,
) : ViewModel() {

    private val _state = MutableStateFlow(
        UiState(
            status = FeedStatus(sourceName = repository.primary.displayName, attribution = repository.primary.attribution),
            settings = settingsRepo.settings.value,
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _overlayData = MutableStateFlow(OverlayData())
    val overlayData: StateFlow<OverlayData> = _overlayData.asStateFlow()

    private val _camera = MutableSharedFlow<CameraCommand>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val cameraCommands: SharedFlow<CameraCommand> = _camera.asSharedFlow()

    private val viewport = MutableStateFlow<Viewport?>(null)
    private val foreground = MutableStateFlow(false)
    private val searchQuery = MutableStateFlow("")
    private val locationPermissionVersion = MutableStateFlow(0)
    private val ognArea = MutableStateFlow<OgnArea?>(null)

    private val trails = TrailStore()
    /** Snapshot of all trails, refreshed per poll (only kept when trail mode is ALL). */
    private var allTrailsSnapshot: Map<String, List<TrackPoint>> = emptyMap()
    private var filterCache: Pair<app.squitter.data.settings.AircraftFilter, FilterMatcher>? = null
    /** Trace fetched for the selected aircraft (without live points). */
    private var selectedTrace: List<TrackPoint> = emptyList()
    private var historyChunk: HistoryChunk? = null

    init {
        viewModelScope.launch { settingsRepo.settings.collect { s -> _state.update { it.copy(settings = s) } } }
        viewModelScope.launch { pollWhileForeground() }
        viewModelScope.launch { searchLoop() }
        viewModelScope.launch { detailLoop() }
        viewModelScope.launch { routeLoop() }
        viewModelScope.launch { worldwideMilitaryLoop() }
        viewModelScope.launch { locationLoop() }
        viewModelScope.launch { overlayLoops() }
        viewModelScope.launch { ognLoop() }
    }

    // region Settings

    val settings: StateFlow<AppSettings> get() = settingsRepo.settings

    fun updateSettings(transform: (AppSettings) -> AppSettings) = settingsRepo.update(transform)

    // endregion

    // region Map / lifecycle input

    fun onForegroundChanged(isForeground: Boolean) {
        foreground.value = isForeground
    }

    fun onViewportChanged(newViewport: Viewport, settled: Boolean) {
        viewport.value = newViewport
        ognArea.value = OgnArea(newViewport.lat, newViewport.lon, (newViewport.radiusNm * 1.852 * 1.1).toInt().coerceIn(10, OGN_MAX_RADIUS_KM))
        if (settled) saveCamera(SavedCamera(newViewport.lat, newViewport.lon, newViewport.zoom))
    }

    fun currentViewport(): Viewport? = viewport.value

    fun onLocationPermissionChanged() {
        locationPermissionVersion.update { it + 1 }
    }

    fun flyTo(lat: Double, lon: Double, zoom: Double? = null) {
        _camera.tryEmit(CameraCommand.FlyTo(lat, lon, zoom))
    }

    fun flyToMyLocation(): Boolean {
        val loc = _state.value.myLocation ?: location?.lastKnown() ?: return false
        flyTo(loc.lat, loc.lon, maxOf(viewport.value?.zoom ?: 0.0, 9.0))
        return true
    }

    fun showFeatureInfo(info: MapFeatureInfo?) = _state.update { it.copy(featureInfo = info) }

    fun setWorldwideMilitary(enabled: Boolean) = _state.update {
        it.copy(worldwideMilitary = enabled, worldwide = if (enabled) it.worldwide else emptyMap())
    }

    /** What the map draws this frame. */
    fun frame(now: Long): Pair<RenderFrame, Boolean> {
        val s = _state.value
        val matcher = filterCache?.takeIf { it.first == s.settings.filter }?.second
            ?: FilterMatcher(s.settings.filter).also { filterCache = s.settings.filter to it }
        val playback = s.playback
        val chunk = historyChunk
        val vp = viewport.value
        val list: Collection<Aircraft> = if (playback != null) {
            if (chunk != null && vp != null) {
                chunk.snapshot(playback.timeMillis, vp.south - 0.5, vp.west - 0.5, vp.north + 0.5, vp.east + 0.5)
            } else {
                emptyList()
            }
        } else {
            val base = s.allAircraft
            // A selected aircraft found by search may not be in the area snapshot yet.
            s.selected?.takeIf { sel -> sel.hex !in s.aircraft && sel.hex !in s.worldwide && sel.hex !in s.ogn }?.let { base + it } ?: base
        }
        val filtered = if (s.filterActive) list.filter { it.hex == s.selectedHex || matcher.matches(it) } else list
        val frame = RenderFrame(
            aircraft = filtered,
            selectedHex = s.selectedHex,
            selectedTrack = if (playback == null) s.detail.track else emptyList(),
            allTrails = if (s.settings.map.trails == TrailMode.ALL && playback == null) allTrailsSnapshot else null,
            trailsVersion = s.trailsVersion,
            route = if (playback == null) s.detail.route else null,
            myLocation = s.myLocation.takeIf { s.settings.map.showMyLocation },
            ringsCenter = s.ringsCenter,
            deadReckon = playback == null,
        )
        return frame to s.following
    }

    /** Filtered aircraft inside the visible map area (for the list view). */
    fun aircraftInView(): List<Aircraft> {
        val (frame, _) = frame(clock())
        val vp = viewport.value ?: return frame.aircraft.toList()
        return frame.aircraft.filter { vp.contains(it.lat, it.lon) }
    }

    // endregion

    // region Selection / follow

    fun select(hex: String?) {
        _state.update { s ->
            if (hex == null) {
                s.copy(selectedHex = null, selected = null, following = false)
            } else {
                val ac = s.aircraft[hex] ?: s.worldwide[hex] ?: s.ogn[hex] ?: s.search.results.firstOrNull { it.hex == hex }
                    ?: playbackAircraft(hex)
                s.copy(selectedHex = hex, selected = ac, selectedInView = ac != null, following = s.following && s.selectedHex == hex)
            }
        }
    }

    private fun playbackAircraft(hex: String): Aircraft? {
        val pb = _state.value.playback ?: return null
        val chunk = historyChunk ?: return null
        val vp = viewport.value ?: return null
        return chunk.snapshot(pb.timeMillis, vp.south, vp.west, vp.north, vp.east).firstOrNull { it.hex == hex }
    }

    fun setFollowing(follow: Boolean) {
        _state.update { it.copy(following = follow && it.selectedHex != null) }
    }

    /** Select an aircraft and fly the map to it (search results, alerts, lists). */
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

    // endregion

    // region Search

    fun onSearchActiveChanged(active: Boolean) {
        _state.update { it.copy(search = if (active) it.search.copy(active = true) else SearchState()) }
        if (!active) searchQuery.value = ""
    }

    fun onSearchQueryChanged(query: String) {
        searchQuery.value = query
        _state.update { s ->
            s.copy(search = s.search.copy(query = query, results = localMatches(query, s.allAircraft), loading = query.trim().length >= 2))
        }
    }

    fun onSearchResultChosen(aircraft: Aircraft) = focusOn(aircraft)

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
                val local = localMatches(query, s.allAircraft)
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

    // region Selected aircraft details

    /** Photo, airframe info and trace for whichever aircraft is selected. */
    private suspend fun detailLoop() {
        state.map { it.selectedHex }.distinctUntilChanged().collectLatest { hex ->
            selectedTrace = emptyList()
            if (hex == null) {
                _state.update { it.copy(detail = DetailState()) }
                return@collectLatest
            }
            _state.update {
                it.copy(
                    detail = DetailState(
                        photo = if (photos != null) PhotoState.Loading else PhotoState.None,
                        track = trails.trail(hex),
                        trackLoading = traces != null,
                    ),
                )
            }
            coroutineScope {
                launch {
                    val reg = _state.value.selected?.registration
                    val photo = photos?.let { safe { it.photoFor(hex, reg) } }
                    updateDetail(hex) { it.copy(photo = photo?.let { p -> PhotoState.Loaded(p) } ?: PhotoState.None) }
                }
                // OGN-only ids aren't ICAO addresses: no ADS-B history or airframe records exist.
                val icao = !hex.startsWith("ogn-")
                if (icao) launch {
                    val i = info?.let { safe { it.info(hex) } }
                    updateDetail(hex) { it.copy(info = i) }
                }
                launch {
                    val t = if (icao) traces?.let { safe { it.trace(hex) } }.orEmpty() else emptyList()
                    selectedTrace = t
                    updateDetail(hex) { it.copy(track = mergeTracks(t, trails.trail(hex)), trackLoading = false) }
                }
            }
        }
    }

    /** Route needs the callsign, which may only arrive with a later poll. */
    private suspend fun routeLoop() {
        state.map { it.selectedHex to it.selected?.callsign }.distinctUntilChanged().collectLatest { (hex, callsign) ->
            if (hex == null || callsign == null || routes == null) {
                updateDetail(hex) { it.copy(route = null) }
                return@collectLatest
            }
            val sel = _state.value.selected ?: return@collectLatest
            val route = safe { routes.route(callsign, sel.lat, sel.lon) }
            updateDetail(hex) { it.copy(route = route) }
        }
    }

    private fun updateDetail(hex: String?, transform: (DetailState) -> DetailState) {
        _state.update { s -> if (s.selectedHex != hex) s else s.copy(detail = transform(s.detail)) }
    }

    /** Raw provider JSON for the raw-data view (the APRS beacon for OGN aircraft). */
    suspend fun rawRecord(hex: String): JsonObject? {
        val ognAircraft = _state.value.ogn[hex]
        if (ognAircraft != null || hex.startsWith("ogn-")) {
            return buildJsonObject {
                put("feed", "Open Glider Network (APRS)")
                put("id", hex)
                ognAircraft?.rawText?.let { put("beacon", it) }
                    ?: put("note", "Anonymous device: the owner hasn't allowed identification, so the raw beacon is hidden.")
            }
        }
        return repository.rawByHex(hex)
    }

    // endregion

    // region Polling

    private suspend fun pollWhileForeground() {
        combine(foreground, _state.map { it.playback != null }.distinctUntilChanged()) { fg, pb -> fg && !pb }
            .distinctUntilChanged()
            .collectLatest { active -> if (active) pollLoop() }
    }

    /**
     * Polls the visible area. The loop never restarts on camera moves (which would spam the
     * API while panning or following); instead a significant viewport change just ends the
     * wait early. The repository enforces each provider's minimum request interval.
     */
    private suspend fun pollLoop() {
        var lastPolled: Viewport?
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
            val st = _state.value
            if (selectedHex != null && selectedHex !in byHex && selectedHex !in st.worldwide && selectedHex !in st.ogn && !selectedHex.startsWith("ogn-")) {
                repository.byHex(selectedHex)?.let { byHex[it.hex] = it }
            }
            val now = clock()
            trails.record(byHex.values, now)
            allTrailsSnapshot = if (_state.value.settings.map.trails == TrailMode.ALL) trails.all() else emptyMap()
            seenTypes?.record(byHex.values.mapNotNull { it.typeCode }, now)
            _state.update { s ->
                val selected = s.selectedHex?.let { byHex[it] ?: s.worldwide[it] ?: s.ogn[it] } ?: s.selected?.takeIf { it.hex == s.selectedHex }
                val detail = s.selectedHex?.let { hex -> s.detail.copy(track = mergeTracks(selectedTrace, trails.trail(hex))) } ?: s.detail
                s.copy(
                    aircraft = byHex,
                    selected = selected,
                    selectedInView = s.selectedHex == null || s.selectedHex in byHex || s.selectedHex in s.worldwide || s.selectedHex in s.ogn,
                    detail = detail,
                    trailsVersion = s.trailsVersion + 1,
                    status = FeedStatus(
                        sourceName = result.source.displayName,
                        attribution = result.source.attribution,
                        lastUpdateMillis = now,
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

    private suspend fun worldwideMilitaryLoop() {
        combine(foreground, _state.map { it.worldwideMilitary && it.playback == null }.distinctUntilChanged()) { fg, on -> fg && on }
            .distinctUntilChanged()
            .collectLatest { active ->
                if (!active) return@collectLatest
                while (true) {
                    val list = safe { repository.global(GlobalQuery.Military) }
                    if (list != null) _state.update { it.copy(worldwide = list.associateBy { a -> a.hex }) }
                    delay(WORLDWIDE_INTERVAL_MS)
                }
            }
    }

    // endregion

    // region OGN

    private suspend fun ognLoop() {
        val feed = ogn ?: return
        combine(
            foreground,
            _state.map { it.settings.feeds.ogn && it.playback == null }.distinctUntilChanged(),
        ) { fg, on -> fg && on }
            .distinctUntilChanged()
            .collectLatest { active ->
                if (!active) {
                    _state.update { it.copy(ogn = emptyMap(), ognError = null) }
                    return@collectLatest
                }
                try {
                    feed.traffic(ognArea).collect { list ->
                        val now = clock()
                        trails.record(list, now)
                        // ADS-B wins when the same ICAO aircraft is on both feeds.
                        val byHex = list.associateBy { it.hex }
                        _state.update { s ->
                            val selected = s.selectedHex?.let { byHex[it] }?.takeIf { it.hex !in s.aircraft }
                            s.copy(
                                ogn = byHex,
                                ognError = null,
                                selected = selected ?: s.selected,
                                selectedInView = if (selected != null) true else s.selectedInView,
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update { it.copy(ogn = emptyMap(), ognError = "Gliders (OGN) unavailable: ${e.message}") }
                }
            }
    }

    // endregion

    // region Location

    private suspend fun locationLoop() {
        val provider = location ?: return
        combine(
            foreground,
            _state.map { it.settings.map.showMyLocation || it.settings.map.rangeRings }.distinctUntilChanged(),
            locationPermissionVersion,
        ) { fg, wanted, _ -> fg && wanted && provider.hasPermission() }
            .distinctUntilChanged()
            .collectLatest { active ->
                if (!active) return@collectLatest
                provider.updates().collect { loc -> _state.update { it.copy(myLocation = loc) } }
            }
    }

    // endregion

    // region Overlays

    private suspend fun overlayLoops() = coroutineScope {
        val repo = overlays ?: return@coroutineScope
        val overlaySettings = _state.map { it.settings.overlays }.distinctUntilChanged()
        launch {
            overlaySettings.map { it.firBoundaries }.distinctUntilChanged().collectLatest { on ->
                if (on && _overlayData.value.firBoundaries == null) {
                    repo.firBoundaries()?.let { fir -> _overlayData.update { it.copy(firBoundaries = fir.boundaries, firLabels = fir.labels) } }
                }
            }
        }
        launch {
            combine(foreground, overlaySettings.map { it.tfrs }) { fg, on -> fg && on }.distinctUntilChanged().collectLatest { on ->
                while (on) {
                    repo.tfrs()?.let { t -> _overlayData.update { it.copy(tfrs = t) } }
                    delay(15 * 60_000L)
                }
            }
        }
        launch {
            combine(foreground, overlaySettings.map { it.weatherRadar }) { fg, on -> fg && on }.distinctUntilChanged().collectLatest { on ->
                while (on) {
                    repo.radarTileUrl()?.let { url -> _overlayData.update { it.copy(radarTiles = url) } }
                    delay(10 * 60_000L)
                }
            }
        }
        launch {
            @OptIn(FlowPreview::class)
            combine(foreground, overlaySettings.map { it.metars }, viewport.debounce(1_500)) { fg, on, vp -> if (fg && on) vp else null }
                .collectLatest { vp ->
                    if (vp == null || vp.zoom < 4) return@collectLatest
                    while (true) {
                        // Limit the box so a zoomed-out map doesn't ask for the whole world.
                        val latSpan = (vp.north - vp.south).coerceAtMost(30.0) / 2
                        val lonSpan = (if (vp.east >= vp.west) vp.east - vp.west else 360 + vp.east - vp.west).coerceAtMost(40.0) / 2
                        repo.metars(vp.lat - latSpan, vp.lon - lonSpan, vp.lat + latSpan, vp.lon + lonSpan)
                            ?.let { m -> _overlayData.update { it.copy(metars = m) } }
                        delay(10 * 60_000L)
                    }
                }
        }
    }

    // endregion

    // region Playback

    /** Earliest time history is available, and the latest complete 30-minute block. */
    fun playbackBounds(): LongRange {
        val now = clock()
        val latest = now - PLAYBACK_LAG_MS
        return (latest - 14L * 24 * 3600_000)..latest
    }

    fun startPlayback(at: Long) {
        if (history == null) return
        val t = at.coerceIn(playbackBounds())
        _state.update { it.copy(playback = PlaybackState(timeMillis = t), following = false) }
        viewModelScope.launch { ensureChunk(t) }
        if (playbackJob == null) playbackJob = viewModelScope.launch { playbackTicker() }
    }

    fun stopPlayback() {
        playbackJob?.cancel()
        playbackJob = null
        historyChunk = null
        chunkLoading = false
        _state.update { it.copy(playback = null) }
    }

    fun setPlaybackPlaying(playing: Boolean) = _state.update { s -> s.copy(playback = s.playback?.copy(playing = playing)) }

    fun setPlaybackSpeed(speed: Int) = _state.update { s -> s.copy(playback = s.playback?.copy(speed = speed)) }

    fun seekPlayback(t: Long) {
        val clamped = t.coerceIn(playbackBounds())
        _state.update { s -> s.copy(playback = s.playback?.copy(timeMillis = clamped)) }
        viewModelScope.launch { ensureChunk(clamped) }
    }

    private var playbackJob: kotlinx.coroutines.Job? = null
    private var chunkLoading = false

    private fun covers(chunk: HistoryChunk?, t: Long): Boolean {
        val repo = history ?: return false
        if (chunk == null) return false
        val start = repo.chunkStart(chunk.startMillis)
        return t >= start && t < start + PlaybackRepository.CHUNK_MS
    }

    /** Loads the history block for [t]; if the user moved on meanwhile, keeps loading until caught up. */
    private suspend fun ensureChunk(t: Long) {
        val repo = history ?: return
        if (covers(historyChunk, t) || chunkLoading) return
        chunkLoading = true
        try {
            var target = t
            while (true) {
                _state.update { s -> s.copy(playback = s.playback?.copy(loading = true, error = null)) }
                val chunk = repo.load(target)
                if (_state.value.playback == null) return
                historyChunk = chunk
                _state.update { s ->
                    s.copy(
                        playback = s.playback?.copy(
                            loading = false,
                            error = if (chunk == null) "No history for this time yet" else null,
                            chunkStart = chunk?.startMillis ?: 0,
                            chunkEnd = chunk?.endMillis ?: 0,
                        ),
                    )
                }
                val now = _state.value.playback?.timeMillis ?: return
                if (chunk == null || covers(chunk, now)) return
                target = now
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { s -> s.copy(playback = s.playback?.copy(loading = false, playing = false, error = "Couldn't download history: ${e.message}")) }
        } finally {
            chunkLoading = false
        }
    }

    private suspend fun playbackTicker() {
        var last = clock()
        while (true) {
            delay(100)
            val now = clock()
            val dt = now - last
            last = now
            val pb = _state.value.playback ?: continue
            if (!pb.playing || pb.loading) continue
            val next = pb.timeMillis + dt * pb.speed
            val maxT = playbackBounds().last
            _state.update { s -> s.copy(playback = s.playback?.copy(timeMillis = next.coerceAtMost(maxT), playing = next < maxT)) }
            if (!covers(historyChunk, next)) viewModelScope.launch { ensureChunk(next) }
        }
    }

    // endregion

    private suspend fun <T> safe(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    companion object {
        const val POLL_INTERVAL_MS = 3_000L
        private const val SETTLE_MS = 300L
        private const val WORLDWIDE_INTERVAL_MS = 20_000L
        private const val OGN_MAX_RADIUS_KM = 300
        /** History blocks are published once complete. */
        private const val PLAYBACK_LAG_MS = 40 * 60_000L
    }
}
