package com.aabres.resguard.internal

import org.junit.Assert.assertEquals
import org.junit.Test

class ArscTypePoolFromMappingTest {

    @Test
    fun pathMapping_derivesLogicalTypeToShortDir() {
        val mapping = mapOf(
            "res/drawable/icon.png" to "res/m/za.png",
            "res/anim/fade.xml" to "res/a/b.xml",
            "res/layout/main.xml" to "res/adb/c.xml"
        )
        val logicalToShort = mapping.entries.mapNotNull { (old, new) ->
            val logical = ResourceMapping.logicalKeyFromZipPath(old) ?: return@mapNotNull null
            val type = logical.substringBefore('/')
            val short = ResourceMapping.obfuscatedNamesFromZipPath(new)?.first ?: return@mapNotNull null
            type to short
        }.toMap()

        assertEquals("m", logicalToShort["drawable"])
        assertEquals("a", logicalToShort["anim"])
        assertEquals("adb", logicalToShort["layout"])
    }
}
