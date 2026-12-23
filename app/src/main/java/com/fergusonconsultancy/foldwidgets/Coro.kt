package com.fergusonconsultancy.foldwidgets

import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Coro ("a chorus; many voices, one line"), 23 Dec 2026. Mechack: "Momento's rain notes and the weather
 * widget speak Cielo's graded words, "Rain from", "Rain likely from", "A chance of showers around",
 * instead of their own 40% rule, and the large weather widget names Schiarita's dry gap when there is room."
 *
 * Until now Momento wrote "Rain from 15:00" at any chance of 40% or more, so a 45% hour was promised
 * as flatly as a 90% one, and Cielo, a tap away, called the same hour "A chance of showers around
 * 15:00". Now both read the forecast by the rules of Cielo's own glance:
 *  - "Rain from" at 70%, "Rain likely from" at 50%, "A chance of showers around" at 30%, dry below;
 *  - within twelve hours the surer rain speaks before an earlier, lesser chance;
 *  - snow is named as snow; while it falls, when it eases.
 *
 * [glance] is Cielo's Weather.verdict and [gap] its Schiarita, hour for hour (Sveglia's Accordo follows
 * the same rules). If either changes in Cielo, change it here too: CoroTest holds the cases. The one
 * difference is the clock: Cielo reads from the hour it fetched in, a widget from the hour it is now,
 * because it is redrawn on the hour from a forecast already fetched.
 *
 * Pure arithmetic, no Android, so every word can be tested.
 */
object Coro {

    /** The place's hours from today's midnight, as fetched. [seen] is the sky observed in the hour [seenAt]. */
    class Hours(
        val time: List<String>, val chance: IntArray, val mm: DoubleArray, val code: IntArray, val day: BooleanArray,
        val seen: Int, val seenAt: Int, val offset: Int, val fetched: Long,
    ) {
        /** The instant hour [i] begins, epoch ms, or -1. */
        fun epoch(i: Int): Long = runCatching {
            LocalDateTime.parse(time[i]).toEpochSecond(ZoneOffset.ofTotalSeconds(offset)) * 1000
        }.getOrDefault(-1L)

        /** The hour holding [at], or -1 when the forecast doesn't reach it or is too old to speak. */
        fun at(at: Long): Int {
            if (at - fetched > FRESH) return -1
            val first = epoch(0)
            if (first < 0 || at < first) return -1
            return ((at - first) / 3_600_000L).toInt().takeIf { it < time.size } ?: -1
        }

        fun clock(i: Int) = time.getOrNull(i)?.takeIf { it.length >= 16 }?.substring(11, 16) ?: ""
        /** The sky in hour [i]: as observed while that is the hour, else as forecast. */
        fun sky(i: Int) = if (i == seenAt) seen else code[i]
    }

    /** How sure the words are. */
    enum class Sure { NOW, FROM, LIKELY, CHANCE, DRY }

    /** What the sky does next, in Cielo's words. */
    data class Line(val words: String, val sure: Sure) {
        val wet get() = sure != Sure.DRY
        /** For the middle of a line: "Today 10° / 3° · rain likely from 15:00". */
        val within get() = words.replaceFirstChar { it.lowercase() }
    }

    /** A forecast older than this says nothing, as in Cielo and Sveglia: better silent than wrong. */
    const val FRESH = 6 * 3_600_000L
    /** How far the glance looks, in hours. */
    const val GLANCE = 12
    /** From here an hour is a chance of showers; from [LIKELY], likely; from [SURE], plainly rain. */
    const val CHANCE = 30
    const val LIKELY = 50
    const val SURE = 70

    fun snowy(code: Int) = code in 71..77 || code == 85 || code == 86
    fun wet(code: Int) = code in 51..57 || code in 61..67 || code in 71..77 || code in 80..82 || code == 85 || code == 86 ||
        code == 95 || code == 96 || code == 99

    /** Cielo's glance: the one thing worth knowing about the next twelve hours, or null with nothing to go on. */
    fun glance(h: Hours, now: Long): Line? {
        val n = h.at(now)
        if (n < 0) return null
        val end = minOf(n + GLANCE + 1, h.chance.size)
        falling(h, n, end)?.let { return it }
        pick(h, n + 1, end)?.let { return name(h, it, snowIn(h, n, end)) }
        return if (snowIn(h, n, end)) Line("Snow possible later", Sure.CHANCE) else Line("Dry for the next twelve hours", Sure.DRY)
    }

    /**
     * The rest of today, to midnight, for the morning after Sveglia's alarm: the glance's hours first,
     * then the evening beyond them, so it agrees with Sveglia's own Mattina page.
     */
    fun today(h: Hours, now: Long): Line? {
        val n = h.at(now)
        if (n < 0) return null
        val far = minOf(n + GLANCE + 1, h.chance.size)
        falling(h, n, far)?.let { return it }
        val midnight = minOf((n / 24 + 1) * 24, h.chance.size)
        pick(h, n + 1, minOf(far, midnight))?.let { return name(h, it, snowIn(h, n, far)) }
        pick(h, far, midnight)?.let { return name(h, it, snowy(h.code[it])) }
        return Line("Dry today", Sure.DRY)
    }

    /** Falling now: when it eases. */
    private fun falling(h: Hours, n: Int, end: Int): Line? {
        if (!wet(h.sky(n)) || h.chance[n] < 40) return null
        val word = if (snowIn(h, n, end)) "Snow" else "Rain"
        val dry = (n + 1 until end).firstOrNull { h.chance[it] < CHANCE && !wet(h.code[it]) }
        return Line(if (dry == null) "$word for the next twelve hours" else "$word easing by ${h.clock(dry)}", Sure.NOW)
    }

    private fun snowIn(h: Hours, from: Int, to: Int) = (from until to).any { snowy(h.code[it]) && h.chance[it] >= 40 }

    /** The hour worth naming: the first that is likely, else the first with a chance. */
    private fun pick(h: Hours, from: Int, to: Int): Int? =
        (from until to).firstOrNull { h.chance[it] >= LIKELY } ?: (from until to).firstOrNull { h.chance[it] >= CHANCE }

    private fun name(h: Hours, i: Int, snow: Boolean): Line {
        val word = if (snow) "Snow" else "Rain"
        return when {
            h.chance[i] >= SURE -> Line("$word from ${h.clock(i)}", Sure.FROM)
            h.chance[i] >= LIKELY -> Line("$word likely from ${h.clock(i)}", Sure.LIKELY)
            else -> Line("A chance of showers around ${h.clock(i)}", Sure.CHANCE)
        }
    }

    // ---- Schiarita: the dry gap between two spells of rain ------------------------------------------

    /** Hours [from] until [to]; [mostly] when one of them could still turn out wet. */
    data class Gap(val from: Int, val to: Int, val mostly: Boolean, val before: String, val after: String)

    private fun dry(h: Hours, i: Int) = h.chance[i] < CHANCE && !wet(h.code[i])
    private fun spell(h: Hours, i: Int, n: Int): Boolean {
        val mm = h.mm.getOrElse(i) { 0.0 }.takeIf { !it.isNaN() } ?: 0.0
        return h.chance[i] >= LIKELY || (mm >= 0.3 && h.chance[i] >= CHANCE) ||
            (h.chance[i] >= 40 && (wet(h.code[i]) || (i == n && wet(h.sky(i)))))
    }

    /**
     * The gap worth naming now, or null: at least two dry hours with rain on both sides, the spells within
     * twelve hours of each other and the later one within the glance. Daylight wins, then the most of it
     * left, then the longest, then the soonest.
     */
    fun gap(h: Hours, now: Long): Gap? {
        val n = h.at(now)
        if (n < 0) return null
        val size = h.chance.size
        val reach = minOf(n + GLANCE, size - 1)
        fun falls(i: Int) = if (snowy(h.code[i])) "snow" else "rain"
        val found = mutableListOf<Gap>()
        var i = 0
        while (i <= reach) {
            if (!dry(h, i)) { i++; continue }
            val a = i
            while (i < size && dry(h, i)) i++
            val b = i
            if (b <= n || b - a < 2) continue
            val after = (b..reach).firstOrNull { spell(h, it, n) } ?: continue
            val before = (a - 1 downTo 0).firstOrNull { spell(h, it, n) } ?: continue
            if (after - before > GLANCE) continue
            found += Gap(a, b, (a until b).maxOf { h.chance[it] } >= 20, falls(before), falls(after))
        }
        fun left(g: Gap) = maxOf(g.from, n) until g.to
        fun light(g: Gap) = left(g).count { h.day.getOrElse(it) { true } }
        return found.maxWithOrNull(compareBy<Gap>({ light(it) >= 2 }, { light(it) }, { left(it).count() }, { -it.from }))
    }

    /** Its words, longest first: a narrow widget draws the longest form that fits whole. */
    fun lines(h: Hours, g: Gap, now: Long): List<String> {
        val dry = if (g.mostly) "Mostly dry" else "Dry"
        val a = h.clock(g.from)
        val b = if (g.to % 24 == 0) "midnight" else h.clock(g.to)
        val day = if (g.from / 24 > h.at(now) / 24) " tomorrow" else ""
        val between = if (g.before == g.after) "between the ${g.after}" else "between the ${g.before} and the ${g.after}"
        return listOf("$dry $a to $b$day, $between", "$dry $a to $b$day", "$dry $a–$b")
    }
}
