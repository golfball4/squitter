package app.squitter.domain

/** One aircraft as the app sees it, independent of which API delivered it. */
data class Aircraft(
    /** ICAO 24-bit address, lowercase. A leading `~` marks a non-ICAO (e.g. TIS-B) address. */
    val hex: String,
    val callsign: String?,
    val registration: String?,
    val typeCode: String?,
    val typeDescription: String?,
    val operator: String?,
    val lat: Double,
    val lon: Double,
    val altitudeFt: Int?,
    val onGround: Boolean,
    val groundSpeedKt: Double?,
    /** Track over ground in degrees, falling back to heading when no track is reported. */
    val trackDeg: Double?,
    val verticalRateFpm: Int?,
    val squawk: String?,
    /** readsb emergency field: none, general, lifeguard, minfuel, nordo, unlawful, downed, reserved. */
    val emergencyStatus: String?,
    val category: String?,
    val source: PositionSource,
    val isMilitary: Boolean,
    val isInteresting: Boolean,
    val isPia: Boolean,
    val isLadd: Boolean,
    /** Wall-clock time (epoch millis) at which [lat]/[lon] were valid. */
    val positionTimeMillis: Long,
    val yearBuilt: Int? = null,
    /** Altitude selected on the autopilot (MCP/FCU), if broadcast. */
    val selectedAltitudeFt: Int? = null,
    val signal: SignalInfo? = null,
) {
    val emergency: Emergency? get() = Emergency.of(squawk, emergencyStatus)
}

/** Reception / integrity details for the nerds. */
data class SignalInfo(
    val rssi: Double?,
    val messages: Long?,
    /** Seconds since any message was received. */
    val seenSeconds: Double?,
    val nic: Int?,
    val nacP: Int?,
    val sil: Int?,
    val adsbVersion: Int?,
)

enum class PositionSource(val label: String) {
    ADSB("ADS-B"),
    MLAT("MLAT"),
    TISB("TIS-B"),
    ADSR("ADS-R"),
    MODE_S("Mode S"),
    OTHER("Other"),
}

enum class Emergency(val squawk: String?, val label: String) {
    HIJACK("7500", "Unlawful interference"),
    RADIO_FAILURE("7600", "Radio failure"),
    GENERAL("7700", "Emergency"),
    OTHER(null, "Emergency");

    companion object {
        fun of(squawk: String?, status: String?): Emergency? = when {
            squawk == "7500" || status == "unlawful" -> HIJACK
            squawk == "7600" || status == "nordo" -> RADIO_FAILURE
            squawk == "7700" || status == "general" -> GENERAL
            status == "minfuel" || status == "lifeguard" || status == "downed" -> OTHER
            else -> null
        }
    }
}
