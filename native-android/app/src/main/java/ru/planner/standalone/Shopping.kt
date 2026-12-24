package ru.planner.standalone

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.view.WindowManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.util.UUID

@Entity(tableName = "shopping_lists")
data class ShoppingList(@PrimaryKey val id: String, val title: String, @ColumnInfo(defaultValue = "0") val deletedAt: Long = 0, @ColumnInfo(defaultValue = "''") val day: String = "")

@Entity(tableName = "shopping_items", foreignKeys = [ForeignKey(entity = ShoppingList::class, parentColumns = ["id"], childColumns = ["listId"], onDelete = ForeignKey.CASCADE)], indices = [Index("listId")])
data class ShoppingItem(@PrimaryKey val id: String, val listId: String, val title: String, val quantity: String, val unit: String, val category: String, val bought: Boolean = false, @ColumnInfo(defaultValue = "0") val deletedAt: Long = 0, @ColumnInfo(defaultValue = "'[]'") val recipeSources: String = "[]")

@Entity(tableName = "product_categories")
data class ProductCategory(@PrimaryKey val name: String, val category: String)

@Entity(tableName = "purchase_history", indices = [Index("name")])
data class PurchaseHistory(@PrimaryKey val itemId: String, val name: String, val title: String, val quantity: String, val unit: String, val category: String, val purchasedAt: Long)

@Dao
interface ShoppingDao {
    @Query("SELECT * FROM shopping_items WHERE deletedAt = 0 AND listId IN (SELECT id FROM shopping_lists WHERE deletedAt = 0) ORDER BY title") fun allItems(): Flow<List<ShoppingItem>>
    @Query("SELECT * FROM shopping_lists WHERE deletedAt = 0 ORDER BY title")
    fun lists(): Flow<List<ShoppingList>>
    @Query("SELECT * FROM shopping_items WHERE deletedAt = 0 AND listId IN (SELECT id FROM shopping_lists WHERE deletedAt = 0) AND listId = :id ORDER BY bought, category, title")
    fun items(id: String): Flow<List<ShoppingItem>>
    @Insert suspend fun addList(list: ShoppingList)
    @Query("UPDATE shopping_lists SET title = :title, day = :day WHERE id = :id AND deletedAt = 0") suspend fun updateList(id:String,title:String,day:String)
    @Query("SELECT * FROM shopping_items WHERE deletedAt = 0 AND listId IN (SELECT id FROM shopping_lists WHERE deletedAt = 0) AND listId = :id")
    suspend fun snapshot(id: String): List<ShoppingItem>
    @Query("SELECT DISTINCT category FROM shopping_items WHERE deletedAt = 0 AND listId IN (SELECT id FROM shopping_lists WHERE deletedAt = 0) ORDER BY category")
    fun categories(): Flow<List<String>>
    @Transaction
    suspend fun repeatList(source: String, target: ShoppingList) {
        val entries = snapshot(source)
        addList(target)
        entries.forEach { addItem(it.copy(id = UUID.randomUUID().toString(), listId = target.id, bought = false)) }
    }
    @Insert suspend fun addItem(item: ShoppingItem)
    @Update suspend fun updateItem(item: ShoppingItem)
    @Query("SELECT EXISTS(SELECT 1 FROM shopping_lists WHERE id = :id AND deletedAt = 0)")
    suspend fun activeListExists(id: String): Boolean
    @Transaction
    suspend fun createListWithIngredients(list: ShoppingList, ingredients: List<Ingredient>) {
        addList(list)
        addIngredients(list.id, ingredients)
    }
    @Query("SELECT * FROM shopping_lists WHERE deletedAt = 0 AND day = :day AND title = 'Покупки' ORDER BY id LIMIT 1")
    suspend fun dailyList(day: String): ShoppingList?
    @Query("SELECT * FROM shopping_items WHERE deletedAt = 0 AND listId IN (SELECT id FROM shopping_lists WHERE deletedAt = 0 AND day = :day) ORDER BY bought, title")
    fun itemsForDay(day:String): Flow<List<ShoppingItem>>
    @Transaction
    suspend fun ensureDailyList(day:String):ShoppingList {
        java.time.LocalDate.parse(day)
        return dailyList(day) ?: ShoppingList(UUID.randomUUID().toString(),"Покупки",day=day).also { addList(it) }
    }
    @Transaction
    suspend fun addDailyProducts(day:String, ingredients:List<Ingredient>) {
        if(ingredients.isNotEmpty())addIngredients(ensureDailyList(day).id,ingredients)
    }
    @Transaction
    suspend fun addRecipeIngredients(day:String, recipeTitle:String, ingredients:List<Ingredient>):String {
        java.time.LocalDate.parse(day)
        require(recipeTitle.isNotBlank())
        val list = dailyList(day) ?: ShoppingList(UUID.randomUUID().toString(),"Покупки",day=day).also { addList(it) }
        addIngredients(list.id, ingredients, recipeTitle.trim())
        return list.id
    }
    @Transaction
    suspend fun addIngredients(listId: String, ingredients: List<Ingredient>, recipeTitle:String = "") {
        check(activeListExists(listId)) { "Список недоступен" }
        val existing = snapshot(listId).filter { !it.bought && (decodeRecipeSources(it.recipeSources).isEmpty() == recipeTitle.isBlank()) }.toMutableList()
        for (ingredient in ingredients) {
            val match = existing.firstNotNullOfOrNull { item ->
                val original = Ingredient(item.title,item.quantity,item.unit)
                val merged = Ingredients.merge(original,ingredient)
                // Unquantified items can also share one shopping checkbox.
                (merged ?: original.takeIf { recipeTitle.isNotBlank() && ProductCategories.key(item.title)==ProductCategories.key(ingredient.title) && (item.quantity.isBlank() || ingredient.quantity.isBlank()) })?.let { item to it }
            }
            if (match != null) {
                val updated = match.first.copy(quantity = match.second.quantity, recipeSources = encodeRecipeSources(decodeRecipeSources(match.first.recipeSources) + listOfNotNull(recipeTitle.takeIf { it.isNotBlank() })))
                updateItem(updated)
                existing[existing.indexOf(match.first)] = updated
            } else {
                val group = rememberedCategory(ProductCategories.key(ingredient.title)) ?: ProductCategories.suggest(ingredient.title)
                val item = ShoppingItem(UUID.randomUUID().toString(), listId, ingredient.title, ingredient.quantity, ingredient.unit, group, recipeSources=encodeRecipeSources(listOfNotNull(recipeTitle.takeIf { it.isNotBlank() })))
                addItem(item)
                existing.add(item)
            }
        }
    }
    @Query("SELECT category FROM product_categories WHERE name = :name")
    suspend fun rememberedCategory(name: String): String?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun rememberCategory(category: ProductCategory)
    @Query("UPDATE shopping_items SET category = :category WHERE id = :id")
    suspend fun changeCategory(id: String, category: String)
    @Transaction
    suspend fun addCategorized(item: ShoppingItem, explicit: Boolean) {
        addItem(item)
        if (explicit) rememberCategory(ProductCategory(ProductCategories.key(item.title), item.category))
    }
    @Transaction
    suspend fun correctCategory(item: ShoppingItem, category: String) {
        changeCategory(item.id, category)
        rememberCategory(ProductCategory(ProductCategories.key(item.title), category))
    }
    @Query("UPDATE shopping_items SET bought = :bought WHERE id = :id")
    suspend fun mark(id: String, bought: Boolean)
    @Query("SELECT * FROM shopping_items WHERE deletedAt = 0 AND listId IN (SELECT id FROM shopping_lists WHERE deletedAt = 0) AND id = :id")
    suspend fun findItem(id: String): ShoppingItem?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun recordPurchase(entry: PurchaseHistory)
    @Query("DELETE FROM purchase_history WHERE itemId = :id")
    suspend fun undoPurchase(id: String)
    @Query("SELECT * FROM purchase_history ORDER BY purchasedAt DESC, itemId")
    fun history(): Flow<List<PurchaseHistory>>
    @Query("DELETE FROM purchase_history")
    suspend fun clearHistory()
    @Transaction
    suspend fun setBought(id: String, bought: Boolean) {
        val item = findItem(id) ?: return
        if (item.bought == bought) return
        mark(id, bought)
        if (bought) recordPurchase(PurchaseHistory(id, ProductCategories.key(item.title), item.title, item.quantity, item.unit, item.category, System.currentTimeMillis()))
        else undoPurchase(id)
    }
}

@Composable
fun Shopping(dao: ShoppingDao, request: String = "", consumeAdd: () -> Unit = {}, wide: Boolean = false, onEditorState:(Boolean)->Unit={}) {
    val lists by remember(dao) { dao.lists() }.collectAsStateWithLifecycle(emptyList())
    var selected by rememberSaveable { mutableStateOf("") }
    var selectedDay by rememberSaveable { mutableStateOf(java.time.LocalDate.now().toString()) }
    var showLists by rememberSaveable { mutableStateOf(false) }
    var shoppingMenu by remember { mutableStateOf(false) }
    val current = lists.firstOrNull { it.id == selected } ?: lists.firstOrNull { it.title == "Покупки" && it.day == selectedDay }
    val products by remember(current?.id, selected, selectedDay) { if(selected.isBlank()) dao.itemsForDay(selectedDay) else dao.items(current?.id.orEmpty()) }.collectAsStateWithLifecycle(emptyList())
    val history by remember(dao) { dao.history() }.collectAsStateWithLifecycle(emptyList())
    val frequent = remember(history) { history.groupBy { it.name }.values.sortedByDescending { it.size }.map { it.first() }.take(8) }
    val allGroups by remember(dao) { dao.categories() }.collectAsStateWithLifecycle(emptyList())
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("shopping_display", android.content.Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current
    var grouped by remember { mutableStateOf(prefs.getBoolean("grouped",true)) }
    var order by remember { mutableStateOf(prefs.getString("order","[]").orEmpty()) }
    val groups = remember(order,allGroups) { (runCatching { val a = org.json.JSONArray(order); (0 until a.length()).map { a.getString(it) } }.getOrDefault(emptyList()) + allGroups).distinct().filter { it in allGroups } }
    var storeMode by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var historyQuery by rememberSaveable { mutableStateOf("") }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var listDialog by rememberSaveable { mutableStateOf(false) }
    var listTitle by rememberSaveable { mutableStateOf("") }
    var listDate by rememberSaveable { mutableStateOf("") }
    var listEditId by rememberSaveable { mutableStateOf("") }
    var repeatId by rememberSaveable { mutableStateOf("") }
    var addAfterList by rememberSaveable { mutableStateOf(false) }
    var productDialog by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf("") }
    var targetId by rememberSaveable { mutableStateOf("") }
    var productQuery by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var quantity by rememberSaveable { mutableStateOf("") }
    var unit by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    var voicePreview by rememberSaveable { mutableStateOf("") }
    var voiceOpen by rememberSaveable { mutableStateOf(false) }
    var collapsed by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var error by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    ReportEditorState(productDialog || listDialog || voiceOpen || showHistory || showSettings,onEditorState)
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    fun showVoicePreview(spoken: String) {
        voicePreview=spoken
        productDialog=false
        voiceOpen=true
    }
    fun cancelVoicePreview() {
        voiceOpen=false
        productDialog=true
    }
    fun openProduct(item: ShoppingItem? = null, listId: String = item?.listId ?: current?.id.orEmpty()) {
        if (listId.isBlank()) { listTitle = ""; repeatId = "";listDate="";listEditId=""; addAfterList = true; listDialog = true; return }
        targetId = listId; editingId = item?.id.orEmpty()
        title=item?.title.orEmpty(); quantity=item?.quantity.orEmpty(); unit=item?.unit.orEmpty(); category=item?.category.orEmpty()
        error=""; productDialog=true
    }
    LaunchedEffect(request, lists) {
        if(request.startsWith("open:p:")) { dao.findItem(request.removePrefix("open:p:"))?.let { selected=it.listId; showHistory=false;showSettings=false;storeMode=false;openProduct(it,it.listId) };consumeAdd() }
        else if(request.startsWith("open:l:") && lists.any{it.id==request.removePrefix("open:l:")}) { selected=request.removePrefix("open:l:");showHistory=false;showSettings=false;storeMode=false;productDialog=false;listDialog=false;voiceOpen=false;productQuery="";consumeAdd() }
        else if (request == "purchase-current") {
            val list = current ?: dao.ensureDailyList(selectedDay)
            selected = list.id; storeMode = false; showHistory = false; showSettings = false
            openProduct(listId = list.id); consumeAdd()
        }
        else if (request.startsWith("purchase:") || request == "purchase") {
            val date = request.removePrefix("purchase:").takeIf { it != request }.orEmpty().ifBlank { java.time.LocalDate.now().toString() }
            val list = dao.ensureDailyList(date)
            selectedDay=date;selected = ""; storeMode = false; showHistory = false; showSettings = false
            openProduct(listId = list.id); consumeAdd()
        }
    }
    BackHandler(enabled = storeMode || showHistory || showSettings || showLists || selected.isNotBlank()) { storeMode = false; showHistory = false; showSettings = false; showLists=false;selected="" }
    fun execute(action: suspend () -> Unit) {
        if (busy) return
        busy = true; error = ""
        scope.launch {
            try { action(); ReminderWorker.refresh(context) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { error = "Не удалось сохранить изменение. Попробуйте снова." }
            finally { busy = false }
        }
    }
    if (listDialog) AlertDialog(onDismissRequest = { if (!busy) listDialog = false }, title = { Text(if(listEditId.isNotBlank())"Редактировать список" else if (repeatId.isBlank()) "Новый список" else "Повторить список") },
        text = { Column { OutlinedTextField(listTitle,{listTitle=it},label={Text("Название списка")},trailingIcon={VoiceInput { listTitle=it }},modifier=Modifier.fillMaxWidth())
            OutlinedButton(onClick={
                val d=runCatching{java.time.LocalDate.parse(listDate)}.getOrDefault(java.time.LocalDate.now())
                android.app.DatePickerDialog(context,{_,y,m,dd->listDate=java.time.LocalDate.of(y,m+1,dd).toString()},d.year,d.monthValue-1,d.dayOfMonth).show()
            },modifier=Modifier.fillMaxWidth()){Text(if(listDate.isBlank())"Выбрать дату (необязательно)" else runCatching{cycleDate(java.time.LocalDate.parse(listDate))}.getOrDefault(listDate))}
            if(listDate.isNotBlank())TextButton(onClick={listDate=""}){Text("Без даты")}
            if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error) } },
        confirmButton = { TextButton(enabled = !busy && listTitle.isNotBlank(),onClick = {
            val list=ShoppingList(listEditId.ifBlank{UUID.randomUUID().toString()},listTitle.trim(),day=listDate)
            execute { if(listEditId.isNotBlank())dao.updateList(list.id,list.title,list.day) else if(repeatId.isBlank()) dao.addList(list) else dao.repeatList(repeatId,list);selected=list.id;showLists=false;listDialog=false;listEditId=""
                if(addAfterList) { openProduct(listId=list.id); addAfterList=false }
            }
        }) { Text(if(listEditId.isBlank())"Создать" else "Сохранить") } }, dismissButton = { TextButton(enabled=!busy,onClick={listDialog=false;addAfterList=false}){Text("Отмена")} })
    if (productDialog) AlertDialog(onDismissRequest = { if (!busy) productDialog=false }, title={Text(if(editingId.isBlank()) "Добавить продукт" else "Изменить продукт")},
        text={Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement=Arrangement.spacedBy(8.dp)) {
            if (lists.size > 1 && editingId.isBlank()) {
                var choose by remember { mutableStateOf(false) }
                Box { TextButton(onClick={choose=true}) { Text("Список: "+lists.firstOrNull{it.id==targetId}?.title.orEmpty()) }; DropdownMenu(choose,{choose=false}) { lists.forEach { list -> DropdownMenuItem(text={Text(listLabel(list))},onClick={targetId=list.id;choose=false}) } } }
            }
            OutlinedTextField(title,{title=it},label={Text("Продукт")},modifier=Modifier.fillMaxWidth(),trailingIcon={Box(Modifier.testTag("shopping-product-mic")) { VoiceInput { if(editingId.isBlank())showVoicePreview(it)else title=it } }})
            if (editingId.isBlank()) Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) { Box(Modifier.testTag("shopping-bulk-mic")){VoiceInput(::showVoicePreview)}; Text("Продиктовать несколько покупок") }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedTextField(quantity,{quantity=it},label={Text("Количество")},modifier=Modifier.weight(1f))
                OutlinedTextField(unit,{unit=it},label={Text("Ед.")},modifier=Modifier.weight(1f))
            }
            OutlinedTextField(category,{category=it},label={Text("Категория (авто)")},modifier=Modifier.fillMaxWidth(),trailingIcon={VoiceInput { category=it }})
            if (editingId.isBlank() && frequent.isNotEmpty()) { Text("Частые продукты",style=MaterialTheme.typography.titleSmall);frequent.take(4).forEach { e -> TextButton(onClick={title=e.title;quantity=e.quantity;unit=e.unit;category=e.category}){Text(e.title)} } }
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        }},
        confirmButton={TextButton(enabled=!busy && title.isNotBlank() && targetId.isNotBlank(),onClick={
            val id=editingId; val listId=targetId; val name=title.trim();val qty=quantity.trim();val measure=unit.trim();val manual=category.trim()
            execute {
                val group=manual.ifBlank{dao.rememberedCategory(ProductCategories.key(name))?:ProductCategories.suggest(name)}
                if(id.isBlank()) dao.addCategorized(ShoppingItem(UUID.randomUUID().toString(),listId,name,qty,measure,group),manual.isNotBlank())
                else { val item=dao.findItem(id)?:error("Продукт не найден");dao.updateItem(item.copy(title=name,quantity=qty,unit=measure,category=group));if(manual.isNotBlank())dao.rememberCategory(ProductCategory(ProductCategories.key(name),group)) }
                if(selected.isNotBlank())selected=listId; productDialog=false
            }
        }){Text("Сохранить")}},dismissButton={TextButton(enabled=!busy,onClick={productDialog=false}){Text("Отмена")}})
    if(voiceOpen) AlertDialog(onDismissRequest={if(!busy)cancelVoicePreview()},title={Text("Проверить покупки")},text={Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("Проверьте отдельные продукты. При необходимости добавьте запятую или новую строку.")
        OutlinedTextField(voicePreview,{voicePreview=it},modifier=Modifier.fillMaxWidth())
        val entries=VoiceProducts.parse(voicePreview)
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        val categories=remember(entries){mutableStateMapOf<String,String>()}
        LaunchedEffect(entries){entries.forEach{categories[it.title]=dao.rememberedCategory(ProductCategories.key(it.title))?:ProductCategories.suggest(it.title)}}
        entries.groupBy{categories[it.title]?:ProductCategories.suggest(it.title)}.forEach{(group,items)->
            Text(group,style=MaterialTheme.typography.titleMedium)
            items.forEach{ Text("• "+listOf(it.title,it.quantity,it.unit).filter{v->v.isNotBlank()}.joinToString(" ")) }
        }
    }},confirmButton={TextButton(enabled=!busy&&targetId.isNotBlank()&&VoiceProducts.parse(voicePreview).isNotEmpty(),onClick={
        val entries=VoiceProducts.parse(voicePreview);val list=targetId
        execute { dao.addIngredients(list,entries);grouped=true;prefs.edit().putBoolean("grouped",true).apply();selected=list;voiceOpen=false;productDialog=false;voicePreview="" }
    }){Text("Добавить")}},dismissButton={TextButton(enabled=!busy,onClick={cancelVoicePreview()}){Text("Отмена")}})
    if(confirmClear) AlertDialog(onDismissRequest={confirmClear=false},title={Text("Очистить историю покупок?")},text={Text("Сами списки останутся без изменений.")},confirmButton={TextButton(enabled=!busy,onClick={execute{dao.clearHistory();confirmClear=false}}){Text("Очистить")}},dismissButton={TextButton(onClick={confirmClear=false}){Text("Отмена")}})
    fun LazyListScope.controls() {
        item { PlannerCard {
            if(!storeMode) {
                val today=java.time.LocalDate.now()
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    listOf(today to "Сегодня",today.plusDays(1) to "Завтра").forEach{(date,label)->
                        if(selected.isBlank() && selectedDay==date.toString()) PlannerButton(onClick={},modifier=Modifier.weight(1f)){Text(label)}
                        else OutlinedButton(onClick={selectedDay=date.toString();selected="";showHistory=false;showSettings=false;showLists=false;productQuery=""},modifier=Modifier.weight(1f)){Text(label)}
                    }
                    OutlinedButton(onClick={
                        val d=java.time.LocalDate.parse(selectedDay)
                        android.app.DatePickerDialog(context,{_,y,m,dd->selectedDay=java.time.LocalDate.of(y,m+1,dd).toString();selected="";showLists=false;showHistory=false;showSettings=false;productQuery=""},d.year,d.monthValue-1,d.dayOfMonth).show()
                    }) { Text("Дата") }
                }
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    Text(if(selected.isNotBlank())current?.let(::listLabel).orEmpty() else cycleDate(java.time.LocalDate.parse(selectedDay)),style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
                    Box {
                        IconButton(onClick={shoppingMenu=true},modifier=Modifier.testTag("shopping-options")){Text("⋮",style=MaterialTheme.typography.titleLarge,modifier=Modifier.semantics { contentDescription = "Параметры покупок" })}
                        DropdownMenu(expanded=shoppingMenu,onDismissRequest={shoppingMenu=false}){
                            DropdownMenuItem(text={Text("История и часто покупаемые")},onClick={shoppingMenu=false;storeMode=false;showHistory=!showHistory;showSettings=false;showLists=false})
                            DropdownMenuItem(text={Text("Дополнительные списки")},onClick={shoppingMenu=false;storeMode=false;showLists=!showLists;showHistory=false;showSettings=false})
                            DropdownMenuItem(text={Text("Настроить группы")},onClick={shoppingMenu=false;storeMode=false;showSettings=!showSettings;showHistory=false;showLists=false})
                        }
                    }
                }
                if(!showSettings && !showHistory && !showLists) PurchaseQuickEntry(key=selected.ifBlank{selectedDay}) { items ->
                    if(selected.isBlank())dao.addDailyProducts(selectedDay,items)
                    else current?.let{dao.addIngredients(it.id,items)} ?: error("Список недоступен")
                }
            }
            if(!showHistory && !showSettings && !showLists) {
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Text("Группировка по категориям",Modifier.weight(1f));Switch(grouped,{grouped=it;prefs.edit().putBoolean("grouped",it).apply()})}
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Text("Режим магазина",Modifier.weight(1f));Switch(storeMode,{storeMode=it})}
            }
            if(!storeMode) {
                if(showLists)OutlinedButton(onClick={listTitle="";repeatId="";listDate="";listEditId="";addAfterList=false;listDialog=true},modifier=Modifier.fillMaxWidth()){Text("Новый список")}
            }
        } }
        if(!storeMode && showSettings) {
            item { PlannerCard{Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Text("Группировать продукты",Modifier.weight(1f));Switch(grouped,{grouped=it;prefs.edit().putBoolean("grouped",it).apply()})}} }
            items(groups,key={"group-order:"+it}){group->PlannerCard { Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){ Text(group,Modifier.weight(1f)); val n=groups.indexOf(group)
                fun move(delta:Int){val next=groups.toMutableList();next.add(n+delta,next.removeAt(n));order=org.json.JSONArray(next).toString();prefs.edit().putString("order",order).apply()}
                TextButton(enabled=n>0,onClick={move(-1)}){Text("↑")};TextButton(enabled=n<groups.lastIndex,onClick={move(1)}){Text("↓")}
            } } }
        }
        if(!storeMode && showHistory) {
            if(frequent.isNotEmpty())item { PlannerCard {
                Text("Часто покупаемые",style=MaterialTheme.typography.titleMedium)
                frequent.forEach{ entry ->
                    Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                        Text(listOf(entry.title,entry.quantity,entry.unit).filter{it.isNotBlank()}.joinToString(" "),Modifier.weight(1f))
                        TextButton(onClick={execute{
                            val ingredient=Ingredient(entry.title,entry.quantity,entry.unit)
                            if(selected.isBlank())dao.addDailyProducts(selectedDay,listOf(ingredient))
                            else current?.let{dao.addIngredients(it.id,listOf(ingredient))}
                        }}){Text("+")}
                    }
                }
            } }
            item { PlannerCard { OutlinedTextField(historyQuery,{historyQuery=it},label={Text("Поиск в истории")},trailingIcon={VoiceInput{historyQuery=it}},modifier=Modifier.fillMaxWidth());TextButton(enabled=history.isNotEmpty(),onClick={confirmClear=true}){Text("Очистить историю")};if(history.isEmpty())Text("История пока пуста") } }
            items(history.filter{SearchText.matches(historyQuery,it.title,it.category)},key={"history:"+it.itemId}){e->PlannerCard{Text(e.title,style=MaterialTheme.typography.titleMedium);Text(e.quantity+" "+e.unit);Text(java.time.Instant.ofEpochMilli(e.purchasedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString(),style=MaterialTheme.typography.bodySmall)}}
        }
    }
    fun LazyListScope.listPicker() {
        if(!storeMode && showLists && !showHistory && !showSettings && lists.isNotEmpty()){
            item{Text("Списки",style=MaterialTheme.typography.titleMedium)}
            items(lists,key={"list:"+it.id}) { list ->
                PlannerCard { Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    FilterChip(current?.id==list.id,{selected=list.id;showLists=false;productQuery=""},label={Text(listLabel(list))},modifier=Modifier.weight(1f).testTag("shopping-list-" + list.id))
                    RecordMenu(list.title,edit={listEditId=list.id;repeatId="";listTitle=list.title;listDate=list.day;addAfterList=false;listDialog=true},
                        repeat={listEditId="";repeatId=list.id;listTitle=list.title+" (копия)";listDate="";addAfterList=false;listDialog=true}){trash,now->trash.trashShoppingList(list.id,now);if(selected==list.id)selected=""}
                } }
            }
        }
    }
    fun LazyListScope.entries() {
        if(!showLists&&!showHistory&&!showSettings) {
            item{OutlinedTextField(productQuery,{productQuery=it},label={Text("Поиск продуктов")},trailingIcon={VoiceInput{productQuery=it}},modifier=Modifier.fillMaxWidth(),singleLine=true)}
            val visible=products.filter{SearchText.matches(productQuery,it.title,it.category+" "+decodeRecipeSources(it.recipeSources).joinToString(" "))}
            val groupedItems=if(grouped)visible.groupBy{it.category}.entries.sortedBy{groups.indexOf(it.key).let{n->if(n<0)Int.MAX_VALUE else n}}.map{it.key to it.value}else listOf("" to visible)
            if(visible.isEmpty())item{EmptyState("Нет покупок","Добавьте продукт на выбранную дату.")}
            groupedItems.forEach{(group,entries)->
                if(grouped)item{TextButton(onClick={collapsed=ArrayList(if(group in collapsed)collapsed.filterNot{it==group}else collapsed+group)}){Text((if(group in collapsed)"▸ " else "▾ ")+group+" ("+entries.size+")")}}
                if(!grouped||group !in collapsed)items(entries.sortedBy{it.bought},key={it.id}){p->ShoppingProductCard(p,storeMode,{execute{dao.setBought(p.id,!p.bought)}},{openProduct(p)})}
            }
        }
        if(error.isNotBlank())item{Text(error,color=MaterialTheme.colorScheme.error)}
    }
    val compactScroll=rememberLazyListState()
    val controlsScroll=rememberLazyListState()
    val entriesScroll=rememberLazyListState()
    if(wide && !showHistory && !showSettings) {
        Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            LazyColumn(Modifier.weight(0.9f).testTag("shopping-controls"),state=controlsScroll,contentPadding=PaddingValues(top=8.dp,bottom=84.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){controls();listPicker()}
            LazyColumn(Modifier.weight(1.1f).testTag("shopping-products"),state=entriesScroll,contentPadding=PaddingValues(top=8.dp,bottom=84.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){entries()}
        }
    } else LazyColumn(Modifier.fillMaxSize().testTag("shopping-products"),state=compactScroll,contentPadding=PaddingValues(top=8.dp,bottom=84.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        controls(); entries(); listPicker()
    }
}

internal fun listLabel(list:ShoppingList):String = list.title + if(list.day.isBlank()) "" else " · "+runCatching{java.time.LocalDate.parse(list.day).format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy"))}.getOrDefault(list.day)
@Composable
internal fun ShoppingProductCard(product:ShoppingItem,storeMode:Boolean,toggle:()->Unit,edit:()->Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=2.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min=if(storeMode)64.dp else 48.dp).clickable(onClick=toggle),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(product.bought,onCheckedChange=null)
                Text(shoppingProductLabel(product),modifier=Modifier.weight(1f).padding(start=8.dp),style=if(storeMode)MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,textDecoration=if(product.bought)androidx.compose.ui.text.style.TextDecoration.LineThrough else androidx.compose.ui.text.style.TextDecoration.None,color=if(product.bought)MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            }
            if(!storeMode) RecordMenu(product.title,edit=edit){trash,now->trash.trashShoppingItem(product.id,now)}
        }
    }
}

internal fun decodeRecipeSources(value:String):List<String> = runCatching {
    val array=org.json.JSONArray(value)
    (0 until array.length()).map { array.getString(it) }.filter { it.isNotBlank() }.distinct()
}.getOrDefault(emptyList())
internal fun encodeRecipeSources(values:List<String>):String = org.json.JSONArray(values.distinct()).toString()
internal fun shoppingProductLabel(product:ShoppingItem):String {
    val sources=decodeRecipeSources(product.recipeSources)
    return listOf(product.title,listOf(product.quantity,product.unit).filter{it.isNotBlank()}.joinToString(" ")).filter{it.isNotBlank()}.joinToString(" — ") + if(sources.isEmpty()) "" else sources.joinToString(", ",prefix=" (",postfix=")")
}
