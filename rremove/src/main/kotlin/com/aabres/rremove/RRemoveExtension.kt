package com.aabres.rremove

import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty

/**
 * rremove 的 DSL。
 *
 * [removeList] 里的每一条匹配 R 字段名。`*`、`?` 是通配符；以 `regex:` 开头的其余部分是整段正则。
 * 字段名、`类型.字段名`、`包名.R.类型.字段名` 任一命中即可。
 */
abstract class RRemoveExtension {

    /** 为 false 时不改包，只写一份说明报告。 */
    abstract val enable: Property<Boolean>

    /** 要删除的字段名规则。空列表不会删除任何字段。 */
    abstract val removeList: SetProperty<String>

    /**
     * AGP instrumentation 排除项。可以是文件路径，也可以是字符串列表；文件按行读取。
     */
    var instrumentationExcludes: Any? = null

    fun removeList(vararg patterns: String) {
        removeList.addAll(patterns.toList())
    }

    fun removeList(patterns: Iterable<String>) {
        removeList.addAll(patterns.toList())
    }
}
