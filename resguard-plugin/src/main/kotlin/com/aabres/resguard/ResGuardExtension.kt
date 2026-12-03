package com.aabres.resguard

import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty

/**
 * ResGuard 插件 DSL 配置。
 *
 * - [enable]：是否启用资源混淆，默认 true。
 * - [whiteList]：白名单，支持 Ant 风格的 glob 通配（单星号、双星号、问号）。
 *   命中的条目不会参与混淆。
 * - [idObfuscateList]：资源 ID 名称混淆名单，支持同样的通配符。
 *   命中的 `id` 条目名会被改成短名，数值 ID 保持不变。空列表表示不混淆任何资源 ID。
 * - [verbose]：是否输出详细映射日志，默认 false。
 *
 * 具体使用示例参见项目根目录下的 README.md。
 */
abstract class ResGuardExtension {

    /** 插件开关，默认启用。 */
    abstract val enable: Property<Boolean>

    /** 白名单模式，使用 `?`、`*`、`**` 进行路径匹配。 */
    abstract val whiteList: SetProperty<String>

    /**
     * 需要混淆的资源 ID 名称，使用 `?`、`*`、`**` 匹配条目名。
     * 例如 `vigame*` 命中 `vigame_splash_container`。也接受 `id/vigame*`。
     */
    abstract val idObfuscateList: SetProperty<String>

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

    /** 便捷方法：追加资源 ID 混淆规则。 */
    fun idObfuscateList(vararg patterns: String) {
        idObfuscateList.addAll(patterns.toList())
    }

    /** 便捷方法：追加资源 ID 混淆规则。 */
    fun idObfuscateList(patterns: Iterable<String>) {
        idObfuscateList.addAll(patterns.toList())
    }
}
