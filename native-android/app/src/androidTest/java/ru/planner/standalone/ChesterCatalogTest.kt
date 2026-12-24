package ru.planner.standalone

import android.graphics.BitmapFactory
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChesterCatalogTest {
    @Test fun bundledPhotoAssetsExactlyMatchCatalog() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val catalog = JSONObject(assets.open("chester/catalog.json").bufferedReader().use { it.readText() })
        val recipes = catalog.getJSONArray("recipes")
        val sauces = catalog.getJSONArray("sauces")
        assertEquals(123, recipes.length())
        assertEquals(20, sauces.length())
        val expected = linkedSetOf<String>()
        var stepCount = 0
        for (i in 0 until recipes.length()) {
            val item = recipes.getJSONObject(i)
            val id = item.getString("id")
            assertEquals(id, item.getString("photo"))
            assertTrue(expected.add("$id.jpg"))
            val steps = Regex("""(?m)^ШАГ\s+(\d+)""").findAll(item.getString("steps"))
                .map { it.groupValues[1].toInt().toString() }.toSet()
            val photos = JSONObject(item.getString("stepPhotos"))
            assertEquals(steps, photos.keys().asSequence().toSet())
            for (key in steps) {
                val photo = photos.getString(key)
                assertEquals("$id-step-${key.padStart(2, '0')}", photo)
                assertTrue(expected.add("$photo.jpg"))
                stepCount++
            }
        }
        assertEquals(454, stepCount)
        assertEquals(577, expected.size)
        assertEquals(expected, assets.list("chester/photos").orEmpty().filter { it.endsWith(".jpg", ignoreCase = true) }.toSet())
        for (name in expected) {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            assets.open("chester/photos/$name").use { BitmapFactory.decodeStream(it, null, options) }
            assertTrue("Invalid bundled JPEG: $name", options.outWidth > 0 && options.outHeight > 0)
        }
        val credits = JSONObject(assets.open("chester/sauce-photos/credits.json").bufferedReader().use { it.readText() })
        val sauceIds = (0 until sauces.length()).map { sauces.getJSONObject(it).getString("id") }.toSet()
        assertEquals(sauceIds, credits.keys().asSequence().toSet())
        for (id in sauceIds) {
            val info = credits.getJSONObject(id)
            assertTrue(info.getString("author").isNotBlank() && info.getString("license").startsWith("http"))
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            assets.open("chester/sauce-photos/$id.png").use { BitmapFactory.decodeStream(it, null, options) }
            assertTrue("Invalid bundled sauce image: $id", options.outWidth > 0 && options.outHeight > 0)
        }
    }

    @Test fun existingEditsAndDeletedRecipesSurvivePhotoLinking() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, PlannerDb::class.java).build()
        try {
            val dao = db.recipes()
            val entry = Recipe("chester-001", null, "Мой рецепт", "Соль", "ШАГ 01", "", "", "custom-photo", "", stepPhotos = """{"1":"custom-step"}""")
            dao.seedChesterIfEmpty(emptyList(), listOf(entry))
            dao.linkBundledPhotoIfMissing(entry.id, entry.id)
            dao.linkBundledStepPhotos(entry.id, """{"1":"chester-001-step-01"}""", "{}", entry.steps)
            assertEquals(entry, dao.recipeById(entry.id))
            db.trash().trashRecipe(entry.id, System.currentTimeMillis())
            dao.seedChesterIfEmpty(emptyList(), listOf(entry.copy(photo = entry.id)))
            dao.linkBundledPhotoIfMissing(entry.id, entry.id)
            assertNull(dao.recipeById(entry.id))
        } finally { db.close() }
        Unit
    }
    @Test fun restoredSauceIllustrationRetainsCreditButCustomImageDoesNot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = "chester-sauce-01"
        val name = java.util.UUID.randomUUID().toString()
        val dir = java.io.File(context.filesDir, "recipe_photos").apply { mkdirs() }
        val file = java.io.File(dir, name)
        try {
            context.assets.open("chester/sauce-photos/$id.png").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            assertNotNull(bundledSauceCredit(context, id, name))
            file.writeBytes(byteArrayOf(1, 2, 3))
            assertNull(bundledSauceCredit(context, id, name))
        } finally { file.delete() }
    }

}
