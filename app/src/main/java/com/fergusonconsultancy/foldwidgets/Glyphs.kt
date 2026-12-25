package com.fergusonconsultancy.foldwidgets

import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * The marks the widgets draw for themselves, so they scale cleanly to any size and take the ink
 * of the zone they sit in. Geometric in the Bauhaus line: circles, bars and triangles with softened
 * corners, nothing decorative.
 */
object Glyphs {

    private fun fill(colour: Int, round: Float = 0f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colour; style = Paint.Style.FILL
        if (round > 0f) pathEffect = CornerPathEffect(round)
    }

    /** A play triangle optically centred in a box of [s] around ([cx], [cy]). */
    fun play(c: Canvas, cx: Float, cy: Float, s: Float, colour: Int) {
        val h = s * 0.92f; val w = h * 0.86f
        val x0 = cx - w * 0.40f  // a triangle's centre of mass sits left of its box's centre
        c.drawPath(Path().apply {
            moveTo(x0, cy - h / 2); lineTo(x0 + w, cy); lineTo(x0, cy + h / 2); close()
        }, fill(colour, s * 0.14f))
    }

    fun pause(c: Canvas, cx: Float, cy: Float, s: Float, colour: Int) {
        val bw = s * 0.28f; val gap = s * 0.22f; val h = s * 0.86f
        val p = fill(colour)
        c.drawRoundRect(RectF(cx - gap / 2 - bw, cy - h / 2, cx - gap / 2, cy + h / 2), bw * 0.32f, bw * 0.32f, p)
        c.drawRoundRect(RectF(cx + gap / 2, cy - h / 2, cx + gap / 2 + bw, cy + h / 2), bw * 0.32f, bw * 0.32f, p)
    }

    /** No artwork: a record, the circle as the perfect graphic shape. */
    /** Previous ([dir] -1) or next (1): a triangle and its bar, [s] tall. */
    fun skip(c: Canvas, cx: Float, cy: Float, s: Float, dir: Int, colour: Int) {
        val h = s / 2; val w = s * 0.72f
        val p = Path().apply { moveTo(cx - dir * w * 0.62f, cy - h); lineTo(cx + dir * w * 0.42f, cy); lineTo(cx - dir * w * 0.62f, cy + h); close() }
        c.drawPath(p, fill(colour, s * 0.06f))
        val x = cx + dir * w * 0.56f; val t = s * 0.07f
        c.drawRoundRect(RectF(x - t, cy - h, x + t, cy + h), t, t, fill(colour))
    }

    fun record(c: Canvas, r: RectF, ink: Int) {
        val cx = r.centerX(); val cy = r.centerY(); val rad = minOf(r.width(), r.height()) * 0.34f
        c.drawCircle(cx, cy, rad, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = rad * 0.07f; color = (ink and 0x00FFFFFF) or 0x80000000.toInt()
        })
        c.drawCircle(cx, cy, rad * 0.3f, fill((ink and 0x00FFFFFF) or 0x80000000.toInt()))
    }
}
