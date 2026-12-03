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

    /**
     * 映射文件按三类分开：
     * - `## res 路径映射`：资源目录，如 `res/layout -> res/a`
     * - `## res 文件名映射`：资源文件；没有独立文件的条目（style）也写在这里
     * - `## 资源 ID 映射`：按名称规则改写的条目，如 `id/旧名 -> id/新名`、`string/旧名 -> string/新名`
     */
    fun appendToMappingSink(mappingSink: StringBuilder) {
        if (entries.isEmpty() && pathIndex.isEmpty()) return

        val pathPairs = LinkedHashMap<String, String>()
        val fileLines = ArrayList<String>()
        for ((oldPath, newPath) in pathIndex) {
            val oldDir = parentDir(oldPath)
            val newDir = parentDir(newPath)
            if (oldDir != null && newDir != null) {
                pathPairs.putIfAbsent(oldDir, newDir)
            }
            fileLines += "$oldPath -> $newPath"
        }

        val idLines = ArrayList<String>()
        for ((logical, entry) in entries) {
            val target = entry.xmlTarget ?: continue
            when {
                entry.newZipPath != null -> Unit
                logical.startsWith("style/") -> fileLines += "$logical -> $target"
                else -> idLines += "$logical -> $target"
            }
        }

        var wrote = false
        fun section(title: String, lines: List<String>) {
            if (lines.isEmpty()) return
            if (wrote) mappingSink.appendLine()
            mappingSink.appendLine(title)
            for (line in lines) mappingSink.appendLine(line)
            wrote = true
        }
        section("## res 路径映射", pathPairs.map { (oldDir, newDir) -> "$oldDir -> $newDir" })
        section("## res 文件名映射", fileLines)
        section("## 资源 ID 映射", idLines)
    }

    private fun parentDir(path: String): String? {
        val normalized = path.replace('\\', '/')
        val slash = normalized.lastIndexOf('/')
        if (slash <= 0) return null
        return normalized.substring(0, slash)
    }
}
