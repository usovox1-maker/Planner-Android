package ru.planner.standalone

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.util.UUID

@Entity(tableName = "note_folders")
data class NoteFolder(@PrimaryKey val id: String, val title: String, @ColumnInfo(defaultValue = "0") val deletedAt: Long = 0)

@Entity(tableName = "notes", foreignKeys = [ForeignKey(entity = NoteFolder::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.SET_NULL)], indices = [Index("folderId")])
data class Note(@PrimaryKey val id: String, val folderId: String?, val title: String, val body: String, val updatedAt: Long, @ColumnInfo(defaultValue = "0") val deletedAt: Long = 0, @ColumnInfo(defaultValue = "0") val pinned: Boolean = false, @ColumnInfo(defaultValue = "0") val position: Long = 0)

@Dao
interface NoteDao {
    @Query("SELECT * FROM note_folders WHERE deletedAt = 0 ORDER BY title")
    fun folders(): Flow<List<NoteFolder>>
    @Query("SELECT * FROM notes WHERE deletedAt = 0 ORDER BY pinned DESC, position DESC, updatedAt DESC")
    fun notes(): Flow<List<Note>>
    @Query("SELECT * FROM notes WHERE deletedAt > 0 ORDER BY deletedAt DESC") fun trashed(): Flow<List<Note>>
    @Query("UPDATE notes SET deletedAt = :now WHERE id = :id AND deletedAt = 0") suspend fun trash(id: String, now: Long)
    @Query("UPDATE notes SET deletedAt = 0 WHERE id = :id AND deletedAt > :cutoff") suspend fun restore(id: String, cutoff: Long)
    @Query("UPDATE notes SET deletedAt = 0 WHERE deletedAt > :cutoff") suspend fun restoreAll(cutoff: Long)
    @Query("DELETE FROM notes WHERE deletedAt > 0 AND deletedAt <= :cutoff") suspend fun purgeExpired(cutoff: Long)
    @Query("DELETE FROM notes WHERE id = :id AND deletedAt > 0") suspend fun purge(id: String)
    @Query("DELETE FROM notes WHERE deletedAt > 0") suspend fun purgeAll()
    @Query("UPDATE note_folders SET title = :title WHERE id = :id AND deletedAt = 0") suspend fun renameFolder(id: String, title: String)
    @Query("UPDATE notes SET pinned = :pinned WHERE id = :id AND deletedAt = 0") suspend fun pin(id: String, pinned: Boolean)
    @Query("UPDATE notes SET position = :position WHERE id = :id AND deletedAt = 0") suspend fun position(id: String, position: Long)
    @Transaction suspend fun reorder(ordered: List<Note>) { ordered.forEachIndexed { i, note -> position(note.id, (ordered.size - i).toLong()) } }
    @Insert suspend fun addFolder(folder: NoteFolder)
    @Upsert suspend fun save(note: Note)
}

@Composable
fun Notes(dao: NoteDao, wide: Boolean, request: String = "", consumeAdd: () -> Unit = {}, onEditorState:(Boolean)->Unit={}) {
    val notes by remember(dao) { dao.notes() }.collectAsStateWithLifecycle(emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    var id by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var selectionStart by rememberSaveable { mutableIntStateOf(0) }
    var selectionEnd by rememberSaveable { mutableIntStateOf(0) }
    var error by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun open(note: Note?) {
        id = note?.id ?: UUID.randomUUID().toString()
        title = note?.title ?: ""
        body = note?.body ?: ""
        selectionStart = body.length; selectionEnd = body.length
        editing = true
    }
    LaunchedEffect(request, notes) { if (request == "note") { if (!editing) open(null); consumeAdd() } else if (request.startsWith("open:n:")) notes.firstOrNull { it.id == request.removePrefix("open:n:") }?.let { query = ""; open(it); consumeAdd() } }
    BackHandler(enabled = editing && !saving) { editing = false }
    ReportEditorState(editing,onEditorState)
    var deleteTarget by remember { mutableStateOf<Note?>(null) }
    deleteTarget?.let { note -> AlertDialog(onDismissRequest = { deleteTarget = null }, title = { Text("Переместить в корзину?") }, text = { Text(note.title) }, confirmButton = { TextButton(onClick = { scope.launch { try { dao.trash(note.id, System.currentTimeMillis()); deleteTarget = null } catch (e: Exception) { error = true } } }) { Text("Удалить") } }, dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Отмена") } }) }
    val listingScroll = rememberLazyListState()
    val editorScroll = rememberLazyListState()
    val listing: @Composable () -> Unit = {
        LazyColumn(state = listingScroll, contentPadding = PaddingValues(top=8.dp,bottom=84.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("Заметки", style = MaterialTheme.typography.headlineLarge) }
            item { OutlinedTextField(query, { query = it }, label = { Text("Поиск заметок") }, modifier = Modifier.fillMaxWidth(), trailingIcon = { VoiceInput { query = it } }) }
            item { PlannerButton(enabled = !editing, onClick = { open(null) }) { Text("Новая заметка") } }
            val visible = notes.filter { SearchText.matches(query,it.title,it.body) }
            items(visible, key = { it.id }) { note ->
                PlannerCard {
                    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable(enabled = !editing) { open(note) }) {
                            Text((if(note.pinned) "📌 " else "")+note.title.ifBlank { "Без названия" }, style=MaterialTheme.typography.titleMedium)
                            Text(note.body,maxLines=2)
                        }
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            TextButton(onClick={menu=true},enabled=!editing){Text("⋮")}
                            DropdownMenu(menu,{menu=false}){
                                DropdownMenuItem(text={Text(if(note.pinned)"Открепить" else "Закрепить")},onClick={menu=false;scope.launch{dao.pin(note.id,!note.pinned)}})
                                val siblings = notes.filter { it.pinned == note.pinned }
                                val index=siblings.indexOf(note)
                                listOf(-1 to "Выше",1 to "Ниже").forEach { (delta,label) ->
                                    DropdownMenuItem(text={Text(label)},enabled=query.isBlank() && index+delta in siblings.indices,onClick={
                                        menu=false; val ordered=siblings.toMutableList();ordered.add(index+delta,ordered.removeAt(index));scope.launch{dao.reorder(ordered)}
                                    })
                                }
                                DropdownMenuItem(text={Text("В корзину")},onClick={menu=false;deleteTarget=note})
                            }
                        }
                    }
                }
            }
        }
    }
    val editor: @Composable () -> Unit = {
        if (editing) Column(Modifier.fillMaxSize()) {
            EditorHeader("Редактор заметки", saving, title.isNotBlank() || body.isNotBlank(), { editing = false }) {
                val existing = notes.firstOrNull { it.id == id }; val note = Note(id, null, title.trim(), body, System.currentTimeMillis(), pinned=existing?.pinned ?: false, position=existing?.position ?: System.currentTimeMillis())
                saving = true
                scope.launch { try { dao.save(note); editing = false; error = false } catch (e: Exception) { error = true } finally { saving = false } }
            }
            if (error) Text("Не удалось сохранить", color = MaterialTheme.colorScheme.error)
            LazyColumn(state = editorScroll, modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom=84.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { OutlinedTextField(title, { title = it }, trailingIcon = { VoiceInput { spoken -> title = if (title.isBlank()) spoken else title + " " + spoken } }, label = { Text("Заголовок") }, modifier = Modifier.fillMaxWidth()) }
            item { OutlinedTextField(
                value = TextFieldValue(body, TextRange(selectionStart.coerceIn(0, body.length), selectionEnd.coerceIn(0, body.length))),
                onValueChange = { value -> body = value.text; selectionStart = value.selection.start; selectionEnd = value.selection.end },
                trailingIcon = { VoiceInput { spoken -> body = if (body.isBlank()) spoken else body + " " + spoken; selectionStart = body.length; selectionEnd = body.length } },
                label = { Text("Текст") }, minLines = 5, modifier = Modifier.fillMaxWidth()
            ) }
            }
        }
    }
    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Box(Modifier.weight(1f)) { listing() }
        Box(Modifier.weight(1f)) { editor() }
    } else if (editing) editor() else listing()
}

private fun noteMarkdown(source: String) = buildAnnotatedString {
    source.lines().forEachIndexed { index, line ->
        if (index > 0) append("\n")
        when {
            line.startsWith("## ") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 18.sp)) { append(line.removePrefix("## ")) }
            line.startsWith("- ") -> { append("• "); append(line.removePrefix("- ")) }
            else -> {
                val pattern = Regex("""\*\*(.+?)\*\*|\*([^*]+)\*""")
                var cursor = 0
                pattern.findAll(line).forEach { match ->
                    append(line.substring(cursor, match.range.first))
                    val bold = match.groups[1]?.value
                    if (bold != null) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold) }
                    else withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(match.groups[2]?.value.orEmpty()) }
                    cursor = match.range.last + 1
                }
                append(line.substring(cursor))
            }
        }
    }
}
