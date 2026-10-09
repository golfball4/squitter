package app.squitter.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import app.squitter.domain.Aircraft

/**
 * Aircraft silhouettes drawn in code, pointing north. They are registered as SDF images so
 * a single bitmap can be tinted per aircraft with `icon-color` and outlined with a halo.
 */
object AircraftIcons {
    const val JET = "ac-jet"
    const val HEAVY = "ac-heavy"
    const val PROP = "ac-prop"
    const val HELI = "ac-heli"
    const val GROUND = "ac-ground"
    const val UNKNOWN = "ac-unknown"

    /** Icon size in dp before `icon-size` scaling. */
    private const val SIZE_DP = 30

    fun iconFor(aircraft: Aircraft): String = when (aircraft.category) {
        "A1", "B1", "B4" -> PROP
        "A2", "A3" -> JET
        "A4", "A5" -> HEAVY
        "A7" -> HELI
        "C1", "C2", "C3" -> GROUND
        else -> if (aircraft.typeCode != null) JET else UNKNOWN
    }

    fun bitmaps(density: Float): Map<String, Bitmap> {
        val px = (SIZE_DP * density).toInt()
        return mapOf(
            JET to draw(px) { jet(it, wingSpan = 0.92f, body = 0.11f) },
            HEAVY to draw(px) { jet(it, wingSpan = 1.0f, body = 0.14f) },
            PROP to draw(px) { prop(it) },
            HELI to draw(px) { heli(it) },
            GROUND to draw(px) { ground(it) },
            UNKNOWN to draw(px) { unknown(it) },
        )
    }

    private fun draw(px: Int, block: Canvas.(Float) -> Unit): Bitmap {
        val bmp = createBitmap(px, px)
        Canvas(bmp).apply {
            // Leave margin for the SDF halo.
            val inset = px * 0.08f
            translate(inset, inset)
            block(px - 2 * inset)
        }
        return bmp
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; style = Paint.Style.FILL }

    /** Swept-wing jet; [s] is the drawable size, proportions are fractions of it. */
    private fun Canvas.jet(s: Float, wingSpan: Float, body: Float) {
        val cx = s / 2
        val half = s * body / 2
        val p = Path().apply {
            moveTo(cx, 0f)
            cubicTo(cx + half, s * 0.04f, cx + half, s * 0.12f, cx + half, s * 0.2f)
            lineTo(cx + half, s * 0.36f)
            lineTo(cx + s * wingSpan / 2, s * 0.58f)
            lineTo(cx + s * wingSpan / 2, s * 0.66f)
            lineTo(cx + half, s * 0.55f)
            lineTo(cx + half * 0.8f, s * 0.8f)
            lineTo(cx + s * 0.2f, s * 0.92f)
            lineTo(cx + s * 0.2f, s * 0.98f)
            lineTo(cx, s * 0.94f)
            lineTo(cx - s * 0.2f, s * 0.98f)
            lineTo(cx - s * 0.2f, s * 0.92f)
            lineTo(cx - half * 0.8f, s * 0.8f)
            lineTo(cx - half, s * 0.55f)
            lineTo(cx - s * wingSpan / 2, s * 0.66f)
            lineTo(cx - s * wingSpan / 2, s * 0.58f)
            lineTo(cx - half, s * 0.36f)
            lineTo(cx - half, s * 0.2f)
            cubicTo(cx - half, s * 0.12f, cx - half, s * 0.04f, cx, 0f)
            close()
        }
        drawPath(p, fill)
    }

    /** Straight-wing light aircraft. */
    private fun Canvas.prop(s: Float) {
        val cx = s / 2
        drawRoundRect(RectF(cx - s * 0.06f, s * 0.08f, cx + s * 0.06f, s * 0.9f), s * 0.06f, s * 0.06f, fill)
        drawRoundRect(RectF(s * 0.04f, s * 0.3f, s * 0.96f, s * 0.42f), s * 0.04f, s * 0.04f, fill)
        drawRoundRect(RectF(cx - s * 0.2f, s * 0.8f, cx + s * 0.2f, s * 0.88f), s * 0.03f, s * 0.03f, fill)
        drawRect(RectF(cx - s * 0.16f, s * 0.04f, cx + s * 0.16f, s * 0.07f), fill)
    }

    private fun Canvas.heli(s: Float) {
        val cx = s / 2
        drawOval(RectF(cx - s * 0.16f, s * 0.18f, cx + s * 0.16f, s * 0.58f), fill)
        drawRect(RectF(cx - s * 0.035f, s * 0.5f, cx + s * 0.035f, s * 0.92f), fill)
        drawRect(RectF(cx - s * 0.12f, s * 0.86f, cx + s * 0.12f, s * 0.92f), fill)
        val rotor = Paint(fill).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.05f; strokeCap = Paint.Cap.ROUND }
        drawLine(s * 0.1f, s * 0.08f, s * 0.9f, s * 0.68f, rotor)
        drawLine(s * 0.9f, s * 0.08f, s * 0.1f, s * 0.68f, rotor)
    }

    private fun Canvas.ground(s: Float) {
        drawRoundRect(RectF(s * 0.3f, s * 0.2f, s * 0.7f, s * 0.8f), s * 0.08f, s * 0.08f, fill)
    }

    private fun Canvas.unknown(s: Float) {
        val cx = s / 2
        val p = Path().apply {
            moveTo(cx, s * 0.05f)
            lineTo(s * 0.82f, s * 0.92f)
            lineTo(cx, s * 0.72f)
            lineTo(s * 0.18f, s * 0.92f)
            close()
        }
        drawPath(p, fill)
    }
}
