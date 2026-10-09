package app.squitter.ui.map

import app.squitter.data.detail.FlightRoute
import app.squitter.data.settings.BaseStyle
import app.squitter.data.settings.GeoPoint
import app.squitter.data.settings.MapSettings
import app.squitter.data.settings.TrailMode
import app.squitter.domain.Aircraft
import app.squitter.domain.AltitudeColors
import app.squitter.domain.Geo
import app.squitter.domain.TrackPoint
import app.squitter.domain.TypeShapes
import app.squitter.domain.predictedPosition
import app.squitter.ui.Format
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.not
import org.maplibre.android.style.expressions.Expression.step
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circlePitchAlignment
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionBase
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionColor
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionHeight
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionOpacity
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconColor
import org.maplibre.android.style.layers.PropertyFactory.iconHaloBlur
import org.maplibre.android.style.layers.PropertyFactory.iconHaloColor
import org.maplibre.android.style.layers.PropertyFactory.iconHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconPitchAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.symbolSortKey
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textOptional
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

/** Everything that changes from frame to frame. */
data class RenderFrame(
    val aircraft: Collection<Aircraft>,
    val selectedHex: String?,
    /** Full history of the selected aircraft (trace + live). Identity changes when updated. */
    val selectedTrack: List<TrackPoint>,
    /** Trails of all aircraft, only when trail mode is ALL. */
    val allTrails: Map<String, List<TrackPoint>>?,
    /** Bumped whenever [allTrails] changes, so we rebuild only then. */
    val trailsVersion: Long,
    val route: FlightRoute?,
    val myLocation: GeoPoint?,
    /** Range ring centre (location, home or null). */
    val ringsCenter: GeoPoint?,
    /** Dead-reckon between reports (live) or show positions as given (playback). */
    val deadReckon: Boolean = true,
)

/**
 * Owns the aircraft-related sources and layers in a MapLibre style and turns frames into
 * smoothly moving features.
 *
 * Positions are dead-reckoned from each aircraft's last report. When a new report
 * disagrees with where we were drawing it, the difference is blended out over
 * [CORRECTION_MS] instead of jumping.
 */
class AircraftRenderer(
    private val style: Style,
    density: Float,
    private val settings: MapSettings,
    private val format: Format,
) {
    private class Drawn(
        var lat: Double,
        var lon: Double,
        var track: Double,
        var basis: Aircraft,
        var corrLat: Double = 0.0,
        var corrLon: Double = 0.0,
        var corrTrack: Double = 0.0,
        var corrStart: Long = 0,
    )

    private val drawn = HashMap<String, Drawn>()
    private val mainSource = GeoJsonSource(
        SOURCE_MAIN,
        GeoJsonOptions().withBuffer(64).withTolerance(0f).apply {
            if (settings.clusterAtLowZoom) withCluster(true).withClusterMaxZoom(CLUSTER_MAX_ZOOM).withClusterRadius(42).withClusterMinPoints(4)
        },
    )
    /** Selected and emergency aircraft: never clustered, drawn on top. */
    private val prioritySource = GeoJsonSource(SOURCE_PRIORITY, GeoJsonOptions().withBuffer(64))
    private val trailSource = GeoJsonSource(SOURCE_TRAILS, GeoJsonOptions().withTolerance(0.2f))
    private val selectedTrailSource = GeoJsonSource(SOURCE_SELECTED_TRAIL)
    private val pathSource = GeoJsonSource(SOURCE_PATH)
    private val stickSource = GeoJsonSource(SOURCE_STICKS)
    private val ringSource = GeoJsonSource(SOURCE_RINGS)
    private val locationSource = GeoJsonSource(SOURCE_LOCATION)

    private val labelColor = if (settings.baseStyle == BaseStyle.LIGHT) "#1A1F27" else "#E6E9EE"
    private val haloColor = if (settings.baseStyle == BaseStyle.LIGHT) "rgba(255,255,255,0.9)" else "rgba(14, 17, 22, 0.9)"

    private var lastTrack: List<TrackPoint>? = null
    private var lastRoute: FlightRoute? = null
    private var lastTrailsVersion = -1L
    private var lastRingsCenter: GeoPoint? = null
    private var lastLocation: GeoPoint? = null
    private var frameCount = 0

    init {
        style.addImages(HashMap(AircraftIcons.bitmaps(density)), true)
        listOf(ringSource, trailSource, selectedTrailSource, pathSource, stickSource, mainSource, prioritySource, locationSource)
            .forEach { style.addSource(it) }

        style.addLayer(
            LineLayer(LAYER_RINGS, SOURCE_RINGS).withProperties(
                lineColor("#8A93A0"), lineWidth(1f), lineOpacity(0.55f), lineDasharray(arrayOf(2f, 3f)),
            ),
        )
        style.addLayer(
            SymbolLayer(LAYER_RING_LABELS, SOURCE_RINGS).withProperties(
                textField(get("label")), textFont(FONT), textSize(10f), textColor("#9AA3AF"),
                textHaloColor(haloColor), textHaloWidth(1.2f), textAllowOverlap(true),
            ).withFilter(has("label")),
        )
        style.addLayer(
            LineLayer(LAYER_TRAILS, SOURCE_TRAILS).withProperties(
                lineColor(toColor(get("color"))), lineWidth(1.6f), lineOpacity(0.55f),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        style.addLayer(
            LineLayer(LAYER_SELECTED_TRAIL, SOURCE_SELECTED_TRAIL).withProperties(
                lineColor(toColor(get("color"))), lineWidth(3.2f), lineOpacity(0.95f),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
            ).withFilter(Expression.eq(get("kind"), "trail")),
        )
        style.addLayer(
            LineLayer(LAYER_ROUTE, SOURCE_SELECTED_TRAIL).withProperties(
                lineColor("#FFFFFF"), lineWidth(1.4f), lineOpacity(0.45f), lineDasharray(arrayOf(1f, 3f)),
            ).withFilter(Expression.eq(get("kind"), "route")),
        )
        style.addLayer(
            SymbolLayer(LAYER_ROUTE_LABELS, SOURCE_SELECTED_TRAIL).withProperties(
                textField(get("label")), textFont(FONT), textSize(12f), textColor(labelColor),
                textHaloColor(haloColor), textHaloWidth(1.5f), textAllowOverlap(true),
            ).withFilter(Expression.eq(get("kind"), "airport")),
        )
        style.addLayer(
            CircleLayer(LAYER_ROUTE_AIRPORTS, SOURCE_SELECTED_TRAIL).withProperties(
                circleRadius(4f), circleColor("#FFFFFF"), circleStrokeColor("#0E1116"), circleStrokeWidth(1.5f),
            ).withFilter(Expression.eq(get("kind"), "airport")),
        )
        style.addLayer(
            LineLayer(LAYER_PATH, SOURCE_PATH).withProperties(
                lineColor("#FFFFFF"), lineWidth(1.8f), lineOpacity(0.8f), lineDasharray(arrayOf(2f, 2f)),
            ),
        )
        if (settings.threeD) {
            style.addLayer(
                FillExtrusionLayer(LAYER_STICKS, SOURCE_STICKS).withProperties(
                    fillExtrusionColor(toColor(get("color"))),
                    fillExtrusionHeight(get("h")),
                    fillExtrusionBase(get("b")),
                    fillExtrusionOpacity(0.85f),
                ),
            )
        }

        // Clusters (only exist when clustering is on).
        style.addLayer(
            CircleLayer(LAYER_CLUSTERS, SOURCE_MAIN).withProperties(
                circleColor("#FFC94A"), circleOpacity(0.85f),
                circleRadius(step(get("point_count"), literal(13f), stop(20, 16f), stop(100, 20f), stop(500, 25f))),
                circleStrokeColor("#0E1116"), circleStrokeWidth(2f),
            ).withFilter(has("point_count")),
        )
        style.addLayer(
            SymbolLayer(LAYER_CLUSTER_COUNT, SOURCE_MAIN).withProperties(
                textField(Expression.toString(get("point_count"))), textFont(FONT), textSize(11f),
                textColor("#1A1300"), textAllowOverlap(true), textIgnorePlacementCompat(),
            ).withFilter(has("point_count")),
        )

        addAircraftLayers(LAYER_HALO_MAIN, LAYER_MAIN, SOURCE_MAIN, filter = not(has("point_count")))
        addAircraftLayers(LAYER_HALO_PRIORITY, LAYER_PRIORITY, SOURCE_PRIORITY, filter = null)

        style.addLayer(
            CircleLayer(LAYER_LOCATION, SOURCE_LOCATION).withProperties(
                circleRadius(7f), circleColor("#4D8DFF"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(2.5f),
                circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP),
            ),
        )
    }

    private fun textIgnorePlacementCompat() = org.maplibre.android.style.layers.PropertyFactory.textIgnorePlacement(true)

    private fun addAircraftLayers(haloId: String, layerId: String, source: String, filter: Expression?) {
        val haloFilter = if (filter != null) Expression.all(filter, get("halo")) else get("halo")
        style.addLayer(
            CircleLayer(haloId, source).withProperties(
                circleRadius(get("haloRadius")),
                circleColor(toColor(get("haloColor"))),
                circleOpacity(get("haloOpacity")),
                circleStrokeColor(toColor(get("haloColor"))),
                circleStrokeWidth(1.5f),
                circleStrokeOpacity(get("haloStrokeOpacity")),
                circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP),
            ).withFilter(haloFilter),
        )
        val layer = SymbolLayer(layerId, source).withProperties(
            iconImage(get("icon")),
            iconRotate(get("track")),
            iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
            iconSize(get("size")),
            iconColor(toColor(get("color"))),
            iconHaloColor(toColor(get("outline"))),
            iconHaloWidth(1.6f),
            iconHaloBlur(0.4f),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
            symbolSortKey(get("z")),
            // Labels only once zoomed in enough for them to be readable.
            textField(step(zoom(), literal(""), stop(settings.labels.minZoom, get("label")))),
            textFont(FONT),
            textSize(11f),
            textColor(labelColor),
            textHaloColor(haloColor),
            textHaloWidth(1.5f),
            textAnchor(Property.TEXT_ANCHOR_TOP),
            textOffset(arrayOf(0f, 1.3f)),
            textOptional(true),
            textAllowOverlap(false),
        )
        if (filter != null) layer.withFilter(filter)
        style.addLayer(layer)
    }

    /** Current drawn position of an aircraft, if it is on the map. */
    fun positionOf(hex: String): Pair<Double, Double>? = drawn[hex]?.let { it.lat to it.lon }

    fun render(frame: RenderFrame, now: Long, zoom: Double) {
        frameCount++
        val alive = HashSet<String>(frame.aircraft.size * 2)
        val main = ArrayList<Feature>(frame.aircraft.size)
        val priority = ArrayList<Feature>()
        val pulse = (sin(now % PULSE_MS / PULSE_MS.toDouble() * 2 * PI) + 1) / 2

        for (ac in frame.aircraft) {
            alive += ac.hex
            val state = advance(ac, now, frame.deadReckon)
            val selected = ac.hex == frame.selectedHex
            val f = feature(ac, state, selected, pulse)
            if (selected || ac.emergency != null) priority += f else main += f
        }
        drawn.keys.retainAll(alive)
        mainSource.setGeoJson(FeatureCollection.fromFeatures(main))
        prioritySource.setGeoJson(FeatureCollection.fromFeatures(priority))

        updateSelectedExtras(frame)
        updateProjectedPath(frame)
        if (settings.trails == TrailMode.ALL && frame.trailsVersion != lastTrailsVersion) {
            lastTrailsVersion = frame.trailsVersion
            trailSource.setGeoJson(FeatureCollection.fromFeatures(frame.allTrails.orEmpty().values.flatMap { trailFeatures(it) }))
        } else if (settings.trails != TrailMode.ALL && lastTrailsVersion != -2L) {
            lastTrailsVersion = -2L
            trailSource.setGeoJson(EMPTY)
        }
        if (settings.threeD && frameCount % 3 == 0) updateSticks(frame, zoom)
        if (frame.ringsCenter != lastRingsCenter) {
            lastRingsCenter = frame.ringsCenter
            ringSource.setGeoJson(rings(frame.ringsCenter))
        }
        if (frame.myLocation != lastLocation) {
            lastLocation = frame.myLocation
            locationSource.setGeoJson(
                frame.myLocation?.let { FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat))) } ?: EMPTY,
            )
        }
    }

    private fun advance(ac: Aircraft, now: Long, deadReckon: Boolean): Drawn {
        val (pLat, pLon) = if (deadReckon) ac.predictedPosition(now) else ac.lat to ac.lon
        val pTrack = ac.trackDeg ?: drawn[ac.hex]?.track ?: 0.0
        val d = drawn[ac.hex] ?: return Drawn(pLat, pLon, pTrack, ac).also { drawn[ac.hex] = it }
        if (!deadReckon) {
            d.lat = pLat; d.lon = pLon; d.track = pTrack; d.basis = ac
            return d
        }
        if (d.basis !== ac) {
            // New report: blend from where we drew it to the new prediction, unless the jump is
            // so large that sliding across the map would be misleading.
            val jumpNm = Geo.distanceNm(d.lat, d.lon, pLat, pLon)
            if (jumpNm < MAX_BLEND_NM) {
                d.corrLat = d.lat - pLat
                d.corrLon = d.lon - pLon
                d.corrTrack = Geo.angleDelta(pTrack, d.track)
                d.corrStart = now
            } else {
                d.corrLat = 0.0; d.corrLon = 0.0; d.corrTrack = 0.0
            }
            d.basis = ac
        }
        val t = ((now - d.corrStart).toDouble() / CORRECTION_MS).coerceIn(0.0, 1.0)
        val k = 1 - t * t * (3 - 2 * t) // smoothstep ease-out of the correction
        d.lat = pLat + d.corrLat * k
        d.lon = pLon + d.corrLon * k
        d.track = (pTrack + d.corrTrack * k + 360.0) % 360.0
        return d
    }

    private fun colorOf(ac: Aircraft, selected: Boolean): String = when {
        ac.emergency != null -> COLOR_EMERGENCY
        selected -> COLOR_SELECTED
        settings.colorByAltitude -> AltitudeColors.toHex(AltitudeColors.colorFor(ac.altitudeFt, ac.onGround))
        ac.onGround -> COLOR_GROUND
        ac.isMilitary -> COLOR_MILITARY
        else -> COLOR_DEFAULT
    }

    private fun label(ac: Aircraft): String = buildList {
        if (settings.labels.callsign) add(ac.callsign ?: ac.registration ?: Format.hex(ac.hex))
        val second = buildList {
            if (settings.labels.altitude) format.altitudeShort(ac).takeIf { it.isNotEmpty() }?.let(::add)
            if (settings.labels.speed) ac.groundSpeedKt?.let { add(format.speed(it)) }
        }.joinToString("  ")
        if (second.isNotEmpty()) add(second)
        if (settings.labels.type) ac.typeCode?.let(::add)
    }.joinToString("\n")

    private fun feature(ac: Aircraft, d: Drawn, selected: Boolean, pulse: Double): Feature {
        val emergency = ac.emergency != null
        val shape = TypeShapes.shapeFor(ac)
        return Feature.fromGeometry(Point.fromLngLat(d.lon, d.lat)).apply {
            addStringProperty("hex", ac.hex)
            addStringProperty("icon", AircraftIcons.id(shape))
            addNumberProperty("track", d.track)
            addNumberProperty("size", if (selected) shape.scale * 1.25 else shape.scale)
            addStringProperty("color", colorOf(ac, selected))
            // Military stand out with a green outline when colours encode altitude.
            addStringProperty("outline", if (ac.isMilitary && settings.colorByAltitude && !selected) "#2E7D32" else OUTLINE_DARK)
            addStringProperty("label", label(ac))
            addNumberProperty("z", if (emergency) 3 else if (selected) 2 else if (ac.isMilitary) 1 else 0)
            val halo = emergency || selected
            addBooleanProperty("halo", halo)
            if (halo) {
                addStringProperty("haloColor", if (emergency) COLOR_EMERGENCY else COLOR_SELECTED)
                if (emergency) {
                    addNumberProperty("haloRadius", 16 + 10 * pulse)
                    addNumberProperty("haloOpacity", 0.35 * (1 - pulse))
                    addNumberProperty("haloStrokeOpacity", 0.9 * (1 - pulse))
                } else {
                    addNumberProperty("haloRadius", 20)
                    addNumberProperty("haloOpacity", 0.12)
                    addNumberProperty("haloStrokeOpacity", 0.7)
                }
            }
        }
    }

    private fun updateSelectedExtras(frame: RenderFrame) {
        if (frame.selectedTrack === lastTrack && frame.route === lastRoute) return
        lastTrack = frame.selectedTrack
        lastRoute = frame.route
        val features = ArrayList<Feature>()
        if (settings.trails != TrailMode.NONE) {
            trailFeatures(frame.selectedTrack).forEach { it.addStringProperty("kind", "trail"); features += it }
        }
        frame.route?.takeIf { it.plausible }?.let { route ->
            val pts = route.airports.mapNotNull { a -> a.lat?.let { la -> a.lon?.let { lo -> Triple(la, lo, a.code) } } }
            for ((a, b) in pts.zipWithNext()) {
                val line = Geo.greatCircle(a.first, a.second, b.first, b.second)
                features += Feature.fromGeometry(LineString.fromLngLats(line.map { Point.fromLngLat(it.second, it.first) }))
                    .apply { addStringProperty("kind", "route") }
            }
            pts.forEach { (la, lo, code) ->
                features += Feature.fromGeometry(Point.fromLngLat(lo, la)).apply {
                    addStringProperty("kind", "airport"); addStringProperty("label", code)
                }
            }
        }
        selectedTrailSource.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    /** Splits a track into line segments of similar altitude so each can have its colour. */
    private fun trailFeatures(points: List<TrackPoint>): List<Feature> {
        if (points.size < 2) return emptyList()
        val out = ArrayList<Feature>()
        var run = ArrayList<Point>()
        var bucket = AltitudeColors.bucket(points[0].altitudeFt, points[0].onGround)
        run += Point.fromLngLat(points[0].lon, points[0].lat)
        fun flush(b: Int) {
            if (run.size >= 2) {
                out += Feature.fromGeometry(LineString.fromLngLats(run)).apply {
                    addStringProperty("color", AltitudeColors.toHex(AltitudeColors.bucketColor(b)))
                }
            }
        }
        for (i in 1 until points.size) {
            val p = points[i]
            val prev = points[i - 1]
            // Gaps in coverage: don't draw a straight line across them.
            val gap = p.timeMillis - prev.timeMillis > 5 * 60_000 && Geo.distanceNm(prev.lat, prev.lon, p.lat, p.lon) > 20
            val b = AltitudeColors.bucket(p.altitudeFt, p.onGround)
            val pt = Point.fromLngLat(p.lon, p.lat)
            if (gap) {
                flush(bucket); run = arrayListOf(pt); bucket = b; continue
            }
            run += pt
            if (b != bucket) {
                flush(bucket)
                run = arrayListOf(pt)
                bucket = b
            }
        }
        flush(bucket)
        return out
    }

    private fun updateProjectedPath(frame: RenderFrame) {
        val minutes = settings.projectedPathMinutes
        val hex = frame.selectedHex
        val ac = hex?.let { h -> frame.aircraft.firstOrNull { it.hex == h } }
        val d = hex?.let { drawn[it] }
        val speed = ac?.groundSpeedKt
        if (minutes <= 0 || ac == null || d == null || ac.onGround || speed == null || speed < 30 || !frame.deadReckon) {
            pathSource.setGeoJson(EMPTY)
            return
        }
        val distance = speed * minutes / 60.0
        val pts = (0..8).map { i -> Geo.destination(d.lat, d.lon, d.track, distance * i / 8) }
        pathSource.setGeoJson(LineString.fromLngLats(pts.map { Point.fromLngLat(it.second, it.first) }))
    }

    /** Altitude sticks: a thin column from the ground up to a coloured cap at the aircraft's altitude. */
    private fun updateSticks(frame: RenderFrame, zoom: Double) {
        val features = ArrayList<Feature>(frame.aircraft.size * 2)
        for (ac in frame.aircraft) {
            if (ac.onGround) continue
            val altM = (ac.altitudeFt ?: continue) * Format.FT_TO_M
            val d = drawn[ac.hex] ?: continue
            // Keep sticks a few pixels wide at any zoom.
            val metersPerPx = 156_543.0 * cos(Math.toRadians(d.lat)) / 2.0.pow(zoom)
            val halfM = max(metersPerPx * 1.5, 15.0)
            val cap = max(metersPerPx * 6, 120.0)
            features += stick(d.lat, d.lon, halfM, 0.0, max(altM - cap, 0.0), "#6B7380")
            features += stick(d.lat, d.lon, halfM * 2.2, max(altM - cap, 0.0), altM, colorOf(ac, ac.hex == frame.selectedHex))
        }
        stickSource.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun stick(lat: Double, lon: Double, halfM: Double, base: Double, top: Double, color: String): Feature {
        val dLat = halfM / 111_320.0
        val dLon = halfM / (111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
        val ring = listOf(
            Point.fromLngLat(lon - dLon, lat - dLat), Point.fromLngLat(lon + dLon, lat - dLat),
            Point.fromLngLat(lon + dLon, lat + dLat), Point.fromLngLat(lon - dLon, lat + dLat),
            Point.fromLngLat(lon - dLon, lat - dLat),
        )
        return Feature.fromGeometry(Polygon.fromLngLats(listOf(ring))).apply {
            addNumberProperty("b", base)
            addNumberProperty("h", top)
            addStringProperty("color", color)
        }
    }

    private fun rings(center: GeoPoint?): FeatureCollection {
        if (center == null) return EMPTY
        val features = ArrayList<Feature>()
        for (r in RING_DISTANCES) {
            val nm = format.toNauticalMiles(r.toDouble())
            val ring = Geo.circle(center.lat, center.lon, nm)
            features += Feature.fromGeometry(LineString.fromLngLats(ring.map { Point.fromLngLat(it.second, it.first) }))
            val (la, lo) = Geo.destination(center.lat, center.lon, 0.0, nm)
            features += Feature.fromGeometry(Point.fromLngLat(lo, la)).apply {
                addStringProperty("label", "$r ${format.units.distance.label}")
            }
        }
        return FeatureCollection.fromFeatures(features)
    }

    companion object {
        const val SOURCE_MAIN = "aircraft-source"
        const val SOURCE_PRIORITY = "aircraft-priority-source"
        private const val SOURCE_TRAILS = "trails-source"
        private const val SOURCE_SELECTED_TRAIL = "selected-trail-source"
        private const val SOURCE_PATH = "path-source"
        private const val SOURCE_STICKS = "sticks-source"
        private const val SOURCE_RINGS = "rings-source"
        private const val SOURCE_LOCATION = "location-source"

        const val LAYER_MAIN = "aircraft"
        const val LAYER_PRIORITY = "aircraft-priority"
        const val LAYER_CLUSTERS = "aircraft-clusters"
        private const val LAYER_HALO_MAIN = "aircraft-halo"
        private const val LAYER_HALO_PRIORITY = "aircraft-priority-halo"
        private const val LAYER_CLUSTER_COUNT = "aircraft-cluster-count"
        private const val LAYER_TRAILS = "trails"
        private const val LAYER_SELECTED_TRAIL = "selected-trail"
        private const val LAYER_ROUTE = "route"
        private const val LAYER_ROUTE_LABELS = "route-labels"
        private const val LAYER_ROUTE_AIRPORTS = "route-airports"
        private const val LAYER_PATH = "projected-path"
        private const val LAYER_STICKS = "altitude-sticks"
        private const val LAYER_RINGS = "range-rings"
        private const val LAYER_RING_LABELS = "range-ring-labels"
        private const val LAYER_LOCATION = "my-location"

        val LAYERS = listOf(
            LAYER_RINGS, LAYER_RING_LABELS, LAYER_TRAILS, LAYER_SELECTED_TRAIL, LAYER_ROUTE, LAYER_ROUTE_LABELS,
            LAYER_ROUTE_AIRPORTS, LAYER_PATH, LAYER_STICKS, LAYER_CLUSTERS, LAYER_CLUSTER_COUNT, LAYER_HALO_MAIN,
            LAYER_MAIN, LAYER_HALO_PRIORITY, LAYER_PRIORITY, LAYER_LOCATION,
        )
        val SOURCES = listOf(
            SOURCE_MAIN, SOURCE_PRIORITY, SOURCE_TRAILS, SOURCE_SELECTED_TRAIL, SOURCE_PATH, SOURCE_STICKS,
            SOURCE_RINGS, SOURCE_LOCATION,
        )

        const val CLUSTER_MAX_ZOOM = 5
        private val FONT = arrayOf("Noto Sans Regular")
        private val EMPTY: FeatureCollection = FeatureCollection.fromFeatures(emptyList())
        private val RING_DISTANCES = listOf(10, 25, 50, 100)

        private const val CORRECTION_MS = 1_500L
        private const val PULSE_MS = 1_400L
        private const val MAX_BLEND_NM = 5.0

        const val COLOR_DEFAULT = "#FFC94A"
        const val COLOR_MILITARY = "#7FD17F"
        const val COLOR_EMERGENCY = "#FF4D4D"
        const val COLOR_SELECTED = "#FFFFFF"
        const val COLOR_GROUND = "#8A93A0"
        private const val OUTLINE_DARK = "#0E1116"
    }
}
