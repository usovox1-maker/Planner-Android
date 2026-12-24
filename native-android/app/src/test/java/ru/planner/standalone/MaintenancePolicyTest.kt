package ru.planner.standalone

import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class MaintenancePolicyTest {
    @Test fun widgetRedactsDetailsWhenPinIsConfigured() {
        val details = listOf("Private task", "Private purchase")
        assertEquals("Откройте приложение", widgetListBody(true, "Empty", details))
        assertEquals("Private task\nPrivate purchase", widgetListBody(false, "Empty", details))
        assertEquals("Empty", widgetListBody(false, "Empty", emptyList()))
    }

    @Test fun reminderIdentityChangesOnlyWhenScheduleChanges() {
        val task = Task("t", "Task", "2026-12-23")
        val first = LocalDateTime.parse("2026-12-23T09:00")
        assertEquals(taskReminderKey(task, first), taskReminderKey(task.copy(title = "Edited"), first))
        assertNotEquals(taskReminderKey(task, first), taskReminderKey(task, first.plusMinutes(30)))
    }
}
