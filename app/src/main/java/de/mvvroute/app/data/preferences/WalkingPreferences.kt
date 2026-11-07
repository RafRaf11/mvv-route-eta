package de.mvvroute.app.data.preferences

import android.content.Context
import androidx.core.content.edit
import de.mvvroute.app.domain.model.WalkingPace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The walking pace chosen in Settings; also kept in [WalkingPace.current] for the estimate code. */
class WalkingPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("walking", Context.MODE_PRIVATE)

    private val _pace = MutableStateFlow(read())
    val pace: StateFlow<WalkingPace> = _pace

    init {
        WalkingPace.current = _pace.value
    }

    fun setPace(pace: WalkingPace) {
        prefs.edit { putString(KEY, pace.name) }
        WalkingPace.current = pace
        _pace.value = pace
    }

    private fun read(): WalkingPace =
        prefs.getString(KEY, null)?.let { stored -> WalkingPace.entries.firstOrNull { it.name == stored } } ?: WalkingPace.NORMAL

    private companion object {
        const val KEY = "pace"
    }
}
