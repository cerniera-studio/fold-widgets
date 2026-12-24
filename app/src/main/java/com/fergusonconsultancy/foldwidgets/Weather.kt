package com.fergusonconsultancy.foldwidgets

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

    override fun paint(c: Context, id: Int, canvas: Canvas, s: Surface, spec: Spec): Scene {
        val place = Weather.place(c)
        val fc = Weather.forecast(c)
        val all = RectF(0f, 0f, s.w, s.h)

        if (place == null || fc == null) {
            // The family's empty state (rule 8, 27 Nov 2026): the label at the top, the statement and its
            // note resting on the foot, the sky's quiet form between. It had been a heading and a note
            // at the top of an otherwise empty card, the widget audit's weather fault.
            val G = com.cerniera.kit.Grammar
            val k = G.scale(s.w, s.h); val ins = spec.pad; val width = s.w - 2 * ins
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
        // A strip runs along its length; a medium tile twice as wide as it is tall is two side by side
        when {
            spec.size == SizeClass.TALL_SLIVER -> sliver(c, canvas, s, fc, place, spec.pad, ::on, Widgets.forecast(c, id), say)
            spec.size == SizeClass.MICRO -> micro(c, canvas, s, fc, place, spec.pad, ::on, say)
            spec.size == SizeClass.STRIP_NARROW -> brief(c, canvas, s, fc, place, spec.pad, ::on, say)
            spec.size == SizeClass.STRIP_WIDE -> strip(c, canvas, s, fc, place, spec.pad, ::on, Widgets.forecast(c, id), say)
            spec.size == SizeClass.SQUARE && (s.w >= s.h * 2f || s.w >= 330f && s.w >= s.h * 1.7f) -> pair(c, canvas, s, fc, place, spec.pad, ::on, Widgets.forecast(c, id), say)
            else -> column(c, canvas, s, fc, place, spec, ::on, say)
        }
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
        fun drawCentred(cv: Canvas, cx: Float, y: Float, colour: Int) {
            paint.color = colour
            lines.forEachIndexed { i, l -> cv.textTop(l, cx - paint.measureText(l) / 2, y + i * step, paint) }
        }
        /** Set against the right margin, the last line standing on [base]. */
        fun drawRight(cv: Canvas, right: Float, base: Float, colour: Int) {
            paint.color = colour
            lines.forEachIndexed { i, l -> cv.drawText(l, right - paint.measureText(l), base - (lines.size - 1 - i) * step, paint) }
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

    /** The space either side of a divider, before any room left over is shared out. */
    private const val SIDE = 9f

    private const val RANGE_GAP = "   "
    private fun range(fc: Forecast) = "H ${Weather.deg(fc.high)}${RANGE_GAP}L ${Weather.deg(fc.low)}"
    private fun feels(fc: Forecast) = "Feels like ${Weather.deg(fc.feels!!)}"

    /** One divider for every section: a fine line of the ink, the same wherever it falls. */
    private fun rule(s: Surface, x: Float, y: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 0.75f; color = (s.ink(x, y) and 0x00FFFFFF) or 0x1F000000 }

    private fun sky(cv: Canvas, s: Surface, fc: Forecast, gx: Float, gy: Float, g: Float) =
        Glyphs.sky(cv, Weather.describe(fc.code).second, fc.day, gx, gy, g, s.ink(gx, gy), s.accent(gx, gy))

    /** The figure at the largest size from [most] down whose ink fits [w] by [h]. */
    private fun figure(c: Context, s: Surface, t: Double, x: Float, y: Float, most: Float, w: Float, h: Float): android.text.TextPaint {
        var size = most
        var p = c.ink(size, s.ink(x, y), display = true)
        while (size > 18f && (BigTemp.inkHeight(p, t) > h || BigTemp.width(p, t) > w)) { size -= 1f; p = c.ink(size, p.color, display = true) }
        return p
    }

    // ---- The smallest: place, temperature, sky, and one line ------------------------------------

    /**
     * 1x1. The conditions are left to the sky that is drawn, so no words are cut. The foot says Cielo's words
     * where they fit whole; else the chance, if it is likely within three hours; else today's range.
     */
    private fun micro(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, p: Float, on: (WeatherOptions.Item) -> Boolean, say: Voice) {
        val w = s.w - 2 * p; val right = s.w - p; val bottom = s.h - p
        val placeP = c.ink(12.5f, s.ink(p + w / 2, p + 6f), 600)
        cv.textTop(fit(place.name, placeP, w), p, p, placeP)
        val rain = say.rain?.let { whole(c, it, w, 1, listOf(11.5f, 11f, 10.5f)) }
        val chance = if (rain == null && say.rain != null) soon(fc) else null
        val footP = rain?.paint ?: c.ink(11.5f, 0, 500)
        val foot = when {
            rain != null -> rain.lines.first()
            chance != null -> (if (say.rain!!.contains("snow", ignoreCase = true)) "Snow" else "Rain") + " $chance%"
            on(WeatherOptions.Item.RANGE) -> range(fc).let { if (footP.measureText(it) <= w) it else "${Weather.deg(fc.high)}  ${Weather.deg(fc.low)}" }
            else -> null
        }
        val top = p + capHeight(placeP) + 9f
        var end = bottom
        if (foot != null) {
            footP.color = if (rain != null || chance != null) s.accent(p + w / 2, bottom) else s.muted(p + w / 2, bottom)
            cv.drawText(foot, p, bottom, footP)
            end = bottom - capHeight(footP) - 9f
        }
        val g = (w * 0.32f).coerceIn(18f, 34f)
        val tp = figure(c, s, fc.temp, p + 20f, (top + end) / 2, 72f, w - g - 8f, end - top)
        val ink = BigTemp.inkHeight(tp, fc.temp)
        BigTemp.draw(cv, fc.temp, p, top + (end - top - ink) / 2 + ink - BigTemp.below(tp, fc.temp), tp)
        sky(cv, s, fc, right - g / 2, (top + end) / 2, g)
    }

    /** The highest chance of rain in this hour and the next two, when it is likely. */
    private fun soon(fc: Forecast): Int? = fc.sky?.let { h ->
        val n = h.at(Sample.now())
        if (n < 0) null else (n until minOf(n + 3, h.chance.size)).maxOfOrNull { h.chance[it] }?.takeIf { it >= Coro.LIKELY }
    }

    // ---- One column wide -----------------------------------------------------------------------

    /**
     * The cover screen on its side, or a single column (24 Dec 2026): the week's five columns had been drawn
     * into 60 dp, the high over the day's name, and the details' labels were cut to "WI…". Here everything
     * stands down the middle: the place where it fits whole, the sky, the temperature, today's range and the
     * rain in Cielo's words; the days (or the hours); then up to three details, each under its own label.
     */
    private fun sliver(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, p: Float, on: (WeatherOptions.Item) -> Boolean, weekFirst: Boolean, say: Voice) {
        val w = s.w - 2 * p; val cx = s.w / 2; val foot = s.h - p
        val placeP = if (w >= 82f) Sliver.line(c, place.name, s.ink(cx, p + 5f), w, listOf(13f, 12.5f, 12f, 11.5f, 11f, 10.5f), 600) else null
        val g = if (w >= 76f) 28f else 24f
        val tp = figure(c, s, fc.temp, cx, p + 50f, (32f + (w - 56f) * 0.14f).coerceIn(32f, 38f) * (if (s.h >= 300f) 1.15f else 1f), w - 14f, 60f)
        val lineP = c.ink(11.5f, s.muted(cx, p + 70f), 500)
        val span = "${Weather.deg(fc.high)} / ${Weather.deg(fc.low)}"
        val rain = if (s.h >= 230f) say.rain?.let { whole(c, it, w, 3, listOf(11.5f, 11f, 10.5f, 10f)) } else null

        // The column under the head: days or hours, then details
        val hours = on(WeatherOptions.Item.HOURLY) && !(weekFirst && on(WeatherOptions.Item.WEEK))
        val days = if (!hours && on(WeatherOptions.Item.WEEK)) fc.days.drop(1).take(6) else emptyList()
        val next = if (hours) fc.hours.take(6) else emptyList()
        val most = maxOf(days.size, next.size)
        val stats = details(c, fc, on, false)
        val three = w >= 76f
        val pitch = if (three) 26f else 38f; val row = if (three) 16f else 30f
        fun railH(n: Int, f: Float = 1f) = if (n == 0) 0f else (n - 1) * pitch * f + row
        fun statH(n: Int, f: Float = 1f) = if (n == 0) 0f else (n - 1) * Sliver.STAT_ROW * f + Sliver.STAT
        val withRange = on(WeatherOptions.Item.RANGE)
        val headH = (if (placeP != null) 17f else 0f) + g + 6f + BigTemp.inkHeight(tp, fc.temp) + (if (withRange) 9f + 8f else 0f) + (rain?.let { 9f + it.height - 5f } ?: 0f)
        val room = foot - p - headH
        var rows = 0; var told = 0
        val gap = 2 * SIDE
        if (most >= 1 && room >= gap + railH(minOf(3, most))) rows = minOf(3, most)
        fun used(r: Int, n: Int) = (if (r > 0) gap + railH(r) else 0f) + (if (n > 0) gap + statH(n) else 0f)
        while (told < minOf(3, stats.size) && used(rows, told + 1) <= room) told++
        while (rows in 1 until most && used(rows + 1, told) <= room) rows++
        val dividers = (if (rows > 0) 1 else 0) + (if (told > 0) 1 else 0)
        val (f, side) = Sliver.open({ x -> railH(rows, x) + statH(told, x) }, room, dividers, 1.45f, SIDE, 18f)
        // What is still over opens the head itself, so nothing is left hollow at the foot
        val over = (room - dividers * 2 * side - railH(rows, f) - statH(told, f)).coerceAtLeast(0f)
        val slack = minOf(over / 4f, 26f)

        var y = p
        if (placeP != null) { Sliver.centred(cv, place.name, cx, y + capHeight(placeP), placeP); y += 17f + slack / 2 }
        val big = g + slack * 0.6f
        sky(cv, s, fc, cx, y + big / 2, big); y += big + 6f + slack / 2
        y += BigTemp.above(tp, fc.temp)
        BigTemp.draw(cv, fc.temp, cx - BigTemp.across(tp, fc.temp) / 2, y, tp); y += BigTemp.below(tp, fc.temp)
        if (withRange) { y += 9f + slack / 3 + 8f; Sliver.centred(cv, span, cx, y, lineP) }
        rain?.let { y += 9f + slack / 3; it.drawCentred(cv, cx, y, s.accent(cx, y)); y += it.height - 5f }

        if (rows > 0) {
            y += side; Sliver.rule(cv, s, p, y); y += side
            for (i in 0 until rows) {
                val top = y + i * pitch * f
                val name: String; val code: Int; val day: Boolean; val t: Double
                if (hours) { val h = next[i]; name = clock(c, h); code = h.code; day = h.day; t = h.temp } else { val d = days[i]; name = dayName(d.date); code = d.code; day = true; t = d.max }
                val nameP = c.ink(if (three) 12f else 11.5f, s.muted(cx, top), 500); val tP = c.ink(12.5f, s.ink(cx, top), 600)
                if (three) {
                    val mid = top + row / 2
                    val side0 = maxOf(0f, (w - 104f) / 2)       // on the widest sliver the three draw together
                    cv.drawText(name, p + side0, mid + capHeight(nameP) / 2, nameP)
                    val v = Weather.deg(t)
                    val vx = s.w - p - side0 - tP.measureText(v)
                    cv.drawText(v, vx, mid + capHeight(tP) / 2, tP)
                    val ix = (p + side0 + nameP.measureText(name) + vx) / 2
                    Glyphs.sky(cv, Weather.describe(code).second, day, ix, mid, 16f, s.ink(ix, mid), s.accent(ix, mid))
                } else {
                    Sliver.centred(cv, name, cx, top + capHeight(nameP), nameP)
                    val mid = top + 22f; val v = Weather.deg(t)
                    val whole = 16f + 6f + tP.measureText(v)
                    Glyphs.sky(cv, Weather.describe(code).second, day, cx - whole / 2 + 8f, mid, 16f, s.ink(cx, mid), s.accent(cx, mid))
                    cv.drawText(v, cx - whole / 2 + 22f, mid + capHeight(tP) / 2, tP)
                }
            }
            y += railH(rows, f)
        }
        if (told > 0) {
            y += side; Sliver.rule(cv, s, p, y); y += side
            for (i in 0 until told) {
                val (label, value) = stats[i]
                val vp = c.ink(10f, 0, 600)
                val v = listOf(value, value.substringBefore(" · "), calm(value)).let { l -> l.firstOrNull { vp.measureText(it) <= w } ?: l.last() }
                Sliver.stat(c, cv, s, label, v, cx, y + i * Sliver.STAT_ROW * f, w)
            }
        }
    }

    /** An hour's name, as the phone tells the time. */
    private fun clock(c: Context, h: Hour) = if (android.text.format.DateFormat.is24HourFormat(c)) h.label else "${if (h.hour % 12 == 0) 12 else h.hour % 12}${if (h.hour < 12) "am" else "pm"}"

    // ---- A short strip: three lines at most, the sky always drawn --------------------------------

    /**
     * 2x1 and 3x1. Three lines: the place, Cielo's words for the rain (or the conditions when it is dry),
     * today's range. In a row where the words fit whole between the figure and the sky; else the place and
     * the sky above, the figure and the words along the foot.
     */
    private fun brief(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, p: Float, on: (WeatherOptions.Item) -> Boolean, say: Voice) {
        val words = Weather.describe(fc.code).first
        val right = s.w - p; val bottom = s.h - p; val inner = s.h - 2 * p
        val g = (s.h * 0.36f).coerceIn(22f, 34f)
        val placeP = c.ink(14f, s.ink(p + 60f, s.h / 2), 600)
        val rangeP = c.ink(11.5f, s.muted(s.w / 2, s.h / 2 + 20f), 500)
        val wordsP = c.meta(s.muted(s.w / 2, s.h / 2 + 6f), 1f, 12f)
        val sizes = listOf(12.5f, 12f, 11.5f)
        val withRange = on(WeatherOptions.Item.RANGE)
        // In a row
        val rowP = figure(c, s, fc.temp, p + 20f, s.h / 2, 64f, s.w * 0.36f, inner * 0.8f)
        val x = p + BigTemp.width(rowP, fc.temp) + 13f
        val textW = right - g - 10f - x
        val line = say.rain?.let { whole(c, it, textW, 1, sizes) }
        if (textW >= 72f && (if (say.rain != null) line != null else wordsP.measureText(words) <= textW) && placeP.measureText(place.name) <= textW) {
            val ink = BigTemp.inkHeight(rowP, fc.temp)
            BigTemp.draw(cv, fc.temp, p, (s.h - ink) / 2 + ink - BigTemp.below(rowP, fc.temp), rowP)
            sky(cv, s, fc, right - g / 2, s.h / 2, g)
            val three = withRange && inner >= 48f
            val step = 18f
            var y = (s.h - (if (three) 2 else 1) * step - capHeight(placeP)) / 2
            cv.textTop(place.name, x, y, placeP); y += step
            if (line != null) line.draw(cv, x, y, s.accent(x + 40f, y)) else cv.textTop(words, x, y, wordsP)
            y += step
            if (three) cv.textTop(fit(range(fc), rangeP, textW), x, y, rangeP)
            return
        }
        // The place and the sky above, the rest along the foot
        cv.textTop(fit(place.name, placeP, s.w - 2 * p - g - 12f), p, p, placeP)
        sky(cv, s, fc, right - g / 2, p + g / 2 - 2f, g)
        val top = p + capHeight(placeP) + 8f
        val tp = figure(c, s, fc.temp, p + 20f, bottom - 10f, 64f, s.w * 0.42f, bottom - top)
        val tail = BigTemp.below(tp, fc.temp)
        BigTemp.draw(cv, fc.temp, p, bottom - tail, tp)
        val room = right - (p + BigTemp.width(tp, fc.temp) + 10f)
        val rain = say.rain?.let { whole(c, it, room, 1, sizes + 11f) ?: whole(c, it, room, 2, sizes + 11f) }
        var base = bottom
        if (withRange && (rain == null || rain.lines.size == 1)) {
            val t = fit(range(fc), rangeP, room)
            cv.drawText(t, right - rangeP.measureText(t), base, rangeP); base -= 17f
        }
        // The words only below the sky; the sky says the conditions by itself when there is no room
        if (base - 9f < p + g) return
        if (rain != null) { if (base - rain.height + 4f >= p + g - 2f) rain.drawRight(cv, right, base, s.accent(right - 40f, base)) }
        else if (wordsP.measureText(words) <= room) cv.drawText(words, right - wordsP.measureText(words), base, wordsP)
    }

    // ---- A long strip: the minimum in a row, then the hours or the week --------------------------

    private fun strip(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, p: Float, on: (WeatherOptions.Item) -> Boolean, weekFirst: Boolean, say: Voice) {
        val words = Weather.describe(fc.code).first
        // Never less than 12 dp above and below, however short the strip
        val v = maxOf(p, 12f)
        val tempP = figure(c, s, fc.temp, p + 30f, s.h / 2, minOf(s.h * 0.56f, 84f), s.w * 0.26f, (s.h - 2 * v) * 0.86f)
        val ink = BigTemp.inkHeight(tempP, fc.temp)
        BigTemp.draw(cv, fc.temp, p, (s.h - ink) / 2 + ink - BigTemp.below(tempP, fc.temp), tempP)
        var x = p + BigTemp.width(tempP, fc.temp) + 14f
        // Place, conditions and the range, stacked beside the temperature
        val placeP = c.ink(14.5f, s.ink(x + 40f, s.h / 2 - 12f), 600)
        val wordsP = c.meta(s.muted(x + 40f, s.h / 2 + 6f))
        val rangeP = c.ink(11.5f, s.muted(x + 40f, s.h / 2 + 20f), 500)
        // Cielo's words for the rain, on one line or two; on the shortest strips they take the conditions' place
        val space = s.w - x - p
        val tall = s.h - 2 * v
        val deep = tall >= 60f
        val sizes = listOf(12.5f, 12f, 11.5f)
        val rain = say.rain?.let { t -> (if (deep) whole(c, t, minOf(150f, space), 2, sizes) else null) ?: whole(c, t, space, 1, sizes) }
        val instead = rain != null && !deep
        val step = 17.5f
        val rows = 2 + (rain?.lines?.size ?: 0) - (if (instead) 1 else 0)
        val showRange = on(WeatherOptions.Item.RANGE) && rows * step + 10f <= tall
        val lines = rows + (if (showRange) 1 else 0)
        // The block is as wide as its words, so the hours get the rest
        val blockW = maxOf(minOf(maxOf(placeP.measureText(place.name), if (instead) 0f else wordsP.measureText(words), if (showRange) rangeP.measureText(range(fc)) else 0f),
            150f, space), rain?.width ?: 0f)
        var y = (s.h - (lines - 1) * step - capHeight(placeP)) / 2f
        cv.textTop(fit(place.name, placeP, blockW), x, y, placeP); y += step
        if (!instead) { cv.textTop(fit(words, wordsP, blockW), x, y, wordsP); y += step }
        rain?.let { it.draw(cv, x, y, s.accent(x + 40f, y + 6f)); y += it.lines.size * step }
        if (showRange) cv.textTop(fit(range(fc), rangeP, blockW), x, y, rangeP)
        x += blockW + 14f
        val g = minOf(s.h * 0.42f, 46f)
        // The sky gives way to the hours when there is room for one but not both
        val rest = s.w - p - x
        val hoursWanted = on(WeatherOptions.Item.HOURLY) || on(WeatherOptions.Item.WEEK)
        val hoursFit = hoursWanted && rest - g - 18f >= 2 * 46f
        if (rest >= g && !(hoursWanted && rest >= 2 * 46f && rest - g - 18f < 2 * 46f)) {
            if (!hoursFit) {
                // Nothing follows the sky (22 Nov 2026): it takes the far end, larger, so no empty band is left
                val gg = minOf(s.h * 0.5f, rest * 0.8f, 72f)
                sky(cv, s, fc, s.w - p - gg / 2, s.h / 2, gg)
                return
            }
            sky(cv, s, fc, x + g / 2, s.h / 2, g)
            x += g + 18f
        }
        // The hours, as many as fit; else the week
        if (s.w - p - x < 2 * 46f) return
        cv.drawLine(x - 9f, v, x - 9f, s.h - v, rule(s, x, s.h / 2))
        // Forecast runs the week along the strip; Today, the hours. No taller than reads as one column
        val high = minOf(s.h - 2 * v, 92f); val top = (s.h - high) / 2
        if (weekFirst && on(WeatherOptions.Item.WEEK)) weekColumns(c, cv, s, fc, x, top, s.w - p, top + high)
        else if (on(WeatherOptions.Item.HOURLY)) hours(c, cv, s, fc, x, top, s.w - p, top + high)
        else if (on(WeatherOptions.Item.WEEK)) weekColumns(c, cv, s, fc, x, top, s.w - p, top + high)
    }

    /**
     * Where the weather's last line rests: the margin, and on a compact card 8 dp more (24 Dec 2026). Smart
     * Launcher draws a stack's dots over the widget's bottom edge, where they sat on the wind and the humidity.
     * A widget is never told it is in a stack, so every card of these shapes keeps the strip clear.
     */
    private fun foot(s: Surface, p: Float) = s.h - p - when (SizeClass.of(s.w, s.h)) {
        SizeClass.SQUARE -> STACK_DOTS
        SizeClass.CANVAS_SPLIT -> if (s.w < 480f) STACK_DOTS else 0f
        else -> 0f
    }
    private const val STACK_DOTS = 8f + 4f   // clear beneath the letters' tails too

    /**
     * 5x2, a medium tile twice as wide as it is tall (23 Dec 2026): laid out as a strip it kept a strip's
     * small figure in the middle of an empty card. The minimum fills the left; the right has the week for
     * Weather · Forecast, or the hours over two details for Weather · Today.
     */
    private fun pair(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, p: Float, on: (WeatherOptions.Item) -> Boolean, weekFirst: Boolean, say: Voice) {
        val mid = s.w * SPLIT
        val week = on(WeatherOptions.Item.WEEK) && (weekFirst || !on(WeatherOptions.Item.HOURLY))
        fun beside(cv: Canvas) = modules(c, cv, s, fc, mid + 24f, s.w - p, p, foot(s, p), on, details(c, fc, on, false), divideFirst = false,
            allowed = if (week) setOf(Module.WEEK) else setOf(Module.HOURS, Module.DETAILS), rowLeast = 24f)
        if (beside(nowhere()).score == 0) { hero(c, cv, s, fc, place, p, on, say); return }
        hero(c, cv, s, fc, place, p, on, say.without(), mid)
        cv.drawLine(mid + 12f, p, mid + 12f, foot(s, p), rule(s, mid + 12f, s.h / 2))
        beside(cv)
    }

    /** Where a widget of two halves is divided. */
    private const val SPLIT = 0.39f

    // ---- Everything else: the minimum at the top, then modules down the widget ------------------

    /** Where the minimum's ink ends, and whether it said how it feels (so the details don't say it again). */
    private class Head(val bottom: Float, val feels: Boolean)

    private fun column(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, spec: Spec, on: (WeatherOptions.Item) -> Boolean, all: Voice) {
        // Wide and tall enough: the minimum in a left column, the modules beside it (31 Oct)
        val split = spec.size == SizeClass.CANVAS_SPLIT
        val p = spec.pad
        val headRight = if (split) s.w * (if (s.w < 480f) SPLIT else 0.42f) else s.w - p
        val foot = foot(s, p)
        // Beneath the minimum: in a split widget its details alone, the hours and the week standing beside it
        fun beneath(cv: Canvas, h: Head) = modules(c, cv, s, fc, p, headRight, h.bottom, foot, on, details(c, fc, on, h.feels), divideFirst = true,
            allowed = if (split) setOf(Module.DETAILS) else Module.entries.toSet())
        // The dry gap is for a large widget with room: it never costs a module, a row or a detail beneath
        fun held(v: Voice) = nowhere().let { beneath(it, header(c, it, s, fc, place, p, headRight, split, on, v)).score }
        val say = if (all.gap.isEmpty() || (s.h >= 220f && s.w >= 170f && held(all) >= held(all.without()))) all else all.without()
        if (!split) {
            // Rule 7 of the family's grammar (22 Nov 2026): no empty bands. Tried first on a canvas
            // that keeps nothing; if no module would follow the minimum (all switched off, or no room
            // for one), the minimum itself fills the widget instead of sitting in its top half.
            val bare = nowhere().let { beneath(it, header(c, it, s, fc, place, p, headRight, false, on, say)) }
            if (bare.score == 0) { hero(c, cv, s, fc, place, p, on, say); return }
            // Room still left once the rows have opened goes to the figure, as long as nothing beneath gives way
            val more = if (bare.spare < 16f) 0f else minOf(bare.spare - 8f, 40f)
            val grown = more > 0f && nowhere().let { beneath(it, header(c, it, s, fc, place, p, headRight, false, on, say, more)) }.score >= bare.score
            beneath(cv, header(c, cv, s, fc, place, p, headRight, false, on, say, if (grown) more else 0f))
            return
        }
        val x = headRight + 12f
        cv.drawLine(x, p, x, foot, rule(s, x, s.h / 2))
        val head = header(c, cv, s, fc, place, p, headRight, true, on, say)
        val shown = beneath(cv, head).tiles
        // The hours and the week beside the minimum; what details it had no room for beneath the week
        modules(c, cv, s, fc, x + 12f, s.w - p, p, foot, on, details(c, fc, on, head.feels).drop(shown), divideFirst = false)
    }

    /** A canvas that keeps nothing, for trying a layout. */
    private fun nowhere() = Canvas(android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888))

    /**
     * The minimum: place and conditions top left, the sky top right, the temperature beneath with
     * today's range and how it feels. A narrow column and a wide widget each have their own. The figure is
     * [more] dp taller where there is room to spare.
     */
    private fun header(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, p: Float, right: Float, split: Boolean,
                       on: (WeatherOptions.Item) -> Boolean, say: Voice, more: Float = 0f): Head {
        val left = p
        val w = right - left
        if (w < 165f) return narrow(c, cv, s, fc, place, p, right, on, say, more)
        if (w >= 200f && !split) return broad(c, cv, s, fc, place, p, null, on, say, more)
        val words = Weather.describe(fc.code).first
        val g = (minOf(w, s.h) * 0.24f).coerceIn(26f, 64f)
        sky(cv, s, fc, right - g / 2, p + g / 2 - 2f, g)
        val textW = w - g - 12f
        val placeP = c.ink(15f, s.ink(left + textW / 2, p + 6f), 600)
        val wordsP = c.ink(13f, s.muted(left + textW / 2, p + 24f), 450)
        cv.textTop(fit(place.name, placeP, textW), left, p, placeP)
        var y = p + placeP.textSize * 1.4f
        cv.textTop(fit(words, wordsP, textW), left, y, wordsP); y += wordsP.textSize * 1.4f
        // Cielo's words beneath the conditions, beside the sky
        val sizes = listOf(13f, 12.5f, 12f)
        val rain = say.rain?.let { whole(c, it, textW, 2, sizes) ?: whole(c, it, textW, 3, sizes) }
        rain?.let { it.draw(cv, left, y, s.accent(left + textW / 2, y + 6f)); y += it.height }
        // The dry gap: the full width once it is clear of the sky
        val gap = gapWords(c, say, if (y >= p + g) w else textW, sizes)
        gap?.let { it.draw(cv, left, y, s.ink(left + textW / 2, y + 6f)); y += it.height }
        val plain = p + maxOf(placeP.textSize * 1.4f + wordsP.textSize * 1.2f, g)
        val topBlock = if (rain == null && gap == null) plain else maxOf(plain, y)
        val taken = topBlock - plain

        // As large as the room allows, judged by the figure's own width (27 Nov 2026): it had been held
        // to 30% of the width whatever it said, so a "2°" stood small with empty space beside it
        val tempMax = minOf(s.h * 0.34f + more * 1.45f, 170f).coerceAtLeast(44f)
        // The figure gives back all that the words took below the sky, so what stands beneath keeps its place
        var tempSize = if (taken > 0f) (tempMax - taken * 1.45f).coerceAtLeast(44f) else tempMax
        var tempP = c.ink(tempSize, s.ink(left + 40f, topBlock + tempSize / 2), display = true)
        while (tempSize > 44f && (BigTemp.width(tempP, fc.temp) > w * 0.62f || BigTemp.above(tempP, fc.temp) > s.h * 0.24f - taken + more)) {
            tempSize -= 2f; tempP = c.ink(tempSize, tempP.color, display = true)
        }
        val base = topBlock + 12f + BigTemp.above(tempP, fc.temp)
        val tail = BigTemp.below(tempP, fc.temp)
        BigTemp.draw(cv, fc.temp, left, base, tempP)
        val lineP = c.meta(s.muted(left + 60f, base + 14f))
        val at = base + tail + 13f + capHeight(lineP)
        // With words above it, the range shows only where it still clears the foot
        val clear = at <= foot(s, p)
        val parts = ArrayList<String>()
        if (clear && on(WeatherOptions.Item.RANGE)) parts += range(fc)
        val said = clear && on(WeatherOptions.Item.FEELS) && fc.feels != null && lineP.measureText((parts + feels(fc)).joinToString(DOT)) <= w
        if (said) parts += feels(fc)
        if (parts.isEmpty()) return Head(base + tail, false)
        cv.drawText(fit(parts.joinToString(DOT), lineP, w), left, at, lineP)
        return Head(at, said)
    }

    private const val DOT = "   ·   "

    /**
     * A wide widget (23 Dec 2026): everything had stood down the left, with two thirds of the width empty
     * beside it. The place and the conditions keep the top left; the figure beneath them is larger; the sky,
     * larger too, has the top right, and what the day holds (the rain in Cielo's words, the dry gap, today's
     * range, how it feels) stands beneath it, set to the right margin on the figure's own line.
     * With [foot], the figure grows until it rests there.
     */
    private fun broad(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, p: Float, foot: Float?, on: (WeatherOptions.Item) -> Boolean, say: Voice, more: Float = 0f): Head {
        val left = p; val right = s.w - p; val w = right - left
        val large = s.w >= 320f
        val g = if (large) (minOf(w, s.h) * 0.2f).coerceIn(44f, 68f) else (minOf(w, s.h) * (if (foot != null) 0.27f else 0.2f)).coerceIn(38f, 60f)
        sky(cv, s, fc, right - g / 2, p + g / 2 - 1f, g)
        val textW = w - g - 12f
        val placeP = c.ink(if (large) 16.5f else 15f, s.ink(left + textW / 2, p + 6f), 600)
        val wordsP = c.ink(if (large) 13.5f else 13f, s.muted(left + textW / 2, p + 24f), 450)
        cv.textTop(fit(place.name, placeP, textW), left, p, placeP)
        val second = p + placeP.textSize * 1.4f
        cv.textTop(fit(Weather.describe(fc.code).first, wordsP, textW), left, second, wordsP)
        val top = second + capHeight(wordsP) + 14f
        val under = p + g + 10f      // where the words beneath the sky may begin

        val sizes = if (large) listOf(13.5f, 13f, 12.5f, 12f) else listOf(13f, 12.5f, 12f)
        val lineP = c.meta(s.muted(right - 40f, top + 30f), 1f, if (large) 13.5f else 12.5f)
        val step = lineP.textSize * 1.42f
        var withFeels = on(WeatherOptions.Item.FEELS) && fc.feels != null
        var withRange = on(WeatherOptions.Item.RANGE)
        // In a short one the range and how it feels share a line, so the hours have room beneath
        val joined = foot == null && s.h < 270f && withFeels && withRange && lineP.measureText(range(fc) + DOT + feels(fc)) <= w * 0.6f
        fun facts(): Float = if (joined) step else (if (withFeels) step else 0f) + (if (withRange) step else 0f)
        // The figure first, then the words in the width it leaves
        fun set(cap: Float) = figure(c, s, fc.temp, left + 40f, top + cap / 2, 220f, w * 0.5f, cap)
        var tp = set(if (foot != null) foot - top else (s.h * 0.19f).coerceIn(48f, 96f) + more)
        fun width() = w - BigTemp.width(tp, fc.temp) - 20f
        var rain = say.rain?.let { whole(c, it, width(), 2, sizes) ?: whole(c, it, width(), 3, sizes) }
        var gap = gapWords(c, say, width(), sizes)
        fun words() = (rain?.height ?: 0f) + (gap?.height ?: 0f) + facts()
        if (foot != null) {
            // What there is no room for, the least of it first
            if (under + words() > foot + 6f) withFeels = false
            if (under + words() > foot + 6f) gap = null
            if (under + words() > foot + 6f) withRange = false
        } else if (under + words() - 6f > top + BigTemp.inkHeight(tp, fc.temp)) {
            // More to say than the figure is tall: it grows to meet it
            tp = set(under + words() - 6f - top)
            rain = say.rain?.let { whole(c, it, width(), 2, sizes) ?: whole(c, it, width(), 3, sizes) }
            gap = gapWords(c, say, width(), sizes)
        }
        val ink = BigTemp.inkHeight(tp, fc.temp)
        val tail = BigTemp.below(tp, fc.temp)
        val end = foot ?: maxOf(top + ink, under + words() - 6f)
        BigTemp.draw(cv, fc.temp, left, end - tail, tp)
        // From the foot up
        var y = end
        fun line(t: String) { cv.drawText(t, right - lineP.measureText(t), y, lineP); y -= step }
        if (joined) line(range(fc) + DOT + feels(fc)) else {
            if (withFeels) line(feels(fc))
            if (withRange) line(range(fc))
        }
        gap?.let { it.drawRight(cv, right, y, s.ink(right - 60f, y)); y -= it.height }
        rain?.drawRight(cv, right, y, s.accent(right - 60f, y))
        return Head(end, withFeels)
    }

    /**
     * Two columns wide (1 Nov: the sky beside the place left the name no room, and the temperature
     * ran off the foot). The words take the full width, place then conditions; the temperature
     * beneath, with the sky standing on its line at the right.
     */
    private fun narrow(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, p: Float, right: Float, on: (WeatherOptions.Item) -> Boolean, say: Voice, more: Float): Head {
        val left = p; val w = right - left
        val words = Weather.describe(fc.code).first
        val placeP = Sliver.line(c, place.name, s.ink(left + w / 2, p + 6f), w, listOf(14f, 13.5f, 13f, 12.5f, 12f), 600) ?: c.ink(12.5f, s.ink(left + w / 2, p + 6f), 600)
        val wordsP = c.meta(s.muted(left + w / 2, p + 24f), 1f, if (w < 100f) 11.5f else 12.5f)
        cv.textTop(fit(place.name, placeP, w), left, p, placeP)
        val bottom = foot(s, p)
        var y = p + placeP.textSize * 1.4f
        // Cielo's words under the conditions; where the figure would be left no room, in their place
        val sizes = if (w < 100f) listOf(11.5f, 11f) else listOf(12.5f, 12f, 11.5f)
        var rain = say.rain?.let { whole(c, it, w, 2, sizes) }
        val condH = wordsP.textSize * 1.35f
        val instead = rain != null && bottom - (y + condH + rain.height + 6f) < 44f
        if (instead && bottom - (y + rain!!.height + 6f) < 34f) rain = null
        if (rain == null || !instead) { cv.textTop(fit(words, wordsP, w), left, y, wordsP); y += condH }
        rain?.let { it.draw(cv, left, y, s.accent(left + w / 2, y + 6f)); y += it.height }
        gapWords(c, say, w, sizes)?.takeIf { !instead }?.let { it.draw(cv, left, y, s.ink(left + w / 2, y + 6f)); y += it.height }
        val top = y + 8f
        val showRange = on(WeatherOptions.Item.RANGE) && bottom - top >= 74f
        val lineP = c.meta(s.muted(left + w / 2, top + 60f), 1f, 12f)
        val lineH = if (showRange) 11f + capHeight(lineP) else 0f
        // The figure gives way to the words before anything beneath it does
        val spoken = if (rain != null && !instead) rain.height else 0f
        val most = minOf(w * 0.5f, maxOf(if (s.h >= 230f) 68f - spoken * 0.7f else 58f, 46f) + more * 1.45f)
        val tempP = figure(c, s, fc.temp, left + w * 0.3f, top + 20f, most, w, bottom - top - lineH)
        val base = top + BigTemp.above(tempP, fc.temp)
        val end = base + BigTemp.below(tempP, fc.temp)
        BigTemp.draw(cv, fc.temp, left, base, tempP)
        val g = minOf(34f, w - BigTemp.width(tempP, fc.temp) - 8f)
        if (g >= 18f) sky(cv, s, fc, right - g / 2, base - g * 0.40f, g)
        if (!showRange) return Head(end, false)
        cv.drawText(fit(range(fc), lineP, w), left, end + lineH, lineP)
        return Head(end + lineH, false)
    }

    /**
     * The minimum, filling the widget (22 Nov 2026): place and conditions at the top, the sky at the
     * top right, and the temperature as the widget's one large figure resting on the foot, as large
     * as the room allows, with today's range and how it feels beneath it, or beside it in a wide one.
     */
    private fun hero(c: Context, cv: Canvas, s: Surface, fc: Forecast, place: Place, p: Float, on: (WeatherOptions.Item) -> Boolean, say: Voice, right: Float = s.w - p) {
        if (right == s.w - p && s.w - 2 * p >= 185f) { broad(c, cv, s, fc, place, p, foot(s, p), on, say); return }
        val words = Weather.describe(fc.code).first
        val k = com.cerniera.kit.Grammar.scale(s.w, s.h)
        val w = right - p
        val g = (minOf(w, s.h) * 0.26f).coerceIn(28f, 96f)
        val placeP = Sliver.line(c, place.name, s.ink(p + w / 3, p + 6f), w, listOf(15f * k, 14f * k, 13f * k, 12.5f, 12f), 600) ?: c.heading(s.ink(p + w / 3, p + 6f), k)
        val wordsP = c.meta(s.muted(p + w / 3, p + 26f), k, 13f)
        // The sky beside the words where both read whole; in a narrow widget it stands beside the figure instead
        val beside = maxOf(placeP.measureText(place.name), wordsP.measureText(words)) <= w - g - 12f
        val textW = if (beside) w - g - 12f else w
        if (beside) sky(cv, s, fc, right - g / 2, p + g / 2 - 1f, g)
        cv.textTop(fit(place.name, placeP, textW), p, p, placeP)
        var y = p + placeP.textSize * 1.4f
        cv.textTop(fit(words, wordsP, textW), p, y, wordsP); y += wordsP.textSize * 1.4f
        // Cielo's words, then the dry gap: beside the sky, or the full width where that sets them on fewer lines
        val sizes = listOf(13f * k, 12.5f * k, 12f * k)
        val rain = say.rain?.let { whole(c, it, if (y >= p + g) w else textW, 2, sizes) ?: whole(c, it, textW, 3, sizes) }
        rain?.let { it.draw(cv, p, y, s.accent(p + textW / 2, y + 6f)); y += it.height }
        val gap = gapWords(c, say, if (y >= p + g) w else textW, sizes)
        gap?.let { it.draw(cv, p, y, s.ink(p + textW / 2, y + 6f)); y += it.height }
        val top = maxOf(if (beside) p + g else 0f, y) + 10f * k
        val parts = ArrayList<String>()
        if (on(WeatherOptions.Item.RANGE)) parts += range(fc)
        if (on(WeatherOptions.Item.FEELS) && fc.feels != null) parts += feels(fc)
        val lineP = c.meta(s.muted(p + w / 2, foot(s, p) - 6f), k)
        // Too little left for the figure: the range gives way to the words, not the temperature
        if (rain != null && foot(s, p) - lineP.textSize * 1.6f - top < 46f * k) parts.clear()
        val bottom = foot(s, p) - (if (parts.isEmpty()) 0f else lineP.textSize * 1.6f + 4f * k)
        // As large as fits both the height left and the width, judged by the figures' real ink, tails included
        val tp = figure(c, s, fc.temp, p + w / 3, (top + bottom) / 2, 220f * k, if (beside) w else w - g - 10f, bottom - top)
        BigTemp.draw(cv, fc.temp, p, bottom - BigTemp.below(tp, fc.temp), tp)
        // On the figure's own line, its foot a little above where the cloud's would be drawn
        if (!beside) sky(cv, s, fc, right - g / 2, bottom - BigTemp.below(tp, fc.temp) - g * 0.40f, g)
        if (parts.isNotEmpty()) {
            var text = parts.joinToString(DOT)
            if (lineP.measureText(text) > w) text = parts.first()
            cv.drawText(fit(text, lineP, w), p, foot(s, p), lineP)
        }
    }

    private enum class Module { HOURS, WEEK, DETAILS }

    /** What the modules held: [score], 0 for nothing and more for each module and row; and how many details; [spare]: the height still over once its rows are open. */
    private class Held(val score: Int, val tiles: Int, val spare: Float = 0f)

    /** The details in the order they matter when not all of them fit; one that says nothing (no sun, no pollen) goes last. */
    private val RANK = listOf(WeatherOptions.Item.WIND, WeatherOptions.Item.HUMIDITY, WeatherOptions.Item.SUN, WeatherOptions.Item.VISIBILITY, WeatherOptions.Item.PRESSURE,
        WeatherOptions.Item.FEELS, WeatherOptions.Item.AIR, WeatherOptions.Item.UV, WeatherOptions.Item.POLLEN, WeatherOptions.Item.DEW)

    private fun details(c: Context, fc: Forecast, on: (WeatherOptions.Item) -> Boolean, feelsSaid: Boolean): List<Pair<String, String>> =
        RANK.filter { on(it) && !(feelsSaid && it == WeatherOptions.Item.FEELS) }
            .sortedBy { (it == WeatherOptions.Item.UV && Math.round(fc.uv ?: 1.0) == 0L) || (it == WeatherOptions.Item.POLLEN && (fc.pollen?.second ?: 1.0) < 1) }
            .mapNotNull { value(c, fc, it) }

    /**
     * The modules between [top0], where the ink above them ends, and [bottom]: the hours, the week, the
     * details, always in that order. In a narrow widget the week is given its room first. Each is sized
     * first; the room left over opens their rows, then the space either side of every divider alike, so
     * nothing is crowded at the top with a gap at the foot.
     */
    private fun modules(c: Context, cv: Canvas, s: Surface, fc: Forecast, left: Float, right: Float, top0: Float, bottom: Float,
                        on: (WeatherOptions.Item) -> Boolean, tiles: List<Pair<String, String>>, divideFirst: Boolean, allowed: Set<Module> = Module.entries.toSet(), rowLeast: Float = WEEK_ROW): Held {
        val w = right - left
        // At least three hours, closer together in a narrow column
        val n = (w / 46f).toInt().let { if (it >= 3) it else if (w >= 3 * 34f) 3 else 0 }.coerceAtMost(minOf(8, fc.hours.size))
        val wet = fc.hours.take(n).any { (it.rain ?: 0) >= 10 }
        var hourH = 0f; var weekRows = 0; var grid: Tiles? = null
        var room = bottom - top0
        var count = 0
        fun divider() = if (count > 0 || divideFirst) 2 * SIDE else 0f
        val order = if (w < 138f) listOf(Module.WEEK, Module.HOURS, Module.DETAILS) else Module.entries
        for (m in order.filter { it in allowed }) {
            val free = room - divider()
            when (m) {
                Module.HOURS -> if (on(WeatherOptions.Item.HOURLY) && n >= 3) {
                    // Room for the chance of rain beneath the temperature whenever an hour shown has one
                    hourH = if (wet && free >= 74f) 74f else if (free >= 58f) 58f else 0f
                    if (hourH > 0f) { room = free - hourH; count++ }
                }
                Module.WEEK -> if (on(WeatherOptions.Item.WEEK) && fc.days.size > 1) {
                    // Leave a row of details if they are wanted and there is plenty of room
                    val reserve = if (tiles.isNotEmpty() && free > weekH(7) + 2 * SIDE + Tiles.TILE) Tiles.TILE + 2 * SIDE else 0f
                    val rows = minOf(fc.days.size - 1, 7, ((free - reserve - WEEK_INK) / rowLeast).toInt() + 1)
                    if (rows >= 3) { weekRows = rows; room = free - weekH(rows); count++ }
                }
                Module.DETAILS -> Tiles.fit(tiles.size, w, free)?.let { grid = it; room = free - Tiles.height(it); count++ }
            }
        }
        if (count == 0) return Held(0, 0)
        // The rows open first, up to half as far apart again; then the dividers' own space
        val dividers = count - 1 + (if (divideFirst) 1 else 0)
        fun height(f: Float) = hourH * minOf(f, 1.25f) + (if (weekRows > 0) weekH(weekRows, f) else 0f) + (grid?.let { Tiles.height(it, f) } ?: 0f)
        val space = bottom - top0 - dividers * 2 * SIDE
        var f = 1.5f
        // A week standing alone beside the minimum closes its rows a little rather than lose a day (24 Dec 2026)
        val least = if (hourH == 0f && grid == null) rowLeast / WEEK_ROW else 1f
        while (f > least && height(f) > space) f -= 0.01f
        f = maxOf(f, least)
        val spare = (space - height(f)).coerceAtLeast(0f)
        val side = SIDE + (if (dividers == 0) 0f else (spare / (2 * dividers)).coerceAtMost(16f))
        var y = top0
        var first = true
        fun section(draw: (Float) -> Float) {
            if (!first || divideFirst) { y += side; cv.drawLine(left, y, right, y, rule(s, (left + right) / 2, y)); y += side }
            first = false
            y += draw(y)
        }
        if (hourH > 0f) section { t -> hours(c, cv, s, fc, left, t, right, t + hourH * minOf(f, 1.25f), n); hourH * minOf(f, 1.25f) }
        if (weekRows > 0) section { t -> week(c, cv, s, fc, left, t + WEEK_INK / 2, right, weekRows, WEEK_ROW * f); weekH(weekRows, f) }
        grid?.let { g -> section { t -> details(c, cv, s, tiles.take(g.shown), g, left, t, right, f); Tiles.height(g, f) } }
        return Held((if (hourH > 0f) 100 else 0) + (if (weekRows > 0) 100 + weekRows else 0) + (grid?.let { 100 + it.shown } ?: 0), grid?.shown ?: 0, spare)
    }

    // ---- Modules -------------------------------------------------------------------------------

    private const val WEEK_ROW = 26f
    private const val WEEK_INK = 15f   // a row's own height, sky included
    private fun weekH(rows: Int, f: Float = 1f) = (rows - 1) * WEEK_ROW * f + WEEK_INK

    /** The wind's speed without its direction, where both can't be set whole ("12 mph", never "WSW 12…"). */
    private fun calm(v: String) = if (v.endsWith(" mph")) v.split(' ').takeLast(2).joinToString(" ") else v

    /** The details as [g] sets them out: tiles, a label over its value; or lines, the label at the left and the value at the right. */
    private fun details(c: Context, cv: Canvas, s: Surface, tiles: List<Pair<String, String>>, g: Tiles, left: Float, top: Float, right: Float, f: Float) {
        val w = right - left
        val step = Tiles.lineStep(f)
        fun line(t: Pair<String, String>, y: Float) {
            // Whole, by giving up in turn the figure after the level ("Moderate · 45"), then the label's size
            var valueP = c.ink(if (w < 130f) 13f else 14f, s.ink(right - 30f, y), 600)
            var value = t.second
            var labelP = c.label(s.muted(left + 30f, y), 1f, 10f)
            fun fits() = labelP.measureText(t.first.uppercase()) + 8f + valueP.measureText(value) <= w
            if (!fits()) value = value.substringBefore(" · ")
            if (!fits()) value = calm(value)
            if (!fits()) labelP = c.ink(9.5f, labelP.color, 600, tracking = 0.04f)
            if (!fits()) valueP = c.ink(12f, valueP.color, 600)
            val label = t.first.uppercase().let { if (fits()) it else it.substringBefore(' ') }
            val base = y + Tiles.TEXT
            cv.drawText(fit(label, labelP, w * 0.6f), left, base - (capHeight(valueP) - capHeight(labelP)) / 2, labelP)
            val v = fit(value, valueP, w - minOf(labelP.measureText(label), w * 0.6f) - 6f)
            cv.drawText(v, right - valueP.measureText(v), base, valueP)
        }
        if (g.cols == 1) {
            tiles.forEachIndexed { i, t ->
                line(t, top + i * step)
                if (i > 0) { val y = top + i * step - (step - Tiles.TEXT) / 2; cv.drawLine(left, y, right, y, rule(s, left + w / 2, y)) }
            }
            return
        }
        val colW = w / g.cols
        val grid = if (g.lone) tiles.dropLast(1) else tiles
        for ((i, t) in grid.withIndex()) {
            val x = left + colW * (i % g.cols); val y = top + Tiles.ROW * f * (i / g.cols)
            val labelP = c.label(s.muted(x + colW / 2, y), 1f, 10.5f)
            val valueP = c.ink(15f, s.ink(x + colW / 2, y + 20f), 600)
            val value = listOf(t.second, t.second.substringBefore(" · "), calm(t.second)).let { v -> v.firstOrNull { valueP.measureText(it) <= colW - 8f } ?: v.last() }
            cv.textTop(fit(t.first.uppercase(), labelP, colW - 8f), x, y, labelP)
            cv.drawText(fit(value, valueP, colW - 8f), x, y + Tiles.TILE, valueP)
        }
        if (g.lone) line(tiles.last(), top + (g.rows - 1) * Tiles.ROW * f + Tiles.TILE + step - Tiles.TEXT)
    }

    /**
     * The next hours as columns between [left] and [right]: time, sky, temperature, chance of rain. The
     * temperatures share one line whether an hour is wet or dry (23 Dec 2026): each had stood higher when
     * its own hour had a chance beneath it, so the row ran up and down.
     */
    private fun hours(c: Context, cv: Canvas, s: Surface, fc: Forecast, left: Float, top: Float, right: Float, bottom: Float,
                      n: Int = ((right - left) / 46f).toInt().coerceIn(1, minOf(8, fc.hours.size))) {
        val colW = (right - left) / n
        val h = bottom - top
        val twelve = !android.text.format.DateFormat.is24HourFormat(c)
        val shown = fc.hours.take(n)
        val wet = h >= 64f && shown.any { (it.rain ?: 0) >= 10 }
        val tBase = if (wet) bottom - 15f else bottom
        for ((i, hr) in shown.withIndex()) {
            val cx = left + colW * (i + 0.5f)
            val label = if (twelve) "${if (hr.hour % 12 == 0) 12 else hr.hour % 12}${if (hr.hour < 12) "am" else "pm"}" else hr.label
            val labelP = c.ink(11f, s.muted(cx, top + 6f), 500).apply { textAlign = Paint.Align.CENTER }
            cv.textTop(label, cx, top, labelP)
            val tP = c.ink(13f, s.ink(cx, tBase - 5f), 600).apply { textAlign = Paint.Align.CENTER }
            // The sky midway between the time and the temperature
            val a = top + capHeight(labelP); val b = tBase - capHeight(tP)
            val gy = (a + b) / 2
            Glyphs.sky(cv, Weather.describe(hr.code).second, hr.day, cx, gy, minOf(22f, (b - a) * 0.72f), s.ink(cx, gy), s.accent(cx, gy))
            cv.drawText(Weather.deg(hr.temp), cx + 2f, tBase, tP)
            if (wet) hr.rain?.takeIf { it >= 10 }?.let {
                cv.drawText("$it%", cx, bottom, c.ink(10.5f, s.accent(cx, bottom), 500).apply { textAlign = Paint.Align.CENTER })
            }
        }
    }

    private val iso get() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
    private fun dayName(date: String): String =
        runCatching { java.text.SimpleDateFormat("EEE", java.util.Locale.getDefault()).format(iso.parse(date)!!) }.getOrDefault(date.takeLast(2))

    /**
     * The week as rows, the first centred on [first]: day, sky, chance of rain, the low, the day's range
     * against the week's, the high. The range starts beside the chance of rain and runs to the high, so it
     * grows with the widget rather than leaving a gap before it. In a week with rain in it, a dry day has a
     * dash in the rain's place, so the column holds.
     */
    private fun week(c: Context, cv: Canvas, s: Surface, fc: Forecast, left: Float, first: Float, right: Float, rows: Int, rowH: Float) {
        val days = fc.days.drop(1).take(rows)
        if (days.isEmpty()) return
        val weekMin = days.minOf { it.min }; val weekMax = days.maxOf { it.max }
        val w = right - left
        val close = w < 130f
        val withBar = w >= 165f
        val snug = w < 230f
        val dayP = c.ink(if (!snug) 13.5f else if (close) 12f else 12.5f, 0, 500)
        val lowP = c.ink(if (!snug) 13f else 12f, 0, 500).apply { textAlign = Paint.Align.RIGHT }
        val highP = c.ink(if (!snug) 13f else 12f, 0, 600).apply { textAlign = Paint.Align.RIGHT }
        val rainP = c.ink(if (!snug) 11f else if (close) 9.5f else 10.5f, 0, 500)
        val wet = days.any { (it.rain ?: 0) >= 10 }
        // Where each column stands: by the widest thing in it, so the row fills evenly with no hollow (24 Dec 2026)
        val icon = if (!snug) 18f else 14f
        val space = if (!snug) 9f else if (withBar) minOf(5f + (w - 165f) * 0.06f, 9f) else 6f
        val dayW = days.maxOf { dayP.measureText(dayName(it.date)) }
        val gx = left + if (withBar) dayW + space + icon / 2 else if (close) 33f else 39f
        val rainX = gx + icon / 2 + if (withBar) space else if (close) 3.5f else 6f
        val rainW = if (wet) days.maxOf { d -> d.rain?.takeIf { it >= 10 }?.let { rainP.measureText("$it%") } ?: 8f } else 0f
        val lowW = days.maxOf { lowP.measureText(Weather.deg(it.min)) }; val highW = days.maxOf { highP.measureText(Weather.deg(it.max)) }
        val near = gx + icon / 2 + (if (wet) space + rainW else 0f) + space + lowW + space
        val barL = if (snug) near else maxOf(near, minOf(left + w * 0.36f, left + 148f))
        val barR = right - highW - space
        for ((i, d) in days.withIndex()) {
            val mid = first + rowH * i
            dayP.color = s.ink(left + 20f, mid)
            cv.drawText(dayName(d.date), left, mid + capHeight(dayP) / 2, dayP)
            Glyphs.sky(cv, Weather.describe(d.code).second, true, gx, mid, icon, s.ink(gx, mid), s.accent(gx, mid))
            if (wet) {
                val rain = d.rain?.takeIf { it >= 10 }
                if (rain != null) { rainP.color = s.accent(rainX, mid); cv.drawText("$rain%", rainX, mid + capHeight(rainP) / 2, rainP) }
                else cv.drawLine(rainX + 1f, mid, rainX + 8f, mid, Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1f; color = (s.muted(rainX, mid) and 0x00FFFFFF) or 0x59000000 })
            }
            highP.color = s.ink(right - 10f, mid); lowP.color = s.muted(right - 60f, mid)
            cv.drawText(Weather.deg(d.max), right, mid + capHeight(highP) / 2, highP)
            if (!withBar) { cv.drawText(Weather.deg(d.min), right - if (close) 23f else 34f, mid + capHeight(lowP) / 2, lowP); continue }
            // The day's range as a short line on the week's scale: information, not ornament
            val span = (weekMax - weekMin).coerceAtLeast(1.0)
            val a = barL + ((d.min - weekMin) / span * (barR - barL)).toFloat()
            val b = barL + ((d.max - weekMin) / span * (barR - barL)).toFloat()
            cv.drawText(Weather.deg(d.min), barL - space, mid + capHeight(lowP) / 2, lowP)
            val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 4f; strokeCap = Paint.Cap.ROUND; color = s.faint(barL, mid) }
            cv.drawLine(barL, mid, barR, mid, track)
            track.color = s.accent(barL, mid)
            cv.drawLine(a, mid, maxOf(b, a + 1f), mid, track)
        }
    }

    /** The week as columns, for the long strip: day, sky, the high in ink with the low quieter beside it, the chance of rain. */
    private fun weekColumns(c: Context, cv: Canvas, s: Surface, fc: Forecast, left: Float, top: Float, right: Float, bottom: Float) {
        val days = fc.days.drop(1)
        if (days.isEmpty()) return
        val n = ((right - left) / 48f).toInt().coerceIn(1, minOf(7, days.size))
        val colW = (right - left) / n
        val shown = days.take(n)
        val wet = bottom - top >= 60f && shown.any { (it.rain ?: 0) >= 10 }
        val tBase = if (wet) bottom - 14f else bottom
        for ((i, d) in shown.withIndex()) {
            val cx = left + colW * (i + 0.5f)
            val lp = c.ink(11f, s.muted(cx, top), 500).apply { textAlign = Paint.Align.CENTER }
            cv.textTop(dayName(d.date), cx, top, lp)
            val hp = c.ink(12.5f, s.ink(cx, tBase), 600); val op = c.ink(12.5f, s.muted(cx, tBase), 400)
            val high = Weather.deg(d.max); val low = Weather.deg(d.min)
            val x = cx - (hp.measureText(high) + 4f + op.measureText(low)) / 2
            cv.drawText(high, x, tBase, hp); cv.drawText(low, x + hp.measureText(high) + 4f, tBase, op)
            val a = top + capHeight(lp); val b = tBase - capHeight(hp); val gy = (a + b) / 2
            Glyphs.sky(cv, Weather.describe(d.code).second, true, cx, gy, minOf(22f, (b - a) * 0.66f), s.ink(cx, gy), s.accent(cx, gy))
            if (wet) d.rain?.takeIf { it >= 10 }?.let {
                cv.drawText("$it%", cx, bottom, c.ink(10.5f, s.accent(cx, bottom), 500).apply { textAlign = Paint.Align.CENTER })
            }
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
 * The ring is a fine one, standing at the figures' own shoulder (24 Dec 2026): it had stood at the height
 * of a capital, but Italiana's 3, 5, 7 and 9 begin lower than its capitals do, so over a 13 or a 7 it
 * floated clear of the number. Everything here is measured from the outline of the figures drawn.
 */
object BigTemp {
    fun number(t: Double) = "${Math.round(t)}"
    /** The figures' true outline. A text's bounds are whole units only, which at these sizes can be a whole dp out. */
    private fun ink(p: Paint, t: Double): RectF {
        val r = RectF(); val n = number(t); val path = android.graphics.Path()
        p.getTextPath(n, 0, n.length, 0f, 0f, path); path.computeBounds(r, true)
        return r
    }
    private fun ringD(p: Paint, t: Double) = (ink(p, t).height() * 0.16f).coerceIn(5f, 12f)
    /** The number's own width, ink to ink. */
    fun across(p: Paint, t: Double) = ink(p, t).width()
    fun width(p: Paint, t: Double) = across(p, t) + ringD(p, t) * 1.05f
    /** How far the figures reach below the baseline (0 for lining figures). */
    fun below(p: Paint, t: Double): Float = maxOf(0f, ink(p, t).bottom)
    /** How far they reach above it. */
    fun above(p: Paint, t: Double): Float = -ink(p, t).top
    /** The ink's full height: from the top of the tallest figure to the lowest tail. */
    fun inkHeight(p: Paint, t: Double): Float = above(p, t) + below(p, t)
    fun draw(cv: Canvas, t: Double, x: Float, base: Float, p: Paint) {
        // The ink itself stands on the margin: a 1 carries space before it, and had stood in from the words above
        val b = ink(p, t); val d = ringD(p, t); val at = x - b.left
        cv.drawText(number(t), at, base, p)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = p.color; strokeWidth = (b.height() * 0.03f).coerceIn(1.15f, 2.2f)
        }
        cv.drawCircle(at + b.right + d * 0.55f, base + b.top + d * 0.55f, d / 2f - ring.strokeWidth / 2f, ring)
    }
}
