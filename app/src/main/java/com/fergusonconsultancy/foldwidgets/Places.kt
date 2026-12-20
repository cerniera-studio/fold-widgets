package com.fergusonconsultancy.foldwidgets

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Rect
import android.os.Bundle

/**
 * Posa (20 Dec 2026): where Cerniera's widgets sit on the page at rest, for Solco, whose grain settles
 * round them in Tronco and Stagione. Read from the launcher's own layout by Live mode, with no
 * screenshot, so Solco hears sooner than the glass does. Only the places cross, only to the family,
 * and only while Solco is the wallpaper.
 */
object Places {
    const val CHANGED = "com.cerniera.WIDGET_PLACES"
    private const val SOLCO = "com.fergusonconsultancy.solco"

    private fun key(w: Int, h: Int) = "places@${w}x$h"
    private var pending: List<PlacesRules.Place>? = null

    /**
     * One look at the page. Returns how long to wait before looking again (ms) when this look can't be
     * trusted alone, or 0 when there is nothing more to do.
     */
    fun look(c: Context, seen: List<Pair<Rect, String>>, w: Int, h: Int): Long {
        val p = Prefs.of(c)
        val now = PlacesRules.tidy(seen.map { (b, pkg) -> PlacesRules.Place(b.left, b.top, b.width(), b.height(), pkg) }, w, h)
        val told = PlacesRules.decode(p.getString(key(w, h), null))
        val known = PlacesRules.decode(p.getString("places_known@${w}x$h", null)) ?: emptyList()
        return when (PlacesRules.judge(now, told, pending, known)) {
            PlacesRules.Verdict.SAME -> { pending = null; 0L }
            PlacesRules.Verdict.AGAIN -> { pending = now; AGAIN_MS }
            PlacesRules.Verdict.TELL -> {
                pending = null
                p.edit().putString(key(w, h), PlacesRules.encode(now)).putString("places_known@${w}x$h", PlacesRules.encode(PlacesRules.learn(known, now))).apply()
                android.util.Log.i("FoldWidgets", "Places: ${now.size} on ${w}x$h: " + now.joinToString(" ") { "${it.left},${it.top},${it.width},${it.height}" })
                tell(c)
                0L
            }
        }
    }

    /** Solco re-reads. Also sent as Live mode goes on or off, since without it nothing is known. */
    fun tell(c: Context) { runCatching { c.sendBroadcast(Intent(CHANGED).setPackage(SOLCO)) } }

    /** The places last told for every screen size, or none while Live mode is off. */
    fun cursor(c: Context): Cursor {
        val live = LiveService.enabled(c)
        val out = MatrixCursor(arrayOf("left", "top", "width", "height", "screen_w", "screen_h", "package"))
        out.extras = Bundle().apply { putBoolean("live", live) }
        if (!live) return out
        for ((k, v) in Prefs.of(c).all) {
            if (!k.startsWith("places@")) continue
            val s = k.removePrefix("places@").split("x").mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: continue
            PlacesRules.decode(v as? String)?.forEach { out.addRow(arrayOf<Any>(it.left, it.top, it.width, it.height, s[0], s[1], it.pkg)) }
        }
        return out
    }

    /** Solco's grain has settled on this page and it saved a still of it: only this page's glass redraws. */
    fun redrawPage(c: Context) {
        val s = Backdrop.screenSize(c)
        val here = PlacesRules.decode(Prefs.of(c).getString(key(s.x, s.y), null)) ?: return
        for (k in Kind.entries) for (id in Widgets.ids(c, k)) {
            val seat = Backdrop.seat(c, id)?.takeIf { it.screenW == s.x && it.screenH == s.y } ?: continue
            if (here.any { it.pkg == c.packageName && PlacesRules.near(it.left, seat.left) && PlacesRules.near(it.top, seat.top) && PlacesRules.near(it.width, seat.width) && PlacesRules.near(it.height, seat.height) }) Widgets.render(c, id)
        }
        Look.tell(c, here.map { it.pkg }.toSet())
    }

    /** Long enough for a stack card to finish turning. */
    private const val AGAIN_MS = 350L
}

/**
 * When a look at the page can be believed, free of Android so it is tested on the JVM. A stack turns
 * every 8 seconds and a page slides as it is swiped, so a widget can be caught part-way or briefly
 * missing. Solco's grain must not stir for either.
 */
object PlacesRules {
    data class Place(val left: Int, val top: Int, val width: Int, val height: Int, val pkg: String)
    enum class Verdict { SAME, AGAIN, TELL }

    private const val SAME_PX = 3
    /** Enough for every page of both screens, each way up. */
    private const val KNOWN = 48

    fun near(a: Int, b: Float) = Math.abs(a - b) <= SAME_PX
    private fun same(a: Place, b: Place) = near(a.left, b.left.toFloat()) && near(a.top, b.top.toFloat()) && near(a.width, b.width.toFloat()) && near(a.height, b.height.toFloat())
    fun same(a: List<Place>, b: List<Place>) = a.size == b.size && a.all { x -> b.any { same(x, it) } }

    /**
     * The widgets wholly on this page, one for each place: the launcher also reports the pages either
     * side, and every card of a stack, one behind another.
     */
    fun tidy(seen: List<Place>, w: Int, h: Int): List<Place> {
        val out = ArrayList<Place>()
        for (p in seen) if (p.width > 20 && p.height > 20 && p.left >= -SAME_PX && p.top >= -SAME_PX && p.left + p.width <= w + SAME_PX && p.top + p.height <= h + SAME_PX && out.none { same(it, p) }) out += p
        return out.sortedWith(compareBy({ it.top }, { it.left }))
    }

    /**
     * Places seen at rest before are told at once. A place never seen before, or a page that has only
     * lost widgets (a card part-way through its turn looks like that), must be seen twice.
     */
    fun judge(now: List<Place>, told: List<Place>?, pending: List<Place>?, known: List<Place>): Verdict {
        if (told != null && same(now, told)) return Verdict.SAME
        if (pending != null && same(now, pending)) return Verdict.TELL
        val onlyLost = told == null || now.all { x -> told.any { same(x, it) } }
        return if (!onlyLost && now.all { x -> known.any { same(x, it) } }) Verdict.TELL else Verdict.AGAIN
    }

    fun learn(known: List<Place>, now: List<Place>): List<Place> = (now + known.filter { k -> now.none { same(it, k) } }).take(KNOWN)

    fun encode(l: List<Place>) = l.joinToString(";") { "${it.left},${it.top},${it.width},${it.height},${it.pkg}" }
    /** Null when nothing was ever kept; an empty list is a page with no widgets. */
    fun decode(s: String?): List<Place>? = s?.split(";")?.mapNotNull { e ->
        val p = e.split(","); if (p.size != 5) return@mapNotNull null
        Place(p[0].toIntOrNull() ?: return@mapNotNull null, p[1].toIntOrNull() ?: return@mapNotNull null, p[2].toIntOrNull() ?: return@mapNotNull null, p[3].toIntOrNull() ?: return@mapNotNull null, p[4])
    }
}
