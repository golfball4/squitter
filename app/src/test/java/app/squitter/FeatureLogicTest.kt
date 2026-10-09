package app.squitter

import app.squitter.data.detail.RouteAirport
import app.squitter.data.detail.RouteRepository
import app.squitter.data.detail.TraceRepository
import app.squitter.data.settings.AircraftFilter
import app.squitter.data.settings.DistanceUnit
import app.squitter.data.settings.SpeedUnit
import app.squitter.data.settings.UnitSettings
import app.squitter.data.settings.VerticalSpeedUnit
import app.squitter.data.settings.AltitudeUnit
import app.squitter.domain.AircraftShape
import app.squitter.domain.AltitudeColors
import app.squitter.domain.FilterMatcher
import app.squitter.domain.Geo
import app.squitter.domain.HoldingDetector
import app.squitter.domain.Interesting
import app.squitter.domain.PositionSource
import app.squitter.domain.Preset
import app.squitter.domain.TrackPoint
import app.squitter.domain.TrailStore
import app.squitter.domain.TypeShapes
import app.squitter.domain.mergeTracks
import app.squitter.ui.Format
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureLogicTest {

    @Test
    fun filterMatcher() {
        val mil = aircraft(military = true, type = "C17", alt = 25_000)
        val civ = aircraft(type = "B738", callsign = "RYR123", operator = "Ryanair", alt = 3_000, squawk = "7700")
        val ground = aircraft(onGround = true, alt = null, type = "A320")

        assertTrue(FilterMatcher(AircraftFilter(militaryOnly = true)).matches(mil))
        assertFalse(FilterMatcher(AircraftFilter(militaryOnly = true)).matches(civ))
        assertTrue(FilterMatcher(AircraftFilter(types = "c17, b74")).matches(mil))
        assertTrue(FilterMatcher(AircraftFilter(types = "B7")).matches(civ))
        assertFalse(FilterMatcher(AircraftFilter(types = "A3")).matches(civ))
        assertTrue(FilterMatcher(AircraftFilter(operator = "RYR")).matches(civ))
        assertTrue(FilterMatcher(AircraftFilter(operator = "ryanair")).matches(civ))
        assertTrue(FilterMatcher(AircraftFilter(squawks = "77")).matches(civ))
        assertFalse(FilterMatcher(AircraftFilter(squawks = "77")).matches(mil))
        assertTrue(FilterMatcher(AircraftFilter(minAltitudeFt = 10_000)).matches(mil))
        assertFalse(FilterMatcher(AircraftFilter(minAltitudeFt = 10_000)).matches(civ))
        assertFalse(FilterMatcher(AircraftFilter(showOnGround = false)).matches(ground))
        assertTrue(FilterMatcher(AircraftFilter(maxAltitudeFt = 1_000)).matches(ground))
        assertTrue(FilterMatcher(AircraftFilter(mlatOnly = true)).matches(aircraft(source = PositionSource.MLAT)))
        assertTrue(FilterMatcher(AircraftFilter(laddPiaOnly = true)).matches(aircraft(pia = true)))
        assertFalse(AircraftFilter().isActive)
        assertTrue(AircraftFilter(types = "x").isActive)
    }

    @Test
    fun presets() {
        assertTrue(Preset.TANKERS.matches(aircraft(type = "K35R", military = true)))
        assertTrue(Preset.TANKERS.matches(aircraft(type = "A332", military = true)))
        assertFalse(Preset.TANKERS.matches(aircraft(type = "A332")))
        assertTrue(Preset.ISR.matches(aircraft(type = "E3TF")))
        assertTrue(Preset.VIP.matches(aircraft(callsign = "SAM44", type = "C32")))
        assertTrue(Preset.HELICOPTERS.matches(aircraft(type = "EC35", operator = "Midlands Air Ambulance")))
        assertFalse(Preset.HELICOPTERS.matches(aircraft(type = "EC35", operator = "Private")))
        assertTrue(Preset.GLIDERS_BALLOONS.matches(aircraft(type = null, category = "B2")))
        assertTrue(Interesting.isInteresting(aircraft(type = "B52")))
        assertFalse(Interesting.isInteresting(aircraft(type = "A320")))
    }

    @Test
    fun typeShapes() {
        assertEquals(AircraftShape.QUAD_JET, TypeShapes.shapeFor(aircraft(type = "B744")))
        assertEquals(AircraftShape.WIDEBODY, TypeShapes.shapeFor(aircraft(type = "B789")))
        assertEquals(AircraftShape.NARROWBODY, TypeShapes.shapeFor(aircraft(type = "A20N")))
        assertEquals(AircraftShape.REAR_JET, TypeShapes.shapeFor(aircraft(type = "CRJ9")))
        assertEquals(AircraftShape.TURBOPROP, TypeShapes.shapeFor(aircraft(type = "AT76")))
        assertEquals(AircraftShape.HELICOPTER, TypeShapes.shapeFor(aircraft(type = "XXXX", category = "A7")))
        assertEquals(AircraftShape.FIGHTER, TypeShapes.shapeFor(aircraft(type = "F35")))
        assertEquals(AircraftShape.UNKNOWN, TypeShapes.shapeFor(aircraft(type = null)))
    }

    @Test
    fun altitudeColors() {
        assertEquals(AltitudeColors.GROUND, AltitudeColors.colorFor(null, true))
        assertEquals(AltitudeColors.STOPS.first().second, AltitudeColors.colorFor(0, false))
        assertEquals(AltitudeColors.STOPS[3].second, AltitudeColors.colorFor(10_000, false))
        assertNotEquals(AltitudeColors.colorFor(5_000, false), AltitudeColors.colorFor(35_000, false))
        assertEquals("#FF5A36", AltitudeColors.toHex(AltitudeColors.colorFor(-100, false)))
        assertEquals(AltitudeColors.bucket(1_000, false), AltitudeColors.bucket(1_400, false))
        assertNotEquals(AltitudeColors.bucket(1_000, false), AltitudeColors.bucket(20_000, false))
    }

    @Test
    fun holdingDetection() {
        // Orbiting: track increases 30° every 20 s for 10 minutes.
        val circling = (0 until 30).map { i -> TrackPoint(i * 20_000L, 51.0, 0.0, 5_000, false, 200.0, (i * 30.0) % 360) }
        assertTrue(HoldingDetector.isCircling(circling))
        val straight = (0 until 30).map { i -> TrackPoint(i * 20_000L, 51.0, 0.0, 5_000, false, 200.0, 90.0 + (i % 2)) }
        assertFalse(HoldingDetector.isCircling(straight))
    }

    @Test
    fun trailsAndMerge() {
        val store = TrailStore(maxAgeMs = 60_000)
        store.record(listOf(aircraft(time = 0)), now = 0)
        store.record(listOf(aircraft(time = 0)), now = 1_000) // duplicate report ignored
        store.record(listOf(aircraft(time = 5_000, lat = 51.1)), now = 5_000)
        assertEquals(2, store.trail("abc123").size)
        store.record(emptyList(), now = 100_000)
        assertTrue(store.trail("abc123").isEmpty())

        val history = listOf(TrackPoint(1, 0.0, 0.0, 1, false, 1.0, 1.0), TrackPoint(5, 0.0, 0.0, 1, false, 1.0, 1.0))
        val live = listOf(TrackPoint(4, 0.0, 0.0, 1, false, 1.0, 1.0), TrackPoint(9, 0.0, 0.0, 1, false, 1.0, 1.0))
        assertEquals(listOf(1L, 5L, 9L), mergeTracks(history, live).map { it.timeMillis })
    }

    @Test
    fun parsesTar1090Trace() {
        val text = """
            {"icao":"0201d1","timestamp": 1000.5,
             "trace":[
               [0.00,46.31,-2.49,19875,390.6,38.7,0,-2944,null,"adsb_icao",20800,-2976,314,-0.2],
               [4.0,46.32,-2.48,"ground",12.0,null,0,null,{"type":"adsb_icao"},"adsb_icao",null,null,null,null],
               [8.5,46.33,-2.47,null,null,null,0,null,null,"mlat"]
             ]}
        """.trimIndent()
        val points = TraceRepository.parseTrace(Json { ignoreUnknownKeys = true }, text)
        assertEquals(3, points.size)
        assertEquals(1_000_500L, points[0].timeMillis)
        assertEquals(19_875, points[0].altitudeFt)
        assertEquals(-2944, points[0].verticalRateFpm)
        assertTrue(points[1].onGround)
        assertEquals(null, points[1].trackDeg)
        assertEquals(1_009_000L, points[2].timeMillis)
    }

    @Test
    fun routePlausibility() {
        val dub = RouteAirport(icao = "EIDW", lat = 53.42, lon = -6.27)
        val lgw = RouteAirport(icao = "EGKK", lat = 51.15, lon = -0.18)
        assertTrue(RouteRepository.plausible(listOf(dub, lgw), 52.3, -3.0))
        assertFalse(RouteRepository.plausible(listOf(dub, lgw), 40.6, -73.8)) // over New York
    }

    @Test
    fun unitFormatting() {
        val metric = Format(UnitSettings(AltitudeUnit.METERS, SpeedUnit.KMH, VerticalSpeedUnit.METERS_PER_SECOND, DistanceUnit.KILOMETERS))
        assertEquals("10,668 m", metric.altitude(35_000))
        assertEquals("741 km/h", metric.speed(400.0))
        assertEquals("↑ 5.1 m/s", metric.verticalRate(1_000))
        assertEquals("19 km", metric.distance(10.0))
        assertEquals("9.3 km", metric.distance(5.0))
        assertEquals(10.0, metric.toNauticalMiles(18.52), 1e-9)
        val imperial = Format()
        assertEquals("35,000 ft", imperial.altitude(35_000))
        assertEquals("FL350", imperial.altitudeShort(aircraft(alt = 35_000)))
        assertEquals("GND", imperial.altitudeShort(aircraft(onGround = true, alt = null)))
        assertEquals("↓ 1,500 fpm", imperial.verticalRate(-1_500))
        assertEquals("Level", imperial.verticalRate(10))
        assertEquals("460 mph", Format(UnitSettings(speed = SpeedUnit.MPH)).speed(400.0))
    }

    @Test
    fun geoHelpers() {
        val gc = Geo.greatCircle(51.47, -0.46, 40.64, -73.78, segments = 32)
        assertEquals(33, gc.size)
        assertEquals(51.47, gc.first().first, 1e-6)
        assertEquals(-73.78, gc.last().second, 1e-6)
        // A transatlantic great circle bulges north of both endpoints.
        assertTrue(gc.maxOf { it.first } > 52.0)
        val ring = Geo.circle(0.0, 0.0, 10.0)
        assertEquals(ring.first().first, ring.last().first, 1e-9)
        ring.forEach { assertEquals(10.0, Geo.distanceNm(0.0, 0.0, it.first, it.second), 1e-6) }
        assertEquals(90.0, Geo.bearing(0.0, 0.0, 0.0, 1.0), 1e-6)
    }
}
