package com.aabres.rremove

import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.gradle.AppExtension
import com.aabres.rremove.internal.SigningCredentials
import org.gradle.api.Plugin
import org.gradle.api.Project
import java.io.File

/**
 * 在 APK / AAB 打包结束时扫描全部 R 类，删除命中规则且没有被引用的字段。
 */
class RRemovePlugin : Plugin<Project> {

    override fun apply(project: Project) {
        val extension = project.extensions
            .create("rremove", RRemoveExtension::class.java)
            .apply {
                enable.convention(true)
                removeList.convention(emptySet())
            }

        project.pluginManager.withPlugin("com.android.application") {
            val androidComponents = project.extensions
                .findByType(ApplicationAndroidComponentsExtension::class.java)
                ?: return@withPlugin
            androidComponents.onVariants { variant ->
                val variantName = variant.name
                val buildType = variant.buildType ?: variantName
                registerApk(project, extension, variant, variantName, buildType)
                registerBundle(project, extension, variant, variantName, buildType)
            }
        }

        project.afterEvaluate {
            if (!project.plugins.hasPlugin("com.android.application")) {
                project.logger.warn(
                    "[rremove] 未检测到 com.android.application，插件不生效：${project.path}"
                )
            }
        }
    }

    private fun registerApk(
        project: Project,
        extension: RRemoveExtension,
        variant: com.android.build.api.variant.ApplicationVariant,
        variantName: String,
        buildType: String
    ) {
        val capitalized = capitalize(variantName)
        val task = project.tasks.register(
            "rremove${capitalized}Apk",
            RRemoveApkTask::class.java
        ) { apkTask ->
            apkTask.group = TASK_GROUP
            apkTask.description = "删除 $variantName APK 中命中规则且未被引用的 R 字段"
            apkTask.removeEnabled.set(extension.enable)
            apkTask.removeList.set(extension.removeList)
            apkTask.variantName.set(variantName)
            apkTask.reportFile.set(
                project.layout.buildDirectory.file("outputs/apk/archives/rremove-$variantName-apk.txt")
            )
            wireSigning(project, apkTask, buildType)
        }
        val request = variant.artifacts
            .use(task)
            .wiredWithDirectories(
                RRemoveApkTask::inputApkDir,
                RRemoveApkTask::outputApkDir
            )
            .toTransformMany(SingleArtifact.APK)
        task.configure { apkTask ->
            apkTask.transformationRequest.set(request)
        }
    }

    private fun registerBundle(
        project: Project,
        extension: RRemoveExtension,
        variant: com.android.build.api.variant.ApplicationVariant,
        variantName: String,
        buildType: String
    ) {
        val capitalized = capitalize(variantName)
        val task = project.tasks.register(
            "rremove${capitalized}Bundle",
            RRemoveBundleTask::class.java
        ) { bundleTask ->
            bundleTask.group = TASK_GROUP
            bundleTask.description = "删除 $variantName AAB 中命中规则且未被引用的 R 字段"
            bundleTask.removeEnabled.set(extension.enable)
            bundleTask.removeList.set(extension.removeList)
            bundleTask.variantName.set(variantName)
            bundleTask.reportFile.set(
                project.layout.buildDirectory.file("outputs/apk/archives/rremove-$variantName-bundle.txt")
            )
            wireSigning(project, bundleTask, buildType)
        }
        variant.artifacts
            .use(task)
            .wiredWithFiles(
                RRemoveBundleTask::inputBundle,
                RRemoveBundleTask::outputBundle
            )
            .toTransform(SingleArtifact.BUNDLE)
    }

    private fun wireSigning(project: Project, task: RRemoveApkTask, buildTypeName: String) {
        val signing = readSigning(project, buildTypeName) ?: return
        task.signingStoreFile.set(signing.storeFile)
        signing.storePassword?.let { task.signingStorePassword.set(it) }
        signing.keyAlias?.let { task.signingKeyAlias.set(it) }
        signing.keyPassword?.let { task.signingKeyPassword.set(it) }
        signing.storeType?.let { task.signingStoreType.set(it) }
        task.signingV1Enabled.set(signing.enableV1)
        task.signingV2Enabled.set(signing.enableV2)
        task.signingV3Enabled.set(signing.enableV3)
    }

    private fun wireSigning(project: Project, task: RRemoveBundleTask, buildTypeName: String) {
        val signing = readSigning(project, buildTypeName) ?: return
        task.signingStoreFile.set(signing.storeFile)
        signing.storePassword?.let { task.signingStorePassword.set(it) }
        signing.keyAlias?.let { task.signingKeyAlias.set(it) }
        signing.keyPassword?.let { task.signingKeyPassword.set(it) }
        signing.storeType?.let { task.signingStoreType.set(it) }
        task.signingV1Enabled.set(signing.enableV1)
        task.signingV2Enabled.set(signing.enableV2)
        task.signingV3Enabled.set(signing.enableV3)
    }

    companion object {
        private const val TASK_GROUP = "rremove"

        private fun capitalize(name: String): String {
            return name.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecaseChar() else ch
            }
        }
    }
}

private data class BuildTypeSigning(
    val storeFile: File,
    val storePassword: String?,
    val keyAlias: String?,
    val keyPassword: String?,
    val storeType: String?,
    val enableV1: Boolean,
    val enableV2: Boolean,
    val enableV3: Boolean
)

private fun readSigning(project: Project, buildTypeName: String): BuildTypeSigning? {
    val appExt = project.extensions.findByType(AppExtension::class.java) ?: return null
    val signing = appExt.buildTypes.findByName(buildTypeName)?.signingConfig ?: return null
    val storeFile = signing.storeFile ?: return null
    return BuildTypeSigning(
        storeFile = storeFile,
        storePassword = signing.storePassword,
        keyAlias = signing.keyAlias,
        keyPassword = signing.keyPassword ?: signing.storePassword,
        storeType = signing.storeType,
        enableV1 = signing.enableV1Signing ?: true,
        enableV2 = signing.enableV2Signing ?: true,
        enableV3 = signing.enableV3Signing ?: true
    )
}

internal fun resolveCredentials(
    storeFile: File?,
    storePassword: String?,
    keyAlias: String?,
    keyPassword: String?,
    storeType: String?,
    v1: Boolean,
    v2: Boolean,
    v3: Boolean
): SigningCredentials? {
    if (storeFile == null || storePassword == null || keyAlias == null || !storeFile.isFile) return null
    return SigningCredentials(
        storeFile = storeFile,
        storePassword = storePassword,
        keyAlias = keyAlias,
        keyPassword = keyPassword ?: storePassword,
        storeType = storeType,
        enableV1 = v1,
        enableV2 = v2,
        enableV3 = v3
    )
}
