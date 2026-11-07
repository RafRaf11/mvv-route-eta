package de.mvvroute.app.domain.model

import java.time.DayOfWeek
import java.time.LocalDate

/** Mirrors a row of GTFS calendar.txt. */
data class CalendarRule(
    val serviceId: String,
    val weekdays: Set<DayOfWeek>,
    val startDate: LocalDate,
    val endDate: LocalDate,
)

/** Mirrors a row of GTFS calendar_dates.txt. exceptionType 1 = service added, 2 = service removed. */
data class CalendarException(
    val serviceId: String,
    val date: LocalDate,
    val added: Boolean,
)

/**
 * Resolves whether a GTFS service_id runs on a given calendar date, combining the weekly
 * pattern from calendar.txt with the explicit added/removed exceptions from calendar_dates.txt.
 * Per the GTFS spec, an exception always overrides the weekly pattern for that date.
 */
class ServiceCalendar(
    rules: List<CalendarRule>,
    exceptions: List<CalendarException>,
) {
    private val rulesByService: Map<String, CalendarRule> = rules.associateBy { it.serviceId }
    private val exceptionsByServiceAndDate: Map<Pair<String, LocalDate>, Boolean> =
        exceptions.associate { (it.serviceId to it.date) to it.added }

    /** The last date anything in the timetable runs on - where the downloaded feed ends. */
    val lastDate: LocalDate? = (rules.map { it.endDate } + exceptions.filter { it.added }.map { it.date }).maxOrNull()

    fun isActiveOn(serviceId: String, date: LocalDate): Boolean {
        exceptionsByServiceAndDate[serviceId to date]?.let { return it }
        val rule = rulesByService[serviceId] ?: return false
        if (date.isBefore(rule.startDate) || date.isAfter(rule.endDate)) return false
        return rule.weekdays.contains(date.dayOfWeek)
    }

    companion object {
        fun weekdaysFromGtfsRow(
            monday: Boolean,
            tuesday: Boolean,
            wednesday: Boolean,
            thursday: Boolean,
            friday: Boolean,
            saturday: Boolean,
            sunday: Boolean,
        ): Set<DayOfWeek> = buildSet {
            if (monday) add(DayOfWeek.MONDAY)
            if (tuesday) add(DayOfWeek.TUESDAY)
            if (wednesday) add(DayOfWeek.WEDNESDAY)
            if (thursday) add(DayOfWeek.THURSDAY)
            if (friday) add(DayOfWeek.FRIDAY)
            if (saturday) add(DayOfWeek.SATURDAY)
            if (sunday) add(DayOfWeek.SUNDAY)
        }
    }
}
