package com.aabres.resguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResGuardPluginTaskNameTest {

    @Test
    fun matchesResGuardPrefixedTaskNames() {
        assertTrue(
            ResGuardPlugin.shouldEnableResGuardTasks(
                listOf(":app:resGuardBundleCommonRelease")
            )
        )
        assertTrue(
            ResGuardPlugin.shouldEnableResGuardTasks(
                listOf("resguardCommonRelease")
            )
        )
        assertTrue(
            ResGuardPlugin.shouldEnableResGuardTasks(
                listOf("assembleDebug", ":app:resGuardCommonReleaseBundle")
            )
        )
        assertTrue(
            ResGuardPlugin.shouldEnableResGuardTasks(
                listOf(":app:resGuardCommonApkDebug", ":app:resGuardCommonApkRelease")
            )
        )
    }

    @Test
    fun legacyApkTaskNamesInsertApkBetweenFlavorAndBuildType() {
        assertEquals(
            "resGuardCommonApkDebug",
            ResGuardPlugin.legacyApkTaskName("common", "debug")
        )
        assertEquals(
            "resGuardCommonApkRelease",
            ResGuardPlugin.legacyApkTaskName("common", "release")
        )
        assertEquals(
            "resGuardApkDebug",
            ResGuardPlugin.legacyApkTaskName(null, "debug")
        )
        assertNull(ResGuardPlugin.legacyApkTaskName("common", null))
        assertNull(ResGuardPlugin.legacyApkTaskName("common", ""))
    }

    @Test
    fun skipsNonResGuardTaskNames() {
        assertFalse(
            ResGuardPlugin.shouldEnableResGuardTasks(
                listOf(":app:aabresguardCommonRelease")
            )
        )
        assertFalse(
            ResGuardPlugin.shouldEnableResGuardTasks(
                listOf("aabresguardCommonRelease")
            )
        )
        assertFalse(
            ResGuardPlugin.shouldEnableResGuardTasks(
                listOf(":app:assembleRelease", "bundleCommonRelease")
            )
        )
        assertFalse(ResGuardPlugin.shouldEnableResGuardTasks(emptyList()))
    }
}
