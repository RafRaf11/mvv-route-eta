package de.mvvroute.app.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The first schema version whose data is kept on upgrade. Versions before it come from early
 * development, have no migrations, and are still rebuilt from scratch.
 */
const val FIRST_MIGRATED_VERSION = 4

/**
 * Every schema step from [FIRST_MIGRATED_VERSION] up to [AppDatabase.SCHEMA_VERSION].
 *
 * To change the schema:
 * 1. Change the entities and bump [AppDatabase.SCHEMA_VERSION].
 * 2. Build once: Room writes `app/schemas/.../<new version>.json`. Commit it.
 * 3. Add a migration here, e.g.
 *    ```
 *    val MIGRATION_4_5 = object : Migration(4, 5) {
 *        override fun migrate(db: SupportSQLiteDatabase) {
 *            db.execSQL("ALTER TABLE preferred_routes ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
 *        }
 *    }
 *    ```
 *    and list it in [ALL_MIGRATIONS]. The exact table/column SQL is in the new schema JSON.
 * 4. `MigrationsTest` (unit) fails until every step has a migration; `MigrationTest`
 *    (instrumented, on a device) checks the migrated schema matches what Room expects.
 */
/** 4 -> 5: favourites. Every existing route starts unpinned. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE preferred_routes ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
    }
}

/** Column definitions added by [MIGRATION_5_6], for one side ("start" or "finish"). */
private fun endpointColumns(side: String) = listOf(
    "${side}Label TEXT",
    "${side}Lat REAL",
    "${side}Lon REAL",
    "${side}WalkMinutes INTEGER",
    "${side}WalkMetres INTEGER",
    "${side}WalkRouted INTEGER",
    "${side}WalkStopId TEXT",
)

/** 5 -> 6: optional start and finish addresses. Existing routes have neither. */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        for (column in endpointColumns("start") + endpointColumns("finish")) {
            db.execSQL("ALTER TABLE preferred_routes ADD COLUMN $column")
        }
    }
}

/** 6 -> 7: saved places ("Home", "Work"). Starts empty. */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `saved_places` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`name` TEXT NOT NULL, `address` TEXT NOT NULL, `lat` REAL NOT NULL, `lon` REAL NOT NULL)",
        )
    }
}

/**
 * 7 -> 8: a leg can accept several lines for the same hop, and a candidate trip records which
 * line it runs. Existing legs keep exactly their one line; existing candidates get an empty
 * line name, which reads as "whatever the leg says" until the next GTFS sync refills them.
 */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE legs ADD COLUMN extraLines TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE leg_trip_candidates ADD COLUMN lineShortName TEXT NOT NULL DEFAULT ''")
    }
}

/**
 * 8 -> 9: the recorded delay history. Starts empty; every row is written from live data the app
 * had already fetched, and the table is dropped with its leg.
 */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `leg_delay_observations` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `legId` INTEGER NOT NULL, " +
                "`lineShortName` TEXT NOT NULL, `scheduledDepartureEpochMillis` INTEGER NOT NULL, " +
                "`delayMinutes` INTEGER NOT NULL, `cancelled` INTEGER NOT NULL, " +
                "`observedAtEpochMillis` INTEGER NOT NULL, " +
                "FOREIGN KEY(`legId`) REFERENCES `legs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_leg_delay_observations_legId` ON `leg_delay_observations` (`legId`)")
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS " +
                "`index_leg_delay_observations_legId_scheduledDepartureEpochMillis` " +
                "ON `leg_delay_observations` (`legId`, `scheduledDepartureEpochMillis`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_leg_delay_observations_observedAtEpochMillis` " +
                "ON `leg_delay_observations` (`observedAtEpochMillis`)",
        )
    }
}

// Declared last: top-level vals initialise in file order, so this must follow every migration.
val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9)
