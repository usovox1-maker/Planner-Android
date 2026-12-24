package ru.planner.standalone

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "tasks")
data class Task(@PrimaryKey val id: String, val title: String, val day: String, val completed: Boolean = false, @ColumnInfo(defaultValue = "''") val description: String = "", @ColumnInfo(defaultValue = "''") val time: String = "", @ColumnInfo(defaultValue = "0") val priority: Int = 0, @ColumnInfo(defaultValue = "''") val seriesId: String = "", @ColumnInfo(defaultValue = "''") val originalDay: String = "", @ColumnInfo(defaultValue = "0") val deletedAt: Long = 0, @ColumnInfo(defaultValue = "0") val createdAt: Long = 0, @ColumnInfo(defaultValue = "0") val remindMinutes: Int = 0)

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks WHERE deletedAt = 0 ORDER BY day DESC") fun allTasks(): Flow<List<Task>>
    @Query("SELECT * FROM tasks WHERE deletedAt = 0 AND id = :id") suspend fun findTask(id: String): Task?
    @Query("SELECT * FROM tasks WHERE deletedAt = 0 AND day BETWEEN :from AND :to AND completed = 0 AND remindMinutes >= 0") suspend fun reminderTasks(from: String, to: String): List<Task>
    @Query("SELECT * FROM tasks WHERE deletedAt = 0 AND day = :day AND completed = 0") suspend fun pendingForDay(day: String): List<Task>
    @Query("SELECT * FROM tasks WHERE deletedAt = 0 AND day = :day ORDER BY completed, title")
    fun observe(day: String): Flow<List<Task>>
    @Query("SELECT * FROM tasks WHERE deletedAt = 0 AND day BETWEEN :start AND :end ORDER BY day")
    fun observeRange(start: String, end: String): Flow<List<Task>>
    @Query("SELECT * FROM task_series") suspend fun series(): List<TaskSeries>
    @Query("SELECT * FROM task_series WHERE id = :id") suspend fun findSeries(id: String): TaskSeries?
    @Update suspend fun updateSeries(series: TaskSeries)
    @Query("DELETE FROM tasks WHERE deletedAt = 0 AND seriesId = :id AND originalDay > :end AND day > :end AND completed = 0")
    suspend fun removeFuture(id: String, end: String)
    @Transaction suspend fun stopSeries(id: String, end: String) {
        val series = findSeries(id) ?: return
        val limit = if (series.end.isBlank()) end else minOf(series.end, end)
        updateSeries(series.copy(end = limit))
        removeFuture(id, limit)
    }
    @Insert suspend fun insertSeries(series: TaskSeries)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertOccurrences(tasks: List<Task>)
    @Transaction suspend fun materialize(start: String, end: String) {
        val from = java.time.LocalDate.parse(start)
        val to = java.time.LocalDate.parse(end)
        for (series in series()) {
            insertOccurrences(Recurrences.between(series, from, to).map { date ->
                Task(series.id + ":" + date, series.title, date.toString(), false, series.description, series.time, series.priority, series.id, date.toString(), createdAt = series.createdAt, remindMinutes = series.remindMinutes)
            })
        }
    }
    @Query("SELECT id FROM tasks WHERE seriesId = :seriesId AND originalDay <= :end")
    suspend fun existingOccurrenceIds(seriesId: String, end: String): List<String>
    @Transaction suspend fun catchUp(today: String) {
        val end = java.time.LocalDate.parse(today)
        for (series in series()) {
            var start = java.time.LocalDate.parse(series.start)
            val limit = if (series.end.isBlank()) end else minOf(end, java.time.LocalDate.parse(series.end))
            val existing = existingOccurrenceIds(series.id, limit.toString()).toHashSet()
            while (!start.isAfter(limit)) {
                val last = minOf(start.plusDays(365), limit)
                val missing = Recurrences.between(series, start, last).filter { "${series.id}:$it" !in existing }
                if (missing.isNotEmpty()) insertOccurrences(missing.map { date ->
                    Task(series.id + ":" + date, series.title, date.toString(), false, series.description, series.time, series.priority, series.id, date.toString(), createdAt = series.createdAt, remindMinutes = series.remindMinutes)
                })
                start = last.plusDays(1)
            }
        }
    }
    @Transaction suspend fun createRecurring(task: Task, rule: String, end: String = "", weekdays: Int = 0) {
        val series = TaskSeries(task.id, task.title, task.description, task.time, task.priority, task.day, rule, end, weekdays, task.remindMinutes, task.createdAt)
        insertSeries(series)
        materialize(task.day, task.day)
    }
    @Query("SELECT * FROM tasks WHERE deletedAt = 0 AND completed = 0 AND day < :today ORDER BY day") fun overdue(today: String): Flow<List<Task>>
    @Query("UPDATE tasks SET originalDay = CASE WHEN originalDay = '' THEN day ELSE originalDay END, day = :today WHERE deletedAt = 0 AND completed = 0 AND day < :today AND seriesId = ''")
    suspend fun moveOverdue(today: String): Int
    @Update suspend fun update(task: Task)
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(task: Task)
    @Query("UPDATE tasks SET completed = :completed WHERE id = :id AND deletedAt = 0")
    suspend fun complete(id: String, completed: Boolean)
    @Query("UPDATE tasks SET originalDay = CASE WHEN originalDay = '' THEN day ELSE originalDay END, day = :newDay WHERE id = :id AND deletedAt = 0 AND completed = 0")
    suspend fun moveUncompleted(id: String, newDay: String): Int
}
@Entity(tableName = "private_cycle_data")
data class PrivateCycleData(@PrimaryKey val id: Int, val encrypted: ByteArray)

@Entity(tableName = "pending_restore_preferences")
data class PendingRestorePreferences(@PrimaryKey val id: Int, val json: String)

@Database(entities = [Task::class, ShoppingList::class, ShoppingItem::class, ProductCategory::class, PurchaseHistory::class, NoteFolder::class, Note::class, Recipe::class, RecipeGroup::class, Movie::class, Birthday::class, TaskSeries::class, PrivateCycleData::class, PendingRestorePreferences::class], version = 22, exportSchema = false)
abstract class PlannerDb : RoomDatabase() {
    abstract fun trash(): TrashDao
    abstract fun tasks(): TaskDao
    abstract fun shopping(): ShoppingDao
    abstract fun notes(): NoteDao
    abstract fun recipes(): RecipeDao
    abstract fun movies(): MovieDao
    abstract fun birthdays(): BirthdayDao
    companion object {
        @Volatile private var instance: PlannerDb? = null
        fun get(context: Context): PlannerDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, PlannerDb::class.java, "planner-v1.db").addMigrations(object : androidx.room.migration.Migration(1, 2) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS shopping_lists (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS shopping_items (id TEXT NOT NULL PRIMARY KEY, listId TEXT NOT NULL, title TEXT NOT NULL, quantity TEXT NOT NULL, unit TEXT NOT NULL, category TEXT NOT NULL, bought INTEGER NOT NULL, FOREIGN KEY(listId) REFERENCES shopping_lists(id) ON DELETE CASCADE)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS index_shopping_items_listId ON shopping_items(listId)")
                }
            }, object : androidx.room.migration.Migration(2, 3) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS product_categories (name TEXT NOT NULL PRIMARY KEY, category TEXT NOT NULL)")
                }
            }, object : androidx.room.migration.Migration(3, 4) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS purchase_history (itemId TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, title TEXT NOT NULL, quantity TEXT NOT NULL, unit TEXT NOT NULL, category TEXT NOT NULL, purchasedAt INTEGER NOT NULL)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS index_purchase_history_name ON purchase_history(name)")
                }
            }, object : androidx.room.migration.Migration(4, 5) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS note_folders (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS notes (id TEXT NOT NULL PRIMARY KEY, folderId TEXT, title TEXT NOT NULL, body TEXT NOT NULL, updatedAt INTEGER NOT NULL, FOREIGN KEY(folderId) REFERENCES note_folders(id) ON DELETE SET NULL)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS index_notes_folderId ON notes(folderId)")
                }
            }, object : androidx.room.migration.Migration(5, 6) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS recipe_groups (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS recipes (id TEXT NOT NULL PRIMARY KEY, groupId TEXT, title TEXT NOT NULL, ingredients TEXT NOT NULL, steps TEXT NOT NULL, servings TEXT NOT NULL, duration TEXT NOT NULL, photo TEXT NOT NULL, source TEXT NOT NULL, FOREIGN KEY(groupId) REFERENCES recipe_groups(id) ON DELETE SET NULL)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS index_recipes_groupId ON recipes(groupId)")
                }
            }, object : androidx.room.migration.Migration(6, 7) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS movies (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, year TEXT NOT NULL, genre TEXT NOT NULL, description TEXT NOT NULL, status TEXT NOT NULL, rating INTEGER NOT NULL, comment TEXT NOT NULL, source TEXT NOT NULL, watchedAt TEXT NOT NULL)")
                }
            }, object : androidx.room.migration.Migration(7, 8) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE movies ADD COLUMN poster TEXT NOT NULL DEFAULT ''")
                }
            }, object : androidx.room.migration.Migration(8, 9) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS birthdays (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, month INTEGER NOT NULL, day INTEGER NOT NULL, year INTEGER, comment TEXT NOT NULL)")
                }
            }, object : androidx.room.migration.Migration(9, 10) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE tasks ADD COLUMN description TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE tasks ADD COLUMN time TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE tasks ADD COLUMN priority INTEGER NOT NULL DEFAULT 0")
                }
            }, object : androidx.room.migration.Migration(10, 11) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE tasks ADD COLUMN seriesId TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE tasks ADD COLUMN originalDay TEXT NOT NULL DEFAULT ''")
                    db.execSQL("CREATE TABLE IF NOT EXISTS task_series (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, description TEXT NOT NULL, time TEXT NOT NULL, priority INTEGER NOT NULL, start TEXT NOT NULL, rule TEXT NOT NULL)")
                }
            }, object : androidx.room.migration.Migration(11, 12) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE task_series ADD COLUMN end TEXT NOT NULL DEFAULT ''")
                }
            }, object : androidx.room.migration.Migration(12, 13) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE notes ADD COLUMN deletedAt INTEGER NOT NULL DEFAULT 0")
                }
            }, object : androidx.room.migration.Migration(13, 14) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    for (table in listOf("tasks", "shopping_lists", "shopping_items", "note_folders", "recipe_groups", "recipes", "movies", "birthdays")) {
                        db.execSQL("ALTER TABLE $table ADD COLUMN deletedAt INTEGER NOT NULL DEFAULT 0")
                    }
                }
            }, object : androidx.room.migration.Migration(14, 15) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS private_cycle_data (id INTEGER NOT NULL PRIMARY KEY, encrypted BLOB NOT NULL)")
                }
            }, object : androidx.room.migration.Migration(15, 16) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE recipes ADD COLUMN stepPhotos TEXT NOT NULL DEFAULT '{}'")
                }
            }, object : androidx.room.migration.Migration(16, 17) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS pending_restore_preferences (id INTEGER NOT NULL PRIMARY KEY, json TEXT NOT NULL)")
                }
            }, object : androidx.room.migration.Migration(17, 18) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE tasks ADD COLUMN createdAt INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("UPDATE tasks SET createdAt = rowid")
                    db.execSQL("ALTER TABLE tasks ADD COLUMN remindMinutes INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE task_series ADD COLUMN weekdays INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE task_series ADD COLUMN remindMinutes INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE task_series ADD COLUMN createdAt INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("UPDATE task_series SET createdAt = rowid")
                    db.execSQL("ALTER TABLE notes ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE notes ADD COLUMN position INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("UPDATE notes SET position = updatedAt")
                }
            }, object : androidx.room.migration.Migration(18, 19) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE shopping_lists ADD COLUMN day TEXT NOT NULL DEFAULT ''")
                }
            }, object : androidx.room.migration.Migration(19, 20) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE shopping_items ADD COLUMN recipeSources TEXT NOT NULL DEFAULT '[]'")
                }
            }, object : androidx.room.migration.Migration(20, 21) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE recipes ADD COLUMN sauce TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE recipes ADD COLUMN isFavorite INTEGER NOT NULL DEFAULT 0")
                }
            }, object : androidx.room.migration.Migration(21, 22) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE movies ADD COLUMN isSeries INTEGER NOT NULL DEFAULT 0")
                }
            }).build().also { instance = it }
        }
    }
}
