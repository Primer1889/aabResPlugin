package com.aabres.resguard.internal

import java.util.regex.Pattern

/**
 * 支持 Ant 风格 glob 的路径匹配器。
 *
 * 支持的通配符：
 * - `?` 匹配单个字符（不跨目录分隔符）
 * - 单个星号 匹配任意数量字符（不跨目录分隔符）
 * - 双星号 匹配任意层级目录
 *
 * 典型示例（glob 表达式，写在配置中而不是写在本注释中以避免与 Kotlin 注释语法冲突）：
 * 排除启动图标所在目录下的所有 `ic_launcher` 开头文件；排除 `META-INF` 下的全部内容等。
 */
internal class GlobMatcher(patterns: Collection<String>) {

    private val compiled: List<Pattern> = patterns
        .asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { Pattern.compile(toRegex(it)) }
        .toList()

    fun matches(path: String): Boolean {
        if (compiled.isEmpty()) return false
        val normalized = path.replace('\\', '/')
        return compiled.any { it.matcher(normalized).matches() }
    }

    companion object {
        private fun toRegex(glob: String): String {
            val sb = StringBuilder("^")
            var i = 0
            while (i < glob.length) {
                val c = glob[i]
                when {
                    c == '*' && i + 1 < glob.length && glob[i + 1] == '*' -> {
                        sb.append(".*")
                        i += 2
                        if (i < glob.length && glob[i] == '/') i++
                    }

                    c == '*' -> {
                        sb.append("[^/]*")
                        i++
                    }

                    c == '?' -> {
                        sb.append("[^/]")
                        i++
                    }

                    c == '.' || c == '(' || c == ')' || c == '+' ||
                        c == '|' || c == '^' || c == '$' || c == '@' ||
                        c == '%' || c == '{' || c == '}' || c == '[' ||
                        c == ']' || c == '\\' -> {
                        sb.append('\\').append(c)
                        i++
                    }

                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
            sb.append('$')
            return sb.toString()
        }
    }
}

/**
 * 资源名称匹配，只作用于 `id` 和 `string`。
 * `vigame*` 同时命中 `id/vigame_splash_container` 和 `string/vigame_health_title`。
 * 带类型前缀时只命中该类型，例如 `id/vigame*`、`string/vigame*`。
 * 其它类型不参与这条规则。
 */
internal class IdNameMatcher(patterns: Collection<String>) {

    private val raw: List<String> = patterns.map { it.trim() }.filter { it.isNotEmpty() }
    private val matcher = GlobMatcher(raw)

    fun matches(typeName: String, entryName: String): Boolean {
        if (raw.isEmpty() || entryName.isEmpty() || !isIdOrString(typeName)) return false
        if (matcher.matches(entryName)) return true
        return matcher.matches("$typeName/$entryName")
    }

    private fun isIdOrString(typeName: String): Boolean =
        typeName.equals("id", ignoreCase = true) || typeName.equals("string", ignoreCase = true)
}
