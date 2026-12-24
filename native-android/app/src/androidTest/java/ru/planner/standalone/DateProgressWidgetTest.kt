package ru.planner.standalone

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Color
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DateProgressWidgetTest {
    @Test
    fun widgetUsesTheApprovedTurquoiseTileAndChangesWithRealData() {
        val first = dateProgressBitmap(DateProgressLabel.from(LocalDate.of(2026, 12, 24), 2, 5))
        val differentDate = dateProgressBitmap(DateProgressLabel.from(LocalDate.of(2026, 12, 25), 2, 5))
        val differentProgress = dateProgressBitmap(DateProgressLabel.from(LocalDate.of(2026, 12, 24), 3, 5))
        assertEquals(432, first.width)
        assertEquals(432, first.height)
        assertEquals(Color.TRANSPARENT, first.getPixel(0, 0))
        assertEquals(Color.parseColor("#005B4E"), first.getPixel(216, 20))
        assertEquals(Color.parseColor("#F5F2E9"), first.getPixel(20, 216))
        assertEquals(Color.parseColor("#005B4E"), first.getPixel(4, 216))
        // Same weekday/day and counts in different months must have identical appearance.
        val january = dateProgressBitmap(DateProgressLabel.from(LocalDate.of(2026, 1, 1), 2, 5))
        val october = dateProgressBitmap(DateProgressLabel.from(LocalDate.of(2026, 10, 1), 2, 5))
        org.junit.Assert.assertTrue(january.sameAs(october))
        assertFalse(first.sameAs(differentDate))
        assertFalse(first.sameAs(differentProgress))
    }

    @Test
    fun installedWidgetAdvertisesTheApprovedPreview() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val provider = ComponentName(context, DateProgressWidget::class.java)
        val info = AppWidgetManager.getInstance(context).installedProviders.first { it.provider == provider }
        assertEquals(R.layout.planner_date_widget, info.initialLayout)
        if (Build.VERSION.SDK_INT >= 31) {
            assertEquals(1, info.targetCellWidth)
            assertEquals(1, info.targetCellHeight)
            assertEquals(R.layout.planner_date_widget_preview, info.previewLayout)
        }
    }
}
