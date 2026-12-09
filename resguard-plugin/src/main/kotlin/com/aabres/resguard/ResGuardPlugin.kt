package com.aabres.resguard

import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.AndroidComponentsExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.gradle.AppExtension
import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Android 资源混淆打包插件入口。
 *
 * - 兼容 AGP 7.x 和 AGP 8.x：基于稳定的 [AndroidComponentsExtension.onVariants]
 *   与 [SingleArtifact] 变体 API。
 * - 支持对 APK（[SingleArtifact.APK]）与 AAB（[SingleArtifact.BUNDLE]）产物做资源混淆。
 * - 通过 DSL [ResGuardExtension] 提供 `enable`、`whiteList`、`idObfuscateList`、`verbose`。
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
                idObfuscateList.convention(emptySet())
            }

        // DSL 配置块在 apply 之后才会写入，afterEvaluate 时再输出最终配置。
        project.afterEvaluate {
            logPluginConfig(project, extension)
        }

        // 仅当启动任务名以本插件任务前缀 resGuard 开头时才注册混淆任务，
        // 避免 assemble/bundle/aabresguard 等其它打包链路误接入产物变换。
        val taskNames = project.gradle.startParameter.taskNames.toMutableList()
        if (!shouldEnableResGuardTasks(taskNames)) {
            project.logger.lifecycle(
                "[ResGuard] 启动任务未匹配前缀 \"$TASK_NAME_PREFIX\"，跳过资源混淆任务注册。" +
                    " taskNames=$taskNames"
            )
            return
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
                task.idObfuscateList.set(extension.idObfuscateList)
                task.variantName.set(variantName)
                task.mappingFile.set(
                    project.layout.buildDirectory.file(
                        "outputs/resguard/$variantName/apk-mapping.txt"
                    )
                )
                wireSigningConfig(project, task, variant.buildType ?: variantName)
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
                task.idObfuscateList.set(extension.idObfuscateList)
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


            // 旧版本任务名是 resGuardBundleRelease，变体名在末尾。只做别名，避免再次接入 BUNDLE 变换。
            val legacyBundleTaskName = "resGuardBundle$capitalized"
            if (legacyBundleTaskName != bundleTask.name) {
                project.tasks.register(legacyBundleTaskName) { task ->
                    task.group = TASK_GROUP
                    task.description = "兼容旧任务名，等价于 ${bundleTask.name}"
                    task.dependsOn(bundleTask)
                }
            }
        }
    }

    private fun logPluginConfig(project: Project, extension: ResGuardExtension) {
        val enabled = extension.enable.getOrElse(true)
        val verbose = extension.verbose.getOrElse(false)
        val whiteList = extension.whiteList.getOrElse(emptySet()).toList()
        val idObfuscateList = extension.idObfuscateList.getOrElse(emptySet()).toList()
        project.logger.lifecycle(
            "[ResGuard] 配置 project=${project.path}, enable=$enabled, verbose=$verbose, " +
                "whiteList=$whiteList, idObfuscateList=$idObfuscateList"
        )
    }

    /**
     * 从 AGP 的 DSL 中提取指定 buildType 的签名配置并注入到 APK 任务。
     *
     * 使用 [AppExtension]（AGP 3.x 起的稳定接口）以兼容 AGP 7/8；debug 构建下 AGP 会自动把
     * 签名指向 `~/.android/debug.keystore`，无需用户额外配置。
     */
    private fun wireSigningConfig(project: Project, task: ResGuardApkTask, buildTypeName: String) {
        val appExt = project.extensions.findByType(AppExtension::class.java) ?: return
        val signing = appExt.buildTypes.findByName(buildTypeName)?.signingConfig ?: return
        val storeFile = signing.storeFile ?: return
        task.signingStoreFile.set(storeFile)
        signing.storePassword?.let { task.signingStorePassword.set(it) }
        signing.keyAlias?.let { task.signingKeyAlias.set(it) }
        (signing.keyPassword ?: signing.storePassword)?.let { task.signingKeyPassword.set(it) }
        signing.storeType?.let { task.signingStoreType.set(it) }
        task.signingV1Enabled.set(signing.enableV1Signing ?: true)
        task.signingV2Enabled.set(signing.enableV2Signing ?: true)
        task.signingV3Enabled.set(signing.enableV3Signing ?: true)
    }

    companion object {
        private const val TASK_GROUP = "resGuard"
        private const val TASK_NAME_PREFIX = TASK_GROUP

        /**
         * 解析 Gradle 启动任务名，判断是否应注册本插件混淆任务。
         *
         * 支持带工程路径与不带路径的写法，例如：
         * - `:app:resGuardBundleCommonRelease`
         * - `resguardCommonRelease`
         *
         * 不以本插件前缀开头的任务（如 `aabresguardCommonRelease`）不启用。
         */
        internal fun shouldEnableResGuardTasks(taskNames: List<String>): Boolean {
            return taskNames.any { taskName ->
                leafTaskName(taskName).startsWith(TASK_NAME_PREFIX, ignoreCase = true)
            }
        }

        /** 去掉 `:project:` 路径，只保留叶子任务名。 */
        private fun leafTaskName(taskName: String): String {
            val trimmed = taskName.trim()
            if (trimmed.isEmpty()) return trimmed
            return trimmed.substringAfterLast(':')
        }

        /**
         * 默认白名单——仅限 res 目录（APK 为 `res/`，AAB 为 `base/res/`）。
         * 规则**统一写 `res/...`** 即可，AAB 路径会在 [com.aabres.resguard.internal.ResObfuscator] 中与 `base/res/...` 等价匹配。
         *
         * 插件在 [com.aabres.resguard.internal.ResObfuscator.processZip] 中对非 res 前缀的条目直接透传，
         * 所以 AndroidManifest.xml、resources.arsc / resources.pb、classes*.dex、assets、lib、META-INF、
         * kotlin 等都不会进入混淆流程，**不需要**写进白名单。
         *
         * 这里只保留 res 内真正需要保护的项：
         * - 启动图标：部分厂商 ROM 会按 `ic_launcher` 名称查找，改名风险高。
         */
        private val DEFAULT_WHITE_LIST: Set<String> = linkedSetOf(
            "res/mipmap*/ic_launcher*",
            "res/drawable*/ic_launcher*"
        )
    }
}
