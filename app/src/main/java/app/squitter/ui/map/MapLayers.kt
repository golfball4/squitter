package app.squitter.ui.map

import app.squitter.data.settings.BaseStyle
import app.squitter.data.settings.ChartOverlay
import app.squitter.data.settings.MapSettings
import app.squitter.data.settings.OverlaySettings
import java.net.URI
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.match
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textOptional
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet

/** Base map styles. Satellite is assembled here; the others are OpenFreeMap styles. */
object BaseStyles {
    fun builder(style: BaseStyle): Style.Builder = when (style) {
        BaseStyle.DARK -> Style.Builder().fromUri("https://tiles.openfreemap.org/styles/dark")
        BaseStyle.LIGHT -> Style.Builder().fromUri("https://tiles.openfreemap.org/styles/positron")
        BaseStyle.SATELLITE -> Style.Builder().fromJson(SATELLITE)
    }

    private val SATELLITE = """
        {
          "version": 8,
          "glyphs": "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf",
          "sources": {
            "esri": {
              "type": "raster",
              "tiles": ["https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"],
              "tileSize": 256,
              "maxzoom": 19,
              "attribution": "Imagery © Esri, Maxar, Earthstar Geographics, and the GIS User Community"
            }
          },
          "layers": [
            {"id": "background", "type": "background", "paint": {"background-color": "#0E1116"}},
            {"id": "satellite", "type": "raster", "source": "esri", "paint": {"raster-brightness-max": 0.85}}
          ]
        }
    """.trimIndent()
}

/** Data the overlay layers show; null = not loaded (layer stays empty). */
data class OverlayData(
    val firBoundaries: String? = null,
    val firLabels: String? = null,
    val tfrs: String? = null,
    val metars: String? = null,
    val radarTiles: String? = null,
)

/**
 * Installs chart and overlay layers beneath the aircraft. Recreated whenever map settings
 * change; [update] pushes new data into the existing sources.
 */
class MapLayers(
    private val style: Style,
    private val map: MapSettings,
    private val overlays: OverlaySettings,
    private val openAipKey: String,
) {
    private val light = map.baseStyle == BaseStyle.LIGHT
    private val labelColor = if (light) "#1A1F27" else "#D5DAE1"
    private val haloColor = if (light) "rgba(255,255,255,0.9)" else "rgba(14,17,22,0.9)"
    private var applied = OverlayData()
    private var radarUrl: String? = null

    init {
        chartLayer()
        if (overlays.firBoundaries) {
            style.addSource(GeoJsonSource(SRC_FIR))
            style.addSource(GeoJsonSource(SRC_FIR_LABELS))
            style.addLayer(
                LineLayer(L_FIR, SRC_FIR).withProperties(
                    lineColor(if (light) "#5B6B85" else "#7F8FAA"), lineWidth(1f), lineOpacity(0.6f), lineDasharray(arrayOf(4f, 2f)),
                ),
            )
            style.addLayer(
                SymbolLayer(L_FIR_LABELS, SRC_FIR_LABELS).withProperties(
                    textField(get("id")), textFont(FONT), textSize(10f), textColor(if (light) "#5B6B85" else "#8C9BB5"),
                    textHaloColor(haloColor), textHaloWidth(1f), textOptional(true),
                ).also { it.minZoom = 3.5f },
            )
        }
        if (overlays.tfrs) {
            style.addSource(GeoJsonSource(SRC_TFR))
            style.addLayer(FillLayer(L_TFR_FILL, SRC_TFR).withProperties(fillColor("#FF4D4D"), fillOpacity(0.12f)))
            style.addLayer(LineLayer(L_TFR_LINE, SRC_TFR).withProperties(lineColor("#FF4D4D"), lineWidth(1.4f), lineOpacity(0.85f)))
            style.addLayer(
                SymbolLayer(L_TFR_LABEL, SRC_TFR).withProperties(
                    textField(Expression.concat(literal("TFR "), get("LEGAL"))), textFont(FONT), textSize(10f),
                    textColor("#FF8080"), textHaloColor(haloColor), textHaloWidth(1f), textOptional(true),
                ).also { it.minZoom = 6f },
            )
        }
        if (overlays.airports) {
            style.addSource(GeoJsonSource(SRC_RUNWAYS, URI("asset://runways.geojson")))
            style.addSource(GeoJsonSource(SRC_AIRPORTS, URI("asset://airports.geojson")))
            style.addLayer(
                LineLayer(L_RUNWAYS, SRC_RUNWAYS).withProperties(
                    lineColor(if (light) "#7A8494" else "#B9C1CC"),
                    lineWidth(interpolate(linear(), zoom(), stop(9, 1.5f), stop(13, 6f), stop(16, 18f))),
                    lineOpacity(0.8f),
                ).also { it.minZoom = 9f },
            )
            for ((layer, size, minZoom) in listOf(Triple(L_AIRPORTS_LARGE, 2, 4f), Triple(L_AIRPORTS_MEDIUM, 1, 7f))) {
                style.addLayer(
                    CircleLayer(layer, SRC_AIRPORTS).withProperties(
                        circleRadius(if (size == 2) 4f else 3f),
                        circleColor(if (light) "#3D4A5C" else "#C9D1DB"),
                        circleStrokeColor(if (light) "#FFFFFF" else "#0E1116"),
                        circleStrokeWidth(1f),
                    ).withFilter(eq(get("size"), size)).also { it.minZoom = minZoom; it.maxZoom = 12.5f },
                )
                style.addLayer(
                    SymbolLayer("$layer-labels", SRC_AIRPORTS).withProperties(
                        textField(get("label")), textFont(FONT), textSize(if (size == 2) 11f else 10f),
                        textColor(labelColor), textHaloColor(haloColor), textHaloWidth(1.2f),
                        textAnchor(Property.TEXT_ANCHOR_TOP), textOffset(arrayOf(0f, 0.7f)), textOptional(true),
                    ).withFilter(eq(get("size"), size)).also { it.minZoom = minZoom + 1 },
                )
            }
        }
        if (overlays.metars) {
            style.addSource(GeoJsonSource(SRC_METAR))
            style.addLayer(
                CircleLayer(L_METAR, SRC_METAR).withProperties(
                    circleRadius(5f),
                    circleColor(
                        match(
                            get("fltcat"), literal("#8A93A0"),
                            stop("VFR", "#3FB950"), stop("MVFR", "#4D8DFF"), stop("IFR", "#FF4D4D"), stop("LIFR", "#D25CFF"),
                        ),
                    ),
                    circleStrokeColor(haloColor), circleStrokeWidth(1.5f),
                ).also { it.minZoom = 4f },
            )
            style.addLayer(
                SymbolLayer(L_METAR_LABELS, SRC_METAR).withProperties(
                    textField(get("id")), textFont(FONT), textSize(10f), textColor(labelColor),
                    textHaloColor(haloColor), textHaloWidth(1f), textAnchor(Property.TEXT_ANCHOR_LEFT),
                    textOffset(arrayOf(0.8f, 0f)), textOptional(true),
                ).also { it.minZoom = 7.5f },
            )
        }
    }

    private fun chartLayer() {
        val (url, minZoom, attribution) = when (map.chart) {
            ChartOverlay.NONE -> return
            ChartOverlay.FAA_VFR_SECTIONAL -> Triple(faa("VFR_Sectional"), 8f, FAA_ATTRIBUTION)
            ChartOverlay.FAA_VFR_TERMINAL -> Triple(faa("VFR_Terminal"), 10f, FAA_ATTRIBUTION)
            ChartOverlay.FAA_IFR_LOW -> Triple(faa("IFR_AreaLow"), 7f, FAA_ATTRIBUTION)
            ChartOverlay.FAA_IFR_HIGH -> Triple(faa("IFR_High"), 5f, FAA_ATTRIBUTION)
            ChartOverlay.OPENAIP -> {
                if (openAipKey.isBlank()) return
                Triple("https://api.tiles.openaip.net/api/data/openaip/{z}/{x}/{y}.png?apiKey=$openAipKey", 4f, "Airspace © openAIP (CC BY-NC 4.0)")
            }
        }
        val tiles = TileSet("2.2.0", url).apply {
            setMinZoom(minZoom)
            setMaxZoom(if (map.chart == ChartOverlay.OPENAIP) 14f else 12f)
            this.attribution = attribution
        }
        style.addSource(RasterSource(SRC_CHART, tiles, 256))
        style.addLayer(RasterLayer(L_CHART, SRC_CHART).withProperties(rasterOpacity(if (map.chart == ChartOverlay.OPENAIP) 1f else 0.85f)))
    }

    /** Pushes newly loaded overlay data into the sources (only what changed). */
    fun update(data: OverlayData) {
        if (overlays.firBoundaries && data.firBoundaries != applied.firBoundaries) {
            data.firBoundaries?.let { style.getSourceAs<GeoJsonSource>(SRC_FIR)?.setGeoJson(it) }
            data.firLabels?.let { style.getSourceAs<GeoJsonSource>(SRC_FIR_LABELS)?.setGeoJson(it) }
        }
        if (overlays.tfrs && data.tfrs != applied.tfrs) data.tfrs?.let { style.getSourceAs<GeoJsonSource>(SRC_TFR)?.setGeoJson(it) }
        if (overlays.metars && data.metars != applied.metars) data.metars?.let { style.getSourceAs<GeoJsonSource>(SRC_METAR)?.setGeoJson(it) }
        if (overlays.weatherRadar && data.radarTiles != radarUrl) {
            radarUrl = data.radarTiles
            style.removeLayer(L_RADAR)
            style.removeSource(SRC_RADAR)
            data.radarTiles?.let { url ->
                val tiles = TileSet("2.2.0", url).apply {
                    setMaxZoom(7f) // RainViewer's free tiles stop at z7; MapLibre overzooms beyond
                    this.attribution = "Radar © RainViewer"
                }
                style.addSource(RasterSource(SRC_RADAR, tiles, 256))
                // Above charts, below every vector overlay and the aircraft.
                val below = listOf(L_FIR, L_TFR_FILL, L_RUNWAYS, L_AIRPORTS_LARGE, L_METAR).firstOrNull { style.getLayer(it) != null }
                val layer = RasterLayer(L_RADAR, SRC_RADAR).withProperties(rasterOpacity(0.55f))
                if (below != null) style.addLayerBelow(layer, below) else style.addLayerBelow(layer, AircraftRenderer.LAYERS.first())
            }
        }
        applied = data
    }

    companion object {
        private fun faa(name: String) = "https://tiles.arcgis.com/tiles/ssFJjBXIUyZDrSYZ/arcgis/rest/services/$name/MapServer/tile/{z}/{y}/{x}"
        private const val FAA_ATTRIBUTION = "Charts: FAA Aeronautical Information Services"
        private val FONT = arrayOf("Noto Sans Regular")

        private const val SRC_CHART = "chart-source"
        private const val SRC_RADAR = "radar-source"
        private const val SRC_FIR = "fir-source"
        private const val SRC_FIR_LABELS = "fir-labels-source"
        private const val SRC_TFR = "tfr-source"
        private const val SRC_AIRPORTS = "airports-source"
        private const val SRC_RUNWAYS = "runways-source"
        private const val SRC_METAR = "metar-source"

        private const val L_CHART = "chart"
        private const val L_RADAR = "radar"
        private const val L_FIR = "fir"
        private const val L_FIR_LABELS = "fir-labels"
        const val L_TFR_FILL = "tfr-fill"
        private const val L_TFR_LINE = "tfr-line"
        private const val L_TFR_LABEL = "tfr-label"
        private const val L_RUNWAYS = "runways"
        const val L_AIRPORTS_LARGE = "airports-large"
        const val L_AIRPORTS_MEDIUM = "airports-medium"
        const val L_METAR = "metar"
        private const val L_METAR_LABELS = "metar-labels"

        val LAYERS = listOf(
            L_CHART, L_RADAR, L_FIR, L_FIR_LABELS, L_TFR_FILL, L_TFR_LINE, L_TFR_LABEL, L_RUNWAYS,
            L_AIRPORTS_LARGE, "$L_AIRPORTS_LARGE-labels", L_AIRPORTS_MEDIUM, "$L_AIRPORTS_MEDIUM-labels",
            L_METAR, L_METAR_LABELS,
        )
        val SOURCES = listOf(SRC_CHART, SRC_RADAR, SRC_FIR, SRC_FIR_LABELS, SRC_TFR, SRC_AIRPORTS, SRC_RUNWAYS, SRC_METAR)

        /** Layers whose features open an info card when tapped. */
        val TAPPABLE = listOf(L_METAR, L_TFR_FILL, L_AIRPORTS_LARGE, L_AIRPORTS_MEDIUM)
    }
}
