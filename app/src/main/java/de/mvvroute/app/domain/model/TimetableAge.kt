package de.mvvroute.app.domain.model

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** How current the downloaded timetable is, for Settings and a warning on the estimate screen. */
data class TimetableAge(
    /** Whole days since it was downloaded (0 = today). */
    val daysSinceDownload: Long,
    /** Days until its last valid day; negative once it has run out. */
    val daysLeft: Long,
    val endDate: LocalDate,
) {
    enum class Status { CURRENT, ENDING_SOON, EXPIRED }

    val status: Status
        get() = when {
            daysLeft < 0 -> Status.EXPIRED
            daysLeft < ENDING_SOON_DAYS -> Status.ENDING_SOON
            else -> Status.CURRENT
        }

    companion object {
        /** Warn this many days before the feed's last valid day. */
        const val ENDING_SOON_DAYS = 7

        fun of(downloadedOn: LocalDate, endDate: LocalDate, today: LocalDate) = TimetableAge(
            daysSinceDownload = ChronoUnit.DAYS.between(downloadedOn, today).coerceAtLeast(0),
            daysLeft = ChronoUnit.DAYS.between(today, endDate),
            endDate = endDate,
        )
    }
}
