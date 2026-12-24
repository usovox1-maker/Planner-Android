package ru.planner.standalone

import android.content.ComponentName
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LauncherIconTest {
    @Test
    fun installedApplicationAndLauncherUseTheNewAdaptiveIcon() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val packageManager = context.packageManager
        val activity = packageManager.getActivityInfo(
            ComponentName(context, MainActivity::class.java), 0
        )
        val launcherIcon = R.mipmap.planner_launcher_v2
        assertEquals(launcherIcon, context.applicationInfo.icon)
        assertEquals(launcherIcon, activity.iconResource)
        assertTrue(packageManager.getApplicationIcon(context.packageName) is AdaptiveIconDrawable)
        assertTrue(activity.loadIcon(packageManager) is AdaptiveIconDrawable)
    }
}
