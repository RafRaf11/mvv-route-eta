package de.mvvroute.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.mvvroute.app.data.preferences.AppLanguage
import de.mvvroute.app.data.preferences.AppLocale
import java.util.Locale

/** The language as the shared settings page wants it; [AppLocale] does the work. */
object Lang {
    /** "" for the phone's language, else "de" or "en". */
    var choice by mutableStateOf("")
        private set

    fun load(c: Context) { choice = AppLocale.current(c).tag ?: "" }

    fun choose(c: Context, tag: String) {
        if (tag == choice) return
        choice = tag
        AppLocale.set(c, AppLanguage.fromTag(tag))
        // Android 13+ recreates the screen itself; before that it's done here.
        if (!AppLocale.appliesEverywhereAtOnce) generateSequence(c) { (it as? ContextWrapper)?.baseContext }.firstNotNullOfOrNull { it as? Activity }?.recreate()
    }
}

/** The shared settings page brings its own few texts; everything else is in strings.xml. */
fun tr(en: String, de: String) = if (Locale.getDefault().language == "de") de else en
