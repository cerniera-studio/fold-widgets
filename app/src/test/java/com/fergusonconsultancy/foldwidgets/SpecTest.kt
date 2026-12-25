package com.fergusonconsultancy.foldwidgets

import org.junit.Assert.assertEquals
import org.junit.Test

/** A track's times. The size classes, the margin and the weather's tiles are the Kit's, and tested there. */
class SpecTest {
    /** A track's times as the larger music widgets set them. */
    @Test fun timesRead() {
        assertEquals("4:07", NowPlaying.clock(247_900)); assertEquals("0:00", NowPlaying.clock(-5)); assertEquals("1:02:09", NowPlaying.clock(3_729_000))
    }
}
