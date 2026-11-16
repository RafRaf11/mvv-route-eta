package de.mvvroute.app.data.repository

import de.mvvroute.app.data.db.dao.LegDelayObservationDao
import de.mvvroute.app.data.db.entities.LegDelayObservationEntity
import de.mvvroute.app.domain.model.DelayObservation
import de.mvvroute.app.domain.model.PreferredRoute
import de.mvvroute.app.domain.model.RouteEstimate
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import kotlin.math.abs

/**
 * Only departures this close to the present are recorded. Further ahead the live delay is still
 * a forecast and would be rewritten several times over before the train actually left, so it
 * would say more about how early the app was opened than about how punctual the line is.
 */
internal const val DELAY_RECORD_WINDOW_MINUTES = 30L

/** How long observations are kept. Older ones describe a timetable that has since changed. */
internal const val DELAY_RETENTION_DAYS = 120L

/**
 * The locally recorded history of how late a route's legs actually were.
 *
 * Everything here is a by-product of live data the app fetched anyway for an estimate: nothing
 * extra is requested, and nothing leaves the device.
 */
class DelayHistoryRepository(private val dao: LegDelayObservationDao) {

    /**
     * Records what [estimate]'s live data says about each leg's departure, for the legs whose
     * departure is within [DELAY_RECORD_WINDOW_MINUTES] of [now]. Legs without live data are
     * skipped - "nothing known" is not an observation of punctuality.
     *
     * Departures the engine skipped because live data called them cancelled are recorded too:
     * a cancellation is the most useful thing this history can remember.
     */
    suspend fun record(estimate: RouteEstimate, now: LocalDateTime) {
        val observedAt = now.atZone(MUNICH_ZONE).toInstant().toEpochMilli()
        val rows = mutableListOf<LegDelayObservationEntity>()
        for (legEstimate in estimate.legEstimates) {
            val legId = legEstimate.leg.id
            // An alternative's legs and unsaved drafts have no row to hang an observation on.
            if (legId == 0L) continue
            for (cancelled in legEstimate.cancelledDeparturesSkipped) {
                if (!withinWindow(cancelled, now)) continue
                rows += row(legId, legEstimate.line, cancelled, 0, cancelled = true, observedAt)
            }
            val delay = legEstimate.liveDelayMinutes ?: continue
            if (!withinWindow(legEstimate.scheduledDeparture, now)) continue
            rows += row(legId, legEstimate.line, legEstimate.scheduledDeparture, delay, cancelled = false, observedAt)
        }
        if (rows.isEmpty()) return
        dao.upsert(rows)
        dao.deleteObservedBefore(observedAt - Duration.ofDays(DELAY_RETENTION_DAYS).toMillis())
    }

    /** Everything recorded for [route]'s legs, most recent departure first. */
    suspend fun observationsFor(route: PreferredRoute): List<DelayObservation> {
        val legIds = route.legs.map { it.id }.filter { it != 0L }
        if (legIds.isEmpty()) return emptyList()
        return dao.forLegs(legIds).map { it.toDomain() }
    }

    suspend fun clear() = dao.deleteAll()

    suspend fun count(): Int = dao.count()

    private fun withinWindow(departure: LocalDateTime, now: LocalDateTime): Boolean =
        abs(Duration.between(now, departure).toMinutes()) <= DELAY_RECORD_WINDOW_MINUTES

    private fun row(
        legId: Long,
        line: String,
        departure: LocalDateTime,
        delayMinutes: Int,
        cancelled: Boolean,
        observedAt: Long,
    ) = LegDelayObservationEntity(
        legId = legId,
        lineShortName = line,
        scheduledDepartureEpochMillis = departure.atZone(MUNICH_ZONE).toInstant().toEpochMilli(),
        delayMinutes = delayMinutes,
        cancelled = cancelled,
        observedAtEpochMillis = observedAt,
    )
}

private fun LegDelayObservationEntity.toDomain() = DelayObservation(
    legId = legId,
    line = lineShortName,
    scheduledDeparture = LocalDateTime.ofInstant(Instant.ofEpochMilli(scheduledDepartureEpochMillis), MUNICH_ZONE),
    delayMinutes = delayMinutes,
    cancelled = cancelled,
)
