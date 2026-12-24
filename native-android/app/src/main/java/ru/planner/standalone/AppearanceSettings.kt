package ru.planner.standalone
import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class AppearanceSettings(context: Context) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    var theme by mutableStateOf(prefs.getString("theme", "light").orEmpty().takeIf { it in listOf("light","dark") } ?: "light")
        private set
    var scale by mutableIntStateOf(prefs.getInt("scale", 100).let { if (it in 50..150) it else 100 })
        private set
    var order by mutableStateOf(normalize(prefs.getString("order", "").orEmpty()))
        private set
    var hidden by mutableStateOf(prefs.getStringSet("hidden", emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.filter { it in 0..3 }.toSet())
        private set
    fun chooseTheme(value: String) { theme = value; prefs.edit().putString("theme", value).apply() }
    fun chooseScale(value: Int) { scale = value.coerceIn(50,150); prefs.edit().putInt("scale",scale).apply() }
    fun move(id: Int, delta: Int) {
        val index = order.indexOf(id)
        val target = index + delta
        if (index < 0 || target !in order.indices) return
        order = order.toMutableList().apply { add(target, removeAt(index)) }
        prefs.edit().putString("order",order.joinToString(",")).apply()
    }
    fun visible(id: Int, value: Boolean) {
        if (id !in 0..3) return
        hidden = if (value) hidden - id else hidden + id
        prefs.edit().putStringSet("hidden",hidden.map { it.toString() }.toSet()).apply()
    }
    fun resetNavigation() {
        order = (0..4).toList(); hidden = emptySet()
        prefs.edit().remove("order").remove("hidden").apply()
    }
    companion object {
        val names = listOf("План","Покупки","Заметки","Рецепты","Ещё")
        fun normalize(raw: String): List<Int> = (raw.split(",").mapNotNull { it.toIntOrNull() }.filter { it in 0..4 } + (0..4)).distinct()
    }
}

@Composable
fun AppearanceScreen(settings: AppearanceSettings, back: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = back) { Text("Назад") }
        Text("Оформление", style = MaterialTheme.typography.headlineLarge)
        Text("Главный экран", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(
            onClick = {
                val manager = android.appwidget.AppWidgetManager.getInstance(context)
                val provider = android.content.ComponentName(context, DateProgressWidget::class.java)
                val requested = manager.isRequestPinAppWidgetSupported &&
                    runCatching { manager.requestPinAppWidget(provider, null, null) }.getOrDefault(false)
                if (!requested) {
                    android.widget.Toast.makeText(context,
                        "Удерживайте свободное место на главном экране → Виджеты → Планировщик — дата и дела",
                        android.widget.Toast.LENGTH_LONG).show()
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Добавить значок с датой и делами") }
        Text("Бирюзовый значок-виджет показывает текущую дату и выполнение задач. После добавления можно убрать обычный ярлык с главного экрана.", style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        Text("Тема", style = MaterialTheme.typography.titleMedium)
        listOf("light" to "Светлая", "dark" to "Тёмная").forEach { (value, label) ->
            Row(Modifier.fillMaxWidth().selectable(selected = settings.theme == value, role = Role.RadioButton, onClick = { settings.chooseTheme(value) }), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { RadioButton(settings.theme == value, null, modifier = Modifier.padding(12.dp)); Text(label) }
        }
        HorizontalDivider()
        Text("Размер текста", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedButton(onClick = { settings.chooseScale(settings.scale - 5) }, enabled = settings.scale > 50) { Text("−") }
            Text("${settings.scale}%", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = { settings.chooseScale(settings.scale + 5) }, enabled = settings.scale < 150) { Text("+") }
        }
        Text("Пример текста задачи", style = MaterialTheme.typography.bodyLarge)
        HorizontalDivider()
        Text("Нижняя панель", style = MaterialTheme.typography.titleMedium)
        settings.order.forEachIndexed { index, id ->
            key(id) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(AppearanceSettings.names[id], Modifier.weight(1f))
                    TextButton(onClick = { settings.move(id,-1) }, enabled = index > 0) { Text("↑") }
                    TextButton(onClick = { settings.move(id,1) }, enabled = index < settings.order.lastIndex) { Text("↓") }
                    Switch(id !in settings.hidden, { settings.visible(id,it) }, enabled = id != 4)
                }
            }
        }
        Text("Меню всегда доступно. Скрытые разделы можно открыть через меню.")
        OutlinedButton(onClick = settings::resetNavigation) { Text("Восстановить порядок") }
    }
}
