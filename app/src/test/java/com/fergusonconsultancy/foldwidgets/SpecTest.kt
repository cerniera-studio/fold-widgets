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
        assertEquals(SizeClass.TALL_COLUMN, of(196, 472)); assertEquals(SizeClass.TALL_COLUMN, of(177, 620))
        assertEquals(SizeClass.CANVAS_SPLIT, of(420, 260)); assertEquals(SizeClass.CANVAS_SPLIT, of(560, 300))
        assertEquals(SizeClass.CANVAS_STACKED, of(255, 267)); assertEquals(SizeClass.CANVAS_STACKED, of(385, 480))
        assertEquals(SizeClass.SQUARE, of(192, 164)); assertEquals(SizeClass.SQUARE, of(255, 164)); assertEquals(SizeClass.SQUARE, of(177, 226))
    }

    /** The cover on its side: one column, whatever its height, is never taken for a wider shape (24 Dec 2026). */
    @Test fun oneColumnIsASliver() {
        for (w in 60..144) for (h in 145..700 step 5) assertEquals("$w x $h", SizeClass.TALL_SLIVER, SizeClass.of(w.toFloat(), h.toFloat()))
        assertEquals(8f, Spec(72f, 360f).pad, 0.01f); assertEquals(8.64f, Spec(96f, 380f).pad, 0.01f); assertEquals(11f, Spec(140f, 380f).pad, 0.01f)
        // A sliver opens evenly to its foot, and never past it
        for (room in 120..500 step 7) {
            val used = { f: Float -> 60f * f + 30f }
            val (f, side) = Sliver.open(used, room.toFloat(), 2, 1.45f, 9f, 18f)
            assertTrue(f in 1f..1.45f && side >= 9f && used(f) + 4 * side <= room + 0.5f || room < 126)
        }
    }

    /** A track's times as the larger music widgets set them. */
    @Test fun timesRead() {
        assertEquals("4:07", NowPlaying.clock(247_900)); assertEquals("0:00", NowPlaying.clock(-5)); assertEquals("1:02:09", NowPlaying.clock(3_729_000))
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
