package ru.planner.standalone

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

@Entity(tableName = "recipe_groups")
data class RecipeGroup(@PrimaryKey val id: String, val title: String, @ColumnInfo(defaultValue = "0") val deletedAt: Long = 0)

@Entity(tableName = "recipes", foreignKeys = [ForeignKey(entity = RecipeGroup::class, parentColumns = ["id"], childColumns = ["groupId"], onDelete = ForeignKey.SET_NULL)], indices = [Index("groupId")])
data class Recipe(@PrimaryKey val id: String, val groupId: String?, val title: String, val ingredients: String, val steps: String, val servings: String, val duration: String, val photo: String, val source: String, @ColumnInfo(defaultValue = "0") val deletedAt: Long = 0, @ColumnInfo(defaultValue = "'{}'") val stepPhotos: String = "{}", @ColumnInfo(defaultValue = "''") val sauce: String = "", @ColumnInfo(defaultValue = "0") val isFavorite: Boolean = false)

@Dao
interface RecipeDao {
    @Query("SELECT * FROM recipes WHERE deletedAt = 0 ORDER BY isFavorite DESC, title")
    fun recipes(): Flow<List<Recipe>>
    @Query("SELECT * FROM recipe_groups WHERE deletedAt = 0 ORDER BY title")
    fun groups(): Flow<List<RecipeGroup>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addGroup(group: RecipeGroup)
    @Query("UPDATE recipe_groups SET title = :title WHERE id = :id AND deletedAt = 0") suspend fun renameGroup(id:String,title:String)
    @Upsert suspend fun save(recipe: Recipe)
    @Query("UPDATE recipes SET isFavorite = :favorite WHERE id = :id AND deletedAt = 0") suspend fun setFavorite(id: String, favorite: Boolean)
    @Query("SELECT COUNT(*) FROM recipes WHERE id LIKE 'chester-%'") suspend fun chesterCount(): Int
    @Query("SELECT * FROM recipes WHERE id = :id AND deletedAt = 0") suspend fun recipeById(id: String): Recipe?
    @Query("UPDATE recipes SET photo = :photo WHERE id = :id AND photo = '' AND deletedAt = 0")
    suspend fun linkBundledPhotoIfMissing(id: String, photo: String)
    @Query("UPDATE recipes SET stepPhotos = :photos WHERE id = :id AND stepPhotos = :originalPhotos AND steps = :originalSteps AND deletedAt = 0")
    suspend fun linkBundledStepPhotos(id: String, photos: String, originalPhotos: String, originalSteps: String)
    @Transaction
    suspend fun seedChesterIfEmpty(groupsToSeed: List<RecipeGroup>, recipesToSeed: List<Recipe>) {
        if (chesterCount() > 0) return
        groupsToSeed.forEach { addGroup(it) }
        recipesToSeed.forEach { save(it) }
    }
}

/** Decode only a small local thumbnail; never download a second copy of the recipe photo. */
internal fun decodeRecipeThumbnail(file: File, maxSize: Int = 320): Bitmap? {
    return runCatching {
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSize) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
}

@Composable
private fun RecipeThumbnail(recipe: Recipe, modifier: Modifier = Modifier.size(76.dp), large:Boolean=false, description:String = "Главное фото: " + recipe.title) {
    val context = LocalContext.current
    val file = remember(context, recipe.photo) {
        recipe.photo.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,100}")) }
            ?.let { File(File(context.filesDir, "recipe_photos"), it) }
    }
    var bitmap by remember(file) { mutableStateOf<Bitmap?>(null) }
    var loaded by remember(file) { mutableStateOf(file == null) }
    LaunchedEffect(file,large) {
        bitmap = withContext(Dispatchers.IO) { file?.let { decodeRecipeThumbnail(it,if(large) 900 else 420) } }
        loaded = true
    }
    Box(
        modifier = modifier.clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = description,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else if (loaded) {
            Text("Нет фото", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(4.dp))
        }
    }
}

@Composable
private fun RecipeStepPhoto(photoId: String, modifier:Modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp)) {
    val context = LocalContext.current
    var bitmap by remember(photoId) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(photoId) {
        bitmap = withContext(Dispatchers.IO) {
            val safeId = photoId.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,100}")) } ?: return@withContext null
            val file = File(File(context.filesDir, "recipe_photos"), safeId)
            decodeRecipeThumbnail(file, 420)
        }
    }
    bitmap?.let {
        Image(
            bitmap = it.asImageBitmap(),
            contentDescription = "Фотография шага приготовления",
            modifier = modifier.clip(RoundedCornerShape(12.dp)),
            contentScale = ContentScale.Crop
        )
    }
}

@Composable
fun Recipes(dao: RecipeDao, shopping: ShoppingDao, wide: Boolean, sharedUrl: String, consumeShare: () -> Unit, request: String = "", consumeAdd: () -> Unit = {}, onEditorState:(Boolean)->Unit={}, openShopping:(String)->Unit={}) {
    val recipes by remember(dao) { dao.recipes() }.collectAsStateWithLifecycle(emptyList())
    val groups by remember(dao) { dao.groups() }.collectAsStateWithLifecycle(emptyList())
    val context = LocalContext.current
    var message by rememberSaveable { mutableStateOf("") }
    var photoPackMessage by rememberSaveable { mutableStateOf("") }
    val seedPrefs = remember(context) { context.getSharedPreferences("chester_catalog", android.content.Context.MODE_PRIVATE) }
    var catalogueLoading by remember(dao) { mutableStateOf(!seedPrefs.getBoolean("seeded", false)) }
    LaunchedEffect(dao) {
        if (seedPrefs.getBoolean("seeded", false) && seedPrefs.getBoolean("bundled_photos_v1", false) && seedPrefs.getBoolean("bundled_sauce_photos_v1", false)) return@LaunchedEffect
        try {
            val catalogText = withContext(Dispatchers.IO) { context.assets.open("chester/catalog.json").bufferedReader().use { it.readText() } }
            val root = org.json.JSONObject(catalogText)
            val saucePhotos = withContext(Dispatchers.IO) { org.json.JSONObject(context.assets.open("chester/sauce-photos/credits.json").bufferedReader().use { it.readText() }) }
            val all = mutableListOf<Recipe>()
            val groupTitles = linkedSetOf<String>()
            fun readEntries(key: String) {
                val array = root.getJSONArray(key)
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    val category = item.optString("category", "Chester")
                    groupTitles += category
                    all += Recipe(
                        id = item.getString("id"),
                        groupId = "chester-group-" + category.hashCode().toUInt().toString(16),
                        title = item.getString("title"),
                        ingredients = Ingredients.formatImported(item.optString("ingredients")),
                        steps = item.optString("steps"),
                        servings = item.optString("servings"),
                        duration = item.optString("duration"),
                        photo = item.optString("photo").ifBlank { item.getString("id").takeIf { saucePhotos.has(it) }.orEmpty() },
                        source = item.optString("source"),
                        stepPhotos = item.optString("stepPhotos", "{}"),
                        sauce = item.optString("sauce")
                    )
                }
            }
            readEntries("recipes")
            readEntries("sauces")
            val seededGroups = groupTitles.map { title -> RecipeGroup("chester-group-" + title.hashCode().toUInt().toString(16), title) }
            withContext(Dispatchers.IO) {
                val directory = File(context.filesDir, "recipe_photos")
                check(directory.isDirectory || directory.mkdirs()) { "Не удалось создать папку фотографий" }
                fun copyPhoto(photoId: String) {
                    val saucePhoto = photoId.matches(Regex("chester-sauce-[0-9]{2}")) && saucePhotos.has(photoId)
                    require(saucePhoto || photoId.matches(Regex("chester-[0-9]{3}(?:-step-[0-9]{2})?")))
                    val target = File(directory, photoId)
                    if (target.isFile && target.length() > 0L) return
                    val temporary = File.createTempFile(".chester-", ".part", directory)
                    try {
                        context.assets.open(if (saucePhoto) "chester/sauce-photos/$photoId.png" else "chester/photos/$photoId.jpg").use { input ->
                            temporary.outputStream().use { output -> input.copyTo(output) }
                        }
                        check(temporary.length() > 0L)
                        check(temporary.renameTo(target)) { "Не удалось сохранить фотографию $photoId" }
                    } finally { temporary.delete() }
                }
                // Publish a new catalogue only after all referenced files exist. If copying is
                // interrupted, no partially populated catalogue reaches the user; retry is safe.
                // A previously seeded catalogue must not be restored after the owner deletes recipes.
                if (!seedPrefs.getBoolean("seeded", false)) {
                    if (dao.chesterCount() == 0) {
                        all.forEach { entry ->
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            if (entry.photo.isNotBlank()) copyPhoto(entry.photo)
                            val photos = org.json.JSONObject(entry.stepPhotos)
                            photos.keys().forEach { copyPhoto(photos.getString(it)) }
                        }
                        dao.seedChesterIfEmpty(seededGroups, all)
                    }
                    seedPrefs.edit().putBoolean("seeded", true).apply()
                }
                all.forEach { entry ->
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val existing = dao.recipeById(entry.id) ?: return@forEach
                    if (entry.photo.isNotBlank() && (existing.photo == entry.photo || (existing.photo.isBlank() && (!saucePhotos.has(entry.id) || existing.title == entry.title)))) {
                        copyPhoto(entry.photo)
                        if (existing.photo.isBlank()) dao.linkBundledPhotoIfMissing(entry.id, entry.photo)
                    }
                    val supplied = org.json.JSONObject(entry.stepPhotos)
                    val linked = org.json.JSONObject(existing.stepPhotos)
                    var changed = false
                    supplied.keys().forEach { key ->
                        val photoId = supplied.getString(key)
                        val current = linked.optString(key)
                        // Do not attach an image to an instruction changed by the user.
                        if (current == photoId || (current.isBlank() && existing.steps == entry.steps)) {
                            copyPhoto(photoId)
                            if (current.isBlank()) {
                                linked.put(key, photoId)
                                changed = true
                            }
                        }
                    }
                    if (changed) dao.linkBundledStepPhotos(entry.id, linked.toString(), existing.stepPhotos, existing.steps)
                }
                seedPrefs.edit().putBoolean("bundled_photos_v1", true).putBoolean("bundled_sauce_photos_v1", true).apply()
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            message = "Не удалось загрузить каталог Chester: ${error.message?.take(100).orEmpty()}"
        } finally {
            catalogueLoading = false
        }
    }
    var importDialog by rememberSaveable { mutableStateOf(false) }
    var importUrl by rememberSaveable { mutableStateOf("") }
    var transfer by rememberSaveable { mutableStateOf(false) }
    var transferDate by rememberSaveable { mutableStateOf(java.time.LocalDate.now().toString()) }
    var transferTitle by rememberSaveable { mutableStateOf("") }
    var transferredList by rememberSaveable { mutableStateOf("") }
    var transferIngredients by rememberSaveable { mutableStateOf("") }
    var selectedIngredients by rememberSaveable { mutableStateOf(arrayListOf<Int>()) }
    var transferError by rememberSaveable { mutableStateOf("") }
    fun startTransfer(text: String, recipeTitle:String, selection:Set<Int> = emptySet()) {
        transferIngredients = text
        selectedIngredients = ArrayList(Ingredients.parse(text).indices.filter { selection.isEmpty() || it in selection })
        transferDate = java.time.LocalDate.now().toString()
        transferTitle = recipeTitle.trim()
        transferredList = ""
        transferError = ""
        transfer = true
    }
    val scope = rememberCoroutineScope()
    var filter by rememberSaveable { mutableStateOf("") }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var showGroups by rememberSaveable { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var detailId by rememberSaveable { mutableStateOf("") }
    val detail=recipes.firstOrNull{it.id==detailId}
    var query by rememberSaveable { mutableStateOf("") }
    var groupName by rememberSaveable { mutableStateOf("") }
    var groupEditId by rememberSaveable { mutableStateOf("") }
    var newGroup by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var id by rememberSaveable { mutableStateOf("") }
    var groupId by rememberSaveable { mutableStateOf<String?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    var ingredients by rememberSaveable { mutableStateOf("") }
    var steps by rememberSaveable { mutableStateOf("") }
    var sauce by rememberSaveable { mutableStateOf("") }
    var servings by rememberSaveable { mutableStateOf("") }
    var duration by rememberSaveable { mutableStateOf("") }
    var photo by rememberSaveable { mutableStateOf("") }
    var stepPhotos by rememberSaveable { mutableStateOf("{}") }
    var selectedStep by rememberSaveable { mutableStateOf<String?>(null) }
    var source by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    ReportEditorState(editing || detail!=null || transfer || importDialog || newGroup,onEditorState)
    var error by rememberSaveable { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val step = selectedStep
            busy = true
            scope.launch {
                try {
                    val filename = withContext(Dispatchers.IO) {
                        val dir = File(context.filesDir, "recipe_photos").apply { mkdirs() }
                        val file = File(dir, UUID.randomUUID().toString())
                        try {
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                file.outputStream().use { output ->
                                    val buffer = ByteArray(8192)
                                    var total = 0L
                                    while (true) {
                                        val n = input.read(buffer)
                                        if (n < 0) break
                                        total += n
                                        require(total <= 20L * 1024 * 1024) { "Фото слишком большое" }
                                        output.write(buffer, 0, n)
                                    }
                                }
                            } ?: error("Не удалось открыть фото")
                            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFile(file.path, options)
                            require(options.outWidth > 0 && options.outHeight > 0)
                            file.name
                        } catch (e: Exception) { file.delete(); throw e }
                    }
                    if (step == null) photo = filename else stepPhotos = org.json.JSONObject(stepPhotos).put(step, filename).toString()
                    selectedStep = null
                    error = ""
                } catch (e: Exception) { error = "Не удалось сохранить фото (до 20 МБ)" }
                finally { busy = false }
            }
        }
    }
    val photoPackPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            photoPackMessage = ""
            scope.launch {
                try {
                    val imported = withContext(Dispatchers.IO) {
                        val validIds = recipes.map { it.id }.filter { it.startsWith("chester-") }.toSet()
                        val input = context.contentResolver.openInputStream(uri) ?: error("Не удалось открыть архив")
                        input.use {
                            ChesterPhotoPack.extract(it, File(context.filesDir, "recipe_photos"), validIds)
                        }
                    }
                    withContext(Dispatchers.IO) {
                        imported.forEach { photoId ->
                            val recipeId = photoId.substringBefore("-step-")
                            dao.recipeById(recipeId)?.let { recipe ->
                                if (photoId == recipeId) {
                                    dao.save(recipe.copy(photo = recipeId))
                                } else {
                                    val step = photoId.substringAfter("-step-").toIntOrNull()
                                    if (step != null) {
                                        val stepPhotos = org.json.JSONObject(recipe.stepPhotos)
                                            .put(step.toString(), photoId).toString()
                                        dao.save(recipe.copy(stepPhotos = stepPhotos))
                                    }
                                }
                            }
                        }
                    }
                    val mainCount = imported.count { "-step-" !in it }
                    val stepCount = imported.size - mainCount
                    photoPackMessage = "Загружено фото Chester: $mainCount основных и $stepCount пошаговых"
                } catch (e: Exception) {
                    photoPackMessage = "Не удалось загрузить фото: ${e.message?.take(120).orEmpty()}"
                } finally {
                    busy = false
                }
            }
        }
    }
    fun open(recipe: Recipe?) {
        if(recipe==null) detailId=""
        id = recipe?.id ?: UUID.randomUUID().toString()
        groupId = if (recipe != null) recipe.groupId else filter.takeIf { it.isNotBlank() }
        title = recipe?.title ?: ""
        ingredients = recipe?.ingredients ?: ""
        steps = recipe?.steps ?: ""
        sauce = recipe?.sauce ?: ""
        servings = recipe?.servings ?: ""
        duration = recipe?.duration ?: ""
        photo = recipe?.photo ?: ""
        stepPhotos = recipe?.stepPhotos ?: "{}"
        selectedStep = null
        source = recipe?.source ?: ""
        error = ""
        editing = true
    }
    LaunchedEffect(request,recipes) { if (request == "recipe") { if (!editing) open(null); consumeAdd() } else if(request.startsWith("open:r:")) recipes.firstOrNull{it.id==request.removePrefix("open:r:")}?.let{filter=it.groupId.orEmpty();query="";favoritesOnly=false;detailId=it.id;editing=false;consumeAdd()} }
    BackHandler(enabled = (editing || detail!=null) && !busy && !importDialog && !transfer) { if(editing)editing=false else detailId="" }
    LaunchedEffect(sharedUrl, editing, busy) {
        if (sharedUrl.isNotBlank() && !editing && !busy) {
            importUrl = sharedUrl
            error = ""
            importDialog = true
            consumeShare()
        }
    }
    if (importDialog) AlertDialog(onDismissRequest = { if (!busy) importDialog = false },
        title = { Text("Импорт рецепта по ссылке") },
        text = { Column {
            Text("Вставьте адрес страницы рецепта, не адрес поисковой выдачи.")
            OutlinedTextField(importUrl, { importUrl = it }, label = { Text("Ссылка на рецепт") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                trailingIcon = { TextButton(onClick = { val clip = context.getSystemService(android.content.ClipboardManager::class.java).primaryClip; importUrl = clip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty() }) { Text("Вставить") } })
            if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        } },
        confirmButton = { TextButton(enabled = !busy && SharedRecipeLink.extract(importUrl) != null, onClick = {
            val url = SharedRecipeLink.extract(importUrl) ?: return@TextButton
            if (recipes.any { it.source.trimEnd('/') == url.trimEnd('/') }) {
                error = "Рецепт с этой ссылкой уже сохранён"
            } else {
                busy = true
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) { RecipeImporter.fetch(url) }
                        val localPhoto = withContext(Dispatchers.IO) { runCatching { RecipeImporter.savePhoto(context, result.image, referer = result.source) }.getOrDefault("") }
                        open(null)
                        title = result.title; ingredients = Ingredients.formatImported(result.ingredients); steps = result.steps
                        servings = result.servings; duration = result.duration; source = result.source; photo = localPhoto
                        importDialog = false
                        if (photo.isBlank()) error = "Выбери главное фото вручную"
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = "Не удалось импортировать: " + (e.message?.take(160) ?: "проверьте сеть и адрес") }
                    finally { busy = false }
                }
            }
        }) { Text("Импортировать") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { importDialog = false; error = "" }) { Text("Отмена") } })
    if (transfer) {
        val entries = Ingredients.parse(transferIngredients)
        val chosen = entries.filterIndexed { index, _ -> index in selectedIngredients }
        AlertDialog(onDismissRequest = { if (!busy) transfer = false },
            title = { Text("Добавить ингредиенты в покупки") },
            text = { LazyColumn(modifier = Modifier.testTag("transfer-dialog-list"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item {
                    Text("День покупок", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(enabled=!busy,onClick={
                        val date=java.time.LocalDate.parse(transferDate)
                        android.app.DatePickerDialog(context,{_,y,m,d->transferDate=java.time.LocalDate.of(y,m+1,d).toString()},date.year,date.monthValue-1,date.dayOfMonth).show()
                    },modifier=Modifier.fillMaxWidth().testTag("transfer-date")) { Text(cycleDate(java.time.LocalDate.parse(transferDate))) }
                    Text("Покупки на выбранный день")
                }
                item {
                    Text("Ингредиенты: выбрано ${chosen.size} из ${entries.size}", style = MaterialTheme.typography.titleMedium)
                    TextButton(enabled = !busy, onClick = {
                        selectedIngredients = if (chosen.size == entries.size) arrayListOf() else ArrayList(entries.indices.toList())
                    }) { Text(if (chosen.size == entries.size) "Снять все отметки" else "Выбрать все") }
                }
                items(entries.size) { index ->
                    val entry = entries[index]
                    val checked = index in selectedIngredients
                    Row(Modifier.fillMaxWidth().testTag("transfer-ingredient-$index").toggleable(value = checked, enabled = !busy,
                        role = Role.Checkbox, onValueChange = { value ->
                            selectedIngredients = ArrayList(selectedIngredients.filter { it != index }.let { if (value) it + index else it })
                        }).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Text(listOf(entry.title, entry.quantity, entry.unit).filter { it.isNotBlank() }.joinToString(" "))
                    }
                }
                if (transferError.isNotBlank()) item { Text(transferError, color = MaterialTheme.colorScheme.error) }
                if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            } },
            confirmButton = { PlannerButton(enabled = !busy && chosen.isNotEmpty() && transferTitle.isNotBlank(), onClick = {
                busy = true
                scope.launch {
                    try {
                        transferredList = shopping.addRecipeIngredients(transferDate, transferTitle, chosen)
                        transfer = false
                        message = "Ингредиенты добавлены в покупки на ${cycleDate(java.time.LocalDate.parse(transferDate))} (${chosen.size})."
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { transferError = "Не удалось добавить ингредиенты. Попробуйте снова." }
                    finally { busy = false }
                }
            }) { Text("Добавить") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { transfer = false }) { Text("Отмена") } })
    }
    if (message.isNotBlank()) AlertDialog(onDismissRequest = { message = "" },
        title = { Text("Готово") }, text = { Text(message) },
        confirmButton = { TextButton(onClick = { message = ""; if(transferredList.isNotBlank()) openShopping(transferredList) }) { Text("Открыть покупки") } }, dismissButton = { TextButton(onClick={message=""}){Text("Закрыть")} })
    if (newGroup) AlertDialog(onDismissRequest = { newGroup = false }, title = { Text(if(groupEditId.isBlank())"Новая группа" else "Редактировать группу") },
        text = { OutlinedTextField(groupName, { groupName = it }, label = { Text("Название") }, trailingIcon = { VoiceInput { groupName = it } }) },
        confirmButton = { TextButton(enabled = groupName.isNotBlank() && !busy, onClick = {
            val group = RecipeGroup(groupEditId.ifBlank{UUID.randomUUID().toString()}, groupName.trim())
            busy = true
            scope.launch { try { if(groupEditId.isBlank())dao.addGroup(group) else dao.renameGroup(group.id,group.title); filter = group.id; newGroup = false; groupName = "";groupEditId="" } catch (e: Exception) { error = "Не удалось создать группу" } finally { busy = false } }
        }) { Text(if(groupEditId.isBlank())"Создать" else "Сохранить") } },
        dismissButton = { TextButton(onClick = { newGroup = false }) { Text("Отмена") } })
    val listingScroll = rememberLazyListState()
    val editorScroll = rememberLazyListState()
    val listing: @Composable () -> Unit = {
        val compact = wide && (detail!=null || editing)
        LazyColumn(state = listingScroll, modifier = Modifier.testTag("recipe-list"), contentPadding = PaddingValues(top=8.dp,bottom=84.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("Рецепты", style = MaterialTheme.typography.headlineLarge, modifier=Modifier.weight(1f))
                Box {
                    IconButton(onClick={addMenu=true},enabled=!busy&&!editing,modifier=Modifier.testTag("recipe-add-menu")){Text("+",style=MaterialTheme.typography.headlineMedium,color=MaterialTheme.colorScheme.primary)}
                    DropdownMenu(addMenu,{addMenu=false}) {
                        DropdownMenuItem(text={Text("Импорт по ссылке")},onClick={addMenu=false;importUrl="";error="";importDialog=true})
                        DropdownMenuItem(text={Text("Новый рецепт вручную")},onClick={addMenu=false;open(null)})
                        DropdownMenuItem(text={Text("Новая группа")},onClick={addMenu=false;groupEditId="";groupName="";newGroup=true})
                        DropdownMenuItem(text={Text("Управление категориями")},onClick={addMenu=false;showGroups=!showGroups})
                        DropdownMenuItem(text={Text("Загрузить фото Chester из ZIP")},onClick={addMenu=false;photoPackPicker.launch(arrayOf("application/zip","application/x-zip-compressed","application/octet-stream"))})
                    }
                }
            } }
            item { OutlinedTextField(query, { query = it }, label = { Text("Поиск рецептов") }, modifier = Modifier.fillMaxWidth(), trailingIcon = { VoiceInput { query = it } },singleLine=true) }
            item { Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                FilterChip(filter.isEmpty()&&!favoritesOnly,{filter="";favoritesOnly=false},label={Text("Все")})
                FilterChip(favoritesOnly,{favoritesOnly=!favoritesOnly},label={Text("♡ Избранное")})
                groups.forEach { group ->
                    val label=if(group.id.startsWith("chester-"))group.title.lowercase().replaceFirstChar{it.uppercase()} else group.title
                    FilterChip(filter==group.id,{filter=group.id;favoritesOnly=false},label={Text(label)})
                }
            } }
            if(photoPackMessage.isNotBlank())item{Text(photoPackMessage,color=if(photoPackMessage.startsWith("Не удалось"))MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)}
            if(showGroups) {
                items(groups,key={"group-"+it.id}){group->Row(verticalAlignment=Alignment.CenterVertically){
                    Text(group.title,Modifier.weight(1f))
                    RecordMenu(group.title,!editing,{groupEditId=group.id;groupName=group.title;newGroup=true}){trash,now->trash.trashRecipeGroup(group.id,now);if(filter==group.id)filter=""}
                }}
            }
            val visible = recipes.filter { (filter.isEmpty() || it.groupId == filter) && (!favoritesOnly || it.isFavorite) && SearchText.matches(query,it.title,it.ingredients+" "+it.sauce) }
            if (visible.isEmpty()) item {
                if (catalogueLoading) {
                    Text("Загрузка каталога Chester…", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else EmptyState("Нет рецептов", "Импортируйте рецепт по ссылке или добавьте его вручную.")
            }
            if(compact)items(visible,key={it.id}){recipe->
                OutlinedCard(onClick={detailId=recipe.id},enabled=!editing,modifier=Modifier.fillMaxWidth().testTag("recipe-card-"+recipe.id)){
                    Row(Modifier.padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        RecipeThumbnail(recipe)
                        Column(Modifier.weight(1f)){Text(recipe.title,style=MaterialTheme.typography.titleSmall);Text(recipe.duration,style=MaterialTheme.typography.bodySmall)}
                        IconButton(onClick={scope.launch{dao.setFavorite(recipe.id,!recipe.isFavorite)}}){Text(if(recipe.isFavorite)"♥" else "♡",color=MaterialTheme.colorScheme.primary)}
                    }
                }
            } else {
                val columns=if(wide)3 else 2
                items(visible.chunked(columns),key={it.first().id}){row->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        row.forEach{recipe->
                            OutlinedCard(onClick={detailId=recipe.id},enabled=!editing,modifier=Modifier.weight(1f).testTag("recipe-card-"+recipe.id)) {
                                Column {
                                    Box {
                                        RecipeThumbnail(recipe,Modifier.fillMaxWidth().aspectRatio(1.25f))
                                        Surface(modifier=Modifier.align(Alignment.TopEnd).padding(4.dp),shape=RoundedCornerShape(24.dp),color=MaterialTheme.colorScheme.surface) {
                                            IconButton(onClick={scope.launch{dao.setFavorite(recipe.id,!recipe.isFavorite)}}){Text(if(recipe.isFavorite)"♥" else "♡",color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.titleLarge)}
                                        }
                                    }
                                    Column(Modifier.padding(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                        Text(recipe.title,style=MaterialTheme.typography.titleSmall)
                                        if(recipe.duration.isNotBlank())Text(recipe.duration,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        repeat(columns-row.size){Spacer(Modifier.weight(1f))}
                    }
                }
            }
            if (error.isNotEmpty()) item { Text(error, color = MaterialTheme.colorScheme.error) }
        }
    }
    fun saveRecipe() {
                    if (recipes.any { it.id != id && ((source.isNotBlank() && it.source.trimEnd('/') == source.trim().trimEnd('/')) || (it.title.equals(title.trim(), true) && it.ingredients.trim() == ingredients.trim())) }) {
                        error = "Такой рецепт уже существует"
                        return
                    }
                    val recipe = Recipe(id, groupId, title.trim(), ingredients, steps, servings, duration, photo, source.trim(), stepPhotos = stepPhotos, sauce = sauce, isFavorite = recipes.firstOrNull { it.id == id }?.isFavorite ?: false)
                    busy = true
                    scope.launch { try { dao.save(recipe); detailId=recipe.id;editing = false; error = "" } catch (e: Exception) { error = "Не удалось сохранить рецепт" } finally { busy = false } }
    }
    val editor: @Composable () -> Unit = {
        if (editing) Column(Modifier.fillMaxSize()) {
            EditorHeader("Рецепт", busy, title.isNotBlank() && (photo.isNotBlank() || source.startsWith("Книга Chester")), { editing = false }, ::saveRecipe)
            PlannerButton(enabled = !busy && title.isNotBlank() && Ingredients.parse(ingredients).isNotEmpty(),
                onClick = { startTransfer(ingredients,title) }, modifier = Modifier.fillMaxWidth().testTag("editor-transfer")) {
                Text("Ингредиенты в покупки")
            }
            if (photo.isBlank()) Text(if (source.startsWith("Книга Chester")) "Для этого рецепта пока нет фото. Можно добавить фото из галереи." else "Главное фото обязательно", color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            LazyColumn(state = editorScroll, modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom=84.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("Рецепт", style = MaterialTheme.typography.titleLarge); if (sharedUrl.isNotBlank()) Text("Получена ссылка. Сохрани текущий рецепт, чтобы открыть импорт.") }
            item {
                var bitmap by remember(photo) { mutableStateOf<android.graphics.Bitmap?>(null) }
                LaunchedEffect(photo) {
                    bitmap = withContext(Dispatchers.IO) {
                        if (photo.isBlank()) null else BitmapFactory.decodeFile(File(File(context.filesDir, "recipe_photos"), photo).path, BitmapFactory.Options().apply { inSampleSize = 4 })
                    }
                }
                bitmap?.let { Image(it.asImageBitmap(), contentDescription = "Фото рецепта", modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)) }
                OutlinedButton(enabled = !busy, onClick = { selectedStep = null; picker.launch("image/*") }) { Text("Выбрать главное фото") }
            }
            item { OutlinedTextField(title, { title = it }, trailingIcon = { VoiceInput { spoken -> title = if (title.isBlank()) spoken else title + " " + spoken } }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth()) }
            item { OutlinedTextField(ingredients, { ingredients = it }, trailingIcon = { VoiceInput { spoken -> ingredients = if (ingredients.isBlank()) spoken else ingredients + " " + spoken } }, label = { Text("Ингредиенты: продукт; количество; единица") }, minLines = 4, modifier = Modifier.fillMaxWidth()) }
            item { Text("Например: Мука; 500; г") }
            item { OutlinedTextField(steps, { steps = it }, trailingIcon = { VoiceInput { spoken -> steps = if (steps.isBlank()) spoken else steps + " " + spoken } }, label = { Text("Приготовление") }, minLines = 5, modifier = Modifier.fillMaxWidth()) }
            item {
                val stepNumbers = Regex("""(?m)^ШАГ\s+(\d+)""").findAll(steps)
                    .mapNotNull { it.groupValues.getOrNull(1)?.toIntOrNull()?.toString() }
                    .distinct().toList()
                if (stepNumbers.isNotEmpty()) {
                    Text("Фотографии шагов", style = MaterialTheme.typography.titleMedium)
                    stepNumbers.forEach { stepNumber ->
                        val imageId = runCatching { org.json.JSONObject(stepPhotos).optString(stepNumber) }.getOrDefault("")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Шаг $stepNumber", modifier = Modifier.weight(1f))
                            TextButton(enabled = !busy, onClick = {
                                selectedStep = stepNumber
                                picker.launch("image/*")
                            }) { Text(if (imageId.isBlank()) "Добавить фото" else "Заменить фото") }
                        }
                        if (imageId.isNotBlank()) RecipeStepPhoto(imageId)
                    }
                }
            }
            item { OutlinedTextField(sauce, { sauce = it }, label = { Text("Соусы, заправки и дополнения") }, minLines = 3, modifier = Modifier.fillMaxWidth()) }
            item { OutlinedTextField(servings, { servings = it }, label = { Text("Порции") }, trailingIcon = { VoiceInput { servings = it } }); OutlinedTextField(duration, { duration = it }, label = { Text("Время") }, trailingIcon = { VoiceInput { duration = it } }) }
            item { OutlinedTextField(source, { source = it }, label = { Text("Источник / примечание") }, modifier = Modifier.fillMaxWidth()) }
            item { FilterChip(groupId == null, { groupId = null }, label = { Text("Без группы") }) }
            items(groups, key = { it.id }) { group -> FilterChip(groupId == group.id, { groupId = group.id }, label = { Text(group.title) }) }
            item {
                if (photo.isBlank()) Text("Для сохранения выберите главное фото.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            }
            }
        } else EmptyState("Редактор рецепта", "Выберите рецепт или импортируйте по ссылке.")
    }
    val details: @Composable () -> Unit = {
        detail?.let { recipe ->
            RecipeDetails(recipe,groups.firstOrNull{it.id==recipe.groupId}?.title.orEmpty(),wide,
                favorite={scope.launch{dao.setFavorite(recipe.id,!recipe.isFavorite)}},
                back={detailId=""},edit={open(recipe)},
                transfer={selection->startTransfer(recipe.ingredients,recipe.title,selection)})
        }
    }
    if (wide && (editing || detail!=null)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(0.85f)) { listing() }; Box(Modifier.weight(1.35f)) { if(editing)editor() else details() }
    } else if (editing) editor() else if(detail!=null)details() else listing()
}


private data class DisplayRecipeStep(val number:String,val title:String,val body:String)

private fun displayRecipeSteps(text:String):List<DisplayRecipeStep> {
    val headings=Regex("""(?m)^ШАГ\s+(\d+)\s*(?:[—–-]\s*)?([^\n]*)$""",RegexOption.IGNORE_CASE).findAll(text).toList()
    if(headings.isEmpty())return text.takeIf{it.isNotBlank()}?.let{listOf(DisplayRecipeStep("","",""+it))}.orEmpty()
    val result=mutableListOf<DisplayRecipeStep>()
    val prefix=text.substring(0,headings.first().range.first).trim()
    if(prefix.isNotBlank())result.add(DisplayRecipeStep("","",prefix))
    headings.forEachIndexed{index,match->
        val end=headings.getOrNull(index+1)?.range?.first ?: text.length
        result.add(DisplayRecipeStep(match.groupValues[1].toIntOrNull()?.toString() ?: match.groupValues[1],match.groupValues[2].trim(),
            text.substring(match.range.last+1,end).trim()))
    }
    return result
}

@Composable
private fun RecipeDetails(recipe:Recipe,category:String,wide:Boolean,favorite:()->Unit,back:()->Unit,edit:()->Unit,transfer:(Set<Int>)->Unit) {
    var selected by rememberSaveable(recipe.id){mutableStateOf(arrayListOf<Int>())}
    val entries=remember(recipe.ingredients){Ingredients.parse(recipe.ingredients)}
    val displaySteps=remember(recipe.steps){displayRecipeSteps(recipe.steps)}
    val photoIds=remember(recipe.stepPhotos){runCatching{org.json.JSONObject(recipe.stepPhotos)}.getOrDefault(org.json.JSONObject())}
    val context = LocalContext.current
    var sauceCredit by remember(recipe.id, recipe.photo) { mutableStateOf<org.json.JSONObject?>(null) }
    LaunchedEffect(recipe.id, recipe.photo) {
        sauceCredit = withContext(Dispatchers.IO) { bundledSauceCredit(context, recipe.id, recipe.photo) }
    }
    val credit = sauceCredit
    var photoCreditOpen by rememberSaveable(recipe.id) { mutableStateOf(false) }
    if (photoCreditOpen && credit != null) AlertDialog(
        onDismissRequest = { photoCreditOpen = false },
        title = { Text("О фотографии") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(credit.optString("label"))
            Text("Автор: " + credit.optString("author"))
            TextButton(onClick = { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(credit.getString("source")))) } }) { Text("Источник фотографии") }
            TextButton(onClick = { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(credit.getString("license")))) } }) { Text("Лицензия") }
            Text(credit.optString("changes"))
        } },
        confirmButton = { TextButton(onClick = { photoCreditOpen = false }) { Text("Закрыть") } }
    )
    val scroll=rememberLazyListState()
    LaunchedEffect(recipe.id){scroll.scrollToItem(0)}
    val ingredientsCard:@Composable ()->Unit = {
        PlannerCard {
            Text("Ингредиенты",style=MaterialTheme.typography.titleLarge)
            entries.forEachIndexed{index,item->
                Row(Modifier.fillMaxWidth().toggleable(value=index in selected,role=Role.Checkbox,onValueChange={checked->
                    selected=ArrayList(selected.filter{it!=index}.let{if(checked)it+index else it})
                }).padding(vertical=3.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Checkbox(index in selected,onCheckedChange=null)
                    Text(item.title,Modifier.weight(1f))
                    val measure=listOf(item.quantity,item.unit).filter{it.isNotBlank()}.joinToString(" ")
                    if(measure.isNotBlank())Text(measure,style=MaterialTheme.typography.bodyMedium)
                }
                if(index<entries.lastIndex)HorizontalDivider()
            }
            if(entries.isEmpty())Text("Ингредиенты не указаны")
        }
    }
    val stepsCard:@Composable ()->Unit = {
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Пошаговое приготовление",style=MaterialTheme.typography.titleLarge)
            displaySteps.forEach{step->
                PlannerCard {
                    val photo=photoIds.optString(step.number)
                    Row(horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.Top){
                        if(photo.isNotBlank())RecipeStepPhoto(photo,Modifier.width(86.dp).height(95.dp))
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                            if(step.number.isNotBlank())Text("Шаг "+step.number,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            if(step.title.isNotBlank())Text(step.title,style=MaterialTheme.typography.titleMedium)
                            if(step.body.isNotBlank())Text(step.body,style=MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            if(displaySteps.isEmpty())Text("Способ приготовления не указан")
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()){
        val twoColumns=wide && maxWidth>=520.dp
        LazyColumn(state=scroll,modifier=Modifier.testTag("recipe-detail"),contentPadding=PaddingValues(top=8.dp,bottom=84.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            item {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    TextButton(onClick=back){Text("Назад")}
                    Text("Рецепт",style=MaterialTheme.typography.titleLarge,modifier=Modifier.weight(1f))
                    IconButton(onClick=favorite){Text(if(recipe.isFavorite)"♥" else "♡",color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.headlineMedium)}
                    RecordMenu(recipe.title,edit=edit){trash,now->trash.trashRecipe(recipe.id,now)}
                }
            }
            item {
                Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Box {
                        RecipeThumbnail(recipe,Modifier.fillMaxWidth().aspectRatio(1.65f),large=true,description="Фото рецепта")
                        if (credit != null) Surface(
                            modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).clickable { photoCreditOpen = true },
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f), shape = RoundedCornerShape(8.dp)
                        ) { Text("Об иллюстрации", Modifier.padding(horizontal = 8.dp, vertical = 6.dp), style = MaterialTheme.typography.labelSmall) }
                    }
                    val metadata=listOf(category.lowercase().replaceFirstChar{it.uppercase()},recipe.duration,recipe.servings).filter{it.isNotBlank()}.joinToString(" · ")
                    if(metadata.isNotBlank())Text(metadata,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(recipe.title,style=MaterialTheme.typography.headlineSmall)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        PlannerButton(enabled=entries.isNotEmpty(),onClick={transfer(selected.toSet())},modifier=Modifier.weight(1.25f).testTag("recipe-transfer-"+recipe.id)){Text("В покупки")}
                        OutlinedButton(onClick=edit,modifier=Modifier.weight(1f)){Text("Изменить")}
                    }
                }
            }
            if(twoColumns) {
                item { Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Box(Modifier.weight(1f)){ingredientsCard()}
                    Box(Modifier.weight(1f)){stepsCard()}
                } }
            } else item { ingredientsCard() }
            val visibleSauce = recipe.sauce.lines().map { it.trim() }.filterNot { it == "Пропорции и способ приготовления восстановлены для домашней кухни." }.dropLastWhile { it.isBlank() }.joinToString("\n").trim()
            if(visibleSauce.isNotBlank())item {
                Surface(shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.surfaceVariant,modifier=Modifier.fillMaxWidth()){
                    Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Text("Соус, заправка и дополнения",style=MaterialTheme.typography.titleLarge)
                        Text(visibleSauce,style=MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if(!twoColumns)item { stepsCard() }
        }
    }
}

/** Match bytes, not the filename, since portable backups rename media on restore. */
internal fun bundledSauceCredit(context: android.content.Context, recipeId: String, photoId: String): org.json.JSONObject? {
    if (!recipeId.matches(Regex("chester-sauce-[0-9]{2}")) || !photoId.matches(Regex("[a-zA-Z0-9_-]{1,100}"))) return null
    return runCatching {
        val credit = org.json.JSONObject(context.assets.open("chester/sauce-photos/credits.json").bufferedReader().use { it.readText() }).optJSONObject(recipeId) ?: return null
        val local = File(File(context.filesDir, "recipe_photos"), photoId)
        if (!local.isFile) return null
        fun digest(input: java.io.InputStream): ByteArray = input.use {
            val hash = java.security.MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(8192)
            while (true) { val count = it.read(buffer); if (count < 0) break; hash.update(buffer, 0, count) }
            hash.digest()
        }
        if (digest(local.inputStream()).contentEquals(digest(context.assets.open("chester/sauce-photos/$recipeId.png")))) credit else null
    }.getOrNull()
}
