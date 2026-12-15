package com.aabres.resguard.internal

import org.gradle.api.logging.Logger

/**
 * APK 专用的 [ResObfuscator.Hook]：
 *
 * ZIP 内部 `resources.arsc` 条目命中时，同步改写：
 * - 全局值字符串池里被映射的**文件路径**；
 * - 每个 `ResTable_package` 内 key 字符串池里，被引用了已改名路径的 entry 的 **Name**。
 * - type 字符串池保持原类型名，与 AAB `resources.pb` 的 Type.name 一致。
 *
 * entry 短名与 ZIP 新文件名一致；白名单条目留在原来的 layout、drawable 等类型里。
 * 另对 `style` 类型条目统一短名化（values 内联定义，无独立文件路径）。
 * 其它 string/color/dimen 等非文件型资源仍保持原名，避免 `Resources.getIdentifier()` 失效。
 * `id`、`string` 等类型中，名称命中 [idObfuscatePatterns] 的条目会改名，数值 ID 不变。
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
        mappingRegistry: ResourceMappingRegistry? = null,
        resourceIdRemap: MutableMap<Int, Int>? = null,
        idObfuscatePatterns: List<String> = emptyList(),
        removeMatcher: ArscRemoveMatcher = ArscRemoveMatcher.NONE,
        removedPaths: MutableCollection<String>? = null
    ): ByteArray? {
        val arscMapping = BundlePathMapping.stripForResourceTable(mapping, tableEntryPath)
        val stripped = ArscValueRemover.remove(rawBytes, removeMatcher)
        stripped?.removedPaths?.let { removedPaths?.addAll(it) }
        val base = stripped?.bytes ?: rawBytes
        val removedCount = stripped?.removedPaths?.size ?: 0
        val result = ArscRewriter.rewrite(base, arscMapping, idObfuscatePatterns)
        if (result == null) {
            if (stripped == null) {
                logger.lifecycle("[ResGuard] $tableEntryPath: 未命中任何映射条目，跳过重写")
                return null
            }
            logger.lifecycle(
                "[ResGuard] $tableEntryPath 删除资源值 $removedCount 条：" +
                    "原大小=${rawBytes.size}B，新大小=${base.size}B"
            )
            return base
        }
        mappingRegistry?.recordResourceNames(result.nameMapping)
        resourceIdRemap?.putAll(result.resourceIdRemap)
        logger.lifecycle(
            "[ResGuard] $tableEntryPath 重写完成：原大小=${rawBytes.size}B，新大小=${result.bytes.size}B，" +
                "值删除=$removedCount，路径替换=${result.pathChanged}，Type 替换=${result.typeChanged}，" +
                "Name 替换=${result.keyChanged}，资源 ID 修补=${result.resourceIdRemap.size}" +
                "（共扫描 ${result.packagesProcessed} 个 package）"
        )
        return result.bytes
    }
}
