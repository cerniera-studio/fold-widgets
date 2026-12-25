package com.fergusonconsultancy.foldwidgets

import com.cerniera.kit.text.*
import com.cerniera.kit.Sliver
import com.cerniera.kit.SizeClass
import com.cerniera.kit.Spec
import com.cerniera.kit.Grammar
import com.cerniera.kit.Surface
import com.cerniera.kit.lum
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader

/**
 * The music widget. Its content belongs to whatever is playing: the player's name and icon, the
 * artwork, the title and artist, and the one colour the artwork lends to the play disc and the
 * progress line.
 *
 * Concentrato by size: as the widget shrinks, things fall away in a fixed order until only the
 * vital thing is left. Album, then the player's name, then the progress line and the artist, then
 * the title, until only the artwork and the play disc remain.
 * - Poster, the large default: large artwork, the title set in Italiana beside it.
 * - Stack, the small default: artwork and words above, the line and the play disc below.
 * - Compact: artwork, title and play.
 * - Tile: the artwork alone, with play.
 * - Wide, for long thin shapes: artwork the full height on the left, everything else beside it.
 *
 * One control: play and pause (Mechack, 31 Oct). Everything else is done in the player, which any
 * other tap on the widget opens. The two largest, 5x6 and 2x6, carry previous and next as well, and
 * the track's album and times (Mechack, 23 Dec 2026).
 */
object MusicPainter : Painter {

    override fun paint(c: Context, id: Int, canvas: Canvas, s: Surface, spec: Spec): Scene {
        if (!Media.allowed(c)) return locked(c, canvas, s)
        val np = Media.now(c)
        val w = s.w; val h = s.h; val p = spec.pad
        // One size class for every widget (23 Dec 2026), and within it the proportions that suit artwork
        return when (spec.size) {
            SizeClass.MICRO -> if (minOf(w, h) < 90f) tile(c, canvas, s, np) else cover(c, canvas, s, np, p)
            // A strip only just longer than it is tall has no room for words beside the artwork: the artwork is the widget
            SizeClass.STRIP_NARROW -> if (w < h * 1.7f) cover(c, canvas, s, np, p) else wide(c, canvas, s, np, p)
            SizeClass.STRIP_WIDE -> wide(c, canvas, s, np, p)
            SizeClass.TALL_SLIVER -> sliver(c, canvas, s, np, p)
            SizeClass.TALL_COLUMN -> (if (h >= w * 1.6f + 150f) tallPage(c, canvas, s, np, p) else null)
                ?: if (w < 220f) slim(c, canvas, s, np, p) else portrait(c, canvas, s, np, p)
            SizeClass.CANVAS_SPLIT -> landscape(c, canvas, s, np, p)
            SizeClass.CANVAS_STACKED -> when {
                w >= 320f && h >= 330f && np != null -> page(c, canvas, s, np, p)
                w >= h * 1.25f -> landscape(c, canvas, s, np, p)
                h > w * 1.1f -> portrait(c, canvas, s, np, p)   // nearly a column: the artwork full width
                else -> poster(c, canvas, s, np, p)
            }
            SizeClass.SQUARE -> when {
                w >= h * 2f -> wide(c, canvas, s, np, p)
                h > w -> slim(c, canvas, s, np, p)       // a little taller than wide: the column in miniature
                minOf(w, h) < 150f && w < h * 1.25f -> cover(c, canvas, s, np, p)
                else -> stack(c, canvas, s, np, p)       // 4x2 and 3x2 on the cover screen
            }
        }
    }

    // ---- One column, and the two editorial layouts (24 Dec 2026) --------------------------------

    /**
     * One column wide: the artwork square across it, the words and the disc down the middle, the line at its
     * full width beneath the disc (squeezed beside it, it was a dash). Where there is height, the album and
     * the track's times fill it, each under its label.
     */
    private fun sliver(c: Context, cv: Canvas, s: Surface, np: NowPlaying?, p: Float): Scene {
        val w = s.w - 2 * p; val cx = s.w / 2; val foot = s.h - p
        val r = (w * 0.27f).coerceIn(16f, 20f)
        val (tp, title) = Sliver.set(c, titleOf(np), s.ink(cx, s.h * 0.4f), w, 4, listOf(14f, 13f, 12f, 11.5f, 11f).filter { it <= 12f || w >= 90f }, 600)
        val (ap, artist) = Sliver.set(c, artistOf(c, np), s.muted(cx, s.h * 0.5f), w, 2, listOf(11.5f, 11f, 10.5f, 10f), 500)
        val lead = tp.textSize * 1.2f; val under = ap.textSize * 1.25f
        val words = title.size * lead + 3f + artist.size * under
        val line = np != null && np.duration > 0
        val transport = 2 * r + (if (line) 14f else 0f)
        val facts = facts(np).filter { it.first != "Played" }
        // The album's name whole, on two lines if it must be
        val album = np?.album.orEmpty()
        val (alP, al) = Sliver.set(c, album, s.ink(cx, s.h * 0.6f), w, 2, listOf(12f, 11.5f, 11f, 10.5f, 10f, 9.5f, 9f), 600)
        val more = if (album.isNotEmpty() && al.size > 1) 13f else 0f
        var n = facts.size
        fun need(k: Int) = w + 12f + words + 12f + transport + (if (k > 0) 18f + (k - 1) * Sliver.STAT_ROW + Sliver.STAT + more else 0f)
        while (n > 0 && need(n) > foot - p) n--
        // The artwork gives way only when the words and the disc would have no room
        val a = minOf(w, foot - p - (need(n) - w)).coerceAtLeast(24f)
        // What is over opens every gap alike, the facts' own rows included, so no one hollow is left
        val slack = (foot - p - (need(n) - w + a)).coerceAtLeast(0f) / (if (n > 0) 3.5f + (n - 1) * 0.6f else 2f)
        var y = p
        artwork(cv, RectF(cx - a / 2, y, cx + a / 2, y + a), np, s, 8f); y += a + 12f + slack
        for (l in title) { Sliver.centred(cv, l, cx, y + capHeight(tp), tp); y += lead }
        y += 3f
        for (l in artist) { Sliver.centred(cv, l, cx, y + capHeight(ap), ap); y += under }
        val live = ArrayList<Ticker>()
        if (n > 0) {
            y += 9f + slack * 0.75f - under * 0.3f; Sliver.rule(cv, s, p, y); y += 9f + slack * 0.75f
            for ((label, value, what) in facts.take(n)) {
                if (label == "Album") {
                    Sliver.stat(c, cv, s, label, "", cx, y, w)
                    al.forEachIndexed { i, l -> Sliver.centred(cv, l, cx, y + Sliver.STAT + i * 13f, alP) }
                    y += more
                } else Sliver.stat(c, cv, s, label, if (what != null) "" else value, cx, y, w)
                what?.let { live += Ticker(RectF(p, y + 9f, s.w - p, y + 24f), it, 12f, s.ink(cx, y), 0, 600) }
                y += Sliver.STAT_ROW + slack * 0.6f
            }
        }
        val cy = foot - (if (line) 14f else 0f) - r
        disc(cv, s, np, cx, cy, r, r * 0.78f)
        return Scene(taps(c, s, np, cx, cy, r), if (line) progress(s, np, RectF(p, foot - 3f, s.w - p, foot)) else null, live = live)
    }

    /** What is known of the track, label and value; the third says which of them moves as it plays. */
    private fun facts(np: NowPlaying?): List<Triple<String, String, Ticker.What?>> {
        if (np == null) return emptyList()
        val out = ArrayList<Triple<String, String, Ticker.What?>>()
        if (np.album.isNotEmpty()) out += Triple("Album", np.album, null)
        if (np.duration > 0) {
            out += Triple("Length", np.length(), null)
            out += Triple("Left", np.left(), Ticker.What.LEFT)
            out += Triple("Played", np.played(), Ticker.What.PLAYED)
        }
        return out
    }

    /** The title in Italiana, as large as [room] and [w] allow on up to three lines; null under [least], where its hairlines would not hold. */
    private fun display(c: Context, text: String, colour: Int, w: Float, room: Float, most: Float, least: Float): Pair<android.text.TextPaint, List<String>>? {
        var size = most
        while (size >= least) {
            val p = c.ink(size, colour, display = true)
            val n = (room / (size * 1.12f)).toInt().coerceIn(0, 3)
            if (n > 0 && fitsWhole(text, p, w, n)) return p to even(text, p, w, n)
            size -= 1f
        }
        return null
    }

    /** The times above the line, the line itself, then previous, play and next. Its height is [TRANSPORT] and the disc. */
    private fun transport(c: Context, cv: Canvas, s: Surface, np: NowPlaying?, p: Float, r: Float, k: Float): Pair<List<Hit>, Pair<Line?, List<Ticker>>> {
        val cx = s.w / 2; val cy = s.h - p - r
        val live = ArrayList<Ticker>()
        val y = cy - r - 14f * k
        val line = progress(s, np, RectF(p, y - 1.6f * k, s.w - p, y + 1.6f * k))
        if (np != null && line != null) {
            val size = 11.5f * k
            live += Ticker(RectF(p, y - 8f * k - size, p + 60f * k, y - 5f * k), Ticker.What.DONE, size, s.muted(p + 20f, y), -1)
            val total = c.ink(size, s.muted(s.w - p - 20f, y), 500)
            cv.drawText(np.length(), s.w - p - total.measureText(np.length()), y - 7f * k, total)
        }
        disc(cv, s, np, cx, cy, r, r * 0.78f)
        val hits = ArrayList(taps(c, s, np, cx, cy, r))
        if (np != null) {
            val out = minOf(r * 2.9f, s.w / 2 - p - r * 0.7f)
            val reach = maxOf(24f, r * 0.95f)
            for ((dir, can, act, name) in listOf(Skip(-1, np.canPrevious, TapReceiver.ACTION_PREVIOUS, "Previous"), Skip(1, np.canNext, TapReceiver.ACTION_NEXT, "Next"))) {
                val x = cx + dir * out
                Glyphs.skip(cv, x, cy, r * 0.62f, dir, if (can) s.ink(x, cy) else s.faint(x, cy))
                if (can) hits += Hit(RectF(x - reach, cy - reach, x + reach, cy + reach), Act.Send(act), name)
            }
        }
        return hits to (line to live)
    }
    private data class Skip(val dir: Int, val can: Boolean, val act: String, val name: String)
    /** What the transport takes above its disc. */
    private const val TRANSPORT = 32f

    /**
     * 5x6, the main screen's full widget: a page about the track. The artwork stands at the left with what is
     * known of it on a ruled rail at the right; the title runs the full width beneath in Italiana, large
     * enough here for its hairlines to hold; the times, the line and the three controls close the page.
     */
    private fun page(c: Context, cv: Canvas, s: Surface, np: NowPlaying?, p: Float): Scene {
        val k = (minOf(s.w, s.h) / 385f).coerceIn(0.9f, 1.25f)
        val w = s.w - 2 * p
        val r = 25f * k
        val end = s.h - p - 2 * r - TRANSPORT * k - 14f * k
        val artistP = c.meta(s.muted(s.w / 2, s.h * 0.7f), k, 14f)
        val colour = s.ink(s.w / 2, s.h * 0.62f)
        // The title first, at most two fifths of the page; the artwork has the rest
        val all = end - p - capHeight(artistP) - 28f * k
        val set = display(c, titleOf(np), colour, w, all * 0.40f, 62f * k, 28f)
            ?: Sliver.set(c, titleOf(np), colour, w, 2, listOf(26f, 24f, 22f, 20f, 18f).map { it * k }, 600)
        val (tp, title) = set
        val lead = tp.textSize * 1.12f
        val b = android.graphics.Rect(); tp.getTextBounds(title.first(), 0, title.first().length, b)
        // The last line's own tail, so a g in the title never runs into the artist
        val titleH = (title.size - 1) * lead - b.top + tail(tp, title.last())
        val a = minOf(w * 0.56f, all - titleH)
        val art = RectF(p, p, p + a, p + a)
        artwork(cv, art, np, s, 14f * k)
        val live = ArrayList<Ticker>()
        rail(c, cv, s, np, art.right + 18f * k, art.top, s.w - p, art.bottom, k, live)
        // What the artwork couldn't take is shared above and below the words
        val spare = (all - titleH - a).coerceAtLeast(0f)
        var y = art.bottom + 18f * k + spare * 0.5f - b.top
        for (l in title) { cv.drawText(l, p, y, tp); y += lead }
        y -= lead
        cv.drawText(fit(artistOf(c, np), artistP, w), p, y + tail(tp, title.last()) + 10f * k + capHeight(artistP) + minOf(5f * k, spare * 0.15f), artistP)
        val (hits, foot) = transport(c, cv, s, np, p, r, k)
        return Scene(hits, foot.first, live = live + foot.second)
    }

    /** The ruled rail beside the artwork: the player, then a fact to a row, a hairline between each. Label over value where the rows are tall enough, else side by side. */
    private fun rail(c: Context, cv: Canvas, s: Surface, np: NowPlaying?, x0: Float, top: Float, x1: Float, bottom: Float, k: Float, live: MutableList<Ticker>) {
        val w = x1 - x0
        eyebrow(c, cv, x0, top + 3f * k, w, 11f * k, np, s)
        val facts = facts(np)
        if (facts.isEmpty()) return
        val start = top + 22f * k
        val row = (bottom - start) / facts.size
        val over = row >= 38f * k
        for ((i, f) in facts.withIndex()) {
            val y = start + i * row
            cv.drawLine(x0, y, x1, y, Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 0.75f; color = (s.ink(x0 + w / 2, y) and 0x00FFFFFF) or 0x1F000000 })
            val lp = c.label(s.muted(x0 + 20f, y), k, 9.5f); val size = (if (over) 15f else 13f) * k
            val caps = f.first.uppercase()
            if (over) {
                val block = capHeight(lp) + 8f * k + size * 0.7f
                val t = y + (row - block) / 2 + 1f
                cv.textTop(caps, x0, t, lp)
                val base = t + block
                val what = f.third
                if (what != null) live += Ticker(RectF(x0, base - size, x1, base + size * 0.32f), what, size, s.ink(x0 + 20f, base), -1, 600)
                else { val vp = c.ink(size, s.ink(x0 + 20f, base), 600); cv.drawText(Grammar.words(f.second, vp, w) ?: fit(f.second, vp, w), x0, base, vp) }
            } else {
                val mid = y + row / 2
                cv.drawText(caps, x0, mid + capHeight(lp) / 2, lp)
                val vx = x0 + lp.measureText(caps) + 10f * k
                val base = mid + size * 0.35f
                val what = f.third
                if (what != null) live += Ticker(RectF(vx, base - size, x1, base + size * 0.32f), what, size, s.ink(x1 - 20f, base), 1, 600)
                else { val vp = c.ink(size, s.ink(x1 - 20f, base), 600); val v = Grammar.words(f.second, vp, x1 - vx) ?: fit(f.second, vp, x1 - vx); cv.drawText(v, x1 - vp.measureText(v), base, vp) }
            }
        }
    }

    /**
     * 2x6: the tall column as a page. The artwork across it, the title in Italiana, then the album and the
     * track's times on three ruled lines, the scrubber and the controls. Null when the height can't hold it.
     */
    private fun tallPage(c: Context, cv: Canvas, s: Surface, np: NowPlaying?, p: Float): Scene? {
        val w = s.w - 2 * p
        // How much is played joins them on the tallest
        val facts = facts(np).filter { it.first != "Played" || s.h >= w * 2.2f + 210f }
        if (facts.isEmpty()) return null
        val r = 21f
        val end = s.h - p - 2 * r - TRANSPORT
        val artistP = c.meta(s.muted(s.w / 2, s.h * 0.6f), 1f, 13f)
        val under = capHeight(artistP) + 9f
        val room = end - 12f - facts.size * 25f - 14f - under - 14f - (p + w)
        val (tp, title) = display(c, titleOf(np), s.ink(s.w / 2, s.h * 0.55f), w, minOf(room, 110f), 44f, 25f)
            ?: Sliver.set(c, titleOf(np), s.ink(s.w / 2, s.h * 0.55f), w, 2, listOf(19f, 18f, 17f, 16f, 15f), 600)
        val lead = tp.textSize * 1.12f
        val b = android.graphics.Rect(); tp.getTextBounds(title.first(), 0, title.first().length, b)
        val drop = tail(tp, title.last())
        val titleH = (title.size - 1) * lead - b.top + drop
        if (titleH > room + w * 0.2f) return null
        val a = minOf(w, w + room - titleH)
        // Over and above that, the rows open first (to 34), then the space between the parts
        val spare = (room - titleH).coerceAtLeast(0f)
        val pitch = 25f + minOf(spare * 0.4f / facts.size, 9f)
        val slack = (spare - (pitch - 25f) * facts.size) / 3.5f
        artwork(cv, RectF(s.w / 2 - a / 2, p, s.w / 2 + a / 2, p + a), np, s, 12f)
        var y = p + a + 14f + slack - b.top
        for (l in title) { cv.drawText(l, p, y, tp); y += lead }
        y -= lead
        cv.drawText(fit(artistOf(c, np), artistP, w), p, y + drop + under, artistP); y += drop + under + 14f + slack
        val live = ArrayList<Ticker>()
        for ((i, f) in facts.withIndex()) {
            val t = y + i * pitch; val mid = t + pitch / 2
            Sliver.rule(cv, s, p, t)
            val lp = c.label(s.muted(p + 20f, mid), 1f, 9.5f)
            cv.drawText(f.first.uppercase(), p, mid + capHeight(lp) / 2, lp)
            val x = p + lp.measureText(f.first.uppercase()) + 10f
            val what = f.third
            if (what != null) live += Ticker(RectF(x, mid - 9f, s.w - p, mid + 9f), what, 13f, s.ink(s.w - p - 20f, mid), 1, 600)
            else { val vp = c.ink(13f, s.ink(s.w - p - 20f, mid), 600); val v = Grammar.words(f.second, vp, s.w - p - x) ?: fit(f.second, vp, s.w - p - x)
                cv.drawText(v, s.w - p - vp.measureText(v), mid + 13f * 0.35f, vp) }
        }
        val (hits, foot) = transport(c, cv, s, np, p, r, 1f)
        return Scene(hits, foot.first, live = live + foot.second)
    }

    /** How far [line] reaches below its baseline. */
    private fun tail(p: Paint, line: String): Float { val b = android.graphics.Rect(); p.getTextBounds(line, 0, line.length, b); return maxOf(0f, b.bottom.toFloat()) }

    /** The touch areas every arrangement has: the player everywhere, the disc in its place. */
    private fun taps(c: Context, s: Surface, np: NowPlaying?, cx: Float, cy: Float, r: Float): List<Hit> {
        val hits = ArrayList<Hit>()
        Media.openAct(c, np)?.let { hits.add(Hit(RectF(0f, 0f, s.w, s.h), it, "Open ${np?.app ?: "player"}")) }
        val reach = maxOf(r * 1.3f, 24f)
        hits += Hit(RectF(cx - reach, cy - reach, cx + reach, cy + reach), Act.Send(TapReceiver.ACTION_PLAY), if (np?.playing == true) "Pause" else "Play")
        return hits
    }

    // ---- Arrangements ---------------------------------------------------------------------------

    /**
     * 4x2 and 3x2: the artwork and the words side by side, the line and the disc beneath. Every
     * measure is a multiple of the widget's scale against the 4x2 cover-screen widget, so a larger
     * widget is the same composition larger, never the same small type floating in space (31 Oct).
     */
    private fun stack(c: Context, cv: Canvas, s: Surface, np: NowPlaying?, p: Float): Scene {
        val k = minOf(s.w / 255f, s.h / 164f).coerceIn(0.8f, 2.4f)
        val r = 21f * k
        val a = minOf(s.h - 2 * p - 2 * r - 12f * k, s.w * 0.40f)
        val art = RectF(p, p, p + a, p + a)
        artwork(cv, art, np, s, 11f * k)
        val x0 = art.right + 12f * k
        val tw = s.w - x0 - p
        val (titleP, lines) = c.title(titleOf(np), s.ink(x0 + tw / 2, p + a / 2), tw, 2, listOf(16.5f * k, 15.5f * k, 14.5f * k), 600)
        val artistP = c.meta(s.muted(x0 + tw / 2, art.bottom - 6f), k, 13.5f)
        val eyebrowH = 11f * k * 1.4f + 7f * k
        val titleH = { n: Int -> n * titleP.textSize * 1.18f }
        // Whatever does not fit beside the artwork falls away: the player's name first, then a title line
        var shownLines = lines
        var showEyebrow = tw >= 72f * k
        fun blockH() = (if (showEyebrow) eyebrowH else 0f) + titleH(shownLines.size) + 5f * k + artistP.textSize * 1.15f
        if (blockH() > a) showEyebrow = false
        if (blockH() > a && shownLines.size > 1) shownLines = wrap(titleOf(np), titleP, tw, 1)
        var y = p + 1f * k
        if (showEyebrow) { eyebrow(c, cv, x0, y, tw, 11f * k, np, s); y += eyebrowH }
        for (l in shownLines) { cv.textTop(l, x0, y, titleP); y += titleP.textSize * 1.18f }
        cv.textTop(fit(artistOf(c, np), artistP, tw), x0, y + 5f * k, artistP)
        return foot(c, cv, s, np, p, s.w - p, s.h - p - r, r, 1.6f * k, 14f * k)
    }

    /**
     * 4x3 and larger: a poster. The artwork with the player and artist beside it; the title across
     * the full width, resting on the line and the disc at the foot. One typeface for the title at
     * every size, Jost, as in every other arrangement: Italiana's hairlines are kept for large
     * figures, where they hold (31 Oct, after the title broke down on the main screen).
     * Every measure scales with the widget against the 4x3 cover-screen widget; the artwork takes
     * whatever height the title and foot leave it.
     */
    private fun poster(c: Context, cv: Canvas, s: Surface, np: NowPlaying?, p: Float): Scene {
        val k = minOf(s.w / 255f, s.h / 267f).coerceIn(0.8f, 2.4f)
        val r = 25f * k
        val footTop = s.h - p - 2 * r
        val base = 20f * k
        // Larger squares (22 Nov 2026): the artwork takes more of the width, so no band is left between it and the title
        val a = minOf((s.w - 2 * p) * (if (minOf(s.w, s.h) >= 300f) 0.62f else 0.5f), footTop - p - 2 * base * 1.2f - 24f * k).coerceAtLeast(40f * k)
        val art = RectF(p, p, p + a, p + a)
        artwork(cv, art, np, s, 14f * k)
        val x0 = art.right + 14f * k
        val tw = s.w - x0 - p
        eyebrow(c, cv, x0, p + 2f * k, tw, 11f * k, np, s)
        var y = p + 2f * k + 11f * k * 1.4f + 10f * k
        val artistP = c.meta(s.muted(x0 + tw / 2, y + 8f * k), k, 13.5f)
        val artistRoom = ((art.bottom - y) / (artistP.textSize * 1.3f)).toInt().coerceIn(0, 3)
        if (artistRoom > 0) for (line in wrap(artistOf(c, np), artistP, tw, artistRoom)) {
            cv.textTop(line, x0, y, artistP); y += artistP.textSize * 1.3f
        }
        if (np != null && np.album.isNotEmpty() && np.album != np.title && y + 12f * k * 1.3f < art.bottom) {
            val albumP = c.meta(s.muted(x0 + tw / 2, y + 12f * k), k, 12.5f)
            cv.textTop(fit(np.album, albumP, tw), x0, y + 3f * k, albumP)
        }

        // The title across the full width, set on the foot like a caption
        val titleTop = art.bottom + 14f * k
        val bottom = footTop - 12f * k
        val room = bottom - titleTop
        val width = s.w - 2 * p
        val colour = s.ink(s.w / 2, (titleTop + bottom) / 2)
        val text = titleOf(np)
        val sizes = listOf(22f, 20.5f, 19f, 17.5f, 16f).map { it * k }
        val most = (room / (sizes.last() * 1.2f)).toInt().coerceIn(1, 3)
        val (tp, lines) = c.title(text, colour, width, most, sizes, 600)
        val lead = tp.textSize * 1.2f
        var ty = bottom - lines.size * lead + (lead - tp.textSize) / 2
        for (l in lines) { cv.textTop(l, p, ty, tp); ty += lead }
        return foot(c, cv, s, np, p, s.w - p, s.h - p - r, r, 1.6f * k, 18f * k)
    }

    /**
     * Tall (1 Nov: the poster stretched upwards left a void between the artwork and the title on the
     * cover screen's 4x4 to 4x6). The artwork takes the full width, the measure of everything else
     * is taken from the width, and the words sit between artwork and foot, centred in the room, so
     * a taller widget is a larger cover, never a longer gap.
     */
    private fun portrait(c: Context, cv: Canvas, s: Surface, np: NowPlaying?, p: Float): Scene {
        val k = (s.w / 255f).coerceIn(0.8f, 2.4f)
        val r = 25f * k
        val footTop = s.h - p - 2 * r
        val width = s.w - 2 * p
        val eyebrowH = 11f * k * 1.4f
        val colour = s.ink(s.w / 2, s.h * 0.7f)
        val artistP = c.meta(s.muted(s.w / 2, s.h * 0.75f), k, 13.5f)
        val text = titleOf(np)
        fun block(size: Float, n: Int) = eyebrowH + 10f * k + n * size * 1.2f + 6f * k + artistP.textSize * 1.2f
        // The artwork takes the full width; the title then grows, in whole words and up to four
        // lines, until the words fill the room between artwork and foot
        var a = width
        val room = footTop - 12f * k - (p + a + 12f * k)
        var chosen: Pair<android.text.TextPaint, List<String>>? = null
        for (size in listOf(32f, 30f, 28f, 26f, 24f, 22f, 20.5f, 19f, 17.5f).map { it * k }) {
            val tp = c.ink(size, colour, 600)
            if (fitsWhole(text, tp, width, 4)) {
                val lines = wrap(text, tp, width, 4)
                if (block(size, lines.size) <= room) { chosen = tp to lines; break }
            }
        }
        if (chosen == null) {
            // Too little room even at the smallest size: the artwork gives way to three lines
            chosen = c.title(text, colour, width, 3, listOf(19f, 17.5f).map { it * k }, 600)
            a = minOf(width, footTop - 12f * k - p - 12f * k - block(chosen.first.textSize, chosen.second.size)).coerceAtLeast(60f * k)
        }
        val (tp, lines) = chosen
        val lead = tp.textSize * 1.2f
        val art = RectF(p + (width - a) / 2, p, p + (width - a) / 2 + a, p + a)
        artwork(cv, art, np, s, 16f * k)
        val roomTop = art.bottom + 12f * k
        val roomBottom = footTop - 12f * k
        var y = roomTop + ((roomBottom - roomTop) - block(tp.textSize, lines.size)).coerceAtLeast(0f) / 2f
        eyebrow(c, cv, p, y, width, 11f * k, np, s)
        y += eyebrowH + 10f * k
        for (l in lines) { cv.textTop(l, p, y + (lead - tp.textSize) / 2, tp); y += lead }
        cv.textTop(fit(artistOf(c, np), artistP, width), p, y + 6f * k, artistP)
        return foot(c, cv, s, np, p, s.w - p, s.h - p - r, r, 1.6f * k, 18f * k)
    }

    /**
     * Large and landscape (main screen, 1 Nov: the poster's artwork sat small in a corner with an
     * empty band beside it). The artwork stands on the left as tall as the widget allows; the
     * player, the title (grown to fill its column) and the artist on the right, the foot beneath them.
     */
    private fun landscape(c: Context, cv: Canvas, s: Surface, np: NowPlaying?, p: Float): Scene {
        val k = (s.h / 267f).coerceIn(0.8f, 2.4f)
        val r = 25f * k
        val a = minOf(s.h - 2 * p, s.w * 0.5f)
        val art = RectF(p, (s.h - a) / 2, p + a, (s.h + a) / 2)
        artwork(cv, art, np, s, 16f * k)
        val x0 = art.right + 20f * k
        val cw = s.w - x0 - p
        val top = art.top
        val eyebrowH = 11f * k * 1.4f
        eyebrow(c, cv, x0, top, cw, 11f * k, np, s)
        val footCy = art.bottom - r
        val artistP = c.meta(s.muted(x0 + cw / 2, s.h / 2), k, 13.5f)
        val titleTop = top + eyebrowH + 12f * k
        val room = footCy - r - 14f * k - titleTop - artistP.textSize * 1.3f - 6f * k
        val colour = s.ink(x0 + cw / 2, s.h / 2)
        val text = titleOf(np)
        var chosen: Pair<android.text.TextPaint, List<String>>? = null
        for (size in listOf(30f, 28f, 26f, 24f, 22f, 20.5f, 19f, 17.5f, 16f).map { it * k }) {
            val tp = c.ink(size, colour, 600)
            val most = (room / (size * 1.2f)).toInt().coerceIn(1, 4)
            if (fitsWhole(text, tp, cw, most)) { chosen = tp to wrap(text, tp, cw, most); break }
        }
        val (tp, lines) = chosen ?: c.title(text, colour, cw, (room / (16f * k * 1.2f)).toInt().coerceIn(1, 4), listOf(16f * k), 600)
        var y = titleTop
        for (l in lines) { cv.textTop(l, x0, y, tp); y += tp.textSize * 1.2f }
        cv.textTop(fit(artistOf(c, np), artistP, cw), x0, y + 6f * k, artistP)
        return foot(c, cv, s, np, x0, s.w - p, footCy, r, 1.6f * k, 18f * k)
    }

    private fun wide(c: Context, cv: Canvas, s: Surface, np: NowPlaying?, p: Float): Scene {
        val k = (s.h / 110f).coerceIn(0.7f, 1.6f)
        val a = s.h - 2 * p
        val art = RectF(p, p, p + a, p + a)
        artwork(cv, art, np, s, 10f * k)
        val x0 = art.right + 14f * k
        val tw = s.w - x0 - p
        var y = p + 1f * k
        if (s.h >= 128f) { eyebrow(c, cv, x0, y, tw, 9.5f * k, np, s); y += 9.5f * k * 1.4f + 8f * k }
        val r = 18f * k
        // The title whole wherever it can be: a second line where there is height, then a smaller size
        var artistP = c.meta(s.muted(x0 + tw / 2, y + 6f * k), minOf(k, 1.25f))
        val room = s.h - p - 2 * r - 6f - y - artistP.textSize * 1.25f
        val colour = s.ink(x0 + tw / 2, y + 8f * k)
        var tp = c.ink(15f * k, colour, 600); var lines = listOf<String>()
        for (size in generateSequence(15f * k) { it - 0.5f }.takeWhile { it >= 13f }) {
            tp = c.ink(size, colour, 600)
            val n = (room / (size * 1.2f)).toInt().coerceIn(1, 2)
            if (fitsWhole(titleOf(np), tp, tw, n)) { lines = even(titleOf(np), tp, tw, n); break }
        }
        if (lines.isEmpty()) lines = wrap(titleOf(np), tp, tw, (room / (tp.textSize * 1.2f)).toInt().coerceIn(1, 2))
        // The artist never larger than the title it stands under
        if (artistP.textSize > tp.textSize * 0.9f) artistP = c.ink(maxOf(tp.textSize * 0.9f, 12f), artistP.color, 500)
        for (l in lines) { cv.textTop(l, x0, y, tp); y += tp.textSize * 1.2f }
        cv.textTop(fit(artistOf(c, np), artistP, tw), x0, y + 2f, artistP)
        return foot(c, cv, s, np, x0, s.w - p, s.h - p - r, r, 1.4f * k, 12f * k)
    }

    /**
     * Small and square (2x2, 1 Nov): the artwork is the widget, edge to edge; the title sits on a
     * soft shade at its foot, the disc in the corner. The flagship's signature, nothing else.
     */
    private fun cover(c: Context, cv: Canvas, s: Surface, np: NowPlaying?, p: Float): Scene {
        val full = RectF(0f, 0f, s.w, s.h)
        val k = (minOf(s.w, s.h) / 150f).coerceIn(0.8f, 1.3f)
        val art = np?.art
        cv.save(); cv.clipPath(s.shape)
        if (art != null) cv.drawBitmap(art, null, cover(art, full), Paint(Paint.FILTER_BITMAP_FLAG))
        else Glyphs.record(cv, full, s.ink(s.w / 2, s.h / 2))
        cv.drawRect(full, Paint().apply {
            shader = LinearGradient(0f, s.h * 0.3f, 0f, s.h, 0x00000000, 0xB3000000.toInt(), Shader.TileMode.CLAMP)
        })
        cv.restore()
        val r = (minOf(s.w, s.h) * 0.125f).coerceIn(14f, 22f)
        val cx = s.w - p - r; val cy = s.h - p - r
        disc(cv, s, np, cx, cy, r, r * 0.78f)
        val tw = cx - r - 8f * k - p
        val titleP = c.ink(13.5f * k, Palette.IVORY, 600)
        val lines = wrap(titleOf(np), titleP, tw, 2)
        var y = s.h - p - lines.size * titleP.textSize * 1.18f + (titleP.textSize * 1.18f - capHeight(titleP)) / 2
        for (l in lines) { cv.textTop(l, p, y, titleP); y += titleP.textSize * 1.18f }
        val hits = ArrayList<Hit>()
        Media.openAct(c, np)?.let { hits.add(Hit(full, it, "Open ${np?.app ?: "player"}")) }
        hits += Hit(RectF(cx - r * 1.4f, cy - r * 1.4f, s.w, s.h), Act.Send(TapReceiver.ACTION_PLAY), if (np?.playing == true) "Pause" else "Play")
        return Scene(hits)
    }

    /**
     * Narrow and tall (two columns, three or more rows): the portrait in miniature. The artwork
     * across the width, the title and artist beneath, the line and the disc at the foot.
     */
    private fun slim(c: Context, cv: Canvas, s: Surface, np: NowPlaying?, p: Float): Scene {
        val k = (s.w / 150f).coerceIn(0.75f, 1.4f)
        val r = 18f * k
        val width = s.w - 2 * p
        val footTop = s.h - p - 2 * r
        val artistP = c.meta(s.muted(s.w / 2, s.h * 0.7f), k, 12f)
        val colour = s.ink(s.w / 2, s.h * 0.65f)
        val text = titleOf(np)
        fun block(size: Float, n: Int) = n * size * 1.2f + 4f * k + artistP.textSize * 1.2f
        var a = width
        val room = footTop - 10f * k - (p + a + 10f * k)
        var chosen: Pair<android.text.TextPaint, List<String>>? = null
        // As many whole-word lines as the room holds (up to six), at the largest size that fits
        for (size in listOf(26f, 24f, 22f, 20f, 18f, 17f, 16f, 15f, 14f, 13f).map { it * k }) {
            val tp = c.ink(size, colour, 600)
            val most = ((room - 4f * k - artistP.textSize * 1.2f) / (size * 1.2f)).toInt().coerceIn(1, 6)
            if (fitsWhole(text, tp, width, most)) { val l = wrap(text, tp, width, most); if (block(size, l.size) <= room) { chosen = tp to l; break } }
        }
        if (chosen == null && room > 13f * k * 1.2f * 2) {
            val most = ((room - 4f * k - artistP.textSize * 1.2f) / (13f * k * 1.2f)).toInt().coerceIn(2, 6)
            chosen = c.title(text, colour, width, most, listOf(13f * k), 600)
        }
        if (chosen == null) {
            chosen = c.title(text, colour, width, 2, listOf(13f * k), 600)
            a = minOf(width, footTop - 10f * k - p - 10f * k - block(chosen.first.textSize, chosen.second.size)).coerceAtLeast(36f * k)
        }
        val (tp, lines) = chosen
        val art = RectF(p + (width - a) / 2, p, p + (width - a) / 2 + a, p + a)
        artwork(cv, art, np, s, 10f * k)
        val roomTop = art.bottom + 10f * k; val roomBottom = footTop - 10f * k
        var y = roomTop + ((roomBottom - roomTop) - block(tp.textSize, lines.size)).coerceAtLeast(0f) / 2f
        for (l in lines) { cv.textTop(l, p, y + (tp.textSize * 0.2f) / 2, tp); y += tp.textSize * 1.2f }
        cv.textTop(fit(artistOf(c, np), artistP, width), p, y + 4f * k, artistP)
        return foot(c, cv, s, np, p, s.w - p, s.h - p - r, r, 1.4f * k, 10f * k)
    }

    private fun tile(c: Context, cv: Canvas, s: Surface, np: NowPlaying?): Scene {
        val full = RectF(0f, 0f, s.w, s.h)
        val art = np?.art
        if (art != null) {
            cv.save(); cv.clipPath(s.shape)
            cv.drawBitmap(art, null, cover(art, full), Paint(Paint.FILTER_BITMAP_FLAG))
            // A soft fall of shade, so the disc reads on any artwork
            cv.drawRect(full, Paint().apply {
                shader = LinearGradient(0f, s.h * 0.35f, 0f, s.h, 0x00000000, 0x8C000000.toInt(), Shader.TileMode.CLAMP)
            })
            cv.restore()
        } else Glyphs.record(cv, full, s.ink(s.w / 2, s.h / 2))
        val r = minOf(s.w, s.h) * 0.19f
        val cx = s.w - r - minOf(s.w, s.h) * 0.1f
        val cy = s.h - r - minOf(s.w, s.h) * 0.1f
        disc(cv, s, np, cx, cy, r, r * 0.8f)
        return Scene(listOf(Hit(full, Act.Send(TapReceiver.ACTION_PLAY), if (np?.playing == true) "Pause" else "Play")))
    }

    private fun locked(c: Context, cv: Canvas, s: Surface): Scene {
        // Readable when turned sideways too (12 Nov): a short, wide widget no longer shrinks the note
        val k = (minOf(s.w, s.h) / 164f).coerceIn(0.85f, 1.6f)
        val title = c.statement(s.ink(s.w / 2, s.h / 2 - 10f * k), k).apply { textAlign = Paint.Align.CENTER }
        // Whole, in as many lines as it needs (24 Dec 2026): two at most had cut it to "Tap to let the…" in one column
        // and on the smallest square. A column has the height for a larger size too
        val size = SizeClass.of(s.w, s.h); val column = size == SizeClass.TALL_SLIVER
        val room = if (column || size == SizeClass.MICRO) s.w - 2 * Spec.inset(s.w, s.h) else s.w - 32f * k
        val words = "Tap to let the widget follow your player"; val ink = s.muted(s.w / 2, s.h / 2 + 14f * k)
        val sizes = if (column) listOf(12.5f, 12f, 11.5f, 11f, 10.5f, 10f) else listOf(11.5f * k)
        // Few lines before large letters: at the largest size the thinnest column set one word to a line, a ladder
        val lines = if (!column) 3 else (3..5).firstOrNull { n -> sizes.any { Grammar.fitsWhole(words, Grammar.paint(c, it, ink, 400), room, n) } } ?: 6
        val (note, said) = Sliver.set(c, words, ink, room, lines, sizes, 400)
        note.textAlign = Paint.Align.CENTER
        // The name and the note stand in the middle together, however many lines there are
        val lead = note.textSize * 1.3f; val mid = s.h / 2 - (said.size - 1) * lead / 2
        cv.drawText("Music", s.w / 2, mid - 4f * k, title)
        said.forEachIndexed { i, l -> cv.drawText(l, s.w / 2, mid + 18f * k + i * lead, note) }
        val open = Intent(c, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return Scene(listOf(Hit(RectF(0f, 0f, s.w, s.h), Act.Open(intent = open), "Allow music access")))
    }

    // ---- Parts ----------------------------------------------------------------------------------

    private fun titleOf(np: NowPlaying?) = np?.title?.takeIf { it.isNotEmpty() } ?: "Nothing playing"

    private fun artistOf(c: Context, np: NowPlaying?): String {
        if (np != null) return np.artist.ifEmpty { np.album.ifEmpty { np.app } }
        val idle = Media.idlePlayer(c)
        val name = idle?.let { Media.label(c, it) }
        return when {
            name == null -> "Start any player"
            idle == Media.playWith(c) && idle != Media.lastPlayer(c) -> "Play to start $name"
            else -> "Play to resume $name"
        }
    }

    /** The player's icon and name, small and tracked: it says where the music comes from. */
    private fun eyebrow(c: Context, cv: Canvas, x: Float, top: Float, width: Float, size: Float, np: NowPlaying?, s: Surface) {
        val pkg = np?.pkg ?: Media.idlePlayer(c) ?: return
        val name = (np?.app ?: Media.label(c, pkg)).uppercase()
        val packed = Icons.of(c, pkg)
        val icon = if (packed == null) (np?.icon ?: Media.appIcon(c, pkg)) else null
        var tx = x
        val iconSize = size * 1.5f
        if (packed != null) {
            Icons.draw(cv, packed, RectF(x, top + size * 0.5f - iconSize / 2, x + iconSize, top + size * 0.5f + iconSize / 2))
            tx += iconSize + size * 0.55f
        } else if (icon != null) {
            val r = RectF(x, top + size * 0.5f - iconSize / 2, x + iconSize, top + size * 0.5f + iconSize / 2)
            cv.save(); cv.clipPath(Path().apply { addOval(r, Path.Direction.CW) })
            cv.drawBitmap(icon, null, r, Paint(Paint.FILTER_BITMAP_FLAG)); cv.restore()
            tx += iconSize + size * 0.55f
        }
        val p = c.label(s.muted(x + width / 2, top + size / 2), 1f, size)
        cv.textTop(fit(name, p, x + width - tx), tx, top + size * 0.5f - capHeight(p) / 2, p)
    }

    /** The artwork, or a record where there is none. */
    private fun artwork(cv: Canvas, r: RectF, np: NowPlaying?, s: Surface, corner: Float) {
        val path = Path().apply { addRoundRect(r, corner, corner, Path.Direction.CW) }
        val art = np?.art
        if (art != null) {
            cv.save(); cv.clipPath(path)
            cv.drawBitmap(art, null, r, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            cv.restore()
        } else {
            cv.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.faint(r.centerX(), r.centerY()) })
            Glyphs.record(cv, r, s.ink(r.centerX(), r.centerY()))
        }
        cv.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = s.hairline; color = s.faint(r.centerX(), r.centerY())
        })
    }

    /** The colour the artwork lends, tuned to the face it sits on; the finish's own light if none. */
    private fun accent(s: Surface, np: NowPlaying?, x: Float, y: Float): Int =
        np?.accent?.let { Art.against(it, s.darkInk(x, y)) } ?: s.accent(x, y)

    private fun progress(s: Surface, np: NowPlaying?, r: RectF): Line? {
        if (np == null || np.duration <= 0) return null
        return Line(r, np.progress(), s.faint(r.centerX(), r.centerY()), accent(s, np, r.centerX(), r.centerY()))
    }

    /** The play disc: the one filled shape, in the artwork's colour. */
    private fun disc(cv: Canvas, s: Surface, np: NowPlaying?, cx: Float, cy: Float, r: Float, glyph: Float) {
        val fill = accent(s, np, cx, cy)
        cv.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill })
        val mark = if (lum(fill) > 0.55f) 0xFF15191A.toInt() else Palette.IVORY
        if (np?.playing == true) Glyphs.pause(cv, cx, cy, glyph * 0.9f, mark) else Glyphs.play(cv, cx + glyph * 0.04f, cy, glyph, mark)
    }

    /**
     * The foot of the widget: the progress line running from [left] to the play disc, which sits at
     * [right] on the line's centre [cy]. The disc is the only control; every other tap opens the
     * player, where anything else can be done.
     */
    private fun foot(c: Context, cv: Canvas, s: Surface, np: NowPlaying?, left: Float, right: Float, cy: Float, r: Float,
                     thickness: Float, gap: Float): Scene {
        val cx = right - r
        val line = progress(s, np, RectF(left, cy - thickness, cx - r - gap, cy + thickness))
        disc(cv, s, np, cx, cy, r, r * 0.78f)
        return Scene(taps(c, s, np, cx, cy, r), line)
    }

    /** [b] scaled to cover [r], centred. */
    private fun cover(b: Bitmap, r: RectF): RectF {
        val sc = maxOf(r.width() / b.width, r.height() / b.height)
        val w = b.width * sc; val h = b.height * sc
        return RectF(r.centerX() - w / 2, r.centerY() - h / 2, r.centerX() + w / 2, r.centerY() + h / 2)
    }
}
