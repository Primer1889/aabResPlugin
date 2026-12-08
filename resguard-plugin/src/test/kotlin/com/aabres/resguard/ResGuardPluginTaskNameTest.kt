package com.aabres.resguard

import org.junit.Assert.assertFalse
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
