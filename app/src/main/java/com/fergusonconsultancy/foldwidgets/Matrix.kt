package com.fergusonconsultancy.foldwidgets

import com.cerniera.kit.Coro
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.SizeF
import com.cerniera.kit.Finish
import com.cerniera.kit.Ground
import java.io.File

/**
 * Debug builds only (22 Nov 2026): every widget drawn by its own painter, over sample content, at
 * the sizes Mechack uses on both screens, written as PNGs for the emulator test to collect; and the
 * picker's previews, all on one canvas at one scale, so that in the picker every Cerniera widget
 * shows at its true size relative to the others, across every app of the family.
 */
object Matrix {
    /** The family's preview canvas: 960 px square at 2.625 px per dp (the cover screen's density). */
    const val PREVIEW_PX = 960
    const val PREVIEW_DENSITY = 2.625f

    /** Sizes in dp: the cover screen's cells, the main screen's, and Mechack's own from his 22 Nov screenshots. */
    val SIZES = listOf(
        SizeF(192f, 164f), SizeF(255f, 164f), SizeF(255f, 267f), SizeF(255f, 361f), SizeF(128f, 267f),
        SizeF(177f, 226f), SizeF(177f, 300f), SizeF(177f, 480f), SizeF(385f, 226f), SizeF(385f, 480f), SizeF(560f, 300f),
        SizeF(300f, 120f), SizeF(110f, 110f),
        // The handoff's own classes (23 Dec 2026): 1x1, 2x1, 3x1, 5x1, 5x2, 2x6, 5x3 split, 5x6 full
        SizeF(86f, 86f), SizeF(177f, 86f), SizeF(255f, 86f), SizeF(385f, 86f), SizeF(480f, 120f), SizeF(385f, 164f),
        SizeF(128f, 480f), SizeF(177f, 620f), SizeF(420f, 260f), SizeF(480f, 560f))

    /**
     * Every way the Fold can be held (24 Dec 2026): the cover upright and on its side, the main screen both ways.
     * One column on the cover's side is 65 to 130 dp across, which the sizes above had never tried.
     */
    val ORIENTATIONS = listOf(
        SizeF(65f, 300f), SizeF(72f, 360f), SizeF(72f, 200f), SizeF(96f, 380f), SizeF(130f, 420f), SizeF(128f, 267f),
        SizeF(340f, 170f), SizeF(256f, 190f), SizeF(248f, 184f), SizeF(260f, 260f), SizeF(260f, 380f), SizeF(196f, 472f), SizeF(196f, 220f),
        SizeF(430f, 536f), SizeF(385f, 480f), SizeF(536f, 330f), SizeF(440f, 300f), SizeF(300f, 120f), SizeF(560f, 200f),
        // The main screen from edge to edge, two rows (24 Dec 2026, found by Cornice)
        SizeF(795f, 176f))

    /** Notes where every word lands, so that words over words, words past the glass and words cut short are found by the test, not by eye. */
    private class Noting(b: Bitmap) : Canvas(b) {
        class Word(val text: String, val r: android.graphics.RectF)
        val words = ArrayList<Word>()
        private fun note(text: String, x: Float, y: Float, p: Paint) {
            if (text.isBlank()) return
            val b = android.graphics.Rect(); p.getTextBounds(text, 0, text.length, b)
            val dx = when (p.textAlign) { Paint.Align.CENTER -> p.measureText(text) / 2; Paint.Align.RIGHT -> p.measureText(text); else -> 0f }
            val r = android.graphics.RectF(b).apply { offset(x - dx, y) }
            @Suppress("DEPRECATION") matrix.mapRect(r)
            words += Word(text, r)
        }
        override fun drawText(text: String, x: Float, y: Float, p: Paint) { note(text, x, y, p); super.drawText(text, x, y, p) }
        /** Words in the strip where a launcher draws a stack's dots, in any widget that keeps it clear (24 Dec 2026). */
        fun underDots(w: Int, h: Int, d: Float): List<String> {
            if (com.cerniera.kit.Spec.dots(w / d, h / d) <= 0f) return emptyList()
            // 19 dp, less a dp for bounds rounded outward
            return words.filter { it.r.bottom > h - 18f * d }.map { "DOTS \"${it.text}\"" }
        }
        /** What is wrong with the picture, [w] by [h] px drawn at [d]. */
        fun faults(w: Int, h: Int, d: Float): List<String> {
            val out = ArrayList<String>()
            for ((i, a) in words.withIndex()) {
                if (a.r.left < 2 * d || a.r.top < 2 * d || a.r.right > w - 2 * d || a.r.bottom > h - 2 * d) out += "OUTSIDE \"${a.text}\""
                if (a.text.endsWith("…")) out += "cut \"${a.text}\""
                for (b in words.drop(i + 1)) {
                    val o = android.graphics.RectF(a.r)
                    // Bounds are rounded outward by up to a dp each side: only a real overlap counts
                    if (o.intersect(b.r) && o.width() > 1.5f * d && o.height() > 1.5f * d) out += "OVER \"${a.text}\" and \"${b.text}\""
                }
            }
            return out
        }
    }

    private fun orientations(c: Context, dir: File, d: Float, ground: Ground) {
        val report = ArrayList<String>()
        val momento = previewId("MomentoWidget")
        fun shoot(name: String, id: Int, kind: Kind, s: SizeF) {
            var noting: Noting? = null
            Widgets.canvasOf = { b -> Noting(b).also { noting = it } }
            val bmp = try { whole(c, id, kind, s, d, Finish.OTTONE, ground) } finally { Widgets.canvasOf = { com.cerniera.kit.Cornice.canvas(it) } }
            save(bmp, File(dir, "way-$name-${s.width.toInt()}x${s.height.toInt()}.png"))
            noting?.faults(bmp.width, bmp.height, d)?.forEach { report += "$name ${s.width.toInt()}x${s.height.toInt()}: $it" }
            noting?.underDots(bmp.width, bmp.height, d)?.forEach { report += "$name ${s.width.toInt()}x${s.height.toInt()}: $it" }
        }
        fun all(set: String) {
            for (s in ORIENTATIONS) {
                for (cls in listOf("MusicLarge", "AgendaLarge", "WeatherLarge", "MonthLarge")) shoot("$set-${cls.lowercase()}", previewId(cls), Widgets.kindForClass(cls)!!, s)
                for (face in listOf(Kind.MUSIC, Kind.AGENDA, Kind.WEATHER, Kind.MONTH)) {
                    Sample.face = face
                    shoot("$set-momento-${face.name.lowercase()}", momento, Kind.MOMENTO, s)
                }
                Sample.face = Kind.AGENDA
            }
        }
        try {
            Sample.long = true; Sample.wet = "now=9;10-11:76,16-19:80"
            all("long")
            Sample.long = false; Sample.wet = null; Sample.scene = Sample.Scene.RUNNING
            all("run")
            // Before anything has been allowed, which no sample had ever drawn (24 Dec 2026, found by Cornice)
            Sample.scene = Sample.Scene.USUAL; Sample.locked = true
            for (s in (ORIENTATIONS + SIZES).distinct()) for (cls in listOf("MusicLarge", "AgendaLarge")) shoot("first-${cls.lowercase()}", previewId(cls), Widgets.kindForClass(cls)!!, s)
        } finally { Sample.locked = false; Sample.face = Kind.AGENDA; Sample.long = false; Sample.wet = null; Sample.scene = Sample.Scene.USUAL }
        File(dir, "faults.txt").writeText(report.distinct().joinToString("\n") + "\n")
    }

    fun render(c: Context) {
        Sample.on = true
        Momento.sample = listOf("17:30 · Book club", "Carry on · A Long Read · 9 min left")
        try {
            val dir = File(c.filesDir, "matrix").apply { deleteRecursively(); mkdirs() }
            val d = 2.625f
            val ground = Ground.flat(0xFF1B211E.toInt())
            for ((n, kind) in Kind.entries.withIndex()) for (s in SIZES) {
                val bmp = whole(c, -10 - n, kind, s, d, Finish.VETRO, ground)
                save(bmp, File(dir, "${kind.name.lowercase()}-${s.width.toInt()}x${s.height.toInt()}.png"))
            }
            orientations(c, dir, d, ground)
            // Campata (19 Dec 2026): how long things last, at every size, in both agendas and both months
            for ((scene, name) in listOf(Sample.Scene.RUNNING to "running", Sample.Scene.AHEAD to "ahead")) {
                Sample.scene = scene
                for (cls in listOf("AgendaSmall", "AgendaLarge", "MonthSmall", "MonthLarge")) for (s in SIZES) {
                    val bmp = whole(c, previewId(cls), Widgets.kindForClass(cls)!!, s, d, Finish.VETRO, ground)
                    save(bmp, File(dir, "campata-$name-${cls.lowercase()}-${s.width.toInt()}x${s.height.toInt()}.png"))
                }
            }
            Sample.scene = Sample.Scene.CLEAR
            for ((n, _) in AgendaOptions.RANGES) {
                val spare = -90
                AgendaOptions.setDays(c, spare, n)
                save(whole(c, spare, Kind.AGENDA, SizeF(255f, 164f), d, Finish.VETRO, ground), File(dir, "campata-clear-$n.png"))
                Prefs.of(c).edit().remove("agenda_days_$spare").apply()
            }
            Sample.scene = Sample.Scene.USUAL
            // Coro (23 Dec 2026): Cielo's words in both weather widgets at every size, and along Momento's foot
            Momento.sample = null
            for ((name, spec) in listOf("gap" to "now=9;10-11:80,16-19:80", "likely" to "now=9;13-17:60", "chance" to "now=9;15-16:35",
                "easing" to "now=9;9-10:80,15-17:55", "mostly" to "now=9;10-11:80,12-15:22,16-19:80")) {
                Sample.wet = spec
                for (cls in listOf("WeatherLarge", "WeatherSmall")) for (s in SIZES) {
                    if (cls == "WeatherSmall" && name != "gap" && name != "chance") continue
                    save(whole(c, previewId(cls), Kind.WEATHER, s, d, Finish.VETRO, ground), File(dir, "coro-$name-${cls.lowercase()}-${s.width.toInt()}x${s.height.toInt()}.png"))
                }
                for (s in listOf(SizeF(177f, 226f), SizeF(192f, 164f), SizeF(255f, 164f), SizeF(385f, 480f), SizeF(560f, 300f)))
                    save(whole(c, previewId("MomentoWidget"), Kind.MOMENTO, s, d, Finish.VETRO, ground), File(dir, "coro-$name-momento-${s.width.toInt()}x${s.height.toInt()}.png"))
            }
            // The words must read on every finish, dark and light
            Sample.wet = "now=9;10-11:80,16-19:80"
            for (f in Finish.entries) save(whole(c, previewId("WeatherLarge"), Kind.WEATHER, SizeF(255f, 361f), d, f, ground), File(dir, "coro-finish-${f.name.lowercase()}.png"))
            Sample.wet = null
            Momento.sample = listOf("17:30 · Book club", "Carry on · A Long Read · 9 min left")
            // The picker's previews, one per entry, at its default size
            val m = AppWidgetManager.getInstance(c)
            val previews = File(c.filesDir, "previews").apply { deleteRecursively(); mkdirs() }
            val names = mapOf("MusicCompact" to "music_compact", "MusicSmall" to "music_wide", "MusicLarge" to "music_poster",
                "AgendaSmall" to "agenda_list", "AgendaLarge" to "agenda_detail", "WeatherSmall" to "weather_today",
                "WeatherLarge" to "weather_forecast", "MonthSmall" to "month_compact", "MonthLarge" to "month_full", "MomentoWidget" to "momento")
            for (info in m.getInstalledProvidersForPackage(c.packageName, null)) {
                val cls = info.provider.className.substringAfterLast('.')
                val name = names[cls] ?: continue
                val kind = Widgets.kindForClass(cls) ?: continue
                // minWidth and minHeight are given in px at the screen's density
                val dm = c.resources.displayMetrics.density
                val size = SizeF(info.minWidth / dm, info.minHeight / dm)
                // A fixed id per entry, so variant-dependent painters read the right variant
                val bmp = whole(c, previewId(cls), kind, size, PREVIEW_DENSITY, Finish.CARBONIO, Ground.flat(0xFF16191A.toInt()))
                save(onCanvas(bmp), File(previews, "preview_$name.png"))
            }
            showcase(c, File(c.filesDir, "showcase").apply { deleteRecursively(); mkdirs() })
        } finally { Sample.on = false; Sample.scene = Sample.Scene.USUAL; Sample.wet = null; Momento.sample = null }
    }

    /**
     * The phone's own calendar, not the samples (19 Dec 2026): what the agenda and the month read from it,
     * as words and pictures, for the emulator's check that Android hands over what Campata expects.
     */
    fun real(c: Context) {
        val dir = File(c.filesDir, "real").apply { deleteRecursively(); mkdirs() }
        val id = previewId("AgendaLarge")
        val marks = MonthPainter.marksNow(c)
        File(dir, "real.txt").writeText((
            Agenda.ahead(c, id).map { "event ${AgendaPainter.spoken(it)} | ${it.first}-${it.last} under ${it.day} | ${if (it.allDay) "all day" else AgendaPainter.detail(c, it)}" } +
            marks.spans.map { "month span ${it.first}-${it.second}" } + marks.single.sorted().map { "month day $it" } +
            "next change ${java.time.Instant.ofEpochMilli(Agenda.nextChange(c)).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()}").joinToString("\n") + "\n")
        val ground = Ground.flat(0xFF1B211E.toInt())
        save(whole(c, id, Kind.AGENDA, SizeF(255f, 361f), PREVIEW_DENSITY, Finish.VETRO, ground), File(dir, "agenda.png"))
        save(whole(c, previewId("MonthLarge"), Kind.MONTH, SizeF(255f, 267f), PREVIEW_DENSITY, Finish.VETRO, ground), File(dir, "month.png"))
    }

    /**
     * Cielo's real forecast, taken across as the phone takes it (23 Dec 2026, Coro): what the weather widget and
     * Momento say of it, for the emulator's check that they say what Cielo says.
     */
    fun coro(c: Context) {
        val dir = File(c.filesDir, "coro").apply { deleteRecursively(); mkdirs() }
        val synced = Unisono.sync(c, fresh = true)
        val now = System.currentTimeMillis()
        val h = Weather.forecast(c)?.sky
        val id = previewId("MomentoWidget")
        val note = Momento.candidates(c, id, Momento.Reading(emptyList(), null, Kind.MONTH, false), now).firstOrNull { it.key == "rain_coming" }
        File(dir, "coro.txt").writeText(listOf("synced $synced", "place ${Weather.place(c)?.name}",
            "widget ${h?.let { Coro.glance(it, now) }?.words}", "gap ${h?.let { x -> Coro.gap(x, now)?.let { Coro.lines(x, it, now).first() } }}",
            "momento ${note?.text}").joinToString("\n") + "\n")
        val ground = Ground.flat(0xFF1B211E.toInt())
        save(whole(c, previewId("WeatherLarge"), Kind.WEATHER, SizeF(255f, 361f), PREVIEW_DENSITY, Finish.VETRO, ground), File(dir, "weather.png"))
        save(whole(c, previewId("WeatherLarge"), Kind.WEATHER, SizeF(385f, 480f), PREVIEW_DENSITY, Finish.VETRO, ground), File(dir, "weather-main.png"))
    }

    /** Ids below −100 stand for picker entries: the painters read the variant from them. */
    fun previewId(cls: String) = -100 - listOf("MusicCompact", "MusicSmall", "MusicLarge", "AgendaSmall", "AgendaLarge",
        "WeatherSmall", "WeatherLarge", "MonthSmall", "MonthLarge", "MomentoWidget").indexOf(cls)

    fun variantOf(id: Int): String? = listOf("MusicCompact", "MusicSmall", "MusicLarge", "AgendaSmall", "AgendaLarge",
        "WeatherSmall", "WeatherLarge", "MonthSmall", "MonthLarge", "MomentoWidget").getOrNull(-100 - id)

    /** [b] centred on the family's preview canvas. */
    fun onCanvas(b: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(PREVIEW_PX, PREVIEW_PX, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(b, ((PREVIEW_PX - b.width) / 2).toFloat(), ((PREVIEW_PX - b.height) / 2).toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** A widget at [size] dp, its scrolling list (if any) drawn in place, as the phone shows it. */
    fun whole(c: Context, id: Int, kind: Kind, size: SizeF, d: Float, finish: Finish, ground: Ground): Bitmap {
        val frame = Widgets.Frame(Math.round(size.width * d), Math.round(size.height * d), d)
        val (bmp, scene) = Widgets.draw(c, id, kind, frame, finish, ground)
        // What the phone lays over the picture: the line, and the times that move
        Canvas(bmp).apply {
            scale(d, d)
            scene.line?.let { l ->
                val p = Paint(Paint.ANTI_ALIAS_FLAG); val r = l.rect.height() / 2
                drawRoundRect(l.rect, r, r, p.apply { color = l.track })
                drawRoundRect(l.rect.left, l.rect.top, l.rect.left + maxOf(l.rect.width() * l.value, r * 2), l.rect.bottom, r, r, p.apply { color = l.fill })
            }
            val np = if (scene.live.isEmpty()) null else Media.now(c)
            if (np != null) scene.live.forEach { t -> save(); translate(t.rect.left, t.rect.top); t.draw(c, this, np); restore() }
        }
        if (scene.listTop < 0f) return bmp
        val k = scene.listScale
        val all = com.cerniera.kit.Surface(finish, ground, size.width, if (scene.listFaceH > 0f) scene.listFaceH else size.height,
            Prefs.radius(c).toFloat(), 1.1f / d).scaled(k)
        val rows = AgendaPainter.listed(c, id, size.width, all.h * k)
        val st = AgendaPainter.rowStyle(c, all, k, Widgets.detailed(c, id), rows)
        val cv = Canvas(bmp).apply { scale(d, d) }
        val bottom = if (scene.listBottom >= 0f) scene.listBottom else size.height - 6f
        cv.clipRect(0f, scene.listTop, size.width, bottom)
        var y = Math.round(scene.listTop * d) / d
        // As AgendaRows lays them out: each row its own whole number of pixels tall, clipped to itself, so a
        // break in a span's line would show here as it would on the phone
        for (r in rows) {
            if (y > bottom) break
            val o = r.event
            val lines = o?.let { AgendaPainter.setTitle(c, st, it, size.width / k).count } ?: 1
            val h = Math.round(st.height(o, r.first, lines) * k * d) / d
            cv.save(); cv.translate(0f, y); cv.clipRect(0f, 0f, size.width, h); cv.scale(k, k)
            if (o == null) AgendaPainter.paintDay(c, cv, all, st, r, all.h * 0.6f)
            else AgendaPainter.paintEvent(c, cv, all, st, r, o, size.width / k, all.h * 0.6f)
            cv.restore()
            y += h
        }
        return bmp
    }

    /**
     * Pictures for the studio's site (4 Dec 2026): the widgets as they'd sit on a home screen, each
     * in a different finish over one sample wallpaper, on the cover screen (411 x 960 dp) and the
     * main screen (859 x 896 dp), at the cover's density. Every glass finish reads the wallpaper
     * that is really behind it.
     */
    private fun showcase(c: Context, dir: File) {
        val d = PREVIEW_DENSITY
        data class Spot(val kind: Kind, val x: Float, val y: Float, val w: Float, val h: Float, val finish: Finish)
        fun scene(name: String, wDp: Float, hDp: Float, spots: List<Spot>) {
            val wall = wallpaper(Math.round(wDp * d), Math.round(hDp * d))
            val out = wall.copy(Bitmap.Config.ARGB_8888, true)
            val cv = Canvas(out)
            for ((n, s) in spots.withIndex()) {
                val x = Math.round(s.x * d); val y = Math.round(s.y * d)
                val w = Math.round(s.w * d).coerceAtMost(wall.width - x); val h = Math.round(s.h * d).coerceAtMost(wall.height - y)
                val ground = Ground.of(Bitmap.createBitmap(wall, x, y, w, h), 0, true)
                val bmp = whole(c, -10 - n, s.kind, SizeF(w / d, h / d), d, s.finish, ground)
                cv.drawBitmap(bmp, x.toFloat(), y.toFloat(), null)
            }
            save(out, File(dir, "$name.png"))
        }
        scene("cover", 411f, 960f, listOf(
            Spot(Kind.MUSIC, 13f, 96f, 385f, 226f, Finish.GOCCIA),
            Spot(Kind.WEATHER, 13f, 338f, 188f, 164f, Finish.CRISTALLO),
            Spot(Kind.MONTH, 210f, 338f, 188f, 164f, Finish.ROSSO),
            Spot(Kind.AGENDA, 13f, 518f, 385f, 300f, Finish.VETRO)))
        scene("main", 859f, 896f, listOf(
            Spot(Kind.MUSIC, 24f, 72f, 255f, 361f, Finish.OTTONE),
            Spot(Kind.WEATHER, 24f, 449f, 255f, 267f, Finish.CERAMICA),
            Spot(Kind.AGENDA, 295f, 72f, 300f, 480f, Finish.AVORIO),
            Spot(Kind.WEATHER, 611f, 72f, 224f, 226f, Finish.MEMBRANE),
            Spot(Kind.MONTH, 611f, 314f, 224f, 238f, Finish.VISCONTI),
            Spot(Kind.MONTH, 295f, 568f, 300f, 148f, Finish.CARBONIO)))
    }

    /** A sample wallpaper: smoked green deepening from the upper left, a low warm sun and a fine grain. */
    private fun wallpaper(w: Int, h: Int): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
            shader = android.graphics.RadialGradient(w * 0.3f, h * 0.25f, maxOf(w, h) * 0.95f,
                intArrayOf(0xFF2C3A31.toInt(), 0xFF141C18.toInt(), 0xFF070A09.toInt()), floatArrayOf(0f, 0.55f, 1f), android.graphics.Shader.TileMode.CLAMP)
        })
        val sunX = w * 0.72f; val sunY = h * 0.82f; val r = minOf(w, h) * 0.16f
        cv.drawCircle(sunX, sunY, r * 3.2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.RadialGradient(sunX, sunY, r * 3.2f, intArrayOf(0x66D9A45A, 0x00D9A45A), null, android.graphics.Shader.TileMode.CLAMP)
        })
        cv.drawCircle(sunX, sunY, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE7C07E.toInt() })
        val rnd = java.util.Random(7)
        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(w * h / 90) {
            dot.color = if (rnd.nextInt(5) == 0) 0x55D9BB86 else 0x2EF6F1E6
            cv.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h, 1f + rnd.nextFloat() * 1.6f, dot)
        }
        return b
    }

    private fun save(b: Bitmap, f: File) = f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
