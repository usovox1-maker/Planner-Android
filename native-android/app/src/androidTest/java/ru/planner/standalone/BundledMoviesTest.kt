package ru.planner.standalone

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class BundledMoviesTest {
    @Test fun seedOfflineOncePreservesEditsTrashAndOtherData() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, PlannerDb::class.java).build()
        val name = "movie-test-" + UUID.randomUUID()
        val prefs = context.getSharedPreferences(name, android.content.Context.MODE_PRIVATE)
        val dir = File(context.cacheDir, name)
        try {
            val catalog = BundledMovies.readCatalog(context)
            assertEquals(130, BundledMovies.readPosters(context, catalog).size)
            val preserved = catalog[0].copy(id = "manual", description = "Моё описание", poster = "")
            val trashed = catalog[1].copy(id = "trashed", deletedAt = 1, poster = "")
            db.movies().save(preserved)
            db.movies().save(trashed)
            val task = Task("movie-task", "Моё дело", "2026-12-22")
            db.tasks().insert(task)
            assertEquals(128, BundledMovies.install(context, db, prefs, dir))
            val after = db.movies().allForBundledImport()
            assertEquals(130, after.size)
            assertEquals(preserved, after.single { it.id == "manual" })
            assertEquals(trashed, after.single { it.id == "trashed" })
            assertEquals(task, db.tasks().findTask(task.id))
            assertEquals(128, dir.listFiles()?.size)
            assertTrue(after.filter { it.poster.isNotBlank() }.all { File(dir, it.poster).isFile })
            val imported = after.first { it.id != "manual" && it.id != "trashed" }
            db.openHelper.writableDatabase.execSQL("DELETE FROM movies WHERE id = ?", arrayOf(imported.id))
            assertEquals(0, BundledMovies.install(context, db, prefs, dir))
            assertEquals(129, db.movies().allForBundledImport().size)
            assertFalse(db.movies().allForBundledImport().any { it.id == imported.id })
        } finally {
            db.close()
            dir.deleteRecursively()
            context.deleteSharedPreferences(name)
        }
        Unit
    }
}
