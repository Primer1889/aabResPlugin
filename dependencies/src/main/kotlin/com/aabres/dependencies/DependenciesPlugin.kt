package com.aabres.dependencies

import com.aabres.dependencies.internal.DependencyGraph
import com.aabres.dependencies.internal.ResolutionNode
import com.aabres.dependencies.internal.RuleSet
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.DynamicFeatureAndroidComponentsExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import com.android.build.api.variant.TestAndroidComponentsExtension
import com.android.build.api.variant.Variant
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.provider.Provider
import java.io.File

/**
 * 在 Android 变体构建前扫描编译和运行时依赖树。
 * 解析结果里出现拦截列表中的库或版本时，构建失败。
 */
class DependenciesPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        val extension = project.extensions.create(
            "dependencyBan",
            DependenciesExtension::class.java
        )
        extension.enable.convention(true)
        extension.ruleOperations.convention(emptyList())
        extension.attachFileResolver { project.file(it) }
        project.logger.lifecycle("[dependencies] apply ${project.path}")

        project.pluginManager.withPlugin("com.android.application") {
            project.extensions.getByType(ApplicationAndroidComponentsExtension::class.java)
                .onVariants { variant -> registerVariant(project, extension, variant) }
        }
        project.pluginManager.withPlugin("com.android.library") {
            project.extensions.getByType(LibraryAndroidComponentsExtension::class.java)
                .onVariants { variant -> registerVariant(project, extension, variant) }
        }
        project.pluginManager.withPlugin("com.android.dynamic-feature") {
            project.extensions.getByType(DynamicFeatureAndroidComponentsExtension::class.java)
                .onVariants { variant -> registerVariant(project, extension, variant) }
        }
        project.pluginManager.withPlugin("com.android.test") {
            project.extensions.getByType(TestAndroidComponentsExtension::class.java)
                .onVariants { variant -> registerVariant(project, extension, variant) }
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
        project.logger.lifecycle("[dependencies] 配置 enable=$enabled")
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
        variant: Variant,
    ) {
        val variantName = variant.name
        val capitalized = variantName.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecaseChar() else ch
        }
        val task = project.tasks.register(
            "dependencies${capitalized}Check",
            DependenciesCheckTask::class.java,
        ) { check ->
            check.group = TASK_GROUP
            check.description = "扫描 $variantName 的编译和运行时依赖树，拦截配置列表里的库和版本"
            check.variantName.set(variantName)
            check.checkEnabled.set(extension.enable)
            check.ruleOperations.set(extension.ruleOperations)
            check.ruleFiles.setFrom(extension.ruleFiles)
            check.compileCoordinates.set(
                moduleCoordinates(project, extension, variant.compileConfiguration)
            )
            check.runtimeCoordinates.set(
                moduleCoordinates(project, extension, variant.runtimeConfiguration)
            )
        }
        variant.lifecycleTasks.registerPreBuild(task)
        project.logger.lifecycle("[dependencies] 变体 $variantName -> ${task.name}")
    }

    private fun moduleCoordinates(
        project: Project,
        extension: DependenciesExtension,
        configuration: Configuration,
    ): Provider<List<String>> {
        val resolved = configuration.incoming.resolutionResult.rootComponent.map { root ->
            DependencyGraph.flatten(ResolutionNode(root)).map { it.encode() }
        }
        return extension.enable.flatMap { enabled ->
            if (!enabled) {
                project.provider { emptyList<String>() }
            } else {
                extension.ruleOperations.flatMap { operations ->
                    if (operations.isEmpty()) {
                        project.provider { emptyList<String>() }
                    } else {
                        resolved
                    }
                }
            }
        }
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
