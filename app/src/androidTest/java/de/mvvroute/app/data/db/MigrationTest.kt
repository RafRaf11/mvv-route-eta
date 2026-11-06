package de.mvvroute.app.data.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On a device or emulator: creates a database at [FIRST_MIGRATED_VERSION], runs every migration,
 * and checks the result against the schema Room expects for the current version.
 * Run with `./gradlew :app:connectedDebugAndroidTest`.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val dbName = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test
    fun migratesAllTheWayToCurrent() {
        helper.createDatabase(dbName, FIRST_MIGRATED_VERSION).apply {
            execSQL("INSERT INTO preferred_routes (id, name, position) VALUES (1, 'Home', 0)")
            close()
        }
        helper.runMigrationsAndValidate(dbName, AppDatabase.SCHEMA_VERSION, true, *ALL_MIGRATIONS)

        // And the real app can open it with its own configuration.
        Room.databaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
            dbName,
        ).addMigrations(*ALL_MIGRATIONS).build().apply {
            openHelper.writableDatabase
            close()
        }
    }
}
