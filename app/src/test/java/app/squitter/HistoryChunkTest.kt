package app.squitter

import app.squitter.data.playback.HistoryChunk
import app.squitter.domain.PositionSource
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryChunkTest {
    private val marker = 0x0e7f7c9d

    private fun record(buf: ByteBuffer, hex: Int, lat: Int, lon: Int, alt: Short, gs: Short) {
        buf.putInt(hex); buf.putInt(lat); buf.putInt(lon); buf.putShort(alt); buf.putShort(gs)
    }

    private fun build(): ByteArray {
        val buf = ByteBuffer.allocate(16 * 12).order(ByteOrder.LITTLE_ENDIAN)
        // Header: two slice offsets.
        record(buf, 2, 0, 0, 0, 0)
        record(buf, 7, 0, 0, 0, 0)
        val t0 = 1_791_453_600_000L
        // Slice 1
        record(buf, marker, (t0 ushr 32).toInt(), t0.toInt(), 10_000, 0)
        record(buf, 0x4ca123, 51_000_000, 0, 1_400, 4_500) // 35,000 ft, 450 kt
        record(buf, 0x4ca124 or (5 shl 27), 52_000_000, 1_000_000, -123, 120) // mlat, on ground
        // Info record: squawk 7700, callsign "TEST123 "
        buf.putInt(0x4ca123); buf.putInt((1 shl 30) or 7700); buf.put("TEST123 ".toByteArray(Charsets.US_ASCII))
        record(buf, 0x400001 or (1 shl 24), 10_000_000, 10_000_000, 400, 1_000) // non-ICAO, outside bounds below
        // Slice 2, 10 s later: first aircraft moved east.
        val t1 = t0 + 10_000
        record(buf, marker, (t1 ushr 32).toInt(), t1.toInt(), 10_000, 0)
        record(buf, 0x4ca123, 51_000_000, 100_000, 1_400, 4_500)
        return buf.array().copyOf(buf.position())
    }

    @Test
    fun parsesFramesPositionsAndInfo() {
        val chunk = HistoryChunk.parse(ByteArrayInputStream(build()))
        assertEquals(2, chunk.frameCount)
        assertEquals(1_791_453_600_000L, chunk.startMillis)
        assertEquals(chunk.startMillis + 10_000, chunk.endMillis)

        val mid = chunk.snapshot(chunk.startMillis + 5_000, 50.0, -1.0, 53.0, 2.0)
        assertEquals(2, mid.size) // the non-ICAO one is outside the bounds
        val moving = mid.first { it.lat < 51.5 }
        assertEquals(35_000, moving.altitudeFt)
        assertEquals(450.0, moving.groundSpeedKt!!, 1e-9)
        assertEquals(0.05, moving.lon, 1e-6) // halfway between frames
        assertEquals(90.0, moving.trackDeg!!, 0.5)
        assertEquals("TEST123", moving.callsign)
        assertEquals("7700", moving.squawk)

        val parked = mid.first { it.lat > 51.5 }
        assertTrue(parked.onGround)
        assertEquals(PositionSource.MLAT, parked.source)

        val wide = chunk.snapshot(chunk.startMillis, -90.0, -180.0, 90.0, 180.0)
        val nonIcao = wide.first { it.hex.startsWith("~") }
        assertEquals("~400001", nonIcao.hex)
        assertNull(nonIcao.callsign)
    }

    /** Optional check against a real adsb.lol heatmap file (set SQUITTER_HEATMAP to its path). */
    @Test
    fun parsesRealFileWhenAvailable() {
        val path = System.getenv("SQUITTER_HEATMAP") ?: return
        val chunk = File(path).inputStream().buffered().use { HistoryChunk.parse(GZIPInputStream(it)) }
        assertEquals(180, chunk.frameCount)
        val all = chunk.snapshot(chunk.startMillis + 60_000, -90.0, -180.0, 90.0, 180.0)
        assertTrue("expected thousands of aircraft, got ${all.size}", all.size > 2_000)
        assertTrue(all.count { it.callsign != null } > all.size / 2)
        val airborne = all.filter { !it.onGround && it.altitudeFt != null }
        // A handful of garbage altitudes exist in real data; the vast majority must be sane.
        assertTrue(airborne.count { it.altitudeFt!! in -2_000..60_000 } > airborne.size * 0.99)
    }
}
