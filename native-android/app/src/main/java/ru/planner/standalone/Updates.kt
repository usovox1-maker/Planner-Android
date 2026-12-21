package ru.planner.standalone

import android.content.Intent
import android.net.Uri
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

internal data class PlannerUpdate(val versionCode: Long, val download: String)
internal object UpdatePolicy {
    const val TAG_PREFIX = "android-v1-"
    fun code(tag: String): Long? = tag.takeIf { it.startsWith(TAG_PREFIX) }?.removePrefix(TAG_PREFIX)?.toLongOrNull()?.takeIf { it > 0 }
    fun download(tag: String, url: String): Boolean =
        code(tag) != null && url == "https://github.com/usovox1-maker/Planner-Android/releases/download/$tag/Planner.apk"

    fun latest(response: String, installed: Long): PlannerUpdate? {
        val releases = JSONArray(response)
        return (0 until releases.length()).mapNotNull { i ->
            val release = releases.getJSONObject(i)
            if (release.optBoolean("draft") || release.optBoolean("prerelease")) return@mapNotNull null
            val tag = release.optString("tag_name")
            val code = code(tag)?.takeIf { it > installed } ?: return@mapNotNull null
            val assets = release.getJSONArray("assets")
            (0 until assets.length()).mapNotNull { j ->
                val asset = assets.getJSONObject(j)
                val url = asset.optString("browser_download_url")
                if (asset.optString("name") == "Planner.apk" && download(tag, url)) PlannerUpdate(code, url) else null
            }.firstOrNull()
        }.maxByOrNull { it.versionCode }
    }
    fun check(installed: Long): PlannerUpdate? {
        val connection = URL("https://api.github.com/repos/usovox1-maker/Planner-Android/releases?per_page=30").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10000
            connection.readTimeout = 10000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "Planner-Android")
            check(connection.responseCode == 200)
            val body = connection.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(8192)
                val result = StringBuilder()
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    require(result.length + count < 2_000_000)
                    result.append(buffer, 0, count)
                }
                result.toString()
            }
            return latest(body, installed)
        } finally { connection.disconnect() }
    }
}

@Composable
fun UpdateCheck() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var update by remember { mutableStateOf<PlannerUpdate?>(null) }
    val info = remember { context.packageManager.getPackageInfo(context.packageName, 0) }
    Text("Версия: " + info.versionName)
    OutlinedButton(enabled = !busy, onClick = {
        busy = true; message = ""; update = null
        scope.launch {
            try {
                update = withContext(Dispatchers.IO) { UpdatePolicy.check(info.longVersionCode) }
                message = if (update == null) "Новых стабильных версий нет" else "Доступно обновление"
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { message = "Не удалось проверить обновления" }
            finally { busy = false }
        }
    }) { Text("Проверить обновления") }
    if (busy) LinearProgressIndicator()
    if (message.isNotEmpty()) Text(message)
    update?.let { available ->
        OutlinedButton(onClick = {
            try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(available.download))) }
            catch (e: Exception) { message = "Не удалось открыть загрузку" }
        }) { Text("Скачать APK") }
        Text("Установка выполняется с системным подтверждением Android.")
    }
}
