package com.aabres.dependencies

import com.aabres.dependencies.internal.BanRule
import com.aabres.dependencies.internal.RuntimeDependencyStripper
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DependenciesCheckTaskTest {

    @Rule
    @JvmField
    val folder = TemporaryFolder()

    @Test
    fun removesMatchedRuntimeDependencyAndKeepsTheBuildGoing() {
        val project = ProjectBuilder.builder().withProjectDir(folder.newFolder()).build()
        project.plugins.apply("java")
        project.repositories.mavenCentral()
        project.dependencies.add("implementation", "junit:junit:4.13.2")
        val runtime = project.configurations.getByName("runtimeClasspath")
        val stripper = RuntimeDependencyStripper()
        val rules = listOf(BanRule.parse("junit:junit"))
        runtime.incoming.beforeResolve {
            stripper.prepare(project.path, runtime, rules)
        }
        val task = project.tasks.register("dependenciesDebugCheck", DependenciesCheckTask::class.java).get()
        task.variantName.set("debug")
        task.checkEnabled.set(true)
        task.ruleOperations.set(listOf("+junit:junit"))
        task.compileConfiguration = project.configurations.getByName("compileClasspath")
        task.runtimeConfiguration = runtime
        task.stripper = stripper
        task.check()

        val selected = runtime.incoming.resolutionResult.allComponents.mapNotNull { component ->
            (component.id as? ModuleComponentIdentifier)?.let { "${it.group}:${it.module}" }
        }
        assertFalse(selected.contains("junit:junit"))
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
