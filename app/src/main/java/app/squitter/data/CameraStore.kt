package app.squitter.data

import android.content.Context
import androidx.core.content.edit

data class SavedCamera(val lat: Double, val lon: Double, val zoom: Double)

/** Remembers where the map was so the app reopens where you left it. */
class CameraStore(context: Context) {
    private val prefs = context.getSharedPreferences("camera", Context.MODE_PRIVATE)

    fun load(): SavedCamera = SavedCamera(
        lat = prefs.getFloat("lat", 51.47f).toDouble(),
        lon = prefs.getFloat("lon", -0.45f).toDouble(),
        zoom = prefs.getFloat("zoom", 8f).toDouble(),
    )

    fun save(camera: SavedCamera) {
        prefs.edit {
            putFloat("lat", camera.lat.toFloat())
            putFloat("lon", camera.lon.toFloat())
            putFloat("zoom", camera.zoom.toFloat())
        }
    }
}
