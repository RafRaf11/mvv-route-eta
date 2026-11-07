package de.mvvroute.app.domain.model

import kotlin.math.ceil

/** How fast the user walks, relative to the average pace MVG's walk times and 1.1 m/s assume. */
enum class WalkingPace(val factor: Double) {
    SLOW(0.7),
    RELAXED(0.85),
    NORMAL(1.0),
    BRISK(1.2),
    ;

    /** [minutes] at the average pace, at this pace: rounded up, never less than one. */
    fun scale(minutes: Int): Int =
        if (this == NORMAL || minutes <= 0) minutes else ceil(minutes / factor).toInt().coerceAtLeast(1)

    companion object {
        /**
         * The user's pace, set from Settings at app start and when it changes. Walk times are
         * stored at the average pace and scaled when read, so changing it needs no re-measuring.
         */
        @Volatile var current: WalkingPace = NORMAL
    }
}
