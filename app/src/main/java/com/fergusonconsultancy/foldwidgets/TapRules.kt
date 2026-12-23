package com.fergusonconsultancy.foldwidgets

import android.content.Context
import android.content.Intent

/**
 * What a tap on a widget may open (23 Dec 2026). A widget's intents pass through the launcher, which
 * fills in where the touch landed, so they can't be sealed (Widgets.pendingFor). TapActivity then
 * starts what they carry as Fold Widgets, so it starts only these: the calendar, an app's own front
 * door, Android's page for music access, and this app's settings. Never one that hands on access to files.
 */
object TapRules {
    private const val GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION

    fun allowed(c: Context, i: Intent): Boolean = i.selector == null && i.clipData == null &&
        allowed(c.packageName, i.action, i.data?.scheme, i.data?.authority, i.component?.packageName, i.component?.className,
            i.hasCategory(Intent.CATEGORY_LAUNCHER) || i.hasCategory(Intent.CATEGORY_INFO), i.flags)

    /** The rule itself, on plain values so it is tested on the JVM. */
    fun allowed(own: String, action: String?, scheme: String?, authority: String?, pkg: String?, cls: String?, launcher: Boolean, flags: Int): Boolean {
        if (flags and GRANTS != 0) return false
        if (pkg == own) return cls == "$own.SettingsActivity"
        return when (action) {
            "android.intent.action.VIEW" -> pkg == null && scheme == "content" && authority == "com.android.calendar"
            "android.intent.action.MAIN" -> pkg != null && launcher && scheme == null
            "android.settings.NOTIFICATION_LISTENER_DETAIL_SETTINGS" -> pkg == null && scheme == null
            else -> false
        }
    }
}
