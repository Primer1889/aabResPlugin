package com.aabres.rremove

import com.aabres.rremove.internal.ApkResigner
import com.aabres.rremove.internal.PackageProcessor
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

abstract class RRemoveApkTask : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val inputApkDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputApkDir: DirectoryProperty

    @get:Input
    abstract val removeEnabled: Property<Boolean>

    @get:Input
    abstract val removeList: SetProperty<String>

    @get:Input
    abstract val variantName: Property<String>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @get:Internal
    abstract val transformationRequest: Property<ArtifactTransformationRequest<RRemoveApkTask>>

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
        val outDir = outputApkDir.get().asFile.apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val enabled = removeEnabled.getOrElse(true)
        val patterns = removeList.getOrElse(emptySet()).toList()
        val credentials = resolveCredentials(
            storeFile = signingStoreFile.orNull?.asFile,
            storePassword = signingStorePassword.orNull,
            keyAlias = signingKeyAlias.orNull,
            keyPassword = signingKeyPassword.orNull,
            storeType = signingStoreType.orNull,
            v1 = signingV1Enabled.getOrElse(true),
            v2 = signingV2Enabled.getOrElse(true),
            v3 = signingV3Enabled.getOrElse(true)
        )
        logger.lifecycle(
            "[rremove] APK variant=${variantName.get()}, enable=$enabled, rules=${patterns.size}"
        )
        if (enabled && patterns.isNotEmpty() && credentials == null) {
            logger.warn("[rremove] 未找到 ${variantName.get()} 的签名配置。若删除了字段，产出的 APK 需要重新签名才能安装。")
        }

        val report = StringBuilder()
        report.appendLine("# rremove")
        report.appendLine("variant: ${variantName.get()}")
        var apkCount = 0
        transformationRequest.get().submit(this) { builtArtifact ->
            apkCount++
            val input = File(builtArtifact.outputFile)
            val output = File(outDir, input.name).apply { parentFile?.mkdirs() }
            val result = PackageProcessor.process(input, output, enabled, patterns, "APK")
            report.appendLine()
            report.append(result.report)
            if (result.rewritten && credentials != null) {
                ApkResigner.resignInPlace(output, credentials, logger)
            }
            output
        }
        if (apkCount == 0) {
            report.appendLine()
            report.appendLine("没有 APK 产物。")
        }
        writeReport(report.toString())
    }

    private fun writeReport(text: String) {
        val file = reportFile.get().asFile
        file.parentFile?.mkdirs()
        file.writeText(text, Charsets.UTF_8)
        logger.lifecycle("[rremove] 删除报告: ${file.absolutePath}")
        text.lineSequence().forEach { line -> logger.lifecycle(line) }
    }
}
