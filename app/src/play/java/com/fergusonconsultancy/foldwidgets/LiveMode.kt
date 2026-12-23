package com.fergusonconsultancy.foldwidgets

import android.content.Context

/** Google Play's version has no live mode: Play keeps accessibility services for accessibility tools. */
object LiveMode {
    const val AVAILABLE = false
    @Suppress("UNUSED_PARAMETER")
    fun enabled(c: Context) = false
}
