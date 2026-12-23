package com.fergusonconsultancy.foldwidgets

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
 * The weather as last fetched. Everything beyond the temperature, the sky and today's range is
 * optional: Open-Meteo may not give it, and the widget shows only what it has.
 */
class Forecast(
    val temp: Double, val code: Int, val day: Boolean, val high: Double, val low: Double,
    val hours: List<Hour>, val fetched: Long,
    val days: List<Day> = emptyList(),
    val feels: Double? = null, val humidity: Int? = null, val wind: Double? = null, val windDir: Int? = null,
    val pressure: Double? = null, val uv: Double? = null, val visibility: Double? = null, val dew: Double? = null,
    val sunrise: String? = null, val sunset: String? = null, val nextSunrise: String? = null,
    val aqi: Int? = null, val pollen: Pair<String, Double>? = null,
    /** Every hour from today's midnight, for Coro's words; null when the chances of rain are missing. */
    val sky: Coro.Hours? = null,
)
/** [hour] is the hour of day in the place's own time, 0 to 23. */
class Hour(val label: String, val temp: Double, val code: Int, val day: Boolean, val hour: Int = 0, val rain: Int? = null)
class Day(val date: String, val code: Int, val max: Double, val min: Double, val rain: Int? = null)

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

    internal fun parse(j: JSONObject): Forecast {
        val cur = j.getJSONObject("current")
        val daily = j.getJSONObject("daily")
        val hourly = j.getJSONObject("hourly")
        val times = hourly.getJSONArray("time")
        val nowIso = cur.getString("time").take(13)  // yyyy-MM-ddTHH, in the place's own time
        var start = (0 until times.length()).firstOrNull { times.getString(it).take(13) >= nowIso } ?: 0
        start += 1
        val rainH = hourly.optJSONArray("precipitation_probability")
        val hours = (start until minOf(start + 10, times.length())).map { i ->
            val hr = times.getString(i).substring(11, 13).toInt()
            Hour(times.getString(i).substring(11, 13), hourly.getJSONArray("temperature_2m").getDouble(i),
                hourly.getJSONArray("weather_code").getInt(i), hourly.getJSONArray("is_day").getInt(i) == 1, hr,
                rainH?.let { if (it.isNull(i)) null else it.optInt(i) })
        }
        fun num(o: JSONObject, k: String) = if (o.has(k) && !o.isNull(k)) o.getDouble(k) else null
        // Coro: every hour from today's midnight (Cielo's yesterday set aside), as Cielo itself reads them
        val date = cur.getString("time").take(10)
        val h0 = (0 until times.length()).firstOrNull { times.getString(it).take(10) >= date } ?: 0
        val sky = rainH?.let { r ->
            val n = times.length() - h0
            val mm = hourly.optJSONArray("precipitation"); val codes = hourly.getJSONArray("weather_code"); val light = hourly.getJSONArray("is_day")
            Coro.Hours(List(n) { times.getString(h0 + it) }, IntArray(n) { if (r.isNull(h0 + it)) 0 else r.optInt(h0 + it) },
                DoubleArray(n) { if (mm == null || mm.isNull(h0 + it)) 0.0 else mm.optDouble(h0 + it, 0.0) },
                IntArray(n) { codes.optInt(h0 + it) }, BooleanArray(n) { light.optInt(h0 + it, 1) == 1 },
                cur.getInt("weather_code"), (h0 until times.length()).firstOrNull { times.getString(it).take(13) == nowIso }?.minus(h0) ?: -1,
                j.optInt("utc_offset_seconds", 0), j.optLong("fetched", 0L))
        }
        val dTimes = daily.optJSONArray("time")
        val dCode = daily.optJSONArray("weather_code")
        val dRain = daily.optJSONArray("precipitation_probability_max")
        // Cielo's forecast (Unisono) starts with yesterday, for its Ieri curve: today is the first
        // day on or after the place's own date. The widget's own fetch starts at today (dk 0)
        val today = cur.getString("time").take(10)
        val dk = dTimes?.let { t -> (0 until t.length()).firstOrNull { t.getString(it) >= today } } ?: 0
        val days = if (dTimes == null || dCode == null) emptyList() else (dk until dTimes.length()).map { i ->
            Day(dTimes.getString(i), dCode.optInt(i), daily.getJSONArray("temperature_2m_max").getDouble(i),
                daily.getJSONArray("temperature_2m_min").getDouble(i), dRain?.let { if (it.isNull(i)) null else it.optInt(i) })
        }
        val rise = daily.optJSONArray("sunrise"); val set = daily.optJSONArray("sunset")
        val aq = j.optJSONObject("aq")
        val pollen = aq?.let { a ->
            listOf("grass_pollen" to "grass", "birch_pollen" to "birch", "alder_pollen" to "alder")
                .mapNotNull { (k, name) -> num(a, k)?.let { name to it } }.maxByOrNull { it.second }
        }
        return Forecast(
            cur.getDouble("temperature_2m"), cur.getInt("weather_code"), cur.getInt("is_day") == 1,
            daily.getJSONArray("temperature_2m_max").getDouble(dk), daily.getJSONArray("temperature_2m_min").getDouble(dk),
            hours, j.optLong("fetched", 0L), days,
            feels = num(cur, "apparent_temperature"), humidity = num(cur, "relative_humidity_2m")?.toInt(),
            wind = num(cur, "wind_speed_10m"), windDir = num(cur, "wind_direction_10m")?.toInt(),
            pressure = num(cur, "pressure_msl"), uv = num(cur, "uv_index"), visibility = num(cur, "visibility"),
            dew = num(cur, "dew_point_2m"),
            sunrise = rise?.optString(dk)?.takeIf { it.length >= 16 }, sunset = set?.optString(dk)?.takeIf { it.length >= 16 },
            nextSunrise = rise?.optString(dk + 1)?.takeIf { it.length >= 16 },
            aqi = aq?.let { num(it, "european_aqi")?.toInt() }, pollen = pollen, sky = sky,
        )
    }

    /** The WMO weather code as words and a sky to draw. */
    fun describe(code: Int): Pair<String, Glyphs.Sky> = when (code) {
        0 -> "Clear" to Glyphs.Sky.CLEAR
        1 -> "Mainly clear" to Glyphs.Sky.CLEAR
        2 -> "Partly cloudy" to Glyphs.Sky.PARTLY
        3 -> "Overcast" to Glyphs.Sky.CLOUD
        45, 48 -> "Fog" to Glyphs.Sky.FOG
        51, 53, 55, 56, 57 -> "Drizzle" to Glyphs.Sky.DRIZZLE
        61, 63, 66 -> "Rain" to Glyphs.Sky.RAIN
        65, 67 -> "Heavy rain" to Glyphs.Sky.RAIN
        71, 73, 75, 77 -> "Snow" to Glyphs.Sky.SNOW
        80, 81 -> "Showers" to Glyphs.Sky.RAIN
        82 -> "Heavy showers" to Glyphs.Sky.RAIN
        85, 86 -> "Snow showers" to Glyphs.Sky.SNOW
        95 -> "Thunderstorm" to Glyphs.Sky.STORM
        96, 99 -> "Thunder and hail" to Glyphs.Sky.STORM
        else -> "Unsettled" to Glyphs.Sky.CLOUD
    }

    fun deg(t: Double) = "${Math.round(t)}°"

    /** Samsung Weather's package (verified against its APK listings). */
    const val SAMSUNG_WEATHER = "com.sec.android.daemonapp"
    const val CIELO = "com.fergusonconsultancy.cielo"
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
    enum class Item(val label: String, val note: String) {
        HOURLY("Next hours", "Temperature, sky and chance of rain hour by hour"),
        WEEK("Week ahead", "Each day's sky, chance of rain and range"),
        RANGE("Today's high and low", "Beneath the temperature"),
        FEELS("Feels like", "The temperature as it feels"),
        HUMIDITY("Humidity", "Relative humidity"),
        WIND("Wind", "Direction and speed in mph"),
        UV("UV index", "With its level"),
        SUN("Sunrise and sunset", "Whichever comes next"),
        AIR("Air quality", "European index, with its level"),
        POLLEN("Pollen", "The highest of grass, birch and alder"),
        PRESSURE("Pressure", "At sea level, in millibars"),
        VISIBILITY("Visibility", "In kilometres"),
        DEW("Dew point", "Where the air would turn to dew"),
    }

    /** The details, the tiles at the foot of a large widget, in the order they are offered. */
    val DETAILS = listOf(Item.FEELS, Item.HUMIDITY, Item.WIND, Item.UV, Item.SUN, Item.AIR, Item.POLLEN, Item.PRESSURE, Item.VISIBILITY, Item.DEW)

    /**
     * Weather · Today keeps to today: the hours and the details, no week unless switched on.
     * Weather · Forecast leads with the week (1 Nov: the two looked identical once placed).
     */
    fun on(c: Context, id: Int, item: Item): Boolean =
        Prefs.of(c).getBoolean("wx_${id}_${item.name}", item != Item.WEEK || Widgets.forecast(c, id))
    fun set(c: Context, id: Int, item: Item, on: Boolean) = Prefs.of(c).edit().putBoolean("wx_${id}_${item.name}", on).apply()
}

/**
 * The weather. The minimum, at every size: the place, the temperature in Italiana, the conditions
 * and the sky drawn as Bauhaus geometry. Beyond that the widget fills with what it has room for,
 * in this order: today's range and how it feels, the next hours, the week ahead, then details as
 * tiles. A short wide widget lays the minimum out in a row and runs the hours along it; a tall
 * narrow one stacks the week beneath. Which of these appear is chosen per widget.
 *
 * Coro (23 Dec 2026): with rain or snow in sight, Cielo's own words for it stand under the conditions in
 * the finish's light ("Rain likely from 15:00"), and on a large widget Schiarita's dry gap beneath them.
 * The figure gives them the room, then today's range. A widget too small for both lets the words take
 * the conditions' place, whose sky is still drawn. They are never cut short: whole, or not at all.
 */
object WeatherPainter : Painter {

    override fun paint(c: Context, id: Int, canvas: Canvas, s: Surface): Scene {
        val place = Weather.place(c)
        val fc = Weather.forecast(c)
        val all = RectF(0f, 0f, s.w, s.h)
        val p = if (minOf(s.w, s.h) >= 220f) 18f else if (minOf(s.w, s.h) >= 120f) 14f else 10f

        if (place == null || fc == null) {
            // The family's empty state (rule 8, 27 Nov 2026): the label at the top, the statement and its
            // note resting on the foot, the sky's quiet form between. It had been a heading and a note
            // at the top of an otherwise empty card, the widget audit's weather fault.
            val G = com.cerniera.kit.Grammar
            val k = G.scale(s.w, s.h); val ins = G.inset(s.w, s.h, k); val width = s.w - 2 * ins
            val title = if (place == null) "Choose a place" else "Fetching ${place.name}"
            val note = if (place == null) "Tap to set where the weather is for" else "The forecast arrives in a moment"
            val tile = G.shape(s.w, s.h) == com.cerniera.kit.Grammar.Shape.TILE
            val top = if (tile) ins else G.eyebrow(c, canvas, s, "Weather", ins, ins, width, k)
            val restTop = G.statement(c, canvas, s, title, if (tile) null else note, ins, s.h - ins, width, k)
            // The quiet sky, as large as the room between allows
            val room = restTop - top - G.GAP * k
            if (room > 28f * k) {
                val g = minOf(room * 0.8f, width * 0.5f, 96f * k)
                val gx = s.w - ins - g / 2; val gy = top + room / 2
                val faint = (s.ink(gx, gy) and 0x00FFFFFF) or 0x40000000
                Glyphs.sky(canvas, Glyphs.Sky.PARTLY, true, gx, gy, g, faint, (s.accent(gx, gy) and 0x00FFFFFF) or 0x66000000)
            }
            val act = if (place == null) Act.Open(intent = Intent(c, SettingsActivity::class.java)) else Weather.openApp(c)
            return Scene(listOf(Hit(all, act, "Weather: $title")))
        }
        fun on(i: WeatherOptions.Item) = WeatherOptions.on(c, id, i)

        val say = voice(fc, Sample.now())
        if (s.h < 190f && s.w >= s.h * 1.5f) strip(c, canvas, s, fc, place, p, ::on, Widgets.forecast(c, id), say) else column(c, canvas, s, fc, place, p, ::on, say)
        // Read aloud whatever the size: a widget too small to write the words still says them
        val spoken = listOfNotNull(say.rain, say.gap.firstOrNull()).joinToString("") { "$it. " }
        return Scene(listOf(Hit(all, Weather.openApp(c), spoken + "Open " + Weather.openerName(c))))
    }

    // ---- Coro: Cielo's words -------------------------------------------------------------------

    /** What Cielo's glance says of the rain, or null when it is dry; and the dry gap's words, longest first. */
    private class Voice(val rain: String?, val gap: List<String>) {
        fun without() = Voice(rain, emptyList())
    }

    private fun voice(fc: Forecast, now: Long): Voice {
        val h = fc.sky ?: return Voice(null, emptyList())
        return Voice(Coro.glance(h, now)?.takeIf { it.wet }?.words, Coro.gap(h, now)?.let { Coro.lines(h, it, now) } ?: emptyList())
    }

    /** Words set whole: their paint, their lines, and the step from one line to the next. */
    private class Words(val paint: android.text.TextPaint, val lines: List<String>) {
        val step = paint.textSize * 1.32f
        val height = lines.size * step
        val width = lines.maxOf { paint.measureText(it) }
        fun draw(cv: Canvas, x: Float, y: Float, colour: Int) {
            paint.color = colour
            lines.forEachIndexed { i, l -> cv.textTop(l, x, y + i * step, paint) }
        }
    }

    /**
     * [text] in at most [lines] lines of [width], at the largest of [sizes] at which every word fits, the
     * lines evened so none is left holding a single word. Null if it can't be set whole.
     */
    private fun whole(c: Context, text: String, width: Float, lines: Int, sizes: List<Float>): Words? {
        for (size in sizes) {
            val p = c.ink(size, 0, 500)
            if (!fitsWhole(text, p, width, lines)) continue
            return Words(p, even(text, p, width, lines))
        }
        return null
    }

    private fun gapWords(c: Context, say: Voice, width: Float, sizes: List<Float>) = say.gap.firstNotNullOfOrNull { whole(c, it, width, 1, sizes) }

    // ---- A short, wide widget: the minimum in a row, then the hours ----------------------------

    private fun strip(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, p: Float, on: (WeatherOptions.Item) -> Boolean, weekFirst: Boolean, say: Voice) {
        val (words, sky) = Weather.describe(fc.code)
        val tempP = c.ink(minOf(s.h * 0.52f, 64f), s.ink(p + 30f, s.h / 2), display = true)
        val capT = capHeight(tempP)
        val base = (s.h + capT - BigTemp.below(tempP, fc.temp)) / 2f
        BigTemp.draw(cv, fc.temp, p - 1f, base, tempP)
        var x = p + BigTemp.width(tempP, fc.temp) + 14f
        // Place, conditions and the range, stacked beside the temperature
        val placeP = c.ink(14.5f, s.ink(x + 40f, s.h / 2 - 12f), 600)
        val wordsP = c.meta(s.muted(x + 40f, s.h / 2 + 6f))
        val rangeP = c.ink(11.5f, s.muted(x + 40f, s.h / 2 + 20f), 500)
        // Cielo's words for the rain, on one line or two; on the shortest strips they take the conditions' place
        val space = s.w - x - p
        val deep = s.h - 2 * p >= 66f
        val rain = say.rain?.let { t -> (if (deep) whole(c, t, minOf(150f, space), 2, listOf(12.5f, 12f, 11.5f)) else null) ?: whole(c, t, space, 1, listOf(12.5f, 12f, 11.5f)) }
        val instead = rain != null && !deep
        val rows = 2 + (rain?.lines?.size ?: 0) - (if (instead) 1 else 0)
        val showRange = on(WeatherOptions.Item.RANGE) && s.h >= 100f && (rain == null || (rows + 1) * 17f <= s.h - 2 * p - 8f)
        val lines = rows + (if (showRange) 1 else 0)
        val rangeText = "H ${Weather.deg(fc.high)}   L ${Weather.deg(fc.low)}"
        // The block is as wide as its words, so the hours get the rest
        val blockW = maxOf(minOf(maxOf(placeP.measureText(place.name), if (instead) 0f else wordsP.measureText(words), if (showRange) rangeP.measureText(rangeText) else 0f),
            150f, space), rain?.width ?: 0f)
        var y = s.h / 2f - (lines * 17f) / 2f
        cv.textTop(fit(place.name, placeP, blockW), x, y, placeP); y += 18f
        if (!instead) { cv.textTop(fit(words, wordsP, blockW), x, y, wordsP); y += 17f }
        rain?.let { it.draw(cv, x, y, s.accent(x + 40f, y + 6f)); y += it.height + 0.5f }
        if (showRange) cv.textTop(fit(rangeText, rangeP, blockW), x, y, rangeP)
        x += blockW + (if (rain != null) 18f else 12f)
        val g = minOf(s.h * 0.42f, 46f)
        // The sky gives way to the hours when there is room for one but not both
        val rest = s.w - p - x
        val hoursWanted = on(WeatherOptions.Item.HOURLY) || on(WeatherOptions.Item.WEEK)
        val hoursFit = hoursWanted && rest - g - 18f >= 2 * 46f
        if (rest >= g && !(hoursWanted && rest >= 2 * 46f && rest - g - 18f < 2 * 46f)) {
            if (!hoursFit) {
                // Nothing follows the sky (22 Nov 2026): it takes the far end, larger, so no empty band is left
                val gg = minOf(s.h * 0.5f, rest * 0.8f, 72f)
                val gx = s.w - p - gg / 2
                Glyphs.sky(cv, sky, fc.day, gx, s.h / 2, gg, s.ink(gx, s.h / 2), s.accent(gx, s.h / 2))
                return
            }
            Glyphs.sky(cv, sky, fc.day, x + g / 2, s.h / 2, g, s.ink(x + g / 2, s.h / 2), s.accent(x + g / 2, s.h / 2))
            x += g + 18f
        }
        // The hours, as many as fit; else the week
        val room = s.w - p - x
        if (room >= 2 * 46f) {
            cv.drawLine(x - 9f, p + 4f, x - 9f, s.h - p - 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = s.hairline; color = s.faint(x, s.h / 2) })
            // Forecast runs the week along the strip; Today, the hours
            if (weekFirst && on(WeatherOptions.Item.WEEK)) weekColumns(c, cv, s, fc, x, p, s.w - p, s.h - p)
            else if (on(WeatherOptions.Item.HOURLY)) hours(c, cv, s, fc, x, p, s.w - p, s.h - p)
            else if (on(WeatherOptions.Item.WEEK)) weekColumns(c, cv, s, fc, x, p, s.w - p, s.h - p)
        }
    }

    // ---- Everything else: the minimum at the top, then modules down the widget ------------------

    private fun column(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, p: Float, on: (WeatherOptions.Item) -> Boolean, all: Voice) {
        // Wide and tall enough: the minimum in a left column, the modules beside it (31 Oct)
        val split = s.w >= 360f && s.h >= 200f && s.w >= s.h * 1.4f
        val headRight = if (split) s.w * 0.42f else s.w - p
        // The dry gap is for a large widget with room: it never costs a module or a row beneath
        val say = if (all.gap.isEmpty() || (s.h >= 220f && s.w >= 170f && gapFits(c, s, fc, place, p, headRight, on, all, split))) all else all.without()
        if (!split) {
            // Rule 7 of the family's grammar (22 Nov 2026): no empty bands. Tried first on a canvas
            // that keeps nothing; if no module would follow the minimum (all switched off, or no room
            // for one), the minimum itself fills the widget instead of sitting in its top half.
            val probe = nowhere()
            val hb = header(c, probe, s, fc, place, p, p, headRight, null, on, say)
            val any = hb >= 0f && modules(c, probe, s, fc, p, s.w - p, hb + 6f, s.h - p, on, divideFirst = true) > 0
            if (!any && s.h >= 150f && s.w >= 120f) { hero(c, cv, s, fc, place, p, on, say); return }
        }
        val headBottom = header(c, cv, s, fc, place, p, p, headRight, null, on, say)
        if (headBottom < 0f && !split) return
        if (split) {
            val x = headRight + 10f
            val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = s.hairline; color = s.faint(x, s.h / 2) }
            cv.drawLine(x, p + 4f, x, s.h - p - 4f, rule)
            // The hours and the week beside the minimum; the details beneath it
            modules(c, cv, s, fc, x + 14f, s.w - p, p, s.h - p, on, divideFirst = false, allowed = setOf(Module.HOURS, Module.WEEK))
            if (headBottom >= 0f) modules(c, cv, s, fc, p, headRight, headBottom + 6f, s.h - p, on, divideFirst = true, allowed = setOf(Module.DETAILS))
        } else modules(c, cv, s, fc, p, s.w - p, headBottom + 6f, s.h - p, on, divideFirst = true)
    }

    /** A canvas that keeps nothing, for trying a layout. */
    private fun nowhere() = Canvas(android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888))

    /** Whether everything that fits beneath the minimum without the dry gap still fits with it. */
    private fun gapFits(c: Context, s: Surface, fc: Forecast, place: Place, p: Float, headRight: Float, on: (WeatherOptions.Item) -> Boolean,
                        say: Voice, split: Boolean): Boolean {
        val probe = nowhere()
        fun held(v: Voice): Int {
            val b = header(c, probe, s, fc, place, p, p, headRight, null, on, v)
            if (b < 0f) return 0
            return if (split) modules(c, probe, s, fc, p, headRight, b + 6f, s.h - p, on, divideFirst = true, allowed = setOf(Module.DETAILS))
                else modules(c, probe, s, fc, p, s.w - p, b + 6f, s.h - p, on, divideFirst = true)
        }
        return held(say) >= held(say.without())
    }

    /**
     * The minimum: place and conditions top left, the sky top right, the temperature beneath with
     * today's range and how it feels. Returns where it ends, or -1 when the widget is too small for
     * anything more. With [fillTo], the temperature sits at the foot of a column that tall.
     */
    private fun header(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, p: Float, left: Float, right: Float,
                       fillTo: Float?, on: (WeatherOptions.Item) -> Boolean, say: Voice): Float {
        val (words, sky) = Weather.describe(fc.code)
        val w = right - left
        if (w < 150f) return narrow(c, cv, s, fc, place, p, left, right, words, sky, on, say)
        val tiny = minOf(s.w, s.h) < 120f
        val g = (minOf(w, s.h) * 0.24f).coerceIn(26f, 64f)
        val gx = right - g / 2; val gy = p + g / 2 - 2f
        Glyphs.sky(cv, sky, fc.day, gx, gy, g, s.ink(gx, gy), s.accent(gx, gy))
        val textW = w - g - 6f
        val placeP = c.ink(if (tiny) 12.5f else 15f, s.ink(left + textW / 2, p + 6f), 600)
        val wordsP = c.ink(if (tiny) 11.5f else 13f, s.muted(left + textW / 2, p + 24f), 450)
        cv.textTop(fit(place.name, placeP, textW), left, p, placeP)
        var y = p + placeP.textSize * 1.4f
        // Cielo's words beneath the conditions, beside the sky; on a tiny widget, in the conditions' place
        val sizes = if (tiny) listOf(11.5f, 11f) else listOf(13f, 12.5f, 12f)
        val rain = say.rain?.let { whole(c, it, textW, 2, sizes) ?: if (tiny) null else whole(c, it, textW, 3, sizes) }
        if (rain == null || !tiny) { cv.textTop(fit(words, wordsP, textW), left, y, wordsP); y += wordsP.textSize * 1.4f }
        rain?.let { it.draw(cv, left, y, s.accent(left + textW / 2, y + 6f)); y += it.height }
        // The dry gap: the full width once it is clear of the sky
        val gap = if (tiny) null else gapWords(c, say, if (y >= p + g) w else textW, sizes)
        gap?.let { it.draw(cv, left, y, s.ink(left + textW / 2, y + 6f)); y += it.height }
        val plain = p + maxOf(placeP.textSize * 1.4f + wordsP.textSize * 1.2f, g)
        val topBlock = if (rain == null && gap == null) plain else maxOf(plain, y)
        val taken = topBlock - plain

        // As large as the room allows, judged by the figure's own width (27 Nov 2026): it had been held
        // to 30% of the width whatever it said, so a "2°" stood small with empty space beside it
        val tempMax = if (tiny) minOf(s.h * 0.34f, w * 0.3f).coerceAtLeast(24f) else minOf(s.h * 0.34f, 150f).coerceAtLeast(44f)
        // The figure gives back all that the words took below the sky, so what stands beneath keeps its place
        var tempSize = if (taken > 0f) (tempMax - taken * 1.45f).coerceAtLeast(44f) else tempMax
        var tempP = c.ink(tempSize, s.ink(left + 40f, topBlock + tempSize / 2), display = true)
        if (!tiny) {
            // Room for the figure: the width beside nothing (the sky sits above, with the place), capped
            // so the figure's ink stays within about a quarter of the widget's height
            while (tempSize > 44f && (BigTemp.width(tempP, fc.temp) > w * 0.62f || capHeight(tempP) > s.h * 0.24f - taken)) {
                tempSize -= 2f; tempP = c.ink(tempSize, tempP.color, display = true)
            }
        }
        val capT = capHeight(tempP)
        // With words above it, the range shows only where it still clears the foot
        val clear = taken == 0f || topBlock + 14f + capT + BigTemp.below(tempP, fc.temp) + 32f <= s.h - p
        val showRange = on(WeatherOptions.Item.RANGE) && !tiny && clear
        val showFeels = on(WeatherOptions.Item.FEELS) && fc.feels != null && !tiny && w >= 200f && clear
        val lineH = if (showRange || showFeels) 22f else 0f
        // In a column of its own the temperature sits at the foot; otherwise just under the place
        var base = if (fillTo != null) fillTo - lineH - 4f else topBlock + 14f + capT
        val tail = BigTemp.below(tempP, fc.temp)
        if (fillTo != null) base -= tail
        BigTemp.draw(cv, fc.temp, left - 2f, base, tempP)
        if (lineH > 0f) {
            val parts = ArrayList<String>()
            if (showRange) parts += "H ${Weather.deg(fc.high)}   L ${Weather.deg(fc.low)}"
            if (showFeels) parts += "Feels like ${Weather.deg(fc.feels!!)}"
            val lineP = c.meta(s.muted(left + 60f, base + 14f))
            cv.drawText(fit(parts.joinToString("   ·   "), lineP, w), left, base + tail + 10f + capHeight(lineP) + 4f, lineP)
        }
        return if (tiny) -1f else topBlock + 14f + capT + tail + 10f + lineH
    }

    /**
     * Two columns wide (1 Nov: the sky beside the place left the name no room, and the temperature
     * ran off the foot). The words take the full width, place then conditions; the temperature
     * beneath, as large as the room allows, with the sky beside it. Every size keeps the minimum:
     * place, temperature, conditions. Returns where it ends, so a tall one can add the week.
     */
    private fun narrow(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, p: Float, left: Float, right: Float,
                       words: String, sky: Glyphs.Sky, on: (WeatherOptions.Item) -> Boolean, say: Voice): Float {
        val w = right - left
        val placeP = c.ink(if (w < 100f) 12.5f else 14f, s.ink(left + w / 2, p + 6f), 600)
        val wordsP = c.meta(s.muted(left + w / 2, p + 24f), 1f, if (w < 100f) 11.5f else 12.5f)
        cv.textTop(fit(place.name, placeP, w), left, p, placeP)
        val bottom = s.h - p
        var y = p + placeP.textSize * 1.35f
        // Cielo's words under the conditions; where the figure would be left no room, in their place
        val sizes = if (w < 100f) listOf(11.5f, 11f) else listOf(12.5f, 12f, 11.5f)
        var rain = say.rain?.let { whole(c, it, w, 2, sizes) }
        val condH = wordsP.textSize * 1.35f
        val instead = rain != null && bottom - (y + condH + rain.height + 6f) < 44f
        if (instead && bottom - (y + rain!!.height + 6f) < 34f) rain = null
        if (rain == null || !instead) { cv.textTop(fit(words, wordsP, w), left, y, wordsP); y += if (rain == null) wordsP.textSize * 1.3f else condH }
        rain?.let { it.draw(cv, left, y, s.accent(left + w / 2, y + 6f)); y += it.height }
        gapWords(c, say, w, sizes)?.takeIf { !instead }?.let { it.draw(cv, left, y, s.ink(left + w / 2, y + 6f)); y += it.height }
        val top = y + 6f
        val showRange = on(WeatherOptions.Item.RANGE) && bottom - top >= 80f
        val lineH = if (showRange) 20f else 0f
        val g = (w * 0.28f).coerceIn(20f, 34f)
        // The temperature fills what is left, never past the foot
        // The figure gives way to the words before anything beneath it does
        val spoken = if (rain != null && !instead) rain.height else 0f
        var size = minOf(w * 0.5f, (bottom - top - lineH) * 0.9f, maxOf(if (s.h >= 230f) 64f - spoken else 56f, 40f)).coerceAtLeast(18f)
        var tempP = c.ink(size, s.ink(left + w * 0.3f, top + size / 2), display = true)
        while (BigTemp.inkHeight(tempP, fc.temp) + 4f > bottom - top - lineH && size > 18f) { size -= 2f; tempP = c.ink(size, tempP.color, display = true) }
        val capT = capHeight(tempP)
        val tail = BigTemp.below(tempP, fc.temp)
        val base = top + 4f + capT
        BigTemp.draw(cv, fc.temp, left - 1f, base, tempP)
        val tw = BigTemp.width(tempP, fc.temp)
        if (tw + g + 6f <= w) {
            val gx = right - g / 2; val gy = base - capT / 2
            Glyphs.sky(cv, sky, fc.day, gx, gy, g, s.ink(gx, gy), s.accent(gx, gy))
        }
        if (showRange) {
            val lineP = c.meta(s.muted(left + w / 2, base + 14f), 1f, 12f)
            cv.drawText(fit("H ${Weather.deg(fc.high)}  L ${Weather.deg(fc.low)}", lineP, w), left, base + tail + 8f + capHeight(lineP), lineP)
        }
        val end = base + tail + lineH + 10f
        return if (bottom - end >= 3 * 26f + 14f) end else -1f
    }

    /**
     * The minimum, filling the widget (22 Nov 2026): place and conditions at the top, the sky at the
     * top right, and the temperature as the widget's one large figure resting on the foot, as large
     * as the room allows, with today's range and how it feels beneath it.
     */
    private fun hero(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, p: Float, on: (WeatherOptions.Item) -> Boolean, say: Voice) {
        val (words, sky) = Weather.describe(fc.code)
        val k = com.cerniera.kit.Grammar.scale(s.w, s.h)
        val w = s.w - 2 * p
        val g = (minOf(w, s.h) * 0.26f).coerceIn(28f, 96f)
        val gx = s.w - p - g / 2; val gy = p + g / 2
        Glyphs.sky(cv, sky, fc.day, gx, gy, g, s.ink(gx, gy), s.accent(gx, gy))
        val textW = w - g - 8f
        val placeP = c.heading(s.ink(p + textW / 2, p + 6f), k)
        val wordsP = c.meta(s.muted(p + textW / 2, p + 26f), k, 13f)
        cv.textTop(fit(place.name, placeP, textW), p, p, placeP)
        var y = p + placeP.textSize * 1.4f
        cv.textTop(fit(words, wordsP, textW), p, y, wordsP); y += wordsP.textSize * 1.4f
        // Cielo's words, then the dry gap: beside the sky, or the full width where that sets them on fewer lines
        val sizes = listOf(13f * k, 12.5f * k, 12f * k)
        val rain = say.rain?.let { whole(c, it, if (y >= p + g) w else textW, 2, sizes) ?: whole(c, it, textW, 3, sizes) }
        rain?.let { it.draw(cv, p, y, s.accent(p + textW / 2, y + 6f)); y += it.height }
        val gap = gapWords(c, say, if (y >= p + g) w else textW, sizes)
        gap?.let { it.draw(cv, p, y, s.ink(p + textW / 2, y + 6f)); y += it.height }
        val top = maxOf(p + maxOf(placeP.textSize * 1.4f + wordsP.textSize * 1.3f, g), if (rain == null && gap == null) 0f else y) + 10f * k
        val parts = ArrayList<String>()
        if (on(WeatherOptions.Item.RANGE)) parts += "H ${Weather.deg(fc.high)}   L ${Weather.deg(fc.low)}"
        if (on(WeatherOptions.Item.FEELS) && fc.feels != null) parts += "Feels like ${Weather.deg(fc.feels)}"
        val lineP = c.meta(s.muted(p + w / 2, s.h - p - 6f), k)
        // Too little left for the figure: the range gives way to the words, not the temperature
        if (rain != null && s.h - p - lineP.textSize * 1.6f - top < 46f * k) parts.clear()
        val lineH = if (parts.isEmpty()) 0f else lineP.textSize * 1.6f
        val bottom = s.h - p - lineH
        // As large as fits both the height left and the width, judged by the figures' real ink, tails included
        val gapFoot = 8f * k
        var size = 200f * k
        var tp = c.ink(size, s.ink(p + w / 3, (top + bottom) / 2), display = true)
        while (size > 24f && (BigTemp.inkHeight(tp, fc.temp) > bottom - top - gapFoot || BigTemp.width(tp, fc.temp) > w)) { size -= 2f; tp = c.ink(size, tp.color, display = true) }
        BigTemp.draw(cv, fc.temp, p - size * 0.03f, bottom - gapFoot - BigTemp.below(tp, fc.temp), tp)
        if (parts.isNotEmpty()) {
            var text = parts.joinToString("   ·   ")
            if (lineP.measureText(text) > w) text = parts.first()
            cv.drawText(fit(text, lineP, w), p, s.h - p, lineP)
        }
    }

    private enum class Module { HOURS, WEEK, DETAILS }

    /**
     * The modules between [top] and [bottom], in the order that suits the width: hours first where
     * there is room for at least three of them, the week first in a narrow widget. Each is sized
     * first, then any room left over is shared out between them, so nothing is crowded at the top
     * with a gap at the foot. Returns how much it held: 0 for nothing, more for each module and row.
     */
    private fun modules(c: Context, cv: Canvas, s: Surface, fc: Forecast, left: Float, right: Float, top0: Float, bottom: Float,
                        on: (WeatherOptions.Item) -> Boolean, divideFirst: Boolean, allowed: Set<Module> = Module.entries.toSet()): Int {
        val w = right - left
        val tiles = WeatherOptions.DETAILS.filter { on(it) }.mapNotNull { item -> value(c, fc, item)?.let { item to it } }
        val cols = when { w >= 330f -> 3; w >= 180f -> 2; else -> 1 }
        val order = if (w < 3 * 46f) listOf(Module.WEEK, Module.DETAILS, Module.HOURS) else listOf(Module.HOURS, Module.WEEK, Module.DETAILS)
        val plan = ArrayList<Pair<Module, Int>>()   // module and its rows (hours: 1)
        var room = bottom - top0
        val dividerH = 14f
        for (m in order.filter { it in allowed }) {
            when (m) {
                Module.HOURS -> if (on(WeatherOptions.Item.HOURLY) && fc.hours.isNotEmpty() && w >= 3 * 46f && room >= 58f + dividerH) {
                    plan += m to 1; room -= 58f + dividerH
                }
                Module.WEEK -> if (on(WeatherOptions.Item.WEEK) && fc.days.size > 1) {
                    // Leave a row of details if they are wanted and there is plenty of room
                    val reserve = if (tiles.isNotEmpty() && room > 7 * 26f + dividerH + 60f) 46f + dividerH else 0f
                    val rows = minOf(fc.days.size - 1, 7, ((room - dividerH - reserve) / 26f).toInt())
                    if (rows >= 3) { plan += m to rows; room -= rows * 26f + dividerH }
                }
                Module.DETAILS -> if (tiles.isNotEmpty()) {
                    val rows = minOf(((room - dividerH + 6f) / 46f).toInt(), (tiles.size + cols - 1) / cols)
                    if (rows >= 1) { plan += m to rows; room -= rows * 46f - 6f + dividerH }
                }
            }
        }
        if (plan.isEmpty()) return 0
        // Room left once every wanted module is placed (1 Nov: the tallest widget ended in an empty
        // band). The modules breathe first: hour columns, week rows and detail tiles all grow by
        // the same proportion, up to a third; only then is any remainder shared between the gaps.
        val base = plan.sumOf { (m, rows) -> when (m) { Module.HOURS -> 58.0; Module.WEEK -> rows * 26.0; Module.DETAILS -> rows * 46.0 } }.toFloat()
        val f = (1f + room / base).coerceIn(1f, 1.35f)
        room -= base * (f - 1f)
        val hourH = 58f * f; val weekH = 26f * f; val tileH = 46f * f
        val extra = (room / plan.size).coerceIn(0f, 40f)
        val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = s.hairline }
        var y = top0
        for ((i, step) in plan.withIndex()) {
            val (m, rows) = step
            y += extra / 2f
            if (i > 0 || divideFirst) { rule.color = s.faint((left + right) / 2, y); cv.drawLine(left, y, right, y, rule) }
            y += 10f
            when (m) {
                Module.HOURS -> { hours(c, cv, s, fc, left, y, right, y + hourH); y += hourH }
                Module.WEEK -> { week(c, cv, s, fc, left, y, right, rows, weekH); y += rows * weekH }
                Module.DETAILS -> {
                    val colW = w / cols
                    val labelP = c.label(s.muted(left + w / 2, y), 1f, 10.5f)
                    val valueP = c.ink(15f, s.ink(left + w / 2, y), 600)
                    for ((k, t) in tiles.take(rows * cols).withIndex()) {
                        val x = left + colW * (k % cols); val ty = y + tileH * (k / cols)
                        labelP.color = s.muted(x + colW / 2, ty); valueP.color = s.ink(x + colW / 2, ty + 20f)
                        cv.textTop(fit(t.second.first.uppercase(), labelP, colW - 8f), x, ty, labelP)
                        cv.textTop(fit(t.second.second, valueP, colW - 8f), x, ty + 16f, valueP)
                    }
                    y += rows * tileH - 6f
                }
            }
            y += 4f + extra / 2f
        }
        return plan.sumOf { (_, rows) -> 100 + rows }
    }

    // ---- Modules -------------------------------------------------------------------------------

    /** The next hours as columns between [left] and [right]: time, sky, temperature, chance of rain. */
    private fun hours(c: Context, cv: Canvas, s: Surface, fc: Forecast, left: Float, top: Float, right: Float, bottom: Float) {
        val n = ((right - left) / 46f).toInt().coerceIn(1, minOf(8, fc.hours.size))
        val colW = (right - left) / n
        val h = bottom - top
        val twelve = !android.text.format.DateFormat.is24HourFormat(c)
        for (i in 0 until n) {
            val hr = fc.hours[i]
            val cx = left + colW * (i + 0.5f)
            val label = if (twelve) "${if (hr.hour % 12 == 0) 12 else hr.hour % 12}${if (hr.hour < 12) "am" else "pm"}" else hr.label
            val labelP = c.ink(11f, s.muted(cx, top + 6f), 500).apply { textAlign = Paint.Align.CENTER }
            cv.textTop(label, cx, top, labelP)
            val gy = top + h * 0.45f
            Glyphs.sky(cv, Weather.describe(hr.code).second, hr.day, cx, gy, minOf(20f, h * 0.34f), s.ink(cx, gy), s.accent(cx, gy))
            val tP = c.ink(13f, s.ink(cx, top + h * 0.8f), 600).apply { textAlign = Paint.Align.CENTER }
            val rain = hr.rain?.takeIf { it >= 10 }
            val tBase = if (rain != null && h >= 64f) top + h * 0.82f else top + h
            cv.drawText(Weather.deg(hr.temp), cx + 2f, tBase, tP)
            if (rain != null && h >= 64f) {
                val rP = c.ink(10.5f, s.accent(cx, top + h), 500).apply { textAlign = Paint.Align.CENTER }
                cv.drawText("$rain%", cx, top + h, rP)
            }
        }
    }

    /** The week as rows: day, sky, chance of rain, the low, the day's range against the week's, the high. */
    private fun week(c: Context, cv: Canvas, s: Surface, fc: Forecast, left: Float, top: Float, right: Float, rows: Int, rowH: Float = 26f) {
        val days = fc.days.drop(1).take(rows)
        if (days.isEmpty()) return
        val weekMin = days.minOf { it.min }; val weekMax = days.maxOf { it.max }
        val w = right - left
        val dayP = c.ink(13.5f, s.ink(left + 20f, top), 500)
        val lowP = c.ink(13f, s.muted(right - 60f, top), 500).apply { textAlign = Paint.Align.RIGHT }
        val highP = c.ink(13f, s.ink(right - 10f, top), 600).apply { textAlign = Paint.Align.RIGHT }
        val rainP = c.ink(11f, s.accent(left + 80f, top), 500)
        val withRain = w >= 220f
        val withBar = w >= 270f
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val dayName = java.text.SimpleDateFormat("EEE", java.util.Locale.getDefault())
        for ((i, d) in days.withIndex()) {
            val mid = top + rowH * i + rowH * 0.42f
            val name = runCatching { dayName.format(fmt.parse(d.date)!!) }.getOrDefault(d.date.takeLast(2))
            dayP.color = s.ink(left + 20f, mid)
            cv.drawText(name, left, mid + capHeight(dayP) / 2, dayP)
            val gx = left + 52f
            Glyphs.sky(cv, Weather.describe(d.code).second, true, gx, mid, 18f, s.ink(gx, mid), s.accent(gx, mid))
            if (withRain) d.rain?.takeIf { it >= 10 }?.let { cv.drawText("$it%", gx + 18f, mid + capHeight(rainP) / 2, rainP) }
            highP.color = s.ink(right - 10f, mid); lowP.color = s.muted(right - 60f, mid)
            cv.drawText(Weather.deg(d.max), right, mid + capHeight(highP) / 2, highP)
            if (withBar) {
                // The day's range as a short line on the week's scale: information, not ornament
                val barL = left + w * 0.52f; val barR = right - 40f
                val span = (weekMax - weekMin).coerceAtLeast(1.0)
                val a = barL + ((d.min - weekMin) / span * (barR - barL)).toFloat()
                val b = barL + ((d.max - weekMin) / span * (barR - barL)).toFloat()
                cv.drawText(Weather.deg(d.min), barL - 8f, mid + capHeight(lowP) / 2, lowP)
                val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 4f; strokeCap = Paint.Cap.ROUND; color = s.faint(barL, mid) }
                cv.drawLine(barL, mid, barR, mid, track)
                track.color = s.accent(barL, mid)
                cv.drawLine(a, mid, maxOf(b, a + 1f), mid, track)
            } else cv.drawText(Weather.deg(d.min), right - 40f, mid + capHeight(lowP) / 2, lowP)
        }
    }

    /** The week as columns, for the short wide widget when the hours are switched off. */
    private fun weekColumns(c: Context, cv: Canvas, s: Surface, fc: Forecast, left: Float, top: Float, right: Float, bottom: Float) {
        val days = fc.days.drop(1)
        val n = ((right - left) / 52f).toInt().coerceIn(1, minOf(7, days.size))
        val colW = (right - left) / n
        val h = bottom - top
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val dayName = java.text.SimpleDateFormat("EEE", java.util.Locale.getDefault())
        for (i in 0 until n) {
            val d = days[i]; val cx = left + colW * (i + 0.5f)
            val lp = c.ink(11f, s.muted(cx, top), 500).apply { textAlign = Paint.Align.CENTER }
            cv.textTop(runCatching { dayName.format(fmt.parse(d.date)!!) }.getOrDefault(""), cx, top, lp)
            Glyphs.sky(cv, Weather.describe(d.code).second, true, cx, top + h * 0.45f, minOf(20f, h * 0.34f), s.ink(cx, top + h / 2), s.accent(cx, top + h / 2))
            val tp = c.ink(12.5f, s.ink(cx, top + h), 600).apply { textAlign = Paint.Align.CENTER }
            cv.drawText("${Weather.deg(d.max)} ${Weather.deg(d.min)}", cx, top + h, tp)
        }
    }

    /** A detail's label and value, or null if the forecast does not have it. */
    fun value(c: Context, fc: Forecast, item: WeatherOptions.Item): Pair<String, String>? = when (item) {
        WeatherOptions.Item.FEELS -> fc.feels?.let { "Feels like" to Weather.deg(it) }
        WeatherOptions.Item.HUMIDITY -> fc.humidity?.let { "Humidity" to "$it%" }
        WeatherOptions.Item.WIND -> fc.wind?.let { "Wind" to ((fc.windDir?.let { d -> compass(d) + " " } ?: "") + "${Math.round(it)} mph") }
        WeatherOptions.Item.UV -> fc.uv?.let { "UV index" to "${uvLevel(it)} · ${Math.round(it)}" }
        WeatherOptions.Item.SUN -> sun(c, fc)
        WeatherOptions.Item.AIR -> fc.aqi?.let { "Air quality" to "${aqiLevel(it)} · $it" }
        WeatherOptions.Item.POLLEN -> fc.pollen?.let { "Pollen" to "${pollenLevel(it.second)} · ${it.first}" }
        WeatherOptions.Item.PRESSURE -> fc.pressure?.let { "Pressure" to "${Math.round(it)} mb" }
        WeatherOptions.Item.VISIBILITY -> fc.visibility?.let { "Visibility" to (if (it >= 10_000) "${Math.round(it / 1000)} km" else "%.1f km".format(it / 1000)) }
        WeatherOptions.Item.DEW -> fc.dew?.let { "Dew point" to Weather.deg(it) }
        else -> null
    }

    private fun compass(deg: Int): String {
        val points = listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")
        return points[(((deg % 360) + 360) % 360 * 16 + 180) / 360 % 16]
    }

    /** WHO's UV bands. */
    private fun uvLevel(uv: Double) = when { uv < 3 -> "Low"; uv < 6 -> "Moderate"; uv < 8 -> "High"; uv < 11 -> "Very high"; else -> "Extreme" }

    /** The European Air Quality Index's bands. */
    private fun aqiLevel(a: Int) = when { a <= 20 -> "Good"; a <= 40 -> "Fair"; a <= 60 -> "Moderate"; a <= 80 -> "Poor"; a <= 100 -> "Very poor"; else -> "Extremely poor" }

    /** Grains per cubic metre, in rough bands; an approximation, not an official scale. */
    private fun pollenLevel(g: Double) = when { g < 1 -> "None"; g < 10 -> "Low"; g < 50 -> "Moderate"; g < 150 -> "High"; else -> "Very high" }

    /** Whichever comes next, sunset today or sunrise tomorrow, in the phone's clock. */
    private fun sun(c: Context, fc: Forecast): Pair<String, String>? {
        val nowHm = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date())
        fun hm(iso: String) = iso.substring(11, 16)
        fun show(hm: String): String {
            val h = hm.take(2).toInt(); val m = hm.takeLast(2)
            return if (android.text.format.DateFormat.is24HourFormat(c)) hm else "${if (h % 12 == 0) 12 else h % 12}:$m ${if (h < 12) "am" else "pm"}"
        }
        val rise = fc.sunrise?.let { hm(it) }; val set = fc.sunset?.let { hm(it) }
        return when {
            rise != null && nowHm < rise -> "Sunrise" to show(rise)
            set != null && nowHm < set -> "Sunset" to show(set)
            fc.nextSunrise != null -> "Sunrise" to show(hm(fc.nextSunrise))
            else -> null
        }
    }
}

/**
 * The temperature as the widget's one large figure (27 Nov 2026): Italiana's figures with the degree
 * drawn as a small ring. Italiana's own ° stands as tall as the figures' x-height, so at the hero's
 * size it read as a letter o beside the 3 (Mechack's screenshot, Ottone). And Italiana's figures are
 * old-style: a 3, 4, 5, 7 or 9 drops below the line, so the figure is placed by its real ink, not by
 * the capital H, and its tail can no longer run through the range line beneath it.
 */
object BigTemp {
    fun number(t: Double) = "${Math.round(t)}"
    private fun cap(p: Paint) = capHeight(p)
    private fun ringD(p: Paint) = cap(p) * 0.22f
    private fun gap(p: Paint) = cap(p) * 0.07f
    fun width(p: Paint, t: Double) = p.measureText(number(t)) + gap(p) + ringD(p)
    private fun ink(p: Paint, t: Double): Rect { val r = Rect(); val n = number(t); p.getTextBounds(n, 0, n.length, r); return r }
    /** How far the figures reach below the baseline (0 for lining figures). */
    fun below(p: Paint, t: Double): Float = maxOf(0f, ink(p, t).bottom.toFloat())
    /** The ink's full height: from the top of the tallest figure (or the ring) to the lowest tail. */
    fun inkHeight(p: Paint, t: Double): Float = ink(p, t).let { maxOf(-it.top.toFloat(), cap(p)) + maxOf(0f, it.bottom.toFloat()) }
    fun draw(cv: Canvas, t: Double, x: Float, base: Float, p: Paint) {
        val n = number(t)
        cv.drawText(n, x, base, p)
        val d = ringD(p)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = p.color; strokeWidth = maxOf(1f, p.textSize * 0.028f)
        }
        val cx = x + p.measureText(n) + gap(p) + d / 2f
        val cy = base - cap(p) + d / 2f
        cv.drawCircle(cx, cy, d / 2f - ring.strokeWidth / 2f, ring)
    }
}
