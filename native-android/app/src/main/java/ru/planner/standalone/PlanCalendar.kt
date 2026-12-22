package ru.planner.standalone
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

object Holidays {
    fun names(date: LocalDate): List<String> = buildList {
        when {
            date.monthValue == 1 && date.dayOfMonth == 7 -> add("Рождество Христово")
            date.monthValue == 1 && date.dayOfMonth in 1..8 -> add("Новогодние каникулы")
            date.monthValue == 2 && date.dayOfMonth == 23 -> add("День защитника Отечества")
            date.monthValue == 3 && date.dayOfMonth == 8 -> add("Международный женский день")
            date.monthValue == 5 && date.dayOfMonth == 1 -> add("Праздник Весны и Труда")
            date.monthValue == 5 && date.dayOfMonth == 9 -> add("День Победы")
            date.monthValue == 6 && date.dayOfMonth == 12 -> add("День России")
            date.monthValue == 11 && date.dayOfMonth == 4 -> add("День народного единства")
        }
        if (date.monthValue == 8 && date.dayOfMonth == 30) add("День Республики Татарстан")
        if (date.monthValue == 11 && date.dayOfMonth == 6) add("День Конституции Республики Татарстан")
    }
}
@Composable
fun PlanCalendar(month: YearMonth, selected: LocalDate, tasks: List<Task>, people: List<Birthday>, changeMonth: (YearMonth) -> Unit, select: (LocalDate) -> Unit, privateDots:Set<LocalDate> = emptySet(), shoppingDays:Set<String> = emptySet()) {
    val taskDays = tasks.map { it.day }.toSet()
    val birthdays = people.map { BirthdayDates.occurrence(it, month.year) }.toSet()
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { changeMonth(month.minusMonths(1)) }) { Text("‹") }
            Text(month.format(DateTimeFormatter.ofPattern("LLLL yyyy", Locale.forLanguageTag("ru"))), Modifier.padding(top = 12.dp))
            TextButton(onClick = { changeMonth(month.plusMonths(1)) }) { Text("›") }
        }
        Row { listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс").forEach { Text(it, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center) } }
        val offset = month.atDay(1).dayOfWeek.value - 1
        repeat((offset + month.lengthOfMonth() + 6) / 7) { week ->
            Row {
                repeat(7) { column ->
                    val n = week * 7 + column - offset + 1
                    if (n !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f).height(48.dp))
                    else {
                        val date = month.atDay(n)
                        val holiday = Holidays.names(date).isNotEmpty()
                        val today = date == LocalDate.now()
                        val color = if (holiday) MaterialTheme.colorScheme.error else if(today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        TextButton(onClick = { select(date) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = PaddingValues(0.dp),
                            colors = ButtonDefaults.textButtonColors(containerColor = if (date == selected || today) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface, contentColor = color)) {
                            Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                                Text(n.toString())
                                Text((if (date.toString() in taskDays) "•" else "") + (if (date in birthdays) "◆" else "") + (if(date in privateDots) "○" else "") + (if(date.toString() in shoppingDays) "▣" else ""), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
        Text("• задачи   ◆ дни рождения   ▣ покупки", style = MaterialTheme.typography.labelSmall)
    }
}
