package com.fergusonconsultancy.foldwidgets

import com.cerniera.kit.text.*
import com.cerniera.kit.Sliver
import com.cerniera.kit.SizeClass
import com.cerniera.kit.Spec
import com.cerniera.kit.Surface
import com.cerniera.kit.lum
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Environment
import android.os.StatFs
import android.provider.CalendarContract
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * The month. Weeks start on Monday. Today is a filled disc in the ink with its number cut out in
 * the ground's colour; days of the neighbouring months fade back; a day with something in your
 * calendar carries a small dot in the finish's light, and a span (Campata, 19 Dec 2026) is one fine
 * line from its first day to its last, broken at each week's end. On the large size the month's name heads it
 * in Italiana. Concentrato: smaller, the weekday initials fall away; smallest, only today is left,
 * its number in Italiana.
 */
object MonthPainter : Painter {

    override fun paint(c: Context, id: Int, canvas: Canvas, s: Surface, spec: Spec): Scene {
        val open = Agenda.openDay(c, System.currentTimeMillis())
        val scene = Scene(listOf(Hit(RectF(0f, 0f, s.w, s.h), Act.Open(intent = open), "Open calendar")))
        if (spec.size == SizeClass.TALL_SLIVER) { rail(c, canvas, s, spec); return scene }
        // Turned sideways (12 Nov), a month too short for its grid keeps its week rather than shrinking
        // to today alone: the month's name, then this week, Monday first, today a filled disc
        if (spec.strip && s.h < 125f && s.w >= 200f) { week(c, canvas, s, spec); return scene }
        if (spec.size == SizeClass.MICRO || minOf(s.w, s.h) < 105f) { today(c, canvas, s); return scene }
        val large = s.w >= 220f && s.h >= 220f
        val k = if (large) minOf(s.w / 256f, s.h / 269f).coerceIn(0.8f, 1.6f) else minOf(s.w / 190f, s.h / 164f).coerceIn(0.62f, 1.5f)
        val p = spec.pad
        val today = Calendar.getInstance()
        var top = p

        // Month · Full is headed by the month's name at every size with room for it; Month ·
        // Compact is the grid alone, at every size (1 Nov: the two looked identical once placed)
        if (Widgets.titled(c, id) && s.h >= 140f) {
            val titleP = c.heading(s.ink(s.w / 2, p + 10f * k), k, 17f)
            canvas.textTop(SimpleDateFormat("MMMM", Locale.getDefault()).format(today.time), p + 2f * k, top, titleP)
            top += capHeight(titleP) + 14f * k
        }

        // The weeks this month touches, Monday first
        val first = (today.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
        val lead = (first.get(Calendar.DAY_OF_WEEK) + 5) % 7      // days of the previous month shown
        val days = today.getActualMaximum(Calendar.DAY_OF_MONTH)
        val rows = (lead + days + 6) / 7
        val start = (first.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, -lead) }
        val end = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, rows * 7) }
        val marks = marks(c, start.timeInMillis, end.timeInMillis)
        val busy = marks.single

        val cw = (s.w - 2 * p) / 7f
        // A tall column (23 Dec 2026): its weeks had been pulled apart to fill the height, with bands of nothing
        // between them. The grid keeps its own proportions on the foot, and today stands above it, large
        if (spec.size == SizeClass.TALL_COLUMN) {
            val want = (s.w - 2 * p) * 0.5f + 56f       // what the day needs above it
            val pitch = (((s.h - p - top - 12f - want) / cw - 0.9f) / rows).coerceIn(1.35f, 2.2f)
            val grid = (rows * pitch + 0.9f) * cw
            val room = s.h - p - grid - top - 12f
            if (room >= 60f) {
                val size = minOf(room * 0.78f, (s.w - 2 * p) * 0.62f)
                val figP = c.ink(size, s.ink(p + size / 2, top + room / 2), display = true)
                val dayP = c.ink(minOf(size * 0.2f, 17f).coerceAtLeast(13f), s.ink(p + 30f, top + room), 600)
                val monP = c.meta(s.muted(p + 30f, top + room), 1f, dayP.textSize * 0.9f)
                val num = today.get(Calendar.DAY_OF_MONTH).toString()
                val b = android.graphics.Rect(); figP.getTextBounds(num, 0, num.length, b)
                val name = SimpleDateFormat("EEEE", Locale.getDefault()).format(today.time)
                val month = SimpleDateFormat("MMMM", Locale.getDefault()).format(today.time)
                val named = !Widgets.titled(c, id)      // Month · Full already has it as its heading
                val words = capHeight(dayP) + (if (named) monP.textSize * 1.5f else 0f)
                val y0 = top + ((room - b.height() - 12f - words) / 2).coerceAtLeast(0f)
                canvas.drawText(num, p - b.left, y0 - b.top, figP)
                canvas.textTop(fit(name, dayP, s.w - 2 * p), p, y0 + b.height() + 12f, dayP)
                if (named) canvas.drawText(fit(month, monP, s.w - 2 * p), p, y0 + b.height() + 12f + words, monP)
                top = s.h - p - grid
            }
        }
        if (minOf(s.w, s.h) >= 130f || spec.size == SizeClass.TALL_COLUMN) {
            val headP = c.label(s.muted(s.w / 2, top + 4f * k), k, 9.5f).apply { textAlign = Paint.Align.CENTER }
            listOf("M", "T", "W", "T", "F", "S", "S").forEachIndexed { i, l -> canvas.textTop(l, p + cw * (i + 0.5f), top, headP) }
            top += capHeight(headP) + 9f * k
        }
        val rh = (s.h - p - top) / rows
        val size = minOf(cw * 0.46f, rh * 0.52f)

        val day = start.clone() as Calendar
        val todayKey = Agenda.dayKey(today)
        // The spans first, beneath the numbers, so today's disc rests on the line as on a deck
        val monday = Campata.date(Agenda.dayKey(start))
        // Beneath its own week: in close rows the line rises nearer its numbers, and today's disc stands in it
        val drop = size * (rh / size * 0.375f).coerceIn(0.72f, 1f)
        fun crossed(key: Int) = marks.spans.any { key in it.first..it.second }
        for (r in 0 until rows) {
            val week = monday.plusDays(r * 7L)
            spans(canvas, s, marks.spans, week, p, cw, top + rh * (r + 0.5f) + drop, size, todayKey) { col -> week.plusDays(col.toLong()).monthValue == today.get(Calendar.MONTH) + 1 }
        }
        for (r in 0 until rows) for (col in 0 until 7) {
            val cx = p + cw * (col + 0.5f)
            val cy = top + rh * (r + 0.5f)
            val key = Agenda.dayKey(day)
            val inMonth = day.get(Calendar.MONTH) == today.get(Calendar.MONTH)
            val label = day.get(Calendar.DAY_OF_MONTH).toString()
            val numP = c.ink(size, if (inMonth) s.ink(cx, cy) else (s.ink(cx, cy) and 0x00FFFFFF) or 0x4D000000, 500)
                .apply { textAlign = Paint.Align.CENTER }
            if (key == todayKey) {
                val ink = s.ink(cx, cy)
                canvas.drawCircle(cx, cy, size * 0.95f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink })
                // The number in the ground's tone: dark on a light disc, light on a dark one
                numP.color = if (lum(ink) > 0.5f) 0xFF15191A.toInt() else Palette.IVORY
                numP.clearShadowLayer()
            }
            canvas.drawText(label, cx, cy + capHeight(numP) / 2, numP)
            if (key in busy && key != todayKey && inMonth) {
                // A day of its own inside a span is a bead on the line
                if (crossed(key)) canvas.drawCircle(cx, spanY(s, cy + drop, size), size * 0.11f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.accent(cx, cy) })
                else canvas.drawCircle(cx, cy + size * 0.95f, size * 0.09f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.accent(cx, cy) })
            }
            day.add(Calendar.DAY_OF_MONTH, 1)
        }
        return scene
    }

    /** A wide, short month: its name, then the seven days of this week with their initials. */
    private fun week(c: Context, canvas: Canvas, s: Surface, spec: Spec) {
        val today = Calendar.getInstance()
        val k = (s.h / 90f).coerceIn(0.75f, 1.3f)
        val p = spec.pad
        val titleP = c.label(s.muted(p + 20f, p + 4f), k, 10f)
        canvas.textTop(SimpleDateFormat("MMMM", Locale.getDefault()).format(today.time).uppercase(), p + 2f * k, p, titleP)
        val top = p + capHeight(titleP) + 8f * k
        val start = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, -((get(Calendar.DAY_OF_WEEK) + 5) % 7)) }
        val end = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, 7) }
        val marks = marks(c, start.timeInMillis, end.timeInMillis)
        val busy = marks.single
        val cw = (s.w - 2 * p) / 7f
        val rowH = s.h - top - p
        val headP = c.label(s.muted(s.w / 2, top), k, 9.5f).apply { textAlign = Paint.Align.CENTER }
        val numY = top + capHeight(headP) + (rowH - capHeight(headP)) / 2f
        val size = minOf(cw * 0.42f, (rowH - capHeight(headP)) * 0.42f)
        val todayKey = Agenda.dayKey(today)
        val day = start.clone() as Calendar
        spans(canvas, s, marks.spans, Campata.date(Agenda.dayKey(start)), p, cw, numY + size * 0.95f + 3f * k, size, todayKey) { true }
        listOf("M", "T", "W", "T", "F", "S", "S").forEachIndexed { i, l ->
            val cx = p + cw * (i + 0.5f)
            canvas.textTop(l, cx, top, headP)
            val key = Agenda.dayKey(day)
            val numP = c.ink(size, s.ink(cx, numY), 500).apply { textAlign = Paint.Align.CENTER }
            if (key == todayKey) {
                val ink = s.ink(cx, numY)
                canvas.drawCircle(cx, numY, size * 0.95f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink })
                numP.color = if (lum(ink) > 0.5f) 0xFF15191A.toInt() else Palette.IVORY
            }
            canvas.drawText(day.get(Calendar.DAY_OF_MONTH).toString(), cx, numY + capHeight(numP) / 2, numP)
            if (key in busy && key != todayKey)
                canvas.drawCircle(cx, (numY + size * 0.95f + 3f * k).let { y -> if (marks.spans.any { key in it.first..it.second }) spanY(s, y, size) else y }, size * 0.09f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.accent(cx, numY) })
            day.add(Calendar.DAY_OF_MONTH, 1)
        }
    }

    /**
     * One column wide (24 Dec 2026): seven columns of days in 60 dp were unreadable. This week stands as a
     * rail instead, Monday at the top, today a filled disc; a day with something in it carries its dot, and a
     * span its line from day to day. Where there is height, today heads it.
     */
    private fun rail(c: Context, cv: Canvas, s: Surface, spec: Spec) {
        val p = spec.pad; val w = s.w - 2 * p; val cx = s.w / 2; val foot = s.h - p
        val now = Calendar.getInstance(); val today = Campata.date(Agenda.dayKey(now))
        val monday = today.minusDays(today.dayOfWeek.value - 1L)
        val zone = java.time.ZoneId.systemDefault()
        val marks = marks(c, monday.atStartOfDay(zone).toInstant().toEpochMilli(), monday.plusDays(7).atStartOfDay(zone).toInstant().toEpochMilli())
        var top = p
        if (s.h >= 270f) {
            val num = "${today.dayOfMonth}"
            val np = c.ink((w * 0.66f).coerceIn(36f, 60f) * (if (s.h >= 330f) 1f else 0.85f), s.ink(cx, p + 20f), display = true)
            val b = android.graphics.Rect(); np.getTextBounds(num, 0, num.length, b)
            cv.drawText(num, cx - b.exactCenterX(), top - b.top, np); top += b.height() + 10f
            val month = SimpleDateFormat("MMMM", Locale.getDefault()).format(now.time)
            val mp = Sliver.line(c, month, s.muted(cx, top), w, listOf(12.5f, 12f, 11.5f, 11f, 10.5f), 600)
            val said = if (mp != null) month else SimpleDateFormat("MMM", Locale.getDefault()).format(now.time)
            val dp = mp ?: c.ink(11.5f, s.muted(cx, top), 600)
            Sliver.centred(cv, said, cx, top + capHeight(dp), dp); top += capHeight(dp) + 11f
            Sliver.rule(cv, s, p, top); top += 6f
        }
        val rh = (foot - top) / 7
        val size = minOf(if (w < 70f) 15f else 17f, rh * 0.52f)
        // The letter and the number keep together on a wider sliver
        val inset = maxOf(1f, (w - 76f) / 2)
        val lx = p + inset + 5f; val nx = s.w - p - inset - size * 0.92f
        // Midway between the letter and the disc
        val mx = (lx + 5f + nx - size * 0.92f) / 2
        val px = 1.1f / s.hairline
        fun y(i: Int) = top + rh * (i + 0.5f)
        // The spans down the middle, from the first of their days here to the last
        val line = Paint(Paint.ANTI_ALIAS_FLAG)
        for (sp in Campata.week(marks.spans, monday)) {
            line.color = s.accent(mx, y(sp.from))
            val t = maxOf(1f, Math.round(1.4f * px).toFloat()) / px; val a = Math.round((mx - t / 2) * px) / px
            cv.drawRect(a, y(sp.from) - (if (sp.opens) 0f else rh * 0.42f), a + t, y(sp.to) + (if (sp.closes) 0f else rh * 0.42f), line)
            if (sp.opens) cv.drawCircle(a + t / 2, y(sp.from), 2.1f, line)
            if (sp.closes) cv.drawCircle(a + t / 2, y(sp.to), 2.1f, line)
        }
        for (i in 0 until 7) {
            val d = monday.plusDays(i.toLong()); val cy = y(i); val isToday = d == today
            val lp = c.ink(11.5f, if (isToday) s.ink(lx, cy) else s.muted(lx, cy), 600)
            Sliver.centred(cv, "MTWTFSS"[i].toString(), lx, cy + capHeight(lp) / 2, lp)
            val np = c.ink(size, if (d < today) s.muted(nx, cy) else s.ink(nx, cy), 600)
            if (isToday) {
                val ink = s.ink(nx, cy)
                cv.drawCircle(nx, cy, size * 0.92f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink })
                np.color = if (lum(ink) > 0.5f) 0xFF15191A.toInt() else Palette.IVORY
            }
            Sliver.centred(cv, "${d.dayOfMonth}", nx, cy + capHeight(np) / 2, np)
            if (Campata.key(d) in marks.single) cv.drawCircle(mx, cy, 2.1f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.accent(mx, cy) })
        }
    }

    /** The vital thing alone: today's number in Italiana, its weekday beneath. */
    private fun today(c: Context, canvas: Canvas, s: Surface) {
        val now = Calendar.getInstance()
        val numP = c.ink(minOf(s.w, s.h) * 0.5f, s.ink(s.w / 2, s.h / 2), display = true).apply { textAlign = Paint.Align.CENTER }
        val dayP = c.ink(minOf(s.w, s.h) * 0.11f, s.muted(s.w / 2, s.h * 0.8f), 600, tracking = 0.14f).apply { textAlign = Paint.Align.CENTER }
        val gap = dayP.textSize * 0.9f
        val block = capHeight(numP) + gap + capHeight(dayP)
        val top = (s.h - block) / 2f
        canvas.drawText(now.get(Calendar.DAY_OF_MONTH).toString(), s.w / 2, top + capHeight(numP), numP)
        canvas.drawText(SimpleDateFormat("EEE", Locale.getDefault()).format(now.time).uppercase(), s.w / 2, top + block, dayP)
    }

    /** The line's thickness, and its centre near [y], on whole pixels. */
    private fun spanThick(s: Surface, size: Float): Float { val px = 1.1f / s.hairline; return maxOf(1f, Math.round(size * 0.08f * px).toFloat()) / px }
    private fun spanY(s: Surface, y: Float, size: Float): Float { val px = 1.1f / s.hairline; val t = spanThick(s, size); return Math.round((y - t / 2) * px) / px + t / 2 }

    /**
     * One week's stretches of the spans' line, centred on [y]: from the first day's number to the last's,
     * each true end closed with a point the size of a day's dot. Where a span runs on into the next week
     * the line carries on past the Sunday and in before the Monday. Days of a neighbouring month ([inMonth]
     * false) fade back as their numbers do. Set on whole pixels, so it is a hairline and never a blur.
     */
    private fun spans(canvas: Canvas, s: Surface, spans: List<Pair<Int, Int>>, monday: java.time.LocalDate, p: Float, cw: Float, y: Float, size: Float, todayKey: Int, inMonth: (Int) -> Boolean) {
        val px = 1.1f / s.hairline
        val thick = spanThick(s, size)
        val top = spanY(s, y, size) - thick / 2
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val today = Campata.date(todayKey)
        fun shade(col: Int) { val a = s.accent(p + cw * (col + 0.5f), y); paint.color = if (inMonth(col)) a else (a and 0x00FFFFFF) or 0x4D000000 }
        // A day's piece of line is drawn once, however many spans share it, so a faded one never doubles up
        val left = BooleanArray(7); val right = BooleanArray(7); val ends = BooleanArray(7)
        for (w in Campata.week(spans, monday)) for (col in w.from..w.to) {
            if (col > w.from || !w.opens) left[col] = true
            if (col < w.to || !w.closes) right[col] = true
            if ((col == w.from && w.opens) || (col == w.to && w.closes)) ends[col] = true
        }
        for (col in 0 until 7) {
            val cx = p + cw * (col + 0.5f)
            shade(col)
            // At the week's edges the line stops short of the glass, so the break is seen
            val a = if (!left[col]) cx else if (col == 0) cx - cw * 0.36f else p + cw * col
            val b = if (!right[col]) cx else if (col == 6) cx + cw * 0.36f else p + cw * (col + 1)
            if (b > a) canvas.drawRect(Math.round(a * px) / px, top, Math.round(b * px) / px, top + thick, paint)
            if (ends[col] && monday.plusDays(col.toLong()) != today) canvas.drawCircle(cx, top + thick / 2, size * 0.11f, paint)
        }
    }

    /**
     * What lies between [from] and [to]: the days with an event of their own, and the spans. Empty without
     * access. Declined invitations are left out as the agenda leaves them out (19 Dec 2026: the month had
     * kept them, and a declined conference would now be a line across its week).
     */
    private fun marks(c: Context, from: Long, to: Long): Campata.Marks {
        if (Sample.on) return Sample.agenda().let { l -> Campata.Marks(l.filter { !it.span }.map { it.first }.toSet(), l.filter { it.span }.map { it.first to it.last }) }
        if (!Agenda.allowed(c)) return Campata.Marks(emptySet(), emptyList())
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from - 86_400_000L); ContentUris.appendId(it, to)
        }.build()
        val single = HashSet<Int>(); val spans = ArrayList<Pair<Int, Int>>()
        val zone = java.time.ZoneId.systemDefault()
        val hideDeclined = AgendaOptions.hideDeclined(c)
        runCatching {
            c.contentResolver.query(uri, arrayOf(CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.SELF_ATTENDEE_STATUS),
                "${CalendarContract.Instances.VISIBLE} = 1", null, null)?.use { cur ->
                while (cur.moveToNext()) {
                    if (hideDeclined && cur.getInt(3) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                    val d = Campata.days(cur.getLong(0), cur.getLong(1), cur.getInt(2) == 1, zone)
                    if (d.span) spans += Campata.key(d.first) to Campata.key(d.last) else single += Campata.key(d.first)
                }
            }
        }
        return Campata.Marks(single, spans)
    }

    /** What the month marks now, for the emulator's check of the real calendar (debug builds only). */
    fun marksNow(c: Context): Campata.Marks = System.currentTimeMillis().let { marks(c, it - 40 * 86_400_000L, it + 40 * 86_400_000L) }
}
