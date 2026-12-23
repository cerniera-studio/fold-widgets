package com.fergusonconsultancy.foldwidgets

import com.cerniera.kit.Surface
import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.provider.CalendarContract
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** One occurrence of an event. All-day events are kept on their own calendar day. */
class Occurrence(val eventId: Long, val title: String, val begin: Long, val end: Long, val allDay: Boolean, val colour: Int, val day: Int, val location: String = "", val calendar: Long = -1L,
    /** Its first and last days, and whether it is long enough to be drawn as a span (Campata, 19 Dec 2026). */
    val first: Int = day, val last: Int = day, val span: Boolean = false)

object Agenda {
    const val DAYS = 14

    fun allowed(c: Context) = Sample.on || c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** A day as a number that sorts, yyyymmdd. */
    fun dayKey(cal: Calendar) = cal.get(Calendar.YEAR) * 10000 + (cal.get(Calendar.MONTH) + 1) * 100 + cal.get(Calendar.DAY_OF_MONTH)

    /**
     * Everything from now to [DAYS] days ahead, in order, past events dropped. For widget [id], only
     * its chosen calendars and only as many days as it is set to show; declined invitations are
     * left out unless settings keep them (5 Nov 2026).
     */
    fun ahead(c: Context, id: Int? = null): List<Occurrence> {
        val all = everything(c)
        if (id == null) return all
        val cals = AgendaOptions.calendars(c, id)
        val last = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, AgendaOptions.days(c, id) - 1) }.let { dayKey(it) }
        return all.filter { (cals == null || it.calendar in cals) && it.day <= last }
    }

    /** The last day widget [id] looks at. */
    fun lastDay(c: Context, id: Int): Int = Campata.key(java.time.LocalDate.now().plusDays(AgendaOptions.days(c, id) - 1L))

    private fun everything(c: Context): List<Occurrence> {
        if (Sample.on) return Sample.agenda()
        if (!allowed(c)) return emptyList()
        val now = System.currentTimeMillis()
        val start = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val from = start.timeInMillis - 86_400_000L  // all-day events are stored in UTC, so look a day back
        val to = start.timeInMillis + DAYS * 86_400_000L
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from); ContentUris.appendId(it, to)
        }.build()
        val cols = arrayOf(
            CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        )
        val hideDeclined = AgendaOptions.hideDeclined(c)
        val out = ArrayList<Occurrence>()
        val zone = java.time.ZoneId.systemDefault()
        val today = dayKey(Calendar.getInstance())
        runCatching {
            c.contentResolver.query(uri, cols, "${CalendarContract.Instances.VISIBLE} = 1", null, "${CalendarContract.Instances.BEGIN} ASC")?.use { cur ->
                while (cur.moveToNext()) {
                    if (hideDeclined && cur.getInt(8) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                    val allDay = cur.getInt(4) == 1
                    val begin = cur.getLong(2); val end = cur.getLong(3)
                    val d = Campata.days(begin, end, allDay, zone)
                    val first = Campata.key(d.first); val last = Campata.key(d.last)
                    if (if (allDay) last < today else end <= now) continue
                    // One that began before today and runs on belongs to today
                    out += Occurrence(cur.getLong(0), cur.getString(1)?.takeIf { it.isNotBlank() } ?: "Busy", begin, end, allDay,
                        cur.getInt(5) or 0xFF000000.toInt(), maxOf(first, today), cur.getString(6)?.trim().orEmpty(), cur.getLong(7), first, last, d.span)
                }
            }
        }
        return out
            .sortedWith(compareBy<Occurrence> { it.day }.thenBy { !it.allDay }.thenBy { it.begin })
    }

    /** The moment the agenda next changes on its own: an event's start (so "Now" comes with it) or end, or midnight. */
    fun nextChange(c: Context): Long {
        val midnight = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 5)
        }.timeInMillis
        return Campata.nextChange(System.currentTimeMillis(), midnight, ahead(c).filter { !it.allDay }.map { it.begin to it.end })
    }

    fun openDay(c: Context, millis: Long): Intent = Intent(Intent.ACTION_VIEW)
        .setData(CalendarContract.CONTENT_URI.buildUpon().appendPath("time").also { ContentUris.appendId(it, millis) }.build())
        .also { AgendaOptions.app(c)?.let(it::setPackage) }

    fun openEvent(c: Context, o: Occurrence): Intent = Intent(Intent.ACTION_VIEW)
        .setData(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, o.eventId))
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, o.begin)
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, o.end)
        .also { AgendaOptions.app(c)?.let(it::setPackage) }

    /** One of the phone's calendars, as settings lists it. */
    class Cal(val id: Long, val name: String, val account: String, val colour: Int)

    /** Every calendar the phone shows, grouped by account. */
    fun calendars(c: Context): List<Cal> {
        if (!allowed(c)) return emptyList()
        val out = ArrayList<Cal>()
        runCatching {
            c.contentResolver.query(CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                    CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.CALENDAR_COLOR),
                "${CalendarContract.Calendars.VISIBLE} = 1", null, null)?.use { cur ->
                while (cur.moveToNext()) out += Cal(cur.getLong(0), cur.getString(1)?.takeIf { it.isNotBlank() } ?: "Calendar",
                    cur.getString(2).orEmpty(), cur.getInt(3) or 0xFF000000.toInt())
            }
        }
        return out.sortedWith(compareBy<Cal> { it.account.lowercase() }.thenBy { it.name.lowercase() })
    }
}

/**
 * What each agenda shows (5 Nov 2026): its calendars and how far ahead, per widget, so one agenda
 * can carry the fixtures and another the week's plans. Declined invitations and the calendar app a
 * tap opens are set once for every agenda and month.
 */
object AgendaOptions {
    val RANGES = listOf(1 to "Today", 3 to "3 days", 7 to "A week", Agenda.DAYS to "2 weeks")

    /** The widget's calendars, or null for every calendar (also for calendars added later). */
    fun calendars(c: Context, id: Int): Set<Long>? =
        Prefs.of(c).getStringSet("agenda_cals_$id", null)?.mapNotNull { it.toLongOrNull() }?.toSet()

    fun setCalendar(c: Context, id: Int, cal: Long, on: Boolean) {
        val every = Agenda.calendars(c).map { it.id }.toSet()
        val now = (calendars(c, id) ?: every).toMutableSet().apply { if (on) add(cal) else remove(cal) }
        Prefs.of(c).edit().apply {
            if (now.containsAll(every)) remove("agenda_cals_$id") else putStringSet("agenda_cals_$id", now.map { it.toString() }.toSet())
        }.apply()
    }

    fun days(c: Context, id: Int): Int = Prefs.of(c).getInt("agenda_days_$id", Agenda.DAYS)
    fun setDays(c: Context, id: Int, n: Int) = Prefs.of(c).edit().putInt("agenda_days_$id", n).apply()

    fun hideDeclined(c: Context): Boolean = Prefs.of(c).getBoolean("agenda_hide_declined", true)
    fun setHideDeclined(c: Context, on: Boolean) = Prefs.of(c).edit().putBoolean("agenda_hide_declined", on).apply()

    const val SAMSUNG = "com.samsung.android.calendar"
    const val GOOGLE = "com.google.android.calendar"

    /** The calendar app taps open, or null for the phone's default. A removed app falls back. */
    fun app(c: Context): String? = Prefs.of(c).getString("agenda_app", null)?.takeIf { installed(c, it) }
    fun setApp(c: Context, pkg: String?) = Prefs.of(c).edit().apply { if (pkg == null) remove("agenda_app") else putString("agenda_app", pkg) }.apply()
    fun installed(c: Context, pkg: String) = c.packageManager.getLaunchIntentForPackage(pkg) != null
}

/**
 * The agenda. The date heads it, the day number in Italiana; then the days ahead, each named in
 * small tracked capitals in the finish's light, each event a line with its calendar's colour as a
 * bar, its time and its title.
 *
 * Optimised for 4x3, 5x3, 4x4 and 5x4 on the cover screen (31 Oct). The type keeps one size at every
 * span, as Samsung's own agenda does, so a bigger widget shows more rather than shows it larger.
 * From four rows tall each event gains a second line, its time range and place. Below about
 * 130 dp the month's name, the day headings and the count of the rest fall away.
 */
object AgendaPainter : Painter {

    override fun paint(c: Context, id: Int, canvas: Canvas, s: Surface, spec: Spec): Scene {
        val now = System.currentTimeMillis()
        val hits = ArrayList<Hit>()
        hits += Hit(RectF(0f, 0f, s.w, s.h), Act.Open(intent = Agenda.openDay(c, now)), "Open calendar")
        // One line an event, no list to scroll: the smallest, the strips, and a column too thin for more
        val bare = spec.size == SizeClass.MICRO || spec.strip && s.h < 130f || minOf(s.w, s.h) < 130f
        val wide = s.w > s.h * 1.55f && s.w >= 240f
        val tall = s.h >= 330f
        val p = spec.pad

        // The date
        val cal = Calendar.getInstance()
        val num = cal.get(Calendar.DAY_OF_MONTH).toString()
        // Wide (22 Nov 2026): the left column was the date in its corner over an empty band. Now it is
        // a calendar page: the day's figure as large as the column allows, the day and month beneath
        val pageSize = if (wide) ((s.w * 0.34f - 2 * p) * 0.62f).coerceIn(34f, minOf(110f, (s.h - 2 * p) * 0.55f)) else 0f
        val numP = c.ink(if (wide && !bare) pageSize else if (tall) 42f else if (bare) 26f else 34f, s.ink(p + 20f, p + 18f), display = true)
        canvas.textTop(num, p, p, numP)
        val capNum = capHeight(numP)
        val numW = numP.measureText(num)
        val tx = p + numW + 10f
        val headW = (if (wide) s.w * 0.34f else s.w - p) - tx
        val dayP = c.ink(if (bare) 13f else 15f, s.ink(tx + 30f, p + 6f), 600)
        val monthP = c.meta(s.muted(tx + 30f, p + capNum), 1f, 13f)
        // The day in full where it fits, else its short name: never cut ("Wedne…")
        fun weekday(room: Float): String = SimpleDateFormat("EEEE", Locale.getDefault()).format(cal.time).takeIf { dayP.measureText(it) <= room }
            ?: fit(SimpleDateFormat("EEE", Locale.getDefault()).format(cal.time), dayP, room)
        if (bare) canvas.drawText(weekday(headW), tx, p + capNum, dayP)
        else if (wide) {
            val colW = s.w * 0.34f - p - 8f
            val y0 = p + capNum + 14f
            canvas.textTop(weekday(colW), p, y0, dayP)
            canvas.textTop(fit(SimpleDateFormat("MMMM", Locale.getDefault()).format(cal.time), monthP, colW), p, y0 + dayP.textSize * 1.35f, monthP)
        } else {
            canvas.textTop(weekday(headW), tx, p + 1f, dayP)
            canvas.drawText(fit(SimpleDateFormat("MMMM", Locale.getDefault()).format(cal.time), monthP, headW), tx, p + capNum, monthP)
        }
        val headBottom = p + capNum

        if (!Agenda.allowed(c)) {
            val noteP = c.ink(13f, s.muted(s.w / 2, headBottom + 30f), 450)
            canvas.textTop(fit("Tap to show your calendar", noteP, s.w - 2 * p), p, headBottom + 22f, noteP)
            hits[0] = Hit(RectF(0f, 0f, s.w, s.h), Act.Open(intent = Intent(c, SettingsActivity::class.java)), "Allow calendar access")
            return Scene(hits)
        }

        // The days ahead
        val x0 = if (wide) s.w * 0.34f + 8f else p
        var y = if (wide) p + 2f else headBottom + (if (bare) 12f else 18f)
        val listW = s.w - x0 - p
        val events = Agenda.ahead(c, id)
        val timeP = c.ink(14.5f, s.ink(x0 + 30f, y), 600)
        val titleP = c.ink(14.5f, s.ink(x0 + listW / 2, y), 450)
        val detailP = c.meta(s.muted(x0 + listW / 2, y))
        val fmt = android.text.format.DateFormat.getTimeFormat(c)
        val widest = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 22); set(Calendar.MINUTE, 58) }
        val timeW = timeP.measureText(fmt.format(widest.time)) + 8f
        val rowH = if (tall) 40f else 27f
        val bottom = s.h - p
        val todayKey = Agenda.dayKey(Calendar.getInstance())

        if (events.isEmpty()) {
            val emptyP = c.statement(s.ink(x0 + listW / 2, y + 12f))
            val (statement, note) = Campata.clear(AgendaOptions.days(c, id))
            // On two lines where one would run into the margin
            val lead = emptyP.textSize * 1.2f
            val said = wrap(statement, emptyP, listW, 2)
            said.forEachIndexed { i, l -> canvas.textTop(l, x0, y + 4f + i * lead, emptyP) }
            val noteP = c.ink(13f, s.muted(x0 + listW / 2, y + 34f), 450)
            if (note != null) canvas.textTop(note, x0, y + 4f + (said.size - 1) * lead + emptyP.textSize * 1.3f, noteP)
            return Scene(hits)
        }

        // The days ahead scroll (1 Nov): the date stays in the picture, and
        // each day heading and event is a row of its own in a scrolling list laid over the glass
        if (!bare) return Scene(hits, listTop = y - 4f)

        // The smallest agenda doesn't scroll: one line an event, as many as fit, the weekday standing in
        // for the day headings. A span's words go first as it shrinks; its line stays (Campata)
        val rows = rows(c, id, events, headings = false)
        val px = 1.1f / s.hairline
        val left = x0 + laneRoom(x0, lanes(rows), if (wide) s.w * 0.34f + 3f else 5f)
        // Too thin for a title beside its time (23 Dec 2026: "Te…"): the title takes the line beneath, the full width
        val stacked = s.w - p - (left + 11f + timeW) < 64f
        for ((i, r) in rows.withIndex()) {
            val o = r.event ?: continue
            val thisRow = if (stacked) 38f else if (o.allDay) 27f else rowH
            if (y + (if (stacked) 28f else thisRow) > bottom + 2f) break
            val after = rows.getOrNull(i + 1)?.event
            val lastShown = after != null && y + thisRow + (if (stacked) 28f else if (after.allDay) 27f else rowH) > bottom + 2f
            val firstMid = y + 9f
            val detailed = tall && !o.allDay && !stacked
            val barEnd = if (detailed || stacked) 32f else 17f
            canvas.save(); canvas.translate(0f, y)
            // The last row there is room for: a line that runs on fades rather than being cut
            bars(canvas, left, r, o, barEnd, thisRow, px, fade = lastShown)
            canvas.restore()
            val tx0 = left + 11f
            val time = when {
                o.day != todayKey -> Campata.date(o.day).format(java.time.format.DateTimeFormatter.ofPattern("EEE", Locale.getDefault()))
                o.allDay -> ""
                o.begin <= now -> "Now"
                else -> fmt.format(java.util.Date(o.begin))
            }
            // Timed events: the time, then the title. All-day: the title alone, as Samsung's does
            val titleX = if (time.isEmpty() || stacked) tx0 else tx0 + timeW
            val timeText = if (stacked && time.isEmpty()) "Today" else time
            if (timeText.isNotEmpty()) {
                timeP.color = s.ink(tx0, firstMid)
                canvas.drawText(fit(timeText, timeP, timeW), tx0, firstMid + capHeight(timeP) / 2, timeP)
            }
            titleP.color = s.ink(titleX + 30f, firstMid)
            val width = s.w - p - titleX
            canvas.drawText(fit(o.title, titleP, width), titleX, firstMid + (if (stacked) 16f else 0f) + capHeight(titleP) / 2, titleP)
            if (!stacked) spanWords(o, detailed).firstOrNull { titleP.measureText(o.title) + GAP + detailP.measureText("·  $it") <= width }?.let {
                detailP.color = s.muted(titleX + 30f, firstMid)
                canvas.drawText("·  $it", titleX + titleP.measureText(o.title) + GAP, firstMid + capHeight(titleP) / 2, detailP)
            }
            if (detailed) {
                detailP.color = s.muted(titleX + 30f, firstMid + 17f)
                canvas.drawText(detail(c, o, detailP, width), titleX, firstMid + 17f + capHeight(detailP) / 2, detailP)
            }
            if (hits.size < 12) hits += Hit(RectF(left - 4f, y - 3f, s.w, y + thisRow - 3f), Act.Open(intent = Agenda.openEvent(c, o)), o.title)
            y += thisRow
        }
        return Scene(hits)
    }

    /** A row of the agenda: a day's heading or an event, with the pieces of any span's line that pass it. */
    class Row(val day: Int, val first: Boolean, val event: Occurrence?, val rails: List<Campata.Rail>)

    /** [events] as rows, each day headed if [headings], and the spans' lines worked out through them. */
    fun rows(c: Context, id: Int, events: List<Occurrence> = Agenda.ahead(c, id), headings: Boolean = true): List<Row> {
        val list = ArrayList<Triple<Int, Boolean, Occurrence?>>()
        var last = -1
        for (o in events) {
            if (headings && o.day != last) { list += Triple(o.day, last == -1, null); last = o.day }
            list += Triple(o.day, false, o)
        }
        val rails = Campata.rails(list.map { (d, _, o) -> Campata.Item(d, o?.takeIf { it.span }?.last, o?.colour ?: 0) }, Agenda.lastDay(c, id), if (headings) Campata.LANES else 1)
        return list.mapIndexed { i, (d, f, o) -> Row(d, f, o, rails[i]) }
    }

    /** How many lines run side by side at most in [rows]: none in an ordinary week. */
    fun lanes(rows: List<Row>) = rows.maxOfOrNull { r -> r.rails.maxOfOrNull { it.lane + 1 } ?: 0 } ?: 0

    /** How far the rows step in so the outermost of [lanes] lines keeps clear of [least], the glass's edge or the date. */
    private fun laneRoom(x0: Float, lanes: Int, least: Float) =
        if (lanes == 0) 0f else (least - (x0 - 7f - (lanes - 1) * 4.5f)).coerceAtLeast(0f)

    private const val BAR = 3f
    private const val LINE = 1.5f

    /**
     * An event's colour bar, and the spans' lines past it (19 Dec 2026, Campata). Each row is a picture of
     * its own, so a line is drawn to the row's very edges, [height] dp tall, and the pieces meet. A span
     * stands its own bar in the margin, where its line then runs: the deck, with what falls inside it on
     * the inner side; its title keeps its place. Everything upright is set on whole pixels ([px] a dp).
     */
    private fun bars(cv: Canvas, x0: Float, r: Row, o: Occurrence?, barEnd: Float, height: Float, px: Float, fade: Boolean = false) {
        fun snap(v: Float) = Math.round(v * px) / px
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val own = r.rails.firstOrNull { it.part == Campata.Part.START }
        if (o != null && own == null) cv.drawRoundRect(RectF(x0, 1f, x0 + BAR, barEnd), 1.5f, 1.5f, paint.apply { color = o.colour })
        for (rail in r.rails) {
            val left = snap(x0 - 7f - rail.lane * 4.5f)
            val mid = left + BAR / 2
            val wide = maxOf(1f, Math.round(LINE * px).toFloat()) / px
            val a = snap(mid - wide / 2); val b = a + wide
            val quiet = (rail.colour and 0x00FFFFFF) or (0xB8 shl 24)
            val gone = rail.colour and 0x00FFFFFF
            val past = height + 2f   // clipped by the row's own edge, so no soft pixel shows at a join
            paint.shader = null
            when (rail.part) {
                Campata.Part.START -> {
                    // The bar stands beside its title as any event's does, then draws in to the line
                    val neck = barEnd + 7f
                    val shape = android.graphics.Path().apply {
                        moveTo(left, 1f + BAR / 2)
                        arcTo(RectF(left, 1f, left + BAR, 1f + BAR), 180f, 180f)
                        lineTo(left + BAR, barEnd - 2f)
                        cubicTo(left + BAR, barEnd + 2f, b, barEnd + 2f, b, neck)
                        lineTo(b, past); lineTo(a, past); lineTo(a, neck)
                        cubicTo(a, barEnd + 2f, left, barEnd + 2f, left, barEnd - 2f)
                        close()
                    }
                    paint.shader = android.graphics.LinearGradient(0f, barEnd - 2f, 0f, if (fade) height else neck, rail.colour, if (fade) gone else quiet, android.graphics.Shader.TileMode.CLAMP)
                    cv.drawPath(shape, paint)
                }
                Campata.Part.THROUGH, Campata.Part.OPEN -> {
                    if (fade || rail.part == Campata.Part.OPEN)
                        paint.shader = android.graphics.LinearGradient(0f, 0f, 0f, height, quiet, gone, android.graphics.Shader.TileMode.CLAMP)
                    else paint.color = quiet
                    cv.drawRect(a, -2f, b, past, paint)
                }
                Campata.Part.END -> {
                    // It closes on a point, the bar's own width, level with the foot of the last event inside
                    paint.color = quiet
                    cv.drawRect(a, -2f, b, barEnd - BAR / 2, paint)
                    paint.color = rail.colour
                    cv.drawCircle(mid, barEnd - BAR / 2, BAR / 2, paint)
                }
            }
        }
        paint.shader = null
    }

    /** What a span says after its title; nothing where the line beneath ([detailed]) already names its end. */
    private fun spanWords(o: Occurrence, detailed: Boolean): List<String> =
        if (!o.span || detailed) emptyList()
        else Campata.words(Campata.date(o.first), Campata.date(o.last), java.time.LocalDate.now())

    /** Between a title and a span's words. */
    private const val GAP = 6f

    /** A title's lines and, for a span, its words and the line (from 0) they stand on. */
    class Title(val lines: List<String>, val words: String? = null, val on: Int = 0) { val count get() = maxOf(lines.size, on + 1) }

    /** The measures the scrolling list shares with the widget. */
    class RowStyle(val x0: Float, val tall: Boolean, val timeW: Float, val margin: Float, val roomy: Boolean = true) {
        val labelH = 11f + 9f
        /** A title set on [lines] lines adds a line's height to the row (27 Nov 2026). */
        fun height(o: Occurrence?, first: Boolean, lines: Int = 1) =
            if (o == null) labelH + (if (first) 0f else 9f) else (if (o.allDay) 27f else if (tall) 40f else 27f) + TITLE_LEAD * (lines.coerceIn(1, 3) - 1)
    }

    /** Height of a second title line. */
    const val TITLE_LEAD = 17f

    private fun titlePaint(c: Context, colour: Int) = c.ink(14.5f, colour, 450)

    /**
     * An event's title on up to two lines of whole words, in a row [width] dp wide (27 Nov 2026). It had
     * been one line cut at about fifteen characters ("Arsenal vs Bourn…") with room for a second
     * beneath it: the widget audit's agenda fault.
     */
    fun setTitle(c: Context, st: RowStyle, o: Occurrence, width: Float): Title {
        val titleX = if (o.allDay) st.x0 + 11f else st.x0 + 11f + st.timeW
        val room = (width - st.margin - titleX).coerceAtLeast(20f)
        val tp = titlePaint(c, 0)
        val lines = wrap(o.title, tp, room, 2)
        // A span's words (Campata): after the title where they fit, fuller words first; else on a line
        // beneath it (beneath two lines only where the widget is tall enough to spare it); else left to the line down the margin
        val words = spanWords(o, st.tall && !o.allDay)
        if (words.isEmpty()) return Title(lines)
        val wp = c.meta(0)
        val used = tp.measureText(lines.last()) + GAP
        words.firstOrNull { used + wp.measureText("·  $it") <= room }?.let { return Title(lines, "·  $it", lines.size - 1) }
        if (lines.size == 1 || st.roomy) words.firstOrNull { wp.measureText(it) <= room }?.let { return Title(lines, it, lines.size) }
        return Title(lines)
    }

    /** A row as it is read aloud: the title, and for a span how long it lasts. */
    fun spoken(o: Occurrence) = listOfNotNull(o.title, spanWords(o, false).firstOrNull()).joinToString(", ")

    /**
     * The line beneath a timed event: when it ends and where, never its start again (the start
     * already leads the row in bold; the audit found it said twice, the second time cut off).
     */
    fun detail(c: Context, o: Occurrence): String = until(c, o) + if (o.location.isNotEmpty()) "  ·  ${o.location}" else ""

    private fun until(c: Context, o: Occurrence): String {
        val time = android.text.format.DateFormat.getTimeFormat(c).format(java.util.Date(o.end))
        // Past midnight it names the day as well (19 Dec 2026): "Until Sun 06:00"
        return Campata.until(o.end, time, Campata.date(o.day), java.time.ZoneId.systemDefault())
    }

    /** [detail] in [width]: the place ends on a whole word, or is left out when not one word of it fits. */
    private fun detail(c: Context, o: Occurrence, p: android.text.TextPaint, width: Float): String {
        val until = until(c, o)
        val line = fitWords(detail(c, o), p, width)
        return if (line.length > until.length + 5 || o.location.isEmpty()) line else fitWords(until, p, width)
    }

    /** [s] cut at a whole word, with an ellipsis, to [width]; one long word is cut as before. */
    private fun fitWords(s: String, p: android.text.TextPaint, width: Float): String = wrap(s, p, width, 1).firstOrNull() ?: ""

    /** [k]: the scale [s] is measured at. [detailed]: Agenda · Detailed gives every timed event its range and place; Agenda · List never does (1 Nov). */
    fun rowStyle(c: Context, s: Surface, k: Float, detailed: Boolean, rows: List<Row>): RowStyle {
        val wide = s.w > s.h * 1.55f && s.w >= 240f
        val p = Spec.of(s, k).pad
        val fmt = android.text.format.DateFormat.getTimeFormat(c)
        val widest = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 22); set(Calendar.MINUTE, 58) }
        val timeW = c.ink(14.5f, 0, 600).measureText(fmt.format(widest.time)) + 8f
        val x0 = if (wide) s.w * 0.34f + 8f else p
        return RowStyle(x0 + laneRoom(x0, lanes(rows), if (wide) s.w * 0.34f - 2f else 7f), detailed, timeW, p, s.h >= 220f)
    }

    /** A day heading row: TODAY, TOMORROW, MON 2 NOV. */
    fun paintDay(c: Context, cv: Canvas, s: Surface, st: RowStyle, r: Row, sampleY: Float) {
        val day = r.day; val first = r.first
        bars(cv, st.x0, r, null, st.height(null, first), st.height(null, first), 1.1f / s.hairline)
        val labelP = c.label(s.accent(s.w / 2, sampleY))
        cv.textTop(dayName(day), st.x0, if (first) 0f else 9f, labelP)
    }

    /** One event as a row of the scrolling list, [width] dp wide. */
    fun paintEvent(c: Context, cv: Canvas, s: Surface, st: RowStyle, r: Row, o: Occurrence, width: Float, sampleY: Float) {
        val p = st.margin
        val now = System.currentTimeMillis()
        val fmt = android.text.format.DateFormat.getTimeFormat(c)
        val firstMid = 9f
        val detailed = st.tall && !o.allDay
        val title = setTitle(c, st, o, width)
        val lines = title.lines
        val extra = TITLE_LEAD * (title.count - 1)
        bars(cv, st.x0, r, o, extra + if (detailed) 32f else 17f, st.height(o, false, title.count), 1.1f / s.hairline)
        val tx0 = st.x0 + 11f
        val time = when { o.allDay -> ""; o.begin <= now -> "Now"; else -> fmt.format(java.util.Date(o.begin)) }
        val titleX = if (time.isEmpty()) tx0 else tx0 + st.timeW
        if (time.isNotEmpty()) {
            val timeP = c.ink(14.5f, s.ink(tx0, sampleY), 600)
            cv.drawText(fit(time, timeP, st.timeW), tx0, firstMid + capHeight(timeP) / 2, timeP)
        }
        val titleP = titlePaint(c, s.ink(titleX + 30f, sampleY))
        lines.forEachIndexed { i, l -> cv.drawText(l, titleX, firstMid + i * TITLE_LEAD + capHeight(titleP) / 2, titleP) }
        title.words?.let {
            val x = if (title.on < lines.size) titleX + titleP.measureText(lines[title.on]) + GAP else titleX
            cv.drawText(it, x, firstMid + title.on * TITLE_LEAD + capHeight(titleP) / 2, c.meta(s.muted(x + 20f, sampleY)))
        }
        if (detailed) {
            val detailP = c.meta(s.muted(titleX + 30f, sampleY))
            cv.drawText(detail(c, o, detailP, width - p - titleX), titleX, firstMid + extra + 17f + capHeight(detailP) / 2, detailP)
        }
    }

    /** TODAY, TOMORROW, then MON 2 NOV. */
    private fun dayName(key: Int): String {
        val cal = Calendar.getInstance()
        val today = Agenda.dayKey(cal)
        cal.add(Calendar.DAY_OF_YEAR, 1)
        val tomorrow = Agenda.dayKey(cal)
        return when (key) {
            today -> "TODAY"
            tomorrow -> "TOMORROW"
            else -> {
                val d = Calendar.getInstance().apply { set(key / 10000, (key / 100) % 100 - 1, key % 100) }
                SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(d.time).uppercase()
            }
        }
    }
}
