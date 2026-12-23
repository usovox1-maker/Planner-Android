package ru.planner.standalone

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PlanRegressionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val list get() = compose.onNodeWithTag("plan-tasks")
    private fun click(label: String) =
        compose.onNode(hasText(label) and hasClickAction()).performClick()

    private fun scrollToTag(tag: String) {
        list.performScrollToNode(hasTestTag(tag))
    }

    private fun selectDayMode() {
        compose.onNodeWithTag("nav-0").performClick()
        list.performScrollToIndex(0)
        click("День")
        click("Сегодня")
    }

    @Test fun weekDaysExpandAndCollapseIndependently() {
        selectDayMode()
        val today = LocalDate.now()
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(1)
        val tuesday = monday.plusDays(1)
        val dao = PlannerDb.get(compose.activity).tasks()
        val first = Task(UUID.randomUUID().toString(), "WeekFirst-" + UUID.randomUUID().toString().take(8), monday.toString(), remindMinutes = -1)
        val second = Task(UUID.randomUUID().toString(), "WeekSecond-" + UUID.randomUUID().toString().take(8), tuesday.toString(), remindMinutes = -1)
        runBlocking { dao.insert(first); dao.insert(second) }

        list.performScrollToIndex(0)
        click("Неделя")
        click("›")
        val firstHeader = "week-day-$monday"
        val secondHeader = "week-day-$tuesday"
        scrollToTag(firstHeader)
        compose.onNodeWithText(first.title).assertDoesNotExist()
        compose.onNodeWithTag(firstHeader).performClick()
        list.performScrollToNode(hasText(first.title))
        compose.onNodeWithText(first.title).assertIsDisplayed()

        scrollToTag(secondHeader)
        compose.onNodeWithText(second.title).assertDoesNotExist()
        compose.onNodeWithTag(secondHeader).performClick()
        list.performScrollToNode(hasText(second.title))
        compose.onNodeWithText(second.title).assertIsDisplayed()

        // Opening Tuesday did not close Monday (even if it scrolled off-screen).
        list.performScrollToNode(hasText(first.title))
        compose.onNodeWithText(first.title).assertIsDisplayed()
        scrollToTag(firstHeader)
        compose.onNodeWithTag(firstHeader).performClick()
        compose.onNodeWithText(first.title).assertDoesNotExist()

        // Closing Monday did not close Tuesday.
        list.performScrollToNode(hasText(second.title))
        compose.onNodeWithText(second.title).assertIsDisplayed()
        selectDayMode()
    }

    @Test fun fiveDayMoveKeepsIdentityAndRejectsCompletedTasks() {
        selectDayMode()
        click("Завтра")
        val source = LocalDate.now().plusDays(1)
        val target = source.plusDays(5)
        val dao = PlannerDb.get(compose.activity).tasks()
        val pending = Task(UUID.randomUUID().toString(), "MovePending-" + UUID.randomUUID().toString().take(8), source.toString(), remindMinutes = -1)
        val done = Task(UUID.randomUUID().toString(), "MoveDone-" + UUID.randomUUID().toString().take(8), source.toString(), completed = true, remindMinutes = -1)
        runBlocking { dao.insert(pending); dao.insert(done) }
        val doneMenu = "task-menu-${done.id}"
        val pendingMenu = "task-menu-${pending.id}"

        scrollToTag(doneMenu)
        compose.onNodeWithText(done.title).assertIsDisplayed()
        compose.onNodeWithTag("task-check-${done.id}").assertIsOn()
        compose.onNodeWithTag(doneMenu).performClick()
        compose.onNodeWithText("Перенести").assertDoesNotExist()
        compose.onNodeWithText("Изменить").assertExists()
        click("Изменить")
        click("Отмена")

        // The database also enforces the completed-task restriction independently of the UI.
        assertEquals(0, runBlocking { dao.moveUncompleted(done.id, target.toString()) })
        assertEquals(source.toString(), runBlocking { dao.findTask(done.id)?.day })
        scrollToTag(pendingMenu)
        compose.onNodeWithTag(pendingMenu).performClick()
        click("Перенести")
        click("На 5 дней")
        compose.waitUntil(10000) {
            runBlocking { dao.findTask(pending.id)?.day == target.toString() }
        }

        val moved = runBlocking { dao.findTask(pending.id) }
        assertEquals(pending.id, moved?.id)
        assertEquals(pending.title, moved?.title)
        assertEquals(source.toString(), moved?.originalDay)
        assertEquals(target.toString(), moved?.day)
        assertFalse(runBlocking { dao.observe(source.toString()).first().any { it.id == pending.id } })
        assertEquals(1, runBlocking { dao.observe(target.toString()).first().count { it.id == pending.id } })
        compose.waitUntil(10000) { compose.onAllNodesWithText(pending.title).fetchSemanticsNodes().isEmpty() }
        scrollToTag(doneMenu)
        compose.onNodeWithText(done.title).assertIsDisplayed()
        compose.onNodeWithTag("task-check-${done.id}").performClick()
        compose.waitUntil(10000) { runBlocking { dao.findTask(done.id)?.completed == false } }
        scrollToTag(doneMenu)
        compose.onNodeWithTag("task-check-${done.id}").assertIsOff()
        selectDayMode()
    }
}
