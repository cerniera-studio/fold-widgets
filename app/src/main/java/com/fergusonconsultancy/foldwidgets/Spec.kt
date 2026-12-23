package com.fergusonconsultancy.foldwidgets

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
