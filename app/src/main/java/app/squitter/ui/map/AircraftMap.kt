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
import app.squitter.domain.Aircraft
import app.squitter.domain.Geo
import app.squitter.ui.Viewport
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

const val MAP_STYLE_URL = "https://tiles.openfreemap.org/styles/dark"

/** Everything the map needs to draw one frame. Read through a lambda so the frame loop always sees the latest. */
data class MapFrameInput(
    val aircraft: Collection<Aircraft>,
    val selectedHex: String?,
    val following: Boolean,
)

@Composable
fun AircraftMap(
    initialCamera: SavedCamera,
    frameInput: () -> MapFrameInput,
    onAircraftTapped: (String?) -> Unit,
    /** Called with `settled = true` once the camera stops moving. */
    onViewportChanged: (viewport: Viewport, settled: Boolean) -> Unit,
    onUserMovedMap: () -> Unit,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    val currentOnTap by rememberUpdatedState(onAircraftTapped)
    val currentOnViewport by rememberUpdatedState(onViewportChanged)
    val currentOnUserMoved by rememberUpdatedState(onUserMovedMap)

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var renderer by remember { mutableStateOf<AircraftRenderer?>(null) }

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
            m.setStyle(Style.Builder().fromUri(MAP_STYLE_URL)) { style ->
                renderer = AircraftRenderer(style, density.density)
            }
            m.addOnMapClickListener { latLng ->
                val r = renderer ?: return@addOnMapClickListener false
                val p = m.projection.toScreenLocation(latLng)
                val slop = 22 * density.density
                val hits = m.queryRenderedFeatures(RectF(p.x - slop, p.y - slop, p.x + slop, p.y + slop), AircraftRenderer.LAYER_ID)
                val nearest = hits.minByOrNull { f ->
                    val pos = r.positionOf(f.getStringProperty("hex")) ?: return@minByOrNull Float.MAX_VALUE
                    val s = m.projection.toScreenLocation(LatLng(pos.first, pos.second))
                    (s.x - p.x) * (s.x - p.x) + (s.y - p.y) * (s.y - p.y)
                }
                currentOnTap(nearest?.getStringProperty("hex"))
                true
            }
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

    // Keep the attribution and compass clear of the bottom sheet.
    LaunchedEffect(map, bottomPadding) {
        val m = map ?: return@LaunchedEffect
        val px = with(density) { bottomPadding.roundToPx() }
        val margin = with(density) { 8f * this.density }.toInt()
        m.uiSettings.setAttributionMargins(margin, margin, margin, px + margin)
        m.uiSettings.setCompassMargins(margin, with(density) { 120f * this.density }.toInt(), margin, margin)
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
            val input = frameInput()
            r.render(input.aircraft, input.selectedHex, System.currentTimeMillis())

            val target = if (input.following) input.selectedHex?.let(r::positionOf) else null
            if (target != null) {
                val camera = m.cameraPosition.target
                val far = camera == null ||
                    Geo.distanceNm(camera.latitude, camera.longitude, target.first, target.second) > 2.0
                if (followedHex != input.selectedHex && far) {
                    // Fly to the aircraft first, then lock on.
                    val zoom = maxOf(m.cameraPosition.zoom, FOLLOW_MIN_ZOOM)
                    m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(target.first, target.second), zoom), FLY_MS)
                    flyingUntil = nowUptime + FLY_MS
                } else if (nowUptime > flyingUntil) {
                    m.moveCamera(CameraUpdateFactory.newLatLng(LatLng(target.first, target.second)))
                }
            }
            followedHex = if (target != null) input.selectedHex else null
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private fun MapLibreMap.viewport(): Viewport {
    val center = cameraPosition.target ?: LatLng(0.0, 0.0)
    val region = projection.visibleRegion
    val radius = listOf(region.farLeft, region.farRight, region.nearLeft, region.nearRight)
        .filterNotNull()
        .maxOfOrNull { Geo.distanceNm(center.latitude, center.longitude, it.latitude, it.longitude) }
        ?: 50.0
    return Viewport(center.latitude, center.longitude, radius, cameraPosition.zoom)
}

private const val FRAME_INTERVAL_MS = 50L
private const val FLY_MS = 900
private const val FOLLOW_MIN_ZOOM = 8.5
