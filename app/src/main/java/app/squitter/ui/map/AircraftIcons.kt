package app.squitter.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import app.squitter.domain.AircraftShape

/**
 * Aircraft silhouettes drawn in code, nose up. Registered as SDF images so a single bitmap
 * can be tinted per aircraft with `icon-color` and outlined with a halo.
 */
object AircraftIcons {
    /** Icon size in dp before `icon-size` scaling. */
    private const val SIZE_DP = 30

    fun id(shape: AircraftShape) = "ac-${shape.name.lowercase()}"

    fun bitmaps(density: Float): Map<String, Bitmap> {
        val px = (SIZE_DP * density).toInt()
        return AircraftShape.entries.associate { shape -> id(shape) to draw(px) { s -> drawShape(shape, s) } }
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

    private fun Canvas.drawShape(shape: AircraftShape, s: Float) = when (shape) {
        AircraftShape.QUAD_JET -> jet(s, span = 1.0f, body = 0.12f, sweep = 0.24f, engines = 4)
        AircraftShape.WIDEBODY -> jet(s, span = 1.0f, body = 0.14f, sweep = 0.22f, engines = 2)
        AircraftShape.NARROWBODY -> jet(s, span = 0.9f, body = 0.11f, sweep = 0.2f, engines = 2)
        AircraftShape.REAR_JET -> rearJet(s)
        AircraftShape.TURBOPROP -> straightWing(s, span = 0.94f, body = 0.1f, nacelles = 2, highTail = false)
        AircraftShape.MIL_TRANSPORT -> straightWing(s, span = 1.0f, body = 0.15f, nacelles = 4, highTail = true)
        AircraftShape.LIGHT_TWIN -> straightWing(s, span = 0.88f, body = 0.09f, nacelles = 2, highTail = false)
        AircraftShape.LIGHT_SINGLE -> prop(s)
        AircraftShape.HELICOPTER -> heli(s)
        AircraftShape.FIGHTER -> fighter(s)
        AircraftShape.GLIDER -> glider(s)
        AircraftShape.PARAGLIDER -> paraglider(s)
        AircraftShape.BALLOON -> balloon(s)
        AircraftShape.DRONE -> drone(s)
        AircraftShape.GROUND -> drawRoundRect(RectF(s * 0.3f, s * 0.2f, s * 0.7f, s * 0.8f), s * 0.08f, s * 0.08f, fill)
        AircraftShape.UNKNOWN -> arrow(s)
    }

    /** Swept-wing jet with underwing engine pods. */
    private fun Canvas.jet(s: Float, span: Float, body: Float, sweep: Float, engines: Int) {
        val cx = s / 2
        val half = s * body / 2
        val wingRoot = s * 0.36f
        val tip = s * span / 2
        val p = Path().apply {
            moveTo(cx, 0f)
            cubicTo(cx + half, s * 0.03f, cx + half, s * 0.1f, cx + half, s * 0.18f)
            lineTo(cx + half, wingRoot)
            lineTo(cx + tip, wingRoot + s * sweep)
            lineTo(cx + tip, wingRoot + s * sweep + s * 0.07f)
            lineTo(cx + half, wingRoot + s * 0.2f)
            lineTo(cx + half * 0.75f, s * 0.8f)
            lineTo(cx + s * 0.19f, s * 0.92f)
            lineTo(cx + s * 0.19f, s * 0.98f)
            lineTo(cx, s * 0.94f)
            lineTo(cx - s * 0.19f, s * 0.98f)
            lineTo(cx - s * 0.19f, s * 0.92f)
            lineTo(cx - half * 0.75f, s * 0.8f)
            lineTo(cx - half, wingRoot + s * 0.2f)
            lineTo(cx - tip, wingRoot + s * sweep + s * 0.07f)
            lineTo(cx - tip, wingRoot + s * sweep)
            lineTo(cx - half, wingRoot)
            lineTo(cx - half, s * 0.18f)
            cubicTo(cx - half, s * 0.1f, cx - half, s * 0.03f, cx, 0f)
            close()
        }
        drawPath(p, fill)
        val podW = s * 0.05f
        val podH = s * 0.11f
        val positions = if (engines == 4) listOf(0.42f, 0.75f) else listOf(0.5f)
        for (f in positions) {
            for (side in listOf(-1, 1)) {
                val x = cx + side * (half + (tip - half) * f * 0.85f)
                val y = wingRoot + s * sweep * f * 0.85f + s * 0.02f
                drawRoundRect(RectF(x - podW / 2, y - podH * 0.4f, x + podW / 2, y + podH * 0.6f), podW / 2, podW / 2, fill)
            }
        }
    }

    /** Business / regional jet: slim fuselage, engines on the rear fuselage, T-tail. */
    private fun Canvas.rearJet(s: Float) {
        val cx = s / 2
        val half = s * 0.06f
        drawRoundRect(RectF(cx - half, s * 0.02f, cx + half, s * 0.92f), half, half, fill)
        val wing = Path().apply {
            moveTo(cx - half, s * 0.38f)
            lineTo(cx - s * 0.44f, s * 0.54f)
            lineTo(cx - s * 0.44f, s * 0.6f)
            lineTo(cx - half, s * 0.52f)
            lineTo(cx + half, s * 0.52f)
            lineTo(cx + s * 0.44f, s * 0.6f)
            lineTo(cx + s * 0.44f, s * 0.54f)
            lineTo(cx + half, s * 0.38f)
            close()
        }
        drawPath(wing, fill)
        drawRoundRect(RectF(cx - s * 0.16f, s * 0.64f, cx - half, s * 0.8f), s * 0.03f, s * 0.03f, fill)
        drawRoundRect(RectF(cx + half, s * 0.64f, cx + s * 0.16f, s * 0.8f), s * 0.03f, s * 0.03f, fill)
        drawRect(RectF(cx - s * 0.2f, s * 0.9f, cx + s * 0.2f, s * 0.96f), fill)
    }

    /** Straight wing with propeller nacelles: turboprops, light twins, military transports. */
    private fun Canvas.straightWing(s: Float, span: Float, body: Float, nacelles: Int, highTail: Boolean) {
        val cx = s / 2
        val half = s * body / 2
        drawRoundRect(RectF(cx - half, s * 0.04f, cx + half, s * 0.9f), half, half, fill)
        val wingY = s * 0.34f
        drawRoundRect(RectF(cx - s * span / 2, wingY, cx + s * span / 2, wingY + s * 0.1f), s * 0.03f, s * 0.03f, fill)
        val offsets = if (nacelles == 4) listOf(0.18f, 0.33f) else listOf(0.2f)
        for (o in offsets) for (side in listOf(-1, 1)) {
            val x = cx + side * s * o
            drawRoundRect(RectF(x - s * 0.035f, wingY - s * 0.1f, x + s * 0.035f, wingY + s * 0.12f), s * 0.03f, s * 0.03f, fill)
        }
        val tailW = if (highTail) 0.24f else 0.18f
        drawRoundRect(RectF(cx - s * tailW, s * 0.82f, cx + s * tailW, s * 0.9f), s * 0.03f, s * 0.03f, fill)
    }

    private fun Canvas.prop(s: Float) {
        val cx = s / 2
        drawRoundRect(RectF(cx - s * 0.06f, s * 0.08f, cx + s * 0.06f, s * 0.9f), s * 0.06f, s * 0.06f, fill)
        drawRoundRect(RectF(s * 0.06f, s * 0.3f, s * 0.94f, s * 0.42f), s * 0.04f, s * 0.04f, fill)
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

    /** Delta-wing fast jet. */
    private fun Canvas.fighter(s: Float) {
        val cx = s / 2
        val p = Path().apply {
            moveTo(cx, 0f)
            lineTo(cx + s * 0.07f, s * 0.3f)
            lineTo(cx + s * 0.44f, s * 0.7f)
            lineTo(cx + s * 0.44f, s * 0.76f)
            lineTo(cx + s * 0.1f, s * 0.74f)
            lineTo(cx + s * 0.22f, s * 0.94f)
            lineTo(cx + s * 0.06f, s * 0.96f)
            lineTo(cx, s * 0.9f)
            lineTo(cx - s * 0.06f, s * 0.96f)
            lineTo(cx - s * 0.22f, s * 0.94f)
            lineTo(cx - s * 0.1f, s * 0.74f)
            lineTo(cx - s * 0.44f, s * 0.76f)
            lineTo(cx - s * 0.44f, s * 0.7f)
            lineTo(cx - s * 0.07f, s * 0.3f)
            close()
        }
        drawPath(p, fill)
    }

    private fun Canvas.glider(s: Float) {
        val cx = s / 2
        drawRoundRect(RectF(cx - s * 0.04f, s * 0.1f, cx + s * 0.04f, s * 0.92f), s * 0.04f, s * 0.04f, fill)
        drawRoundRect(RectF(0f, s * 0.32f, s, s * 0.38f), s * 0.03f, s * 0.03f, fill)
        drawRoundRect(RectF(cx - s * 0.14f, s * 0.86f, cx + s * 0.14f, s * 0.91f), s * 0.02f, s * 0.02f, fill)
    }

    /** Curved canopy with lines down to the pilot. */
    private fun Canvas.paraglider(s: Float) {
        val canopy = Path().apply {
            moveTo(s * 0.04f, s * 0.36f)
            quadTo(s * 0.5f, s * 0.0f, s * 0.96f, s * 0.36f)
            lineTo(s * 0.9f, s * 0.46f)
            quadTo(s * 0.5f, s * 0.16f, s * 0.1f, s * 0.46f)
            close()
        }
        drawPath(canopy, fill)
        val lines = Paint(fill).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.035f }
        drawLine(s * 0.12f, s * 0.44f, s * 0.5f, s * 0.82f, lines)
        drawLine(s * 0.88f, s * 0.44f, s * 0.5f, s * 0.82f, lines)
        drawCircle(s * 0.5f, s * 0.86f, s * 0.08f, fill)
    }

    private fun Canvas.balloon(s: Float) {
        val cx = s / 2
        drawCircle(cx, s * 0.42f, s * 0.34f, fill)
        drawRect(RectF(cx - s * 0.08f, s * 0.82f, cx + s * 0.08f, s * 0.96f), fill)
    }

    /** Long straight wing, V-tail: MALE drones. */
    private fun Canvas.drone(s: Float) {
        val cx = s / 2
        drawRoundRect(RectF(cx - s * 0.05f, s * 0.12f, cx + s * 0.05f, s * 0.85f), s * 0.05f, s * 0.05f, fill)
        drawRoundRect(RectF(s * 0.02f, s * 0.4f, s * 0.98f, s * 0.46f), s * 0.03f, s * 0.03f, fill)
        val tail = Paint(fill).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.05f; strokeCap = Paint.Cap.ROUND }
        drawLine(cx, s * 0.84f, cx - s * 0.16f, s * 0.96f, tail)
        drawLine(cx, s * 0.84f, cx + s * 0.16f, s * 0.96f, tail)
    }

    private fun Canvas.arrow(s: Float) {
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
