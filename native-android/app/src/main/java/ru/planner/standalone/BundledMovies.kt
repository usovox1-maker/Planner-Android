package ru.planner.standalone

import android.content.Context
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import androidx.room.withTransaction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream

/** Versioned, offline catalogue. Existing rows (including trash) always take precedence. */
internal object BundledMovies {
    private const val ASSET = "movies"
    private const val DONE = "catalogue_130_v1"
    private val lock = Mutex()

    private fun key(title: String): String = Normalizer.normalize(title, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace('ё', 'е').replace(Regex("[^\\p{L}\\p{N}]"), "")

    internal fun readCatalog(context: Context): List<Movie> {
        val data = JSONObject(context.assets.open("$ASSET/catalog.json").bufferedReader().use { it.readText() })
            .getJSONArray("movies")
        val movies = (0 until data.length()).map { index ->
            val item = data.getJSONObject(index)
            Movie(item.getString("id"), item.getString("title"), item.getString("year"),
                item.getString("genre"), item.getString("description"), "Хочу посмотреть", 0, "",
                item.getString("source"), "", item.getString("poster"), 0, false)
        }
        check(movies.size == 130 && movies.map { it.id }.toSet().size == 130)
        check(movies.map { key(it.title) to it.year }.toSet().size == 130)
        check(movies.all { it.title.isNotBlank() && it.year.matches(Regex("[0-9]{4}")) &&
            it.genre.isNotBlank() && it.description.isNotBlank() &&
            it.poster.matches(Regex("movie-[a-f0-9-]{36}")) })
        return movies
    }

    internal fun readPosters(context: Context, catalogue: List<Movie>): Map<String, ByteArray> {
        val expected = catalogue.map { "${it.poster}.jpg" }.toSet()
        val packs = context.assets.list(ASSET).orEmpty().filter { it.startsWith("poster-pack-") }.sorted()
        check(packs == (0 until 13).map { "poster-pack-%02d.zip".format(Locale.ROOT, it) })
        val images = linkedMapOf<String, ByteArray>()
        var total = 0L
        for (pack in packs) {
            ZipInputStream(context.assets.open("$ASSET/$pack")).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    check(!entry.isDirectory && entry.name in expected)
                    check(entry.name !in images)
                    val bytes = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= 12L * 1024 * 1024 && bytes.size() + count <= 1024 * 1024)
                        bytes.write(buffer, 0, count)
                    }
                    val content = bytes.toByteArray()
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(content, 0, content.size, bounds)
                    check(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outMimeType == "image/jpeg")
                    images[entry.name] = content
                    zip.closeEntry()
                }
            }
        }
        check(images.keys == expected)
        return images
    }

    suspend fun install(
        context: Context,
        db: PlannerDb,
        prefs: SharedPreferences = context.getSharedPreferences("bundled_movies", Context.MODE_PRIVATE),
        posterDir: File = File(context.filesDir, "movie_posters")
    ): Int = lock.withLock {
        if (prefs.getBoolean(DONE, false)) return@withLock 0
        val catalogue = readCatalog(context)
        val posters = readPosters(context, catalogue)
        check(posterDir.isDirectory || posterDir.mkdirs())
        val created = mutableListOf<File>()
        var committed = false
        var imported = 0
        try {
            db.withTransaction {
                val dao = db.movies()
                val existing = dao.allForBundledImport().toMutableList()
                for (movie in catalogue) {
                    if (existing.any { old ->
                        old.id == movie.id ||
                            (key(old.title) == key(movie.title) &&
                                (old.year.isBlank() || old.year.trim() == movie.year)) ||
                            (old.source.isNotBlank() && old.source.trimEnd('/') == movie.source.trimEnd('/'))
                    }) continue
                    val name = UUID.randomUUID().toString()
                    val file = File(posterDir, name)
                    created.add(file)
                    file.outputStream().use { it.write(posters.getValue("${movie.poster}.jpg")); it.fd.sync() }
                    val local = movie.copy(poster = name)
                    check(dao.insertBundled(local) != -1L)
                    existing.add(local)
                    imported++
                }
            }
            committed = true
            // Only mark completion after the database transaction. Reopening cannot re-seed
            // movies purged by the user. A failed preference write never deletes committed media.
            check(prefs.edit().putBoolean(DONE, true).commit())
            imported
        } finally {
            if (!committed) created.forEach { it.delete() }
        }
    }
}
