package com.aabres.metaremove.internal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackagePrefixMatcherTest {

    @Test
    fun matchesPackageSubpackageAndInnerClass() {
        val prefixes = listOf("com.mckj.resource")
        assertTrue(PackagePrefixMatcher.matches("com/mckj/resource/Foo", prefixes))
        assertTrue(PackagePrefixMatcher.matches("com.mckj.resource.notification2.Foo", prefixes))
        assertTrue(
            PackagePrefixMatcher.matches(
                "com/mckj/resource/notification2/Foo\$onReceive\$1",
                prefixes
            )
        )
    }

    @Test
    fun parentPrefixMatchesNestedPackage() {
        assertTrue(
            PackagePrefixMatcher.matches(
                "com.mckj.resource.Foo",
                listOf("com.mckj")
            )
        )
    }

    @Test
    fun rejectsSiblingPackage() {
        assertFalse(
            PackagePrefixMatcher.matches(
                "com/mckj/resource2/Foo",
                listOf("com.mckj.resource")
            )
        )
        assertFalse(
            PackagePrefixMatcher.matches(
                "com.foobar.Baz",
                listOf("com.foo")
            )
        )
    }

    @Test
    fun blankPrefixMatchesNothing() {
        val prefixes = listOf("", " ", ".", "...")
        assertFalse(PackagePrefixMatcher.matches("com/foo/Bar", prefixes))
        assertFalse(PackagePrefixMatcher.matches("com.foo.Bar", prefixes))
    }

    @Test
    fun trimsSpaceAndTrailingDot() {
        assertTrue(
            PackagePrefixMatcher.matches(
                "com/foo/Bar",
                listOf("  com.foo.  ")
            )
        )
    }

    @Test
    fun exactClassNameMatchesItsInnerClass() {
        assertTrue(PackagePrefixMatcher.matches("com.foo.Bar", listOf("com.foo.Bar")))
        assertTrue(PackagePrefixMatcher.matches("com.foo.Bar\$Inner", listOf("com.foo.Bar")))
        assertFalse(PackagePrefixMatcher.matches("com.foo.BarExtra", listOf("com.foo.Bar")))
    }
}
