package com.aabres.resguard.internal

import java.util.regex.PatternSyntaxException

/**
 * 按正则匹配资源文件路径。
 *
 * 规则对整段路径做查找，不要求匹配整串。`mipmap-anydpi-v26` 能命中
 * `res/mipmap-anydpi-v26/ic_launcher.xml` 和 `res/mipmap-anydpi-v26/ic_launcher.png`，
 * 对不上 `res/mipmap-xxhdpi-v4/ic_launcher.png`、`res/mipmap-anydpi-v24/...`。
 *
 * ZIP 条目会先收成资源表里的 `res/...` 再匹配，因此 APK 的 `res/...` 和 AAB 的 `base/res/...` 共用同一条规则。
 */
internal class ArscRemoveMatcher(rawPatterns: List<String>) {

    val patterns: List<String>
    private val regexes: List<Regex>

    init {
        val kept = ArrayList<String>()
        val compiled = ArrayList<Regex>()
        for (raw in rawPatterns) {
            val pattern = raw.trim()
            if (pattern.isEmpty()) continue
            val regex = try {
                Regex(pattern)
            } catch (e: PatternSyntaxException) {
                throw IllegalArgumentException("arscRemoveList 正则无效: $pattern (${e.description})", e)
            }
            kept += pattern
            compiled += regex
        }
        patterns = kept
        regexes = compiled
    }

    val enabled: Boolean get() = regexes.isNotEmpty()

    /** 资源表里的文件路径。只认 `res/` 开头，避免误删 string 资源的文本。 */
    fun matchesResourcePath(path: String): Boolean {
        if (!enabled) return false
        val normalized = normalize(path)
        if (!normalized.startsWith("res/")) return false
        return regexes.any { it.containsMatchIn(normalized) }
    }

    /** APK / AAB 里的 ZIP 条目。只处理 res 文件，不碰 arsc、dex、manifest。 */
    fun matchesZipEntry(zipPath: String): Boolean {
        if (!enabled) return false
        val normalized = normalize(zipPath)
        val resPath = toResPath(normalized) ?: return false
        if (resPath == "res/" || resPath == "res") return false
        return regexes.any { it.containsMatchIn(resPath) || it.containsMatchIn(normalized) }
    }

    /** 映射文件里统一写成资源表路径 `res/...`。 */
    fun canonicalResourcePath(path: String): String {
        val normalized = normalize(path)
        return toResPath(normalized) ?: normalized
    }

    private fun normalize(path: String): String = path.replace('\\', '/').trimStart('/')

    private fun toResPath(path: String): String? {
        if (path.startsWith("res/")) return path
        val marker = "/res/"
        val index = path.indexOf(marker)
        if (index < 0) return null
        return path.substring(index + 1)
    }

    companion object {
        val NONE: ArscRemoveMatcher = ArscRemoveMatcher(emptyList())
    }
}
