package com.fergusonconsultancy.foldwidgets

import android.content.Context
import android.graphics.Typeface

import com.cerniera.kit.Kit

/**
 * The family's palette and type, from the Kit (Cerniera's shared design system, 12 Nov 2026):
 * smoked green-black, ivory ink, champagne for what is chosen. Italiana names things; Jost does
 * everything else. Fold Widgets always draws in the Visconti (night) tokens: it never calls
 * Kit.follow, because widgets are drawn in the background and their finishes set their own light.
 * IRON and BRONZE are the pack's own, for its finishes.
 */
object Palette {
    val GROUND get() = Kit.GROUND
    val SURFACE get() = Kit.SURFACE
    val RAISED get() = Kit.RAISED
    val HAIRLINE get() = Kit.HAIRLINE
    val IVORY get() = Kit.INK
    val MUTED get() = Kit.MUTED
    val CHAMPAGNE get() = Kit.CHAMPAGNE
    val ROSSO get() = Kit.ROSSO
    val GOOD get() = Kit.GOOD
    val WARN get() = Kit.WARN
    const val IRON = 0xFF16191A.toInt()
    const val BRONZE = 0xFF7A5A28.toInt()
}

/** Italiana and Jost, from the Kit. */
object Type {
    fun display(c: Context): Typeface = Kit.display(c)
    fun sans(c: Context, weight: Int = 400): Typeface = Kit.sans(c, weight)
}
