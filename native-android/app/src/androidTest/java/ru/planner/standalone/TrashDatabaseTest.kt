package ru.planner.standalone

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrashDatabaseTest {
    private lateinit var db: PlannerDb
    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, PlannerDb::class.java).build()
    }
    @After fun close() { db.close() }
    @Test fun allPublicTypesHideAndRestore() = runBlocking {
        val now = System.currentTimeMillis()
        db.tasks().insert(Task("t", "Task", "2026-12-14"))
        db.shopping().addList(ShoppingList("l", "List"))
        db.shopping().addItem(ShoppingItem("p", "l", "Apple", "2", "шт", "Фрукты"))
        db.notes().addFolder(NoteFolder("f", "Folder"))
        db.notes().save(Note("n", "f", "Note", "Text", now))
        db.recipes().addGroup(RecipeGroup("g", "Group"))
        db.recipes().save(Recipe("r", "g", "Recipe", "Ingredients", "Step", "", "", "", ""))
        db.movies().save(Movie("m", "Movie", "", "", "", "", 0, "", "", ""))
        db.birthdays().save(Birthday("b", "Person", 12, 14, null, ""))
        val trash = db.trash()
        trash.trashTask("t", now); trash.trashShoppingList("l", now); trash.trashShoppingItem("p", now)
        trash.trashNoteFolder("f", now); trash.trashNote("n", now); trash.trashRecipeGroup("g", now)
        trash.trashRecipe("r", now); trash.trashMovie("m", now); trash.trashBirthday("b", now)
        assertEquals(9, trash.entries().first().size)
        assertTrue(db.tasks().allTasks().first().isEmpty())
        assertTrue(db.shopping().allItems().first().isEmpty())
        assertTrue(db.notes().notes().first().isEmpty())
        assertTrue(db.recipes().recipes().first().isEmpty())
        assertTrue(db.movies().movies().first().isEmpty())
        assertTrue(db.birthdays().observe().first().isEmpty())
        trash.restore(null, null, TrashRetention.cutoff(now))
        assertTrue(trash.entries().first().isEmpty())
        assertEquals("Apple", db.shopping().allItems().first().single().title)
        assertEquals("Note", db.notes().notes().first().single().title)
        assertEquals("Recipe", db.recipes().recipes().first().single().title)
    }
    @Test fun purgedOccurrenceDoesNotReappear() = runBlocking {
        val day = "2026-12-14"
        db.tasks().createRecurring(Task("repeat", "Recurring", day), "daily")
        val id = "repeat:$day"
        db.trash().trashTask(id, System.currentTimeMillis())
        db.trash().purge("tasks", id, Long.MAX_VALUE)
        db.tasks().materialize(day, day)
        assertTrue(db.tasks().observe(day).first().isEmpty())
        assertTrue(db.trash().entries().first().isEmpty())
    }
    @Test fun catchUpFillsGapsWithoutRevivingPurgedOrEditedOccurrences() = runBlocking {
        val dao = db.tasks()
        val day = "2026-12-01"
        dao.createRecurring(Task("gap", "Recurring", day), "daily", end = "2026-12-04")
        dao.materialize("2026-12-04", "2026-12-04")
        val first = dao.findTask("gap:$day")!!
        dao.update(first.copy(title = "Edited"))
        db.trash().trashTask("gap:2026-12-04", System.currentTimeMillis())
        db.trash().purge("tasks", "gap:2026-12-04", Long.MAX_VALUE)
        dao.catchUp("2026-12-10")
        dao.catchUp("2026-12-10")
        assertEquals(setOf("gap:2026-12-01", "gap:2026-12-02", "gap:2026-12-03"), dao.allTasks().first().map { it.id }.toSet())
        assertEquals("Edited", dao.findTask("gap:$day")?.title)
    }

}
