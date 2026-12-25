package com.fergusonconsultancy.foldwidgets

import com.cerniera.kit.text.*
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import com.cerniera.kit.Partenza
import com.cerniera.kit.PartenzaRules

/**
 * Settings → Partenza (24 Nov 2026): the TomTom key, the buffer, where the drive starts from, what
 * it sees now, and the log to live with for a week before anything is drawn. Fold Widgets hosts
 * Partenza for the family: Momento and Lume in Fold Taskbar both read what it works out here.
 */
fun Activity.partenzaSection(column: LinearLayout, jobs: Jobs, rebuild: () -> Unit) {
    val me = this
    val zone = java.time.ZoneId.systemDefault()
    column.addView(eyebrow("Partenza"))
    column.addView(label("A live \"leave by\" for your next event with a place, from today's traffic by car. It re-checks from two hours before, more often near the end, and whenever the calendar changes.",
        13f, Palette.MUTED).apply { setPadding(px(4), 0, px(4), px(10)) })

    // ---- Now
    column.addView(card().apply {
        val d = Partenza.stored(me)
        val now = System.currentTimeMillis()
        val (title, note) = when {
            !Partenza.on(me) -> "Off" to "Add a TomTom key below to start."
            !Partenza.calendarAllowed(me) -> "Waiting for the calendar" to "Allow the calendar under Access."
            d == null || now >= d.start -> "Nothing to leave for" to "No event with a place in the next day, or not checked yet. The log under Diagnostics says which."
            else -> PartenzaRules.line(d, zone) to
                "${d.where} · ${d.delayMin} min of the drive is traffic · ${d.bufferMin} min buffer · from ${d.from} · checked ${PartenzaRules.clock(d.checkedAt, zone)}"
        }
        addView(row(title, note, if (Partenza.on(me)) button("Check now", primary = false) {
            android.widget.Toast.makeText(me, "Checking…", android.widget.Toast.LENGTH_SHORT).show()
            // Right here, with the app open: no waiting on a background job
            val app = applicationContext
            jobs.run({ Partenza.check(app, "Check now") }) { rebuild() }
        } else null))
    })

    // ---- The key: kept on this phone only
    column.addView(card().apply {
        val key = Partenza.key(me)
        if (key != null) {
            addView(row("TomTom key", "Saved on this phone, ending ${key.takeLast(4)}",
                button("Remove", primary = false) { Partenza.setKey(me, null); rebuild() }))
        } else {
            addView(row("TomTom key", "From developer.tomtom.com: sign in, open Keys, and copy the key with the Routing and Search APIs. Paste it here; it stays on this phone.", null))
            val field = EditText(me).apply {
                hint = "Paste the key"
                setHintTextColor(Palette.MUTED); setTextColor(Palette.IVORY); textSize = 15f
                typeface = Type.sans(context, 400)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = EditorInfo.IME_ACTION_DONE
                background = rounded(Palette.RAISED, px(14).toFloat(), Palette.HAIRLINE, px(1))
                setPadding(px(14), px(12), px(14), px(12))
            }
            val save = { val k = field.text.toString().trim(); if (k.isNotEmpty()) { Partenza.setKey(me, k); rebuild() } }
            field.setOnEditorActionListener { _, _, _ -> save(); true }
            addView(field, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) })
            addView(button("Save key") { save() }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(14) })
        }
    })

    // ---- Buffer and where the drive starts
    column.addView(card().apply {
        val buffers = listOf(5, 10, 15, 20, 30)
        val b = Partenza.buffer(me)
        addView(row("Buffer", "$b min added to the drive, for parking and walking in", null))
        addView(segments(buffers.map { "$it min" }, buffers.indexOf(b).takeIf { it >= 0 } ?: 1) { i -> Partenza.setBuffer(me, buffers[i]); rebuild() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(14) })
        val loc = Partenza.locationAllowed(me)
        addView(row("Location", "Where the drive starts. Approximate is enough.",
            if (loc) status(true) else button("Allow") { requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), 31) }))
        if (loc) {
            val bg = Partenza.backgroundAllowed(me)
            addView(row("All the time", if (bg) "Re-checks start from where the phone is, even while Fold Widgets is closed"
                else "Without it, re-checks while Fold Widgets is closed start from the last place the phone was seen. Android asks for this on its own page: choose \"Allow all the time\".",
                if (bg) status(true) else button("Allow", primary = false) { locationNotice { requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 32) } }))
        }
    })
}

/**
 * Said before Android asks for location all the time (23 Dec 2026): what is read, when, why, and where
 * it goes, with the way out as plain as the way on. Google Play requires it; it is fair to ask it anyway.
 */
fun Activity.locationNotice(agree: () -> Unit) {
    val dialog = android.app.Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
    val page = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(24), px(24), px(24), px(18))
        addView(label("Location, all the time", 24f, Palette.IVORY, display = true))
        fun words(t: String) = addView(label(t, 14.5f, Palette.IVORY).apply { setPadding(0, px(12), 0, 0) })
        words("Fold Widgets collects location data to work out when to leave for your next event, even when the app is closed or not in use.")
        words("Where you are and where the event is go to TomTom, with the key you added, to time the drive. They go nowhere else, and are never used for adverts.")
        words("Android asks next: choose \"Allow all the time\". Without it, leave-by times start from the last place the phone was seen.")
        addView(label("Privacy policy", 14f, Palette.CHAMPAGNE, 500).apply {
            setPadding(0, px(14), 0, px(14))
            setOnClickListener { runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://cerniera-studio.github.io/privacy/fold-widgets.html"))) } }
        })
        addView(LinearLayout(context).apply {
            gravity = android.view.Gravity.END
            addView(button("Not now", primary = false) { dialog.dismiss() })
            addView(button("Continue") { dialog.dismiss(); agree() }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(12) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })
    }
    dialog.setContentView(android.widget.ScrollView(this).apply {
        background = rounded(Palette.SURFACE, px(24).toFloat(), Palette.HAIRLINE, px(1)); clipToOutline = true; addView(page)
    })
    dialog.window?.apply {
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        val room = resources.displayMetrics.widthPixels - px(32)
        setLayout(minOf(room, px(440)), -2)
    }
    dialog.show()
}

/** Partenza's log (29 Nov 2026): technical, so it lives folded under Settings › Diagnostics. */
fun Activity.partenzaLog(into: LinearLayout) {
    val me = this
    // ---- The log: a week of it against the real diary, before anything is drawn
    into.addView(LinearLayout(me).apply {
        orientation = LinearLayout.VERTICAL
        val lines = Partenza.logLines(me)
        addView(row("Partenza log", if (lines.isEmpty()) "Nothing yet." else "Every check, newest first: the drive, the traffic, where it started, and why it ran.",
            if (lines.isEmpty()) null else button("Share", primary = false) {
                val text = lines.asReversed().joinToString("\n")
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Partenza log").putExtra(Intent.EXTRA_TEXT, text), "Share the Partenza log"))
            }))
        lines.take(12).forEach { l ->
            addView(label(l, 12.5f, Palette.IVORY).apply { setPadding(0, px(6), 0, px(6)) })
        }
        if (lines.size > 12) addView(label("${lines.size - 12} older lines: Share sends them all.", 12.5f, Palette.MUTED).apply { setPadding(0, px(6), 0, px(14)) })
    })
}
