package com.aabres.resguard

import com.aabres.resguard.internal.BundleResourceHook
import com.aabres.resguard.internal.ResObfuscator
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

/**
 * 对变体产出的 AAB 进行资源混淆。
 *
 * 对应 AGP 的 [com.android.build.api.artifact.SingleArtifact.BUNDLE]，是单文件 RegularFile，
 * 可直接使用 toTransform 接入。
 */
abstract class ResGuardBundleTask : DefaultTask() {

    init {
        // 映射故意不可复现。若仍做 up-to-date / build cache，输入没变时会直接交回上次的 AAB 和映射。
        doNotTrackState("资源路径映射每次执行重新随机")
    }

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val inputBundle: RegularFileProperty

    @get:OutputFile
    abstract val outputBundle: RegularFileProperty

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

    @TaskAction
    fun transform() {
        val src = inputBundle.get().asFile
        require(src.isFile && src.length() > 0L) {
            "AAB 输入无效或为空：${src.absolutePath}。请先执行 bundle${variantName.get().replaceFirstChar { it.uppercaseChar() }}，再执行本任务。"
        }
        val dst = outputBundle.get().asFile.apply { parentFile?.mkdirs() }
        val mappingOut = mappingFile.get().asFile.also {
            it.parentFile?.mkdirs()
            if (it.exists()) it.delete()
        }

        val isEnabled = guardEnabled.getOrElse(true)
        val whitelist = whiteList.getOrElse(emptySet()).toList()
        val idPatterns = idObfuscateList.getOrElse(emptySet()).toList()
        val removePatterns = arscRemoveList.getOrElse(emptySet()).toList()
        val verboseLog = verbose.getOrElse(false)

        logger.lifecycle("[ResGuard] ============ BUNDLE TASK START ============")
        logger.lifecycle(
            "[ResGuard] variant=${variantName.get()}, enable=$isEnabled, " +
                "whitelist=${whitelist.size} 条, idObfuscate=${idPatterns.size} 条, " +
                "arscRemove=${removePatterns.size} 条"
        )
        logger.lifecycle("[ResGuard] input  = ${src.absolutePath} (${src.length()}B)")
        logger.lifecycle("[ResGuard] output = ${dst.absolutePath}")

        val mappingText = StringBuilder()
        mappingText.appendLine("# ResGuard mapping - mode=BUNDLE, variant=${variantName.get()}, enabled=$isEnabled")
        mappingText.appendLine("# generated at ${System.currentTimeMillis()}")
        mappingText.appendLine()

        ResObfuscator.processZip(
            mode = ResObfuscator.Mode.BUNDLE,
            enabled = isEnabled,
            verbose = verboseLog,
            whiteList = whitelist,
            idObfuscateList = idPatterns,
            arscRemoveList = removePatterns,
            input = src,
            output = dst,
            mappingSink = mappingText,
            logger = logger,
            hook = BundleResourceHook
        )

        mappingOut.writeText(mappingText.toString(), Charsets.UTF_8)
        logger.lifecycle("[ResGuard] 映射文件 = ${mappingOut.absolutePath}")
        logger.lifecycle("[ResGuard] ============ BUNDLE TASK END ============")
    }
}
