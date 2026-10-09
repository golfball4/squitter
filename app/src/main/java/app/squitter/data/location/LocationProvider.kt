package app.squitter.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat
import app.squitter.data.settings.GeoPoint
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf

/** Device location from the platform LocationManager (no Google Play services needed). */
class LocationProvider(private val context: Context) {
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun lastKnown(): GeoPoint? {
        if (!hasPermission()) return null
        return manager.getProviders(true)
            .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.toGeoPoint()
    }

    /** Location updates while collected. Emits nothing without permission. */
    @SuppressLint("MissingPermission")
    fun updates(minTimeMs: Long = 5_000, minDistanceM: Float = 25f): Flow<GeoPoint> {
        if (!hasPermission()) return flowOf()
        return callbackFlow {
            lastKnown()?.let { trySend(it) }
            val listener = LocationListener { trySend(it.toGeoPoint()) }
            val providers = manager.getProviders(true).filter {
                it == LocationManager.GPS_PROVIDER || it == LocationManager.NETWORK_PROVIDER || it == "fused"
            }
            providers.forEach { runCatching { manager.requestLocationUpdates(it, minTimeMs, minDistanceM, listener, Looper.getMainLooper()) } }
            awaitClose { manager.removeUpdates(listener) }
        }
    }

    private fun Location.toGeoPoint() = GeoPoint(latitude, longitude)
}
