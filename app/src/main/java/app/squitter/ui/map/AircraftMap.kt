package app.squitter.ui.map

import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.squitter.data.SavedCamera
import app.squitter.data.settings.AppSettings
import app.squitter.domain.Geo
import app.squitter.ui.CameraCommand
import app.squitter.ui.Format
import app.squitter.ui.MapFeatureInfo
import app.squitter.ui.Viewport
import kotlinx.coroutines.flow.Flow
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point

@Composable
fun AircraftMap(
    settings: AppSettings,
    overlayData: OverlayData,
    initialCamera: SavedCamera,
    /** Called every rendered frame: what to draw, and whether to follow the selection. */
    frameInput: (now: Long) -> Pair<RenderFrame, Boolean>,
    cameraCommands: Flow<CameraCommand>,
    onAircraftTapped: (String?) -> Unit,
    onFeatureInfo: (MapFeatureInfo) -> Unit,
    /** Called with `settled = true` once the camera stops moving. */
    onViewportChanged: (viewport: Viewport, settled: Boolean) -> Unit,
    onUserMovedMap: () -> Unit,
    bottomPadding: Dp,
    endPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    val currentOnTap by rememberUpdatedState(onAircraftTapped)
    val currentOnInfo by rememberUpdatedState(onFeatureInfo)
    val currentOnViewport by rememberUpdatedState(onViewportChanged)
    val currentOnUserMoved by rememberUpdatedState(onUserMovedMap)
    val currentFrameInput by rememberUpdatedState(frameInput)

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember { mutableStateOf<Style?>(null) }
    var renderer by remember { mutableStateOf<AircraftRenderer?>(null) }
    var layers by remember { mutableStateOf<MapLayers?>(null) }

    val mapView = remember {
        val options = MapLibreMapOptions.createFromAttributes(context)
            .camera(
                CameraPosition.Builder()
                    .target(LatLng(initialCamera.lat, initialCamera.lon))
                    .zoom(initialCamera.zoom)
                    .build(),
            )
            .textureMode(false)
            .compassEnabled(true)
            .logoEnabled(false)
            .attributionEnabled(true)
            .attributionTintColor(0xFF6B7380.toInt())
        MapView(context, options).apply { onCreate(null) }
    }

    // Forward lifecycle to the MapView.
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            renderer = null
            layers = null
            loadedStyle = null
            map = null
            mapView.onDestroy()
        }
    }

    DisposableEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.apply {
                isRotateGesturesEnabled = true
                isTiltGesturesEnabled = false
                setCompassGravity(Gravity.TOP or Gravity.END)
                setAttributionGravity(Gravity.BOTTOM or Gravity.END)
            }
            m.addOnMapClickListener { latLng -> handleTap(m, latLng, renderer, density.density, currentOnTap, currentOnInfo) }
            // Panning breaks follow mode; pinch-zooming and rotating keep it.
            m.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                override fun onMoveBegin(detector: MoveGestureDetector) = currentOnUserMoved()
                override fun onMove(detector: MoveGestureDetector) = Unit
                override fun onMoveEnd(detector: MoveGestureDetector) = Unit
            })
            m.addOnCameraIdleListener { currentOnViewport(m.viewport(), true) }
            m.addOnCameraMoveListener {
                // While following, the camera rarely goes idle; keep the polled area current.
                currentOnViewport(m.viewport(), false)
            }
            map = m
            currentOnViewport(m.viewport(), true)
        }
        onDispose { }
    }

    // Base style. Changing it reloads everything.
    LaunchedEffect(map, settings.map.baseStyle) {
        val m = map ?: return@LaunchedEffect
        renderer = null
        layers = null
        loadedStyle = null
        m.setStyle(BaseStyles.builder(settings.map.baseStyle)) { style -> loadedStyle = style }
    }

    // Our layers. Any change to map settings, overlays or units rebuilds them on the loaded style.
    LaunchedEffect(loadedStyle, settings.map, settings.overlays, settings.openAipApiKey, settings.units) {
        val style = loadedStyle ?: return@LaunchedEffect
        (AircraftRenderer.LAYERS + MapLayers.LAYERS).forEach { style.removeLayer(it) }
        (AircraftRenderer.SOURCES + MapLayers.SOURCES).forEach { style.removeSource(it) }
        val newLayers = MapLayers(style, settings.map, settings.overlays, settings.openAipApiKey)
        renderer = AircraftRenderer(style, density.density, settings.map, Format(settings.units))
        newLayers.update(overlayData)
        layers = newLayers
    }

    LaunchedEffect(layers, overlayData) { layers?.update(overlayData) }

    // 3D: tilt the camera so altitude sticks are visible.
    LaunchedEffect(map, settings.map.threeD) {
        val m = map ?: return@LaunchedEffect
        m.uiSettings.isTiltGesturesEnabled = settings.map.threeD
        val tilt = if (settings.map.threeD) 55.0 else 0.0
        if (m.cameraPosition.tilt != tilt) m.animateCamera(CameraUpdateFactory.tiltTo(tilt), 600)
    }

    LaunchedEffect(map) {
        val m = map ?: return@LaunchedEffect
        cameraCommands.collect { cmd ->
            when (cmd) {
                is CameraCommand.FlyTo -> {
                    val target = LatLng(cmd.lat, cmd.lon)
                    val update = cmd.zoom?.let { CameraUpdateFactory.newLatLngZoom(target, it) } ?: CameraUpdateFactory.newLatLng(target)
                    m.animateCamera(update, 800)
                }
            }
        }
    }

    // Keep the attribution and compass clear of sheets and side panels.
    LaunchedEffect(map, bottomPadding, endPadding) {
        val m = map ?: return@LaunchedEffect
        val bottom = with(density) { bottomPadding.roundToPx() }
        val end = with(density) { endPadding.roundToPx() }
        val margin = (8 * density.density).toInt()
        m.uiSettings.setAttributionMargins(margin, margin, end + margin, bottom + margin)
        m.uiSettings.setCompassMargins(margin, (120 * density.density).toInt(), end + margin, margin)
    }

    // Render loop: dead-reckoned positions every display frame (throttled), plus follow mode.
    LaunchedEffect(map, renderer) {
        val m = map ?: return@LaunchedEffect
        val r = renderer ?: return@LaunchedEffect
        var lastRender = 0L
        var followedHex: String? = null
        var flyingUntil = 0L
        while (true) {
            withFrameMillis { }
            val nowUptime = SystemClock.uptimeMillis()
            if (nowUptime - lastRender < FRAME_INTERVAL_MS) continue
            lastRender = nowUptime
            val (frame, following) = currentFrameInput(System.currentTimeMillis())
            r.render(frame, System.currentTimeMillis(), m.cameraPosition.zoom)

            val target = if (following) frame.selectedHex?.let(r::positionOf) else null
            if (target != null) {
                val camera = m.cameraPosition.target
                val far = camera == null ||
                    Geo.distanceNm(camera.latitude, camera.longitude, target.first, target.second) > 2.0
                if (followedHex != frame.selectedHex && far) {
                    // Fly to the aircraft first, then lock on.
                    val zoom = maxOf(m.cameraPosition.zoom, FOLLOW_MIN_ZOOM)
                    m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(target.first, target.second), zoom), FLY_MS)
                    flyingUntil = nowUptime + FLY_MS
                } else if (nowUptime > flyingUntil) {
                    m.moveCamera(CameraUpdateFactory.newLatLng(LatLng(target.first, target.second)))
                }
            }
            followedHex = if (target != null) frame.selectedHex else null
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private fun handleTap(
    m: MapLibreMap,
    latLng: LatLng,
    renderer: AircraftRenderer?,
    density: Float,
    onTap: (String?) -> Unit,
    onInfo: (MapFeatureInfo) -> Unit,
): Boolean {
    val p = m.projection.toScreenLocation(latLng)
    val slop = 22 * density
    val box = RectF(p.x - slop, p.y - slop, p.x + slop, p.y + slop)
    if (m.style == null) return false

    val hits = m.queryRenderedFeatures(box, AircraftRenderer.LAYER_PRIORITY, AircraftRenderer.LAYER_MAIN)
    val nearest = hits.minByOrNull { f ->
        val pos = f.getStringProperty("hex")?.let { renderer?.positionOf(it) } ?: return@minByOrNull Float.MAX_VALUE
        val s = m.projection.toScreenLocation(LatLng(pos.first, pos.second))
        (s.x - p.x) * (s.x - p.x) + (s.y - p.y) * (s.y - p.y)
    }
    if (nearest != null) {
        onTap(nearest.getStringProperty("hex"))
        return true
    }

    // Tapping a cluster zooms into it.
    m.queryRenderedFeatures(box, AircraftRenderer.LAYER_CLUSTERS).firstOrNull()?.let { cluster ->
        val pt = cluster.geometry() as? Point
        if (pt != null) {
            m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(pt.latitude(), pt.longitude()), m.cameraPosition.zoom + 2), 500)
            return true
        }
    }

    for (layer in MapLayers.TAPPABLE) {
        val f = m.queryRenderedFeatures(box, layer).firstOrNull() ?: continue
        featureInfo(layer, f)?.let { onInfo(it); return true }
    }
    onTap(null)
    return true
}

private fun featureInfo(layer: String, f: Feature): MapFeatureInfo? {
    fun prop(name: String) = runCatching { f.getStringProperty(name) }.getOrNull()?.takeIf { it.isNotBlank() }
    return when (layer) {
        MapLayers.L_METAR -> MapFeatureInfo(
            title = listOfNotNull(prop("id"), prop("fltcat")).joinToString(" · "),
            body = listOfNotNull(prop("site"), prop("rawOb")).joinToString("\n\n"),
        )
        MapLayers.L_TFR_FILL -> MapFeatureInfo(
            title = "TFR ${prop("NOTAM_KEY") ?: ""}".trim(),
            body = listOfNotNull(prop("LEGAL"), prop("TITLE")).joinToString("\n"),
        )
        MapLayers.L_AIRPORTS_LARGE, MapLayers.L_AIRPORTS_MEDIUM -> MapFeatureInfo(
            title = listOfNotNull(prop("ident"), prop("iata")).joinToString(" / "),
            body = prop("name").orEmpty(),
        )
        else -> null
    }
}

private fun MapLibreMap.viewport(): Viewport {
    val center = cameraPosition.target ?: LatLng(0.0, 0.0)
    val region = projection.visibleRegion
    val radius = listOf(region.farLeft, region.farRight, region.nearLeft, region.nearRight)
        .filterNotNull()
        .maxOfOrNull { Geo.distanceNm(center.latitude, center.longitude, it.latitude, it.longitude) }
        ?: 50.0
    val b = region.latLngBounds
    return Viewport(
        lat = center.latitude,
        lon = center.longitude,
        radiusNm = radius,
        zoom = cameraPosition.zoom,
        south = b.latitudeSouth,
        west = b.longitudeWest,
        north = b.latitudeNorth,
        east = b.longitudeEast,
    )
}

private const val FRAME_INTERVAL_MS = 50L
private const val FLY_MS = 900
private const val FOLLOW_MIN_ZOOM = 8.5
