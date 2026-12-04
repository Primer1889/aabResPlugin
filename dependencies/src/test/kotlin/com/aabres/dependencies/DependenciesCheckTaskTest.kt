package com.aabres.dependencies

import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DependenciesCheckTaskTest {

    @Rule
    @JvmField
    val folder = TemporaryFolder()

    @Test
    fun failsWhenTheResolvedTreeHitsARule() {
        val task = newTask()
        task.ruleOperations.set(listOf("+com.android.plugin:res"))
        task.compileCoordinates.set(listOf("androidx.core:core:1.13.1|com.android.plugin:res:1.0.0"))
        task.runtimeCoordinates.set(listOf("com.android.plugin:res:1.0.0"))

        try {
            task.check()
            throw AssertionError("应该拦截 com.android.plugin:res:1.0.0")
        } catch (expected: GradleException) {
            val message = expected.message.orEmpty()
            assertTrue(message.contains("变体 debug"))
            assertTrue(message.contains("命中 com.android.plugin:res"))
            assertTrue(message.contains("androidx.core:core:1.13.1 -> com.android.plugin:res:1.0.0"))
            assertTrue(message.contains("runtimeClasspath: com.android.plugin:res:1.0.0"))
        }
    }

    @Test
    fun fileCanRemoveARuleBeforeTheTreeIsChecked() {
        val file = File(folder.newFolder(), "banned.txt")
        file.writeText(
            """
            com.android.plugin:res
            -com.android.plugin:res
            """.trimIndent() + "\n"
        )
        val task = newTask()
        task.ruleOperations.set(listOf("@${file.canonicalPath}"))
        task.ruleFiles.from(file)
        task.compileCoordinates.set(listOf("com.android.plugin:res:1.0.0"))
        task.runtimeCoordinates.set(emptyList<String>())
        task.check()
    }

    private fun newTask(): DependenciesCheckTask {
        val project = ProjectBuilder.builder().withProjectDir(folder.newFolder()).build()
        return project.tasks.register("dependenciesDebugCheck", DependenciesCheckTask::class.java).get().apply {
            variantName.set("debug")
            checkEnabled.set(true)
        }
    }
}
