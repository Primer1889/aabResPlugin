package com.aabres.resguard.internal

/**
 * 资源混淆映射：逻辑名 `drawable/icon` 与 ZIP 路径 `res/uv/za.jpg` 的解析与统一输出。
 */
internal object ResourceMapping {

    /**
     * 从 ZIP 路径解析逻辑资源键，如 `res/drawable-mdpi/icon.png` → `drawable/icon`。
     */
    fun logicalKeyFromZipPath(zipPath: String): String? {
        val inner = resInnerPath(zipPath) ?: return null
        val slash = inner.indexOf('/')
        if (slash <= 0) return null
        val typeDir = inner.substring(0, slash)
        val file = inner.substring(slash + 1)
        if (file.isEmpty() || file.endsWith('/')) return null
        val resourceType = typeDir.substringBefore('-').ifEmpty { typeDir }
        val entry = entryStem(file).ifEmpty { return null }
        return "$resourceType/$entry"
    }

    /**
     * 从混淆后的 ZIP 路径解析 arsc 用的短 type 目录名与 entry 名，
     * 如 `res/uv/za.JPG` → (`uv`, `za`)。
     */
    fun obfuscatedNamesFromZipPath(zipPath: String): Pair<String, String>? {
        val inner = resInnerPath(zipPath) ?: return null
        val slash = inner.indexOf('/')
        if (slash <= 0) return null
        val typeDir = inner.substring(0, slash)
        val file = inner.substring(slash + 1)
        if (typeDir.isEmpty() || file.isEmpty()) return null
        val entry = entryStem(file).ifEmpty { file }
        return typeDir to entry
    }

    /**
     * 资源文件后缀。点九图 `name.9.png` 的后缀是整段 `.9.png`，条目名不含 `.9`。
     */
    internal fun fileSuffix(fileName: String): String {
        if (fileName.endsWith(".9.png", ignoreCase = true)) {
            return fileName.substring(fileName.length - ".9.png".length)
        }
        val dot = fileName.lastIndexOf('.')
        return if (dot >= 0) fileName.substring(dot) else ""
    }

    /** 资源条目名：去掉 [fileSuffix]，`abc.9.png` → `abc`。 */
    internal fun entryStem(fileName: String): String {
        val suffix = fileSuffix(fileName)
        if (suffix.isEmpty() || suffix.length >= fileName.length) return fileName
        return fileName.substring(0, fileName.length - suffix.length)
    }

    /**
     * 测试辅助：用临时 [ResourceMappingRegistry] 模拟一次构建的映射合并逻辑。
     */
    fun writeUnifiedMappings(
        mappingSink: StringBuilder,
        pathMapping: Map<String, String>,
        nameMapping: Map<String, String>
    ) {
        val registry = ResourceMappingRegistry()
        for ((old, new) in pathMapping) {
            registry.recordZipPath(old, new)
        }
        registry.recordResourceNames(nameMapping)
        registry.appendToMappingSink(mappingSink)
    }

    /** 统计映射文件中某一逻辑资源键出现的行数（用于测试去重）。 */
    fun countMappingLinesForLogical(mappingText: String, logicalKey: String): Int =
        mappingText.lineSequence()
            .count { it.startsWith("$logicalKey ->") }

    /** 旧 ZIP/res 路径是否在当次混淆映射中（白名单文件不在 mapping 的 key 里）。 */
    internal fun isPathScheduledForObfuscation(pathMapping: Map<String, String>, path: String): Boolean =
        lookupMappedZipPath(pathMapping, path) != null

    internal fun lookupMappedZipPath(pathMapping: Map<String, String>, path: String): String? {
        val normalized = path.replace('\\', '/').trimStart('/')
        return pathMapping[normalized]
            ?: pathMapping[path]
            ?: pathMapping["base/$normalized"]
    }

    private fun resInnerPath(zipPath: String): String? {
        val n = zipPath.replace('\\', '/').trimStart('/').removePrefix("base/")
        if (!n.startsWith("res/")) return null
        return n.removePrefix("res/")
    }
}
