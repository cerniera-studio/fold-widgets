package com.fergusonconsultancy.foldwidgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Readying for Google Play (23 Dec 2026): when the weather is fetched, and what a tap may open. */
class PlayTest {
    private val min = 60_000L

    @Test fun theSamePlaceIsAskedForEveryQuarterHourAtMost() {
        assertTrue(FetchRules.due(100 * min, "a", null, 0, 0))
        assertFalse(FetchRules.due(114 * min, "a", "a", 100 * min, 0))
        assertTrue(FetchRules.due(115 * min, "a", "a", 100 * min, 0))
        assertTrue(FetchRules.due(101 * min, "b", "a", 100 * min, 0))      // a new place: at once
        assertTrue(FetchRules.due(50 * min, "a", "a", 100 * min, 0))       // the clock was set back
    }

    @Test fun aBusyServerIsLeftAloneLongerEachTime() {
        assertEquals(listOf(5L, 10L, 20L, 40L, 60L, 60L), (0..5).map { FetchRules.backoff(it, null) / min })
        assertEquals(30L, FetchRules.backoff(0, 1800) / min)
        assertEquals(120L, FetchRules.backoff(0, 999_999) / min)
        assertFalse(FetchRules.due(100 * min, "b", "a", 0, 103 * min))
        assertTrue(FetchRules.due(100 * min, "a", "a", 0, 900 * min))      // a retry time no refusal could have set
        assertTrue(HttpError(429).busy); assertTrue(HttpError(503).busy)
        assertTrue(HttpError(400).refusedAsk); assertFalse(HttpError(429).refusedAsk)
    }

    private val own = "com.fergusonconsultancy.foldwidgets"
    private fun tap(action: String?, scheme: String? = null, authority: String? = null, pkg: String? = null, cls: String? = null, launcher: Boolean = false, flags: Int = 0) =
        TapRules.allowed(own, action, scheme, authority, pkg, cls, launcher, flags)

    @Test fun aTapOpensWhatTheWidgetsOpen() {
        assertTrue(tap("android.intent.action.VIEW", "content", "com.android.calendar"))
        assertTrue(tap("android.intent.action.MAIN", pkg = "com.spotify.music", cls = "x.Main", launcher = true))
        assertTrue(tap("android.settings.NOTIFICATION_LISTENER_DETAIL_SETTINGS"))
        assertTrue(tap(null, pkg = own, cls = "$own.SettingsActivity"))
    }

    @Test fun aTapOpensNothingElse() {
        assertFalse(tap("android.intent.action.VIEW", "content", "com.android.contacts"))
        assertFalse(tap("android.intent.action.VIEW", "https", "example.com"))
        assertFalse(tap("android.intent.action.VIEW", "content", "com.android.calendar", flags = 1))   // hands on access
        assertFalse(tap("android.intent.action.MAIN", pkg = "com.other", cls = "x.Hidden"))
        assertFalse(tap("android.intent.action.CALL", "tel"))
        assertFalse(tap(null, pkg = own, cls = "$own.ConfigureActivity"))
        assertFalse(tap(null))
    }
}
