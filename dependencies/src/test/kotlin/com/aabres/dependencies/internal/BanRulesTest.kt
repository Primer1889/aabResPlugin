package com.aabres.dependencies.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BanRulesTest {

    @Test
    fun moduleRuleMatchesEveryVersionOfThatLibrary() {
        val rule = BanRule.parse("com.android.plugin:res")
        assertTrue(rule.matches(ModuleCoordinate.parse("com.android.plugin:res:1.0.0")))
        assertTrue(rule.matches(ModuleCoordinate.parse("com.android.plugin:res:2.0.0")))
        assertFalse(rule.matches(ModuleCoordinate.parse("com.android.plugin:other:1.0.0")))
    }

    @Test
    fun versionRuleMatchesOnlyThatVersion() {
        val rule = BanRule.parse("  com.android.plugin:res:1.0.0  ")
        assertEquals("com.android.plugin:res:1.0.0", rule.notation)
        assertTrue(rule.matches(ModuleCoordinate.parse("com.android.plugin:res:1.0.0")))
        assertFalse(rule.matches(ModuleCoordinate.parse("com.android.plugin:res:1.0.1")))
    }

    @Test
    fun rejectsCoordinatesThatAreNotTwoOrThreeSegments() {
        assertInvalid("")
        assertInvalid("com.android.plugin")
        assertInvalid("com.android.plugin:res:")
        assertInvalid(":res:1.0.0")
        assertInvalid("com.android.plugin:res:1.0.0:classifier")
        assertInvalid("com.android.plugin:res:1 0")
    }

    @Test
    fun removeDeletesOnlyTheSameNotation() {
        val rules = RuleSet.resolve(
            listOf(
                "+com.android.plugin:res",
                "+com.android.plugin:res:1.0.0",
                "-com.android.plugin:res:1.0.0",
            )
        ) { error(it) }
        assertEquals(listOf("com.android.plugin:res"), rules.toRules().map { it.notation })
        assertTrue(
            BanRule.strictestMatch(rules.toRules(), ModuleCoordinate.parse("com.android.plugin:res:1.0.0")) != null
        )
    }

    @Test
    fun fileCanAddAndRemoveRules() {
        val rules = RuleSet.resolve(listOf("@/tmp/banned.txt")) {
            listOf(
                "# 注释",
                "",
                "  com.android.plugin:res  ",
                "-com.android.plugin:res",
                "+com.android.plugin:res:1.0.0",
                "com.example:other:2",
            )
        }
        assertEquals(
            listOf("com.android.plugin:res:1.0.0", "com.example:other:2"),
            rules.toRules().map { it.notation },
        )
    }

    @Test
    fun laterOperationsOverrideTheFile() {
        val rules = RuleSet.resolve(
            listOf(
                "@/tmp/banned.txt",
                "-com.android.plugin:res",
                "+com.example:legacy:2.0.0",
            )
        ) {
            listOf("com.android.plugin:res", "com.android.plugin:res:1.0.0")
        }
        assertEquals(
            listOf("com.android.plugin:res:1.0.0", "com.example:legacy:2.0.0"),
            rules.toRules().map { it.notation },
        )
    }

    @Test
    fun invalidFileLineNamesTheFileAndLine() {
        try {
            RuleSet.resolve(listOf("@/tmp/banned.txt")) {
                listOf("com.ok:lib", "not a coordinate")
            }
            throw AssertionError("应该拒绝无法解析的行")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.startsWith("/tmp/banned.txt:2:"))
        }
    }

    @Test
    fun exactVersionRuleBeatsModuleRule() {
        val rules = listOf(
            BanRule.parse("com.android.plugin:res"),
            BanRule.parse("com.android.plugin:res:1.0.0"),
        )
        assertEquals(
            "com.android.plugin:res:1.0.0",
            BanRule.strictestMatch(rules, ModuleCoordinate.parse("com.android.plugin:res:1.0.0"))?.notation,
        )
        assertEquals(
            "com.android.plugin:res",
            BanRule.strictestMatch(rules, ModuleCoordinate.parse("com.android.plugin:res:2.0.0"))?.notation,
        )
        assertEquals(
            null,
            BanRule.strictestMatch(rules, ModuleCoordinate.parse("com.other:lib:1.0.0")),
        )
    }

    private fun assertInvalid(notation: String) {
        try {
            BanRule.parse(notation)
            throw AssertionError("应该拒绝坐标：$notation")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.isNotEmpty())
        }
    }
}
