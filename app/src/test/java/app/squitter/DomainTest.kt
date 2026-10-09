package app.squitter

import app.squitter.data.model.ReadsbResponse
import app.squitter.data.source.toDomain
import app.squitter.domain.Aircraft
import app.squitter.domain.Emergency
import app.squitter.domain.Geo
import app.squitter.domain.PositionSource
import app.squitter.domain.predictedPosition
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainTest {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

    @Test
    fun parsesReadsbV2Payload() {
        val body = """
            {"ac":[
              {"hex":"ae1234","type":"mlat","flight":"RCH123  ","r":"05-5140","t":"C17",
               "alt_baro":"ground","gs":12.5,"track":271.2,"squawk":"7700","dbFlags":9,
               "lat":51.5,"lon":-0.1,"seen_pos":2.0,"mlat":["lat","lon"],"tisb":[],
               "lastPosition":{"lat":1,"lon":2}},
              {"hex":"406abc","alt_baro":35000,"baro_rate":-640,"lat":52.0,"lon":0.0,"emergency":"none"},
              {"hex":"~2a0001","type":"tisb_trackfile"}
            ],"now":1791561014002,"total":3}
        """.trimIndent()
        val response = json.decodeFromString(ReadsbResponse.serializer(), body)
        val aircraft = response.all.mapNotNull { it.toDomain(receivedAtMillis = 10_000) }

        assertEquals(2, aircraft.size) // the TIS-B track without a position is dropped
        val mil = aircraft[0]
        assertEquals("RCH123", mil.callsign)
        assertTrue(mil.onGround)
        assertNull(mil.altitudeFt)
        assertTrue(mil.isMilitary)
        assertTrue(mil.isLadd)
        assertFalse(mil.isPia)
        assertEquals(PositionSource.MLAT, mil.source)
        assertEquals(8_000, mil.positionTimeMillis)
        assertEquals(Emergency.GENERAL, mil.emergency)

        val civ = aircraft[1]
        assertEquals(35_000, civ.altitudeFt)
        assertEquals(-640, civ.verticalRateFpm)
        assertNull(civ.emergency)
    }

    @Test
    fun adsbFiV2UsesAircraftKey() {
        val response = json.decodeFromString(ReadsbResponse.serializer(), """{"aircraft":[{"hex":"abc123"}]}""")
        assertEquals(1, response.all.size)
    }

    @Test
    fun emergencySquawks() {
        assertEquals(Emergency.HIJACK, Emergency.of("7500", null))
        assertEquals(Emergency.RADIO_FAILURE, Emergency.of("7600", "none"))
        assertEquals(Emergency.GENERAL, Emergency.of("7700", null))
        assertEquals(Emergency.OTHER, Emergency.of("1200", "minfuel"))
        assertNull(Emergency.of("1200", "none"))
    }

    @Test
    fun deadReckoningMovesAlongTrack() {
        val ac = aircraft(lat = 0.0, lon = 0.0, gs = 360.0, track = 90.0, time = 0)
        val (lat, lon) = ac.predictedPosition(nowMillis = 10_000) // 1 nm east
        assertEquals(0.0, lat, 1e-6)
        assertEquals(1.0, Geo.distanceNm(0.0, 0.0, lat, lon), 1e-3)
        assertTrue(lon > 0)
        // Capped extrapolation.
        val (_, far) = ac.predictedPosition(nowMillis = 3_600_000, maxExtrapolationMs = 10_000)
        assertEquals(lon, far, 1e-9)
    }

    @Test
    fun angleDeltaTakesShortestWay() {
        assertEquals(20.0, Geo.angleDelta(350.0, 10.0), 1e-9)
        assertEquals(-20.0, Geo.angleDelta(10.0, 350.0), 1e-9)
    }

    private fun aircraft(lat: Double, lon: Double, gs: Double, track: Double, time: Long) = Aircraft(
        hex = "abc123", callsign = null, registration = null, typeCode = null, typeDescription = null,
        operator = null, lat = lat, lon = lon, altitudeFt = 1000, onGround = false, groundSpeedKt = gs,
        trackDeg = track, verticalRateFpm = 0, squawk = null, emergencyStatus = null, category = null,
        source = PositionSource.ADSB, isMilitary = false, isInteresting = false, isPia = false,
        isLadd = false, positionTimeMillis = time,
    )
}
