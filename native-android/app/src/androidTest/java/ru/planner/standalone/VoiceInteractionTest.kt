package ru.planner.standalone

import android.app.Activity
import android.app.Instrumentation
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.runners.MethodSorters
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class VoiceInteractionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun section(index: Int) = compose.onNodeWithTag("nav-$index").performClick()
    private fun click(text: String) = compose.onNode(hasText(text) and hasClickAction()).performClick()
    private fun microphone() = compose.onAllNodesWithTag("voice-input").onFirst()

    // No permission pre-grant: exercise the actual Android permission-controller UI.
    @Test fun aActualMicrophonePermissionDialog() {
        val context = compose.activity
        assertEquals(PackageManager.PERMISSION_DENIED, ContextCompat.checkSelfPermission(context,android.Manifest.permission.RECORD_AUDIO))
        section(0)
        compose.onNodeWithContentDescription("Поиск").performClick()
        microphone().performClick()
        compose.onNodeWithTag("voice-start-offline").performClick()
        fun findAllow(node:AccessibilityNodeInfo?):AccessibilityNodeInfo? {
            if(node==null)return null
            if(node.viewIdResourceName?.endsWith(":id/permission_allow_foreground_only_button")==true ||
               node.viewIdResourceName?.endsWith(":id/permission_allow_button")==true)return node
            for(i in 0 until node.childCount) findAllow(node.getChild(i))?.let{return it}
            return null
        }
        var allow:AccessibilityNodeInfo?=null
        val deadline=SystemClock.elapsedRealtime()+12000
        while(allow==null&&SystemClock.elapsedRealtime()<deadline){
            allow=findAllow(instrumentation.uiAutomation.rootInActiveWindow)
            if(allow==null)SystemClock.sleep(150)
        }
        assertTrue("Android permission controller displayed Allow microphone button",allow!=null)
        assertTrue(allow!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        compose.waitUntil(10000){ContextCompat.checkSelfPermission(context,android.Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED}
        compose.waitUntil(10000){compose.onAllNodesWithText("Слушаю…").fetchSemanticsNodes().isNotEmpty()||compose.onAllNodesWithText("Закрыть").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Не удалось запросить доступ к микрофону.",substring=true).assertDoesNotExist()
        if(compose.onAllNodesWithText("Отмена").fetchSemanticsNodes().isNotEmpty())click("Отмена")
        else if(compose.onAllNodesWithText("Закрыть").fetchSemanticsNodes().isNotEmpty())click("Закрыть")
        compose.onNode(hasText("Поиск по приложению") and hasSetTextAction()).assertExists()
    }

    // Real ActivityResultRegistry and FragmentActivity; monitor intercepts only
    // the external recognizer's response, after Android accepts the launch code.
    @Test fun bActualSystemRecognitionLaunch() {
        val spoken="реальныйзапуск"
        val response=Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS,arrayListOf(spoken))
        val monitor=instrumentation.addMonitor(IntentFilter(RecognizerIntent.ACTION_RECOGNIZE_SPEECH),Instrumentation.ActivityResult(Activity.RESULT_OK,response),true)
        try {
            section(0)
            compose.onNodeWithContentDescription("Поиск").performClick()
            microphone().performClick()
            compose.onNodeWithTag("voice-start-system").performClick()
            compose.waitUntil(10000){monitor.hits>0}
            compose.waitUntil(10000){compose.onAllNodes(hasSetTextAction() and hasText(spoken,substring=true)).fetchSemanticsNodes().isNotEmpty()}
            assertEquals(1,monitor.hits)
        } finally {instrumentation.removeMonitor(monitor)}
    }

    // AndroidX ActivityResultRegistry test double. It tests the real Compose click,
    // launch contract, language extras, result callback, and field insertion. No fake microphone audio.
    private inner class SpeechRegistry(private val context: android.content.Context) : ActivityResultRegistry() {
        var spoken = ""
        var canceled = false
        var failLaunch = false
        var launches = 0
        override fun <I,O> onLaunch(requestCode:Int, contract:ActivityResultContract<I,O>, input:I, options:ActivityOptionsCompat?) {
            val intent = contract.createIntent(context,input)
            assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH,intent.action)
            assertEquals("ru-RU",intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
            launches++
            if(failLaunch) throw ActivityNotFoundException("Test: unavailable speech service")
            val code = if(canceled) Activity.RESULT_CANCELED else Activity.RESULT_OK
            val data = if(canceled) null else Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS,arrayListOf(spoken))
            Handler(Looper.getMainLooper()).post { dispatchResult(requestCode,code,data) }
        }
    }
    private fun withSpeechRegistry(): SpeechRegistry {
        compose.waitUntil(10000) { compose.onAllNodesWithTag("nav-0").fetchSemanticsNodes().isNotEmpty() }
        val registry = SpeechRegistry(compose.activity)
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        val activity = compose.activity
        val db = PlannerDb.get(activity)
        compose.runOnUiThread {
            activity.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    Planner(db.tasks(),db.shopping(),db.notes(),db.recipes(),db.movies(),db.birthdays(),"",{})
                }
            }
        }
        compose.waitForIdle()
        return registry
    }

    private fun dictate(registry:SpeechRegistry,spoken:String) {
        compose.runOnIdle { registry.spoken = spoken; registry.canceled = false; registry.failLaunch = false }
        val previous = registry.launches
        microphone().performClick()
        compose.onNodeWithTag("voice-start-system").assertIsDisplayed().performClick()
        compose.waitUntil(10000) {
            compose.onAllNodes(hasSetTextAction() and hasText(spoken,substring=true)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(previous+1,registry.launches)
    }
    @Test fun speechClickAndReturnTextAcrossSections() {
        val registry = withSpeechRegistry()
        section(0); compose.onNodeWithTag("quick-add").performClick(); dictate(registry,"планголос"); click("Отмена")
        section(1); compose.onNodeWithTag("shopping-options").performClick(); click("Дополнительные списки"); click("Новый список"); dictate(registry,"покупкиголос"); click("Отмена")
        section(2); dictate(registry,"заметкиголос"); section(4); click("Фильмы"); dictate(registry,"фильмголос")
        section(3); dictate(registry,"рецептголос")
        section(4); click("Дни рождения"); click("Добавить день рождения"); dictate(registry,"деньголос"); click("Отмена")
        assertEquals(6,registry.launches)
    }

    @Test fun bulkVoiceProductsCreateSeparateCategorizedRows() {
        val registry=withSpeechRegistry()
        val db=PlannerDb.get(compose.activity)
        val id=java.util.UUID.randomUUID().toString()
        kotlinx.coroutines.runBlocking { db.shopping().addList(ShoppingList(id,"А диктовка "+id.take(6))) }
        section(1)
        // Select the unique test list, including when dated purchases exist.
        val controls=if(compose.onAllNodesWithTag("shopping-controls").fetchSemanticsNodes().isNotEmpty())"shopping-controls" else "shopping-products"
        compose.waitUntil(10000) { compose.onAllNodesWithTag(controls).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(controls).performScrollToNode(hasTestTag("shopping-options"))
        compose.onNodeWithTag("shopping-options").performClick()
        click("Дополнительные списки")
        compose.onNodeWithTag(controls).performScrollToNode(hasTestTag("shopping-list-" + id))
        compose.onNodeWithTag("shopping-list-" + id).performClick()
        // Selecting a list closes the picker and restores the quick-entry card at index 0.
        // Its microphone tag is on a nested trailing icon (unmerged semantics).
        compose.waitUntil(10000) { compose.onAllNodesWithTag("shopping-list-" + id).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag(controls).performScrollToIndex(0)
        compose.waitUntil(10000) { compose.onAllNodesWithText("Что купить?").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("А диктовка "+id.take(6)).assertExists()
        compose.runOnIdle { registry.spoken="свинина колбаса молоко 1 л говядины";registry.canceled=false;registry.failLaunch=false }
        compose.onNode(hasTestTag("voice-input") and hasAnyAncestor(hasTestTag("shopping-product-mic")),useUnmergedTree=true).performClick()
        compose.onNodeWithTag("voice-start-system").performClick()
        compose.waitUntil(15000){compose.onAllNodesWithText("Проверить покупки").fetchSemanticsNodes().isNotEmpty()}
        assertEquals(1,registry.launches)
        compose.onNodeWithText("молоко 1 л").assertExists()
        compose.onNodeWithText("свинина").assertExists()
        compose.onNodeWithText("колбаса").assertExists()
        compose.onNodeWithText("говядина").assertExists()
        click("Добавить")
        compose.waitUntil(10000){kotlinx.coroutines.runBlocking{db.shopping().snapshot(id).size==4}}
        val items=kotlinx.coroutines.runBlocking{db.shopping().snapshot(id)}
        assertEquals(setOf("Молочные продукты","Мясо и птица","Колбасные изделия"),items.map{it.category}.toSet())
    }

    @Test fun canceledAndMissingSpeechServiceKeepPlannerOpen() {
        val registry = withSpeechRegistry()
        compose.onNodeWithContentDescription("Поиск").performClick()
        compose.runOnIdle { registry.canceled = true }
        microphone().performClick()
        compose.onNodeWithTag("voice-start-system").performClick()
        compose.waitForIdle()
        assertEquals(1,registry.launches)
        compose.onNode(hasText("Поиск по приложению") and hasSetTextAction()).assertExists()
        compose.runOnIdle { registry.canceled = false; registry.failLaunch = true }
        microphone().performClick()
        compose.onNodeWithTag("voice-start-system").performClick()
        compose.onNodeWithText("Системное окно диктовки недоступно. Попробовать распознавание внутри приложения?").assertExists()
        click("Отмена")
        compose.onNode(hasText("Поиск по приложению") and hasSetTextAction()).assertExists()
        dictate(registry,"повторголос")
    }

    // Actual Android offline service path (not mocked): either listening or actionable failure.
    @Test fun offlineVoiceUnavailableOrListeningKeepsPlannerOpen() {
        instrumentation.uiAutomation.grantRuntimePermission(compose.activity.packageName,android.Manifest.permission.RECORD_AUDIO)
        section(0)
        compose.onNodeWithContentDescription("Поиск").performClick()
        microphone().performClick()
        compose.onNodeWithTag("voice-start-offline").performClick()
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("Слушаю…").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithText("Закрыть").fetchSemanticsNodes().isNotEmpty()
        }
        if (compose.onAllNodesWithText("Отмена").fetchSemanticsNodes().isNotEmpty()) click("Отмена")
        else if (compose.onAllNodesWithText("Закрыть").fetchSemanticsNodes().isNotEmpty()) click("Закрыть")
        compose.onNode(hasText("Поиск по приложению") and hasSetTextAction()).assertExists()
        assertFalse(compose.activity.isFinishing)
    }
}
