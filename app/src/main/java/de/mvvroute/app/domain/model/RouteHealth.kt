package de.mvvroute.app.domain.model

import java.time.LocalDate

/**
 * A saved leg whose line won't keep running as it does today - e.g. a construction shuttle
 * ("U", Goetheplatz - Implerstraße) that is only in the timetable until 26 Nov, or runs
 * hardly at all on some days of the week.
 */
data class LegServiceNotice(
    val legIndex: Int,
    val line: String,
    val boardStopName: String,
    val alightStopName: String,
    /** The last day the leg has any trip, when that's well before the timetable ends; null otherwise. */
    val endsOn: LocalDate? = null,
    /** True when the timetable has no trip for this leg at all from today on. */
    val noTrips: Boolean = false,
    /** Days of the coming week with no trips, or far fewer than the busiest day. */
    val thinDays: List<LocalDate> = emptyList(),
)

/**
 * Checks a saved route's legs against the timetable, so the app can say "this route will stop
 * working" before it does. Uses only what's already stored per leg (its trips' service ids) and
 * the service calendar - no file reading.
 */
object RouteHealth {
    /** How far ahead an end of service is worth mentioning. */
    private const val HORIZON_DAYS = 60L
    /** The days checked for thin service. */
    private const val WEEK = 7L
    /** A day with less than this share of the busiest day's trips counts as thin. */
    private const val THIN_SHARE = 0.25
    private val WEEKEND = setOf(java.time.DayOfWeek.SATURDAY, java.time.DayOfWeek.SUNDAY)

    fun check(
        legs: List<Leg>,
        candidatesByLeg: Map<Leg, List<LegTripCandidate>>,
        calendar: ServiceCalendar,
        today: LocalDate,
    ): List<LegServiceNotice> {
        val feedEnd = calendar.lastDate ?: return emptyList()
        val horizonEnd = minOf(feedEnd, today.plusDays(HORIZON_DAYS - 1))
        return legs.mapIndexedNotNull { index, leg ->
            val candidates = candidatesByLeg[leg].orEmpty()
            // Trips per date, for the dates that matter: the coming week, and up to the horizon.
            fun tripsOn(date: LocalDate) = candidates.count { calendar.isActiveOn(it.serviceId, date) }
            val services = candidates.map { it.serviceId }.toSet()
            val lastActive = generateSequence(horizonEnd) { it.minusDays(1) }
                .takeWhile { !it.isBefore(today) }
                .firstOrNull { date -> services.any { calendar.isActiveOn(it, date) } }

            val notice = LegServiceNotice(index, leg.lineShortName, leg.boardStopName, leg.alightStopName)
            if (lastActive == null) return@mapIndexedNotNull notice.copy(noTrips = true)

            // Only an end clearly before the timetable's own end means the line stops; the feed
            // simply ending is no news.
            // Nor is an end shared by much of the timetable: that's the next timetable period not
            // being published yet (the December change), which "Plan again" couldn't fix.
            val endsOn = lastActive.takeIf { it.isBefore(horizonEnd.minusDays(1)) && !calendar.isCommonEnd(it) }
            val week = (0 until WEEK).map { today.plusDays(it) }.filter { !it.isAfter(lastActive) }
            val counts = week.associateWith(::tripsOn)
            val busiest = counts.values.maxOrNull() ?: 0
            val thin = counts.filter { (_, count) -> count < busiest * THIN_SHARE }.keys.sorted()
            // A line that keeps running and is only thin at the weekend is just a weekday line -
            // plenty of buses - and not worth a warning every week.
            val worthMentioning = thin.filter { endsOn != null || it.dayOfWeek !in WEEKEND }

            if (endsOn == null && worthMentioning.isEmpty()) null else notice.copy(endsOn = endsOn, thinDays = worthMentioning)
        }
    }
}
