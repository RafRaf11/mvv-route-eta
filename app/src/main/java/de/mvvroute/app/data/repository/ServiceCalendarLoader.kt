package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.GtfsCacheDao
import de.mvvroute.app.domain.model.CalendarException
import de.mvvroute.app.domain.model.CalendarRule
import de.mvvroute.app.domain.model.ServiceCalendar
import java.time.DayOfWeek
import java.time.LocalDate

/** Loads the cached GTFS calendar (rules + exceptions) into a ready-to-query [ServiceCalendar]. */
suspend fun loadServiceCalendar(cacheDao: GtfsCacheDao): ServiceCalendar {
    val rules = cacheDao.allCalendarRules().map { e ->
        CalendarRule(
            serviceId = e.serviceId,
            weekdays = buildSet {
                if (e.monday) add(DayOfWeek.MONDAY)
                if (e.tuesday) add(DayOfWeek.TUESDAY)
                if (e.wednesday) add(DayOfWeek.WEDNESDAY)
                if (e.thursday) add(DayOfWeek.THURSDAY)
                if (e.friday) add(DayOfWeek.FRIDAY)
                if (e.saturday) add(DayOfWeek.SATURDAY)
                if (e.sunday) add(DayOfWeek.SUNDAY)
            },
            startDate = LocalDate.ofEpochDay(e.startDateEpochDay),
            endDate = LocalDate.ofEpochDay(e.endDateEpochDay),
        )
    }
    val exceptions = cacheDao.allCalendarExceptions().map { e ->
        CalendarException(
            serviceId = e.serviceId,
            date = LocalDate.ofEpochDay(e.dateEpochDay),
            added = e.added,
        )
    }
    return ServiceCalendar(rules, exceptions)
}
