package com.fergusonconsultancy.foldwidgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Details never left alone in a row (23 Dec 2026), and a track's times. The size classes and the margin are the Kit's, and tested there. */
class SpecTest {
    /** A track's times as the larger music widgets set them. */
    @Test fun timesRead() {
        assertEquals("4:07", NowPlaying.clock(247_900)); assertEquals("0:00", NowPlaying.clock(-5)); assertEquals("1:02:09", NowPlaying.clock(3_729_000))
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
