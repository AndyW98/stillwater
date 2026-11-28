package app.stillwater.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import app.stillwater.data.db.StillwaterDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Validates the exported schemas and that existing library rows survive every auto-migration. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), StillwaterDatabase::class.java)

    @Test fun `v1 library survives migration to latest`() {
        helper.createDatabase(DB, 1).apply {
            execSQL("INSERT INTO folders (id, name, createdAt) VALUES (1, 'Trips', 0)")
            execSQL(
                """INSERT INTO local_videos (id, title, titleIsExplicit, origin, storageMode, input, sourceUrl, location,
                   folderId, durationMs, sizeBytes, mimeType, width, height, thumbnailPath, addedAt, status, progress, error, provenance)
                   VALUES ('v1', 'Beach', 0, 'REMOTE_LINK', 'MANAGED', 'https://h/a.mp4', 'https://h/a.mp4', 'library/f1/v1.mp4',
                   1, 1000, 10, 'video/mp4', 1, 1, NULL, 5, 'READY', NULL, NULL, 'LOCAL')""",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(DB, LATEST, true)
        db.query("SELECT title, folderId FROM local_videos").use { c ->
            c.moveToFirst()
            assertEquals("Beach", c.getString(0))
            assertEquals(1L, c.getLong(1))
        }
        db.query("SELECT COUNT(*) FROM peers").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.query("SELECT COUNT(*) FROM remote_videos").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.query("SELECT downloadQuality FROM local_videos").use { c -> c.moveToFirst(); assertTrue(c.isNull(0)) }
    }

    private companion object { const val DB = "migration-test"
        /** Bump with each schema version. */
        const val LATEST = 8 }
}
