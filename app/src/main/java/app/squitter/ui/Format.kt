package app.squitter.ui

import app.squitter.domain.Aircraft
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

object Format {
    fun altitude(ac: Aircraft): String = when {
        ac.onGround -> "Ground"
        ac.altitudeFt == null -> "—"
        else -> "${grouped(ac.altitudeFt)} ft"
    }

    fun speed(kt: Double?): String = kt?.let { "${it.roundToInt()} kt" } ?: "—"

    fun verticalRate(fpm: Int?): String = when {
        fpm == null -> "—"
        abs(fpm) < 64 -> "Level"
        fpm > 0 -> "↑ ${grouped(fpm)} fpm"
        else -> "↓ ${grouped(-fpm)} fpm"
    }

    fun track(deg: Double?): String = deg?.let { "${it.roundToInt() % 360}°" } ?: "—"

    fun hex(hex: String): String = hex.uppercase(Locale.ROOT)

    fun age(millis: Long): String {
        val s = (millis / 1000).coerceAtLeast(0)
        return when {
            s < 2 -> "now"
            s < 60 -> "${s}s ago"
            else -> "${s / 60}m ${s % 60}s ago"
        }
    }

    /** Best human title for an aircraft: callsign, else registration, else hex. */
    fun title(ac: Aircraft): String = ac.callsign ?: ac.registration ?: hex(ac.hex)

    fun subtitle(ac: Aircraft): String = listOfNotNull(
        ac.registration?.takeIf { it != ac.callsign },
        ac.typeCode,
    ).joinToString(" · ").ifEmpty { hex(ac.hex) }

    private fun grouped(n: Int) = String.format(Locale.US, "%,d", n)
}
