package com.fergusonconsultancy.foldwidgets

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import com.cerniera.kit.Surface

/**
 * One column wide and tall (24 Dec 2026): what a widget becomes on the cover screen turned on its side, or
 * resized to a single column, 65 to 144 dp across. Nothing stands beside anything here unless it is known to
 * fit: a column of its own down the middle, each thing beneath the last. Every widget's sliver is built from
 * these parts, so the five read as one family.
 */
object Sliver {
    /** The one divider, a fine line of the ink. */
    fun rule(cv: Canvas, s: Surface, p: Float, y: Float) = cv.drawLine(p, y, s.w - p, y, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 0.75f; color = (s.ink(s.w / 2, y) and 0x00FFFFFF) or 0x1F000000
    })

    /** [text] at the first of [sizes] at which it stands whole in [w] on up to [lines] lines; at the last, ending on a whole word, when none does. */
    fun set(c: Context, text: String, colour: Int, w: Float, lines: Int, sizes: List<Float>, weight: Int): Pair<TextPaint, List<String>> {
        for (size in sizes) { val p = c.ink(size, colour, weight); if (fitsWhole(text, p, w, lines)) return p to wrap(text, p, w, lines) }
        val p = c.ink(sizes.last(), colour, weight)
        // A hyphen is a place to turn the line ("Five-a-" then "side"), before any letter is lost
        val parts = text.trim().split(Regex("(?<=-)|\\s+(?=\\S)")).filter { it.isNotEmpty() }
        if ('-' in text && parts.all { p.measureText(it) <= w }) {
            val out = arrayListOf(parts.first())
            for (part in parts.drop(1)) { val join = if (out.last().endsWith("-")) "" else " "; if (p.measureText(out.last() + join + part) <= w) out[out.size - 1] = out.last() + join + part else out += part }
            if (out.size <= lines) return p to out
        }
        return p to wrap(text, p, w, lines)
    }

    /** [text] on one line of [w] at the largest of [sizes] it stands whole at; null when it never does. */
    fun line(c: Context, text: String, colour: Int, w: Float, sizes: List<Float>, weight: Int): TextPaint? =
        sizes.firstNotNullOfOrNull { size -> c.ink(size, colour, weight).takeIf { it.measureText(text) <= w } }

    fun centred(cv: Canvas, text: String, cx: Float, base: Float, p: TextPaint) = cv.drawText(text, cx - p.measureText(text) / 2, base, p)

    /** A figure's own height, label and value: 8.5 over 11.5. */
    const val STAT = 21f
    /** From one figure to the next. */
    const val STAT_ROW = 32f

    /** A label over its value, down the middle from [y]. The label gives up its tracking, then its size, before a letter of it is lost. */
    fun stat(c: Context, cv: Canvas, s: Surface, label: String, value: String, cx: Float, y: Float, w: Float) {
        val caps = label.uppercase()
        val muted = s.muted(cx, y)
        val lp = listOf(8.5f to 0.14f, 8.5f to 0.05f, 8f to 0.02f, 7.5f to 0f).map { (size, t) -> c.ink(size, muted, 600, tracking = t) }.let { l -> l.firstOrNull { it.measureText(caps) <= w } ?: l.last() }
        cv.drawText(fit(caps, lp, w), cx - minOf(lp.measureText(caps), w) / 2, y + capHeight(lp), lp)
        val vp = line(c, value, s.ink(cx, y + 14f), w, listOf(12f, 11.5f, 11f, 10.5f, 10f), 600) ?: c.ink(10f, s.ink(cx, y + 14f), 600)
        val v = fit(value, vp, w)
        centred(cv, v, cx, y + STAT, vp)
    }

    /** How far apart [rows] of [pitch] may open, and how much is left for each side of [dividers], so [used] fills [room]. */
    fun open(used: (Float) -> Float, room: Float, dividers: Int, most: Float, side: Float, widest: Float): Pair<Float, Float> {
        val space = room - dividers * 2 * side
        var f = most
        while (f > 1f && used(f) > space) f -= 0.01f
        f = maxOf(1f, f)
        return f to side + (if (dividers == 0) 0f else ((space - used(f)) / (2 * dividers)).coerceIn(0f, widest))
    }
}
