package ru.planner.standalone

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Base64
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Logical snapshot: no WAL, machine-specific keys, PIN hashes or unencrypted manifest files. */
internal class PlannerBackup(private val context: Context, private val room: PlannerDb = PlannerDb.get(context)) {
    private val tables = listOf("task_series", "tasks", "shopping_lists", "shopping_items", "product_categories",
        "purchase_history", "note_folders", "notes", "recipe_groups", "recipes", "movies", "birthdays")
    private val mediaColumns = mapOf("recipes" to ("photo" to "recipe_photos"), "movies" to ("poster" to "movie_posters"))
    private fun mediaName(name: String): Boolean = name.matches(Regex("[a-zA-Z0-9_-]{1,100}"))
    suspend fun export(uri: Uri, password: CharArray, privateAuthorized: Boolean) {
        BackupPreferences.applyPending(context, room)
        val root = JSONObject().put("schema", 22)
        val data = JSONObject()
        val photos = linkedSetOf<MediaCleanup.Photo>()
        room.withTransaction {
            val sql = room.openHelper.writableDatabase
            for (table in tables) {
                val rows = JSONArray()
                sql.query("SELECT * FROM $table").use { cursor ->
                    while (cursor.moveToNext()) {
                        val row = JSONObject()
                        for (i in 0 until cursor.columnCount) {
                            val name = cursor.getColumnName(i)
                            val value: Any = when (cursor.getType(i)) {
                                Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                                Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                                Cursor.FIELD_TYPE_STRING -> cursor.getString(i)
                                else -> error("Unsupported column: $table.$name")
                            }
                            row.put(name, value)
                        }
                        mediaColumns[table]?.let { (column, dir) ->
                            row.getString(column).takeIf { it.isNotBlank() }?.let { photos.add(MediaCleanup.Photo(dir, it)) }
                        }
                        if (table == "recipes") {
                            val steps = JSONObject(row.getString("stepPhotos"))
                            for (step in steps.keys()) photos.add(MediaCleanup.Photo("recipe_photos", steps.getString(step)))
                        }
                        rows.put(row)
                    }
                }
                data.put(table, rows)
            }
            val configured = CycleSecurity(context).configured
            require(!configured || privateAuthorized)
            val privateEntries = if (configured) CycleVault(context).backupEntries() else emptyList()
            if(configured) root.put("cycleOptions",CycleVault(context).options().json())
            root.put("cycle", JSONArray().apply { privateEntries.forEach {
                put(JSONObject().put("date", it.date).put("bleeding", it.bleeding).put("symptoms", it.symptoms).put("note", it.note).put("deletedAt", it.deletedAt))
            } })
        }
        root.put("data", data).put("preferences", BackupPreferences.snapshot(context))
        val metadata = root.toString().toByteArray(Charsets.UTF_8)
        try {
            require(metadata.size <= BackupCrypto.MAX_PLAIN)
            var total = 0L
            requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { target ->
                java.util.zip.ZipOutputStream(BackupArchive.output(target, password)).use { archive ->
                    archive.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
                    archive.write(metadata)
                    archive.closeEntry()
                    for ((folder, name) in photos) {
                        require(mediaName(name))
                        val file = File(File(context.filesDir, folder), name)
                        require(file.isFile && file.length() <= BackupArchive.MAX_MEDIA_FILE)
                        total += file.length()
                        require(total <= BackupArchive.MAX_MEDIA_TOTAL)
                        archive.putNextEntry(java.util.zip.ZipEntry("$folder/$name"))
                        file.inputStream().use { it.copyTo(archive) }
                        archive.closeEntry()
                    }
                }
            }
        } finally { metadata.fill(0) }
    }

    private data class Snapshot(val root: JSONObject, val staging: File?, val photos: Map<String, File>)
    private fun snapshot(uri: Uri, password: CharArray): Snapshot {
        val source = requireNotNull(context.contentResolver.openInputStream(uri)).buffered()
        source.use { input ->
            input.mark(8)
            val signature = ByteArray(8)
            val read = java.io.DataInputStream(input).run { readFully(signature); signature }
            input.reset()
            if (!read.contentEquals(BackupArchive.magic)) {
                val encrypted = readBounded(uri)
                val plain = BackupCrypto.decrypt(encrypted, password)
                return try { Snapshot(JSONObject(plain.toString(Charsets.UTF_8)), null, emptyMap()) } finally { plain.fill(0) }
            }
            val staging = File(context.cacheDir, "planner-restore-" + UUID.randomUUID()).apply { check(mkdirs()) }
            try {
                val photos = mutableMapOf<String, File>()
                var manifest: JSONObject? = null
                var total = 0L
                BackupArchive.input(input, password).use { decrypted ->
                    java.util.zip.ZipInputStream(decrypted).use { archive ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val entry = archive.nextEntry ?: break
                            val name = entry.name
                            require(!entry.isDirectory)
                            if (name == "manifest.json") {
                                require(manifest == null)
                                val output = ByteArrayOutputStream()
                                while (true) {
                                    val n = archive.read(buffer)
                                    if (n < 0) break
                                    require(output.size() + n <= BackupCrypto.MAX_PLAIN)
                                    output.write(buffer, 0, n)
                                }
                                val bytes = output.toByteArray()
                                manifest = try { JSONObject(bytes.toString(Charsets.UTF_8)) } finally { bytes.fill(0) }
                            } else {
                                val parts = name.split('/')
                                require(parts.size == 2 && parts[0] in listOf("movie_posters", "recipe_photos") && mediaName(parts[1]) && name !in photos)
                                val file = File(staging, UUID.randomUUID().toString())
                                var size = 0L
                                file.outputStream().use { out ->
                                    while (true) {
                                        val n = archive.read(buffer)
                                        if (n < 0) break
                                        size += n; total += n
                                        require(size <= BackupArchive.MAX_MEDIA_FILE && total <= BackupArchive.MAX_MEDIA_TOTAL)
                                        out.write(buffer, 0, n)
                                    }
                                }
                                photos[name] = file
                            }
                            archive.closeEntry()
                        }
                        // ZIP reader may stop at the central directory. Authenticate the final record and EOF.
                        while (decrypted.read(buffer) != -1) { }
                    }
                }
                return Snapshot(requireNotNull(manifest), staging, photos)
            } catch (e: Exception) { staging.deleteRecursively(); throw e }
        }
    }

    private fun readBounded(uri: Uri): ByteArray {
        val output = ByteArrayOutputStream()
        requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            val chunk = ByteArray(8192)
            while (true) {
                val count = input.read(chunk)
                if (count == -1) break
                require(output.size() + count <= BackupCrypto.MAX_FILE)
                output.write(chunk, 0, count)
            }
        }
        return output.toByteArray()
    }
    private fun columns(db: SupportSQLiteDatabase, table: String): Map<String, String> =
        db.query("PRAGMA table_info($table)").use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(1), c.getString(2)) }
        }

    suspend fun restore(uri: Uri, password: CharArray, merge: Boolean, privateAuthorized: Boolean) {
        val snapshot = snapshot(uri, password)
        try { restoreSnapshot(snapshot, merge, privateAuthorized) }
        finally { snapshot.staging?.deleteRecursively() }
    }
    private suspend fun restoreSnapshot(snapshot: Snapshot, merge: Boolean, privateAuthorized: Boolean) {
        val root = snapshot.root
        val version = root.getInt("schema")
        require(version in 15..22)
        val preferences = root.optJSONObject("preferences")
        if (preferences != null) BackupPreferences.validate(preferences)
        val objects = root.getJSONObject("data")
        require(objects.keys().asSequence().toSet() == tables.toSet())
        val legacyMedia = root.optJSONObject("media")
        val cycle = root.getJSONArray("cycle")
        val privateEntries = (0 until cycle.length()).map {
            val row = cycle.getJSONObject(it)
            val date = LocalDate.parse(row.getString("date")).toString()
            val deleted = row.getLong("deletedAt").also { time -> require(time >= 0) }
            CycleEntry(date, row.getString("bleeding").also { value -> require(value in listOf("Нет", "Слабая", "Средняя", "Обильная")) },
                row.getString("symptoms"), row.getString("note"), deleted)
        }
        require(privateEntries.map { it.date }.distinct().size == privateEntries.size)
        val configured = CycleSecurity(context).configured
        require(!configured || privateAuthorized)
        val cycleOptions = root.optJSONObject("cycleOptions")?.let { CycleOptions.fromJson(it) }
        if ((privateEntries.isNotEmpty() || cycleOptions != null) && !configured) throw BackupNeedsPin()
        val newFiles = mutableListOf<File>()
        val mapped = mutableMapOf<String, String>()
        var committed = false
        var removed = emptySet<MediaCleanup.Photo>()
        try {
            room.withTransaction {
                val sql = room.openHelper.writableDatabase
                val before = MediaCleanup.references(sql)
                if (!merge) for (table in tables.asReversed()) sql.delete(table, null, null)
                for (table in tables) {
                    val schema = columns(sql, table)
                    val rows = objects.getJSONArray(table)
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        if (table == "recipes" && root.getInt("schema") == 15) row.put("stepPhotos", "{}")
                        if (root.getInt("schema") < 18) when (table) {
                            "tasks" -> { row.put("createdAt", i.toLong()); row.put("remindMinutes", 0) }
                            "task_series" -> { row.put("createdAt", i.toLong()); row.put("remindMinutes", 0); row.put("weekdays", 0) }
                            "notes" -> { row.put("pinned", 0); row.put("position", row.getLong("updatedAt")) }
                        }
                        if (table == "shopping_lists" && root.getInt("schema") < 19) row.put("day", "")
                        if (table == "shopping_items" && root.getInt("schema") < 20) row.put("recipeSources", "[]")
                        // Versions up to 20 were also used by builds that already had these fields.
                        // Preserve existing values, supplying defaults only for genuinely older rows.
                        if (table == "recipes" && version <= 20) {
                            if (!row.has("sauce")) row.put("sauce", "")
                            if (!row.has("isFavorite")) row.put("isFavorite", 0)
                        }
                        if (table == "movies" && version <= 21 && !row.has("isSeries")) row.put("isSeries", 0)
                        require(row.keys().asSequence().toSet() == schema.keys)
                        val values = ContentValues()
                        for ((column, type) in schema) {
                            val value = row.get(column)
                            if (value === JSONObject.NULL) values.putNull(column)
                            else when (type) {
                                "INTEGER" -> { require(value is Int || value is Long); values.put(column, (value as Number).toLong()) }
                                "TEXT" -> { require(value is String); values.put(column, value) }
                                else -> error("Unsupported column")
                            }
                        }
                        fun restoreMedia(dir: String, name: String): String {
                            require(mediaName(name))
                            val key = "$dir/$name"
                            return mapped.getOrPut(key) {
                                val target = File(File(context.filesDir, dir).apply { mkdirs() }, UUID.randomUUID().toString())
                                newFiles.add(target)
                                target.outputStream().use { stream ->
                                    val staged = snapshot.photos[key]
                                    if (staged != null) staged.inputStream().use { it.copyTo(stream) }
                                    else stream.write(Base64.decode(requireNotNull(legacyMedia).getString(key), Base64.NO_WRAP))
                                    stream.fd.sync()
                                }
                                target.name
                            }
                        }
                        mediaColumns[table]?.let { (column, dir) ->
                            val name = row.getString(column)
                            if (name.isNotEmpty()) values.put(column, restoreMedia(dir, name))
                        }
                        if (table == "recipes") {
                            val photos = JSONObject(row.getString("stepPhotos"))
                            val restored = JSONObject()
                            for (step in photos.keys()) restored.put(step, restoreMedia("recipe_photos", photos.getString(step)))
                            values.put("stepPhotos", restored.toString())
                        }
                        sql.insert(table, if (merge) SQLiteDatabase.CONFLICT_IGNORE else SQLiteDatabase.CONFLICT_ABORT, values)
                    }
                }
                if (configured) {
                    val vault=CycleVault(context)
                    vault.restoreBackup(privateEntries, merge)
                    if(!merge && cycleOptions!=null) vault.saveOptions(cycleOptions)
                }
                if (!merge && preferences != null) BackupPreferences.schedule(sql, preferences)
                val written = newFiles.map { MediaCleanup.Photo(it.parentFile?.name.orEmpty(), it.name) }.toSet()
                removed = (before + written) - MediaCleanup.references(sql)
            }
            committed = true
            MediaCleanup.remove(context, removed)
            if (configured) CycleVault(context).removeLegacyAfterCommit()
            if (!merge && preferences != null) {
                try { BackupPreferences.applyPending(context, room) } catch (e: Exception) { throw BackupPreferencesPending() }
            }
        } finally {
            if (!committed) newFiles.forEach { it.delete() }
        }
    }
}
internal class BackupNeedsPin : IllegalStateException()
internal class BackupPreferencesPending : IllegalStateException()
