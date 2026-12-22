package ru.planner.standalone
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun QuickAddButton(short: () -> Unit, long: () -> Unit) {
    Surface(shape = androidx.compose.foundation.shape.CircleShape, color = plannerActionColor(MaterialTheme.colorScheme), contentColor = MaterialTheme.colorScheme.onSecondary, shadowElevation = 6.dp) {
        Box(Modifier.size(56.dp).testTag("quick-add").combinedClickable(onClickLabel = "Создать", onLongClickLabel = "Выбрать тип записи", onClick = short, onLongClick = long), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_nav_add), "Создать", tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

@Composable
internal fun ReportEditorState(open:Boolean, report:(Boolean)->Unit) {
    androidx.compose.runtime.SideEffect { report(open) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { report(false) } }
}
