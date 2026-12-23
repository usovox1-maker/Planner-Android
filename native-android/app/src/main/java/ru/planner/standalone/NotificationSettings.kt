package ru.planner.standalone

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
fun NotificationSettings(back: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("notification_preferences", Context.MODE_PRIVATE) }
    var tasks by remember { mutableStateOf(prefs.getBoolean("tasks_enabled", true)) }
    var birthdays by remember { mutableStateOf(prefs.getBoolean("birthdays_enabled", true)) }
    var sound by remember { mutableStateOf(prefs.getBoolean("sound_enabled", true)) }
    var popups by remember { mutableStateOf(prefs.getBoolean("popups_enabled", true)) }

    fun save() {
        prefs.edit()
            .putBoolean("tasks_enabled", tasks)
            .putBoolean("birthdays_enabled", birthdays)
            .putBoolean("sound_enabled", sound)
            .putBoolean("popups_enabled", popups)
            .apply()
        ReminderWorker.refresh(context)
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = back) { Text("Назад") }
        Text("Уведомления", style = MaterialTheme.typography.headlineMedium)
        Text("Один общий звук для всех включённых типов уведомлений.")
        SettingSwitch("Напоминания о задачах", "tasks_enabled", tasks) { tasks = it; save() }
        SettingSwitch("Дни рождения", "birthdays_enabled", birthdays) { birthdays = it; save() }
        HorizontalDivider()
        SettingSwitch("Звук", "sound_enabled", sound) { sound = it; save() }
        SettingSwitch("Всплывающие окна", "popups_enabled", popups) { popups = it; save() }
        HorizontalDivider()
        Text("Уведомления раздела «Цикл» всегда выключены.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingSwitch(title: String, key: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag("notification-$key"))
    }
}
