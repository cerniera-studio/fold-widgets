package com.fergusonconsultancy.foldwidgets

import com.cerniera.kit.Forecast
import com.cerniera.kit.WeatherItem
import com.cerniera.kit.WeatherCard
import com.cerniera.kit.Skies
import com.cerniera.kit.text.*
import com.cerniera.kit.Spec
import com.cerniera.kit.Sliver
import com.cerniera.kit.SizeClass
import com.cerniera.kit.Surface
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.location.LocationManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** A place for the weather. */
class Place(val name: String, val lat: Double, val lon: Double, val detail: String = "")

/**
 * Weather from Open-Meteo: free, no account, no key. The place is chosen in settings, by name or
 * from the phone's location; the widget refreshes about every half hour when there is a network,
 * and at once when tapped.
 */
object Weather {

    fun place(c: Context): Place? {
        if (Sample.on) return Sample.place()
        // Unisono: with Cielo on the phone, its home place is the widget's (and Momento's)
        if (Unisono.on(c)) Unisono.place(c)?.let { return it }
        val p = Prefs.of(c)
        val name = p.getString("place_name", null) ?: return null
        return Place(name, p.getFloat("place_lat", 0f).toDouble(), p.getFloat("place_lon", 0f).toDouble())
    }

    /** The place chosen in this app's settings: used only when Cielo isn't there to share its own. */
    private fun ownPlace(c: Context): Place? {
        val p = Prefs.of(c)
        val name = p.getString("place_name", null) ?: return null
        return Place(name, p.getFloat("place_lat", 0f).toDouble(), p.getFloat("place_lon", 0f).toDouble())
    }

    fun setPlace(c: Context, place: Place) = Prefs.of(c).edit()
        .putString("place_name", place.name).putFloat("place_lat", place.lat.toFloat()).putFloat("place_lon", place.lon.toFloat())
        .remove("forecast").apply()

    fun forecast(c: Context): Forecast? = when {
        Sample.on -> Sample.forecast()
        // Unisono: Cielo's own forecast for that place, the same numbers Cielo shows
        Unisono.on(c) -> runCatching { parse(JSONObject(Unisono.forecastJson(c)!!)) }.getOrNull()
        else -> runCatching { parse(JSONObject(Prefs.of(c).getString("forecast", null)!!)) }.getOrNull()
    }

    /** Throws if [j] doesn't read back as a forecast the widget can draw. */
    fun parseChecked(j: JSONObject) { parse(j) }

    /**
     * Fetches and keeps the forecast. Network work: never on the main thread. Asks for everything
     * the widget can show; if Open-Meteo refuses any of it, falls back to the forecast that has
     * always worked, so the weather is never lost for want of a detail.
     */
    fun refresh(c: Context) {
        // Unisono: Cielo fetches (if its copy is over half an hour old) and the widget reads that
        if (Unisono.sync(c, fresh = true)) return
        val place = ownPlace(c) ?: return
        // The same place is asked for at most every 15 minutes, and a server that says "too many" or
        // is failing is left alone for a while, longer each time (23 Dec 2026)
        val p = Prefs.of(c)
        val now = System.currentTimeMillis()
        val key = "${place.lat},${place.lon}"
        if (!FetchRules.due(now, key, p.getString("wx_key", null), p.getLong("wx_at", 0L), p.getLong("wx_retry", 0L))) return
        val base = "https://api.open-meteo.com/v1/forecast?latitude=${place.lat}&longitude=${place.lon}&timezone=auto"
        val full = base +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,is_day,wind_speed_10m," +
            "wind_direction_10m,pressure_msl,uv_index,dew_point_2m,visibility" +
            "&hourly=temperature_2m,weather_code,is_day,precipitation_probability,precipitation" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,precipitation_probability_max" +
            "&forecast_days=8&wind_speed_unit=mph"
        val minimal = base + "&current=temperature_2m,weather_code,is_day&hourly=temperature_2m,weather_code,is_day" +
            "&daily=temperature_2m_max,temperature_2m_min&forecast_days=2"
        val json = try {
            try { JSONObject(get(full)).also { parse(it) } }
            catch (e: Exception) { if (e is java.io.IOException && (e as? HttpError)?.refusedAsk != true) throw e; JSONObject(get(minimal)) }
        } catch (e: HttpError) {
            if (e.busy) {
                val fails = p.getInt("wx_fails", 0)
                p.edit().putLong("wx_retry", now + FetchRules.backoff(fails, e.retryAfter)).putInt("wx_fails", fails + 1).apply()
            }
            throw e
        }
        // Air quality and pollen come from a separate service; without them the rest still shows
        runCatching {
            val aq = JSONObject(get("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=${place.lat}&longitude=${place.lon}" +
                "&current=european_aqi,grass_pollen,birch_pollen,alder_pollen&timezone=auto"))
            json.put("aq", aq.getJSONObject("current"))
        }
        json.put("fetched", System.currentTimeMillis())
        parse(json)  // only keep what reads back cleanly
        Prefs.of(c).edit().putString("forecast", json.toString())
            .putString("wx_key", key).putLong("wx_at", now).remove("wx_retry").remove("wx_fails").apply()
    }

    /** Places matching [name], for the settings screen. */
    fun search(name: String): List<Place> {
        val json = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=6&language=en&format=json&name=" + URLEncoder.encode(name, "UTF-8")))
        val results = json.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).map { i ->
            val r = results.getJSONObject(i)
            Place(r.getString("name"), r.getDouble("latitude"), r.getDouble("longitude"),
                listOfNotNull(r.optString("admin1").takeIf { it.isNotEmpty() }, r.optString("country").takeIf { it.isNotEmpty() }).joinToString(", "))
        }
    }

    /** The town a spot is in, from the phone's own geocoder (Open-Meteo's searches by name only). Not on the main thread. */
    fun reverseName(c: Context, p: Place): String? {
        val g = android.location.Geocoder(c)
        val found = if (android.os.Build.VERSION.SDK_INT >= 33) {
            val answer = java.util.concurrent.CompletableFuture<List<android.location.Address>>()
            g.getFromLocation(p.lat, p.lon, 1, object : android.location.Geocoder.GeocodeListener {
                override fun onGeocode(list: MutableList<android.location.Address>) { answer.complete(list) }
                override fun onError(message: String?) { answer.complete(emptyList()) }
            })
            answer.get(8, java.util.concurrent.TimeUnit.SECONDS)
        } else @Suppress("DEPRECATION") g.getFromLocation(p.lat, p.lon, 1)
        return found?.firstOrNull()?.let { it.locality ?: it.subAdminArea ?: it.adminArea }
    }

    /** The phone's last known position, named by the nearest place Open-Meteo knows. */
    fun here(c: Context): Place? {
        if (c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val lm = c.getSystemService(LocationManager::class.java)
        val loc = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time } ?: return null
        return Place("Here", loc.latitude, loc.longitude)
    }

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000; conn.readTimeout = 10_000
        conn.setRequestProperty("User-Agent", "FoldWidgets/1.0")
        try {
            if (conn.responseCode !in 200..299) throw HttpError(conn.responseCode, conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull())
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally { conn.disconnect() }
    }

    internal fun parse(j: JSONObject): Forecast = Forecast.parse(j)

    /** The WMO weather code as words and a sky to draw. */
    fun describe(code: Int): Pair<String, Skies.Sky> = WeatherCard.describe(code)

    fun deg(t: Double) = WeatherCard.deg(t)

    /** Samsung Weather's package (verified against its APK listings). */
    const val SAMSUNG_WEATHER = "com.sec.android.daemonapp"
    /**
     * Cielo's two names: com.fergusonconsultancy.cielo from Officina, com.cerniera.cielo from Google
     * Play (Mechack's choice, 25 Dec 2026: the Play version alone takes the new name).
     */
    val CIELO_NAMES = listOf("com.fergusonconsultancy.cielo", "com.cerniera.cielo")

    /** The Cielo on this phone, under whichever name, or null. */
    fun cielo(c: Context): String? = CIELO_NAMES.firstOrNull { installed(c, it) }
    /** Not an app: the weather in Google search. */
    const val GOOGLE = "google"

    /** What a tap on a weather widget opens: an app's package, or [GOOGLE]. Samsung Weather until chosen. */
    fun opener(c: Context): String = Prefs.of(c).getString("weather_app", null) ?: SAMSUNG_WEATHER
    fun setOpener(c: Context, v: String) = Prefs.of(c).edit().putString("weather_app", v).apply()

    fun openerName(c: Context, v: String = opener(c)): String = when (v) {
        GOOGLE -> "Google"
        SAMSUNG_WEATHER -> "Samsung Weather"
        else -> Media.label(c, v)
    }

    fun installed(c: Context, pkg: String) = runCatching { c.packageManager.getApplicationInfo(pkg, 0); true }.getOrDefault(false)

    /**
     * A tap opens Samsung Weather. Which way in exists is decided at the moment of the tap, not when
     * the widget was drawn: Samsung Weather normally has no Apps-screen icon (it is opened from its
     * own widget), so the usual way in may be missing until it is added there.
     */
    fun openApp(c: Context): Act = Act.Open(intent = Intent(c, TapActivity::class.java)
        .putExtra(TapActivity.EXTRA_RESOLVE, TapActivity.RESOLVE_WEATHER))

    /**
     * Every way into Samsung Weather Android offers this app, best first: its Apps-screen entry,
     * then any main screen it exposes. Null if it shows none.
     */
    fun launchIntent(c: Context): Intent? {
        val pm = c.packageManager
        pm.getLaunchIntentForPackage(SAMSUNG_WEATHER)?.let { return it }
        val main = Intent(Intent.ACTION_MAIN).setPackage(SAMSUNG_WEATHER)
        @Suppress("DEPRECATION")
        val found = pm.queryIntentActivities(main, 0).firstOrNull { it.activityInfo?.exported == true } ?: return null
        return Intent(Intent.ACTION_MAIN).setClassName(SAMSUNG_WEATHER, found.activityInfo.name)
    }
}

/**
 * What a weather widget may show beyond its minimum, chosen per widget in its settings (31 Oct).
 * Every widget shows the place, the temperature and the conditions; these come in as space allows.
 */
object WeatherOptions {
    /** The details, the tiles at the foot of a large widget, in the order they are offered. */
    val DETAILS = listOf(WeatherItem.FEELS, WeatherItem.HUMIDITY, WeatherItem.WIND, WeatherItem.UV, WeatherItem.SUN, WeatherItem.AIR, WeatherItem.POLLEN, WeatherItem.PRESSURE, WeatherItem.VISIBILITY, WeatherItem.DEW)

    /**
     * Weather · Today keeps to today: the hours and the details, no week unless switched on.
     * Weather · Forecast leads with the week (1 Nov: the two looked identical once placed).
     */
    fun on(c: Context, id: Int, item: WeatherItem): Boolean =
        Prefs.of(c).getBoolean("wx_${id}_${item.name}", item != WeatherItem.WEEK || Widgets.forecast(c, id))
    fun set(c: Context, id: Int, item: WeatherItem, on: Boolean) = Prefs.of(c).edit().putBoolean("wx_${id}_${item.name}", on).apply()
}

/** The weather, drawn by the Kit's [WeatherCard] (25 Dec 2026): Cielo's own widget is the same card. This app's part is what it shows, and what a tap opens. */
object WeatherPainter : Painter {

    override fun paint(c: Context, id: Int, canvas: Canvas, s: Surface, spec: Spec): Scene {
        val place = Weather.place(c)
        val fc = Weather.forecast(c)
        val all = RectF(0f, 0f, s.w, s.h)
        if (place == null || fc == null) {
            val title = if (place == null) "Choose a place" else "Fetching ${place.name}"
            WeatherCard.empty(c, canvas, s, spec, title, if (place == null) "Tap to set where the weather is for" else "The forecast arrives in a moment")
            val act = if (place == null) Act.Open(intent = Intent(c, SettingsActivity::class.java)) else Weather.openApp(c)
            return Scene(listOf(Hit(all, act, "Weather: $title")))
        }
        val spoken = WeatherCard.paint(c, canvas, s, spec, place.name, fc, { WeatherOptions.on(c, id, it) }, Widgets.forecast(c, id), Sample.now())
        return Scene(listOf(Hit(all, Weather.openApp(c), spoken + "Open " + Weather.openerName(c))))
    }
}
