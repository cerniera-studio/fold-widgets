package com.fergusonconsultancy.foldwidgets

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject

/**
 * Unisono (14 Dec 2026). Mechack: "the weather widget takes Cielo's forecast and place."
 *
 * Until now the weather widget fetched its own forecast for a place fixed in Settings, while
 * Momento's rain note came from Cielo's place, so the two could disagree side by side. Now, with
 * Cielo on the phone, the widget, Momento's weather face and its sunset all read Cielo's home
 * place ("Your location", else Cielo's first place) and the very forecast Cielo keeps for it,
 * from `content://com.cerniera.cielo.sky/home`. One place, one fetch, one set of numbers.
 *
 * The widget's own place is kept untouched and used only if Cielo is missing (or too old to
 * share), so nothing is lost if Cielo ever goes.
 */
object Unisono {
    private val URI: Uri by lazy { Uri.parse("content://com.cerniera.cielo.sky/home") }
    /** Ask Cielo to fetch first when its copy is older than this (the widget's own cadence). */
    private const val MAX_AGE = 30 * 60_000L

    /** Cielo is on the phone and has answered at least once, so its place is the widget's. */
    fun on(c: Context): Boolean = Weather.installed(c, Weather.CIELO) && Prefs.of(c).contains("cielo_place_name")

    fun place(c: Context): Place? {
        val p = Prefs.of(c)
        val name = p.getString("cielo_place_name", null) ?: return null
        return Place(name, p.getFloat("cielo_place_lat", 0f).toDouble(), p.getFloat("cielo_place_lon", 0f).toDouble(),
            if (p.getBoolean("cielo_place_here", false)) "Your location" else "")
    }

    fun forecastJson(c: Context): String? = Prefs.of(c).getString("cielo_forecast", null)

    /**
     * Brings Cielo's place and forecast across. With [fresh], Cielo first fetches if its copy is
     * over half an hour old. False when Cielo isn't there, is too old to share, or has nothing yet:
     * the widget then fetches for itself as before.
     */
    fun sync(c: Context, fresh: Boolean): Boolean {
        if (!Weather.installed(c, Weather.CIELO)) return false
        val cr = c.contentResolver
        if (fresh) runCatching { cr.call(URI, "refresh", MAX_AGE.toString(), null) }
        val row = runCatching {
            cr.query(URI, null, null, null, null)?.use { cur ->
                if (!cur.moveToFirst()) null
                else Row(cur.getString(cur.getColumnIndexOrThrow("name")), cur.getDouble(cur.getColumnIndexOrThrow("lat")),
                    cur.getDouble(cur.getColumnIndexOrThrow("lon")), cur.getInt(cur.getColumnIndexOrThrow("here")) == 1,
                    cur.getString(cur.getColumnIndexOrThrow("forecast")))
            }
        }.getOrNull() ?: return false
        val json = runCatching { adapt(JSONObject(row.forecast)) }.getOrNull() ?: return false
        if (runCatching { Weather.parseChecked(json) }.isFailure) return false
        Prefs.of(c).edit()
            .putString("cielo_place_name", row.name).putFloat("cielo_place_lat", row.lat.toFloat())
            .putFloat("cielo_place_lon", row.lon.toFloat()).putBoolean("cielo_place_here", row.here)
            .putString("cielo_forecast", json.toString())
            .apply()
        return true
    }

    private class Row(val name: String, val lat: Double, val lon: Double, val here: Boolean, val forecast: String)

    /**
     * Cielo keeps wind in km/h (it converts as it draws); the widget's tiles read mph, as its own
     * fetch asked for. Everything else is read as it is: the widget's parse sets yesterday aside.
     */
    fun adapt(j: JSONObject): JSONObject {
        val units = j.optJSONObject("current_units")
        val cur = j.optJSONObject("current") ?: return j
        val unit = units?.optString("wind_speed_10m").orEmpty()
        if (unit != "mp/h" && unit != "mph" && cur.has("wind_speed_10m") && !cur.isNull("wind_speed_10m")) {
            cur.put("wind_speed_10m", cur.getDouble("wind_speed_10m") / 1.609344)
            units?.put("wind_speed_10m", "mp/h")
        }
        return j
    }
}

/** Cielo says its home forecast or place moved: bring it across and redraw. */
class UnisonoReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = c.applicationContext
        val done = goAsync()
        Thread {
            try {
                if (Unisono.sync(app, fresh = true)) {
                    Widgets.renderAll(app, Kind.WEATHER)
                    Widgets.renderAll(app, Kind.MOMENTO)
                }
            } finally { done.finish() }
        }.start()
    }
}
