package com.fergusonconsultancy.foldwidgets

import com.cerniera.kit.Coro
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** Unisono: Cielo's forecast, as Cielo stores it, read by the weather widget. */
class UnisonoTest {

    /** Shaped as Cielo fetches it: past_days=1 (yesterday first), wind in km/h, pollen and pressure added. */
    private fun cielo(): JSONObject {
        val days = listOf("2026-12-13", "2026-12-14", "2026-12-15", "2026-12-16")
        val hours = days.flatMap { d -> (0 until 24).map { "%sT%02d:00".format(d, it) } }
        return JSONObject()
            .put("current_units", JSONObject().put("wind_speed_10m", "km/h"))
            .put("current", JSONObject().put("time", "2026-12-14T13:00").put("temperature_2m", 7.4).put("weather_code", 61)
                .put("is_day", 1).put("wind_speed_10m", 32.18688).put("wind_direction_10m", 240)
                .put("pressure_msl", 1004.2).put("dew_point_2m", 4.1).put("uv_index", 0.6).put("visibility", 18000.0))
            .put("hourly", JSONObject().put("time", JSONArray(hours))
                .put("temperature_2m", JSONArray(hours.indices.map { it / 10.0 }))
                .put("weather_code", JSONArray(hours.map { 61 }))
                .put("is_day", JSONArray(hours.map { 1 }))
                .put("precipitation_probability", JSONArray(hours.map { 70 })))
            .put("daily", JSONObject().put("time", JSONArray(days))
                .put("weather_code", JSONArray(listOf(3, 61, 2, 0)))
                .put("temperature_2m_max", JSONArray(listOf(5.0, 8.0, 6.0, 4.0)))
                .put("temperature_2m_min", JSONArray(listOf(1.0, 3.0, 2.0, -1.0)))
                .put("precipitation_probability_max", JSONArray(listOf(10, 80, 30, 0)))
                .put("sunrise", JSONArray(days.map { "${it}T08:20" }))
                .put("sunset", JSONArray(days.map { "${it}T15:4" + it.last() })))
            .put("aq", JSONObject().put("european_aqi", 18).put("grass_pollen", 0.0).put("birch_pollen", 0.4).put("alder_pollen", 2.5))
            .put("fetched", 1_765_717_200_000L)
    }

    @Test fun todayIsTodayNotYesterday() {
        val f = Weather.parse(Unisono.adapt(cielo()))
        assertEquals(8.0, f.high, 0.0)
        assertEquals(3.0, f.low, 0.0)
        assertEquals("2026-12-14", f.days.first().date)
        assertEquals(3, f.days.size)
        assertEquals("2026-12-14T15:44", f.sunset)
        assertEquals("2026-12-15T08:20", f.nextSunrise)
    }

    @Test fun hoursStartAfterNow() {
        val f = Weather.parse(Unisono.adapt(cielo()))
        assertEquals("14", f.hours.first().label)
    }

    @Test fun windInMilesPerHour() {
        val f = Weather.parse(Unisono.adapt(cielo()))
        assertEquals(20.0, f.wind!!, 0.01)
    }

    @Test fun adaptingTwiceDoesNotShrinkTheWind() {
        val f = Weather.parse(Unisono.adapt(Unisono.adapt(cielo())))
        assertEquals(20.0, f.wind!!, 0.01)
    }

    @Test fun theWidgetsExtraTilesArrive() {
        val f = Weather.parse(Unisono.adapt(cielo()))
        assertEquals(1004.2, f.pressure!!, 0.0)
        assertEquals(4.1, f.dew!!, 0.0)
        assertNotNull(f.pollen)
        assertEquals("alder", f.pollen!!.first)
        assertEquals(18, f.aqi)
    }

    /** Coro: Cielo's yesterday is set aside, so the hours start at today's midnight and "now" is found among them. */
    @Test fun theRainsWordsComeFromTodaysHours() {
        val j = cielo()
        val pc = JSONArray((0 until 96).map { if (it == 24 + 16) 60 else 5 })
        j.getJSONObject("hourly").put("precipitation_probability", pc).put("weather_code", JSONArray((0 until 96).map { 3 }))
        j.getJSONObject("current").put("weather_code", 3)
        val at = java.time.LocalDateTime.parse("2026-12-14T13:05").toEpochSecond(java.time.ZoneOffset.UTC) * 1000
        j.put("fetched", at)
        val sky = Weather.parse(Unisono.adapt(j)).sky!!
        assertEquals("2026-12-14T00:00", sky.time.first())
        assertEquals(13, sky.seenAt)
        assertEquals("Rain likely from 16:00", Coro.glance(sky, at)?.words)
    }

    @Test fun ownFetchStillReadsFromTheFirstDay() {
        val j = cielo()
        // The widget's own fetch has no yesterday: drop it from every daily series
        val d = j.getJSONObject("daily")
        d.keys().asSequence().toList().forEach { k -> val a = d.getJSONArray(k); a.remove(0) }
        j.getJSONObject("current_units").put("wind_speed_10m", "mp/h")
        j.getJSONObject("current").put("wind_speed_10m", 12.0)
        val f = Weather.parse(Unisono.adapt(j))
        assertEquals(8.0, f.high, 0.0)
        assertEquals(12.0, f.wind!!, 0.0)
    }
}
