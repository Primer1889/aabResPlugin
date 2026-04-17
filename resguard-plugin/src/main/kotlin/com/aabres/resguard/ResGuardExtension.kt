package com.aabres.resguard

import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty

/**
 * ResGuard 插件 DSL 配置。
 *
 * - [enable]：是否启用资源混淆，默认 true。
 * - [whiteList]：白名单，支持 Ant 风格的 glob 通配（单星号、双星号、问号）。
 *   命中的条目不会参与混淆。
 * - [verbose]：是否输出详细映射日志，默认 false。
 *
 * 具体使用示例参见项目根目录下的 README.md。
 */
abstract class ResGuardExtension {

    /** 插件开关，默认启用。 */
    abstract val enable: Property<Boolean>

    /** 白名单模式，使用 `?`、`*`、`**` 进行路径匹配。 */
    abstract val whiteList: SetProperty<String>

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
}
