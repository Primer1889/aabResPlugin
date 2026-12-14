package com.aabres.metaremove.internal

/**
 * 包名前缀匹配。`com.foo` 命中 `com.foo.Bar`、`com.foo.bar.Baz` 和 `com.foo.Bar$Inner`。
 * `com.foobar.Baz` 不命中。类名里的 `/` 与 `.` 等价，内部类用 `$`。
 */
internal object PackagePrefixMatcher {

    fun matches(name: String, prefixes: Collection<String>): Boolean {
        val dotted = name.replace('/', '.')
        for (raw in prefixes) {
            val prefix = raw.trim().trimEnd('.')
            if (prefix.isEmpty()) continue
            if (dotted == prefix || dotted.startsWith("$prefix.") || dotted.startsWith("$prefix$")) {
                return true
            }
        }
        return false
    }
}
