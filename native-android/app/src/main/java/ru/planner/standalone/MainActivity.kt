package ru.planner.standalone

import android.os.Bundle
import android.content.Intent
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.sp
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private var sharedUrl by mutableStateOf("")
    private var widgetRequest by mutableStateOf("")
    private fun receive(intent: Intent?) {
        widgetRequest = intent?.getStringExtra("planner_widget").orEmpty().takeIf { it in listOf("today", "calendar", "shopping", "quick") }.orEmpty()
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            sharedUrl = SharedRecipeLink.extract(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()).orEmpty()
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) receive(intent) else { sharedUrl = savedInstanceState.getString("sharedUrl").orEmpty(); widgetRequest = savedInstanceState.getString("widgetRequest").orEmpty() }
        ReminderWorker.schedule(this)
        val db = PlannerDb.get(this)
        lifecycleScope.launch {
            try { withContext(Dispatchers.IO) { BackupPreferences.applyPending(this@MainActivity, db) } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { android.widget.Toast.makeText(this@MainActivity, "Не удалось применить настройки копии", android.widget.Toast.LENGTH_LONG).show() }
            try { withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { BundledMovies.install(applicationContext, db) } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { android.widget.Toast.makeText(this@MainActivity, "Не удалось загрузить коллекцию фильмов; повторим при следующем запуске", android.widget.Toast.LENGTH_LONG).show() }
            setContent { PlannerEntry(db.tasks(), db.shopping(), db.notes(), db.recipes(), db.movies(), db.birthdays(), sharedUrl, { sharedUrl = "" }, widgetRequest) { widgetRequest = "" } }
        }
    }
    override fun onResume() {
        super.onResume()
        ReminderWorker.refresh(this)
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("sharedUrl", sharedUrl)
        outState.putString("widgetRequest", widgetRequest)
        super.onSaveInstanceState(outState)
    }
}

private val sections = listOf("План", "Покупки", "Заметки", "Рецепты", "Ещё")
@Composable
fun Planner(dao: TaskDao, shopping: ShoppingDao, notes: NoteDao, recipes: RecipeDao, movies: MovieDao, birthdays: BirthdayDao, sharedUrl: String, consumeShare: () -> Unit, widgetRequest: String = "", consumeWidget: () -> Unit = {}) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings = remember { AppearanceSettings(context) }
    val dark = settings.theme == "dark"
    val density = androidx.compose.ui.platform.LocalDensity.current
    val adjusted = androidx.compose.ui.unit.Density(density.density, if (settings.scale == 0) density.fontScale else settings.scale / 100f)
    val colors = plannerColors(dark)
    val activity = LocalActivity.current
    SideEffect {
        activity?.window?.let { window ->
            androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var cycleDots by remember { mutableStateOf(emptySet<LocalDate>()) }
    LaunchedEffect(selected) {
        if(selected != 4) {
            val today=LocalDate.now()
            val projection=withContext(Dispatchers.IO){runCatching{cycleProjection(context.applicationContext,today)}.getOrDefault(CycleProjection())}
            cycleDots=projection.dates
        } else cycleDots=emptySet()
    }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(sharedUrl) { if (sharedUrl.isNotBlank()) { selected = 3; searchOpen = false } }
    var addMenu by remember { mutableStateOf(false) }
    var request by rememberSaveable { mutableStateOf("") }
    val consumeAdd = { request = "" }
    val editorStates = remember { mutableStateMapOf<Int,Boolean>() }
    fun add(kind: String) {
        searchOpen = false
        selected = when(kind) { "task" -> 0; "purchase","purchase-current" -> 1; "note" -> 2; "recipe" -> 3; else -> 4 }
        request = kind
        addMenu = false
    }
    LaunchedEffect(widgetRequest) {
        if (widgetRequest.isNotBlank()) {
            searchOpen = false
            selected = if (widgetRequest == "shopping") 1 else 0
            if (widgetRequest == "quick") request = "task"
            if (widgetRequest == "calendar" || widgetRequest == "today") request = widgetRequest
            consumeWidget()
        }
    }
    val sectionState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides adjusted) {
    MaterialTheme(colorScheme = colors, typography = plannerTypography(dark)) {
        Scaffold(containerColor = colors.background, topBar = {
            Surface(color = colors.background) {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_nav_plan), null, tint = colors.primary)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Планировщик", style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
                        Text(if (searchOpen) "Поиск" else sections[selected], style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    }
                    IconButton(onClick = { searchOpen = !searchOpen }) { Icon(painterResource(R.drawable.ic_nav_search), "Поиск", tint = colors.onBackground) }
                    IconButton(onClick = { searchOpen = false; selected = 4; request = "" }) { Icon(painterResource(R.drawable.ic_nav_menu), "Открыть меню", tint = colors.onBackground) }
                }
            }
        }, floatingActionButton = {
            if (!searchOpen && selected in 2..3 && editorStates[selected] != true) QuickAddButton({ add(listOf("task","purchase-current","note","recipe")[selected]) }, { addMenu = true })
            else if (!searchOpen && selected == 4 && editorStates[4] != true) QuickAddButton({ addMenu = true }, { addMenu = true })
        }, bottomBar = {
            NavigationBar(containerColor = colors.surface, contentColor = colors.onSurface, tonalElevation = 0.dp) { settings.order.filter { it == 4 || it !in settings.hidden }.forEach { i ->
                val name = sections[i]
                NavigationBarItem(modifier = Modifier.testTag("nav-$i"), alwaysShowLabel = true, selected = selected == i && !searchOpen, onClick = { searchOpen = false; selected = i; request = "" },
                    colors = NavigationBarItemDefaults.colors(indicatorColor = colors.primaryContainer, selectedIconColor = colors.onPrimaryContainer, selectedTextColor = colors.primary, unselectedIconColor = colors.onSurfaceVariant, unselectedTextColor = colors.onSurfaceVariant),
                    icon = { Icon(painterResource(listOf(R.drawable.ic_nav_plan,R.drawable.ic_nav_shopping,R.drawable.ic_nav_notes,R.drawable.ic_nav_recipes,R.drawable.ic_nav_menu)[i]), null) },
                    label = {
                        // Keep all five destination labels intact even at 150% content scaling.
                        CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(adjusted.density, adjusted.fontScale.coerceAtMost(1.15f))) {
                            Text(name, fontSize = 11.sp, maxLines = 1, softWrap = false, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    })
            } }
        }) { padding ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val wide = maxWidth >= 600.dp
                Row(Modifier.fillMaxSize()) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 12.dp)) {
                val contentWide = maxWidth >= 560.dp
                if (addMenu) AlertDialog(onDismissRequest = { addMenu = false }, title = { Text("Создать") }, text = {
                    Column { listOf("task" to "Задачу","purchase" to "Покупку","note" to "Заметку","recipe" to "Рецепт","movie" to "Фильм","birthday" to "День рождения").forEach { (kind,label) -> TextButton(onClick = { add(kind) }) { Text(label) } } }
                }, confirmButton = { TextButton(onClick = { addMenu = false }) { Text("Отмена") } })
                if (searchOpen) GlobalSearch(dao, shopping, notes, recipes, movies, birthdays, { searchOpen = false }) { entry ->
                    searchOpen = false
                    selected = when(entry.section) { "План" -> 0; "Покупки" -> 1; "Заметки" -> 2; "Рецепты" -> 3; else -> 4 }
                    request = "open:" + entry.id
                }
                else sectionState.SaveableStateProvider(selected) {
                    if (selected == 0) Plan(dao, birthdays, wide, contentWide, request, consumeAdd, { addMenu = true },cycleDots,shopping){ id->selected=1;request=if(id.startsWith("purchase:"))id else "open:l:"+id }
                    else if (selected == 1) Shopping(shopping, request, consumeAdd, contentWide) { editorStates[1] = it }
                    else if (selected == 2) Notes(notes, contentWide, request, consumeAdd, { editorStates[2] = it })
                    else if (selected == 3) Recipes(recipes, shopping, contentWide, sharedUrl, consumeShare, request, consumeAdd, { editorStates[3] = it }, { id -> selected=1; request="open:l:"+id })
                    else CycleMenu(birthdays, movies, contentWide, settings, { selected = it }, request, consumeAdd) { editorStates[4] = it }
                }
                }
                }
            }
        }
    }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Plan(dao: TaskDao, birthdays: BirthdayDao, wide: Boolean, contentWide: Boolean, request: String, consumeAdd: () -> Unit, addMenu: () -> Unit, cycleDots:Set<LocalDate>, shopping:ShoppingDao, openShopping:(String)->Unit) {
    var day by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var initialTime by rememberSaveable { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("plan_settings", android.content.Context.MODE_PRIVATE) }
    var mode by rememberSaveable { mutableStateOf(prefs.getString("view_mode","day")?.takeIf{it in listOf("day","week","month")} ?: "day") }
    val sort = remember { prefs.getString("sort","priority") ?: "priority" }
    var hours by rememberSaveable { mutableStateOf(false) }
    fun selectMode(value:String) { mode=value; prefs.edit().putString("view_mode",value).apply(); hours=false }
    LaunchedEffect(request) {
        if (request == "task") { if (editingId == null) { initialTime=""; editingId = "" }; consumeAdd() }
        else if(request.startsWith("open:t:")){
            dao.findTask(request.removePrefix("open:t:"))?.let { day=it.day; selectMode("day"); editingId=it.id }
            consumeAdd()
        }
    }
    var expandedDays by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val flow = remember(day) { dao.observe(day) }
    val tasks by flow.collectAsStateWithLifecycle(initialValue = emptyList())
    val people by remember(birthdays) { birthdays.observe() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var month by rememberSaveable { mutableStateOf(day.substring(0,7)) }
    LaunchedEffect(request) { if (request == "calendar" || request == "today") { day = LocalDate.now().toString(); selectMode(if(request=="calendar")"month" else "day"); consumeAdd() } }
    val displayed = java.time.YearMonth.parse(month)
    val monthTasks by remember(month) { dao.observeRange(displayed.atDay(1).toString(), displayed.atEndOfMonth().toString()) }.collectAsStateWithLifecycle(emptyList())
    LaunchedEffect(day) { month = day.substring(0,7) }
    val selectedDate=LocalDate.parse(day)
    val weekStart=selectedDate.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
    val weekTasks by remember(weekStart) { dao.observeRange(weekStart.toString(),weekStart.plusDays(6).toString()) }.collectAsStateWithLifecycle(emptyList())
    val datedLists by remember(shopping){shopping.lists()}.collectAsStateWithLifecycle(emptyList())
    val periodLists=datedLists.filter{it.day.isNotBlank() && when(mode){"week"->it.day in weekStart.toString()..weekStart.plusDays(6).toString();"month"->it.day.startsWith(displayed.toString());else->it.day==day}}

    val calendar: @Composable () -> Unit = {
        PlanCalendar(displayed, selectedDate, monthTasks, people, { month = it.toString(); day=it.atDay(1).toString() }, { day = it.toString(); selectMode("day") },cycleDots,datedLists.map{it.day}.filter{it.isNotBlank()}.toSet())
    }
    fun sorted(entries:List<Task>) = (when(sort) {
        "time" -> entries.sortedWith(compareBy<Task>{it.time.ifBlank{"99:99"}}.thenBy{it.createdAt})
        "added" -> entries.sortedBy{it.createdAt}
        else -> entries.sortedWith(compareByDescending<Task>{it.priority}.thenBy{it.time.ifBlank{"99:99"}}.thenBy{it.createdAt})
    }).sortedBy { it.completed }
    fun movePeriod(delta:Long) { day=when(mode){"week"->selectedDate.plusWeeks(delta);"month"->selectedDate.plusMonths(delta);else->selectedDate.plusDays(delta)}.toString() }
    var autoMove by remember { mutableStateOf(prefs.getBoolean("auto_move_overdue", false)) }
    var movedCount by remember { mutableIntStateOf(0) }
    var today by remember { mutableStateOf(LocalDate.now().toString()) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) today = LocalDate.now().toString()
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        while (true) {
            today = LocalDate.now().toString()
            kotlinx.coroutines.delay(30000)
        }
    }
    val overdue by remember(today) { dao.overdue(today) }.collectAsStateWithLifecycle(emptyList())
    var maintenanceError by remember { mutableStateOf(false) }
    LaunchedEffect(today, autoMove) {
        try {
            dao.catchUp(today)
            if (autoMove) movedCount = dao.moveOverdue(today)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { maintenanceError = true }
    }
    LaunchedEffect(month, day) {
        try {
            dao.materialize(displayed.atDay(1).toString(), displayed.atEndOfMonth().toString())
            dao.materialize(weekStart.toString(), weekStart.plusDays(6).toString())
            dao.materialize(day, day)
            maintenanceError = false
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { maintenanceError = true }
    }
    val editTask = tasks.firstOrNull { it.id == editingId }
    if (editingId == "" || editTask != null) {
        TaskEditor(editTask, day, onCancel = { editingId = null }, onSave = { task, rule, end, weekdays ->
            if (editTask != null) dao.update(task) else if (rule == "none") dao.insert(task) else {
                dao.createRecurring(task, rule, end, weekdays)
                dao.materialize(displayed.atDay(1).toString(), displayed.atEndOfMonth().toString())
            }
            ReminderWorker.refresh(context)
            editingId = null
        }, onStop = if (editTask != null && editTask.seriesId.isNotBlank()) ({ dao.stopSeries(editTask.seriesId, editTask.day); ReminderWorker.refresh(context); editingId = null }) else null, initialTime=initialTime)
    }
    val header: @Composable () -> Unit = {
        PlannerCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("day" to "День", "week" to "Неделя", "month" to "Месяц").forEach { (value, label) ->
                    val modifier = Modifier.weight(1f)
                    if (mode == value) {
                        Button(
                            onClick = { selectMode(value) },
                            modifier = modifier,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp)
                        ) { Text(label, maxLines = 1) }
                    } else {
                        OutlinedButton(
                            onClick = { selectMode(value) },
                            modifier = modifier,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp)
                        ) { Text(label, maxLines = 1) }
                    }
                }
            }
            if(mode!="month") {
            Text(when(mode){"week"->"План на неделю";else->if(day==today)"Сегодня" else "План на день"}, style=MaterialTheme.typography.headlineSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { movePeriod(-1) }) { Text("‹") }
                Text(when(mode){"week"->weekStart.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM"))+" — "+weekStart.plusDays(6).format(java.time.format.DateTimeFormatter.ofPattern("dd.MM"));"month"->displayed.format(java.time.format.DateTimeFormatter.ofPattern("LLLL yyyy",java.util.Locale.forLanguageTag("ru")));else->selectedDate.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM, EEEE", java.util.Locale.forLanguageTag("ru")))}, modifier = Modifier.weight(1f).padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick = { movePeriod(1) }) { Text("›") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { day = today }, modifier=Modifier.weight(1f)) { Text("Сегодня") }
                if(mode=="day") OutlinedButton(onClick = { day = LocalDate.parse(today).plusDays(1).toString() }, modifier=Modifier.weight(1f)) { Text("Завтра") }
            }
            Holidays.names(LocalDate.parse(day)).forEach { Text(it, color = MaterialTheme.colorScheme.error) }
            people.filter { BirthdayDates.occurrence(it, LocalDate.parse(day).year).toString() == day }.forEach { Text("День рождения: " + it.name, color = MaterialTheme.colorScheme.primary) }
            if (maintenanceError) Text("Не удалось обновить повторения", color = MaterialTheme.colorScheme.error)
            if (day == today && movedCount > 0) Text("Перенесено задач: " + movedCount)
            if (day == today && overdue.isNotEmpty()) {
                Text("Просроченные задачи: " + overdue.size, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { scope.launch { try { movedCount = dao.moveOverdue(today) } catch (e: Exception) { maintenanceError = true } } }) { Text("Перенести обычные задачи на сегодня") }
            }
            Surface(shape = RoundedCornerShape(14.dp), color = plannerActionColor(MaterialTheme.colorScheme), contentColor=MaterialTheme.colorScheme.onSecondary) {
                Row(Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("quick-add").combinedClickable(onClickLabel="Добавить дело", onLongClickLabel="Выбрать тип записи", onClick={ initialTime=""; editingId="" }, onLongClick=addMenu).padding(10.dp),
                    horizontalArrangement=Arrangement.Center, verticalAlignment=Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_nav_add),null); Spacer(Modifier.width(8.dp)); Text("Добавить дело", style=MaterialTheme.typography.titleMedium)
                }
            }
            if(mode=="day") OutlinedButton(onClick={hours=!hours},modifier=Modifier.fillMaxWidth()){Text(if(hours)"Список дел" else "По часам")}
            }

        }
    }
    val planScroll = rememberLazyListState()
    val list: @Composable () -> Unit = {
        LazyColumn(modifier=Modifier.testTag("plan-tasks"), state = planScroll, contentPadding = PaddingValues(top = 8.dp, bottom = 84.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "header") { header() }
            if(mode=="month") item("calendar"){PlannerCard{calendar()}}
            if(mode=="week") {
                (0..6).forEach { offset ->
                    val date=weekStart.plusDays(offset.toLong())
                    val entries=sorted(weekTasks.filter{it.day==date.toString()})
                    val expanded=date.toString() in expandedDays
                    item("week-$date"){PlannerCard{
                        Row(
                            Modifier.fillMaxWidth().testTag("week-day-$date").clickable {
                                expandedDays = if (expanded) expandedDays - date.toString() else expandedDays + date.toString()
                            }.padding(vertical=6.dp),
                            verticalAlignment=Alignment.CenterVertically
                        ){
                            Text(date.format(java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM",java.util.Locale.forLanguageTag("ru"))),Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                            Text("${entries.count{!it.completed}} дел")
                            Spacer(Modifier.width(8.dp))
                            Text(if(expanded) "⌃" else "⌄")
                            TextButton(onClick={day=date.toString();selectMode("day");initialTime="";editingId=""}){Text("+")}
                        }
                        Holidays.names(date).forEach{Text(it,color=MaterialTheme.colorScheme.error)}
                        people.filter{BirthdayDates.occurrence(it,date.year)==date}.forEach{Text("День рождения: "+it.name)}
                        if(expanded) {
                            if(entries.isEmpty()) Text("Нет дел")
                            entries.forEach{t->TaskRow(t,{scope.launch{dao.complete(t.id,it);ReminderWorker.refresh(context)}},{day=t.day;selectMode("day");editingId=t.id},{scope.launch{dao.moveUncompleted(t.id,LocalDate.parse(t.day).plusDays(5).toString());ReminderWorker.refresh(context)}})}
                        }
                    }}
                }
            } else if(mode=="day" && hours) {
                val visible=tasks.filterNot { it.completed }
                if(visible.any{it.time.isBlank()})item("untimed"){Text("Без времени");sorted(visible.filter{it.time.isBlank()}).forEach{t->TaskRow(t,{scope.launch{dao.complete(t.id,it);ReminderWorker.refresh(context)}},{editingId=t.id},{scope.launch{dao.moveUncompleted(t.id,LocalDate.parse(t.day).plusDays(5).toString());ReminderWorker.refresh(context)}})}}
                (0..23).forEach{hour->val label=String.format(java.util.Locale.ROOT,"%02d:00",hour)
                    item("hour-$hour"){PlannerCard {
                        Row(verticalAlignment=Alignment.CenterVertically){Text(label,Modifier.weight(1f));TextButton(onClick={initialTime=label;editingId=""}){Text("+ Добавить")}}
                        sorted(visible.filter{it.time.substringBefore(':').toIntOrNull()==hour}).forEach{t->TaskRow(t,{scope.launch{dao.complete(t.id,it);ReminderWorker.refresh(context)}},{editingId=t.id},{scope.launch{dao.moveUncompleted(t.id,LocalDate.parse(t.day).plusDays(5).toString());ReminderWorker.refresh(context)}})}
                    }}
                }
            } else if(mode=="day") {
                items(sorted(tasks),key={it.id}) { task->
                    TaskRow(task,{scope.launch{dao.complete(task.id,it);ReminderWorker.refresh(context)}},{editingId=task.id},{scope.launch{dao.moveUncompleted(task.id,LocalDate.parse(task.day).plusDays(5).toString());ReminderWorker.refresh(context)}})
                }
            }
            if(mode=="day" && hours) items(sorted(tasks.filter { it.completed }), key={it.id}) { task ->
                TaskRow(task,{scope.launch{dao.complete(task.id,it);ReminderWorker.refresh(context)}},{editingId=task.id})
            }
            if(mode=="week" && periodLists.isNotEmpty()) item("dated-shopping"){PlannerCard{Text("Покупки",style=MaterialTheme.typography.titleMedium);periodLists.sortedBy{it.day}.forEach{list->TextButton(onClick={openShopping(list.id)}){Text(listLabel(list))}}}}
            if (mode=="day" && day == today && overdue.isNotEmpty()) {
                item { Text("Просроченные", color = MaterialTheme.colorScheme.error) }
                items(overdue, key = { "overdue:" + it.id }) { task ->
                    TextButton(onClick = { day = task.day }) { Text(task.day + " · " + task.title) }
                }
            }
            if(mode=="day" && !contentWide) item("daily-purchases"){DailyPlanPurchases(shopping,day)}
        }
    }
    if(mode=="day" && contentWide) {
        Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
            Box(Modifier.weight(1f).fillMaxHeight()){list()}
            LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("plan-purchases"),contentPadding=PaddingValues(top=8.dp,bottom=84.dp)){
                item(key="daily-purchases"){DailyPlanPurchases(shopping,day)}
            }
        }
    } else list()
}

@Composable
internal fun PlanPreferences() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("plan_settings", android.content.Context.MODE_PRIVATE) }
    var autoMove by remember { mutableStateOf(prefs.getBoolean("auto_move_overdue",false)) }
    var sort by remember { mutableStateOf(prefs.getString("sort","priority") ?: "priority") }
    PlannerCard {
        CompactChoice("Сортировка задач",sort,listOf("priority" to "По приоритету","time" to "По времени","added" to "По добавлению")){sort=it;prefs.edit().putString("sort",it).apply()}
            var settingsOpen by remember { mutableStateOf(false) }
            TextButton(onClick = { settingsOpen = true }) { Text("Настройки просроченных задач") }
            if (settingsOpen) AlertDialog(onDismissRequest = { settingsOpen = false }, title = { Text("Просроченные задачи") },
                text = { Column {
                    Row { RadioButton(!autoMove, { autoMove = false; prefs.edit().putBoolean("auto_move_overdue", false).apply() }); Text("Оставлять на исходной дате", Modifier.padding(top = 12.dp)) }
                    Row { RadioButton(autoMove, { autoMove = true; prefs.edit().putBoolean("auto_move_overdue", true).apply() }); Text("Переносить обычные задачи на сегодня", Modifier.padding(top = 12.dp)) }
                    Text("Повторяющиеся задачи не переносятся автоматически.")
                } }, confirmButton = { TextButton(onClick = { settingsOpen = false }) { Text("Готово") } })
            val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
            TextButton(onClick = {
                if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    context.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
                }
            }) { Text("Настроить уведомления") }
            var reminderSettings by remember { mutableStateOf(false) }
            TextButton(onClick = { reminderSettings = true }) { Text("Время напоминаний") }
            if (reminderSettings) ReminderSettings { reminderSettings = false }

    }
}
