package com.fergusonconsultancy.foldwidgets

import com.fergusonconsultancy.foldwidgets.Campata.Item
import com.fergusonconsultancy.foldwidgets.Campata.Part
import com.fergusonconsultancy.foldwidgets.Campata.Rail
import com.fergusonconsultancy.foldwidgets.Campata.Stretch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Campata: how long events last, without a phone. */
class CampataTest {
    private val london = ZoneId.of("Europe/London")
    private val uk = Locale.UK
    private fun d(s: String) = LocalDate.parse(s)
    private fun utc(s: String) = d(s).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun at(s: String, z: ZoneId = london) = LocalDateTime.parse(s).atZone(z).toInstant().toEpochMilli()

    // Ten days' leave, 24 Dec to 2 Jan: stored as ending at midnight UTC on the 3rd
    @Test fun allDayEndsTheDayBeforeItsStoredEnd() {
        for (z in listOf("Europe/London", "America/Los_Angeles", "Pacific/Auckland")) {
            val x = Campata.days(utc("2026-12-24"), utc("2027-01-03"), true, ZoneId.of(z))
            assertEquals(d("2026-12-24"), x.first); assertEquals(d("2027-01-02"), x.last); assertTrue(x.span)
        }
    }

    @Test fun allDayInSummerTimeIsNotADayOut() {
        val x = Campata.days(utc("2026-07-06"), utc("2026-07-11"), true, london)
        assertEquals(d("2026-07-06"), x.first); assertEquals(d("2026-07-10"), x.last)
    }

    @Test fun oneAllDayEventIsNotASpan() {
        assertFalse(Campata.days(utc("2026-12-25"), utc("2026-12-26"), true, london).span)
        // Some calendars store no length at all
        val x = Campata.days(utc("2026-12-25"), utc("2026-12-25"), true, london)
        assertEquals(x.first, x.last); assertFalse(x.span)
    }

    @Test fun overnightTouchesTwoDaysButIsNotASpan() {
        val x = Campata.days(at("2026-12-19T22:00"), at("2026-12-20T06:00"), false, london)
        assertEquals(d("2026-12-20"), x.last); assertFalse(x.span)
    }

    @Test fun aTimedConferenceIsASpan() {
        assertTrue(Campata.days(at("2026-12-21T09:00"), at("2026-12-23T17:00"), false, london).span)
        // 24 hours by the clock across the spring change is 23 in fact
        assertTrue(Campata.days(at("2026-03-28T12:00"), at("2026-03-29T12:00"), false, london).span)
    }

    @Test fun anEndAtMidnightBelongsToTheDayBefore() {
        assertEquals(d("2026-12-19"), Campata.days(at("2026-12-19T20:00"), at("2026-12-20T00:00"), false, london).last)
    }

    @Test fun wordsFirstDayRunningAndAfterwards() {
        val f = d("2026-12-24"); val l = d("2027-01-02")
        assertEquals("to Sat 2 Jan", Campata.words(f, l, d("2026-12-19"), uk).first())
        assertEquals("to Sat 2 Jan", Campata.words(f, l, f, uk).first())
        assertEquals(listOf("day 3 of 10", "to 2 Jan"), Campata.words(f, l, d("2026-12-26"), uk))
        assertEquals("day 10 of 10", Campata.words(f, l, l, uk).first())
    }

    @Test fun untilNamesTheDayOnlyWhenItIsAnother() {
        val end = at("2026-12-20T06:00")
        assertEquals("Until Sun 06:00", Campata.until(end, "06:00", d("2026-12-19"), london, uk))
        assertEquals("Until 06:00", Campata.until(end, "06:00", d("2026-12-20"), london, uk))
        assertEquals("Until 00:00", Campata.until(at("2026-12-20T00:00"), "00:00", d("2026-12-19"), london, uk))
        assertEquals("Until Sat 2 Jan, 17:00", Campata.until(at("2027-01-02T17:00"), "17:00", d("2026-12-19"), london, uk))
    }

    @Test fun theEmptyLineNamesItsRange() {
        assertEquals("Nothing more today" to null, Campata.clear(1))
        assertEquals("Three clear days", Campata.clear(3).second)
        assertEquals("A clear week", Campata.clear(7).second)
        assertEquals("Two clear weeks", Campata.clear(14).second)
    }

    @Test fun wakesAtTheNextStartNotOnlyTheNextEnd() {
        val midnight = at("2026-12-20T00:00")
        val ev = listOf(at("2026-12-19T09:30") to at("2026-12-19T10:30"), at("2026-12-19T08:00") to at("2026-12-19T11:00"))
        assertEquals(at("2026-12-19T09:30"), Campata.nextChange(at("2026-12-19T09:05"), midnight, ev))
        // Once started it waits for an end: the same moment is never armed twice
        assertEquals(at("2026-12-19T10:30"), Campata.nextChange(at("2026-12-19T09:30"), midnight, ev))
        assertEquals(midnight, Campata.nextChange(at("2026-12-19T12:00"), midnight, ev))
    }

    @Test fun ordinaryRowsHaveNoLine() {
        assertTrue(Campata.rails(listOf(Item(20261219), Item(20261219), Item(20261220)), 20270101).all { it.isEmpty() })
    }

    @Test fun theLineRunsToTheLastRowInside() {
        val r = Campata.rails(listOf(Item(20261219), Item(20261219, 20261221, 7), Item(20261220), Item(20261220), Item(20261222)), 20270101)
        assertEquals(listOf(emptyList(), listOf(Rail(0, 7, Part.START)), listOf(Rail(0, 7, Part.THROUGH)), listOf(Rail(0, 7, Part.END)), emptyList<Rail>()), r.map { it.toList() })
    }

    @Test fun nothingInsideKeepsItsOrdinaryBar() {
        assertTrue(Campata.rails(listOf(Item(20261219, 20261221, 7), Item(20261224)), 20270101).all { it.isEmpty() })
    }

    @Test fun pastTheDaysLookedAtItStaysOpen() {
        assertEquals(Part.OPEN, Campata.rails(listOf(Item(20261219, 20270120, 7), Item(20261224)), 20270101)[1].single().part)
    }

    @Test fun overlapsNestAndAThirdIsLeftOut() {
        val r = Campata.rails(listOf(Item(1219, 1230, 1), Item(1220, 1222, 2), Item(1221), Item(1225)), 1231)
        assertEquals(1, r[0].single().lane)
        assertEquals(0, r[1].first { it.colour == 2 }.lane)
        assertEquals(Part.END, r[2].first { it.colour == 2 }.part)
        val three = Campata.rails(listOf(Item(1, 9, 1), Item(1, 9, 2), Item(1, 9, 3), Item(2)), 14)
        assertEquals(setOf(2, 3), three[3].map { it.colour }.toSet())
    }

    @Test fun withRoomForOneTheFirstToBeginKeepsIt() {
        val r = Campata.rails(listOf(Item(1, 9, 1), Item(2, 4, 2), Item(3), Item(10, 12, 3), Item(11)), 14, 1)
        assertEquals(listOf(listOf(1), listOf(1), listOf(1), listOf(3), listOf(3)), r.map { x -> x.map { it.colour } })
    }

    @Test fun oneAfterAnotherShareTheLane() {
        val r = Campata.rails(listOf(Item(1, 2, 1), Item(2), Item(3, 4, 2), Item(4)), 14)
        assertEquals(listOf(0, 0), listOf(r[0].single().lane, r[2].single().lane))
    }

    @Test fun theMonthsLineBreaksAtEachWeeksEnd() {
        val leave = listOf(20261224 to 20270102)
        assertEquals(emptyList<Stretch>(), Campata.week(leave, d("2026-12-14")))
        assertEquals(listOf(Stretch(3, 6, true, false)), Campata.week(leave, d("2026-12-21")))
        assertEquals(listOf(Stretch(0, 5, false, true)), Campata.week(leave, d("2026-12-28")))
    }
}
