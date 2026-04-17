package com.aabres.resguard

import com.aabres.resguard.internal.ResObfuscator
import com.android.build.api.artifact.ArtifactTransformationRequest
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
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
 * 对变体产出的 APK 目录进行资源混淆。
 *
 * 对应 AGP 的 [com.android.build.api.artifact.SingleArtifact.APK]，该产物虽为单一路径类型
 * 但在 AGP 内部被标记为 ContainsMany（可能同时产出 universal / ABI 拆分 / density 拆分等多份
 * APK），因此必须通过 [ArtifactTransformationRequest.submit] 对每一份 APK 单独变换。
 */
@CacheableTask
abstract class ResGuardApkTask : DefaultTask() {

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
    abstract val variantName: Property<String>

    @get:OutputFile
    abstract val mappingFile: RegularFileProperty

    @get:Internal
    abstract val transformationRequest: Property<ArtifactTransformationRequest<ResGuardApkTask>>

    @TaskAction
    fun transform() {
        val outDir: File = outputApkDir.get().asFile.apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val mappingOut: File = mappingFile.get().asFile.also { it.parentFile?.mkdirs() }

        val isEnabled = guardEnabled.getOrElse(true)
        val verboseLog = verbose.getOrElse(false)
        val whitelist = whiteList.getOrElse(emptySet()).toList()

        logger.lifecycle(
            "[ResGuard] APK 任务: variant=${variantName.get()}, enable=$isEnabled, " +
                "whitelist=${whitelist.size} 条"
        )
        if (isEnabled) {
            logger.warn(
                "[ResGuard] 提示：APK 模式仅改写 ZIP 内的 res 文件路径，尚未同步更新 resources.arsc 中的 " +
                    "字符串池引用。若最终产物以 APK 直装为主，推荐走 bundle 流程（AAB 已自动同步 resources.pb）。"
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
                input = input,
                output = output,
                mappingSink = mappingText,
                logger = logger
            )
            mappingText.appendLine()
            output
        }

        mappingOut.writeText(mappingText.toString(), Charsets.UTF_8)
        logger.lifecycle("[ResGuard] APK 映射文件已输出: ${mappingOut.absolutePath}")
    }
}
