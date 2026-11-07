package de.mvvroute.app.alerts

import de.mvvroute.app.data.repository.MUNICH_ZONE
import de.mvvroute.app.domain.model.PreferredRoute
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

/** When a repeating alert fires next: for the first connection at or after [departure]. */
data class CommuteOccurrence(val departure: LocalDateTime, val notifyAt: LocalDateTime)

/**
 * The scheduling rule for repeating alerts ("every weekday, 10 min before I have to leave for
 * the first train after 07:30"), kept free of Android so it can be tested.
 *
 * No timetable lookup: the next day's alert is armed for that day's [time] minus the minutes
 * needed before it (lead, walk, boarding buffer). When it fires, [DepartureAlertReceiver] checks
 * the real connection with live data and quietly moves itself later if the train leaves later -
 * so a lookup here would only cost time inside a broadcast that has about ten seconds.
 */
object CommuteSchedule {
    /** How many days ahead to look - one full week plus today. */
    private const val DAYS_AHEAD = 8L

    /**
     * The first chosen day, from [now]'s date on, whose [time] is no earlier than [notBefore]
     * and whose notification time - [time] minus [minutesBefore] - is still ahead of [now].
     */
    fun next(
        days: Set<DayOfWeek>,
        time: LocalTime,
        minutesBefore: Int,
        now: LocalDateTime,
        notBefore: LocalDateTime = now,
    ): CommuteOccurrence? {
        if (days.isEmpty()) return null
        for (offset in 0 until DAYS_AHEAD) {
            val date = now.toLocalDate().plusDays(offset)
            if (date.dayOfWeek !in days) continue
            val departure = date.atTime(time)
            if (departure.isBefore(notBefore)) continue
            val notifyAt = departure.minusMinutes(minutesBefore.toLong())
            if (!notifyAt.isAfter(now)) continue
            return CommuteOccurrence(departure, notifyAt)
        }
        return null
    }

    /** Minutes before the train an alert for [route] fires: lead, plus the walk and buffer with a start address. */
    fun minutesBefore(route: PreferredRoute, leadMinutes: Int): Int {
        val first = route.legs.firstOrNull() ?: return leadMinutes
        val walk = route.start?.walkMinutesFor(first.boardStopId) ?: return leadMinutes
        return leadMinutes + walk + first.minTransferMinutes
    }

    /** "Mon–Fri", "Sat, Sun", "Every day" style summary via [dayName]. */
    fun describeDays(days: Set<DayOfWeek>, dayName: (DayOfWeek) -> String, everyDay: String): String {
        if (days.size == 7) return everyDay
        val sorted = days.sorted()
        // A single unbroken run of three or more days reads better as a range.
        val isRun = sorted.size >= 3 && sorted.zipWithNext().all { (a, b) -> b.value == a.value + 1 }
        return if (isRun) "${dayName(sorted.first())}–${dayName(sorted.last())}" else sorted.joinToString(", ") { dayName(it) }
    }
}

object RecurringAlerts {
    /**
     * [alert] armed for its next occurrence leaving no earlier than [notBefore], or null when
     * the coming week has none (no days chosen). The trips aren't known until it fires, so
     * [DepartureAlert.tripIds] is left empty - which also means "don't report a changed
     * connection" for this occurrence.
     */
    fun nextOf(
        alert: DepartureAlert,
        route: PreferredRoute,
        now: LocalDateTime = LocalDateTime.now(MUNICH_ZONE),
        notBefore: LocalDateTime = now,
    ): DepartureAlert? {
        val time = alert.repeatTime ?: return null
        val occurrence = CommuteSchedule.next(
            days = alert.repeatDaysOfWeek,
            time = time,
            minutesBefore = CommuteSchedule.minutesBefore(route, alert.leadMinutes),
            now = now,
            notBefore = notBefore,
        ) ?: return null
        return alert.copy(
            routeName = route.name,
            departureEpochMillis = occurrence.departure.atZone(MUNICH_ZONE).toInstant().toEpochMilli(),
            tripIds = emptyList(),
            notifyAtEpochMillis = occurrence.notifyAt.atZone(MUNICH_ZONE).toInstant().toEpochMilli(),
        )
    }
}
