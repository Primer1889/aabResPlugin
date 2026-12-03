package com.aabres.rremove

import com.aabres.rremove.internal.JarResigner
import com.aabres.rremove.internal.PackageProcessor
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

abstract class RRemoveBundleTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val inputBundle: RegularFileProperty

    @get:OutputFile
    abstract val outputBundle: RegularFileProperty

    @get:Input
    abstract val removeEnabled: Property<Boolean>

    @get:Input
    abstract val removeList: SetProperty<String>

    @get:Input
    abstract val variantName: Property<String>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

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
        val input = inputBundle.get().asFile
        require(input.isFile && input.length() > 0L) {
            "AAB 输入无效：${input.absolutePath}"
        }
        val output = outputBundle.get().asFile.apply { parentFile?.mkdirs() }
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
            "[rremove] AAB variant=${variantName.get()}, enable=$enabled, rules=${patterns.size}"
        )
        if (enabled && patterns.isNotEmpty() && credentials == null) {
            logger.warn("[rremove] 未找到 ${variantName.get()} 的签名配置。若删除了字段，产出的 AAB 需要重新签名。")
        }

        val result = PackageProcessor.process(input, output, enabled, patterns, "AAB")
        if (result.rewritten && credentials != null) {
            JarResigner.resignInPlace(output, credentials, logger)
        }
        val text = buildString {
            appendLine("# rremove")
            appendLine("variant: ${variantName.get()}")
            appendLine()
            append(result.report)
        }
        val file = reportFile.get().asFile
        file.parentFile?.mkdirs()
        file.writeText(text, Charsets.UTF_8)
        logger.lifecycle("[rremove] 删除报告: ${file.absolutePath}")
        text.lineSequence().forEach { line -> logger.lifecycle(line) }
    }
}
