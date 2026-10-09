package app.squitter

import app.squitter.domain.Aircraft
import app.squitter.domain.PositionSource

fun aircraft(
    hex: String = "abc123",
    callsign: String? = "TEST1",
    registration: String? = null,
    type: String? = "A320",
    operator: String? = null,
    lat: Double = 51.0,
    lon: Double = 0.0,
    alt: Int? = 30_000,
    onGround: Boolean = false,
    gs: Double? = 400.0,
    track: Double? = 90.0,
    squawk: String? = null,
    category: String? = null,
    military: Boolean = false,
    ladd: Boolean = false,
    pia: Boolean = false,
    source: PositionSource = PositionSource.ADSB,
    time: Long = 0,
) = Aircraft(
    hex = hex, callsign = callsign, registration = registration, typeCode = type, typeDescription = null,
    operator = operator, lat = lat, lon = lon, altitudeFt = alt, onGround = onGround, groundSpeedKt = gs,
    trackDeg = track, verticalRateFpm = 0, squawk = squawk, emergencyStatus = null, category = category,
    source = source, isMilitary = military, isInteresting = false, isPia = pia, isLadd = ladd,
    positionTimeMillis = time,
)
