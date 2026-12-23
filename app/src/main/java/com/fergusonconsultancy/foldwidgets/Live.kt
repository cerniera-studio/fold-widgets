package com.fergusonconsultancy.foldwidgets

import android.content.Context

/**
 * What live mode has seen, kept apart from the service that sees it (23 Dec 2026). The service and
 * its accessibility permission belong to the version Officina installs (src/sideload); Google Play's
 * version is built without them (src/play), so there this stays empty and each widget learns its
 * place from taps alone.
 */
object Live {

    /** Where the launcher has the wallpaper for one widget's page, and how it has tinted it. */
    data class View(val ox: Float, val oy: Float, val scale: Float, val gain: FloatArray, val screenW: Int, val screenH: Int) {
        fun encode() = listOf(ox, oy, scale, gain[0], gain[1], gain[2], screenW, screenH).joinToString(",")
        companion object {
            fun decode(s: String?): View? = runCatching {
                val p = s!!.split(",")
                View(p[0].toFloat(), p[1].toFloat(), p[2].toFloat(), floatArrayOf(p[3].toFloat(), p[4].toFloat(), p[5].toFloat()), p[6].toInt(), p[7].toInt())
            }.getOrNull()
        }
    }

    fun viewOf(c: Context, id: Int): View? = View.decode(Prefs.of(c).getString("live_$id", null))

    fun note(c: Context, s: String) { Prefs.of(c).edit().putString("live_note", s).apply(); android.util.Log.i("FoldWidgets", s) }
    fun lastNote(c: Context): String? = Prefs.of(c).getString("live_note", null)
}
