package com.aabres.rremove.internal

/**
 * 字段名规则。
 *
 * 普通规则里 `*` 匹配任意长度，`?` 匹配一个字符，其余字符按字面匹配。
 * `regex:` 后面是 Java 正则，并且要匹配整段名字。
 */
internal class FieldNameMatcher(patterns: Collection<String>) {

    private val globs: List<Regex>
    private val regexes: List<Regex>

    init {
        val globPatterns = mutableListOf<Regex>()
        val rawRegexes = mutableListOf<Regex>()
        for (raw in patterns) {
            val pattern = raw.trim()
            if (pattern.isEmpty()) continue
            if (pattern.startsWith("regex:")) {
                val body = pattern.removePrefix("regex:").trim()
                if (body.isEmpty()) {
                    throw IllegalArgumentException("rremove 规则 regex: 后面没有内容")
                }
                rawRegexes += try {
                    Regex(body)
                } catch (e: Exception) {
                    throw IllegalArgumentException("rremove 规则不是合法正则: $body", e)
                }
            } else {
                globPatterns += Regex(globToRegex(pattern))
            }
        }
        globs = globPatterns
        regexes = rawRegexes
    }

    fun matches(classType: String, fieldName: String): Boolean {
        if (globs.isEmpty() && regexes.isEmpty()) return false
        return RClassNames.matchNames(classType, fieldName).any { name ->
            globs.any { it.matches(name) } || regexes.any { it.matches(name) }
        }
    }

    private fun globToRegex(glob: String): String {
        val sb = StringBuilder("^")
        for (c in glob) {
            when (c) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                '\\', '.', '(', ')', '+', '|', '^', '$', '{', '}', '[', ']' ->
                    sb.append('\\').append(c)
                else -> sb.append(c)
            }
        }
        sb.append('$')
        return sb.toString()
    }
}
