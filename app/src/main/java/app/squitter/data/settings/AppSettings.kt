package app.squitter.data.settings

import kotlinx.serialization.Serializable

/**
 * Everything the user can configure. Stored as one JSON document; new fields need a
 * default so older stored settings keep loading.
 */
@Serializable
data class AppSettings(
    val units: UnitSettings = UnitSettings(),
    val map: MapSettings = MapSettings(),
    val overlays: OverlaySettings = OverlaySettings(),
    val feeds: FeedSettings = FeedSettings(),
    val filter: AircraftFilter = AircraftFilter(),
    val alerts: AlertSettings = AlertSettings(),
    /** Fixed location used when device location isn't available or allowed. */
    val homeLocation: GeoPoint? = null,
    /** Personal key for openAIP chart tiles (free at openaip.net). */
    val openAipApiKey: String = "",
)

@Serializable
data class GeoPoint(val lat: Double, val lon: Double)

@Serializable
data class UnitSettings(
    val altitude: AltitudeUnit = AltitudeUnit.FEET,
    val speed: SpeedUnit = SpeedUnit.KNOTS,
    val verticalSpeed: VerticalSpeedUnit = VerticalSpeedUnit.FEET_PER_MINUTE,
    val distance: DistanceUnit = DistanceUnit.NAUTICAL_MILES,
)

enum class AltitudeUnit(val label: String) { FEET("ft"), METERS("m") }
enum class SpeedUnit(val label: String) { KNOTS("kt"), KMH("km/h"), MPH("mph") }
enum class VerticalSpeedUnit(val label: String) { FEET_PER_MINUTE("fpm"), METERS_PER_SECOND("m/s") }
enum class DistanceUnit(val label: String) { NAUTICAL_MILES("nm"), KILOMETERS("km"), MILES("mi") }

@Serializable
data class MapSettings(
    val baseStyle: BaseStyle = BaseStyle.DARK,
    val chart: ChartOverlay = ChartOverlay.NONE,
    val colorByAltitude: Boolean = true,
    val labels: LabelSettings = LabelSettings(),
    val trails: TrailMode = TrailMode.SELECTED,
    /** Minutes ahead to draw the projected path of the selected aircraft; 0 = off. */
    val projectedPathMinutes: Int = 2,
    val clusterAtLowZoom: Boolean = true,
    val threeD: Boolean = false,
    val rangeRings: Boolean = false,
    val showMyLocation: Boolean = true,
)

enum class BaseStyle(val label: String) { DARK("Dark"), LIGHT("Light"), SATELLITE("Satellite") }

enum class ChartOverlay(val label: String, val needsKey: Boolean = false) {
    NONE("None"),
    FAA_VFR_SECTIONAL("FAA VFR sectional (US)"),
    FAA_VFR_TERMINAL("FAA VFR terminal area (US)"),
    FAA_IFR_LOW("FAA IFR area low (US)"),
    FAA_IFR_HIGH("FAA IFR high enroute (US)"),
    OPENAIP("openAIP airspace (worldwide)", needsKey = true),
}

enum class TrailMode(val label: String) { NONE("Off"), SELECTED("Selected aircraft"), ALL("All aircraft") }

@Serializable
data class LabelSettings(
    val callsign: Boolean = true,
    val altitude: Boolean = false,
    val speed: Boolean = false,
    val type: Boolean = false,
    val minZoom: Double = 7.5,
)

/** Extra live data sources besides ADS-B. */
@Serializable
data class FeedSettings(
    /** Open Glider Network: FLARM, FANET and OGN trackers (gliders, paragliders, light aircraft). */
    val ogn: Boolean = true,
)

@Serializable
data class OverlaySettings(
    val airports: Boolean = false,
    val firBoundaries: Boolean = false,
    val tfrs: Boolean = false,
    val weatherRadar: Boolean = false,
    val metars: Boolean = false,
)

/** Client-side filter applied to everything shown on the map and in lists. */
@Serializable
data class AircraftFilter(
    val militaryOnly: Boolean = false,
    val laddPiaOnly: Boolean = false,
    val mlatOnly: Boolean = false,
    val interestingOnly: Boolean = false,
    val minAltitudeFt: Int? = null,
    val maxAltitudeFt: Int? = null,
    /** Comma separated ICAO type designators or prefixes, e.g. "C17, B74". */
    val types: String = "",
    /** Substring of operator name, or callsign prefix (ICAO airline code). */
    val operator: String = "",
    /** Comma separated squawks or prefixes, e.g. "7700, 75". */
    val squawks: String = "",
    val showAirborne: Boolean = true,
    val showOnGround: Boolean = true,
) {
    val isActive: Boolean get() = this != AircraftFilter()
}

@Serializable
data class AlertSettings(
    /** Runs the background service that powers every alert below. */
    val enabled: Boolean = false,
    val emergencies: EmergencyAlert = EmergencyAlert(),
    val watchlist: List<WatchItem> = emptyList(),
    val geofences: List<Geofence> = emptyList(),
    val overhead: OverheadAlert = OverheadAlert(),
    val holding: Boolean = true,
    val lowAltitude: LowAltitudeAlert = LowAltitudeAlert(),
    /** Seconds between background checks; stretched automatically on low battery. */
    val intervalSeconds: Int = 30,
)

@Serializable
data class EmergencyAlert(
    val enabled: Boolean = true,
    /** Null = anywhere in the world. */
    val radiusNm: Int? = 100,
)

@Serializable
data class WatchItem(
    val kind: WatchKind,
    val value: String,
    val label: String = "",
    /** Only alert when within this distance; null = anywhere. */
    val radiusNm: Int? = null,
)

enum class WatchKind(val label: String) { HEX("Hex"), REGISTRATION("Registration"), CALLSIGN("Callsign"), TYPE("Type") }

@Serializable
data class Geofence(
    val name: String,
    val center: GeoPoint? = null,
    /** Center on the user's location instead of [center]. */
    val aroundMe: Boolean = true,
    val radiusNm: Int = 20,
    val militaryOnly: Boolean = true,
    val maxAltitudeFt: Int? = null,
    val types: String = "",
)

@Serializable
data class OverheadAlert(
    val notify: Boolean = false,
    /** Chime/vibrate when something passes overhead (sound alert). */
    val sound: Boolean = false,
    val radiusNm: Double = 3.0,
    val maxAltitudeFt: Int = 15_000,
    /** Only notify for interesting aircraft (military, LADD/PIA, emergencies, rare types). */
    val interestingOnly: Boolean = true,
)

@Serializable
data class LowAltitudeAlert(
    val enabled: Boolean = false,
    val maxAltitudeFt: Int = 1_000,
    val radiusNm: Int = 10,
)
