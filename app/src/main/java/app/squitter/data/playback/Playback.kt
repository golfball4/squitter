package app.squitter.data.playback

import android.content.Context
import app.squitter.data.getStream
import app.squitter.domain.Aircraft
import app.squitter.domain.PositionSource
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * One 30-minute block of worldwide history: every aircraft's position every ~10 seconds.
 * Stored column-wise to keep ~1M rows compact.
 */
class HistoryChunk(
    val startMillis: Long,
    val frameTimes: LongArray,
    /** Row index where each frame starts; frame i covers [frameStart[i], frameStart[i+1]). */
    val frameStart: IntArray,
    val hex: IntArray,
    val lat: IntArray,
    val lon: IntArray,
    /** Altitude / 25 ft; [GROUND] means on ground, [UNKNOWN_ALT] no altitude. */
    val alt: ShortArray,
    /** Ground speed × 10 kt. */
    val gs: ShortArray,
    val flags: ByteArray,
    /** hex → (callsign, squawk) from the info records in this chunk. */
    val info: Map<Int, Pair<String?, String?>>,
) {
    val endMillis: Long get() = if (frameTimes.isEmpty()) startMillis else frameTimes.last()
    val frameCount: Int get() = frameTimes.size

    fun frameEnd(i: Int): Int = if (i + 1 < frameStart.size) frameStart[i + 1] else hex.size

    /** Index of the last frame at or before [t]. */
    fun frameAt(t: Long): Int {
        var lo = 0
        var hi = frameTimes.size - 1
        if (hi < 0 || t <= frameTimes[0]) return 0
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (frameTimes[mid] <= t) lo = mid else hi = mid - 1
        }
        return lo
    }

    private var indexedFrame = -1
    private var frameIndex: Map<Int, Int> = emptyMap()

    /** hex → row for one frame, memoised because playback asks for the same frame many times. */
    private fun indexOf(frame: Int): Map<Int, Int> {
        if (frame != indexedFrame) {
            val m = HashMap<Int, Int>(frameEnd(frame) - frameStart[frame] + 16)
            for (row in frameStart[frame] until frameEnd(frame)) m[hex[row]] = row
            frameIndex = m
            indexedFrame = frame
        }
        return frameIndex
    }

    /**
     * Aircraft at time [t] inside the bounds, interpolated between the surrounding frames
     * and with track derived from the movement between them.
     */
    fun snapshot(t: Long, south: Double, west: Double, north: Double, east: Double): List<Aircraft> {
        if (frameTimes.isEmpty()) return emptyList()
        val f0 = frameAt(t)
        val f1 = (f0 + 1).coerceAtMost(frameTimes.size - 1)
        val next = indexOf(f1)
        val span = (frameTimes[f1] - frameTimes[f0]).coerceAtLeast(1)
        val k = ((t - frameTimes[f0]).toDouble() / span).coerceIn(0.0, 1.0)
        val s = (south * 1e6).toInt()
        val n = (north * 1e6).toInt()
        val w = (west * 1e6).toInt()
        val e = (east * 1e6).toInt()
        val wraps = west > east
        val out = ArrayList<Aircraft>()
        for (row in frameStart[f0] until frameEnd(f0)) {
            val la = lat[row]
            val lo = lon[row]
            if (la < s || la > n) continue
            if (if (wraps) lo < w && lo > e else lo < w || lo > e) continue
            val h = hex[row]
            val nextRow = next[h]
            var latD = la / 1e6
            var lonD = lo / 1e6
            var track: Double? = null
            if (nextRow != null && f1 != f0) {
                val la2 = lat[nextRow] / 1e6
                val lo2 = lon[nextRow] / 1e6
                if (la2 != latD || lo2 != lonD) track = bearing(latD, lonD, la2, lo2)
                latD += (la2 - latD) * k
                lonD += (lo2 - lonD) * k
            }
            out += toAircraft(h, row, latD, lonD, track, t)
        }
        return out
    }

    private fun toAircraft(h: Int, row: Int, latD: Double, lonD: Double, track: Double?, t: Long): Aircraft {
        val ground = alt[row] == GROUND
        val (callsign, squawk) = info[h] ?: (null to null)
        val f = flags[row].toInt()
        val hexStr = String.format(Locale.ROOT, "%06x", h and 0xFFFFFF).let { if (f and FLAG_NON_ICAO != 0) "~$it" else it }
        return Aircraft(
            hex = hexStr,
            callsign = callsign,
            registration = null,
            typeCode = null,
            typeDescription = null,
            operator = null,
            lat = latD,
            lon = lonD,
            altitudeFt = if (ground || alt[row] == UNKNOWN_ALT) null else alt[row] * 25,
            onGround = ground,
            groundSpeedKt = gs[row] / 10.0,
            trackDeg = track,
            verticalRateFpm = null,
            squawk = squawk,
            emergencyStatus = null,
            category = null,
            source = when (f shr 1) {
                5 -> PositionSource.MLAT
                2 -> PositionSource.ADSR
                3, 4 -> PositionSource.TISB
                else -> PositionSource.ADSB
            },
            isMilitary = false,
            isInteresting = false,
            isPia = false,
            isLadd = false,
            positionTimeMillis = t,
        )
    }

    private fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lon2 - lon1)
        val y = Math.sin(dl) * Math.cos(p2)
        val x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl)
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360
    }

    companion object {
        const val GROUND: Short = -123
        const val UNKNOWN_ALT: Short = -124
        const val FLAG_NON_ICAO = 1
        private const val MARKER = 0x0e7f7c9d

        /**
         * Parses readsb's heatmap format (as used by tar1090 replay): a header of slice
         * offsets, then 16-byte little-endian records. A record whose hex is [MARKER] starts a
         * new 10 s slice and carries its timestamp; records with bit 30 of the latitude set
         * carry squawk and callsign; all others are positions.
         */
        fun parse(input: InputStream): HistoryChunk {
            val bytes = DataInputStream(input).readBytes()
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val n = bytes.size / 16
            val hex = IntArray(n)
            val lat = IntArray(n)
            val lon = IntArray(n)
            val alt = ShortArray(n)
            val gs = ShortArray(n)
            val flags = ByteArray(n)
            val frameTimes = ArrayList<Long>(200)
            val frameStart = ArrayList<Int>(200)
            val info = HashMap<Int, Pair<String?, String?>>()
            var rows = 0
            var i = 0
            // Skip the slice index (records whose remaining fields are all zero) before the first marker.
            while (i < n && buf.getInt(i * 16) != MARKER) i++
            val cs = ByteArray(8)
            while (i < n) {
                val o = i * 16
                val h = buf.getInt(o)
                val la = buf.getInt(o + 4)
                val lo = buf.getInt(o + 8)
                if (h == MARKER) {
                    frameTimes += (la.toLong() shl 32) or (lo.toLong() and 0xFFFFFFFFL)
                    frameStart += rows
                } else if (frameTimes.isNotEmpty()) {
                    if (la and (1 shl 30) != 0) {
                        val squawk = (la and 0xFFFF).takeIf { it != 0 }?.let { String.format(Locale.ROOT, "%04d", it) }
                        buf.position(o + 8)
                        buf.get(cs)
                        val callsign = String(cs, Charsets.US_ASCII).trim { it <= ' ' }.takeIf { it.isNotEmpty() }
                        info[h and 0xFFFFFF] = callsign to squawk
                    } else {
                        hex[rows] = h and 0xFFFFFF
                        lat[rows] = la
                        lon[rows] = lo
                        alt[rows] = buf.getShort(o + 12)
                        gs[rows] = buf.getShort(o + 14)
                        val nonIcao = if (h and (1 shl 24) != 0) FLAG_NON_ICAO else 0
                        flags[rows] = (nonIcao or (((h ushr 27) and 0x1F) shl 1)).toByte()
                        rows++
                    }
                }
                i++
            }
            return HistoryChunk(
                startMillis = frameTimes.firstOrNull() ?: 0L,
                frameTimes = frameTimes.toLongArray(),
                frameStart = frameStart.toIntArray(),
                hex = hex.copyOf(rows),
                lat = lat.copyOf(rows),
                lon = lon.copyOf(rows),
                alt = alt.copyOf(rows),
                gs = gs.copyOf(rows),
                flags = flags.copyOf(rows),
                info = info,
            )
        }
    }
}

/**
 * Downloads adsb.lol's global history ("globe_history" heatmap files, ~15-30 MB each per
 * 30 minutes) and keeps the two most recent chunks on disk.
 */
class PlaybackRepository(context: Context, private val client: OkHttpClient) {
    private val dir = File(context.cacheDir, "history").apply { mkdirs() }

    /** Start of the 30-minute block containing [t]. */
    fun chunkStart(t: Long): Long = t - Math.floorMod(t, CHUNK_MS)

    suspend fun load(t: Long): HistoryChunk? = withContext(Dispatchers.IO) {
        val start = chunkStart(t)
        val utc = Instant.ofEpochMilli(start).atOffset(ZoneOffset.UTC)
        val index = utc.hour * 2 + utc.minute / 30
        val name = String.format(Locale.ROOT, "%04d/%02d/%02d/heatmap/%02d.bin.ttf", utc.year, utc.monthValue, utc.dayOfMonth, index)
        val file = File(dir, name.replace('/', '_'))
        if (!file.exists()) {
            val tmp = File(dir, file.name + ".part")
            client.getStream("https://adsb.lol/globe_history/$name") { input -> tmp.outputStream().use { input.copyTo(it) } }
                ?: return@withContext null
            tmp.renameTo(file)
            dir.listFiles()?.filter { it.name.endsWith(".ttf") }?.sortedByDescending { it.lastModified() }
                ?.drop(2)?.forEach { it.delete() }
        }
        file.inputStream().buffered().use { raw ->
            raw.mark(2)
            val gz = raw.read() == 0x1f && raw.read() == 0x8b
            raw.reset()
            HistoryChunk.parse(if (gz) GZIPInputStream(raw, 1 shl 16) else raw)
        }
    }

    companion object {
        const val CHUNK_MS = 30 * 60_000L
        /** Approximate download size of one chunk, for the UI. */
        const val CHUNK_MB = 20
    }
}

