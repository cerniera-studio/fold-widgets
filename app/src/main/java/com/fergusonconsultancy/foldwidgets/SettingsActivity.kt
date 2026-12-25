package com.fergusonconsultancy.foldwidgets

import com.cerniera.kit.WeatherItem
import com.cerniera.kit.text.*
import com.cerniera.kit.Finish
import com.cerniera.kit.SettingsOrder
import com.cerniera.kit.Tier
import com.cerniera.kit.contrast
import android.Manifest
import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast

/**
 * Settings, applying the doctrine to itself: one main action per row, a permission shows its state
 * and only asks when something is missing, choices you compare are tiles of the thing itself.
 */
class SettingsActivity : ComponentActivity() {

    /** Work this page started, dropped when it closes. */
    private val jobs = Jobs()

    override fun onDestroy() { jobs.cancel(); super.onDestroy() }

    private lateinit var column: LinearLayout
    private lateinit var scroller: View

    // Continuity (adaptive quality, 19 Nov 2026): the page is rebuilt on every resume and the
    // activity is rebuilt on a turn, fold or resize, so the typed search and the scroll position
    // are kept here and put back after each rebuild.
    private var query = ""
    private var scrollTo = -1

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        com.cerniera.kit.Crash.install(this, "Fold Widgets")
        if (com.cerniera.kit.Crash.show(this, "Fold Widgets")) return
        edgeToEdge()
        val (scroll, col) = screen()
        column = col
        scroller = scroll
        saved?.let { pendingImageKey = it.getString("imageKey"); query = it.getString("query").orEmpty(); scrollTo = it.getInt("scroll", -1) }
        setContentView(scroll)
        // Debug builds only: every widget drawn as held upright and turned sideways, for the launch test
        if (intent.getStringExtra("open") == "preview" && (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) preview = true
        // Debug builds only: the size matrix and the picker's previews, written to files for the test (22 Nov 2026)
        if (intent.getStringExtra("open") == "matrix" && debuggable) test("matrix") { Matrix.render(it) }
        // Debug builds only: what is read from the phone's real calendar (19 Dec 2026, Campata)
        if (intent.getStringExtra("open") == "real" && debuggable) test("real") { Matrix.real(it) }
        // Debug builds only: Cielo's real forecast, in the widgets' words (23 Dec 2026, Coro)
        if (intent.getStringExtra("open") == "coro" && debuggable) test("coro") { Matrix.coro(it) }
        // Debug builds only: the notice shown before Android asks for location all the time
        if (saved == null && intent.getStringExtra("open") == "location" && debuggable) locationNotice {}
        // Debug builds only, for the windows test: --es search <words> fills the weather search once,
        // as if typed (only on a fresh start, so a rebuild can't simply put it back)
        if (saved == null && debuggable) intent.getStringExtra("search")?.let { query = it; intent.removeExtra("search") }
    }

    /** Debug builds only: a drawing run for the emulator tests, which wait for its .done file. */
    private fun test(name: String, run: (android.content.Context) -> Unit) {
        val app = applicationContext
        jobs.run({
            runCatching { run(app) }.onFailure { android.util.Log.e("FoldWidgets", name, it) }
            java.io.File(app.filesDir, "$name.done").writeText("1")
        })
    }

    private val debuggable get() = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /** Debug builds only: what the weather search holds, written after every rebuild and every change. */
    private fun recordSearch(text: String) {
        if (debuggable) runCatching { java.io.File(filesDir, "search.json").writeText("{\"text\": ${org.json.JSONObject.quote(text)}}") }
    }

    private var preview = false

    // One settings order for every Cerniera app (29 Nov 2026): Access, the app, family, look, technical, notes
    private val order by lazy { SettingsOrder.Check.of(this, lead = Tier.LOOK) }

    /** Each kind at a cover-screen size upright, and the same cell span turned (an estimate of One UI's grid). */
    private fun buildPreview() {
        column.removeAllViews()
        column.addView(label("Upright and turned", 26f, Palette.IVORY, display = true))
        val d = Backdrop.density(this)
        val room = (column.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) - px(40)
        listOf(Kind.MUSIC to android.util.SizeF(256f, 269f), Kind.AGENDA to android.util.SizeF(256f, 269f),
            Kind.WEATHER to android.util.SizeF(190f, 164f), Kind.MONTH to android.util.SizeF(190f, 164f),
            // Momento composed: its face with two sample notes along the foot (21 Nov 2026)
            Kind.MOMENTO to android.util.SizeF(256f, 300f)).forEachIndexed { n, (kind, up) ->
            Momento.sample = if (kind == Kind.MOMENTO) listOf("17:30 · Book club", "Sunset 15:59") else null
            column.addView(eyebrow(kind.name.lowercase()))
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
            val turned = android.util.SizeF(up.width * 1.6f, up.height * 0.62f)
            val total = (up.width + turned.width) * d + px(12)
            val k = minOf(1f, room / total)
            listOf(up, turned).forEachIndexed { i, sz ->
                val bmp = runCatching { Widgets.draw(this, -100 - n, kind, Widgets.Frame(Math.round(sz.width * d), Math.round(sz.height * d), d),
                    Prefs.defaultFinish(this), Backdrop.flatGround(this)).first }.getOrNull() ?: return@forEachIndexed
                line.addView(android.widget.ImageView(this).apply { setImageBitmap(bmp); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER },
                    LinearLayout.LayoutParams(Math.round(sz.width * d * k), Math.round(sz.height * d * k)).apply { if (i > 0) leftMargin = px(12) })
            }
            column.addView(line)
        }
    }

    /**
     * Folding, unfolding or turning the phone rebuilds the page in place, keeping your place on it,
     * instead of Android tearing the activity down (30 Nov 2026: on the emulator the system taskbar
     * resizing the window and the activity being recreated set each other off in a loop).
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!::column.isInitialized) return
        if (preview) { column.post { buildPreview() }; return }
        val at = scroller.scrollY
        build()
        scroller.post { scroller.scrollTo(0, at) }
    }

    override fun onResume() {
        super.onResume()
        if (!::column.isInitialized) return
        if (preview) { column.post { buildPreview() }; return }
        val at = if (scrollTo >= 0) scrollTo else scroller.scrollY
        scrollTo = -1
        build()
        scroller.post { scroller.scrollTo(0, at) }
        Widgets.later { Widgets.renderAll(this) }
        RefreshJob.schedule(this)
        // Unisono: bring Cielo's place across (the first time, or after it changed in Cielo)
        if (Weather.installed(this, Weather.CIELO)) {
            val before = Unisono.place(this)?.let { "${it.name}|${it.lat}|${it.lon}" }
            Widgets.later {
                if (Unisono.sync(this, fresh = true)) {
                    Widgets.renderAll(this, Kind.WEATHER); Widgets.renderAll(this, Kind.MOMENTO)
                    val after = Unisono.place(this)?.let { "${it.name}|${it.lat}|${it.lon}" }
                    if (after != before) runOnUiThread { if (!isFinishing && !isDestroyed && !preview) build() }
                }
            }
        }
        Clockwork.arm(this)
        com.cerniera.kit.Partenza.schedule(this)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("query", query)
        out.putString("imageKey", pendingImageKey)
        if (::scroller.isInitialized) out.putInt("scroll", scroller.scrollY)
    }

    private fun build() {
        column.removeAllViews()
        order.reset()
        column.addView(label("Fold Widgets", 36f, Palette.IVORY, display = true))
        column.addView(label("Music, agenda and weather, in the finishes of the taskbar", 14f, Palette.MUTED).apply { setPadding(0, px(8), 0, 0) })

        // ---- How it works (30 Nov 2026): part of the app's introduction, under its one line, not
        // at the foot below the logs. It explains the finishes and glass that lead the page, so it
        // sits before them; folded, it costs one row. Not a section, so the order check doesn't see it.
        column.addView(folded("notes", "How it works", "The finishes, the glass and how each widget fits its space") { into ->
            into.addView(label(NOTES, 13.5f, Palette.MUTED))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(22) })

        // ---- Access (29 Nov 2026): only what is missing. When everything is allowed it isn't shown.
        val music = Media.allowed(this)
        val cal = Agenda.allowed(this)
        // Google Play's version has neither all-files access nor live mode, so it never asks for them
        val wall = !LiveMode.AVAILABLE || Backdrop.canReadWallpaper()
        val live = !LiveMode.AVAILABLE || LiveMode.enabled(this)
        if (!music || !cal || !wall || !live) {
            order.at("Access", Tier.ACCESS)
            column.addView(eyebrow("Access"))
            column.addView(card().apply {
                if (!music) addView(row("Music", "Follows Spotify, Poweramp or any player. Android files this under notification access; no notification is read.",
                    button("Allow") { startActivity(Media.accessIntent(this@SettingsActivity)) }))
                if (!cal) addView(row("Calendar", "The agenda reads your calendars on the phone",
                    button("Allow") { requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 1) }))
                if (!wall) addView(row("Glass", "The glass reads your wallpaper. Android only lets an app read it with all-files access.",
                    button("Allow") { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) }))
                // Live mode (2 Nov 2026): the widgets' eyes, as the taskbar has its own
                if (!live) addView(row("Live mode", "Each time the home screen comes to rest, one screenshot shows where the launcher has the wallpaper, and each widget is redrawn against what is really behind it. Never saved, never sent, home screen only.",
                    button("Turn on") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }))
            })
        }

        // ---- Look first (29 Nov 2026): changing how the widgets look is what this app is for
        // ---- Finish
        order.at("Finish", Tier.LOOK)
        column.addView(eyebrow("Finish"))
        column.addView(finishGrid(Finish.alphabetical(), { it == Prefs.defaultFinish(this) }) { f ->
            if (f != null) { Prefs.setDefaultFinish(this, f); Prefs.followAll(this) }
            Widgets.later { Widgets.renderAll(this) }
        })
        // The family that wears it (26 Nov 2026): one look for every Cerniera widget on the phone
        val family = Look.followers(this).map { Look.appName(this, it) }.sorted()
        column.addView(label("Choosing here dresses every Cerniera widget, in Fold Widgets" +
            (if (family.isEmpty()) "" else " and in " + family.joinToString(", ").replace(Regex(", ([^,]*)$"), " and $1")) +
            ". Tapping the finish already chosen sends it to them all again. To give one Fold widget its own finish afterwards, hold it on the home screen and open its settings.",
            13f, Palette.MUTED).apply { setPadding(px(4), 0, px(4), 0) })

        // ---- Corners
        order.at("Corners", Tier.LOOK)
        column.addView(eyebrow("Corners"))
        val corners = listOf("Square" to 0, "Soft" to 14, "Round" to 24, "Full" to 32)
        column.addView(segments(corners.map { it.first }, corners.indexOfFirst { it.second == Prefs.radius(this) }.coerceAtLeast(0)) { i ->
            Prefs.setRadius(this@SettingsActivity, corners[i].second); Widgets.later { Widgets.renderAll(this@SettingsActivity) }
        })

        // ---- Glass
        order.at("Glass", Tier.LOOK)
        column.addView(eyebrow("Glass"))
        column.addView(card().apply {
            val seats = Kind.entries.flatMap { Widgets.ids(this@SettingsActivity, it).toList() }
            val seated = seats.count { Backdrop.seatHere(this@SettingsActivity, it) != null }
            val any = seats.any { Backdrop.seat(this@SettingsActivity, it) != null }
            addView(row("Seating", if (seats.isEmpty()) "Add a widget to your home screen first"
                else "$seated of ${seats.size} widgets know where they sit on this screen, held this way. Each screen is learned upright and turned: tap any part of a widget once in each and its glass lines up with the wallpaper behind it.",
                if (any) button("Reset", primary = false) {
                    seats.forEach { com.cerniera.kit.Backdrop.forget(Prefs.of(this@SettingsActivity), it) }
                    build(); Widgets.later { Widgets.renderAll(this@SettingsActivity) }
                } else null))
            for ((key, name) in listOf("image_cover" to "Cover screen image", "image_main" to "Main screen image")) {
                val set = Prefs.of(this@SettingsActivity).getString(key, null) != null
                addView(row(name, if (set) "Your own image is used behind the glass on this screen"
                    else if (!LiveMode.AVAILABLE) "The glass takes your wallpaper's colours. Choose the image you use as this screen's wallpaper and it shows through the glass itself."
                    else "Uses the system wallpaper. If the glass shows the wrong picture here, choose the same image you use as this screen's wallpaper.",
                    if (set) button("Clear", primary = false) { Prefs.of(this@SettingsActivity).edit().remove(key).apply(); Backdrop.invalidate(); Look.changed(this@SettingsActivity); build(); Widgets.later { Widgets.renderAll(this@SettingsActivity) } }
                    else button("Choose", primary = false) { pickImage(key) }))
            }
        })

        // ---- Icons: the marks in the widgets come from the home screen's icon pack
        val packs = Icons.packs(this)
        if (packs.isNotEmpty()) {
            order.at("Icons", Tier.LOOK)
            column.addView(eyebrow("Icons"))
            column.addView(card().apply {
                val inUse = Icons.pack(this@SettingsActivity)
                addView(label("The music widget's player icon is taken from the icon pack you use on the home screen.",
                    13f, Palette.MUTED).apply { setPadding(0, px(14), 0, px(6)) })
                (packs.toList() + (null to "Each app's own icon")).forEach { (pkg, name) ->
                    val on = pkg == inUse
                    addView(row(name, if (on) "In use" else "", if (on) status(true, "In use") else button("Use", primary = false) {
                        Icons.setPack(this@SettingsActivity, pkg); build(); Widgets.later { Widgets.renderAll(this@SettingsActivity) }
                    }))
                }
            })
        }

        // ---- Music (5 Nov 2026): which apps count as players, and what Play starts when idle
        val players = Media.candidates(this)
        if (players.isNotEmpty()) {
            val me = this
            val redraw = { build(); Widgets.later { Widgets.renderAll(me, Kind.MUSIC) } }
            order.at("Music", Tier.APP)
            column.addView(eyebrow("Music"))
            val followed = players.filter { Media.follows(me, it) }
            val choice = Media.playWith(me)
            val last = Media.lastPlayer(me)?.let { Media.label(me, it) }
            val starts = choice?.let { Media.label(me, it) } ?: last?.let { "the last player used, now $it" } ?: "the last player used"
            // One row (29 Nov 2026): the list of every player on the phone opens only when asked for
            column.addView(folded("players", "Players", following(followed.map { Media.label(me, it) }) + ". Play starts $starts.") { into ->
                into.addView(label("Apps that offer a music library are followed from the start; anything else holding a media session, such as the phone's call screen, is not.",
                    13f, Palette.MUTED).apply { setPadding(0, 0, 0, px(6)) })
                players.forEach { pkg ->
                    val on = Media.follows(me, pkg)
                    into.addView(row(Media.label(me, pkg), if (on) "Followed" else "Ignored",
                        toggle(on, Media.label(me, pkg)) { v -> Media.setFollows(me, pkg, v); redraw() }))
                }
                if (followed.isNotEmpty()) {
                    into.addView(row("When nothing is playing", "Play starts $starts", null))
                    (listOf<String?>(null) + followed).forEach { pkg ->
                        val on = pkg == choice
                        into.addView(label(pkg?.let { Media.label(me, it) } ?: "The last player used", 15f, if (on) Palette.CHAMPAGNE else Palette.IVORY, if (on) 600 else 500).apply {
                            setPadding(0, px(12), 0, px(12))
                            setOnClickListener { Media.setPlayWith(me, pkg); redraw() }
                        })
                    }
                }
            })
        }

        // ---- Calendar (5 Nov 2026): for every agenda and month. Calendars and days are per widget.
        if (Agenda.allowed(this)) {
            val me = this
            val redraw = { build(); Widgets.later { Widgets.renderAll(me, Kind.AGENDA); Widgets.renderAll(me, Kind.MONTH) } }
            order.at("Calendar", Tier.APP)
            column.addView(eyebrow("Calendar"))
            column.addView(card().apply {
                val hide = AgendaOptions.hideDeclined(me)
                addView(row("Declined invitations", if (hide) "Left out of the agenda and month" else "Shown in the agenda and month",
                    toggle(!hide, "Show declined invitations") { v -> AgendaOptions.setHideDeclined(me, !v); redraw() }))
                val apps = listOfNotNull(null to "Default",
                    (AgendaOptions.SAMSUNG to "Samsung").takeIf { AgendaOptions.installed(me, AgendaOptions.SAMSUNG) },
                    (AgendaOptions.GOOGLE to "Google").takeIf { AgendaOptions.installed(me, AgendaOptions.GOOGLE) })
                val choice = AgendaOptions.app(me)
                addView(row("A tap opens", choice?.let { Media.label(me, it) } ?: "The phone's default calendar", null))
                if (apps.size > 1) addView(segments(apps.map { it.second }, apps.indexOfFirst { it.first == choice }.coerceAtLeast(0)) { i ->
                    AgendaOptions.setApp(me, apps[i].first); redraw()
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(14) })
                addView(label("Which calendars an agenda shows, and how far ahead, are set on each widget: hold it on the home screen and open its settings.",
                    13f, Palette.MUTED).apply { setPadding(0, 0, 0, px(14)) })
            })
        }

        // ---- Weather
        order.at("Weather", Tier.APP)
        column.addView(eyebrow("Weather"))
        column.addView(card().apply {
            // Unisono (14 Dec 2026): with Cielo on the phone the widget follows Cielo's place and
            // forecast, so the place is shown here but chosen in Cielo
            if (Unisono.on(this@SettingsActivity)) {
                val cielo = Unisono.place(this@SettingsActivity)
                val where = if (cielo?.detail == "Your location") "Your location in Cielo" else "Cielo's first place"
                addView(row(cielo?.name ?: "Cielo", "$where · the same forecast Cielo shows",
                    button("Open Cielo", primary = false) {
                        packageManager.getLaunchIntentForPackage(Weather.CIELO)?.let { startActivity(it) }
                    }))
                addView(label("To change it, set Your location or reorder your places in Cielo. The widget and Momento follow.",
                    13f, Palette.MUTED).apply { setPadding(0, px(2), 0, px(10)) })
                return@apply
            }
            val place = Weather.place(this@SettingsActivity)
            addView(row(place?.name ?: "No place yet", if (place == null) "Search below, or use where the phone is" else "Weather from Open-Meteo, every half hour",
                button("Use my location", primary = place == null) { useLocation() }))
            val field = EditText(this@SettingsActivity).apply {
                hint = "Search a town or city"
                setHintTextColor(Palette.MUTED); setTextColor(Palette.IVORY); textSize = 15f
                typeface = Type.sans(context, 400)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                imeOptions = EditorInfo.IME_ACTION_SEARCH
                background = rounded(Palette.RAISED, px(14).toFloat(), Palette.HAIRLINE, px(1))
                setPadding(px(14), px(12), px(14), px(12))
            }
            val results = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL }
            field.setOnEditorActionListener { v, _, _ -> search(v.text.toString(), results); true }
            // What was typed survives a rebuild (a turn, a fold, a resize, coming back to the app)
            field.setText(query); field.setSelection(query.length)
            field.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(e: android.text.Editable?) { query = e?.toString().orEmpty(); recordSearch(query) }
            })
            recordSearch(field.text.toString())
            addView(field, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) })
            addView(results)
        })

        // ---- What a tap opens (4 Nov): any weather app, offered only if it is on the phone
        column.addView(card().apply {
            val me = this@SettingsActivity
            val choice = Weather.opener(me)
            addView(row("A tap opens", Weather.openerName(me), null))
            val fixed = listOfNotNull(
                (Weather.CIELO to "Cielo").takeIf { Weather.installed(me, Weather.CIELO) },
                (Weather.SAMSUNG_WEATHER to "Samsung").takeIf { Weather.installed(me, Weather.SAMSUNG_WEATHER) },
                Weather.GOOGLE to "Google",
            )
            val other = choice !in fixed.map { it.first }
            val apps = LinearLayout(me).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
            val opts = fixed + ("" to "Other")
            addView(segments(opts.map { it.second }, if (other) opts.size - 1 else opts.indexOfFirst { it.first == choice }.coerceAtLeast(0)) { i ->
                val pkg = opts[i].first
                if (pkg.isEmpty()) apps.visibility = View.VISIBLE
                else { apps.visibility = View.GONE; Weather.setOpener(me, pkg); Widgets.later { Widgets.renderAll(me, Kind.WEATHER) } }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(14) })
            // Other: every app with a launcher entry, by name
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcher, 0)
                .map { it.activityInfo.packageName }.distinct()
                .filter { it != packageName && it !in fixed.map { f -> f.first } }
                .map { it to Media.label(me, it) }.sortedBy { it.second.lowercase() }
                .forEach { (pkg, name) ->
                    apps.addView(label(name, 15f, if (pkg == choice) Palette.CHAMPAGNE else Palette.IVORY, 500).apply {
                        setPadding(0, px(12), 0, px(12))
                        setOnClickListener { Weather.setOpener(me, pkg); build(); Widgets.later { Widgets.renderAll(me, Kind.WEATHER) } }
                    })
                }
            addView(apps)
        })

        // ---- Partenza (24 Nov 2026): leave by, hosted here for the family
        order.at("Partenza", Tier.FAMILY)
        partenzaSection(column, jobs) { build() }

        // ---- Copertina (26 Nov 2026): the sleeve's colours, shared with Solco
        order.at("Copertina", Tier.FAMILY)
        copertinaSection(column)

        // ---- Diagnostics (29 Nov 2026): technical readings, folded at the foot in one row.
        // 30 Nov: Copertina's log joins Partenza's here; the page now ends on this one row.
        val placed = Kind.entries.flatMap { Widgets.ids(this, it).toList() }
        order.at("Diagnostics", Tier.TECHNICAL)
        column.addView(eyebrow("Diagnostics"))
        column.addView(folded("diagnostics", "Readings and logs", "Sharpness, the Partenza and Copertina logs, and the widget sizes. For when something looks wrong.") { into ->
            if (placed.isNotEmpty()) {
                into.addView(row("Sharpness", "Each widget is drawn to the exact pixels it occupies once two taps on it at rest have measured it. Until then it uses the size the launcher reports, which may be wrong and look soft.", null))
                placed.forEach { id ->
                    val d = Prefs.of(this@SettingsActivity).getString("diag_$id", null) ?: return@forEach
                    into.addView(label(d, 12.5f, if (d.contains("measured")) Palette.IVORY else Palette.WARN).apply { setPadding(0, px(8), 0, px(8)) })
                }
            }
            partenzaLog(into)
            copertinaLog(into)
            sizesRow(into)
        })
    }

    /** Rows that fold away and stay open or closed across a rebuild (a toggle inside rebuilds the page). */
    private val openFolds = mutableSetOf<String>()

    private fun folded(key: String, title: String, sub: String, fill: (LinearLayout) -> Unit): View {
        val me = this
        // 30 Nov 2026: the same inset and corners as card(), so the title lines up with every other
        // row on the page instead of touching the card's edge; the chevron sits in a fixed square.
        return LinearLayout(me).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Palette.SURFACE, px(20).toFloat(), Palette.HAIRLINE, px(1))
            setPadding(px(18), px(6), px(18), px(6))
            val body = LinearLayout(me).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, px(10)) }
            val chevron = label("›", 22f, Palette.MUTED, 300).apply {
                gravity = Gravity.CENTER
                width = px(28); height = px(28)
                rotation = if (key in openFolds) 270f else 90f
            }
            addView(row(title, sub, chevron).apply {
                isClickable = true
                setOnClickListener {
                    val open = key !in openFolds
                    if (open) openFolds += key else openFolds -= key
                    (rootView as? android.view.ViewGroup)?.let { android.transition.TransitionManager.beginDelayedTransition(it) }
                    body.visibility = if (open) View.VISIBLE else View.GONE
                    chevron.animate().rotation(if (open) 270f else 90f).setDuration(240).start()
                }
            })
            fill(body)
            body.visibility = if (key in openFolds) View.VISIBLE else View.GONE
            addView(body, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun following(names: List<String>) = when (names.size) {
        0 -> "Following no players"
        1 -> "Following ${names[0]}"
        2 -> "Following ${names[0]} and ${names[1]}"
        else -> "Following ${names[0]}, ${names[1]} and ${names.size - 2} more"
    }

    private fun search(name: String, into: LinearLayout) {
        if (name.isBlank()) return
        into.removeAllViews()
        into.addView(label("Searching…", 13f, Palette.MUTED).apply { setPadding(px(4), px(8), 0, px(8)) })
        jobs.run({ Weather.search(name.trim()) }) { found ->
                into.removeAllViews()
                val list = found.getOrNull()
                if (list.isNullOrEmpty()) {
                    into.addView(label(if (found.isFailure) "Couldn't reach Open-Meteo. Check the connection." else "No places called $name", 13f, Palette.MUTED)
                        .apply { setPadding(px(4), px(8), 0, px(8)) })
                    return@run
                }
                list.forEach { p ->
                    into.addView(row(p.name, p.detail, button("Use", primary = false) { choose(p) }))
                }
        }
    }

    private fun choose(p: Place) {
        Weather.setPlace(this, p)
        RefreshJob.schedule(this)
        val app = applicationContext
        jobs.run({
            runCatching { Weather.refresh(app) }
            Widgets.renderAll(app, Kind.WEATHER)
        })
        build()
    }

    private fun useLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), 2); return
        }
        val app = applicationContext
        jobs.run({
            Weather.here(app)?.let { h ->
                runCatching { Weather.reverseName(app, h) }.getOrNull()?.let { Place(it, h.lat, h.lon) } ?: Place("Here", h.lat, h.lon)
            }
        }) { found ->
            val named = found.getOrNull()
            if (named == null) Toast.makeText(this, "No recent location. Open Maps once, then try again.", Toast.LENGTH_LONG).show()
            else choose(named)
        }
    }

    private fun pickImage(key: String) {
        pendingImageKey = key
        picker.launch(arrayOf("image/*"))
    }

    /** Which screen's image is being chosen: kept across a turn or fold while the picker is open. */
    private var pendingImageKey: String? = null

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val key = pendingImageKey
        pendingImageKey = null
        if (uri == null || key == null) return@registerForActivityResult
        // Without lasting access the glass would lose the picture at the next restart, so say so now
        val kept = runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            .onFailure { android.util.Log.w("FoldWidgets", "image", it) }.isSuccess
        if (!kept) {
            Toast.makeText(this, "That app doesn't let the picture be kept. Save it to the phone, then choose it from there.", Toast.LENGTH_LONG).show()
            return@registerForActivityResult
        }
        Prefs.of(this).edit().putString(key, uri.toString()).apply()
        Backdrop.invalidate()
        Look.changed(this)
        build()
        Widgets.later { Widgets.renderAll(this) }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 2 && grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) useLocation()
        // Partenza's location (31) or location all the time (32), or the calendar (1): look again now
        if (requestCode == 31 || requestCode == 32 || requestCode == 1) com.cerniera.kit.Partenza.schedule(this, now = true)
        build()
        Clockwork.arm(this)
        Widgets.later { Widgets.renderAll(this) }
    }

    companion object {
        val NOTES =
            "Each widget is drawn at its exact size, so the type, artwork and controls scale as you resize it. " +
            "The small and large defaults match the two widgets on your cover screen.\n\n" +
            "The adaptive finishes read what is behind each widget in a grid of zones, as the taskbar reads the screen: dark over light, " +
            "light over dark, with a trace of the colour beneath. Legibility comes first: each zone is checked at its lightest and darkest, " +
            "not its average, and if the type would not reach a contrast of 7 to 1 the finish flips, or its glass thickens just enough. A launcher never tells a widget where it sits, so each one learns it from two of " +
            "your taps" + (if (LiveMode.AVAILABLE) ", or from Live mode" else "") + ". Until then it reads the wallpaper's overall colour.\n\n" +
            (if (LiveMode.AVAILABLE) "The glass is the wallpaper itself, thickened. " else "The glass is your wallpaper, thickened: its colours, or the image itself once you choose it under Glass. ") +
            "Cristallo is clear: near its rim it bends in what lies just beyond the edge, " +
            "as a curved edge bends light. Vetro is frosted and takes the wallpaper's colour. Goccia is a drop of water: its middle magnifies " +
            "a touch, and its wide, rounded rim draws in what lies beyond the edge, so the wallpaper bends as it nears the border. " +
            "Cristallo and Vetro carry one highlight at the upper left; Goccia's light runs right round its rim and returns faintly at the " +
            "lower right, where light leaves a drop. All are cool by day and warm and dim at night. Until a widget is measured its glass is clear and flat, and its size is the launcher's: two taps on it at rest measure it, so a card caught moving in a stack is never taken for its size.\n\n" +
            "As a widget gets smaller, things fall away in a fixed order until only the vital thing is left: the play disc, today's date, " +
            "the temperature. Music has one control, play and pause; any other tap opens the player.\n\n" +
            "The music widget follows the player Android marks as active. Playing beats paused; among equals, the most recent wins."
    }
}

/** The page runs under the system bars, whose icons stay light on the dark ground; screen() keeps its content clear of them. */
private fun ComponentActivity.edgeToEdge() {
    val clear = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
    enableEdgeToEdge(clear, clear)
}

/**
 * Opened by the launcher when a widget is placed or reconfigured: that widget's own finish.
 * Placing works without it too, wearing the default.
 */
class ConfigureActivity : ComponentActivity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        com.cerniera.kit.Crash.install(this, "Fold Widgets")
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        // Leaving without a choice keeps the widget, wearing whatever it wore
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        edgeToEdge()
        val (scroll, column) = screen()
        column.addView(label("This widget", 32f, Palette.IVORY, display = true))
        Widgets.kindOf(this, id)?.let { k -> column.addView(label(Widgets.describe(this, id, k), 14f, Palette.CHAMPAGNE, 500).apply { setPadding(0, px(6), 0, 0) }) }
        column.addView(label("Its finish and what it shows. Follow app keeps this widget in the finish chosen for the whole app.", 14f, Palette.MUTED).apply { setPadding(0, px(8), 0, 0) })
        column.addView(eyebrow("Finish"))
        column.addView(finishGrid(listOf<Finish?>(null) + Finish.alphabetical(),
            { f -> if (f == null) !Prefs.hasOwnFinish(this, id) else Prefs.hasOwnFinish(this, id) && Prefs.finish(this, id) == f }) { f ->
            Prefs.setFinish(this, id, f)
            Widgets.later { Widgets.render(this, id) }
        })
        // Momento: what it shows now and why, and pinning it to one face (Fluido's off switch, per widget)
        if (Widgets.kindOf(this, id) == Kind.MOMENTO) {
            val me = this
            val r = Momento.read(me, id)
            column.addView(eyebrow("Now"))
            val why = when {
                r.pinned -> "Pinned to ${r.face.name.lowercase()}."
                r.quiet -> "Agenda: quiet hours, held still until ${"%02d:00".format(Momento.quietHours(me)?.second ?: 7)}. Music you play still takes the face, and Sveglia's alarm ends them early."
                r.swapped -> "${r.face.name.lowercase().replaceFirstChar { it.uppercase() }}: you tapped its note. Back to the moment at " +
                    java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(Momento.swapEnds(me, id) ?: System.currentTimeMillis())) + "."
                r.offered?.kind == com.cerniera.kit.Kind.LISTENING && Media.now(me)?.playing == true ->
                    "Music: ${Media.now(me)?.app ?: "a player"} is playing, so it has the face until it stops." +
                        (if (r.leave != null) " It's nearly time to go: the leave line rides along, and the agenda takes over ten minutes before you leave." else " Only leaving soon can take it.")
                r.offered != null -> "${r.face.name.lowercase().replaceFirstChar { it.uppercase() }}: ${r.offered.kind.label.lowercase()}, ${r.offered.percent}%. ${r.offered.why}."
                r.learned -> "${r.face.name.lowercase().replaceFirstChar { it.uppercase() }}: nothing is sure enough to change it, and you usually want this at this time."
                else -> "The month: nothing is sure enough (60%) to change it."
            }
            column.addView(label(why, 15f, Palette.IVORY).apply { setPadding(px(4), 0, px(4), px(8)) })
            if (!r.pinned) column.addView(card().apply {
                // Each moment, what it sees now, and its switch (12 Dec 2026): off, it never takes the face or writes a note, on any Momento
                Momento.KINDS.forEach { k ->
                    val m = r.moments.firstOrNull { it.kind == k }
                    val on = Momento.allowed(me, k)
                    addView(row(k.label, if (!on) "Off: never takes the face or writes a note" else m?.let { "${it.percent}% · " + it.reasons.joinToString("\n") } ?: "Not now",
                        toggle(on, k.label) { v -> Momento.allow(me, k, v); Widgets.later { Widgets.renderAll(me, Kind.MOMENTO) }; recreate() }))
                }
            })
            // Quiet hours (12 Dec 2026): for every Momento
            if (!r.pinned) column.addView(card().apply {
                val q = Momento.quietHours(me)
                addView(row("Quiet hours", "Overnight it holds the agenda still and writes no notes but a late knot. Music you play still takes the face; Sveglia's alarm ends them early.",
                    toggle(q != null, "Quiet hours") { on -> Momento.setQuietHours(me, if (on) (q ?: Momento.QUIET[1]) else null); Widgets.later { Widgets.renderAll(me, Kind.MOMENTO) }; recreate() }))
                if (q != null) addView(segments(Momento.QUIET.map { (a, b) -> "%02d–%02d".format(a, b) }, Momento.QUIET.indexOf(q).coerceAtLeast(0)) { i ->
                    Momento.setQuietHours(me, Momento.QUIET[i]); Widgets.later { Widgets.renderAll(me, Kind.MOMENTO) }
                })
            })
            // Composed faces (21 Nov 2026): up to two notes along the foot
            if (!r.pinned) column.addView(card().apply {
                val all = Momento.candidates(me, id, r)
                val now = all.take(2)
                val waiting = all.drop(2)
                addView(row("Notes", "A line or two underneath for anything else worth knowing today, such as your next event, rain later or sunset, a late knot in Nodo or the read you're partway through in Dorso. Two on larger widgets, one on smaller ones, none on the smallest." +
                    (if (now.isNotEmpty()) "\nShowing now: " + now.joinToString("  ·  ") { it.text } else "\nNothing to add right now.") +
                    (if (waiting.isNotEmpty()) "\nAlso waiting: " + waiting.joinToString("  ·  ") { it.text } else "") +
                    "\nTap a note to switch to it for half an hour; Nodo's and Dorso's open their app.",
                    toggle(Momento.notesOn(me, id), "Notes") { on -> Momento.setNotes(me, id, on); Widgets.later { Widgets.render(me, id) } }))
            })
            // Learning (22 Nov 2026): what taps have taught it, and a reset
            if (!r.pinned) column.addView(card().apply {
                val learned = MomentoLearn.summary(me, { Momento.label(it) })
                addView(row("What it has learned",
                    "From your taps, on this phone only: opening the face means it was useful; tapping a note means you wanted that instead. " +
                        "Kept for weekdays and weekends, and by time of day; older taps fade over a few weeks.\n" +
                        (if (learned.isEmpty()) "Nothing yet: it needs a few taps at a time of day before it changes anything." else learned.joinToString("\n")),
                    if (learned.isEmpty()) null else label("Reset", 14f, Palette.CHAMPAGNE, 500).apply {
                        setOnClickListener { MomentoLearn.reset(me); Widgets.later { Widgets.renderAll(me, Kind.MOMENTO) }; recreate() }
                    }))
            })
            column.addView(eyebrow("Shows"))
            val faces = listOf<Kind?>(null, Kind.AGENDA, Kind.MUSIC, Kind.WEATHER, Kind.MONTH)
            column.addView(segments(listOf("Moment", "Agenda", "Music", "Weather", "Month"), faces.indexOf(Momento.pinned(me, id)).coerceAtLeast(0)) { i ->
                Momento.pin(me, id, faces[i]); Widgets.later { Widgets.render(me, id) }
            })
        }
        // Weather: what this widget shows beyond its minimum (31 Oct)
        if (Widgets.kindOf(this, id) == Kind.WEATHER) {
            column.addView(eyebrow("Shows"))
            column.addView(label("Always: the place, the temperature and the conditions. With rain in sight, Cielo's own words for it: \"Rain from\" at 70% or more, \"Rain likely from\" at 50%, \"A chance of showers around\" at 30%, and on a large widget the dry gap between showers. Then, as the widget's size allows, whichever of these you choose, in this order.",
                13f, Palette.MUTED).apply { setPadding(px(4), 0, px(4), px(10)) })
            column.addView(card().apply {
                WeatherItem.entries.forEach { item ->
                    val on = WeatherOptions.on(this@ConfigureActivity, id, item)
                    addView(row(item.label, item.note, toggle(on, item.label) { v ->
                        WeatherOptions.set(this@ConfigureActivity, id, item, v)
                        Widgets.later { Widgets.render(this@ConfigureActivity, id) }
                    }))
                }
            })
        }
        // Agenda: how far ahead, and which calendars (5 Nov)
        if (Widgets.kindOf(this, id) == Kind.AGENDA) {
            val me = this
            val redraw = { Widgets.later { Widgets.render(me, id) } }
            column.addView(eyebrow("Days ahead"))
            column.addView(segments(AgendaOptions.RANGES.map { it.second }, AgendaOptions.RANGES.indexOfFirst { it.first == AgendaOptions.days(me, id) }.coerceAtLeast(0)) { i ->
                AgendaOptions.setDays(me, id, AgendaOptions.RANGES[i].first); redraw()
            })
            val cals = Agenda.calendars(this)
            if (cals.isNotEmpty()) {
                column.addView(eyebrow("Calendars"))
                column.addView(label("This agenda shows the calendars marked Shown. New calendars appear while every calendar is shown.",
                    13f, Palette.MUTED).apply { setPadding(px(4), 0, px(4), px(10)) })
                column.addView(card().apply {
                    val chosen = AgendaOptions.calendars(me, id)
                    cals.forEach { cal ->
                        val on = chosen == null || cal.id in chosen
                        val name = android.text.SpannableString("●  " + cal.name).apply {
                            setSpan(android.text.style.ForegroundColorSpan(cal.colour), 0, 1, 0)
                        }
                        addView(row(cal.name, cal.account, toggle(on, cal.name) { v ->
                            AgendaOptions.setCalendar(me, id, cal.id, v); redraw()
                        }).also { r -> (r.getChildAt(0) as? LinearLayout)?.getChildAt(0)?.let { (it as? android.widget.TextView)?.text = name } })
                    }
                })
            }
        }
        column.addView(button("Done") { finish() }.apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) })
        column.addView(View(this), LinearLayout.LayoutParams(-1, px(20)))
        setContentView(scroll)
        Widgets.later { Widgets.render(this, id) }
    }
}
