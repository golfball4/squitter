package app.squitter.ui.map

import app.squitter.domain.Aircraft
import app.squitter.domain.Geo
import app.squitter.domain.predictedPosition
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.step
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circlePitchAlignment
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconColor
import org.maplibre.android.style.layers.PropertyFactory.iconHaloBlur
import org.maplibre.android.style.layers.PropertyFactory.iconHaloColor
import org.maplibre.android.style.layers.PropertyFactory.iconHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconSize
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
import org.maplibre.geojson.Point
import kotlin.math.PI
import kotlin.math.sin

/**
 * Owns the aircraft source and layers in a MapLibre style and turns snapshots into
 * smoothly moving features.
 *
 * Positions are dead-reckoned from each aircraft's last report. When a new report
 * disagrees with where we were drawing it, the difference is blended out over
 * [CORRECTION_MS] instead of jumping.
 */
class AircraftRenderer(private val style: Style, density: Float) {

    private class Drawn(
        var lat: Double,
        var lon: Double,
        var track: Double,
        /** Report this drawing is based on; a new instance means fresh data arrived. */
        var basis: Aircraft,
        var corrLat: Double = 0.0,
        var corrLon: Double = 0.0,
        var corrTrack: Double = 0.0,
        var corrStart: Long = 0,
    )

    private val drawn = HashMap<String, Drawn>()
    private val source = GeoJsonSource(SOURCE_ID, GeoJsonOptions().withBuffer(64).withTolerance(0f))

    init {
        style.addImages(HashMap(AircraftIcons.bitmaps(density)), true)
        style.addSource(source)

        style.addLayer(
            CircleLayer(HALO_LAYER_ID, SOURCE_ID).withProperties(
                circleRadius(get("haloRadius")),
                circleColor(toColor(get("haloColor"))),
                circleOpacity(get("haloOpacity")),
                circleStrokeColor(toColor(get("haloColor"))),
                circleStrokeWidth(1.5f),
                circleStrokeOpacity(get("haloStrokeOpacity")),
                circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP),
            ).withFilter(get("halo")),
        )

        style.addLayer(
            SymbolLayer(LAYER_ID, SOURCE_ID).withProperties(
                iconImage(get("icon")),
                iconRotate(get("track")),
                iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                iconSize(get("size")),
                iconColor(toColor(get("color"))),
                iconHaloColor(HALO_COLOR),
                iconHaloWidth(1.6f),
                iconHaloBlur(0.4f),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
                symbolSortKey(get("z")),
                // Labels only once zoomed in enough for them to be readable.
                textField(step(zoom(), literal(""), stop(7.5, get("label")))),
                textFont(arrayOf("Noto Sans Regular")),
                textSize(11f),
                textColor("#E6E9EE"),
                textHaloColor(HALO_COLOR),
                textHaloWidth(1.5f),
                textAnchor(Property.TEXT_ANCHOR_TOP),
                textOffset(arrayOf(0f, 1.3f)),
                textOptional(true),
                textAllowOverlap(false),
            ),
        )
    }

    /** Current drawn position of an aircraft, if it is on the map. */
    fun positionOf(hex: String): Pair<Double, Double>? = drawn[hex]?.let { it.lat to it.lon }

    fun render(aircraft: Collection<Aircraft>, selectedHex: String?, now: Long) {
        val alive = HashSet<String>(aircraft.size * 2)
        val features = ArrayList<Feature>(aircraft.size)
        val pulse = ((sin(now % PULSE_MS / PULSE_MS.toDouble() * 2 * PI) + 1) / 2)

        for (ac in aircraft) {
            alive += ac.hex
            val (pLat, pLon) = ac.predictedPosition(now)
            val pTrack = ac.trackDeg ?: 0.0
            val d = drawn[ac.hex]
            val state = if (d == null) {
                Drawn(pLat, pLon, pTrack, ac).also { drawn[ac.hex] = it }
            } else {
                if (d.basis !== ac) {
                    // New report: blend from where we drew it to the new prediction, unless
                    // the jump is so large that sliding across the map would be misleading.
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
                d
            }
            features += feature(ac, state, ac.hex == selectedHex, pulse)
        }
        drawn.keys.retainAll(alive)
        source.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun feature(ac: Aircraft, d: Drawn, selected: Boolean, pulse: Double): Feature {
        val emergency = ac.emergency != null
        val color = when {
            emergency -> COLOR_EMERGENCY
            selected -> COLOR_SELECTED
            ac.onGround -> COLOR_GROUND
            ac.isMilitary -> COLOR_MILITARY
            else -> COLOR_DEFAULT
        }
        val icon = AircraftIcons.iconFor(ac)
        val baseSize = when (icon) {
            AircraftIcons.HEAVY -> 1.05
            AircraftIcons.JET -> 0.9
            AircraftIcons.GROUND -> 0.55
            else -> 0.75
        }
        return Feature.fromGeometry(Point.fromLngLat(d.lon, d.lat)).apply {
            addStringProperty("hex", ac.hex)
            addStringProperty("icon", icon)
            addNumberProperty("track", d.track)
            addNumberProperty("size", if (selected) baseSize * 1.25 else baseSize)
            addStringProperty("color", color)
            addStringProperty("label", ac.callsign ?: ac.registration ?: "")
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

    companion object {
        const val SOURCE_ID = "aircraft-source"
        const val LAYER_ID = "aircraft"
        const val HALO_LAYER_ID = "aircraft-halo"

        private const val CORRECTION_MS = 1_500L
        private const val PULSE_MS = 1_400L
        private const val MAX_BLEND_NM = 5.0

        private const val HALO_COLOR = "rgba(14, 17, 22, 0.9)"

        const val COLOR_DEFAULT = "#FFC94A"
        const val COLOR_MILITARY = "#7FD17F"
        const val COLOR_EMERGENCY = "#FF4D4D"
        const val COLOR_SELECTED = "#FFFFFF"
        const val COLOR_GROUND = "#8A93A0"
    }
}
