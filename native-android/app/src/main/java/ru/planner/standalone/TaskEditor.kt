package ru.planner.standalone

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

object TaskPriorities {
    fun label(value: Int) = when(value) { 3 -> "Высокий"; 2 -> "Средний"; 1 -> "Низкий"; else -> "Без приоритета" }
    fun validTime(value: String): Boolean = value.isBlank() || (Regex("""\d{2}:\d{2}""").matches(value) && runCatching { LocalTime.parse(value) }.isSuccess)
}

@Composable
fun TaskRow(task: Task, complete: (Boolean) -> Unit, edit: () -> Unit, moveFiveDays: (() -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember(context) { PlannerDb.get(context) }
    var menu by remember { mutableStateOf(false) }
    var priorityMenu by remember { mutableStateOf(false) }
    var moveMenu by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val color = when(task.priority) { 3 -> Color(0xFFB84A4A); 2 -> Color(0xFFC17B28); 1 -> Color(0xFF467B50); else -> MaterialTheme.colorScheme.outline }
    fun change(action: suspend () -> Unit) {
        scope.launch {
            try { action(); ReminderWorker.refresh(context); error = false }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { error = true }
        }
    }
    PlannerCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Checkbox(task.completed, complete, modifier = Modifier.testTag("task-check-${task.id}"))
            if(task.priority > 0) Surface(color = color, modifier = Modifier.width(3.dp).height(24.dp), shape = androidx.compose.foundation.shape.RoundedCornerShape(2.dp)) {}
            Column(Modifier.weight(1f).clickable(onClick = edit)) {
                Text(task.title, style = MaterialTheme.typography.bodyLarge,
                    color = if(task.completed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    textDecoration = if(task.completed) androidx.compose.ui.text.style.TextDecoration.LineThrough else androidx.compose.ui.text.style.TextDecoration.None)
                if(task.time.isNotBlank()) Text(task.time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(task.priority > 0) Text(TaskPriorities.label(task.priority), color=color, style=MaterialTheme.typography.labelSmall)
            Box {
                TextButton(onClick = { menu = true }, modifier = Modifier.testTag("task-menu-${task.id}"), contentPadding = PaddingValues(2.dp)) { Text("⋮") }
                DropdownMenu(expanded=menu, onDismissRequest={menu=false}) {
                    DropdownMenuItem(text={Text("Изменить")}, onClick={menu=false;edit()})
                    if(!task.completed) DropdownMenuItem(text={Text("Перенести")}, onClick={menu=false;moveMenu=true})
                    DropdownMenuItem(text={Text("Приоритет")}, onClick={menu=false;priorityMenu=true})
                    DropdownMenuItem(text={Text("Копировать")}, onClick={menu=false;change{db.tasks().insert(task.copy(id=UUID.randomUUID().toString(),completed=false,seriesId="",originalDay="",deletedAt=0,createdAt=System.currentTimeMillis()))}})
                    DropdownMenuItem(text={Text("Удалить",color=MaterialTheme.colorScheme.error)}, onClick={menu=false;delete=true})
                }
                DropdownMenu(expanded=priorityMenu,onDismissRequest={priorityMenu=false}) {
                    (0..3).forEach { p -> DropdownMenuItem(text={Text(TaskPriorities.label(p))},onClick={priorityMenu=false;change{db.tasks().findTask(task.id)?.let{db.tasks().update(it.copy(priority=p))}}}) }
                }
                DropdownMenu(expanded=moveMenu,onDismissRequest={moveMenu=false}) {
                    DropdownMenuItem(text={Text("На 5 дней")},onClick={moveMenu=false;if(moveFiveDays!=null)moveFiveDays() else change{db.tasks().moveUncompleted(task.id,LocalDate.parse(task.day).plusDays(5).toString())}})
                    DropdownMenuItem(text={Text("Выбрать дату")},onClick={
                        moveMenu=false
                        val d=LocalDate.parse(task.day)
                        android.app.DatePickerDialog(context,{_,y,m,dd->change{db.tasks().moveUncompleted(task.id,LocalDate.of(y,m+1,dd).toString())}},d.year,d.monthValue-1,d.dayOfMonth).show()
                    })
                }
            }
        }
        if(error) Text("Не удалось изменить задачу",color=MaterialTheme.colorScheme.error)
    }
    if(delete) AlertDialog(onDismissRequest={delete=false},title={Text("Переместить в корзину?")},text={Text(task.title)},
        confirmButton={TextButton(onClick={delete=false;change{db.trash().trashTask(task.id,System.currentTimeMillis())}}){Text("Удалить")}},
        dismissButton={TextButton(onClick={delete=false}){Text("Отмена")}})
}

@Composable
fun TaskEditor(task: Task?, day: String, onCancel: () -> Unit, onSave: suspend (Task, String, String, Int) -> Unit, onStop: (suspend () -> Unit)? = null, initialTime: String = "") {
    var title by rememberSaveable(task?.id) { mutableStateOf(task?.title.orEmpty()) }
    var description by rememberSaveable(task?.id) { mutableStateOf(task?.description.orEmpty()) }
    var date by rememberSaveable(task?.id) { mutableStateOf(task?.day ?: day) }
    var time by rememberSaveable(task?.id) { mutableStateOf(task?.time ?: initialTime) }
    var priority by rememberSaveable(task?.id) { mutableIntStateOf(task?.priority ?: 0) }
    var rule by rememberSaveable { mutableStateOf("none") }
    var end by rememberSaveable { mutableStateOf("") }
    var weekdays by rememberSaveable { mutableIntStateOf(0) }
    var remind by rememberSaveable(task?.id) { mutableIntStateOf(task?.remindMinutes?.takeIf { it in listOf(0, 5, 10, 15) } ?: -1) }
    val context = LocalContext.current
    fun pickDate(current:String, change:(String)->Unit) {
        val d=runCatching{LocalDate.parse(current)}.getOrDefault(LocalDate.now())
        android.app.DatePickerDialog(context,{_,y,m,dd->change(LocalDate.of(y,m+1,dd).toString())},d.year,d.monthValue-1,d.dayOfMonth).show()
    }
    fun pickTime() {
        val t=runCatching{LocalTime.parse(time)}.getOrDefault(LocalTime.now())
        android.app.TimePickerDialog(context,{_,h,m->time=LocalTime.of(h,m).toString()},t.hour,t.minute,true).show()
    }
    var confirmStop by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    if (confirmStop && onStop != null) AlertDialog(onDismissRequest = { if (!busy) confirmStop = false },
        title = { Text("Остановить повторения?") },
        text = { Text("Будущие невыполненные повторения после выбранной даты будут удалены. Выполненные записи сохранятся.") },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try { onStop(); confirmStop = false }
                catch (e: Exception) { error = "Не удалось остановить серию"; confirmStop = false }
                finally { busy = false }
            }
        }) { Text("Остановить") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { confirmStop = false }) { Text("Отмена") } })
    else AlertDialog(onDismissRequest = { if (!busy) onCancel() }, title = { Text(if (task == null) "Новая задача" else "Редактирование") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), trailingIcon = { VoiceInput { spoken -> title = if (title.isBlank()) spoken else title + " " + spoken } }, enabled = !busy, label = { Text("Название") })
                OutlinedTextField(description, { description = it }, modifier = Modifier.fillMaxWidth(), trailingIcon = { VoiceInput { spoken -> description = if (description.isBlank()) spoken else description + " " + spoken } }, enabled = !busy, label = { Text("Описание") })
                Text("Дата и время",style=MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick={pickDate(date){date=it}},modifier=Modifier.weight(1f),enabled=!busy && task?.completed != true,contentPadding=PaddingValues(6.dp)){Text(runCatching{LocalDate.parse(date).format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy"))}.getOrDefault(date))}
                    OutlinedButton(onClick={pickTime()},modifier=Modifier.weight(1f),enabled=!busy,contentPadding=PaddingValues(6.dp)){Text(time.ifBlank{"Без времени"})}
                }
                if(time.isNotBlank()) TextButton(onClick={time="";remind=-1}){Text("Убрать время")}
                CompactChoice("Приоритет",priority.toString(),(0..3).map{it.toString() to TaskPriorities.label(it)},!busy){priority=it.toInt()}
                if (task == null) {
                    CompactChoice("Повторение",rule,Recurrences.rules,!busy){rule=it;if(it=="none")end=""}
                    if(rule=="days") {
                        listOf(listOf("Пн","Вт","Ср","Чт"),listOf("Пт","Сб","Вс")).forEachIndexed { row, days ->
                            Row(horizontalArrangement=Arrangement.spacedBy(2.dp)) { days.forEachIndexed { i, label ->
                                val bit=1 shl (row*4+i)
                                FilterChip(weekdays and bit != 0,{weekdays=weekdays xor bit},label={Text(label)},modifier=Modifier.weight(1f))
                            } }
                        }
                    }
                    if(rule!="none") {
                        OutlinedButton(onClick={pickDate(end.ifBlank{date}){end=it}},modifier=Modifier.fillMaxWidth(),enabled=!busy){Text(if(end.isBlank())"Окончание: бессрочно" else "До $end")}
                        if(end.isNotBlank()) TextButton(onClick={end=""}){Text("Без срока")}
                    }
                } else if (task.seriesId.isNotBlank()) Text("Изменяется только это повторение")
                if(time.isNotBlank()) {
                    CompactChoice("Напоминание",remind.toString(),listOf("-1" to "Нет","0" to "В указанное время","5" to "За 5 минут","10" to "За 10 минут","15" to "За 15 минут"),!busy){remind=it.toInt()}
                    val notifications=androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()){ }
                    if(remind>=0 && android.os.Build.VERSION.SDK_INT>=33 && androidx.core.content.ContextCompat.checkSelfPermission(context,android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        TextButton(onClick={notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)}){Text("Разрешить уведомления")}
                    }
                }
                if (onStop != null) TextButton(enabled = !busy, onClick = { confirmStop = true }) { Text("Остановить будущие повторения") }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        }, confirmButton = {
            TextButton(enabled = !busy && title.isNotBlank(), onClick = {
                val parsed = runCatching { LocalDate.parse(date.trim()) }.getOrNull()
                if (parsed == null || !TaskPriorities.validTime(time.trim()) || (end.isNotBlank() && end < date) || (rule=="days" && weekdays==0)) error = "Проверьте дату, время и повторение"
                else {
                    val saved = Task(task?.id ?: UUID.randomUUID().toString(), title.trim(), parsed.toString(), task?.completed ?: false, description, time.trim(), priority, task?.seriesId.orEmpty(), task?.originalDay.orEmpty(), createdAt=task?.createdAt ?: System.currentTimeMillis(), remindMinutes=if(time.isBlank()) -1 else remind)
                    busy = true
                    scope.launch { try { onSave(saved, rule, end, weekdays) } catch (e: Exception) { error = "Не удалось сохранить" } finally { busy = false } }
                }
            }) { Text("Сохранить") }
        }, dismissButton = { TextButton(enabled = !busy, onClick = onCancel) { Text("Отмена") } })
}


@Composable
internal fun CompactChoice(label:String, value:String, options:List<Pair<String,String>>, enabled:Boolean=true, change:(String)->Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(label,style=MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick={expanded=true},enabled=enabled,modifier=Modifier.fillMaxWidth(),contentPadding=PaddingValues(horizontal=12.dp,vertical=8.dp)) {
                Text(options.firstOrNull{it.first==value}?.second.orEmpty(),Modifier.weight(1f)); Text("▾")
            }
            DropdownMenu(expanded,{expanded=false}){options.forEach { (v,t)->DropdownMenuItem(text={Text(t)},onClick={expanded=false;change(v)}) }}
        }
    }
}
