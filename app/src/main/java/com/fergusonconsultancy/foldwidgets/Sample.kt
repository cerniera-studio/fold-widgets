package com.fergusonconsultancy.foldwidgets

import com.cerniera.kit.Forecast
import com.cerniera.kit.Hour
import com.cerniera.kit.Day
import com.cerniera.kit.Coro
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import java.util.Calendar

/**
 * Invented content for drawing widgets without the phone's own (22 Nov 2026): the picker's
 * previews and the size matrix the emulator test draws. While [on], the painters read these
 * instead of the media session, the calendar and the stored forecast, so every preview is drawn by
 * the widget's own painter and can never drift from what a placed widget looks like.
 */
object Sample {
    @Volatile var on = false

    private var art: Bitmap? = null

    private fun artwork(): Bitmap = art ?: Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).also { b ->
        val cv = Canvas(b)
        cv.drawRect(0f, 0f, 512f, 512f, Paint().apply {
            shader = LinearGradient(0f, 0f, 512f, 512f, intArrayOf(0xFF2E3A66.toInt(), 0xFF7A4F7E.toInt(), 0xFFD98A5B.toInt()), null, Shader.TileMode.CLAMP)
        })
        cv.drawCircle(300f, 210f, 92f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF1D9B5.toInt() })
        art = b
    }

    fun music(c: Context): NowPlaying = NowPlaying(
        pkg = c.packageName, app = "Player", icon = null,
        title = if (long) "The Midnight Organ Fight" else "Evening Light", artist = if (long) "Frightened Rabbit" else "The Quiet Hours", album = if (long) "Quietly Now!" else "Long Shadows", art = artwork(), accent = 0xFFE0A77A.toInt(),
        playing = false, position = 84_000L, updated = 0L, speed = 1f, duration = 240_000L, actions = 0L, open = null)

    /** Longer words than the usual samples', for the pictures that prove nothing is cut (24 Dec 2026). */
    @Volatile var long = false

    /** As on the day it is first placed: neither the calendar nor the player allowed yet (24 Dec 2026). */
    @Volatile var locked = false

    /** The face a sample Momento shows. */
    @Volatile var face = Kind.AGENDA

    fun place() = if (long) Place("West Yorkshire", 53.8, -1.55) else Place("Lisbon", 38.72, -9.14)

    /**
     * Coro (23 Dec 2026): an invented wet day for the test's pictures, as "now=9;10-11:80,16-19:80" (the
     * hours not named are 5%), and the clock set to ten past that hour. Null: the usual dry one.
     */
    @Volatile var wet: String? = null

    /** The time the painters draw at: a wet day's own hour while one is set, else now. */
    fun now(): Long {
        val spec = wet?.takeIf { on } ?: return System.currentTimeMillis()
        return Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, spec.substringAfter("now=").substringBefore(";").toInt()); set(Calendar.MINUTE, 10)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun wetForecast(spec: String): Forecast {
        val at = now(); val n = 48
        val midnight = Calendar.getInstance().apply { timeInMillis = at; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0) }.timeInMillis
        val chance = IntArray(n) { 5 }
        spec.substringAfter(";").split(",").forEach { part ->
            val (span, pc) = part.split(":")
            for (i in span.substringBefore("-").toInt()..span.substringAfter("-").toInt()) chance[i] = pc.toInt()
        }
        val code = IntArray(n) { if (chance[it] >= 50) 61 else 2 }
        val day = BooleanArray(n) { it % 24 in 8..15 }
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        val offset = java.util.TimeZone.getDefault().getOffset(midnight)
        val time = List(n) { iso.format(java.util.Date(midnight + offset + it * 3_600_000L)) }
        val i0 = spec.substringAfter("now=").substringBefore(";").toInt()
        val sky = Coro.Hours(time, chance, DoubleArray(n) { if (chance[it] >= 50) 0.8 else 0.0 }, code, day, code[i0], i0, offset / 1000, at)
        val dry = dryForecast()
        return Forecast(temp = if (long) 13.0 else 7.0, code = code[i0], day = day[i0], high = 10.0, low = 3.0,
            hours = (i0 + 1..i0 + 10).map { Hour("%02d".format(it % 24), 7.0 + it % 3, code[it], day[it], it % 24, chance[it]) }, fetched = at, days = dry.days,
            feels = dry.feels, humidity = dry.humidity, wind = dry.wind, windDir = dry.windDir, pressure = dry.pressure, uv = dry.uv,
            visibility = dry.visibility, dew = dry.dew,
            sunrise = dry.sunrise, sunset = dry.sunset, nextSunrise = dry.nextSunrise, aqi = dry.aqi, pollen = dry.pollen, sky = sky)
    }

    fun forecast(): Forecast = wet?.let { wetForecast(it) } ?: dryForecast()

    private fun dryForecast(): Forecast {
        val hours = (0 until 8).map { i -> val h = (9 + i) % 24; Hour("$h:00", 7.0 + i % 3, if (i % 3 == 0) 3 else 1, true, h, if (i == 4) 40 else null) }
        val cal = Calendar.getInstance()
        val f = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val days = (0 until 8).map { i -> val d = f.format(cal.time); cal.add(Calendar.DAY_OF_YEAR, 1); Day(d, listOf(1, 3, 61, 2, 0, 3, 80, 1)[i], 9.0 + i % 4, 2.0 + i % 3, if (i % 3 == 2) (if (long) 76 else 60) else null) }
        return Forecast(temp = 8.0, code = 2, day = true, high = 10.0, low = 3.0, hours = hours, fetched = System.currentTimeMillis(), days = days,
            feels = 5.0, humidity = 81, wind = 12.0, windDir = 240, pressure = 1012.0, uv = 0.0, visibility = 18000.0, dew = 4.0,
            sunrise = "2026-12-23T08:05", sunset = "2026-12-23T15:54", nextSunrise = "2026-12-24T08:05", aqi = 45, pollen = "Grass" to 0.0)
    }

    /** Which invented calendar: the usual one, or one of Campata's scenes for the test's pictures. */
    enum class Scene { USUAL, RUNNING, AHEAD, CLEAR }
    @Volatile var scene = Scene.USUAL

    fun agenda(): List<Occurrence> {
        val today = Calendar.getInstance()
        fun at(dayOffset: Int, h: Int, m: Int) = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, dayOffset); set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m) }
        fun whose(colour: Int) = when (colour) { 0xFF3E9C6A.toInt() -> "Work"; 0xFFD9A441.toInt() -> "Personal"; 0xFFD7262E.toInt() -> "Sport"; else -> "Family" }
        fun ev(id: Long, title: String, d: Int, h: Int, m: Int, mins: Int, colour: Int, place: String = "", allDay: Boolean = false): Occurrence {
            val b = at(d, h, m)
            return Occurrence(id, title, b.timeInMillis, b.timeInMillis + mins * 60_000L, allDay, colour, Agenda.dayKey(b), place, source = whose(colour))
        }
        /** Something lasting [days] days from [d]; all day unless it starts at an hour. */
        fun span(id: Long, title: String, d: Int, days: Int, colour: Int, from: Int = -1): Occurrence {
            val b = at(d, maxOf(from, 0), 0); val e = at(d + days - 1, 17, 0)
            val first = Agenda.dayKey(b)
            return Occurrence(id, title, b.timeInMillis, e.timeInMillis, from < 0, colour, maxOf(first, Agenda.dayKey(today)), "", -1L, first, Agenda.dayKey(e), true, whose(colour))
        }
        val green = 0xFF3E9C6A.toInt(); val gold = 0xFFD9A441.toInt(); val red = 0xFFD7262E.toInt()
        val blue = 0xFF5C8FD6.toInt()
        return when (scene) {
            Scene.CLEAR -> emptyList()
            // Ten days' leave on its third day, a trip inside it, an evening past midnight
            Scene.RUNNING -> listOf(
                span(21, "Annual leave", -2, 10, green),
                ev(22, "Dentist", 0, 23, 30, 25, gold, "High Street"),
                ev(23, "Night train", 1, 22, 0, 480, red, "Platform 4"),
                span(24, "Lisbon", 2, 3, blue),
                ev(25, "Dinner by the river", 3, 19, 30, 120, gold),
                ev(26, "Team stand-up", 9, 9, 30, 15, red, "Studio"))
            // Leave still to come, a conference with hours, and a rota running past the days looked at
            Scene.AHEAD -> listOf(
                ev(31, "Team stand-up", 0, 23, 30, 15, green, "Studio"),
                span(32, "Compliance conference", 1, 3, red, from = 9),
                ev(33, "Lunch with Sam", 2, 13, 0, 60, gold, "The Garden Café"),
                span(34, "Annual leave", 5, 10, green),
                ev(35, "Concert in the park", 6, 16, 30, 120, red),
                span(36, "On call", 8, 20, blue),
                ev(37, "Dentist", 9, 9, 0, 30, gold))
            Scene.USUAL -> listOf(
            ev(1, "Team stand-up", 0, 23, 30, 15, green, "Studio"),
            ev(2, "Lunch with Sam", 1, 13, 0, 60, gold, "The Garden Café"),
            ev(3, "Bank holiday", 1, 0, 0, 1440, green, allDay = true),
            ev(4, "Five-a-side", 1, 18, 30, 60, red, "Sports centre"),
            ev(5, "Dentist", 2, 9, 0, 30, gold),
            ev(6, "Concert in the park", 3, 16, 30, 120, red),
            // The concert and the dinner fall inside a long weekend (19 Dec 2026, Campata)
            span(7, "Long weekend", 3, 4, blue),
            ev(8, "Dinner by the river", 4, 19, 30, 120, gold))
        }.sortedWith(compareBy<Occurrence> { it.day }.thenBy { !it.allDay }.thenBy { it.begin })
    }
}
