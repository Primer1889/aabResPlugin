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

    @Test
    fun replacesIdReferenceLiterals() {
        val mapping = mapOf("id/vigame_splash_container" to "id/a")
        val input = "android:id=\"@+id/vigame_splash_container\" android:layout_above=\"@id/vigame_splash_container\""
        val out = ResourceNameLiterals.apply(input, mapping)
        assertEquals(
            "android:id=\"@+id/a\" android:layout_above=\"@id/a\"",
            out
        )
        assertEquals(
            "id/a",
            ResourceNameLiterals.remapReferenceName("id/vigame_splash_container", mapping)
        )
        assertEquals(
            "com.example:id/a",
            ResourceNameLiterals.remapReferenceName("com.example:id/vigame_splash_container", mapping)
        )
        assertEquals("a", ResourceNameLiterals.remapReferenceName("vigame_splash_container", mapping))
    }
}
