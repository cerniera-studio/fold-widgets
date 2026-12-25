package com.fergusonconsultancy.foldwidgets

import com.cerniera.kit.Coro
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Coro: the widgets say what Cielo's glance and its Schiarita say. The cases are Cielo's own (its
 * SchiaritaTest, its verdict); the two were also compared over 300,000 random forecasts, all alike.
 */
class CoroTest {
    private val hour = 3_600_000L

    /** Three days from 23 Dec 2026. [chance] by hour, 5% where not named; snow and wet skies follow. */
    private fun day(now: Int, chance: Map<Int, Int>, snow: Set<Int> = emptySet(), seen: Int? = null, light: IntRange = 8..15): Pair<Coro.Hours, Long> {
        val n = 72
        val pc = IntArray(n) { chance[it] ?: 5 }
        val code = IntArray(n) { if (it in snow) 73 else if (pc[it] >= 50) 61 else 2 }
        val time = List(n) { "2026-12-%02dT%02d:00".format(23 + it / 24, it % 24) }
        val at = java.time.LocalDateTime.parse(time[now]).toEpochSecond(java.time.ZoneOffset.UTC) * 1000 + 10 * 60_000L
        return Coro.Hours(time, pc, DoubleArray(n) { if (pc[it] >= 50) 1.0 else 0.0 }, code, BooleanArray(n) { it % 24 in light },
            seen ?: code[now], now, 0, at) to at
    }
    private fun rain(vararg spans: Pair<IntRange, Int>) = spans.flatMap { (r, p) -> r.map { it to p } }.toMap()
    private fun says(d: Pair<Coro.Hours, Long>) = Coro.glance(d.first, d.second)?.words
    private fun gap(d: Pair<Coro.Hours, Long>) = Coro.gap(d.first, d.second)?.let { Coro.lines(d.first, it, d.second) }

    @Test fun threeStepsOfSureness() {
        assertEquals("Rain from 15:00", says(day(9, rain(15..17 to 70))))
        assertEquals("Rain likely from 15:00", says(day(9, rain(15..17 to 69))))
        assertEquals("Rain likely from 15:00", says(day(9, rain(15..17 to 50))))
        assertEquals("A chance of showers around 15:00", says(day(9, rain(15..17 to 49))))
        assertEquals("A chance of showers around 15:00", says(day(9, rain(15..17 to 30))))
        assertEquals("Dry for the next twelve hours", says(day(9, rain(15..17 to 29))))
    }

    @Test fun theOldFortyPercentIsNoLongerPromised() =
        assertEquals("A chance of showers around 13:00", says(day(9, rain(13..13 to 45))))

    @Test fun surerRainSpeaksBeforeAnEarlierChance() =
        assertEquals("Rain likely from 16:00", says(day(9, rain(12..12 to 35, 16..17 to 60))))

    @Test fun fallingNowSaysWhenItEases() {
        assertEquals("Rain easing by 11:00", says(day(9, rain(9..10 to 80))))
        assertEquals("Rain for the next twelve hours", says(day(9, rain(9..30 to 80))))
    }

    @Test fun snowIsNamed() = assertEquals("Snow from 14:00", says(day(9, rain(14..16 to 80), snow = setOf(14, 15, 16))))

    @Test fun twelveHoursAndNoFurther() {
        assertEquals("Rain from 21:00", says(day(9, rain(21..21 to 80))))
        assertEquals(Coro.Sure.DRY, day(9, rain(22..22 to 80)).let { Coro.glance(it.first, it.second) }?.sure)
        assertEquals("Rain from 03:00", says(day(20, rain(27..28 to 90))))
    }

    @Test fun movesOnWithTheClockFromTheSameForecast() {
        val (h, at) = day(9, rain(10..11 to 80, 16..18 to 60))
        assertEquals("Rain from 10:00", Coro.glance(h, at)?.words)
        assertEquals("Rain easing by 12:00", Coro.glance(h, at + hour)?.words)
        assertEquals("Rain likely from 16:00", Coro.glance(h, at + 3 * hour)?.words)
    }

    @Test fun anOldForecastSaysNothing() {
        val (h, at) = day(9, rain(10..23 to 80))
        assertNull(Coro.glance(h, at + 6 * hour + 1))
        assertNull(Coro.gap(h, at + 6 * hour + 1))
    }

    @Test fun theMorningLooksToMidnight() {
        val d = day(7, rain(21..22 to 80))
        assertEquals("Dry for the next twelve hours", says(d))
        assertEquals("Rain from 21:00", Coro.today(d.first, d.second)?.words)
        val late = day(18, rain(27..28 to 80))
        assertEquals("Rain from 03:00", says(late))
        assertEquals("Dry today", Coro.today(late.first, late.second)?.words)
    }

    @Test fun theMorningsNote() {
        val d = day(7, rain(15..16 to 35))
        val n = Momento.morning(10.0, -2.0, Coro.today(d.first, d.second))
        assertEquals("Today 10° / -2° · a chance of showers around 15:00", n.text)
        assertEquals("A chance of showers around 15:00", n.short)
        val dry = day(7, emptyMap())
        assertEquals("Today 10° / -2° · dry", Momento.morning(10.0, -2.0, Coro.today(dry.first, dry.second)).text)
        assertEquals("Today 10° / -2°", Momento.morning(10.0, -2.0, null).text)
    }

    @Test fun theDryGap() {
        assertEquals(listOf("Dry 12:00 to 16:00, between the rain", "Dry 12:00 to 16:00", "Dry 12:00–16:00"), gap(day(9, rain(10..11 to 80, 16..19 to 80))))
        assertEquals("Mostly dry 12:00 to 16:00, between the rain", gap(day(9, rain(10..11 to 80, 13..13 to 22, 16..19 to 80)))?.first())
        assertNull(gap(day(9, rain(14..16 to 80))))
        assertNull(gap(day(9, rain(10..11 to 80, 13..14 to 80))))
    }

    @Test fun daylightWinsOverALongerDarkGap() =
        assertEquals("Dry 13:00 to 15:00, between the rain", gap(day(12, rain(12..12 to 80, 15..16 to 80, 22..22 to 80)))?.first())

    @Test fun tomorrowIsSaidOnlyWhileItIsTomorrow() {
        val (h, at) = day(21, rain(22..24 to 80, 29..30 to 80))
        assertEquals("Dry 01:00 to 05:00 tomorrow", Coro.lines(h, Coro.gap(h, at)!!, at)[1])
        val past = at + 4 * hour   // 01:10, the same forecast still in hand
        assertEquals("Dry 01:00 to 05:00", Coro.lines(h, Coro.gap(h, past)!!, past)[1])
    }
}
