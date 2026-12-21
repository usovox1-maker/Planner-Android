package ru.planner.standalone
import org.junit.Assert.*
import org.junit.Test

class UpdatePolicyTest {
    @Test fun acceptsOnlyNativeVersionTagsAndExactApkPath() {
        assertEquals(2L, UpdatePolicy.code("android-v1-2"))
        assertNull(UpdatePolicy.code("v2026.12.14-1-5"))
        assertNull(UpdatePolicy.code("android-v1-0"))
        assertTrue(UpdatePolicy.download("android-v1-2", "https://github.com/usovox1-maker/Planner-Android/releases/download/android-v1-2/Planner.apk"))
        assertFalse(UpdatePolicy.download("android-v1-2", "https://example.com/Planner.apk"))
        assertFalse(UpdatePolicy.download("android-v1-2", "https://github.com/usovox1-maker/Planner/releases/download/android-v1-2/Planner.apk"))
        assertFalse(UpdatePolicy.download("android-v1-2", "https://github.com/usovox1-maker/Planner-Android/releases/download/android-v1-2/planner.apk"))
    }
}
