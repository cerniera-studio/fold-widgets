package com.fergusonconsultancy.foldwidgets

/** The shapes a widget is composed for, by its size alone. Every painter asks this, and nothing else, what it is. */
enum class SizeClass {
    /** 1x1: the one thing it is about. */
    MICRO,
    /** 2x1 and 3x1. */
    STRIP_NARROW,
    /** 4x1 to 6x1. */
    STRIP_WIDE,
    /** One column, two rows or more: the cover screen turned on its side, and 1xN. Nothing stands side by side. */
    TALL_SLIVER,
    /** Two columns, three rows or more. */
    TALL_COLUMN,
    /** Wide and tall enough for two columns side by side. */
    CANVAS_SPLIT,
    /** Large: everything down the one column. */
    CANVAS_STACKED,
    /** The medium tiles: 2x2, 3x2, 4x2. */
    SQUARE;

    companion object {
        fun of(w: Float, h: Float): SizeClass = when {
            w < 140f && h < 140f -> MICRO
            h < 125f && w < 290f -> STRIP_NARROW
            h < 145f && w >= 290f && w / h >= 2f -> STRIP_WIDE
            w < 145f && h >= 140f -> TALL_SLIVER
            w < 245f && h >= 260f -> TALL_COLUMN
            w >= 400f && h >= 210f && w / h >= 1.25f -> CANVAS_SPLIT
            w >= 245f && h >= 220f -> CANVAS_STACKED
            else -> SQUARE
        }
    }
}

/**
 * What every painter knows of the widget it fills (23 Dec 2026): its [size] class, and [pad], the one
 * margin on all four sides. Each painter had worked out its own, from its own breakpoints, so two
 * widgets of the same size side by side began their content at different distances from the glass.
 *
 * [w] and [h] are the widget's true size in dp. A painter whose canvas is scaled by [k] (the agenda
 * on a large widget) works in units [k] times larger, and [pad] is given in those.
 */
class Spec(val w: Float, val h: Float, private val k: Float = 1f) {
    val size = SizeClass.of(w, h)
    val pad = inset(w, h) / k
    val strip get() = size == SizeClass.STRIP_NARROW || size == SizeClass.STRIP_WIDE

    companion object {
        /** A sliver's margin is its own, taken from its width: every dp across counts there. */
        fun inset(w: Float, h: Float) = if (SizeClass.of(w, h) == SizeClass.TALL_SLIVER) (w * 0.09f).coerceIn(8f, 11f)
            else (minOf(w, h) * 0.065f).coerceIn(10f, 20f)
        /** For a surface already measured in units [k] times larger. */
        fun of(s: com.cerniera.kit.Surface, k: Float = 1f) = Spec(s.w * k, s.h * k, k)
    }
}

/**
 * How a widget's details are set out: [rows] full rows of [cols], then [lone] a last one on a line of its
 * own across the width, so no tile is ever left alone beside an empty space. [cols] 1: every detail is a
 * line, its label at the left and its value at the right.
 */
class Tiles(val cols: Int, val rows: Int, val lone: Boolean, val shown: Int) {
    companion object {
        const val ROW = 44f       // from one row of tiles to the next
        const val TILE = 28f      // a tile's own height: its label, then its value
        const val LINE = 27f      // from one line to the next
        const val TEXT = 11f      // a line's own height

        fun height(t: Tiles, grow: Float = 1f): Float {
            val line = lineStep(grow)
            return if (t.cols == 1) (t.shown - 1) * line + TEXT
                else (t.rows - 1) * ROW * grow + TILE + (if (t.lone) line else 0f)
        }
        fun lineStep(grow: Float) = minOf(LINE * grow, 28f)

        /** [n] details in [w] by [room]; null when not one fits. */
        fun fit(n: Int, w: Float, room: Float): Tiles? {
            if (n < 1 || room < TEXT) return null
            if (w < 180f || n == 1) return minOf(n, ((room - TEXT) / LINE).toInt() + 1).let { Tiles(1, it, false, it) }
            if (room < TILE) return null
            val most = when { w >= 400f -> 4; w >= 290f -> 3; else -> 2 }
            return (2..most).mapNotNull { cols ->
                val fits = ((room - TILE) / ROW).toInt() + 1
                val shown = minOf(n, fits * cols)
                val lone = shown > cols && shown % cols == 1
                if (shown < cols) null else Tiles(cols, if (lone) shown / cols else (shown + cols - 1) / cols, lone, shown)
            }.maxWithOrNull(compareBy<Tiles> { it.shown }.thenBy { !it.lone }.thenBy { -it.rows }.thenBy { it.shown % it.cols == 0 })
        }
    }
}
