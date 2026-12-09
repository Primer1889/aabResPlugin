package com.aabres.dependencies.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DependencyCheckerTest {

    @Test
    fun reportsTheResolvedVersionAndBothClasspaths() {
        val rules = listOf(
            BanRule.parse("com.android.plugin:res"),
            BanRule.parse("com.other:lib:1.0.0"),
        )
        val compile = listOf(
            resolved(
                "com.android.plugin:res:1.2.3",
                listOf("com.foo:mid:1", "com.android.plugin:res:1.2.3"),
            ),
            resolved("androidx.core:core:1.13.1", listOf("androidx.core:core:1.13.1")),
        )
        val runtime = listOf(
            resolved("com.android.plugin:res:1.2.3", listOf("com.android.plugin:res:1.2.3")),
            resolved("com.other:lib:2.0.0", listOf("com.other:lib:2.0.0")),
        )

        val violations = DependencyChecker.violations(rules, compile, runtime)

        assertEquals(1, violations.size)
        assertEquals("com.android.plugin:res:1.2.3", violations[0].coordinate)
        assertEquals("com.android.plugin:res", violations[0].rule)
        assertEquals(
            listOf("compileClasspath", "runtimeClasspath"),
            violations[0].classpaths.map { it.classpath },
        )
        val console = DependencyChecker.formatConsole("release", compile, runtime, violations, true)
        assertTrue(console.contains("release compileClasspath 扫描 2 个"))
        assertTrue(console.contains("[dependencies]   androidx.core:core:1.13.1"))
        assertTrue(console.contains("[dependencies]   com.android.plugin:res:1.2.3"))
        assertTrue(console.contains("release runtimeClasspath 扫描 2 个"))
        assertTrue(console.contains("[dependencies]   com.other:lib:2.0.0"))
        assertTrue(console.contains("release 排除 1 个"))
        assertTrue(console.contains("com.android.plugin:res:1.2.3  命中 com.android.plugin:res"))
        val message = DependencyChecker.formatFailure("release", violations)
        assertTrue(message.contains("变体 release"))
        assertTrue(message.contains("com.foo:mid:1 -> com.android.plugin:res:1.2.3"))
        assertTrue(message.contains("runtimeClasspath: com.android.plugin:res:1.2.3"))
    }

    @Test
    fun resolvedDependenciesStayHiddenUnlessRequested() {
        val compile = listOf(resolved("androidx.core:core:1.13.1", listOf("androidx.core:core:1.13.1")))
        val runtime = listOf(resolved("com.android.plugin:res:1.2.3", listOf("com.android.plugin:res:1.2.3")))
        val violations = listOf(
            Violation(
                "com.android.plugin:res:1.2.3",
                "com.android.plugin:res",
                listOf(ClasspathHit("runtimeClasspath", listOf("com.android.plugin:res:1.2.3"))),
            )
        )
        val console = DependencyChecker.formatConsole("release", compile, runtime, violations, false)
        assertTrue(console.contains("release compileClasspath 扫描 1 个"))
        assertTrue(console.contains("release runtimeClasspath 扫描 1 个"))
        assertTrue(console.contains("release 排除 1 个"))
        assertTrue(console.contains("com.android.plugin:res:1.2.3  命中 com.android.plugin:res"))
        assertFalse(console.contains("androidx.core:core:1.13.1"))
    }

    @Test
    fun versionThatIsNotSelectedDoesNotFail() {
        val rules = listOf(BanRule.parse("com.android.plugin:res:1.0.0"))
        val selected = listOf(resolved("com.android.plugin:res:2.0.0", listOf("com.android.plugin:res:2.0.0")))
        assertEquals(emptyList<Violation>(), DependencyChecker.violations(rules, selected, emptyList()))
    }

    @Test
    fun exactRuleIsTheOneReported() {
        val rules = listOf(
            BanRule.parse("com.android.plugin:res"),
            BanRule.parse("com.android.plugin:res:1.0.0"),
        )
        val selected = listOf(resolved("com.android.plugin:res:1.0.0", listOf("com.android.plugin:res:1.0.0")))
        val violations = DependencyChecker.violations(rules, selected, emptyList())
        assertEquals("com.android.plugin:res:1.0.0", violations.single().rule)
    }

    private fun resolved(notation: String, path: List<String>): ResolvedModule {
        return ResolvedModule(ModuleCoordinate.parse(notation), path)
    }
}
