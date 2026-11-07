package de.mvvroute.app.data.preferences

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.core.content.edit
import java.util.Locale

/** The app's language: the phone's (default), or English or German regardless of the phone. */
enum class AppLanguage(val tag: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    GERMAN("de"),
    ;

    companion object {
        fun fromTag(tag: String?): AppLanguage =
            entries.firstOrNull { it.tag != null && it.tag == tag?.substringBefore('-') } ?: SYSTEM
    }
}

/**
 * Sets and reads the app's language. On Android 13+ this is the system's per-app language
 * (`LocaleManager`): Android applies it to the whole app - widgets and notifications included -
 * and offers the same choice under the phone's "App languages". Older versions don't have that,
 * so the choice is stored here and applied by wrapping each Activity's and the Application's
 * context ([wrap]); there the Application picks it up at the next start.
 */
object AppLocale {
    private const val PREFS = "language"
    private const val KEY = "tag"

    fun current(context: Context): AppLanguage =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
            if (locales.isEmpty) AppLanguage.SYSTEM else AppLanguage.fromTag(locales[0].language)
        } else {
            AppLanguage.fromTag(storedTag(context))
        }

    fun set(context: Context, language: AppLanguage) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                language.tag?.let { LocaleList.forLanguageTags(it) } ?: LocaleList.getEmptyLocaleList()
        } else {
            prefs(context).edit { if (language.tag == null) remove(KEY) else putString(KEY, language.tag) }
        }
    }

    /** Whether a change shows at once everywhere (Android 13+), or partly only after a restart. */
    val appliesEverywhereAtOnce: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** [base] in the stored language, before Android 13; unchanged on 13+ and for "System". */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = storedTag(base) ?: return base
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val configuration = Configuration(base.resources.configuration).apply { setLocale(locale) }
        return base.createConfigurationContext(configuration)
    }

    private fun storedTag(context: Context): String? = prefs(context).getString(KEY, null)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
