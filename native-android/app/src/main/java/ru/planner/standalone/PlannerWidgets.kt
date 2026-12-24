package ru.planner.standalone

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

abstract class PlannerWidget(private val kind: String) : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { PlannerWidgets.render(context, manager, ids, kind) } finally { pending.finish() }
        }
    }
}
class DateProgressWidget : PlannerWidget("date-progress")
class TodayWidget : PlannerWidget("today")
class CalendarWidget : PlannerWidget("calendar")
class ShoppingWidget : PlannerWidget("shopping")
class QuickAddWidget : PlannerWidget("quick")

internal object PlannerWidgets {
    private val providers = listOf(DateProgressWidget::class.java to "date-progress", TodayWidget::class.java to "today", CalendarWidget::class.java to "calendar",
        ShoppingWidget::class.java to "shopping", QuickAddWidget::class.java to "quick")
    suspend fun refresh(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        for ((provider, kind) in providers) render(context, manager, manager.getAppWidgetIds(ComponentName(context, provider)), kind)
    }
    suspend fun render(context: Context, manager: AppWidgetManager, ids: IntArray, kind: String) {
        if (ids.isEmpty()) return
        val db = PlannerDb.get(context)
        val today = LocalDate.now()
        val privateDetails = AppSecurity(context.applicationContext).configured
        if (kind == "date-progress") {
            val tasks = db.tasks().observe(today.toString()).first()
            val date = DateProgressLabel.from(today, tasks.count { it.completed }, tasks.size)
            val image = dateProgressBitmap(date)
            for (id in ids) {
                val open = PendingIntent.getActivity(context, id,
                    Intent(context, MainActivity::class.java).putExtra("planner_widget", "today"),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val views = RemoteViews(context.packageName, R.layout.planner_date_widget)
                views.setImageViewBitmap(R.id.date_progress_image, image)
                views.setContentDescription(R.id.date_progress_image, "${date.weekday}, ${date.day}, выполнено ${date.progress}")
                views.setOnClickPendingIntent(R.id.date_progress_root, open)
                views.setOnClickPendingIntent(R.id.date_progress_image, open)
                manager.updateAppWidget(id, views)
            }
            return
        }
        val title: String
        val body: String
        when (kind) {
            "today" -> {
                title = "Сегодня · " + today.format(DateTimeFormatter.ofPattern("dd.MM"))
                val tasks = db.tasks().observe(today.toString()).first()
                body = widgetListBody(privateDetails, "Нет задач", tasks.map { (if (it.completed) "✓ " else "○ ") + it.title })
            }
            "calendar" -> {
                val month = YearMonth.from(today)
                title = month.format(DateTimeFormatter.ofPattern("LLLL yyyy", Locale.forLanguageTag("ru")))
                val taskDays = if (privateDetails) emptySet() else db.tasks().observeRange(month.atDay(1).toString(), month.atEndOfMonth().toString()).first().map { it.day }.toSet()
                body = buildString {
                    append("Пн Вт Ср Чт Пт Сб Вс\n")
                    val offset = month.atDay(1).dayOfWeek.value - 1
                    repeat(offset) { append("   ") }
                    for (day in 1..month.lengthOfMonth()) {
                        append(day.toString().padStart(2))
                        append(if (month.atDay(day).toString() in taskDays) "•" else " ")
                        if ((offset + day) % 7 == 0) append("\n")
                    }
                }
            }
            "shopping" -> {
                title = "Покупки"
                val items = db.shopping().allItems().first().filterNot { it.bought }
                body = widgetListBody(privateDetails, "Нет покупок", items.map { "○ " + listOf(it.title, it.quantity, it.unit).filter { part -> part.isNotBlank() }.joinToString(" ") })
            }
            else -> { title = "Быстрое добавление"; body = "Новая задача" }
        }
        for (id in ids) {
            val intent = Intent(context, MainActivity::class.java).putExtra("planner_widget", kind)
            val open = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val views = RemoteViews(context.packageName, R.layout.planner_widget)
            views.setTextViewText(R.id.widget_title, title)
            views.setTextViewText(R.id.widget_body, body)
            views.setTextViewText(R.id.widget_action, if (kind == "quick") "+ Добавить" else "Открыть")
            views.setOnClickPendingIntent(R.id.widget_root, open)
            manager.updateAppWidget(id, views)
        }
    }
}

internal data class DateProgressLabel(val weekday: String, val day: String, val progress: String) {
    companion object {
        fun from(date: LocalDate, completed: Int, total: Int): DateProgressLabel {
            require(total >= 0 && completed in 0..total)
            val ru = Locale.forLanguageTag("ru")
            return DateProgressLabel(
                date.format(DateTimeFormatter.ofPattern("EEEE", ru)).uppercase(ru),
                date.dayOfMonth.toString(),
                "$completed из $total"
            )
        }
    }
}

internal fun dateProgressBitmap(label: DateProgressLabel): android.graphics.Bitmap {
    val bitmap = android.graphics.Bitmap.createBitmap(432, 432, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    val teal = android.graphics.Color.parseColor("#005B4E")
    val cream = android.graphics.Color.parseColor("#F5F2E9")
    val outline = android.graphics.Path().apply {
        addRoundRect(android.graphics.RectF(4f, 4f, 428f, 428f), 96f, 96f, android.graphics.Path.Direction.CW)
    }
    // One large calendar tile: dark header, high-contrast day and progress on cream.
    paint.color = cream
    canvas.drawPath(outline, paint)
    canvas.save()
    canvas.clipPath(outline)
    paint.color = teal
    canvas.drawRect(4f, 4f, 428f, 119f, paint)
    canvas.restore()
    paint.style = android.graphics.Paint.Style.STROKE
    paint.strokeWidth = 6f
    canvas.drawPath(outline, paint)
    paint.style = android.graphics.Paint.Style.FILL
    paint.textAlign = android.graphics.Paint.Align.CENTER
    fun line(value: String, size: Float, baseline: Float, color: Int, bold: Boolean) {
        paint.typeface = if (bold) android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
            else android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        paint.color = color
        paint.textSize = size
        val width = paint.measureText(value)
        if (width > 376f) paint.textSize = size * 376f / width
        canvas.drawText(value, 216f, baseline, paint)
    }
    line(label.weekday, 49f, 82f, android.graphics.Color.WHITE, true)
    line(label.day, 190f, 285f, teal, true)
    line(label.progress, 68f, 375f, teal, false)
    return bitmap
}

internal fun widgetListBody(hideDetails: Boolean, empty: String, entries: List<String>): String =
    if (hideDetails) "Откройте приложение" else if (entries.isEmpty()) empty else entries.take(8).joinToString("\n")
