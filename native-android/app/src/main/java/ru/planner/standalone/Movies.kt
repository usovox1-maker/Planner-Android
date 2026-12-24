package ru.planner.standalone

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.util.UUID
import java.time.LocalDate

@Entity(tableName = "movies")
data class Movie(@PrimaryKey val id: String, val title: String, val year: String, val genre: String, val description: String, val status: String, val rating: Int, val comment: String, val source: String, val watchedAt: String, @ColumnInfo(defaultValue = "''") val poster: String = "", @ColumnInfo(defaultValue = "0") val deletedAt: Long = 0, @ColumnInfo(defaultValue = "0") val isSeries: Boolean = false)

@Dao
interface MovieDao {
    @Query("SELECT * FROM movies WHERE deletedAt = 0 ORDER BY title")
    fun movies(): Flow<List<Movie>>
    @Upsert suspend fun save(movie: Movie)
    @Query("SELECT * FROM movies") suspend fun allForBundledImport(): List<Movie>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertBundled(movie: Movie): Long
    @Query("SELECT COUNT(*) FROM movies WHERE lower(title) = lower(:title) AND deletedAt = 0") suspend fun countTitle(title: String): Int
}

@Composable
fun Movies(dao: MovieDao, wide: Boolean, request: String = "", consumeAdd: () -> Unit = {}, onEditorState:(Boolean)->Unit={}) {
    val movies by remember(dao) { dao.movies() }.collectAsStateWithLifecycle(emptyList())
    val statuses = listOf("Хочу посмотреть", "Смотрю", "Просмотрено")
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    var detailId by rememberSaveable { mutableStateOf("") }
    val detail = movies.firstOrNull { it.id == detailId }
    var id by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var year by rememberSaveable { mutableStateOf("") }
    var genre by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf(statuses.first()) }
    var rating by rememberSaveable { mutableIntStateOf(0) }
    var comment by rememberSaveable { mutableStateOf("") }
    var source by rememberSaveable { mutableStateOf("") }
    var watchedAt by rememberSaveable { mutableStateOf("") }
    var isSeries by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<MovieSearchResult>>(emptyList()) }
    var searchBusy by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val prefs=remember { context.getSharedPreferences("movie_display",android.content.Context.MODE_PRIVATE) }
    var layout by rememberSaveable { mutableStateOf(prefs.getString("layout","list") ?: "list") }
    var sort by rememberSaveable { mutableStateOf(prefs.getString("sort","title") ?: "title") }
    var customGenres by rememberSaveable { mutableStateOf(prefs.getString("genres","").orEmpty()) }
    var newGenre by rememberSaveable { mutableStateOf(false) }
    var genreName by rememberSaveable { mutableStateOf("") }
    val genreOptions=(movies.flatMap{movieGenres(it.genre)}+movieGenres(customGenres)).distinct().sorted()
    var trashTarget by remember { mutableStateOf<Movie?>(null) }
    var poster by rememberSaveable { mutableStateOf("") }
    val posterPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if(uri!=null){
            busy=true
            scope.launch {
                try {
                    poster=withContext(Dispatchers.IO){saveMoviePoster(context,uri)}
                    error=""
                } catch(e:kotlinx.coroutines.CancellationException){throw e} catch(e:Exception){error="Не удалось сохранить постер (до 20 МБ)"} finally{busy=false}
            }
        }
    }
    var importing by rememberSaveable { mutableStateOf(false) }
    var url by rememberSaveable { mutableStateOf("") }
    fun open(movie: Movie?) {
        if(movie==null) detailId=""
        id = movie?.id ?: UUID.randomUUID().toString()
        title = movie?.title.orEmpty(); year = movie?.year.orEmpty(); genre = movie?.genre.orEmpty()
        description = movie?.description.orEmpty(); status = movie?.status ?: statuses.first()
        rating = movie?.rating ?: 0; comment = movie?.comment.orEmpty(); source = movie?.source.orEmpty()
        poster = movie?.poster.orEmpty(); watchedAt = movie?.watchedAt.orEmpty(); isSeries = movie?.isSeries ?: false; error = ""; editing = true
    }
    LaunchedEffect(request,movies) { if (request == "movie") { if (!editing) open(null); consumeAdd() } else if(request.startsWith("open:m:")) movies.firstOrNull{it.id==request.removePrefix("open:m:")}?.let{query="";detailId=it.id;editing=false;consumeAdd()} }
    ReportEditorState(editing || importing || detail != null,onEditorState)
    BackHandler(enabled = (editing || detail != null) && !busy && !importing) { if(editing) editing=false else detailId="" }
    if (searchOpen) AlertDialog(
        onDismissRequest = { if (!searchBusy) searchOpen = false },
        title = { Text("Поиск фильма или сериала") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(searchQuery, { searchQuery = it }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                PlannerButton(enabled = !searchBusy && searchQuery.trim().length >= 2, onClick = {
                    searchBusy = true
                    scope.launch {
                        try { searchResults = withContext(Dispatchers.IO) { MovieSearch.search(context, searchQuery) }; error = "" }
                        catch (e: Exception) { error = "Поиск временно недоступен. Попробуйте позже." }
                        finally { searchBusy = false }
                    }
                }) { Text("Искать") }
                if (searchBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (!searchBusy && searchResults.isEmpty()) Text("Введите название и нажмите «Искать».")
                LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(searchResults, key = { it.id }) { result ->
                        Row(Modifier.fillMaxWidth().clickable(enabled = !searchBusy) {
                            searchBusy = true
                            scope.launch {
                                try {
                                    val retained = withContext(Dispatchers.IO) { MovieSearch.retainPreview(context, result.poster) }
                                    id = UUID.randomUUID().toString()
                            title = result.title; year = result.year; genre = ""; description = result.description
                            status = statuses.first(); rating = 0; comment = ""; source = result.source
                            watchedAt = ""; poster = retained; isSeries = result.isSeries
                                    detailId="";editing = true; searchOpen = false; error = ""
                                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                catch (e: Exception) { error = "Не удалось сохранить постер" }
                                finally { searchBusy = false }
                            }
                        }.padding(vertical = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (result.poster.isNotBlank()) MoviePoster(result.poster, Modifier.width(58.dp).aspectRatio(2f / 3f), preview = true)
                            else Surface(Modifier.width(58.dp).aspectRatio(2f / 3f), color = MaterialTheme.colorScheme.surfaceVariant) { Box(contentAlignment = androidx.compose.ui.Alignment.Center) { Text("Нет постера", style = MaterialTheme.typography.labelSmall) } }
                            Column {
                                Text(result.title, style = MaterialTheme.typography.titleSmall)
                                Text(listOf(result.year, if (result.isSeries) "Сериал" else "Фильм").filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                                if (result.description.isNotBlank()) Text(result.description, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            }
                        }
                    }
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = !searchBusy, onClick = { searchOpen = false }) { Text("Закрыть") } }
    )
    if (importing) AlertDialog(onDismissRequest = { if (!busy) importing = false },
        title = { Text("Импорт фильма по ссылке") },
        text = { Column {
            Text("Вставьте ссылку на страницу фильма, не на поисковую выдачу.")
            OutlinedTextField(url, { url = it; error = "" }, enabled = !busy, singleLine = true, label = { Text("Ссылка на фильм") }, modifier = Modifier.fillMaxWidth(), trailingIcon = { TextButton(onClick = { val clip = context.getSystemService(android.content.ClipboardManager::class.java).primaryClip; url = clip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty() }) { Text("Вставить") } })
            if (busy) LinearProgressIndicator()
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        } },
        confirmButton = { TextButton(enabled = !busy && SharedRecipeLink.extract(url) != null, onClick = {
            val address = SharedRecipeLink.extract(url) ?: return@TextButton
            if (movies.any { it.source.trimEnd('/') == address.trimEnd('/') }) error = "Фильм с этой ссылкой уже есть"
            else {
                busy = true
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) { MovieImporter.fetch(address) }
                        if (movies.any { it.title.equals(result.title, true) && it.year.isNotBlank() && it.year == result.year }) {
                            error = "Фильм с таким названием и годом уже есть"
                        } else {
                            val local = withContext(Dispatchers.IO) { runCatching { RecipeImporter.savePhoto(context, result.poster, "movie_posters", address) }.getOrElse { MovieImporter.originalWikiImage(result.poster)?.let { original -> runCatching { RecipeImporter.savePhoto(context, original,"movie_posters",address) }.getOrDefault("") }.orEmpty() } }
                            open(null)
                            title = result.title; year = result.year; genre = result.genre; description = result.description; source = address; poster = local
                            importing = false
                        }
                    } catch (e: Exception) { error = "Не удалось импортировать: " + (e.message?.take(160) ?: "проверьте сеть и ссылку") }
                    finally { busy = false }
                }
            }
        }) { Text("Импортировать") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { importing = false; error = "" }) { Text("Отмена") } })
    val listingScroll = rememberLazyListState()
    val editorScroll = rememberLazyListState()
    if(newGenre) AlertDialog(onDismissRequest={newGenre=false},title={Text("Новый жанр")},text={OutlinedTextField(genreName,{genreName=it},label={Text("Название")})},
        confirmButton={TextButton(enabled=genreName.isNotBlank(),onClick={
            customGenres=(movieGenres(customGenres)+genreName.trim()).distinct().joinToString(", ");prefs.edit().putString("genres",customGenres).apply()
            if(editing) genre=(movieGenres(genre)+genreName.trim()).distinct().joinToString(", ")
            genreName="";newGenre=false
        }){Text("Добавить")}},dismissButton={TextButton(onClick={newGenre=false}){Text("Отмена")}})
    trashTarget?.let{movie->AlertDialog(onDismissRequest={trashTarget=null},title={Text("Переместить в корзину?")},text={Text(movie.title)},confirmButton={TextButton(onClick={
        scope.launch{try{PlannerDb.get(context).trash().trashMovie(movie.id,System.currentTimeMillis());trashTarget=null}catch(e:Exception){error="Не удалось удалить фильм"}}
    }){Text("Удалить")}},dismissButton={TextButton(onClick={trashTarget=null}){Text("Отмена")}})}
    val visible = sortMovies(movies.filter { SearchText.matches(query,it.title,it.genre+" "+it.description) },if(sort=="year")"year" else "title")
    val card: @Composable (Movie,Boolean) -> Unit = { movie, gallery ->
        PlannerCard {
            val info:@Composable ()->Unit={
                Text(movie.title,style=MaterialTheme.typography.titleMedium)
                Text(listOf(movie.year,movie.genre).filter{it.isNotBlank()}.joinToString(" · "),style=MaterialTheme.typography.bodySmall)
                if(movie.isSeries)Text("Сериал",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
            }
            val actions:@Composable ()->Unit={
                var menu by remember{mutableStateOf(false)}
                Box{
                    TextButton(enabled=!editing,onClick={menu=true},contentPadding=PaddingValues(4.dp)){Text("⋮")}
                    DropdownMenu(menu,{menu=false}){
                        DropdownMenuItem(text={Text("Изменить")},onClick={menu=false;open(movie)})
                        DropdownMenuItem(text={Text("В корзину")},onClick={menu=false;trashTarget=movie})
                    }
                }
            }
            if(gallery) {
                Column(Modifier.fillMaxWidth().clickable(enabled=!editing){detailId=movie.id},verticalArrangement=Arrangement.spacedBy(4.dp)){
                    MoviePoster(movie.poster,Modifier.fillMaxWidth().aspectRatio(2f/3f))
                    info()
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){actions()}
            } else Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                MoviePoster(movie.poster,Modifier.width(78.dp).aspectRatio(2f/3f))
                Column(Modifier.weight(1f).clickable(enabled=!editing){detailId=movie.id},verticalArrangement=Arrangement.spacedBy(3.dp)){info()}
                actions()
            }
        }
    }
    val listing: @Composable () -> Unit = {
        BoxWithConstraints {
            val columns=if(maxWidth>=800.dp)4 else if(maxWidth>=530.dp)3 else 2
            val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
            val actionIcons = maxWidth >= 350.dp && fontScale <= 1.2f
            val actionHeight = if (fontScale > 1.3f) 60.dp else 48.dp
            LazyColumn(state=listingScroll,modifier=Modifier.testTag("movie-list"),contentPadding=PaddingValues(top=8.dp,bottom=84.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                item { Text("Фильмы",style=MaterialTheme.typography.headlineLarge) }
                item { Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    listOf("list" to "Список","gallery" to "Галерея").forEach{(value,label)->FilterChip(layout==value,{layout=value;prefs.edit().putString("layout",value).apply()},label={Text(label)},modifier=Modifier.weight(1f))}
                } }
                item { OutlinedTextField(query,{query=it},label={Text("Поиск фильмов")},modifier=Modifier.fillMaxWidth(),trailingIcon={VoiceInput{query=it}},singleLine=true) }
                item { Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    val shape=RoundedCornerShape(10.dp)
                    val pad=PaddingValues(horizontal=5.dp,vertical=3.dp)
                    val colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.surfaceVariant,contentColor=MaterialTheme.colorScheme.primary)
                    val compactStyle=MaterialTheme.typography.labelMedium
                    Button(shape=shape,colors=colors,enabled=!editing&&!busy,onClick={url="";error="";importing=true},modifier=Modifier.weight(1f).heightIn(min = actionHeight).testTag("movie-import-link"),contentPadding=pad){
                        if (actionIcons) { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_movie_link),null,Modifier.size(15.dp)); Spacer(Modifier.width(3.dp)) }; Text("По ссылке",style=compactStyle,maxLines=2,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    Button(shape=shape,colors=colors,enabled=!editing&&!busy,onClick={searchQuery=query;searchOpen=true},modifier=Modifier.weight(1f).heightIn(min = actionHeight).testTag("movie-search-online"),contentPadding=pad){
                        if (actionIcons) { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_nav_search),null,Modifier.size(15.dp)); Spacer(Modifier.width(3.dp)) }; Text("Найти",style=compactStyle,maxLines=2,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    Button(shape=shape,enabled=!editing&&!busy,onClick={open(null)},modifier=Modifier.weight(1f).heightIn(min = actionHeight).testTag("movie-add"),contentPadding=pad){
                        if (actionIcons) { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_nav_add),null,Modifier.size(15.dp)); Spacer(Modifier.width(3.dp)) }; Text("Добавить",style=compactStyle,maxLines=2,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                    }
                } }
                if(visible.isEmpty()) item{EmptyState("Нет фильмов","Добавьте фильм или измените запрос.")}
                if(layout=="gallery") items(visible.chunked(columns),key={it.first().id}){row->
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        row.forEach{movie->Box(Modifier.weight(1f)){card(movie,true)}}
                        repeat(columns-row.size){Spacer(Modifier.weight(1f))}
                    }
                } else items(visible,key={it.id}){card(it,false)}
                if(error.isNotBlank())item{Text(error,color=MaterialTheme.colorScheme.error)}
            }
        }
    }
    val editor: @Composable () -> Unit = {
        if (editing) LazyColumn(state = editorScroll, contentPadding = PaddingValues(bottom=84.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                EditorHeader("Карточка фильма", busy, title.isNotBlank(), { editing = false }) {
                    val movie = Movie(id, title.trim(), year, genre, description, status, rating, comment, source, watchedAt, poster, isSeries = isSeries)
                    busy = true
                    scope.launch { try { dao.save(movie); detailId=movie.id;editing = false; error = "" } catch (e: Exception) { error = "Не удалось сохранить фильм" } finally { busy = false } }
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
            item { MoviePoster(poster); OutlinedButton(enabled=!busy,onClick={posterPicker.launch("image/*")},modifier=Modifier.fillMaxWidth()){Text(if(poster.isBlank())"Выбрать постер из галереи" else "Заменить постер из галереи")} }
            item { OutlinedTextField(title, { title = it }, trailingIcon = { VoiceInput { spoken -> title = if (title.isBlank()) spoken else title + " " + spoken } }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth()) }
            item { Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Checkbox(isSeries, { isSeries = it }); Text("Сериал") } }
            item { OutlinedTextField(year, { year = it }, label = { Text("Год") }); OutlinedTextField(genre, { genre = it }, label = { Text("Жанры через запятую") }, trailingIcon = { VoiceInput { genre = it } }); if(genreOptions.isNotEmpty()) CompactChoice("Добавить жанр","",listOf("" to "Выбрать")+genreOptions.map{it to it}){if(it.isNotBlank())genre=(movieGenres(genre)+it).distinct().joinToString(", ")};TextButton(onClick={newGenre=true;genreName=""}){Text("Новый жанр")} }
            item { OutlinedTextField(description, { description = it }, label = { Text("Описание") }, trailingIcon = { VoiceInput { description = it } }, minLines = 3, modifier = Modifier.fillMaxWidth()) }
            item { OutlinedTextField(source, { source = it }, label = { Text("Ссылка") }, modifier = Modifier.fillMaxWidth()) }
        } else Text("Выбери фильм")
    }
    val details: @Composable () -> Unit = {
        detail?.let { movie ->
            LazyColumn(contentPadding=PaddingValues(bottom=84.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                item { Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick={detailId=""}){Text("К списку")}
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(onClick={open(movie)}){Text("Редактировать")}
                } }
                item { MoviePoster(movie.poster,Modifier.fillMaxWidth().height(280.dp)) }
                item { PlannerCard {
                    Text(movie.title,style=MaterialTheme.typography.headlineSmall)
                    Text(listOf(movie.year,movie.genre).filter{it.isNotBlank()}.joinToString(" · "))
                    if(movie.isSeries)Text("Сериал",color=MaterialTheme.colorScheme.primary)
                    if(movie.description.isNotBlank())Text(movie.description)
                } }
            }
        }
    }
    if (wide && (editing || detail!=null)) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.weight(1f)) { listing() }; Box(Modifier.weight(1f)) { if(editing)editor() else details() }
    } else if (editing) editor() else if(detail!=null)details() else listing()
}

@Composable
private fun MoviePoster(name: String, modifier: Modifier = Modifier.fillMaxWidth().height(180.dp), preview: Boolean = false) {
    val context = LocalContext.current
    var bitmap by remember(name) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(name) {
        bitmap = withContext(Dispatchers.IO) {
            if (!name.matches(Regex("[a-zA-Z0-9_-]{1,100}"))) null else {
                val file = if (preview) MovieSearch.previewFile(context, name) else File(File(context.filesDir, "movie_posters"), name)
                file?.let { decodeRecipeThumbnail(it, if (preview) 240 else 900) }
            }
        }
    }
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),contentAlignment=Alignment.Center){
        bitmap?.let { Image(it.asImageBitmap(), "Постер фильма", Modifier.fillMaxSize(),contentScale=ContentScale.Fit) } ?: Text("Нет постера",style=MaterialTheme.typography.labelSmall)
    }
}


internal fun movieGenres(value:String)=value.split(',', ';', '/').map{it.trim()}.filter{it.isNotBlank()}.distinct()
internal fun sortMovies(movies:List<Movie>,sort:String):List<Movie> = when(sort){
    "rating"->movies.sortedWith(compareByDescending<Movie>{it.rating}.thenBy{it.title})
    "year"->movies.sortedWith(compareByDescending<Movie>{it.year.toIntOrNull()?:0}.thenBy{it.title})
    "watched"->movies.sortedWith(compareByDescending<Movie>{it.watchedAt}.thenBy{it.title})
    else->movies.sortedBy{it.title.lowercase()}
}

internal fun saveMoviePoster(context:android.content.Context,uri:android.net.Uri):String {
    val dir=File(context.filesDir,"movie_posters").apply{mkdirs()}
    val file=File(dir,UUID.randomUUID().toString())
    try {
        requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            file.outputStream().use { out ->
                val buffer=ByteArray(8192);var count=0L
                while(true){val n=input.read(buffer);if(n<0)break;count+=n;require(count<=20L*1024*1024);out.write(buffer,0,n)}
            }
        }
        val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(file.path,options)
        require(options.outWidth>0&&options.outHeight>0)
        return file.name
    }catch(e:Exception){file.delete();throw e}
}
