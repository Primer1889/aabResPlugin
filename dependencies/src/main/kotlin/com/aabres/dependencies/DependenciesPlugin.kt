package com.aabres.dependencies

import com.aabres.dependencies.internal.BanRule
import com.aabres.dependencies.internal.RuleSet
import com.aabres.dependencies.internal.RuntimeDependencyStripper
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.DynamicFeatureAndroidComponentsExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import com.android.build.api.variant.TestAndroidComponentsExtension
import com.android.build.api.variant.Variant
import org.gradle.api.Plugin
import org.gradle.api.Project
import java.io.File

/**
 * 扫描 Android 变体的依赖树。
 * 运行时依赖里出现拦截列表中的库或版本时，把它从打包依赖中移除，构建继续。
 */
class DependenciesPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        val extension = project.extensions.create(
            "dependencyBan",
            DependenciesExtension::class.java
        )
        extension.enable.convention(true)
        extension.logResolved.convention(false)
        extension.ruleOperations.convention(emptyList())
        extension.attachFileResolver { project.file(it) }
        val stripper = RuntimeDependencyStripper()
        project.logger.lifecycle("[dependencies] apply ${project.path}")

        project.pluginManager.withPlugin("com.android.application") {
            project.extensions.getByType(ApplicationAndroidComponentsExtension::class.java)
                .onVariants { variant -> registerVariant(project, extension, stripper, variant) }
        }
        project.pluginManager.withPlugin("com.android.library") {
            project.extensions.getByType(LibraryAndroidComponentsExtension::class.java)
                .onVariants { variant -> registerVariant(project, extension, stripper, variant) }
        }
        project.pluginManager.withPlugin("com.android.dynamic-feature") {
            project.extensions.getByType(DynamicFeatureAndroidComponentsExtension::class.java)
                .onVariants { variant -> registerVariant(project, extension, stripper, variant) }
        }
        project.pluginManager.withPlugin("com.android.test") {
            project.extensions.getByType(TestAndroidComponentsExtension::class.java)
                .onVariants { variant -> registerVariant(project, extension, stripper, variant) }
        }

        project.afterEvaluate {
            logConfiguration(project, extension)
            val androidPluginApplied = ANDROID_PLUGIN_IDS.any { project.plugins.hasPlugin(it) }
            if (!androidPluginApplied) {
                project.logger.warn(
                    "[dependencies] 未检测到 Android 插件，依赖拦截不生效：${project.path}"
                )
            }
        }
    }

    private fun logConfiguration(project: Project, extension: DependenciesExtension) {
        val enabled = extension.enable.getOrElse(true)
        val logResolved = extension.logResolved.getOrElse(false)
        project.logger.lifecycle("[dependencies] 配置 enable=$enabled logResolved=$logResolved")
        val notations = try {
            configuredRules(extension)
        } catch (failure: IllegalArgumentException) {
            project.logger.lifecycle("[dependencies] 拦截规则无法读取: ${failure.message}")
            return
        }
        project.logger.lifecycle("[dependencies] 拦截 ${notations.size} 条")
        notations.forEach { notation ->
            project.logger.lifecycle("[dependencies]   $notation")
        }
    }

    private fun configuredRules(extension: DependenciesExtension): List<String> {
        val filesByPath = extension.ruleFiles.files.associateBy { it.absolutePath }
        return RuleSet.resolve(extension.ruleOperations.get()) { path ->
            val file = filesByPath[path] ?: File(path)
            if (!file.isFile) {
                throw IllegalArgumentException("拦截列表不存在：$path")
            }
            file.readLines(Charsets.UTF_8)
        }.toRules().map { it.notation }
    }

    private fun registerVariant(
        project: Project,
        extension: DependenciesExtension,
        stripper: RuntimeDependencyStripper,
        variant: Variant,
    ) {
        val variantName = variant.name
        val capitalized = variantName.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecaseChar() else ch
        }
        val runtime = variant.runtimeConfiguration
        runtime.incoming.beforeResolve {
            stripRuntime(project, extension, stripper, runtime)
        }
        val task = project.tasks.register(
            "dependencies${capitalized}Check",
            DependenciesCheckTask::class.java,
        ) { check ->
            check.group = TASK_GROUP
            check.description = "扫描 $variantName 的依赖树，把拦截列表中的库从打包依赖里移除"
            check.variantName.set(variantName)
            check.checkEnabled.set(extension.enable)
            check.logResolved.set(extension.logResolved)
            check.ruleOperations.set(extension.ruleOperations)
            check.ruleFiles.setFrom(extension.ruleFiles)
            check.compileConfiguration = variant.compileConfiguration
            check.runtimeConfiguration = runtime
            check.stripper = stripper
        }
        variant.lifecycleTasks.registerPreBuild(task)
        project.logger.lifecycle("[dependencies] 变体 $variantName -> ${task.name}")
    }

    private fun stripRuntime(
        project: Project,
        extension: DependenciesExtension,
        stripper: RuntimeDependencyStripper,
        runtime: org.gradle.api.artifacts.Configuration,
    ) {
        if (!extension.enable.getOrElse(true)) return
        val rules = try {
            configuredRules(extension).map(BanRule::parse)
        } catch (failure: IllegalArgumentException) {
            project.logger.lifecycle("[dependencies] 拦截规则无法读取: ${failure.message}")
            return
        }
        if (rules.isEmpty()) return
        stripper.prepare(project.path, runtime, rules)
    }

    private companion object {
        const val TASK_GROUP = "dependencies"
        val ANDROID_PLUGIN_IDS = listOf(
            "com.android.application",
            "com.android.library",
            "com.android.dynamic-feature",
            "com.android.test",
        )
    }
}
