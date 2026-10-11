package app.squitter

import app.squitter.data.ogn.DdbEntry
import app.squitter.data.ogn.DeviceDatabase
import app.squitter.data.ogn.OgnAddressType
import app.squitter.data.ogn.OgnAircraftType
import app.squitter.data.ogn.OgnAprsParser
import app.squitter.data.ogn.OgnArea
import app.squitter.data.ogn.OgnDdbRepository
import app.squitter.data.ogn.OgnMapper
import app.squitter.domain.AircraftShape
import app.squitter.domain.PositionSource
import app.squitter.domain.TypeShapes
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OgnTest {
    private val now = ZonedDateTime.of(2026, 7, 14, 16, 9, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    private val towPlane =
        "FLRDDA5BA>OGFLR,qAS,LFMX:/160829h4415.41N/00600.03E'342/049/A=005524 !W52! id0ADDA5BA -454fpm -1.1rot 8.8dB 0e +51.2kHz gps4x5"
    private val glider =
        "FLRDD1234>OGFLR,qAS,Letzi:/160848h4729.33N/00739.01E'123/045/A=004321 !W38! id06DD1234 +198fpm +0.3rot 12.5dB"

    @Test
    fun parsesFlarmBeacon() {
        val b = OgnAprsParser.parse(towPlane, now)!!
        assertEquals("OGFLR", b.protocol)
        assertEquals(44 + (15.41 + 0.005) / 60, b.lat, 1e-9)
        assertEquals(6 + (0.03 + 0.002) / 60, b.lon, 1e-9)
        assertEquals(342.0, b.trackDeg!!, 1e-9)
        assertEquals(49.0, b.groundSpeedKt!!, 1e-9)
        assertEquals(5_524, b.altitudeFt)
        assertEquals("DDA5BA", b.address)
        assertEquals(OgnAddressType.FLARM, b.addressType)
        assertEquals(OgnAircraftType.TOW_PLANE, b.aircraftType)
        assertFalse(b.noTrack)
        assertFalse(b.stealth)
        assertEquals(-454, b.climbFpm)
        assertEquals(-1.1, b.turnRate!!, 1e-9)
        assertEquals(ZonedDateTime.of(2026, 7, 14, 16, 8, 29, 0, ZoneOffset.UTC).toInstant().toEpochMilli(), b.timeMillis)

        assertEquals(OgnAircraftType.GLIDER, OgnAprsParser.parse(glider, now)!!.aircraftType)
    }

    @Test
    fun southWestAndUnknownCourse() {
        val b = OgnAprsParser.parse("OGN123456>OGNTRK,qAS,X:/160000h3352.50S/15112.75W'000/000/A=000150 id07123456", now)!!
        assertEquals(-(33 + 52.50 / 60), b.lat, 1e-9)
        assertEquals(-(151 + 12.75 / 60), b.lon, 1e-9)
        assertNull(b.trackDeg)
        assertEquals(OgnAddressType.OGN, b.addressType)
        assertEquals(OgnAircraftType.GLIDER, b.aircraftType)
    }

    @Test
    fun beaconJustBeforeMidnightBelongsToYesterday() {
        val justAfterMidnight = ZonedDateTime.of(2026, 7, 15, 0, 0, 5, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val b = OgnAprsParser.parse(glider.replace("160848h", "235958h"), justAfterMidnight)!!
        assertEquals(justAfterMidnight - 7_000, b.timeMillis)
    }

    @Test
    fun ignoresNonAircraftLines() {
        assertNull(OgnAprsParser.parse("# aprsc 2.1.14-g5e3fe1b 14 Jul 2026 16:09:00 GMT GLIDERN1 37.187.40.234:14580", now))
        assertNull(OgnAprsParser.parse("LFMX>OGNSDR,TCPIP*,qAC,GLIDERN2:/160859h4415.31NI00600.25E&/A=001879", now))
        assertNull(OgnAprsParser.parse("ICA4B0E3A>OGADSB,qAS,X:/160829h4711.75N/00802.59E^327/149/A=006498 id254B0E3A", now))
        assertNull(OgnAprsParser.parse("garbage", now))
    }

    private fun ddb(vararg entries: DdbEntry): DeviceDatabase {
        val index = OgnDdbRepository.buildIndex(entries.toList())
        return DeviceDatabase { address, type -> OgnDdbRepository.lookup(index, address, type) }
    }

    @Test
    fun honoursNoTrackStealthAndDdbTracking() {
        val mapper = OgnMapper("secret")
        val open = ddb(DdbEntry("F", "DD1234", "ASK 21", "D-1234", "XY"))
        assertNotNull(mapper.toAircraft(OgnAprsParser.parse(glider, now)!!, open))

        val noTrack = OgnAprsParser.parse(glider.replace("id06DD1234", "id46DD1234"), now)!!
        assertTrue(noTrack.noTrack)
        assertNull(mapper.toAircraft(noTrack, open))

        val stealth = OgnAprsParser.parse(glider.replace("id06DD1234", "id86DD1234"), now)!!
        assertTrue(stealth.stealth)
        assertNull(mapper.toAircraft(stealth, open))

        val optedOut = ddb(DdbEntry("F", "DD1234", "ASK 21", "D-1234", "XY", tracked = "N"))
        assertNull(mapper.toAircraft(OgnAprsParser.parse(glider, now)!!, optedOut))
    }

    @Test
    fun identifiedDevicesShowRegistrationAndCompetitionNumber() {
        val ac = OgnMapper("secret").toAircraft(OgnAprsParser.parse(glider, now)!!, ddb(DdbEntry("F", "DD1234", "ASK 21", "D-1234", "XY")))!!
        assertEquals("ogn-dd1234", ac.hex)
        assertEquals("XY", ac.callsign)
        assertEquals("D-1234", ac.registration)
        assertEquals("ASK 21", ac.typeDescription)
        assertEquals("GLID", ac.typeCode)
        assertEquals("B1", ac.category)
        assertEquals(PositionSource.FLARM, ac.source)
        assertTrue(ac.isOgn)
        assertFalse(ac.hasIcaoAddress)
        assertEquals(198, ac.verticalRateFpm)
        assertNotNull(ac.rawText)
        assertEquals(AircraftShape.GLIDER, TypeShapes.shapeFor(ac))
    }

    @Test
    fun icaoAddressedDevicesUseTheirHexSoAdsbWinsDuplicates() {
        val line = "ICA4B0E3A>OGFLR,qAS,X:/160829h4711.75N/00802.59E'327/149/A=006498 id054B0E3A +0fpm"
        val ac = OgnMapper().toAircraft(OgnAprsParser.parse(line, now)!!, ddb(DdbEntry("I", "4B0E3A", "DG-808", "HB-2345", "")))!!
        assertEquals("4b0e3a", ac.hex)
        assertTrue(ac.hasIcaoAddress)
        assertEquals("HB-2345", ac.callsign)
    }

    @Test
    fun unidentifiedAndUnregisteredDevicesAreAnonymous() {
        val mapper = OgnMapper("secret")
        val beacon = OgnAprsParser.parse(glider, now)!!
        for (db in listOf(ddb(DdbEntry("F", "DD1234", "ASK 21", "D-1234", "XY", identified = "N")), ddb())) {
            val ac = mapper.toAircraft(beacon, db)!!
            assertNull(ac.registration)
            assertNull(ac.callsign)
            assertNull(ac.rawText)
            assertFalse("real address leaked", ac.hex.contains("dd1234"))
            assertTrue(ac.hex.startsWith("ogn-"))
            assertEquals("Glider", ac.typeDescription)
        }
        val day = LocalDate.of(2026, 7, 14)
        assertEquals(mapper.pseudonym("DD1234", day), mapper.pseudonym("DD1234", day))
        assertNotEquals(mapper.pseudonym("DD1234", day), mapper.pseudonym("DD1234", day.plusDays(1)))
        assertNotEquals(mapper.pseudonym("DD1234", day), OgnMapper("other").pseudonym("DD1234", day))
    }

    @Test
    fun paraglidersAndParkedGliders() {
        val para = OgnAprsParser.parse("FNT11ABCD>OGNFNT,qAS,X:/160829h4600.00N/00800.00E'090/012/A=007000 !W00! id1F11ABCD +300fpm", now)!!
        assertEquals(OgnAircraftType.PARAGLIDER, para.aircraftType)
        val ac = OgnMapper().toAircraft(para, ddb())!!
        assertEquals(PositionSource.FANET, ac.source)
        assertEquals(AircraftShape.PARAGLIDER, TypeShapes.shapeFor(ac))

        val parked = OgnAprsParser.parse(glider.replace("'123/045/", "'000/000/").replace("+198fpm", "+0fpm"), now)!!
        assertTrue(OgnMapper().toAircraft(parked, ddb())!!.onGround)
    }

    @Test
    fun areaFilter() {
        val a = OgnArea(51.5, -0.12, 100)
        assertEquals("r/51.500/-0.120/100", a.filter)
        assertFalse(OgnArea(51.6, -0.12, 100).differsEnoughFrom(a))
        assertTrue(OgnArea(52.0, -0.12, 100).differsEnoughFrom(a))
        assertTrue(OgnArea(51.5, -0.12, 200).differsEnoughFrom(a))
    }
}
