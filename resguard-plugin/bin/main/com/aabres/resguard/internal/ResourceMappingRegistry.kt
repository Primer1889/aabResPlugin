package com.aabres.resguard.internal

/**
 * 单次 [ResObfuscator.processZip] 的资源映射表（每次构建新建，不读取历史映射文件）。
 *
 * 路径混淆、resources.pb/arsc 改名、Manifest/XML 替换、映射文件输出共用本表，避免多套内存映射不一致。
 */
internal class ResourceMappingRegistry {

    private data class Entry(
        var newZipPath: String? = null,
        /** XML / 资源表改写用的 `新type/新entry`（如 `style/a`、`uv/za`）。 */
        var xmlTarget: String? = null
    )

    private val entries = LinkedHashMap<String, Entry>()

    /** 记录 ZIP 内 `res/` 文件路径映射（由当次 [NameGenerator] 生成）。 */
    fun recordPath(oldZipPath: String, newZipPath: String) {
        val logical = ResourceMapping.logicalKeyFromZipPath(oldZipPath) ?: return
        val entry = entries.getOrPut(logical) { Entry() }
        entry.newZipPath = newZipPath
        val derived = ResourceMapping.obfuscatedNamesFromZipPath(newZipPath)
        if (derived != null) {
            // XML/@ 引用仍用逻辑 type（layout），entry 用新文件名；勿用 ZIP 短目录名（adb）当 type。
            val resourceType = logical.substringBefore('/')
            entry.xmlTarget = "$resourceType/${derived.second}"
        }
    }

    /**
     * 记录 resources.pb / resources.arsc 中的逻辑名映射。
     * 若该资源已有 [recordPath] 推导的 [Entry.xmlTarget]，则不覆盖（以路径为准）。
     */
    fun recordResourceName(oldLogical: String, newLogical: String) {
        if (oldLogical == newLogical) return
        val entry = entries.getOrPut(oldLogical) { Entry() }
        if (entry.xmlTarget == null) {
            entry.xmlTarget = newLogical
        }
    }

    fun recordResourceNames(mappings: Map<String, String>) {
        for ((old, new) in mappings) {
            recordResourceName(old, new)
        }
    }

    /** 完整 ZIP 旧路径 → 新路径。 */
    private val pathIndex = LinkedHashMap<String, String>()

    fun recordZipPath(oldZipPath: String, newZipPath: String) {
        pathIndex[oldZipPath] = newZipPath
        recordPath(oldZipPath, newZipPath)
    }

    fun pathMapping(): Map<String, String> = pathIndex

    /** 供 [CompiledXmlRewriter] / [ResourceNameLiterals] 使用，与映射文件语义一致。 */
    fun toXmlNameMapping(): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for ((logical, entry) in entries) {
            val target = entry.xmlTarget ?: continue
            result[logical] = target
        }
        return result
    }

    fun isEmpty(): Boolean = entries.isEmpty() && pathIndex.isEmpty()

    fun size(): Int = entries.size

    /** 写入 `## mappings` 区块（每个逻辑资源一行）。 */
    fun appendToMappingSink(mappingSink: StringBuilder) {
        if (entries.isEmpty()) return
        mappingSink.appendLine("## mappings")
        for ((logical, entry) in entries) {
            val line = when {
                entry.newZipPath != null -> "$logical -> ${entry.newZipPath}"
                entry.xmlTarget != null -> "$logical -> ${entry.xmlTarget}"
                else -> continue
            }
            mappingSink.appendLine(line)
        }
    }
}
