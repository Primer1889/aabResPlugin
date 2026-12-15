package com.aabres.resguard

import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty

/**
 * ResGuard 插件 DSL 配置。
 *
 * - [enable]：是否启用资源混淆，默认 true。
 * - [whiteList]：白名单，支持 Ant 风格的 glob 通配（单星号、双星号、问号）。
 *   命中的条目不会参与混淆。
 * - [idObfuscateList]：只混淆 `id` 和 `string` 的条目名。不影响路径和文件名混淆。
 *   `vigame*` 同时命中这两种类型；`id/vigame*` 只命中 id，`string/vigame*` 只命中 string。
 * - [arscRemoveList]：正则列表。命中的资源文件路径会从资源表的配置值里删除，对应文件也从包里删除。
 * - [verbose]：是否输出详细映射日志，默认 false。
 *
 * 具体使用示例参见项目根目录下的 README.md。
 */
abstract class ResGuardExtension {

    /** 插件开关，默认启用。 */
    abstract val enable: Property<Boolean>

    /** 白名单模式，使用 `?`、`*`、`**` 进行路径匹配。 */
    abstract val whiteList: SetProperty<String>

    /** 只混淆 id、string 的条目名，不限制路径和文件名混淆。 */
    abstract val idObfuscateList: SetProperty<String>

    /**
     * 正则列表，匹配资源文件路径（如 `res/mipmap-anydpi-v26/ic_launcher.xml`）。
     * 命中的那一项配置值从 `resources.arsc` / `resources.pb` 删除，同资源的其它密度保留，数值 ID 不变。
     * 对应文件会从 APK / AAB 中删除。`mipmap-anydpi-v26` 能同时命中该目录下的 xml 和 png。
     */
    abstract val arscRemoveList: SetProperty<String>

    /** 是否打印详细映射日志，默认 false。 */
    abstract val verbose: Property<Boolean>

    /** 便捷方法：追加白名单。 */
    fun whiteList(vararg patterns: String) {
        whiteList.addAll(patterns.toList())
    }

    /** 便捷方法：追加白名单。 */
    fun whiteList(patterns: Iterable<String>) {
        whiteList.addAll(patterns.toList())
    }

    /** 便捷方法：追加资源名称混淆规则。 */
    fun idObfuscateList(vararg patterns: String) {
        idObfuscateList.addAll(patterns.toList())
    }

    /** 便捷方法：追加资源名称混淆规则。 */
    fun idObfuscateList(patterns: Iterable<String>) {
        idObfuscateList.addAll(patterns.toList())
    }

    /** 便捷方法：追加资源表删除规则。 */
    fun arscRemoveList(vararg patterns: String) {
        arscRemoveList.addAll(patterns.toList())
    }

    /** 便捷方法：追加资源表删除规则。 */
    fun arscRemoveList(patterns: Iterable<String>) {
        arscRemoveList.addAll(patterns.toList())
    }
}
