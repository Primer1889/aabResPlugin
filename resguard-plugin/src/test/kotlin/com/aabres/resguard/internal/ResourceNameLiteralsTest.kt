package com.aabres.resguard.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourceNameLiteralsTest {

    @Test
    fun replacesDrawableReferenceWithPathAlignedMapping() {
        val mapping = mapOf("drawable/icon" to "uv/za")
        val out = ResourceNameLiterals.apply("android:src=\"@drawable/icon\"", mapping)
        assertEquals("android:src=\"@uv/za\"", out)
    }

    @Test
    fun replacesStyleReferenceLiterals() {
        val mapping = mapOf("style/Theme.App" to "style/a")
        val input = "android:theme=\"@style/Theme.App\" parent=\"@style/Theme.App\""
        val out = ResourceNameLiterals.apply(input, mapping)
        assertTrue(out.contains("@style/a"))
        assertTrue(!out.contains("Theme.App"))
    }
}
