package com.fergusonconsultancy.foldwidgets

/** A server's refusal: its code, and how many seconds it asks to be left alone. */
class HttpError(val code: Int, val retryAfter: Long? = null) : java.io.IOException("HTTP $code") {
    /** Too many requests, or the server itself failing: wait before asking again. */
    val busy get() = code == 429 || code >= 500
    /** It understood and won't answer this question: a simpler one may work. */
    val refusedAsk get() = code in 400..499 && code != 429
}

/** When the weather may be asked for (23 Dec 2026). Pure, so it is tested on the JVM. */
object FetchRules {
    const val TTL = 15 * 60_000L
    private const val FIRST = 5 * 60_000L
    private const val MOST = 60 * 60_000L

    /** Whether to fetch [key] (a place's coordinates): not within [TTL] of its last answer, nor before [retryAt]. */
    fun due(now: Long, key: String, lastKey: String?, lastAt: Long, retryAt: Long): Boolean {
        // A clock set back must not stop the weather until it catches up
        if (now < retryAt && retryAt - now <= MOST * 2) return false
        return key != lastKey || now - lastAt !in 0 until TTL
    }

    /** How long to wait after the [fails]th refusal in a row (from 0): 5, 10, 20, 40, then 60 minutes, or longer if asked, to two hours. */
    fun backoff(fails: Int, retryAfterSeconds: Long?): Long =
        maxOf(minOf(FIRST shl fails.coerceIn(0, 4), MOST), minOf((retryAfterSeconds ?: 0L) * 1000, MOST * 2))
}
