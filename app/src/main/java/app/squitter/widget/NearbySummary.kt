package app.squitter.widget

import app.squitter.AppContainer
import app.squitter.alerts.AlertEngine
import app.squitter.domain.Aircraft
import app.squitter.domain.Geo
import java.util.Locale

/** What's closest overhead right now, and any emergencies nearby. Used by the widget and tile. */
data class NearbySummary(
    val nearest: Aircraft?,
    val nearestDistanceNm: Double?,
    val nearestBearing: String?,
    val emergencies: List<Aircraft>,
    val count: Int,
    val hasLocation: Boolean,
    val fetchedAt: Long = System.currentTimeMillis(),
) {
    fun nearestLine(): String = nearest?.let { ac ->
        listOfNotNull(
            ac.typeCode,
            ac.altitudeFt?.let { "%,d ft".format(Locale.US, it) },
            nearestDistanceNm?.let { "%.1f nm %s".format(Locale.US, it, nearestBearing.orEmpty()) },
        ).joinToString(" · ")
    } ?: "Nothing airborne nearby"

    companion object {
        suspend fun load(container: AppContainer, radiusNm: Int = 60): NearbySummary {
            val center = container.location.lastKnown() ?: container.settings.settings.value.homeLocation
                ?: return NearbySummary(null, null, null, emptyList(), 0, hasLocation = false)
            val list = container.repository.aircraftNear(center.lat, center.lon, radiusNm).aircraft
            val airborne = list.filter { !it.onGround }
            val nearest = airborne.minByOrNull { Geo.distanceNm(center.lat, center.lon, it.lat, it.lon) }
            return NearbySummary(
                nearest = nearest,
                nearestDistanceNm = nearest?.let { Geo.distanceNm(center.lat, center.lon, it.lat, it.lon) },
                nearestBearing = nearest?.let { AlertEngine.compass(Geo.bearing(center.lat, center.lon, it.lat, it.lon)) },
                emergencies = list.filter { it.emergency != null },
                count = list.size,
                hasLocation = true,
            )
        }
    }
}
