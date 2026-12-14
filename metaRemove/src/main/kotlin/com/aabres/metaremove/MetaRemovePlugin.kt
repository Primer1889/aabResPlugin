package com.aabres.metaremove

import com.android.build.api.artifact.ScopedArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.DynamicFeatureAndroidComponentsExtension
import com.android.build.api.variant.ScopedArtifacts
import com.android.build.api.variant.Variant
import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * 在 dex 之前去掉命中包名前缀的类上的 Kotlin `@DebugMetadata`。
 *
 * 这个注解会留下原始类名、源文件名、方法名和行号。AGP 8 用 [ScopedArtifact.CLASSES]
 * 拿到工程和依赖的 class，d8/R8 之前改写。
 */
class MetaRemovePlugin : Plugin<Project> {

    override fun apply(project: Project) {
        val extension = project.extensions
            .create("metaRemove", MetaRemoveExtension::class.java)
            .apply {
                enable.convention(true)
                packagePrefixes.convention(emptySet())
            }
        project.logger.lifecycle("[metaRemove] apply ${project.path}")

        project.pluginManager.withPlugin("com.android.application") {
            val androidComponents = project.extensions
                .findByType(ApplicationAndroidComponentsExtension::class.java)
                ?: return@withPlugin
            androidComponents.onVariants { variant ->
                register(project, extension, variant)
            }
        }
        project.pluginManager.withPlugin("com.android.dynamic-feature") {
            val androidComponents = project.extensions
                .findByType(DynamicFeatureAndroidComponentsExtension::class.java)
                ?: return@withPlugin
            androidComponents.onVariants { variant ->
                register(project, extension, variant)
            }
        }

        project.afterEvaluate {
            val enabled = extension.enable.getOrElse(true)
            val prefixes = extension.packagePrefixes.getOrElse(emptySet())
                .map { it.trim().trimEnd('.') }
                .filter { it.isNotEmpty() }
            project.logger.lifecycle(
                "[metaRemove] 配置 enable=$enabled, packagePrefixes=$prefixes"
            )
            val hooked = ANDROID_PLUGIN_IDS.any { project.plugins.hasPlugin(it) }
            if (!hooked) {
                project.logger.warn(
                    "[metaRemove] 未检测到 com.android.application 或 com.android.dynamic-feature，插件不生效：${project.path}"
                )
            }
        }
    }

    private fun register(project: Project, extension: MetaRemoveExtension, variant: Variant) {
        val variantName = variant.name
        val capitalized = variantName.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecaseChar() else ch
        }
        val task = project.tasks.register(
            "metaRemove${capitalized}Classes",
            MetaRemoveClassesTask::class.java
        ) { classesTask ->
            classesTask.group = TASK_GROUP
            classesTask.description = "移除 $variantName 里命中包名前缀的类上的 DebugMetadata 注解"
            classesTask.removeEnabled.set(extension.enable)
            classesTask.packagePrefixes.set(extension.packagePrefixes)
            classesTask.variantName.set(variantName)
            classesTask.reportFile.set(
                project.layout.buildDirectory.file(
                    "outputs/apk/archives/metaRemove-$variantName.txt"
                )
            )
        }
        variant.artifacts.forScope(ScopedArtifacts.Scope.ALL)
            .use(task)
            .toTransform(
                ScopedArtifact.CLASSES,
                MetaRemoveClassesTask::jars,
                MetaRemoveClassesTask::dirs,
                MetaRemoveClassesTask::output
            )
        project.logger.lifecycle("[metaRemove] 变体 $variantName -> ${task.name}")
    }

    private companion object {
        const val TASK_GROUP = "metaRemove"
        val ANDROID_PLUGIN_IDS = listOf(
            "com.android.application",
            "com.android.dynamic-feature"
        )
    }
}
