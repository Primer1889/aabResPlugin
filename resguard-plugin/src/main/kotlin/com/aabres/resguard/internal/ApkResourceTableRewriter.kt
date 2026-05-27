package com.aabres.resguard.internal

import org.gradle.api.logging.Logger

/**
 * APK 专用的 [ResObfuscator.Hook]：
 *
 * ZIP 内部 `resources.arsc` 条目命中时，同步改写：
 * - 全局值字符串池里被映射的**文件路径**；
 * - 每个 `ResTable_package` 内 key 字符串池里，被引用了已改名路径的 entry 的 **Name**。
 *
 * 这保证 `aapt2 dump resources` 显示的 default 配置下的 Name 字段与 res 文件短名对齐；
 * 另对 `style` 类型条目统一短名化（values 内联定义，无独立文件路径）。
 * 其它 string/color/dimen 等非文件型资源仍保持原名，避免 `Resources.getIdentifier()` 失效。
 */
internal object ApkResourceTableRewriter : ResObfuscator.Hook {
    override fun rewriteEntry(
        entryName: String,
        rawBytes: ByteArray,
        mapping: Map<String, String>,
        mappingSink: StringBuilder,
        logger: Logger
    ): ByteArray? {
        if (!BundlePathMapping.isResourcesArsc(entryName)) return null
        return rewriteResourcesArsc(entryName, rawBytes, mapping, mappingSink, logger)
    }

    /**
     * @param tableEntryPath ZIP 内路径，如 `resources.arsc` 或 `base/resources.arsc`
     */
    fun rewriteResourcesArsc(
        tableEntryPath: String,
        rawBytes: ByteArray,
        mapping: Map<String, String>,
        mappingSink: StringBuilder,
        logger: Logger,
        nameMappingOut: MutableMap<String, String>? = null
    ): ByteArray? {
        val arscMapping = BundlePathMapping.stripForResourceTable(mapping, tableEntryPath)
        val result = ArscRewriter.rewrite(rawBytes, arscMapping)
        if (result == null) {
            logger.lifecycle("[ResGuard] $tableEntryPath: 未命中任何映射条目，跳过重写")
            return null
        }
        nameMappingOut?.putAll(result.nameMapping)
        appendResourceNameMappings(mappingSink, result.nameMapping)
        logger.lifecycle(
            "[ResGuard] $tableEntryPath 重写完成：原大小=${rawBytes.size}B，新大小=${result.bytes.size}B，" +
                "路径替换=${result.pathChanged}，Name 替换=${result.keyChanged}（共扫描 ${result.packagesProcessed} 个 package）"
        )
        return result.bytes
    }
}
