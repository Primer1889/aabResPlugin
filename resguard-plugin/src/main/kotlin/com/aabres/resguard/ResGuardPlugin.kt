package com.aabres.resguard

import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.AndroidComponentsExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Android 资源混淆打包插件入口。
 *
 * - 兼容 AGP 7.x 和 AGP 8.x：基于稳定的 [AndroidComponentsExtension.onVariants]
 *   与 [SingleArtifact] 变体 API。
 * - 支持对 APK（[SingleArtifact.APK]）与 AAB（[SingleArtifact.BUNDLE]）产物做资源混淆。
 * - 通过 DSL [ResGuardExtension] 提供 `enable`、`whiteList`、`verbose` 三个配置项。
 *
 * 详细使用说明参见项目根目录下的 README.md。
 */
class ResGuardPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        val extension = project.extensions
            .create("resGuard", ResGuardExtension::class.java)
            .apply {
                enable.convention(true)
                verbose.convention(false)
                whiteList.convention(DEFAULT_WHITE_LIST)
            }

        // 仅对 Android Application 模块生效
        val androidComponents = project.extensions
            .findByType(ApplicationAndroidComponentsExtension::class.java)
            ?: run {
                project.logger.warn(
                    "[ResGuard] 未检测到 com.android.application，ResGuardPlugin 不生效：${project.path}"
                )
                return
            }

        // 兼容 AGP 7+/8+：onVariants 自 AGP 7.0 起为稳定 API
        androidComponents.onVariants { variant ->
            val variantName = variant.name
            val capitalized = variantName.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecaseChar() else ch
            }

            // ---- APK 产物混淆 ----
            val apkTask = project.tasks.register(
                "resGuard${capitalized}Apk",
                ResGuardApkTask::class.java
            ) { task ->
                task.group = TASK_GROUP
                task.description = "对 $variantName 变体的 APK 资源进行混淆"
                task.guardEnabled.set(extension.enable)
                task.verbose.set(extension.verbose)
                task.whiteList.set(extension.whiteList)
                task.variantName.set(variantName)
                task.mappingFile.set(
                    project.layout.buildDirectory.file(
                        "outputs/resguard/$variantName/apk-mapping.txt"
                    )
                )
            }
            // SingleArtifact.APK 属于 ContainsMany（目录中可能含多份 APK），
            // 必须通过 toTransformMany + ArtifactTransformationRequest.submit 对每份 APK 逐个处理
            val apkTransformRequest = variant.artifacts
                .use(apkTask)
                .wiredWithDirectories(
                    ResGuardApkTask::inputApkDir,
                    ResGuardApkTask::outputApkDir
                )
                .toTransformMany(SingleArtifact.APK)

            apkTask.configure { task ->
                task.transformationRequest.set(apkTransformRequest)
            }

            // ---- AAB 产物混淆 ----
            val bundleTask = project.tasks.register(
                "resGuard${capitalized}Bundle",
                ResGuardBundleTask::class.java
            ) { task ->
                task.group = TASK_GROUP
                task.description = "对 $variantName 变体的 AAB 资源进行混淆"
                task.guardEnabled.set(extension.enable)
                task.verbose.set(extension.verbose)
                task.whiteList.set(extension.whiteList)
                task.variantName.set(variantName)
                task.mappingFile.set(
                    project.layout.buildDirectory.file(
                        "outputs/resguard/$variantName/bundle-mapping.txt"
                    )
                )
            }
            variant.artifacts
                .use(bundleTask)
                .wiredWithFiles(
                    ResGuardBundleTask::inputBundle,
                    ResGuardBundleTask::outputBundle
                )
                .toTransform(SingleArtifact.BUNDLE)
        }
    }

    companion object {
        private const val TASK_GROUP = "resGuard"

        /** 默认白名单，防止破坏基础启动资源。 */
        private val DEFAULT_WHITE_LIST: Set<String> = linkedSetOf(
            "AndroidManifest.xml",
            "resources.arsc",
            "resources.pb",
            "classes*.dex",
            "META-INF/**",
            "kotlin/**",
            "kotlin-tooling-metadata.json",
            "assets/**",
            "lib/**",
            "res/mipmap*/ic_launcher*",
            "res/drawable*/ic_launcher*",
            // AAB base 路径
            "base/manifest/**",
            "base/dex/**",
            "base/root/**",
            "base/assets/**",
            "base/lib/**",
            "base/res/mipmap*/ic_launcher*",
            "base/res/drawable*/ic_launcher*",
            "BUNDLE-METADATA/**",
            "META-INF/BNDLTOOL.**"
        )
    }
}
