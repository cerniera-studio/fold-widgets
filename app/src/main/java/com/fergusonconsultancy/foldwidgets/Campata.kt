package com.fergusonconsultancy.foldwidgets

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Campata, "the span of an arch or a bridge" (19 Dec 2026): events last. Leave and trips say when
 * they end, the agenda carries their colour down past the days inside them, and the month joins
 * their first day to their last. Plain rules, no Android, so every case is tested without a phone
 * (CampataTest); AgendaPainter and MonthPainter only draw what these decide.
 */
object Campata {

    /** A day as a number that sorts, yyyymmdd, as [Agenda.dayKey]. */
    fun key(d: LocalDate) = d.year * 10000 + d.monthValue * 100 + d.dayOfMonth
    fun date(key: Int): LocalDate = LocalDate.of(key / 10000, key / 100 % 100, key % 100)

    /** The days an event touches. [span]: long enough to be drawn as one. */
    data class Days(val first: LocalDate, val last: LocalDate, val span: Boolean)

    /**
     * All-day events are kept in UTC and end at the midnight after their last day, so they are read in
     * UTC whatever the phone's zone. A timed event ending exactly at midnight belongs to the day before.
     * An evening that runs past midnight is not a span; one lasting a full day or more by the clock is.
     */
    fun days(begin: Long, end: Long, allDay: Boolean, zone: ZoneId): Days {
        val z = if (allDay) ZoneOffset.UTC else zone
        val from = Instant.ofEpochMilli(begin).atZone(z).toLocalDateTime()
        val to = Instant.ofEpochMilli(end).atZone(z).toLocalDateTime()
        val last = Instant.ofEpochMilli(maxOf(begin, end - 1)).atZone(z).toLocalDate()
        val first = from.toLocalDate()
        return Days(first, last, last > first && (allDay || to >= from.plusDays(1)))
    }

    // ---- Words ---------------------------------------------------------------------------------

    /**
     * What follows a span's title, the fullest first: "to Sat 2 Jan" until it begins and on its first
     * day, "day 3 of 10" while it runs. Where room runs out the count goes first, then the weekday.
     */
    fun words(first: LocalDate, last: LocalDate, today: LocalDate, locale: Locale = Locale.getDefault()): List<String> {
        val to = "to " + last.format(DateTimeFormatter.ofPattern("EEE d MMM", locale))
        val brief = "to " + last.format(DateTimeFormatter.ofPattern("d MMM", locale))
        if (today <= first || today > last) return listOf(to, brief)
        return listOf("day ${ChronoUnit.DAYS.between(first, today) + 1} of ${ChronoUnit.DAYS.between(first, last) + 1}", brief)
    }

    /** When a timed event ends, naming the day unless it is [shown], the day its row sits under. */
    fun until(end: Long, time: String, shown: LocalDate, zone: ZoneId, locale: Locale = Locale.getDefault()): String {
        val last = Instant.ofEpochMilli(end - 1).atZone(zone).toLocalDate()
        if (last <= shown) return "Until $time"
        val day = Instant.ofEpochMilli(end).atZone(zone).toLocalDate()
        val far = ChronoUnit.DAYS.between(shown, day) > 6
        return "Until " + day.format(DateTimeFormatter.ofPattern(if (far) "EEE d MMM" else "EEE", locale)) + (if (far) ", " else " ") + time
    }

    /** The empty agenda, named for the range it looked at: a statement and the line beneath it. */
    fun clear(days: Int): Pair<String, String?> = when (days) {
        1 -> "Nothing more today" to null
        7 -> "Nothing ahead" to "A clear week"
        14 -> "Nothing ahead" to "Two clear weeks"
        else -> "Nothing ahead" to (listOf("Two", "Three", "Four", "Five", "Six").getOrNull(days - 2) ?: "$days") + " clear days"
    }

    // ---- Time ----------------------------------------------------------------------------------

    /** The next moment a timed event starts or ends after [now], so "Now" arrives with the event; else [midnight]. */
    fun nextChange(now: Long, midnight: Long, timed: List<Pair<Long, Long>>): Long =
        (timed.flatMap { listOf(it.first, it.second) }.filter { it > now } + midnight).min()

    // ---- The line through the agenda ------------------------------------------------------------

    enum class Part {
        /** The event's own bar, narrowing into the line. */ START,
        THROUGH,
        /** The last row inside: the line closes on a point. */ END,
        /** The last row shown, though the span runs past the days the agenda looks at: it fades out. */ OPEN,
    }

    /** One piece of a span's line in one row. [lane] 0 is the nearest to the rows, 1 outside it. */
    data class Rail(val lane: Int, val colour: Int, val part: Part)

    /** A row as the line sees it: its day, and the last day and colour of the span it begins, if it does. */
    class Item(val day: Int, val spanLast: Int? = null, val colour: Int = 0)

    const val LANES = 2

    /**
     * The pieces of line in each of [items]. A span is drawn only if a later row falls inside it: with
     * nothing to lean on it, it keeps its ordinary bar and its words. Where two overlap, the one whose
     * row comes first runs outside, so no line ever crosses a title. With room for only one of [lanes]
     * (the smallest agenda), the first to begin keeps it. [until]: the last day looked at.
     */
    fun rails(items: List<Item>, until: Int, lanes: Int = LANES): List<List<Rail>> {
        val out = List(items.size) { ArrayList<Rail>() }
        class Run(val from: Int, val to: Int, val lane: Int)
        val runs = ArrayList<Run>()
        for (i in if (lanes == 1) items.indices.toList() else items.indices.reversed()) {
            val last = items[i].spanLast ?: continue
            var to = i
            while (to + 1 < items.size && items[to + 1].day <= last) to++
            if (to == i) continue
            val lane = (runs.filter { it.from <= to && it.to >= i }.maxOfOrNull { it.lane } ?: -1) + 1
            if (lane >= lanes) continue
            runs += Run(i, to, lane)
            for (j in i..to) out[j] += Rail(lane, items[i].colour, when {
                j == i -> Part.START
                j < to -> Part.THROUGH
                last > until -> Part.OPEN
                else -> Part.END
            })
        }
        return out
    }

    // ---- The month ------------------------------------------------------------------------------

    /** What a month marks: days with something of their own, and the spans as first and last day. */
    class Marks(val single: Set<Int>, val spans: List<Pair<Int, Int>>)

    /** One week's stretch of the line, columns 0 to 6. [opens] and [closes]: the span's true ends. */
    data class Stretch(val from: Int, val to: Int, val opens: Boolean, val closes: Boolean)

    /** The stretches of [spans] in the week starting on [monday]. */
    fun week(spans: List<Pair<Int, Int>>, monday: LocalDate): List<Stretch> {
        val a = key(monday); val b = key(monday.plusDays(6))
        return spans.filter { it.first <= b && it.second >= a }.map { (f, l) ->
            fun col(k: Int) = ChronoUnit.DAYS.between(monday, date(k)).toInt()
            Stretch(if (f < a) 0 else col(f), if (l > b) 6 else col(l), f >= a, l <= b)
        }.distinct()
    }
}
