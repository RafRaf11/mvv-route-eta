package de.mvvroute.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import de.mvvroute.app.data.db.entities.CalendarExceptionEntity
import de.mvvroute.app.data.db.entities.CalendarRuleEntity
import de.mvvroute.app.data.db.entities.FeedMetaEntity
import de.mvvroute.app.data.db.entities.LineColorEntity
import de.mvvroute.app.data.db.entities.StationLineEntity
import de.mvvroute.app.data.db.entities.StationStopEntity

@Dao
interface GtfsCacheDao {

    @Query("DELETE FROM calendar_rules")
    suspend fun clearCalendarRules()

    @Insert
    suspend fun insertCalendarRules(rules: List<CalendarRuleEntity>)

    @Query("SELECT * FROM calendar_rules")
    suspend fun allCalendarRules(): List<CalendarRuleEntity>

    @Query("DELETE FROM calendar_exceptions")
    suspend fun clearCalendarExceptions()

    @Insert
    suspend fun insertCalendarExceptions(exceptions: List<CalendarExceptionEntity>)

    @Query("SELECT * FROM calendar_exceptions")
    suspend fun allCalendarExceptions(): List<CalendarExceptionEntity>

    @Transaction
    suspend fun replaceCalendar(rules: List<CalendarRuleEntity>, exceptions: List<CalendarExceptionEntity>) {
        clearCalendarRules()
        insertCalendarRules(rules)
        clearCalendarExceptions()
        insertCalendarExceptions(exceptions)
    }

    @Query("DELETE FROM station_stops")
    suspend fun clearStations()

    @Insert
    suspend fun insertStations(stations: List<StationStopEntity>)

    @Transaction
    suspend fun replaceStations(stations: List<StationStopEntity>) {
        clearStations()
        insertStations(stations)
    }

    // Generous on purpose: the results are ranked afterwards (SearchRanking), and an alphabetical
    // cut here would drop Munich's stop behind other towns' stops of the same name.
    @Query("SELECT * FROM station_stops WHERE name LIKE '%' || :query || '%' ORDER BY name ASC LIMIT 400")
    suspend fun searchStations(query: String): List<StationStopEntity>

    @Query("SELECT name FROM station_stops WHERE stationId = :stationId")
    suspend fun stationName(stationId: String): String?

    @Query("SELECT * FROM station_stops WHERE stationId = :stationId")
    suspend fun station(stationId: String): StationStopEntity?

    @Query("DELETE FROM station_lines")
    suspend fun clearStationLines()

    @Insert
    suspend fun insertStationLines(lines: List<StationLineEntity>)

    @Transaction
    suspend fun replaceStationLines(lines: List<StationLineEntity>) {
        clearStationLines()
        insertStationLines(lines)
    }

    @Query("SELECT lineShortName FROM station_lines WHERE stationId = :stationId ORDER BY lineShortName ASC")
    suspend fun linesForStation(stationId: String): List<String>

    @Query("DELETE FROM line_colors")
    suspend fun clearLineColors()

    @Insert
    suspend fun insertLineColors(colors: List<LineColorEntity>)

    @Transaction
    suspend fun replaceLineColors(colors: List<LineColorEntity>) {
        clearLineColors()
        insertLineColors(colors)
    }

    @Query("SELECT * FROM line_colors")
    suspend fun allLineColors(): List<LineColorEntity>

    @Query("DELETE FROM feed_meta")
    suspend fun clearFeedMeta()

    @Insert
    suspend fun insertFeedMeta(meta: FeedMetaEntity)

    @Query("SELECT * FROM feed_meta WHERE id = 0")
    suspend fun getFeedMeta(): FeedMetaEntity?

    @Transaction
    suspend fun replaceFeedMeta(meta: FeedMetaEntity) {
        clearFeedMeta()
        insertFeedMeta(meta)
    }
}
