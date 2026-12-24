package ru.planner.standalone

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

data class MovieSearchResult(
    val id: String,
    val title: String,
    val year: String,
    val description: String,
    val source: String,
    val poster: String,
    val isSeries: Boolean
)

object MovieSearch {
    private const val USER_AGENT = "PlannerAndroid/1.0"

    private fun getJson(address: String): JSONObject {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 12000
        connection.readTimeout = 15000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", USER_AGENT)
        connection.setRequestProperty("Accept", "application/json")
        return try {
            check(connection.responseCode in 200..299) { "HTTP ${connection.responseCode}" }
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    internal fun previewFile(context: Context, name: String): File? =
        name.takeIf { it.matches(Regex("wikidata-[a-f0-9-]{36}")) }?.let { File(File(context.cacheDir, "movie_search_previews"), it) }

    internal fun retainPreview(context: Context, name: String): String {
        if (name.isBlank()) return ""
        val source = previewFile(context, name)?.takeIf { it.isFile } ?: return ""
        val target = File(File(context.filesDir, "movie_posters").apply { mkdirs() }, UUID.randomUUID().toString())
        try {
            source.inputStream().use { input -> target.outputStream().use { output -> input.copyTo(output); output.fd.sync() } }
            return target.name
        } catch (e: Exception) { target.delete(); throw e }
    }

    fun search(context: Context, rawQuery: String): List<MovieSearchResult> {
        val query = rawQuery.trim().take(100)
        if (query.length < 2) return emptyList()
        // Search thumbnails are disposable. Never delete posters from the user collection.
        File(context.cacheDir, "movie_search_previews").listFiles()?.forEach { file -> if (file.isFile) file.delete() }
        val encoded = URLEncoder.encode(query, "UTF-8")
        val search = getJson("https://www.wikidata.org/w/api.php?action=wbsearchentities&search=$encoded&language=ru&uselang=ru&type=item&limit=12&format=json")
        val hits = search.optJSONArray("search") ?: return emptyList()
        val ids = (0 until hits.length())
            .mapNotNull { index ->
                hits.optJSONObject(index)?.optString("id")
                    ?.takeIf { id -> id.matches(Regex("Q[0-9]+")) }
            }
            .distinct()
            .take(8)
        if (ids.isEmpty()) return emptyList()
        val entities = getJson("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=${ids.joinToString("%7C")}&props=labels%7Cdescriptions%7Cclaims&languages=ru%7Cen&format=json").optJSONObject("entities") ?: return emptyList()
        val results = mutableListOf<MovieSearchResult>()
        for (id in ids) {
            val entity = entities.optJSONObject(id) ?: continue
            val labels = entity.optJSONObject("labels")
            val title = labels?.optJSONObject("ru")?.optString("value")?.takeIf { it.isNotBlank() }
                ?: labels?.optJSONObject("en")?.optString("value")?.takeIf { it.isNotBlank() }
                ?: continue
            val descriptions = entity.optJSONObject("descriptions")
            val description = descriptions?.optJSONObject("ru")?.optString("value")
                ?: descriptions?.optJSONObject("en")?.optString("value").orEmpty()
            val claims = entity.optJSONObject("claims") ?: continue
            val instanceClaims = claims.optJSONArray("P31")
            val types = (0 until (instanceClaims?.length() ?: 0)).mapNotNull { i ->
                instanceClaims?.optJSONObject(i)?.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optJSONObject("value")?.optString("id")
            }
            val series = "Q5398426" in types || "Q1259759" in types || description.contains("телесериал", true) || description.contains("television series", true)
            val film = "Q11424" in types || description.contains("фильм", true) || description.contains("film", true)
            if (!series && !film) continue
            val publication = claims.optJSONArray("P577")?.optJSONObject(0)?.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optJSONObject("value")?.optString("time").orEmpty()
            val year = Regex("""\d{4}""").find(publication)?.value.orEmpty()
            val fileName = claims.optJSONArray("P18")?.optJSONObject(0)?.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optString("value").orEmpty()
            val poster = if (fileName.isNotBlank()) {
                val fileUrl = "https://commons.wikimedia.org/wiki/Special:FilePath/${URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")}?width=480"
                runCatching { downloadPoster(context, fileUrl) }.getOrDefault("")
            } else ""
            results += MovieSearchResult(id, title, year, description, "https://www.wikidata.org/wiki/$id", poster, series)
        }
        return results
    }

    private fun downloadPoster(context: Context, address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 12000
        connection.readTimeout = 15000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", USER_AGENT)
        val file = File(File(context.cacheDir, "movie_search_previews").apply { mkdirs() }, "wikidata-${UUID.randomUUID()}")
        return try {
            check(connection.responseCode in 200..299)
            require(connection.contentType.orEmpty().startsWith("image/"))
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= 5L * 1024 * 1024)
                        output.write(buffer, 0, count)
                    }
                }
            }
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.path, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0)
            file.name
        } catch (e: Exception) {
            file.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }
}
