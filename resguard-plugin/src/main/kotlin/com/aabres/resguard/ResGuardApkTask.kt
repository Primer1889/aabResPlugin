package com.aabres.resguard

import com.aabres.resguard.internal.ApkResigner
import com.aabres.resguard.internal.ApkResourceTableRewriter
import com.aabres.resguard.internal.ResObfuscator
import com.android.build.api.artifact.ArtifactTransformationRequest
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * 对变体产出的 APK 目录进行资源混淆，并用 apksig 重新签名。
 *
 * 对应 AGP 的 [com.android.build.api.artifact.SingleArtifact.APK]，该产物虽为单一路径类型
 * 但在 AGP 内部被标记为 ContainsMany（可能同时产出 universal / ABI 拆分 / density 拆分等多份
 * APK），因此必须通过 [ArtifactTransformationRequest.submit] 对每一份 APK 单独变换。
 *
 * SingleArtifact.APK 是 AGP 打包流水线的**终点**，交给我们时已经签过名，重写 ZIP 条目后必须重签。
 */
abstract class ResGuardApkTask : DefaultTask() {

    init {
        // 映射故意不可复现。CacheableTask 会在输入相同时还原上一次的 APK 和映射。
        doNotTrackState("资源路径映射每次执行重新随机")
    }

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val inputApkDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputApkDir: DirectoryProperty

    @get:Input
    abstract val guardEnabled: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val verbose: Property<Boolean>

    @get:Input
    abstract val whiteList: SetProperty<String>

    @get:Input
    abstract val idObfuscateList: SetProperty<String>

    @get:Input
    abstract val arscRemoveList: SetProperty<String>

    @get:Input
    abstract val variantName: Property<String>

    @get:OutputFile
    abstract val mappingFile: RegularFileProperty

    @get:Internal
    abstract val transformationRequest: Property<ArtifactTransformationRequest<ResGuardApkTask>>

    // ---- 签名配置（可选）：当变体有签名配置时由插件端自动注入 ----

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val signingStoreFile: RegularFileProperty

    @get:Input
    @get:Optional
    abstract val signingStorePassword: Property<String>

    @get:Input
    @get:Optional
    abstract val signingKeyAlias: Property<String>

    @get:Input
    @get:Optional
    abstract val signingKeyPassword: Property<String>

    @get:Input
    @get:Optional
    abstract val signingStoreType: Property<String>

    @get:Input
    @get:Optional
    abstract val signingV1Enabled: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val signingV2Enabled: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val signingV3Enabled: Property<Boolean>

    @TaskAction
    fun transform() {
        val outDir: File = outputApkDir.get().asFile.apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val mappingOut: File = mappingFile.get().asFile.also {
            it.parentFile?.mkdirs()
            if (it.exists()) it.delete()
        }

        val isEnabled = guardEnabled.getOrElse(true)
        val verboseLog = verbose.getOrElse(false)
        val whitelist = whiteList.getOrElse(emptySet()).toList()
        val idPatterns = idObfuscateList.getOrElse(emptySet()).toList()
        val removePatterns = arscRemoveList.getOrElse(emptySet()).toList()

        logger.lifecycle(
            "[ResGuard] APK 任务: variant=${variantName.get()}, enable=$isEnabled, " +
                "whitelist=${whitelist.size} 条, idObfuscate=${idPatterns.size} 条, " +
                "arscRemove=${removePatterns.size} 条"
        )

        val credentials = resolveCredentials()
        if (isEnabled && credentials == null) {
            logger.warn(
                "[ResGuard] 未找到 ${variantName.get()} 变体的签名配置，混淆后的 APK 将无法直接安装；" +
                    "请在 android.signingConfigs 中配置签名，或在生成的 APK 上手动执行 apksigner。"
            )
        }

        val mappingText = StringBuilder()
        mappingText.appendLine("# ResGuard mapping - mode=APK, variant=${variantName.get()}, enabled=$isEnabled")
        mappingText.appendLine("# generated at ${System.currentTimeMillis()}")
        mappingText.appendLine()

        transformationRequest.get().submit(this) { builtArtifact ->
            val input = File(builtArtifact.outputFile)
            val output = File(outDir, input.name).apply { parentFile?.mkdirs() }

            ResObfuscator.processZip(
                mode = ResObfuscator.Mode.APK,
                enabled = isEnabled,
                verbose = verboseLog,
                whiteList = whitelist,
                idObfuscateList = idPatterns,
                arscRemoveList = removePatterns,
                input = input,
                output = output,
                mappingSink = mappingText,
                logger = logger,
                hook = ApkResourceTableRewriter
            )

            if (isEnabled && credentials != null) {
                ApkResigner.resignInPlace(output, credentials, logger)
            }

            mappingText.appendLine()
            output
        }

        mappingOut.writeText(mappingText.toString(), Charsets.UTF_8)
        logger.lifecycle("[ResGuard] APK 映射文件已输出: ${mappingOut.absolutePath}")
    }

    private fun resolveCredentials(): ApkResigner.SigningCredentials? {
        val storeFile = signingStoreFile.orNull?.asFile ?: return null
        val storePassword = signingStorePassword.orNull ?: return null
        val keyAlias = signingKeyAlias.orNull ?: return null
        val keyPassword = signingKeyPassword.orNull ?: storePassword
        if (!storeFile.exists()) return null
        return ApkResigner.SigningCredentials(
            storeFile = storeFile,
            storePassword = storePassword,
            keyAlias = keyAlias,
            keyPassword = keyPassword,
            storeType = signingStoreType.orNull,
            enableV1 = signingV1Enabled.getOrElse(true),
            enableV2 = signingV2Enabled.getOrElse(true),
            enableV3 = signingV3Enabled.getOrElse(true)
        )
    }
}
