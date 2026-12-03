package com.aabres.resguard.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourceMappingTest {

    @Test
    fun logicalKeyFromDrawablePath() {
        assertEquals(
            "drawable/icon",
            ResourceMapping.logicalKeyFromZipPath("res/drawable/icon.JPG")
        )
        assertEquals(
            "drawable/icon",
            ResourceMapping.logicalKeyFromZipPath("base/res/drawable-mdpi/icon.png")
        )
    }

    @Test
    fun obfuscatedNamesFromZipPath() {
        assertEquals(
            "uv" to "za",
            ResourceMapping.obfuscatedNamesFromZipPath("res/uv/za.JPG")
        )
    }

    @Test
    fun ninePatchUsesEntryNameWithoutDotNine() {
        assertEquals(
            "drawable/abc_ab_share_pack_mtrl_alpha",
            ResourceMapping.logicalKeyFromZipPath(
                "base/res/drawable-xxhdpi/abc_ab_share_pack_mtrl_alpha.9.png"
            )
        )
        assertEquals(
            "uv" to "sgy",
            ResourceMapping.obfuscatedNamesFromZipPath("base/res/uv/sgy.9.png")
        )
        assertEquals(".9.png", ResourceMapping.fileSuffix("abc_bg.9.png"))
        assertEquals("abc_bg", ResourceMapping.entryStem("abc_bg.9.png"))
    }

    @Test
    fun writeUnifiedMappings_oneLinePerResource() {
        val sink = StringBuilder()
        ResourceMapping.writeUnifiedMappings(
            sink,
            pathMapping = mapOf(
                "res/drawable/icon.JPG" to "res/uv/za.JPG"
            ),
            nameMapping = mapOf(
                "drawable/icon" to "uv/za"
            )
        )
        val text = sink.toString()
        assertFalse(text.contains("## resource names"))
        assertEquals(
            "## res 路径映射\nres/drawable -> res/uv\n\n" +
                "## res 文件名映射\nres/drawable/icon.JPG -> res/uv/za.JPG\n",
            text
        )
    }

    @Test
    fun writeUnifiedMappings_styleOnlyWhenNoPath() {
        val sink = StringBuilder()
        ResourceMapping.writeUnifiedMappings(
            sink,
            pathMapping = emptyMap(),
            nameMapping = mapOf("style/Theme.App" to "style/a")
        )
        assertEquals("## res 文件名映射\nstyle/Theme.App -> style/a\n", sink.toString())
    }

    @Test
    fun pathScheduledOnlyWhenInMappingKeys() {
        val mapping = mapOf("res/layout/a.xml" to "res/x/b.xml")
        assertTrue(ResourceMapping.isPathScheduledForObfuscation(mapping, "res/layout/a.xml"))
        assertFalse(
            ResourceMapping.isPathScheduledForObfuscation(
                mapping,
                "res/layout/abc_search_dropdown_item_icons_2line.xml"
            )
        )
    }

    @Test
    fun registry_pathMappingOverridesSeparateNameMapping() {
        val registry = ResourceMappingRegistry()
        registry.recordZipPath("base/res/drawable/icon.png", "base/res/uv/za.png")
        registry.recordResourceName("drawable/icon", "d/aau")
        assertEquals(mapOf("drawable/icon" to "drawable/za"), registry.toXmlNameMapping())
        val sink = StringBuilder()
        registry.appendToMappingSink(sink)
        assertEquals(
            "## res 路径映射\nbase/res/drawable -> base/res/uv\n\n" +
                "## res 文件名映射\nbase/res/drawable/icon.png -> base/res/uv/za.png\n",
            sink.toString()
        )
    }

    @Test
    fun writeUnifiedMappings_aabDrawableDedupesNameMapping() {
        val sink = StringBuilder()
        ResourceMapping.writeUnifiedMappings(
            sink,
            pathMapping = mapOf(
                "base/res/drawable/icon.png" to "base/res/uv/za.png"
            ),
            nameMapping = mapOf(
                "drawable/icon" to "uv/za"
            )
        )
        val text = sink.toString()
        assertEquals(
            "## res 路径映射\nbase/res/drawable -> base/res/uv\n\n" +
                "## res 文件名映射\nbase/res/drawable/icon.png -> base/res/uv/za.png\n",
            text
        )
        assertEquals(1, ResourceMapping.countMappingLinesForLogical(text, "base/res/drawable/icon.png"))
    }
}
