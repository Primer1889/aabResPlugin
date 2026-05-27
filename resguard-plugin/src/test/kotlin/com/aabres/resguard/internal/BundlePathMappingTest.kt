package com.aabres.resguard.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BundlePathMappingTest {

    @Test
    fun stripBaseModulePrefixForPb() {
        val mapping = mapOf(
            "base/res/values/themes.xml" to "base/res/a/b.xml"
        )
        val stripped = BundlePathMapping.stripForResourceTable(mapping, "base/resources.pb")
        assertEquals(mapOf("res/values/themes.xml" to "res/a/b.xml"), stripped)
    }

    @Test
    fun detectsBundleResourceTablePaths() {
        assertTrue(BundlePathMapping.isResourcesPb("base/resources.pb"))
        assertTrue(BundlePathMapping.isResourcesArsc("base/resources.arsc"))
    }
}
