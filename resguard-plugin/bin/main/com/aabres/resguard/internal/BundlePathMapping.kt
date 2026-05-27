package com.aabres.resguard.internal

/**
 * AAB 内资源表条目路径（如 `base/resources.pb`）与 ZIP 内 res 路径（`base/res/...`）的模块前缀对齐。
 * resources.pb / resources.arsc 中的 FileReference 与全局值池路径均为 `res/...`，不含 `base/`。
 */
internal object BundlePathMapping {

    /** 从 `base/resources.pb` 得到模块前缀 `base/`；APK 的 `resources.arsc` 得到空串。 */
    fun modulePrefix(tableEntryPath: String): String {
        val normalized = tableEntryPath.replace('\\', '/')
        return if (normalized.contains('/')) {
            normalized.substringBeforeLast('/') + "/"
        } else {
            ""
        }
    }

    /**
     * 将 ZIP 路径映射转为资源表内使用的 `res/...` 映射。
     * 例：`base/res/layout/a.xml` -> `res/layout/b.xml`
     */
    fun stripForResourceTable(
        pathMapping: Map<String, String>,
        tableEntryPath: String
    ): Map<String, String> {
        val prefix = modulePrefix(tableEntryPath)
        if (prefix.isEmpty()) {
            return pathMapping.filterKeys { it.startsWith("res/") }
        }
        return pathMapping
            .filterKeys { it.startsWith(prefix) }
            .mapKeys { (k, _) -> k.removePrefix(prefix) }
            .mapValues { (_, v) -> v.removePrefix(prefix) }
    }

    fun isResourcesPb(entryPath: String): Boolean {
        val n = entryPath.replace('\\', '/')
        return n.endsWith("/resources.pb") || n == "resources.pb"
    }

    fun isResourcesArsc(entryPath: String): Boolean {
        val n = entryPath.replace('\\', '/')
        return n.endsWith("/resources.arsc") || n == "resources.arsc"
    }
}
