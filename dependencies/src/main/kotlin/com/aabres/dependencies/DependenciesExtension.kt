package com.aabres.dependencies

import com.aabres.dependencies.internal.BanRule
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import java.io.File

/**
 * 依赖拦截列表。
 *
 * Gradle 已经占用 `dependencies {}`，所以这个扩展叫 `dependencyBan`。
 * [add] 增加规则，[remove] 按同一条坐标删掉规则。列表文件用 [addFile]。
 *
 * 坐标只有两种：
 * - `group:name` 从产物中移除这个库的全部版本
 * - `group:name:version` 只在解析结果正好是这个版本时移除
 */
abstract class DependenciesExtension {
    private var resolveFile: ((Any) -> File)? = null

    /** 为 false 时不解析依赖树，也不拦截。 */
    abstract val enable: Property<Boolean>

    /** 为 true 时，扫描任务列出解析到的全部依赖。默认只打印数量和被移除的库。 */
    abstract val logResolved: Property<Boolean>

    /**
     * 按书写顺序执行的规则操作。构建脚本用 [add]、[remove]、[addFile]。
     * `+坐标` 添加，`-坐标` 删除，`@绝对路径` 读入列表文件。
     */
    abstract val ruleOperations: ListProperty<String>

    abstract val ruleFiles: ConfigurableFileCollection

    internal fun attachFileResolver(resolver: (Any) -> File) {
        resolveFile = resolver
    }

    fun add(vararg notations: String) {
        add(notations.asIterable())
    }

    fun add(notations: Iterable<String>) {
        notations.forEach { notation ->
            ruleOperations.add("+${BanRule.parse(notation).notation}")
        }
    }

    fun remove(vararg notations: String) {
        remove(notations.asIterable())
    }

    fun remove(notations: Iterable<String>) {
        notations.forEach { notation ->
            ruleOperations.add("-${BanRule.parse(notation).notation}")
        }
    }

    /**
     * 读入一份拦截列表。路径相对于当前工程。
     * 一行一条；空行和 `#` 开头的行忽略；`-坐标` 表示删除这条规则。
     */
    fun addFile(path: Any) {
        val resolver = resolveFile ?: error("dependencyBan 还没有绑定到工程")
        val file = resolver(path)
        ruleFiles.from(file)
        ruleOperations.add("@${file.absolutePath}")
    }
}
