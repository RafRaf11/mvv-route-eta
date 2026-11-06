package de.mvvroute.app.data.db

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Catches the mistake that would wipe users' saved routes: bumping the schema without a
 * migration (Room would refuse to open the database and crash instead).
 */
class MigrationsTest {
    private val schemaDir = File("schemas/de.mvvroute.app.data.db.AppDatabase")

    @Test
    fun `current schema version has an exported schema file`() {
        val file = File(schemaDir, "${AppDatabase.SCHEMA_VERSION}.json")
        assertTrue("Missing ${file.path} - build once so Room exports it, then commit it", file.isFile)
    }

    @Test
    fun `every version from the first migrated one up to the current has a migration`() {
        for (version in FIRST_MIGRATED_VERSION until AppDatabase.SCHEMA_VERSION) {
            if (ALL_MIGRATIONS.none { it.startVersion == version && it.endVersion == version + 1 }) {
                fail("No migration from $version to ${version + 1}: add one to ALL_MIGRATIONS in Migrations.kt")
            }
        }
    }

    @Test
    fun `migrations only cover versions that are kept`() {
        for (migration in ALL_MIGRATIONS) {
            assertTrue(migration.startVersion >= FIRST_MIGRATED_VERSION)
            assertTrue(migration.endVersion <= AppDatabase.SCHEMA_VERSION)
        }
    }
}
