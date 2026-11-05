package de.mvvroute.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import de.mvvroute.app.data.db.dao.GtfsCacheDao
import de.mvvroute.app.data.db.dao.LegTripCandidateDao
import de.mvvroute.app.data.db.dao.PreferredRouteDao
import de.mvvroute.app.data.db.entities.CalendarExceptionEntity
import de.mvvroute.app.data.db.entities.CalendarRuleEntity
import de.mvvroute.app.data.db.entities.FeedMetaEntity
import de.mvvroute.app.data.db.entities.LegEntity
import de.mvvroute.app.data.db.entities.LegTripCandidateEntity
import de.mvvroute.app.data.db.entities.LineColorEntity
import de.mvvroute.app.data.db.entities.PreferredRouteEntity
import de.mvvroute.app.data.db.entities.StationLineEntity
import de.mvvroute.app.data.db.entities.StationStopEntity

@Database(
    entities = [
        PreferredRouteEntity::class,
        LegEntity::class,
        LegTripCandidateEntity::class,
        CalendarRuleEntity::class,
        CalendarExceptionEntity::class,
        StationStopEntity::class,
        StationLineEntity::class,
        LineColorEntity::class,
        FeedMetaEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun preferredRouteDao(): PreferredRouteDao
    abstract fun legTripCandidateDao(): LegTripCandidateDao
    abstract fun gtfsCacheDao(): GtfsCacheDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "mvvroute.db")
                // This app isn't published yet - rather than hand-write migrations during active
                // iteration, a schema bump just re-downloads the timetable and asks for routes
                // again instead of crashing.
                .fallbackToDestructiveMigration()
                .build()
                .also { instance = it }
        }
    }
}
