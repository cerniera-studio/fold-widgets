package com.fergusonconsultancy.foldwidgets

import com.cerniera.kit.Coro
import com.cerniera.kit.text.*
import com.cerniera.kit.Spec
import com.cerniera.kit.Sliver
import com.cerniera.kit.SizeClass
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import com.cerniera.kit.Moment
import com.cerniera.kit.Rules
import com.cerniera.kit.SensoEvent
import com.cerniera.kit.SensoPlaying
import com.cerniera.kit.SensoRain
import com.cerniera.kit.Signals
import com.cerniera.kit.Kind as Moments

/**
 * Momento (Fluido phase 2, 18 Nov 2026): one widget that becomes whichever widget the moment needs.
 *
 *  - Leaving soon (an event within 45 minutes, somewhere you'd go): the agenda.
 *  - Listening (something playing): the music widget.
 *  - Rain coming (Cielo's next rain, or this app's own forecast, within two hours): the weather.
 *  - An occasion today (an all-day event, in the morning): the agenda, which leads with it.
 *  - Sunset (the golden hour on a dry evening, 21 Nov 2026): the weather, whose sun tile gives the time.
 *  - Winding down (late, on the charger): the agenda, so tomorrow's first event is the last thing seen.
 *  - Otherwise: the month.
 *
 * The moments are the Kit's own (Senso's rules), read from what is on the phone when the widget is
 * drawn, so Momento, Lume in Fold Taskbar and the rest of the family agree on what the moment is.
 * Music actually playing takes the face whatever else is near (12 Dec 2026), giving way only to
 * leaving soon. Rules of trust: one thing at a time, only above 60%; what it showed holds against flicker;
 * Settings → Momento says what each one sees and why; and each can be pinned to one face, which
 * turns Fluido off for it.
 */
object Momento {

    /** What each moment turns the widget into. */
    private val FACE = mapOf(
        Moments.LEAVING_SOON to Kind.AGENDA, Moments.LISTENING to Kind.MUSIC, Moments.RAIN_COMING to Kind.WEATHER,
        Moments.OCCASION to Kind.AGENDA, Moments.SUNSET to Kind.WEATHER, Moments.WINDING_DOWN to Kind.AGENDA,
        Moments.WAKING to Kind.AGENDA,
    )
    val KINDS = FACE.keys

    /** The face when nothing is strong enough to say. */
    val REST = Kind.MONTH

    private val CIELO: Uri get() = Uri.parse("content://com.cerniera.cielo.rain/next")

    /** The pinned face for widget [id], or null: follow the moment. */
    fun pinned(c: Context, id: Int): Kind? = Prefs.of(c).getString("momento_pin_$id", null)?.let { n -> Kind.entries.firstOrNull { it.name == n } }
    fun pin(c: Context, id: Int, k: Kind?) = Prefs.of(c).edit().apply { if (k == null) remove("momento_pin_$id") else putString("momento_pin_$id", k.name) }.apply()

    // ---- What the phone knows now ------------------------------------------------------------

    /** Cielo's rain when it shares it, otherwise this app's own forecast (the weather widget's). */
    private fun rain(c: Context, now: Long): SensoRain? {
        val shared = runCatching {
            c.contentResolver.query(CIELO, null, null, null, null)?.use { cur ->
                if (!cur.moveToFirst()) Unit
                else SensoRain(cur.getLong(cur.getColumnIndexOrThrow("starts_at")), cur.getFloat(cur.getColumnIndexOrThrow("chance")))
            }
        }.getOrNull()
        if (shared is SensoRain) return shared
        if (shared == Unit) return null  // Cielo answered: no rain in sight
        // Our own forecast: the coming hours, each with its hour of the day
        val fc = Weather.forecast(c) ?: return null
        if (now - fc.fetched > 3 * 3_600_000L) return null
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val thisHour = cal.get(java.util.Calendar.HOUR_OF_DAY)
        fc.hours.take(12).forEachIndexed { i, h ->
            val chance = h.rain ?: return@forEachIndexed
            if (chance < 40) return@forEachIndexed
            // Hours run on from now; the first may be this hour
            val ahead = Math.floorMod(h.hour - thisHour, 24).let { if (i > 0 && it == 0) 24 else it }
            val at = java.util.Calendar.getInstance().apply {
                timeInMillis = now; set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
                add(java.util.Calendar.HOUR_OF_DAY, ahead)
            }.timeInMillis
            return SensoRain(at, chance / 100f, from = "Open-Meteo")
        }
        return null
    }

    private fun event(c: Context, id: Int, now: Long): SensoEvent? =
        runCatching { Agenda.ahead(c, id).firstOrNull { !it.allDay && it.begin > now } }.getOrNull()
            ?.let { SensoEvent(it.title, it.begin, it.end, it.location.ifBlank { null }) }

    /** Today's first all-day event in this widget's calendars: a birthday, an anniversary. */
    private fun occasion(c: Context, id: Int, now: Long): SensoEvent? = runCatching {
        val today = Agenda.dayKey(java.util.Calendar.getInstance().apply { timeInMillis = now })
        Agenda.ahead(c, id).firstOrNull { it.allDay && it.day == today }
    }.getOrNull()?.let { SensoEvent(it.title, it.begin, it.end, null, allDay = true) }

    /** The sky over the weather's place (the sunset is local), Leeds until one is set. */
    private fun sky(c: Context): com.cerniera.kit.Sky.Place =
        Weather.place(c)?.takeIf { it.lat != 0.0 || it.lon != 0.0 }?.let { com.cerniera.kit.Sky.Place(it.name, it.lat, it.lon) }
            ?: com.cerniera.kit.Sky.Place.LEEDS

    private fun playing(c: Context, now: Long): SensoPlaying? = runCatching { Media.now(c) }.getOrNull()?.let {
        SensoPlaying(it.pkg, it.title, it.artist, it.playing, if (it.playing) now else lastPaused(c, it.pkg, it.title, now))
    }

    /** When the track last stopped playing, remembered across draws, so "paused just now" can count. */
    private fun lastPaused(c: Context, pkg: String, title: String, now: Long): Long {
        val p = Prefs.of(c); val key = "$pkg|$title"
        if (p.getString("momento_paused_key", null) != key) p.edit().putString("momento_paused_key", key).putLong("momento_paused_at", now).apply()
        return p.getLong("momento_paused_at", now)
    }

    private fun headphones(c: Context): Boolean? = runCatching {
        val worn = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET)
        c.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in worn }
    }.getOrNull()

    private fun charging(c: Context): Boolean? = runCatching {
        (c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    }.getOrNull()

    fun signals(c: Context, id: Int, now: Long = System.currentTimeMillis()) = Signals(
        playing = playing(c, now), headphones = headphones(c), charging = charging(c),
        event = event(c, id, now), rain = rain(c, now),
        occasion = occasion(c, id, now), place = sky(c),
        // Partenza's leave-by, worked out in this app (24 Nov 2026)
        leave = runCatching { com.cerniera.kit.Partenza.stored(c) }.getOrNull(),
    )

    /** What widget [id] reads now: every moment, the one offered, and the face it shows. */
    /** [swapped]: showing a note's face after a tap on it. [learned]: the rest face came from learning. */
    /** [leave]: the music kept the face though it's nearly time to go; this is the leave-by line it carries. */
    class Reading(val moments: List<Moment>, val offered: Moment?, val face: Kind, val pinned: Boolean,
                  val swapped: Boolean = false, val learned: Boolean = false, val leave: String? = null,
                  val quiet: Boolean = false)

    // ---- Quiet hours, and moments switched off (12 Dec 2026) -----------------------------------
    //
    // Quiet hours: a window in which Momento holds the agenda still (tomorrow's first things) and
    // writes no notes but a late knot. Music you play still takes the face, and Sveglia's morning
    // ends them early. Moments can be switched off one by one; both apply to every Momento.

    /** The windows Settings offers, as start and end hours. */
    val QUIET = listOf(22 to 7, 23 to 7, 0 to 7, 23 to 8)

    fun quietHours(c: Context): Pair<Int, Int>? = Prefs.of(c).getString("momento_quiet", null)
        ?.split("-")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 }?.let { it[0] to it[1] }
    fun setQuietHours(c: Context, w: Pair<Int, Int>?) =
        Prefs.of(c).edit().apply { if (w == null) remove("momento_quiet") else putString("momento_quiet", "${w.first}-${w.second}") }.apply()

    private fun hourOf(now: Long) = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).hour
    fun isQuiet(c: Context, now: Long): Boolean {
        val (from, to) = quietHours(c) ?: return false
        val h = hourOf(now)
        return if (from <= to) h in from until to else h >= from || h < to
    }

    /** Moments switched off in Settings (by id). */
    fun allowed(c: Context, k: Moments) = k.id !in Prefs.of(c).getStringSet("momento_off", emptySet())!!
    fun allow(c: Context, k: Moments, on: Boolean) {
        val off = Prefs.of(c).getStringSet("momento_off", emptySet())!!.toMutableSet()
        if (on) off.remove(k.id) else off.add(k.id)
        Prefs.of(c).edit().putStringSet("momento_off", off).apply()
    }

    // ---- Waking, from Sveglia (12 Dec 2026) ---------------------------------------------------
    //
    // Sveglia sends com.cerniera.MOMENTO_REFRESH with "woke" (epoch ms) when an alarm is stopped,
    // not snoozed. For the next 45 minutes Momento gives the morning: the agenda (the day's first
    // things), with today's weather and Partenza's leave-by along its foot. Sure at first, easing.
    // It replaces the Kit's own waking guess, which Fold Widgets can't feed (it hears no power events).

    const val WAKE_MS = 45 * 60_000L

    fun woke(c: Context, at: Long) = Prefs.of(c).edit().putLong("momento_woke", at).apply()
    private fun wokeAt(c: Context): Long? = Prefs.of(c).getLong("momento_woke", 0L).takeIf { it > 0L }

    private fun waking(c: Context, now: Long): Moment? {
        val at = wokeAt(c)?.takeIf { it <= now + 60_000L && now - it < WAKE_MS } ?: return null
        val mins = ((now - at).coerceAtLeast(0L) / 60_000f)
        val conf = 0.9f - 0.15f * (mins / 45f)
        val hm = java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()))
        return Moment(Moments.WAKING, conf, "Up at $hm", listOf("Sveglia's alarm stopped at $hm, ${mins.toInt()} min ago · ${"%.2f".format(java.util.Locale.UK, conf)}"))
    }

    // ---- Leaving, while music plays (12 Dec 2026) ----------------------------------------------
    //
    // Music playing keeps its face as leave-by nears, carrying the leave line, and hands the face to
    // the agenda ten minutes before it's time to go. With Partenza's estimate that's its leave-by;
    // without one, half an hour before the event.

    private const val HAND_OVER = 10 * 60_000L

    /** When to leave for the next event: Partenza's leave-by when it has one for this event, else 30 min before. */
    private fun leaveBy(sig: Signals, now: Long): Pair<Long, com.cerniera.kit.Departure?>? {
        val e = sig.event ?: return null
        val d = runCatching { com.cerniera.kit.PartenzaRules.current(sig.leave, e, now) }.getOrNull()
        return (d?.leaveBy ?: (e.start - 30 * 60_000L)) to d
    }

    private fun leaveLine(sig: Signals, d: com.cerniera.kit.Departure?): String? {
        val zone = java.time.ZoneId.systemDefault()
        fun hm(t: Long) = java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(java.time.Instant.ofEpochMilli(t).atZone(zone))
        if (d != null) return "Leave ${hm(d.leaveBy)} · ${d.driveMin} min drive · ${d.title}"
        return sig.event?.let { "${hm(it.start)} · ${it.title}" }
    }

    fun read(c: Context, id: Int, now: Long = System.currentTimeMillis()): Reading {
        if (Sample.on && id < 0) return Reading(emptyList(), null, Sample.face, false)
        pinned(c, id)?.let { return Reading(emptyList(), null, it, true) }
        val sig = signals(c, id, now)
        // Something playing in a followed player (Spotify, Poweramp, whatever Settings › Music follows)
        val playing = sig.playing?.playing == true
        // Senso's moments, each moved by what Momento has learned for this slot of the week. Music
        // that is actually playing is never held back by learning (12 Dec 2026): it takes the face.
        val moments = (Rules.read(sig, now).filter { it.kind in KINDS && it.kind != Moments.WAKING } + listOfNotNull(waking(c, now))).filter { allowed(c, it.kind) }.map { m ->
            val learnt = MomentoLearn.adjust(c, m.kind.id, now)
            val a = if (m.kind == Moments.LISTENING && playing) learnt.coerceAtLeast(0f) else learnt
            if (a == 0f) m else m.copy(confidence = (m.confidence + a).coerceIn(0f, 1f),
                reasons = m.reasons + "learned (${MomentoLearn.describe(MomentoLearn.slot(now)).lowercase()}) · ${"%+.2f".format(java.util.Locale.UK, a)}")
        }.sortedByDescending { it.confidence }
        // Music starting after a note was tapped ends the swap: pressing play is the newer wish
        // (12 Dec 2026, Mechack: Spotify playing, the widget still on the weather he'd tapped to)
        if (playing && swapBeforePlay(c, id)) Prefs.of(c).edit().remove("momento_swap_$id").apply()
        // Quiet hours: the agenda, held still, unless music is playing or Sveglia's morning has begun
        if (isQuiet(c, now) && !(playing && moments.any { it.kind == Moments.LISTENING }) && moments.none { it.kind == Moments.WAKING })
            return Reading(moments, null, Kind.AGENDA, false, quiet = true)
        // A note tapped in the last 30 minutes: its face, until then
        swap(c, id, now)?.let { key ->
            val k = Moments.of(key)
            return Reading(moments, moments.firstOrNull { it.kind == k }, FACE[k] ?: REST, false, swapped = true)
        }
        val held = Prefs.of(c).getString("momento_held_$id", null)?.let { Moments.of(it) }
        // Music playing takes the face from anything but leaving soon, which is time it can't give back;
        // the music then waits in a note. Otherwise Senso's pick, held against flicker.
        val listening = moments.firstOrNull { it.kind == Moments.LISTENING }
        val picked = Rules.pick(moments, KINDS, held)
        // Leaving soon while music plays: the music keeps the face, carrying the leave line, until ten
        // minutes before leave-by (12 Dec 2026)
        val by = if (playing && picked?.kind == Moments.LEAVING_SOON) leaveBy(sig, now) else null
        val keepMusic = by != null && by.first - now > HAND_OVER
        val offered = if (playing && listening != null && (picked?.kind != Moments.LEAVING_SOON || keepMusic)) listening else picked
        val leave = if (keepMusic && offered?.kind == Moments.LISTENING) leaveLine(sig, by!!.second) else null
        if (offered?.kind != held) Prefs.of(c).edit().putString("momento_held_$id", offered?.kind?.id).apply()
        if (offered != null) return Reading(moments, offered, FACE.getValue(offered.kind), false, leave = leave)
        // Nothing sure enough: the month, or the face learned for this slot
        val learned = MomentoLearn.rest(c, now)?.let { Moments.of(it) }?.let { FACE[it] }
        return Reading(moments, null, learned ?: REST, false, learned = learned != null)
    }

    /** The face widget [id] shows now. */
    fun face(c: Context, id: Int): Kind = read(c, id).face

    /** When any Momento may next change by itself: an event coming within 45 minutes, or starting; rain two hours out; a pause running out. */
    fun nextChange(c: Context, now: Long = System.currentTimeMillis()): Long {
        val ids = Widgets.ids(c, Kind.MOMENTO)
        if (ids.isEmpty()) return Long.MAX_VALUE
        val times = mutableListOf<Long>()
        ids.forEach { id -> event(c, id, now)?.let { e -> times += e.start - 45 * 60_000L; times += e.start } }
        // Partenza: leaving soon begins 45 minutes before leave-by; ten and five before, and at it, the face will tighten
        runCatching { com.cerniera.kit.Partenza.stored(c) }.getOrNull()?.let { d ->
            listOf(45, 10, 5, 0).forEach { m -> times += d.leaveBy - m * 60_000L }
            times += d.checkedAt + com.cerniera.kit.PartenzaRules.STALE + 1_000L
        }
        rain(c, now)?.let { r -> times += r.startsAt - 2 * 3_600_000L; times += r.startsAt - 3_600_000L; times += r.startsAt + 15 * 60_000L }
        // A paused track keeps the music face for Rules.PAUSE_GRACE, then gives way
        playing(c, now)?.takeIf { !it.playing }?.let { p -> times += p.since + Rules.PAUSE_GRACE + 1_000L }
        // Quiet hours beginning and ending, on the hour
        quietHours(c)?.let { (from, to) ->
            listOf(from, to).forEach { h ->
                val z = java.time.ZoneId.systemDefault()
                var t = java.time.Instant.ofEpochMilli(now).atZone(z).withHour(h % 24).withMinute(0).withSecond(0).withNano(0)
                if (t.toInstant().toEpochMilli() <= now) t = t.plusDays(1)
                times += t.toInstant().toEpochMilli()
            }
        }
        // The morning after Sveglia's alarm runs out; music hands over to the agenda before leave-by
        wokeAt(c)?.let { times += it + WAKE_MS + 1_000L }
        ids.forEach { id -> event(c, id, now)?.let { e -> times += e.start - 30 * 60_000L - HAND_OVER } }
        runCatching { com.cerniera.kit.Partenza.stored(c) }.getOrNull()?.let { d -> times += d.leaveBy - HAND_OVER }
        // A knot coming due turns its note from a time to "Late"
        knot(c)?.takeIf { !it.late }?.let { times += it.due + 1_000L }
        // A note's swap running out
        Widgets.ids(c, Kind.MOMENTO).forEach { id -> swapEnds(c, id)?.let { times += it + 1_000L } }
        // The golden hour begins 45 minutes before sunset, and ends with it (the top of each hour
        // already redraws for the occasion's morning and the late evening)
        runCatching {
            val zone = java.time.ZoneId.systemDefault()
            com.cerniera.kit.Sky.day(sky(c), java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), zone).sunset?.toEpochMilli()
        }.getOrNull()?.let { set -> times += set - 45 * 60_000L; times += set }
        return times.filter { it > now + 30_000L }.minOrNull() ?: Long.MAX_VALUE
    }

    /** Draws whichever face the moment needs, in place of the widget's own. */
    // ---- Taps, and what they teach (22 Nov 2026) ---------------------------------------------

    private const val SWAP_MS = 30 * 60_000L

    /** The note key widget [id] was swapped to, while the swap lasts. */
    // Stored as "key@until" or "key@until@p", p = 1 if music was playing when the note was tapped
    fun swap(c: Context, id: Int, now: Long = System.currentTimeMillis()): String? {
        val v = Prefs.of(c).getString("momento_swap_$id", null) ?: return null
        val parts = v.split("@")
        val key = parts[0]; val until = parts.getOrNull(1)?.toLongOrNull() ?: 0L
        return key.takeIf { now < until }
    }

    fun swapEnds(c: Context, id: Int): Long? =
        Prefs.of(c).getString("momento_swap_$id", null)?.split("@")?.getOrNull(1)?.toLongOrNull()?.takeIf { it > System.currentTimeMillis() }

    /** A swap made while nothing was playing (or to the music itself, which playing only confirms). */
    private fun swapBeforePlay(c: Context, id: Int): Boolean {
        val parts = Prefs.of(c).getString("momento_swap_$id", null)?.split("@") ?: return false
        return parts[0] != Moments.LISTENING.id && parts.getOrNull(2) != "1"
    }

    /** What brought the face widget [id] shows now: a moment's id, or rest. */
    private fun shown(c: Context, id: Int): String {
        swap(c, id)?.let { return it }
        return Prefs.of(c).getString("momento_held_$id", null) ?: MomentoLearn.REST
    }

    /** A tap on the face: useful now. */
    fun faceTapped(c: Context, id: Int) {
        if (pinned(c, id) != null) return
        MomentoLearn.engaged(c, shown(c, id))
    }

    // Resizing (12 Dec 2026, Mechack's recording): Smart Launcher's resize handles sit over the notes,
    // and a drag's release could land as a tap on one, swapping music for the agenda and back. A note
    // tap within a few seconds of a resize, either side, is not a choice: it's dropped, and unlearned.
    private const val RESIZE_GUARD = 4_000L

    fun resized(c: Context, id: Int) {
        val now = System.currentTimeMillis()
        Prefs.of(c).edit().putLong("momento_resized_$id", now).apply()
        val v = Prefs.of(c).getString("momento_swap_$id", null) ?: return
        val parts = v.split("@")
        val made = (parts.getOrNull(1)?.toLongOrNull() ?: return) - SWAP_MS
        if (now - made in 0..RESIZE_GUARD) {
            parts.getOrNull(3)?.let { shown -> MomentoLearn.unswapped(c, shown, parts[0], made) }
            Prefs.of(c).edit().remove("momento_swap_$id").apply()
        }
    }

    /** A tap on a note: not this, that. Swaps to the note's face for 30 minutes, and learns. */
    fun noteTapped(c: Context, id: Int, key: String) {
        val now = System.currentTimeMillis()
        if (now - Prefs.of(c).getLong("momento_resized_$id", 0L) < RESIZE_GUARD) return
        val was = shown(c, id)
        MomentoLearn.swapped(c, was, key, now)
        val wasPlaying = runCatching { Media.now(c)?.playing == true }.getOrDefault(false)
        // key@until@playing@shown: what was showing is kept so a tap dropped by a resize can be unlearned
        Prefs.of(c).edit().putString("momento_swap_$id", "$key@${now + SWAP_MS}@${if (wasPlaying) 1 else 0}@$was").apply()
        Widgets.render(c, id)
        runCatching { Clockwork.arm(c) }
    }

    /** A moment's name in Settings' words. */
    fun label(key: String) = when (key) {
        MomentoLearn.REST -> "the month"
        "leaving_soon" -> "agenda (next event)"
        else -> Moments.of(key)?.let { k -> FACE[k]?.let { f -> f.name.lowercase() + " (" + k.label.lowercase() + ")" } } ?: key
    }

    // ---- The family's notes: Nodo and Dorso (22 Nov 2026) ----------------------------------------

    private val NODO: Uri get() = Uri.parse("content://com.cerniera.nodo.cues/next")
    private val DORSO: Uri get() = Uri.parse("content://com.cerniera.dorso.reading/current")

    /** Nodo's knot that matters most: the earliest late one, else the next due within two hours. */
    class Knot(val text: String, val due: Long, val late: Boolean, val lateCount: Int)
    fun knot(c: Context): Knot? = runCatching {
        c.contentResolver.query(NODO, null, null, null, null)?.use { cur ->
            if (!cur.moveToFirst()) null
            else Knot(cur.getString(cur.getColumnIndexOrThrow("text")), cur.getLong(cur.getColumnIndexOrThrow("due")),
                cur.getInt(cur.getColumnIndexOrThrow("late")) == 1, cur.getInt(cur.getColumnIndexOrThrow("late_count")))
        }
    }.getOrNull()

    /** The read you're partway through in Dorso, opened in the last week. */
    class Read(val id: String, val title: String, val minutesLeft: Int)
    fun reading(c: Context): Read? = runCatching {
        c.contentResolver.query(DORSO, null, null, null, null)?.use { cur ->
            if (!cur.moveToFirst()) null
            else Read(cur.getString(cur.getColumnIndexOrThrow("id")), cur.getString(cur.getColumnIndexOrThrow("title")),
                cur.getInt(cur.getColumnIndexOrThrow("minutes_left")))
        }
    }.getOrNull()

    /** Notes that open their app rather than swap the face. */
    const val NODO_NOTE = "nodo"
    const val DORSO_NOTE = "dorso"

    /** What a tap on the Nodo or Dorso note opens: Nodo, or Dorso at your page. */
    fun opens(c: Context, key: String): Intent? = when (key) {
        NODO_NOTE -> c.packageManager.getLaunchIntentForPackage("com.cerniera.nodo")
        DORSO_NOTE -> reading(c)?.let { r ->
            c.packageManager.getLaunchIntentForPackage("com.cerniera.dorso")?.putExtra("read", r.id)
        }
        else -> null
    }

    // ---- Composed faces (21 Nov 2026) ----------------------------------------------------------
    //
    // One face, and along its foot up to two notes: what else is worth knowing now, never what the
    // face already shows. The month with "17:30 · Newcastle v Arsenal" and "Sunset 15:59"; the music
    // with "Rain from 19:00". Notes come first from moments nearly sure enough to have taken the
    // face themselves (45% or more), then from the day's facts. Only where there's room: two from
    // 190 dp tall, one from 150 dp, none below. Settings › Momento switches them off per widget.

    /** Notes on (default) or off for widget [id]. */
    fun notesOn(c: Context, id: Int) = Prefs.of(c).getBoolean("momento_notes_$id", true)
    fun setNotes(c: Context, id: Int, on: Boolean) = Prefs.of(c).edit().putBoolean("momento_notes_$id", on).apply()

    /** Sample notes for the settings' debug preview (ids below zero), so a test sees the composition. */
    var sample: List<String>? = null

    /** A moment this close to the threshold is worth a note even when it hasn't the face. */
    const val NOTE_AT = 0.45f

    /** One note: its [key] (a moment, or an app's), its words, and shorter ones for where those don't fit. */
    data class Note(val key: String, val text: String, val short: String? = null)

    /** Coro (23 Dec 2026): what Cielo's glance says of the next twelve hours, from the weather widget's own forecast. */
    private fun glance(c: Context, now: Long): Coro.Line? = Weather.forecast(c)?.sky?.let { Coro.glance(it, now) }

    /** The morning's weather after Sveglia: today's range, then Cielo's words until midnight, as Mattina has them. */
    fun morning(high: Double, low: Double, sky: Coro.Line?): Note {
        val range = "Today ${Weather.deg(high)} / ${Weather.deg(low)}"
        return when {
            sky == null -> Note("rain_coming", range)          // nothing known of the rain: don't promise a dry day
            !sky.wet -> Note("rain_coming", "$range · dry")
            else -> Note("rain_coming", "$range · ${sky.within}", sky.words)
        }
    }

    /** At most two notes for widget [id] beside the face [r] shows, most telling first. */
    fun notes(c: Context, id: Int, r: Reading, now: Long = System.currentTimeMillis()): List<Note> =
        candidates(c, id, r, now).take(2)

    /**
     * Every note worth showing now, most telling first; [notes] takes the first two. Settings lists
     * the rest as "Also waiting", so a note crowded out isn't mistaken for one missing.
     */
    fun candidates(c: Context, id: Int, r: Reading, now: Long = System.currentTimeMillis()): List<Note> {
        if (id < 0) sample?.let { l -> return l.mapIndexed { i, t -> Note(if (i == 0) "leaving_soon" else "sunset", t) } }
        if (r.pinned || !notesOn(c, id)) return emptyList()
        // Quiet hours: only a late knot, which is waiting on you
        if (r.quiet) return knot(c)?.takeIf { it.late }?.let { k ->
            listOf(Note(NODO_NOTE, (if (k.lateCount > 1) "${k.lateCount} late knots · " else "Late · ") + k.text)) } ?: emptyList()
        val s = signals(c, id, now)
        val zone = java.time.ZoneId.systemDefault()
        fun hm(t: Long) = java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(java.time.Instant.ofEpochMilli(t).atZone(zone))
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        fun isToday(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDate() == today
        val out = LinkedHashMap<String, Note>()
        fun note(key: String, text: String?) { if (text != null) out.putIfAbsent(key, Note(key, text)) }
        // The rain in Cielo's words, the same line the weather widget and Cielo itself give (Coro)
        val rain = glance(c, now)?.takeIf { it.wet }?.words
        // The leave line the music carries comes first, before anything else (a tap brings the agenda)
        r.leave?.let { note("leaving_soon", it) }
        // The morning after Sveglia: Partenza's leave-by for today, then today's weather
        if (r.offered?.kind == Moments.WAKING) {
            runCatching { com.cerniera.kit.Partenza.stored(c) }.getOrNull()?.takeIf { it.leaveBy > now && isToday(it.leaveBy) }
                ?.let { d -> note("leaving_soon", "Leave ${hm(d.leaveBy)} · ${d.driveMin} min drive · ${d.title}") }
            Weather.forecast(c)?.takeIf { now - it.fetched < 6 * 3_600_000L }?.let { fc ->
                out.putIfAbsent("rain_coming", morning(fc.high, fc.low, fc.sky?.let { Coro.today(it, now) }))
            }
        }
        // Moments nearly sure enough, whose face isn't the one showing
        r.moments.filter { it.kind != r.offered?.kind && !it.dismissed && it.confidence >= NOTE_AT && FACE[it.kind] != r.face }
            .forEach { m ->
                note(m.kind.id, when (m.kind) {
                    Moments.LEAVING_SOON -> s.event?.let { "${hm(it.start)} · ${it.title}" }
                    Moments.RAIN_COMING -> rain
                    Moments.OCCASION -> s.occasion?.let { "Today · ${it.title}" }
                    Moments.SUNSET -> m.why
                    Moments.LISTENING -> s.playing?.let { (if (it.playing) "Playing · " else "Paused · ") + it.title }
                    else -> null
                })
            }
        // A late knot in Nodo comes before the day's facts: it's waiting on you
        val k = knot(c)
        if (k != null && k.late) note(NODO_NOTE, (if (k.lateCount > 1) "${k.lateCount} late knots · " else "Late · ") + k.text)
        // The day's facts, where the face doesn't already show them
        if (r.face != Kind.AGENDA) {
            note("occasion", s.occasion?.let { "Today · ${it.title}" })
            note("leaving_soon", s.event?.takeIf { isToday(it.start) }?.let { "${hm(it.start)} · ${it.title}" })
        }
        if (r.face != Kind.WEATHER) {
            if (allowed(c, Moments.RAIN_COMING)) note("rain_coming", rain)
            runCatching { com.cerniera.kit.Sky.day(s.place, today, zone).sunset?.toEpochMilli() }.getOrNull()
                ?.takeIf { now < it && it - now < 3 * 3_600_000L }?.let { note("sunset", "Sunset ${hm(it)}") }
        }
        // The read you're partway through, then a knot not yet late (22 Nov 2026, Mechack: the read
        // comes before a knot that can still wait)
        reading(c)?.let { d -> note(DORSO_NOTE, "Carry on · ${d.title} · ${d.minutesLeft} min left") }
        if (k != null && !k.late) note(NODO_NOTE, "${hm(k.due)} · ${k.text}")
        // Never a note for what the face already is
        return out.values.filter { n -> Moments.of(n.key)?.let { FACE[it] } != r.face }
    }

    // ---- The day strip (12 Dec 2026) ------------------------------------------------------------
    //
    // On a Momento with room to spare (the main screen's), a line along the very foot: the next twelve
    // hours, now at the left. Today's events are ticks (the next one in the finish's light and taller),
    // rain is a run of streaks under the line, in the same three steps as its words (Coro, 23 Dec 2026:
    // close at 70%, more open at 50%, short and faint for a chance of showers from 30%), sunset a small
    // half sun, the hours every three. The cover's narrower Momento stays lean: the face and one note.

    /** [rain]: each wet hour, and its chance. */
    class Strip(val from: Long, val to: Long, val events: List<Long>, val rain: List<Pair<Long, Int>>, val sunset: Long?)

    fun strip(c: Context, id: Int, now: Long = System.currentTimeMillis()): Strip {
        val to = now + 12 * 3_600_000L
        val events = runCatching { Agenda.ahead(c, id).filter { !it.allDay && it.begin in now..to }.map { it.begin } }.getOrDefault(emptyList())
        val rain = runCatching {
            val h = Weather.forecast(c)?.sky ?: return@runCatching emptyList<Pair<Long, Int>>()
            val n = h.at(now)
            if (n < 0) emptyList()
            else (n until minOf(n + 13, h.chance.size)).filter { h.chance[it] >= Coro.CHANCE }.map { h.epoch(it) to h.chance[it] }
        }.getOrDefault(emptyList())
        val zone = java.time.ZoneId.systemDefault()
        val set = runCatching { com.cerniera.kit.Sky.day(sky(c), java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), zone).sunset?.toEpochMilli() }
            .getOrNull()?.takeIf { it in now..to }
        return Strip(now, to, events, rain, set)
    }

    /** Room enough for the fuller face: the main screen's Momento, wide and tall. */
    fun roomy(s: com.cerniera.kit.Surface) = s.w >= 300f && s.h >= 230f

    object Painter : com.fergusonconsultancy.foldwidgets.Painter {
        private const val ROW = 20f
        private const val STRIP = 34f
        private const val SECOND = 15f  // a note's second line

        /**
         * The next twelve hours along the foot, from [top] down, at scale [k]: the hours above the line,
         * the line with a fine mark every three hours, events as ticks through it, rain as slanting
         * streaks below, sunset a half sun on it, and now a point of light; the rest is margin, clear
         * of the corner's curve.
         */
        private fun drawStrip(c: Context, canvas: android.graphics.Canvas, s: com.cerniera.kit.Surface, st: Strip, top: Float, k: Float, inset: Float) {
            val x0 = inset + 4f * k; val x1 = s.w - inset - 4f * k
            val labelBase = top + 9f * k
            val y = top + 16f * k
            fun x(t: Long) = x0 + (x1 - x0) * ((t - st.from).toFloat() / (st.to - st.from).toFloat()).coerceIn(0f, 1f)
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { strokeCap = android.graphics.Paint.Cap.ROUND }
            // The line: a quarter of the ink, enough to read on every finish without competing with the face
            p.color = (s.ink(s.w / 2f, y) and 0x00FFFFFF) or 0x44000000; p.strokeWidth = maxOf(s.hairline, 0.9f * k)
            canvas.drawLine(x0, y, x1, y, p)
            // The hours, every three: a fine mark on the line and the hour above it
            val tp = c.meta(s.muted(s.w / 2f, labelBase), k).apply { textSize *= 0.8f; textAlign = android.graphics.Paint.Align.CENTER }
            val zone = java.time.ZoneId.systemDefault()
            var t = java.time.Instant.ofEpochMilli(st.from).atZone(zone).withMinute(0).withSecond(0).withNano(0).plusHours(1)
            while (t.hour % 3 != 0) t = t.plusHours(1)
            while (t.toInstant().toEpochMilli() <= st.to) {
                val hx = x(t.toInstant().toEpochMilli())
                if (hx - x0 > 12f * k && x1 - hx > 8f * k) {
                    canvas.drawLine(hx, y - 2.5f * k, hx, y, p)
                    canvas.drawText("%02d".format(t.hour), hx, labelBase, tp)
                }
                t = t.plusHours(3)
            }
            // Rain: fine streaks slanting down from just under the line, across each wet hour
            p.strokeWidth = 0.9f * k
            st.rain.forEach { (h, chance) ->
                val near = (if (chance >= Coro.SURE) 3.5f else if (chance >= Coro.LIKELY) 5f else 6.5f) * k
                // A whole number to the hour, so the streaks run on evenly from one wet hour into the next
                val hour = (x1 - x0) / 12f
                val gap = hour / Math.round(hour / near).coerceAtLeast(1)
                val fall = if (chance >= Coro.LIKELY) 1f else 0.6f
                var bx = x(h) + gap / 2f; val end = x(h + 3_600_000L)
                p.color = s.muted(bx, y + 5f * k).let { if (chance >= Coro.LIKELY) it else (it and 0x00FFFFFF) or (((it ushr 24) * 7 / 10) shl 24) }
                while (bx <= end) { canvas.drawLine(bx, y + 3f * k, bx - 1.4f * fall * k, y + (3f + 4.5f * fall) * k, p); bx += gap }
            }
            // Sunset: a half sun resting on the line
            st.sunset?.let { st0 ->
                val sx = x(st0); p.color = s.accent(sx, y); p.style = android.graphics.Paint.Style.FILL
                canvas.drawArc(android.graphics.RectF(sx - 4f * k, y - 4f * k, sx + 4f * k, y + 4f * k), 180f, 180f, true, p)
                p.style = android.graphics.Paint.Style.STROKE
            }
            // Events: a tick through the line, the next one taller and in the finish's light
            st.events.sortedBy { it }.forEachIndexed { i, e ->
                val ex = x(e); val next = i == 0
                p.color = if (next) s.accent(ex, y) else s.ink(ex, y); p.strokeWidth = (if (next) 1.8f else 1.2f) * k
                canvas.drawLine(ex, y - (if (next) 7f else 4.5f) * k, ex, y + (if (next) 3.5f else 2f) * k, p)
            }
            // Now: a point of light where the line begins
            p.style = android.graphics.Paint.Style.FILL; p.color = s.accent(x0, y); canvas.drawCircle(x0, y, 2.6f * k, p)
        }

        // ---- 5x6: the face, then the others a tap away, then the hours ahead (24 Dec 2026) ----------

        /** One of the other faces, or an app's note, as a row along the foot. */
        private class Way(val label: String, val text: String, val act: Act, val go: String, val light: Boolean = false, val short: String = text)

        /**
         * What else there is, most telling first: a late knot, then each face not showing with what it would
         * say now, then the other apps' notes. At most [most]; music with nothing playing is the first to go.
         */
        private fun ways(c: Context, id: Int, r: Reading, now: Long, most: Int): List<Way> {
            val notes = candidates(c, id, r, now)
            val zone = java.time.ZoneId.systemDefault()
            fun at(t: Long, p: String) = java.time.format.DateTimeFormatter.ofPattern(p, java.util.Locale.getDefault()).format(java.time.Instant.ofEpochMilli(t).atZone(zone))
            fun swap(k: Moments) = Act.Send(TapReceiver.ACTION_NOTE + ":" + k.id)
            fun app(n: Note) = opens(c, n.key)?.let { Way(if (n.key == NODO_NOTE) "Nodo" else "Dorso", n.text, Act.Open(intent = it), "Open") }
            val faces = ArrayList<Pair<Way, Boolean>>()       // the row, and whether it has something to say
            if (r.face != Kind.AGENDA && Agenda.allowed(c)) {
                val said = notes.firstOrNull { it.key == "leaving_soon" }?.text
                val next = Agenda.ahead(c, id).firstOrNull { !it.allDay && it.begin > now }
                val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                val text = said ?: next?.let { at(it.begin, if (java.time.Instant.ofEpochMilli(it.begin).atZone(zone).toLocalDate() == today) "HH:mm" else "EEE HH:mm") + " · " + it.title }
                faces += Way("Agenda", text ?: "Nothing ahead", swap(Moments.LEAVING_SOON), "Show", r.leave != null && said != null) to (text != null)
            }
            if (r.face != Kind.WEATHER) Weather.forecast(c)?.let { fc ->
                val said = notes.firstOrNull { it.key == "rain_coming" }
                val rain = said?.let { it.short ?: it.text } ?: glance(c, now)?.takeIf { it.wet }?.words
                faces += Way("Weather", "${Weather.deg(fc.temp)} · " + (rain ?: Weather.describe(fc.code).first), swap(Moments.RAIN_COMING), "Show") to true
            }
            if (r.face != Kind.MUSIC && Media.allowed(c)) {
                val np = runCatching { Media.now(c) }.getOrNull()
                faces += Way("Music", np?.let { it.title.ifEmpty { it.app } + if (it.artist.isNotEmpty()) " · ${it.artist}" else "" } ?: "Nothing playing", swap(Moments.LISTENING), "Show", short = np?.title?.ifEmpty { np.app } ?: "Nothing playing") to (np != null)
            }
            val late = notes.firstOrNull { it.key == NODO_NOTE && (it.text.startsWith("Late") || it.text.contains("late knots")) }
            val rest = notes.filter { it != late && (it.key == NODO_NOTE || it.key == DORSO_NOTE) }
            return (listOfNotNull(late?.let(::app)) + faces.filter { it.second }.map { it.first } + rest.mapNotNull(::app) + faces.filter { !it.second }.map { it.first }).take(most)
        }

        private const val WAY = 27f
        private const val HORIZON = 62f

        private fun grand(c: Context, id: Int, canvas: android.graphics.Canvas, s: com.cerniera.kit.Surface, spec: Spec, r: Reading, now: Long): Scene {
            val k = minOf(s.w / 385f, s.h / 480f).coerceIn(0.95f, 1.25f)
            val p = spec.pad
            val ways = ways(c, id, r, now, if (s.h >= 520f) 3 else 2)
            val rowsH = ways.size * WAY * k
            val foot = (if (ways.isEmpty()) 0f else rowsH + 6f * k) + HORIZON * k + p * 0.6f
            val faceH = s.h - foot
            // The face is given exactly the height it has, so it lays itself out for that and nothing is cut
            val above = com.cerniera.kit.Surface(s.finish, s.ground, s.w, faceH, s.radius, s.hairline)
            canvas.save(); canvas.clipRect(0f, 0f, s.w, faceH)
            val scene = Widgets.paintFace(c, id, r.face, canvas, above)
            canvas.restore()
            val hits = ArrayList<Hit>()
            var y = faceH
            for (way in ways) {
                Sliver.rule(canvas, s, p, y)
                val mid = y + WAY * k / 2
                val lp = c.label(s.muted(p + 20f, mid), k, 9.5f)
                canvas.drawText(way.label.uppercase(), p, mid + capHeight(lp) / 2, lp)
                // Show, and a fine arrow: drawn, so it is the same line as everything else
                val gp = c.ink(11.5f * k, s.accent(s.w - p - 20f, mid), 600)
                val arrow = 11f * k; val ax = s.w - p - arrow
                canvas.drawText(way.go, ax - 6f * k - gp.measureText(way.go), mid + capHeight(gp) / 2, gp)
                val a = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = gp.color; strokeWidth = 1.3f * k; style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND }
                canvas.drawPath(android.graphics.Path().apply { moveTo(ax, mid); lineTo(ax + arrow, mid); moveTo(ax + arrow - 3.6f * k, mid - 3.6f * k); lineTo(ax + arrow, mid); lineTo(ax + arrow - 3.6f * k, mid + 3.6f * k) }, a)
                val x = p + 72f * k; val room = ax - 6f * k - gp.measureText(way.go) - 14f * k - x
                val tp = c.ink(13f * k, if (way.light) s.accent(x + 40f, mid) else s.ink(x + 40f, mid), 500)
                val t = if (tp.measureText(way.text) <= room) way.text else way.short
                canvas.drawText(com.cerniera.kit.Grammar.words(t, tp, room) ?: fit(t, tp, room), x, mid + capHeight(tp) / 2, tp)
                hits += Hit(android.graphics.RectF(0f, y, s.w, y + WAY * k), way.act, "${way.go} ${way.label}: ${way.text}")
                y += WAY * k
            }
            // The hours ahead, larger than the notes' own strip, named and with sunset told
            Sliver.rule(canvas, s, p, y); y += 11f * k
            val st = strip(c, id, now)
            val lp = c.label(s.muted(p + 40f, y), k, 9.5f)
            canvas.textTop("NEXT 12 HOURS", p, y, lp)
            st.sunset?.let {
                val t = "Sunset " + java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()))
                val sp = c.meta(s.muted(s.w - p - 30f, y), k, 11.5f); canvas.drawText(t, s.w - p - sp.measureText(t), y + capHeight(lp), sp)
            }
            drawStrip(c, canvas, s, st, y + 13f * k, k * 1.3f, p - 2f)
            val bottom = if (scene.listTop < 0f) -1f else if (scene.listBottom >= 0f) scene.listBottom else faceH - 6f
            return Scene(scene.hits.take(12 - hits.size) + hits, scene.line, scene.listTop, bottom, scene.listScale, scene.listFaceH, scene.live)
        }

        override fun paint(c: Context, id: Int, canvas: android.graphics.Canvas, s: com.cerniera.kit.Surface, spec: Spec): Scene {
            val now = Sample.now()
            val r = read(c, id, now)
            // One column wide: the face has the whole of it
            if (spec.size == SizeClass.TALL_SLIVER) return Widgets.paintFace(c, id, r.face, canvas, s)
            // The main screen's full widget: not in quiet hours, nor with a face pinned or notes switched off
            if (spec.size == SizeClass.CANVAS_STACKED && s.w >= 340f && s.h >= 420f && !r.pinned && !r.quiet && notesOn(c, id)) return grand(c, id, canvas, s, spec, r, now)
            // Two notes from 190 dp tall; one, on a single line, from 150 dp (21 Nov 2026: Mechack's
            // usual Momento is about 165 dp tall); below that the face stays whole
            // The cover's narrower Momento stays lean (12 Dec 2026): the face, and one note at most
            val notes = when {
                s.w < 150f || s.h < 150f -> emptyList()
                s.h < 190f || s.w < 300f -> notes(c, id, r, now).take(1)
                else -> notes(c, id, r, now)
            }
            // The main screen's roomy Momento adds the day strip along its foot (not in quiet hours: they stay still)
            val strip = if (roomy(s) && !r.pinned && !r.quiet) strip(c, id, now) else null
            // The strip grows with the widget, as the face does (12 Dec 2026: at a fixed 30 dp it was lost on a large Momento)
            val k = (s.w / 300f).coerceIn(1f, 1.8f)
            val stripH = if (strip != null) STRIP * k else 0f
            if (notes.isEmpty() && strip == null) return Widgets.paintFace(c, id, r.face, canvas, s)
            // Side by side when both fit half the width, otherwise one under the other
            val p = c.meta(0)
            val half = (s.w - spec.pad * 2 - 16f) / 2f
            val sideBySide = notes.size == 1 || notes.all { p.measureText(it.text) + 10f <= half }
            val rows = if (notes.isEmpty()) 0 else if (sideBySide) 1 else notes.size
            // The rain's words are never cut short of their hour (Coro): the shorter form where there is one,
            // and on a narrow Momento a second line
            val full = s.w - spec.pad * 2 - 10f
            fun words(n: Note, width: Float) = if (n.short != null && p.measureText(n.text) > width) n.short else n.text
            val two = notes.singleOrNull()?.takeIf { it.key == Moments.RAIN_COMING.id }?.let { words(it, full) }
                ?.takeIf { p.measureText(it) > full && fitsWhole(it, p, full, 2) }?.let { even(it, p, full, 2) }
            val more = if (two != null) SECOND else 0f
            val band = (if (rows > 0) rows * ROW + 16f + more else 8f) + stripH
            // The face, in the room above the notes
            val above = com.cerniera.kit.Surface(s.finish, s.ground, s.w, s.h - band, s.radius, s.hairline)
            // The notes keep the margin of the face they stand beneath
            val inset = Spec.of(above).pad
            canvas.save(); canvas.clipRect(0f, 0f, s.w, s.h - band)
            val scene = Widgets.paintFace(c, id, r.face, canvas, above)
            canvas.restore()
            // A hairline, then each note after a small point of the finish's light
            val top = s.h - band
            val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = s.faint(s.w / 2f, top); strokeWidth = s.hairline
            }
            canvas.drawLine(inset, top + 2f, s.w - inset, top + 2f, line)
            strip?.let { drawStrip(c, canvas, s, it, s.h - stripH, k, inset) }
            val dot = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            val hits = mutableListOf<Hit>()
            notes.forEachIndexed { i, note ->
                val key = note.key
                val x = if (sideBySide) inset + i * (half + 16f) else inset
                val rowTop = top + 8f + (if (sideBySide) 0 else i) * ROW
                val width = (if (sideBySide && notes.size > 1) half else s.w - inset * 2) - 10f
                val cy = rowTop + ROW / 2f
                dot.color = s.accent(x, cy)
                canvas.drawCircle(x + 2f, cy, 2f, dot)
                // The leave line the music carries is set in the finish's light: it's the one to act on
                val tp = c.meta(if (r.leave != null && key == "leaving_soon") s.accent(x + 10f, cy) else s.ink(x + 10f, cy))
                val n = words(note, width)
                if (two != null) two.forEachIndexed { l, t -> canvas.drawText(t, x + 10f, cy + capHeight(tp) / 2f + l * SECOND, tp) }
                else canvas.drawText(fit(n, tp, width), x + 10f, cy + capHeight(tp) / 2f, tp)
                // A tap on a note swaps to its face (and teaches Momento); the row is the target
                val area = android.graphics.RectF(x - 6f, rowTop, x + width + 16f, rowTop + ROW + 4f + more)
                // Nodo's and Dorso's notes open their app; the others swap the face (and teach Momento)
                val opens = opens(c, key)
                hits += if (opens != null) Hit(area, Act.Open(intent = opens), n)
                    else Hit(area, Act.Send(TapReceiver.ACTION_NOTE + ":" + key), n)
            }
            // The face's own touch areas, then the notes', within the widget's twelve
            return Scene((scene.hits.take(12 - hits.size) + hits), scene.line, scene.listTop, if (scene.listTop < 0f) -1f else if (scene.listBottom >= 0f) scene.listBottom else s.h - band, scene.listScale, scene.listFaceH, scene.live)
        }
    }
}
