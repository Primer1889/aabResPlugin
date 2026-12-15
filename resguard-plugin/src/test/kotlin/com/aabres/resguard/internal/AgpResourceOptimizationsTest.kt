package com.aabres.resguard.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgpResourceOptimizationsTest {

    @Test
    fun configuredLogNamesTheDisabledProperty() {
        assertTrue(
            AgpResourceOptimizations.CONFIGURED_LOG.contains(
                "配置了 android.enableResourceOptimizations=false"
            )
        )
    }

    @Test
    fun overrideUsesUpdateOverridePropertiesOnWrappedStore() {
        val store = OverrideStore(
            mapOf(
                "android.enableResourceOptimizations" to "true",
                "android.useAndroidX" to "kept"
            )
        )
        val shared = SharedProperties(store)

        assertTrue(
            AgpResourceOptimizations.overrideProperty(
                shared,
                AgpResourceOptimizations.PROPERTY,
                AgpResourceOptimizations.DISABLED
            )
        )
        assertEquals("false", shared.find(AgpResourceOptimizations.PROPERTY))
        assertEquals("kept", shared.find("android.useAndroidX"))
    }

    @Test
    fun overrideReplacesSnapshotWhenUpdateMethodIsMissing() {
        val frozen = SnapshotProperties(
            mapOf(
                "android.enableResourceOptimizations" to "true",
                "android.useAndroidX" to "true"
            )
        )

        assertTrue(
            AgpResourceOptimizations.overrideProperty(
                frozen,
                AgpResourceOptimizations.PROPERTY,
                AgpResourceOptimizations.DISABLED
            )
        )
        assertEquals("false", frozen.find(AgpResourceOptimizations.PROPERTY))
        assertEquals("true", frozen.find("android.useAndroidX"))
    }

    @Test
    fun overrideFailsWhenPropertyCannotBeStored() {
        assertFalse(
            AgpResourceOptimizations.overrideProperty(
                NoPropertyStore(),
                AgpResourceOptimizations.PROPERTY,
                AgpResourceOptimizations.DISABLED
            )
        )
    }

    private class OverrideStore(values: Map<String, Any?>) {
        private val values = LinkedHashMap(values)

        fun updateOverrideProperties(incoming: Map<String, Any?>) {
            values.putAll(incoming)
        }

        fun find(name: String): Any? = values[name]
    }

    private class SharedProperties(private val store: OverrideStore) {
        fun find(name: String): Any? = store.find(name)

        @Suppress("unused")
        private fun gradleProperties(): OverrideStore = store
    }

    private class SnapshotProperties(initial: Map<String, Any?>) {
        @Suppress("unused")
        private var properties: Map<String, Any?> = initial

        fun find(name: String): Any? = properties[name]
    }

    private class NoPropertyStore
}
