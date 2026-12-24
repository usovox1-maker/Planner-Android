package ru.planner.standalone

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.media.RingtoneManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = deliveryMutex.withLock {
        val context = applicationContext
        val today = LocalDate.now()
        val now = LocalTime.now()
        val db = PlannerDb.get(context)
        try {
            BackupPreferences.applyPending(context, db)
            MediaCleanup.purge(context, null, null, TrashRetention.cutoff(System.currentTimeMillis()))
            db.tasks().catchUp(today.toString())
            if (context.getSharedPreferences("plan_settings", Context.MODE_PRIVATE).getBoolean("auto_move_overdue", false)) db.tasks().moveOverdue(today.toString())
            val settings = context.getSharedPreferences("reminder_settings", Context.MODE_PRIVATE)
            val birthdayTime = runCatching { LocalTime.parse(settings.getString("birthday_time", "09:00")) }.getOrDefault(LocalTime.of(9, 0))
            val notificationSettings = context.getSharedPreferences("notification_preferences", Context.MODE_PRIVATE)
            val tasksEnabled = notificationSettings.getBoolean("tasks_enabled", true)
            val birthdaysEnabled = notificationSettings.getBoolean("birthdays_enabled", true)
            val soundEnabled = notificationSettings.getBoolean("sound_enabled", true)
            val popupsEnabled = notificationSettings.getBoolean("popups_enabled", true)
            db.tasks().materialize(today.toString(), today.plusDays(2).toString())
            val pending = db.tasks().reminderTasks(today.toString(),today.plusDays(2).toString())
            val nowDate= today.atTime(now)
            val schedule=pending.mapNotNull { task ->
                runCatching { task to LocalDate.parse(task.day).atTime(LocalTime.parse(task.time)).minusMinutes(task.remindMinutes.toLong()) }.getOrNull()
            }
            val future=schedule.map{it.second}.filter{it.isAfter(nowDate)}.toMutableList()
            if (birthdaysEnabled && birthdayTime.isAfter(now)) future.add(today.atTime(birthdayTime))
            ReminderAlarm.next(context, minOf(future.minOrNull() ?: today.plusDays(1).atStartOfDay(),today.plusDays(1).atStartOfDay()))
            PlannerWidgets.refresh(context)
            val manager = context.getSystemService(NotificationManager::class.java)
            val channelId = "planner_reminders_s${if (soundEnabled) 1 else 0}_p${if (popupsEnabled) 1 else 0}"
            val importance = when { popupsEnabled -> NotificationManager.IMPORTANCE_HIGH; soundEnabled -> NotificationManager.IMPORTANCE_DEFAULT; else -> NotificationManager.IMPORTANCE_LOW }
            val channelName = when { soundEnabled && popupsEnabled -> "Напоминания · звук и всплывающие"; soundEnabled -> "Напоминания · звук"; popupsEnabled -> "Напоминания · без звука"; else -> "Напоминания · тихие" }
            val channel = NotificationChannel(channelId, channelName, importance).apply {
                setSound(if (soundEnabled) RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) else null, null)
                enableVibration(popupsEnabled)
            }
            manager.createNotificationChannel(channel)
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return@withLock Result.success()
            if (!manager.areNotificationsEnabled()) return@withLock Result.success()
            val prefs = context.getSharedPreferences("reminder_delivery", Context.MODE_PRIVATE)
            val delivered = if (prefs.getString("day", "") == today.toString()) prefs.getStringSet("ids", emptySet()).orEmpty().toMutableSet() else mutableSetOf()
            fun send(id: String, title: String, body: String) {
                if (id in delivered) return
                val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val notification = NotificationCompat.Builder(context, channelId).setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title).setContentText(body).setContentIntent(open).setAutoCancel(true)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setSilent(!soundEnabled).setPriority(if (popupsEnabled) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT).build()
                manager.notify(id, 1, notification)
                delivered.add(id)
                prefs.edit().putString("day", today.toString()).putStringSet("ids", delivered.toSet()).commit()
            }
            // Convert deliveries recorded by 1.2.4 before evaluating a new schedule.
            var migrated = false
            for ((task, at) in schedule) {
                if (delivered.remove("task:${task.id}")) { delivered.add(taskReminderKey(task, at)); migrated = true }
            }
            if (migrated) prefs.edit().putString("day", today.toString()).putStringSet("ids", delivered.toSet()).commit()
            if (tasksEnabled) for ((task, at) in schedule) {
                // Deliver each due alert once on its intended calendar day.
                if (at.toLocalDate()==today && !nowDate.isBefore(at)) send(taskReminderKey(task, at), "Напоминание о задаче", task.title)
            }
            if (birthdaysEnabled && !now.isBefore(birthdayTime)) for (person in db.birthdays().all()) {
                val next = BirthdayDates.next(person, today)
                val days = java.time.temporal.ChronoUnit.DAYS.between(today, next).toInt()
                if (days == 0 || days == 1) send("birthday:" + person.id, "День рождения", person.name + if (days == 0) " · сегодня" else " · через " + days + " дн.")
            }
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { Result.retry() }
    }
    companion object {
        private val deliveryMutex = Mutex()
        fun refresh(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork("planner-reminder-refresh", ExistingWorkPolicy.APPEND_OR_REPLACE, OneTimeWorkRequestBuilder<ReminderWorker>().build())
        }
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ReminderWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("planner-reminders", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

internal fun taskReminderKey(task: Task, at: LocalDateTime): String = "task:${task.id}:$at"
