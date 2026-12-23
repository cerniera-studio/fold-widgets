package com.fergusonconsultancy.foldwidgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One size class and one margin for every widget (23 Dec 2026), and details never left alone in a row. */
class SpecTest {
    @Test fun eachSizeHasItsClass() {
        fun of(w: Int, h: Int) = SizeClass.of(w.toFloat(), h.toFloat())
        assertEquals(SizeClass.MICRO, of(86, 86)); assertEquals(SizeClass.MICRO, of(110, 110))
        assertEquals(SizeClass.STRIP_NARROW, of(177, 86)); assertEquals(SizeClass.STRIP_NARROW, of(255, 86))
        assertEquals(SizeClass.STRIP_WIDE, of(300, 120)); assertEquals(SizeClass.STRIP_WIDE, of(480, 120))
        assertEquals(SizeClass.TALL_COLUMN, of(128, 267)); assertEquals(SizeClass.TALL_COLUMN, of(177, 620))
        assertEquals(SizeClass.CANVAS_SPLIT, of(420, 260)); assertEquals(SizeClass.CANVAS_SPLIT, of(560, 300))
        assertEquals(SizeClass.CANVAS_STACKED, of(255, 267)); assertEquals(SizeClass.CANVAS_STACKED, of(385, 480))
        assertEquals(SizeClass.SQUARE, of(192, 164)); assertEquals(SizeClass.SQUARE, of(255, 164)); assertEquals(SizeClass.SQUARE, of(177, 226))
    }

    @Test fun oneMargin() {
        assertEquals(10f, Spec(86f, 86f).pad, 0.01f)
        assertEquals(16.6f, Spec(255f, 267f).pad, 0.1f)
        assertEquals(20f, Spec(480f, 560f).pad, 0.01f)
        // On a canvas drawn half as large again, the same margin on the glass
        assertEquals(20f, Spec(480f, 560f, 1.5f).pad * 1.5f, 0.01f)
    }

    /** Any number of details, in any width and height: they fit, and none stands alone beside a gap. */
    @Test fun noDetailIsLeftAlone() {
        for (n in 0..12) for (w in 90..560 step 7) for (room in 0..700 step 3) {
            val t = Tiles.fit(n, w.toFloat(), room.toFloat())
            if (n == 0 || room < 11) { assertNull(t); continue }
            if (t == null) { assertTrue(n > 1 && w >= 180 && room < 28); continue }
            assertTrue("$n in $w x $room", Tiles.height(t) <= room + 0.01f)
            assertTrue(t.shown in 1..n)
            if (t.cols > 1) {
                val tiles = if (t.lone) t.shown - 1 else t.shown
                assertFalse("$n in $w x $room", tiles % t.cols == 1)
                assertEquals(t.rows, (tiles + t.cols - 1) / t.cols)
            }
        }
    }

    @Test fun everyDetailShowsWhereThereIsRoom() {
        assertEquals(10, Tiles.fit(10, 154f, 300f)!!.shown)
        assertEquals(10, Tiles.fit(10, 222f, 300f)!!.shown)
        assertNotNull(Tiles.fit(9, 345f, 116f)); assertEquals(3, Tiles.fit(9, 345f, 116f)!!.cols)
        assertEquals(4, Tiles.fit(10, 440f, 116f)!!.let { it.cols })
    }
}
