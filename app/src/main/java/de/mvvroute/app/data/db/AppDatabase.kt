package de.mvvroute.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import de.mvvroute.app.data.db.dao.GtfsCacheDao
import de.mvvroute.app.data.db.dao.LegDelayObservationDao
import de.mvvroute.app.data.db.dao.LegTripCandidateDao
import de.mvvroute.app.data.db.dao.PreferredRouteDao
import de.mvvroute.app.data.db.dao.SavedPlaceDao
import de.mvvroute.app.data.db.entities.CalendarExceptionEntity
import de.mvvroute.app.data.db.entities.CalendarRuleEntity
import de.mvvroute.app.data.db.entities.FeedMetaEntity
import de.mvvroute.app.data.db.entities.LegDelayObservationEntity
import de.mvvroute.app.data.db.entities.LegEntity
import de.mvvroute.app.data.db.entities.LegTripCandidateEntity
import de.mvvroute.app.data.db.entities.LineColorEntity
import de.mvvroute.app.data.db.entities.PreferredRouteEntity
import de.mvvroute.app.data.db.entities.SavedPlaceEntity
import de.mvvroute.app.data.db.entities.StationLineEntity
import de.mvvroute.app.data.db.entities.StationStopEntity

@Database(
    entities = [
        PreferredRouteEntity::class,
        LegEntity::class,
        LegTripCandidateEntity::class,
        LegDelayObservationEntity::class,
        CalendarRuleEntity::class,
        CalendarExceptionEntity::class,
        StationStopEntity::class,
        StationLineEntity::class,
        LineColorEntity::class,
        FeedMetaEntity::class,
        SavedPlaceEntity::class,
    ],
    version = AppDatabase.SCHEMA_VERSION,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun preferredRouteDao(): PreferredRouteDao
    abstract fun legTripCandidateDao(): LegTripCandidateDao
    abstract fun gtfsCacheDao(): GtfsCacheDao
    abstract fun savedPlaceDao(): SavedPlaceDao
    abstract fun legDelayObservationDao(): LegDelayObservationDao

    companion object {
        /** Bump with every schema change, together with a migration in [ALL_MIGRATIONS]. */
        const val SCHEMA_VERSION = 9

        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "mvvroute.db")
                // Saved routes survive app updates: every schema change from v4 on ships with a
                // migration (see Migrations.kt). Only pre-v4 development databases, which have no
                // migrations, are still rebuilt - and a downgrade, which can't be migrated.
                .addMigrations(*ALL_MIGRATIONS)
                .fallbackToDestructiveMigrationFrom(true, *(1 until FIRST_MIGRATED_VERSION).toList().toIntArray())
                .fallbackToDestructiveMigrationOnDowngrade(true)
                .build()
                .also { instance = it }
        }
    }
}
