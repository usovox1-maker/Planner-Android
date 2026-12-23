package ru.planner.standalone

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProtectionSettingsTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun click(label: String) =
        compose.onNode(hasText(label) and hasClickAction()).performClick()

    @Test fun notificationSwitchesRetainIndependentValues() {
        val keys = listOf("tasks_enabled", "birthdays_enabled", "sound_enabled", "popups_enabled")
        val prefs = compose.activity.getSharedPreferences("notification_preferences", Context.MODE_PRIVATE)
        val previous = keys.associateWith { if (prefs.contains(it)) prefs.getBoolean(it, true) else null }
        try {
            val editor = prefs.edit()
            keys.forEach { editor.putBoolean(it, true) }
            assertTrue(editor.commit())
            compose.onNodeWithTag("nav-4").performClick()
            compose.onNode(hasText("Уведомления") and hasClickAction()).performScrollTo().performClick()
            val switches = keys.map { compose.onNodeWithTag("notification-$it") }
            switches.forEach { it.assertIsOn() }

            // Disabling sound must not turn off the task/birthday types or popups.
            switches[2].performClick()
            compose.waitUntil(5000) { !prefs.getBoolean(keys[2], true) }
            switches[2].assertIsOff()
            listOf(0, 1, 3).forEach { switches[it].assertIsOn() }
            switches[0].performClick()
            switches[3].performClick()
            compose.waitUntil(5000) { !prefs.getBoolean(keys[0], true) && !prefs.getBoolean(keys[3], true) }
            assertTrue(prefs.getBoolean(keys[1], false))
            click("Назад")
            compose.onNode(hasText("Уведомления") and hasClickAction()).performScrollTo().performClick()
            switches[0].assertIsOff()
            switches[1].assertIsOn()
            switches[2].assertIsOff()
            switches[3].assertIsOff()
            compose.onNodeWithText("Уведомления раздела «Цикл» всегда выключены.").assertExists()
            click("Назад")
        } finally {
            val restore = prefs.edit()
            previous.forEach { (key, value) ->
                if (value == null) restore.remove(key) else restore.putBoolean(key, value)
            }
            restore.commit()
            ReminderWorker.refresh(compose.activity)
        }
    }

    @Test fun appRequiresPinAgainAfterBackgrounding() {
        val security = AppSecurity(compose.activity.applicationContext)
        // Run only on the disposable CI emulator; never reset a configured installation.
        check(!security.configured)
        val pin = "629143"
        fun enter(value: String) {
            compose.onNode(hasText("PIN-код") and hasSetTextAction()).performTextInput(value)
            click("Разблокировать")
        }
        fun waitLocked() {
            compose.waitUntil(15000) { compose.onAllNodesWithText("Planner заблокирован").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("nav-0").assertDoesNotExist()
        }
        try {
            security.setup(pin)
            compose.waitForIdle()
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            waitLocked()
            enter("999999")
            compose.waitUntil(15000) { compose.onAllNodesWithText("Неверный PIN-код").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("nav-0").assertDoesNotExist()
            enter(pin)
            compose.waitUntil(15000) { compose.onAllNodesWithTag("nav-0").fetchSemanticsNodes().isNotEmpty() }
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            waitLocked()
            enter(pin)
            compose.waitUntil(15000) { compose.onAllNodesWithTag("nav-0").fetchSemanticsNodes().isNotEmpty() }
        } finally {
            security.preferences.edit().clear().commit()
            compose.waitForIdle()
        }
    }
}
