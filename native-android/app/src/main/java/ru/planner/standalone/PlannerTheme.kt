package ru.planner.standalone

import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight

internal fun plannerColors(dark: Boolean): ColorScheme = if (dark) darkColorScheme(
    primary = Color(0xFF56C8B8), onPrimary = Color(0xFF102C30), primaryContainer = Color(0xFF28555A), onPrimaryContainer = Color(0xFFF0F5F4),
    secondary = Color(0xFF087F77), onSecondary = Color.White, secondaryContainer = Color(0xFF28555A), onSecondaryContainer = Color(0xFFF0F5F4),
    tertiary = Color(0xFFB0DBD5), onTertiary = Color(0xFF102C30), tertiaryContainer = Color(0xFF28555A), onTertiaryContainer = Color(0xFFF0F5F4),
    background = Color(0xFF102C30), onBackground = Color(0xFFF0F5F4), surface = Color(0xFF1C3C40), onSurface = Color(0xFFF0F5F4),
    surfaceVariant = Color(0xFF28555A), onSurfaceVariant = Color(0xFFD1E6E3), outline = Color(0xFF82A8A7), outlineVariant = Color(0xFF42676A),
    surfaceContainer = Color(0xFF1C3C40), surfaceContainerLow = Color(0xFF1C3C40), surfaceContainerHigh = Color(0xFF23484C),
    surfaceContainerHighest = Color(0xFF28555A), surfaceContainerLowest = Color(0xFF102C30), surfaceDim = Color(0xFF102C30), surfaceBright = Color(0xFF28555A),
    inverseSurface = Color(0xFFF6F3EC), inverseOnSurface = Color(0xFF005B4E), inversePrimary = Color(0xFF087F77)
) else lightColorScheme(
    primary = Color(0xFF005B4E), onPrimary = Color.White, primaryContainer = Color(0xFFDFEDE5), onPrimaryContainer = Color(0xFF171D1B),
    secondary = Color(0xFF005B4E), onSecondary = Color.White, secondaryContainer = Color(0xFFDFEDE5), onSecondaryContainer = Color(0xFF171D1B),
    tertiary = Color(0xFF356E60), onTertiary = Color.White, tertiaryContainer = Color(0xFFE8EFE8), onTertiaryContainer = Color(0xFF171D1B),
    background = Color(0xFFF6F3EC), onBackground = Color(0xFF171D1B), surface = Color.White, onSurface = Color(0xFF171D1B),
    surfaceVariant = Color(0xFFE8EFE8), onSurfaceVariant = Color(0xFF171D1B), outline = Color(0xFF50605B), outlineVariant = Color(0xFFB9C4BB),
    surfaceContainer = Color.White, surfaceContainerLow = Color.White, surfaceContainerHigh = Color(0xFFEDF1E9),
    surfaceContainerHighest = Color(0xFFE8EFE8), surfaceContainerLowest = Color.White, surfaceDim = Color(0xFFE8EFE8), surfaceBright = Color.White,
    inverseSurface = Color(0xFF1C3C40), inverseOnSurface = Color(0xFFF0F5F4), inversePrimary = Color(0xFF56C8B8)
)

// The approved filled-action accent is secondary; primary remains a high-contrast text/icon tint.
internal fun plannerActionColor(colors: ColorScheme): Color =
    colors.secondary

internal fun plannerTypography(dark: Boolean): Typography {
    val base = Typography()
    return if (dark) base else base.copy(
        bodyLarge = base.bodyLarge.copy(fontWeight = FontWeight.Medium),
        bodyMedium = base.bodyMedium.copy(fontWeight = FontWeight.Medium),
        bodySmall = base.bodySmall.copy(fontWeight = FontWeight.Medium)
    )
}

@Composable
internal fun PlannerButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                           content: @Composable RowScope.() -> Unit) {
    Button(onClick = onClick, modifier = modifier, enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = plannerActionColor(MaterialTheme.colorScheme),
            contentColor = MaterialTheme.colorScheme.onSecondary), content = content)
}

@Composable
fun PlannerCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
fun EditorHeader(title: String, busy: Boolean, canSave: Boolean, onCancel: () -> Unit, onSave: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !busy, onClick = onCancel, modifier = Modifier.weight(1f)) { Text("Отмена") }
            PlannerButton(enabled = !busy && canSave, onClick = onSave, modifier = Modifier.weight(1f)) { Text("Сохранить") }
        }
    }
}

@Composable
fun EmptyState(title: String, description: String) {
    PlannerCard { Text(title, style = MaterialTheme.typography.titleMedium); Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
}
