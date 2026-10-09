package app.squitter.ui

import app.squitter.data.settings.AltitudeUnit
import app.squitter.data.settings.DistanceUnit
import app.squitter.data.settings.SpeedUnit
import app.squitter.data.settings.UnitSettings
import app.squitter.data.settings.VerticalSpeedUnit
import app.squitter.domain.Aircraft
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Formats values in the user's chosen units. Inputs are always aviation units (ft, kt, fpm, nm). */
class Format(val units: UnitSettings = UnitSettings()) {

    fun altitude(ac: Aircraft): String = when {
        ac.onGround -> "Ground"
        else -> altitude(ac.altitudeFt)
    }

    fun altitude(feet: Int?): String = when {
        feet == null -> "—"
        units.altitude == AltitudeUnit.METERS -> "${grouped((feet * FT_TO_M).roundToInt())} m"
        else -> "${grouped(feet)} ft"
    }

    /** Compact altitude for map labels, e.g. "FL350" / "3,500" / "1,067m". */
    fun altitudeShort(ac: Aircraft): String = when {
        ac.onGround -> "GND"
        ac.altitudeFt == null -> ""
        units.altitude == AltitudeUnit.METERS -> "${grouped((ac.altitudeFt * FT_TO_M).roundToInt())}m"
        ac.altitudeFt >= 18_000 -> "FL${(ac.altitudeFt / 100).toString().padStart(3, '0')}"
        else -> grouped(ac.altitudeFt)
    }

    fun speed(kt: Double?): String = when {
        kt == null -> "—"
        else -> "${speedValue(kt).roundToInt()} ${units.speed.label}"
    }

    fun speedValue(kt: Double): Double = when (units.speed) {
        SpeedUnit.KNOTS -> kt
        SpeedUnit.KMH -> kt * 1.852
        SpeedUnit.MPH -> kt * 1.150779
    }

    fun verticalRate(fpm: Int?): String = when {
        fpm == null -> "—"
        abs(fpm) < 64 -> "Level"
        else -> {
            val arrow = if (fpm > 0) "↑" else "↓"
            when (units.verticalSpeed) {
                VerticalSpeedUnit.FEET_PER_MINUTE -> "$arrow ${grouped(abs(fpm))} fpm"
                VerticalSpeedUnit.METERS_PER_SECOND -> "$arrow ${String.format(Locale.US, "%.1f", abs(fpm) * FT_TO_M / 60)} m/s"
            }
        }
    }

    fun distance(nm: Double?): String = when {
        nm == null -> "—"
        else -> {
            val v = when (units.distance) {
                DistanceUnit.NAUTICAL_MILES -> nm
                DistanceUnit.KILOMETERS -> nm * 1.852
                DistanceUnit.MILES -> nm * 1.150779
            }
            val text = if (v < 10) String.format(Locale.US, "%.1f", v) else grouped(v.roundToInt())
            "$text ${units.distance.label}"
        }
    }

    /** Converts a distance in the user's unit to nautical miles. */
    fun toNauticalMiles(value: Double): Double = when (units.distance) {
        DistanceUnit.NAUTICAL_MILES -> value
        DistanceUnit.KILOMETERS -> value / 1.852
        DistanceUnit.MILES -> value / 1.150779
    }

    fun track(deg: Double?): String = deg?.let { "${it.roundToInt() % 360}°" } ?: "—"

    companion object {
        const val FT_TO_M = 0.3048

        fun hex(hex: String): String = hex.uppercase(Locale.ROOT)

        fun age(millis: Long): String {
            val s = (millis / 1000).coerceAtLeast(0)
            return when {
                s < 2 -> "now"
                s < 60 -> "${s}s ago"
                s < 3600 -> "${s / 60}m ${s % 60}s ago"
                else -> "${s / 3600}h ${s % 3600 / 60}m ago"
            }
        }

        /** Best human title for an aircraft: callsign, else registration, else hex. */
        fun title(ac: Aircraft): String = ac.callsign ?: ac.registration ?: hex(ac.hex)

        fun subtitle(ac: Aircraft): String = listOfNotNull(
            ac.registration?.takeIf { it != ac.callsign },
            ac.typeCode,
        ).joinToString(" · ").ifEmpty { hex(ac.hex) }

        fun grouped(n: Int): String = String.format(Locale.US, "%,d", n)
    }
}
