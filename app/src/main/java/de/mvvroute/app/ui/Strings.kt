package de.mvvroute.app.ui

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes

/**
 * Text for ViewModels, which have no Context: messages are looked up in the app's current
 * language (see Settings > Language) when they're produced.
 */
fun interface Strings {
    fun get(@StringRes id: Int, vararg args: Any): String

    /** A count with the right singular or plural form ("1 route", "2 routes"). */
    fun quantity(@PluralsRes id: Int, count: Int): String = "#$id:$count"
}
