package app.squitter.data.overlay

import android.content.Context
import app.squitter.data.getText
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/** FIR outlines plus a point per FIR for its label. */
data class FirData(val boundaries: String, val labels: String)

/**
 * Fetches the data behind the optional map overlays. Everything is plain GeoJSON text or a
 * tile URL template so the map layer can hand it straight to MapLibre.
 */
class OverlayRepository(
    context: Context,
    private val client: OkHttpClient,
    private val json: Json,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dir = File(context.filesDir, "overlays").apply { mkdirs() }

    /** FIR/UIR boundaries from the VATSpy data project (CC BY-SA 4.0), cached for 30 days. */
    suspend fun firBoundaries(): FirData? = withContext(Dispatchers.IO) {
        val file = File(dir, "fir.geojson")
        val fresh = file.exists() && clock() - file.lastModified() < 30L * 24 * 3600 * 1000
        val text = if (fresh) {
            file.readText()
        } else {
            runCatching { client.getText(FIR_URL) }.getOrNull()?.also { file.writeText(it) }
                ?: file.takeIf { it.exists() }?.readText()
        } ?: return@withContext null
        val labels = runCatching { firLabels(text) }.getOrNull() ?: EMPTY
        FirData(text, labels)
    }

    private fun firLabels(text: String): String {
        val features = json.parseToJsonElement(text).jsonObject["features"]?.jsonArray ?: return EMPTY
        val points = buildJsonArray {
            for (f in features) {
                val props = (f as? JsonObject)?.get("properties") as? JsonObject ?: continue
                val lat = (props["label_lat"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: continue
                val lon = (props["label_lon"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: continue
                val id = (props["id"] as? JsonPrimitive)?.content ?: continue
                add(buildJsonObject {
                    put("type", "Feature")
                    put("geometry", buildJsonObject {
                        put("type", "Point")
                        put("coordinates", buildJsonArray { add(JsonPrimitive(lon)); add(JsonPrimitive(lat)) })
                    })
                    put("properties", buildJsonObject { put("id", id) })
                })
            }
        }
        return buildJsonObject { put("type", "FeatureCollection"); put("features", points) }.toString()
    }

    /** Active FAA temporary flight restrictions (US only). */
    suspend fun tfrs(): String? = runCatching { client.getText(TFR_URL) }.getOrNull()

    /** METAR observations in a bounding box, as GeoJSON points with flight category. */
    suspend fun metars(south: Double, west: Double, north: Double, east: Double): String? {
        val bbox = String.format(Locale.ROOT, "%.2f,%.2f,%.2f,%.2f", south, west, north, east)
        return runCatching { client.getText("https://aviationweather.gov/api/data/metar?bbox=$bbox&format=geojson") }.getOrNull()
    }

    /** Tile URL template of the latest RainViewer radar frame. */
    suspend fun radarTileUrl(): String? = runCatching {
        val root = json.parseToJsonElement(client.getText(RAINVIEWER_URL) ?: return null).jsonObject
        val host = root["host"]?.jsonPrimitive?.content ?: return null
        val past = (root["radar"] as? JsonObject)?.get("past") as? JsonArray ?: return null
        val path = past.lastOrNull()?.jsonObject?.get("path")?.jsonPrimitive?.content ?: return null
        "$host$path/256/{z}/{x}/{y}/2/1_1.png"
    }.getOrNull()

    companion object {
        private const val EMPTY = """{"type":"FeatureCollection","features":[]}"""
        private const val FIR_URL =
            "https://raw.githubusercontent.com/vatsimnetwork/vatspy-data-project/master/Boundaries.geojson"
        private const val TFR_URL =
            "https://tfr.faa.gov/geoserver/TFR/ows?service=WFS&version=1.1.0&request=GetFeature&typeName=TFR:V_TFR_LOC&maxFeatures=500&outputFormat=application/json&srsname=EPSG:4326"
        private const val RAINVIEWER_URL = "https://api.rainviewer.com/public/weather-maps.json"
    }
}
