package com.aabres.dependencies

import com.aabres.dependencies.internal.DependencyChecker
import com.aabres.dependencies.internal.RuleSet
import com.aabres.dependencies.internal.RuntimeDependencyStripper
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.artifacts.Configuration
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File

@DisableCachingByDefault(because = "依赖移除只改解析规则，没有可复用的输出文件")
abstract class DependenciesCheckTask : DefaultTask() {

    @get:Input
    abstract val variantName: Property<String>

    @get:Input
    abstract val checkEnabled: Property<Boolean>

    @get:Input
    abstract val logResolved: Property<Boolean>

    @get:Input
    abstract val ruleOperations: ListProperty<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val ruleFiles: ConfigurableFileCollection

    @get:Internal
    lateinit var compileConfiguration: Configuration

    @get:Internal
    lateinit var runtimeConfiguration: Configuration

    @get:Internal
    lateinit var stripper: RuntimeDependencyStripper

    init {
        logResolved.convention(false)
    }

    @TaskAction
    fun check() {
        if (!checkEnabled.get()) {
            logger.lifecycle("[dependencies] ${variantName.get()} 已关闭拦截")
            return
        }
        val filesByPath = ruleFiles.files.associateBy { it.absolutePath }
        val rules = try {
            RuleSet.resolve(ruleOperations.get()) { path ->
                val file = filesByPath[path] ?: File(path)
                if (!file.isFile) {
                    throw GradleException("dependencies 拦截列表不存在：$path")
                }
                file.readLines(Charsets.UTF_8)
            }
        } catch (failure: IllegalArgumentException) {
            throw GradleException(failure.message ?: "dependencies 拦截列表无法解析", failure)
        }
        val variant = variantName.get()
        if (rules.isEmpty()) {
            logger.lifecycle("[dependencies] $variant 没有拦截规则，跳过依赖树扫描")
            return
        }
        val compileModules = stripper.resolveReal(compileConfiguration)
        stripper.resolveReal(runtimeConfiguration)
        val prepared = stripper.lastStrip(project.path, runtimeConfiguration) ?: return
        logger.lifecycle(
            DependencyChecker.formatConsole(
                variant,
                compileModules,
                prepared.modules,
                prepared.removals,
                logResolved.get(),
            )
        )
        logger.lifecycle("[dependencies] $variant 处理完成，规则 ${rules.size} 条")
    }
}
