package ru.planner.standalone

import android.net.Uri
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.util.UUID
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupDatabaseTest {
    @Test fun mergeAndReplaceAndBadPassword() = runBlocking {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "backup_test_" + UUID.randomUUID()
        val testFiles = File(target.cacheDir, prefix).apply { check(mkdirs()) }
        val context = object : ContextWrapper(target) {
            override fun getFilesDir(): File = testFiles
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = target.getSharedPreferences(prefix + name, mode)
        }
        val db = Room.inMemoryDatabaseBuilder(context, PlannerDb::class.java).build()
        val file = File.createTempFile("planner-test", ".planner", context.cacheDir.apply { mkdirs() })
        val password = "test-only-password".toCharArray()
        val uri = Uri.fromFile(file)
        try {
            val backup = PlannerBackup(context, db)
            val original = Task("test-original", "Original", "2026-12-14", time="10:00",createdAt=123,remindMinutes=15)
            db.tasks().insert(original)
            val originalPhoto = File(File(context.filesDir, "recipe_photos").apply { mkdirs() }, "test-photo")
            originalPhoto.writeBytes(byteArrayOf(1, 2, 3, 4))
            db.recipes().save(Recipe("recipe", null, "Recipe", "Ingredient", "Step", "", "", originalPhoto.name, "", stepPhotos = """{"Step":"test-photo"}"""))
            val originalPoster = File(File(context.filesDir, "movie_posters").apply { mkdirs() }, "test-poster")
            originalPoster.writeBytes(byteArrayOf(5, 6, 7, 8))
            val originalMovie = Movie("test-movie", "Original series", "2026", "Drama", "Description", "", 0, "", "", "", poster=originalPoster.name, isSeries=true)
            db.movies().save(originalMovie)
            val securityPrefs = context.getSharedPreferences("app_security", Context.MODE_PRIVATE)
            securityPrefs.edit().putString("verifier", "device-only-before-export").commit()
            context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putString("theme", "dark").commit()
            db.notes().save(Note("pinned",null,"Pinned","Test",123,pinned=true,position=42))
            db.shopping().addList(ShoppingList("dated","Test list",day="2026-12-20"))
            db.shopping().addItem(ShoppingItem("ingredient","dated","Мука","1","кг","Прочее",recipeSources=encodeRecipeSources(listOf("Пирог","Хлеб"))))
            backup.export(uri, password, false)
            db.tasks().update(original.copy(title = "Local edit"))
            db.movies().save(originalMovie.copy(title = "Local series edit"))
            securityPrefs.edit().putString("verifier", "device-only-after-export").commit()
            db.tasks().insert(Task("second", "New", "2026-12-14"))
            backup.restore(uri, password, true, false)
            assertEquals(2, db.tasks().allTasks().first().size)
            assertEquals("Local edit", db.tasks().allTasks().first().first { it.id == original.id }.title)
            assertEquals("Local series edit", db.movies().movies().first().single().title)
            assertEquals("device-only-after-export", securityPrefs.getString("verifier", ""))
            assertTrue(runCatching { backup.restore(uri, "incorrect-pass".toCharArray(), false, false) }.isFailure)
            assertEquals(2, db.tasks().allTasks().first().size)
            context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putString("theme", "light").commit()
            backup.restore(uri, password, false, false)
            assertEquals(listOf(original), db.tasks().allTasks().first())
            val movie = db.movies().movies().first().single()
            assertEquals(originalMovie.copy(poster = movie.poster), movie)
            assertArrayEquals(byteArrayOf(5, 6, 7, 8), File(File(context.filesDir, "movie_posters"), movie.poster).readBytes())
            assertEquals("device-only-after-export", securityPrefs.getString("verifier", ""))
            assertEquals("2026-12-20",db.shopping().lists().first().single().day)
            assertEquals(listOf("Пирог","Хлеб"),decodeRecipeSources(db.shopping().snapshot("dated").single().recipeSources))
            assertTrue(db.notes().notes().first().single().pinned)
            assertEquals(42L,db.notes().notes().first().single().position)
            assertEquals("dark", context.getSharedPreferences("appearance", Context.MODE_PRIVATE).getString("theme", ""))
            val restored = db.recipes().recipes().first().single()
            assertArrayEquals(byteArrayOf(1, 2, 3, 4), File(File(context.filesDir, "recipe_photos"), restored.photo).readBytes())
            assertEquals(restored.photo, org.json.JSONObject(restored.stepPhotos).getString("Step"))
        } finally { password.fill('\u0000'); file.delete(); db.close(); testFiles.deleteRecursively(); listOf("appearance", "shopping_display", "plan_settings", "reminder_settings", "movie_display", "cycle_security", "app_security").forEach { target.deleteSharedPreferences(prefix + it) } }
    }
    @Test fun legacyVersion20WithoutNewFieldsRestores() = runBlocking {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "legacy_backup_test_" + UUID.randomUUID()
        val testFiles = File(target.cacheDir, prefix).apply { check(mkdirs()) }
        val context = object : ContextWrapper(target) {
            override fun getFilesDir(): File = testFiles
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = target.getSharedPreferences(prefix + name, mode)
        }
        val db = Room.inMemoryDatabaseBuilder(context, PlannerDb::class.java).build()
        val file = File.createTempFile("planner-legacy", ".planner", context.cacheDir)
        val password = "test-only-legacy-password".toCharArray()
        try {
            val backup = PlannerBackup(context, db)
            db.recipes().save(Recipe("legacy-r", null, "Recipe", "Salt", "Step", "", "", "", "", sauce = "Sauce", isFavorite = true))
            db.movies().save(Movie("legacy-m", "Movie", "", "", "", "", 0, "", "", "", isSeries = true))
            backup.export(Uri.fromFile(file), password, false)
            val manifest = java.util.zip.ZipInputStream(BackupArchive.input(file.inputStream(), password)).use { zip ->
                assertEquals("manifest.json", zip.nextEntry.name)
                org.json.JSONObject(zip.readBytes().toString(Charsets.UTF_8))
            }
            assertEquals(22, manifest.getInt("schema"))
            manifest.put("schema", 20)
            // 1.2.4 also wrote schema 20, but included these fields; preserve them.
            file.writeBytes(BackupCrypto.encrypt(manifest.toString().toByteArray(Charsets.UTF_8), password))
            backup.restore(Uri.fromFile(file), password, false, false)
            assertEquals("Sauce", db.recipes().recipes().first().single().sauce)
            assertTrue(db.recipes().recipes().first().single().isFavorite)
            assertTrue(db.movies().movies().first().single().isSeries)
            val data = manifest.getJSONObject("data")
            val recipe = data.getJSONArray("recipes").getJSONObject(0)
            val movie = data.getJSONArray("movies").getJSONObject(0)
            recipe.remove("sauce"); recipe.remove("isFavorite"); movie.remove("isSeries")
            file.writeBytes(BackupCrypto.encrypt(manifest.toString().toByteArray(Charsets.UTF_8), password))
            backup.restore(Uri.fromFile(file), password, false, false)
            val restored = db.recipes().recipes().first().single()
            assertEquals("", restored.sauce)
            assertFalse(restored.isFavorite)
            assertFalse(db.movies().movies().first().single().isSeries)
        } finally {
            password.fill('\u0000'); file.delete(); db.close(); testFiles.deleteRecursively()
            listOf("appearance", "shopping_display", "plan_settings", "reminder_settings", "movie_display", "cycle_security", "app_security").forEach { target.deleteSharedPreferences(prefix + it) }
        }
        Unit
    }

}
