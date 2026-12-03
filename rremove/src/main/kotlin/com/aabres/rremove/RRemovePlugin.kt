package com.aabres.rremove

import com.android.build.api.artifact.ScopedArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.ScopedArtifacts
import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * AGP 8 上的 R 类瘦身。
 *
 * 旧的 Transform API 在 AGP 8 已删除。这里用 [ScopedArtifact.CLASSES] 在 dex 之前
 * 拿到工程和依赖的 class，把配置名单里的 R 字段内联后删掉。
 */
class RRemovePlugin : Plugin<Project> {

    override fun apply(project: Project) {
        val extension = project.extensions
            .create("rremove", RRemoveExtension::class.java)
            .apply {
                enable.convention(true)
                removeList.convention(emptySet())
            }
        project.logger.lifecycle("[rremove] apply ${project.path}")

        project.pluginManager.withPlugin("com.android.application") {
            val androidComponents = project.extensions
                .findByType(ApplicationAndroidComponentsExtension::class.java)
                ?: return@withPlugin
            androidComponents.onVariants { variant ->
                val variantName = variant.name
                val capitalized = variantName.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecaseChar() else ch
                }
                val task = project.tasks.register(
                    "rremove${capitalized}Classes",
                    RRemoveClassesTask::class.java
                ) { classesTask ->
                    classesTask.group = TASK_GROUP
                    classesTask.description = "瘦身 $variantName 的 R 类，删除名单内没有外部引用的字段"
                    classesTask.removeEnabled.set(extension.enable)
                    classesTask.removeList.set(extension.removeList)
                    classesTask.variantName.set(variantName)
                    classesTask.reportFile.set(
                        project.layout.buildDirectory.file(
                            "outputs/apk/archives/rremove-$variantName.txt"
                        )
                    )
                }
                variant.artifacts.forScope(ScopedArtifacts.Scope.ALL)
                    .use(task)
                    .toTransform(
                        ScopedArtifact.CLASSES,
                        RRemoveClassesTask::jars,
                        RRemoveClassesTask::dirs,
                        RRemoveClassesTask::output
                    )
                project.logger.lifecycle("[rremove] 变体 $variantName -> ${task.name}")
            }
        }

        project.afterEvaluate {
            val enabled = extension.enable.getOrElse(true)
            val rules = extension.removeList.getOrElse(emptySet()).toList()
            project.logger.lifecycle(
                "[rremove] 配置 enable=$enabled, removeList=$rules"
            )
            if (!project.plugins.hasPlugin("com.android.application")) {
                project.logger.warn(
                    "[rremove] 未检测到 com.android.application，插件不生效：${project.path}"
                )
            }
        }
    }

    private companion object {
        const val TASK_GROUP = "rremove"
    }
}
