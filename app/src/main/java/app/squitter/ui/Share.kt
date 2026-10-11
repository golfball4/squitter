package app.squitter.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import app.squitter.domain.Aircraft
import app.squitter.domain.AltitudeColors
import app.squitter.domain.TrackPoint
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Links and share cards for an aircraft. */
object Share {
    fun adsbExchangeUrl(hex: String) = "https://globe.adsbexchange.com/?icao=${hex.removePrefix("~")}"
    fun adsbLolUrl(hex: String) = "https://adsb.lol/?icao=${hex.removePrefix("~")}"
    fun flightAwareUrl(ac: Aircraft) =
        ac.callsign?.let { "https://www.flightaware.com/live/flight/$it" } ?: "https://www.flightaware.com/live/modes/${ac.hex}/redirect"
    fun planespottersUrl(reg: String) = "https://www.planespotters.net/search?q=$reg"
    fun jetPhotosUrl(reg: String) = "https://www.jetphotos.com/registration/$reg"
    fun deepLink(hex: String) = "squitter://aircraft/$hex"

    fun shareLink(context: Context, ac: Aircraft, format: Format) {
        val text = buildString {
            append(Format.title(ac))
            append(" (").append(Format.subtitle(ac)).append(")")
            append(" · ").append(format.altitude(ac))
            ac.groundSpeedKt?.let { append(" · ").append(format.speed(it)) }
            ac.squawk?.let { append(" · squawk ").append(it) }
            if (ac.hasIcaoAddress) {
                append("\n").append(adsbExchangeUrl(ac.hex))
                append("\n").append(adsbLolUrl(ac.hex))
            } else if (ac.isOgn) {
                append("\nvia Open Glider Network")
            }
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, Format.title(ac))
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, "Share aircraft").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Renders a 1080×1350 card (photo, details, track sketch) and opens the share sheet. */
    suspend fun shareCard(
        context: Context,
        ac: Aircraft,
        format: Format,
        photoUrl: String?,
        photographer: String?,
        track: List<TrackPoint>,
        routeText: String?,
    ) {
        val photo = photoUrl?.let { loadBitmap(context, it) }
        val file = withContext(Dispatchers.Default) {
            val bmp = drawCard(ac, format, photo, photographer, track, routeText)
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            File(dir, "squitter-${ac.hex.removePrefix("~")}.png").also { f ->
                f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
            }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, "${Format.title(ac)} ${adsbExchangeUrl(ac.hex)}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share card").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private suspend fun loadBitmap(context: Context, url: String): Bitmap? {
        val request = ImageRequest.Builder(context).data(url).allowHardware(false).build()
        val image = SingletonImageLoader.get(context).execute(request).image
        return (image as? BitmapImage)?.bitmap
    }

    private fun drawCard(
        ac: Aircraft,
        format: Format,
        photo: Bitmap?,
        photographer: String?,
        track: List<TrackPoint>,
        routeText: String?,
    ): Bitmap {
        val w = 1080
        val h = 1350
        val bmp = createBitmap(w, h)
        val c = Canvas(bmp)
        c.drawColor(0xFF0E1116.toInt())
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val muted = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9AA3AF.toInt() }
        val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFC94A.toInt() }

        var y = 0f
        if (photo != null) {
            val ph = 600f
            val scale = maxOf(w / photo.width.toFloat(), ph / photo.height.toFloat())
            val sw = w / scale
            val sh = ph / scale
            val src = android.graphics.Rect(
                ((photo.width - sw) / 2).toInt(), ((photo.height - sh) / 2).toInt(),
                ((photo.width + sw) / 2).toInt(), ((photo.height + sh) / 2).toInt(),
            )
            c.drawBitmap(photo, src, RectF(0f, 0f, w.toFloat(), ph), Paint(Paint.FILTER_BITMAP_FLAG))
            photographer?.let {
                muted.textSize = 26f
                c.drawText("© $it · Planespotters.net", 40f, ph + 40f, muted)
            }
            y = ph + 60f
        } else {
            y = 80f
        }
        text.textSize = 84f
        text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        y += 90f
        c.drawText(Format.title(ac), 60f, y, text)
        muted.textSize = 38f
        y += 60f
        c.drawText(listOfNotNull(Format.subtitle(ac), ac.typeDescription).joinToString(" · ").take(48), 60f, y, muted)
        routeText?.let {
            accent.textSize = 44f
            y += 70f
            c.drawText(it.take(40), 60f, y, accent)
        }

        // Stats row
        y += 100f
        val stats = listOf(
            "ALTITUDE" to format.altitude(ac),
            "SPEED" to format.speed(ac.groundSpeedKt),
            "SQUAWK" to (ac.squawk ?: "—"),
        )
        stats.forEachIndexed { i, (k, v) ->
            val x = 60f + i * 330f
            muted.textSize = 26f
            c.drawText(k, x, y, muted)
            text.textSize = 46f
            c.drawText(v, x, y + 56f, text)
        }

        // Track sketch in the remaining space
        val top = y + 110f
        val box = RectF(60f, top, w - 60f, h - 120f)
        if (track.size >= 2 && box.height() > 120) drawTrack(c, box, track)

        muted.textSize = 28f
        c.drawText("Squitter · ${adsbExchangeUrl(ac.hex)}", 60f, h - 50f, muted)
        return bmp
    }

    private fun drawTrack(c: Canvas, box: RectF, track: List<TrackPoint>) {
        val minLat = track.minOf { it.lat }; val maxLat = track.maxOf { it.lat }
        val minLon = track.minOf { it.lon }; val maxLon = track.maxOf { it.lon }
        val latR = (maxLat - minLat).coerceAtLeast(1e-4)
        val lonR = (maxLon - minLon).coerceAtLeast(1e-4) * kotlin.math.cos(Math.toRadians((minLat + maxLat) / 2))
        val scale = minOf(box.width() / lonR, box.height() / latR).toFloat()
        val cx = box.centerX(); val cy = box.centerY()
        val midLat = (minLat + maxLat) / 2; val midLon = (minLon + maxLon) / 2
        val cosLat = kotlin.math.cos(Math.toRadians(midLat))
        fun px(p: TrackPoint) = cx + ((p.lon - midLon) * cosLat * scale).toFloat()
        fun py(p: TrackPoint) = cy - ((p.lat - midLat) * scale).toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 7f; strokeCap = Paint.Cap.ROUND }
        for (i in 1 until track.size) {
            val a = track[i - 1]; val b = track[i]
            paint.color = AltitudeColors.colorFor(b.altitudeFt, b.onGround)
            c.drawLine(px(a), py(a), px(b), py(b), paint)
        }
        val end = track.last()
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        c.drawCircle(px(end), py(end), 14f, dot)
    }
}
