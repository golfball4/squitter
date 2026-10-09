package app.squitter

import app.squitter.alerts.AlertEngine
import app.squitter.alerts.AlertKind
import app.squitter.alerts.Observation
import app.squitter.data.settings.AlertSettings
import app.squitter.data.settings.EmergencyAlert
import app.squitter.data.settings.GeoPoint
import app.squitter.data.settings.Geofence
import app.squitter.data.settings.LowAltitudeAlert
import app.squitter.data.settings.OverheadAlert
import app.squitter.data.settings.WatchItem
import app.squitter.data.settings.WatchKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertEngineTest {
    private val home = GeoPoint(51.0, 0.0)

    @Test
    fun emergencyFiresOnceOnEntryWithCooldown() {
        val engine = AlertEngine(cooldownMs = 60_000)
        val settings = AlertSettings(enabled = true, emergencies = EmergencyAlert(true, radiusNm = 50))
        val emerg = aircraft(squawk = "7700", lat = 51.2)
        val far = aircraft(hex = "far001", squawk = "7700", lat = 55.0)

        val first = engine.evaluate(settings, Observation(0, home, listOf(emerg, far)))
        assertEquals(listOf(AlertKind.EMERGENCY), first.map { it.kind })
        assertEquals("abc123", first.single().hex)
        // Still squawking: no repeat.
        assertTrue(engine.evaluate(settings, Observation(10_000, home, listOf(emerg))).isEmpty())
        // Leaves and comes back within the cooldown: no repeat.
        engine.evaluate(settings, Observation(20_000, home, emptyList()))
        assertTrue(engine.evaluate(settings, Observation(30_000, home, listOf(emerg))).isEmpty())
        // After the cooldown it can fire again.
        engine.evaluate(settings, Observation(40_000, home, emptyList()))
        assertEquals(1, engine.evaluate(settings, Observation(120_000, home, listOf(emerg))).size)
    }

    @Test
    fun worldwideEmergenciesWithoutLocation() {
        val engine = AlertEngine()
        val settings = AlertSettings(emergencies = EmergencyAlert(true, radiusNm = null))
        val events = engine.evaluate(settings, Observation(0, null, emptyList(), worldwideEmergencies = listOf(aircraft(squawk = "7500", lat = -30.0))))
        assertEquals(1, events.size)
        assertTrue(events.single().title.contains("Unlawful"))
    }

    @Test
    fun watchlistMatchesRegistrationIgnoringDashes() {
        val engine = AlertEngine()
        val item = WatchItem(WatchKind.REGISTRATION, "GEUPT", label = "Speedbird")
        val settings = AlertSettings(watchlist = listOf(item))
        val hit = aircraft(registration = "G-EUPT", lat = -10.0)
        val events = engine.evaluate(settings, Observation(0, home, emptyList(), watchHits = mapOf(item to listOf(hit))))
        assertEquals(AlertKind.WATCHLIST, events.single().kind)
        assertTrue(events.single().title.startsWith("Speedbird"))
        assertTrue(AlertEngine.matches(WatchItem(WatchKind.CALLSIGN, "RCH"), aircraft(callsign = "RCH445")))
        assertTrue(AlertEngine.matches(WatchItem(WatchKind.HEX, "ABC123"), aircraft()))
        assertTrue(AlertEngine.matches(WatchItem(WatchKind.TYPE, "a320"), aircraft()))
    }

    @Test
    fun geofenceOverheadAndLowAltitude() {
        val engine = AlertEngine()
        val settings = AlertSettings(
            geofences = listOf(Geofence(name = "Home", aroundMe = true, radiusNm = 20, militaryOnly = true)),
            overhead = OverheadAlert(notify = true, sound = true, radiusNm = 3.0, maxAltitudeFt = 15_000, interestingOnly = false),
            lowAltitude = LowAltitudeAlert(enabled = true, maxAltitudeFt = 1_000, radiusNm = 10),
            holding = false,
        )
        val mil = aircraft(hex = "ae0001", military = true, lat = 51.1, alt = 20_000)
        val civilNear = aircraft(hex = "400001", lat = 51.01, alt = 4_000)
        val lowFlyer = aircraft(hex = "400002", lat = 51.03, alt = 600)
        val events = engine.evaluate(settings, Observation(0, home, listOf(mil, civilNear, lowFlyer)))
        val kinds = events.groupBy({ it.kind }, { it.hex })
        assertEquals(listOf("ae0001"), kinds[AlertKind.GEOFENCE])
        assertEquals(setOf("400001", "400002"), kinds[AlertKind.OVERHEAD]?.toSet())
        assertEquals(listOf("400002"), kinds[AlertKind.LOW_ALTITUDE])
        assertTrue(events.first { it.kind == AlertKind.OVERHEAD }.loud)
    }

    @Test
    fun compassPoints() {
        assertEquals("N", AlertEngine.compass(359.0))
        assertEquals("E", AlertEngine.compass(90.0))
        assertEquals("SW", AlertEngine.compass(225.0))
    }
}
