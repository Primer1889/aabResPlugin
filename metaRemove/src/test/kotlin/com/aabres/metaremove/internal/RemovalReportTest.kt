package com.aabres.metaremove.internal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemovalReportTest {

    @Test
    fun disabledExplainsThatClassesStay() {
        val text = RemovalReport.disabled("release")
        assertTrue(text.contains("enable: false"))
        assertTrue(text.contains("插件已关闭，未改写 class。"))
    }

    @Test
    fun emptyPrefixesRemoveNothing() {
        val text = RemovalReport.noPrefixes("debug")
        assertTrue(text.contains("prefixes: (empty)"))
        assertTrue(text.contains("packagePrefixes 为空，未移除注解。"))
    }

    @Test
    fun formatShowsMetadataClassWhenItDiffers() {
        val text = RemovalReport.format(
            "release",
            listOf("com.mckj.resource"),
            10,
            listOf(
                RemovedClass(
                    "com.ngytts.zsewxb\$ooo0O0oo",
                    "com.mckj.resource.Foo\$onReceive\$1"
                )
            )
        )
        assertTrue(text.contains("prefixes: com.mckj.resource"))
        assertTrue(text.contains("classes: 10"))
        assertTrue(text.contains("removed: 1"))
        assertTrue(
            text.contains(
                "com.ngytts.zsewxb\$ooo0O0oo c=com.mckj.resource.Foo\$onReceive\$1"
            )
        )
    }

    @Test
    fun formatOmitsMetadataClassWhenItMatchesTheBinaryName() {
        val text = RemovalReport.format(
            "release",
            listOf("com.foo"),
            1,
            listOf(RemovedClass("com.foo.Bar", "com.foo.Bar"))
        )
        assertTrue(text.contains("com.foo.Bar"))
        assertFalse(text.contains("c=com.foo.Bar"))
    }
}
