package ru.planner.standalone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal fun dailyPercent(done: Int, total: Int): Int =
    if (total <= 0) 0 else if (done >= total) 100 else (done.coerceIn(0, total).toDouble() * 100 / total).roundToInt().coerceAtMost(99)

@Composable
internal fun BotanicalLeaves(dark: Boolean, modifier: Modifier = Modifier, opacity: Float = if (dark) .92f else .66f) {
    Image(painterResource(if (dark) R.drawable.leaves_dark else R.drawable.leaves_light),
        contentDescription = null, modifier = modifier.alpha(opacity))
}

@Composable
internal fun DailyProgress(done: Int, total: Int, modifier: Modifier = Modifier) {
    val percent = dailyPercent(done, total)
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().testTag("day-progress").semantics {
        contentDescription = if(total == 0) "Нет дел на выбранный день" else "Выполнено $done из $total дел, $percent процентов"
    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(98.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val sw = 9.dp.toPx()
                val inset = sw / 2
                val bounds = Size(size.width - sw, size.height - sw)
                drawArc(colors.primaryContainer, -90f, 360f, false, Offset(inset,inset), bounds, style = Stroke(sw, cap = StrokeCap.Round))
                if (percent > 0) drawArc(colors.primary, -90f, percent * 3.6f, false, Offset(inset,inset), bounds, style = Stroke(sw, cap = StrokeCap.Round))
            }
            Text(if(total==0) "—" else if(percent==100) "✓" else "$percent%", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(if(total==0) "Нет дел" else "$done из $total дел", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text("Выполнено: $done", color = colors.onSurfaceVariant)
            Text("Осталось: ${(total-done).coerceAtLeast(0)}", color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun BotanicalRail(dark: Boolean, destinations: List<Int>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val icons = listOf(R.drawable.ic_nav_plan,R.drawable.ic_nav_shopping,R.drawable.ic_nav_notes,R.drawable.ic_nav_recipes,R.drawable.ic_nav_menu)
    BoxWithConstraints(modifier.fillMaxHeight()) {
        val showLeaves = maxHeight >= 450.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 5.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            destinations.forEach { i ->
                val active = i == selected
                Surface(onClick = { onSelect(i) }, shape = RoundedCornerShape(14.dp),
                    color = if(active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background,
                    contentColor = if(active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("rail-$i")) {
                    Row(Modifier.padding(horizontal=8.dp, vertical=8.dp), verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                        Icon(painterResource(icons[i]), null, Modifier.size(22.dp))
                        val density = LocalDensity.current
                        CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.15f))) {
                            Text(AppearanceSettings.names[i], Modifier.weight(1f), style=MaterialTheme.typography.labelLarge,
                                maxLines=1, softWrap=false, fontWeight=if(active)FontWeight.Bold else FontWeight.Medium)
                        }
                    }
                }
            }
            if (showLeaves) {
                Spacer(Modifier.weight(1f))
                BotanicalLeaves(dark, Modifier.fillMaxWidth().height(125.dp).testTag("rail-decoration"), opacity = .42f)
            }
        }
    }
}
