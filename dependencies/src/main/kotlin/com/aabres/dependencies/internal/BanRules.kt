package com.aabres.dependencies.internal

internal data class BanRule(
    val group: String,
    val name: String,
    val version: String?,
) {
    val notation: String = if (version == null) "$group:$name" else "$group:$name:$version"

    fun matches(coordinate: ModuleCoordinate): Boolean {
        if (group != coordinate.group || name != coordinate.name) return false
        return version == null || version == coordinate.version
    }

    companion object {
        fun parse(raw: String): BanRule {
            val notation = raw.trim()
            if (notation.isEmpty()) {
                throw IllegalArgumentException("依赖坐标不能为空")
            }
            if (notation.any { it.isWhitespace() }) {
                throw IllegalArgumentException("依赖坐标不能包含空白：$notation")
            }
            val parts = notation.split(':')
            if (parts.size != 2 && parts.size != 3) {
                throw IllegalArgumentException(
                    "依赖坐标只能是 group:name 或 group:name:version，实际是：$notation"
                )
            }
            if (parts.any { it.isEmpty() }) {
                throw IllegalArgumentException("依赖坐标的每一段都不能为空：$notation")
            }
            return BanRule(parts[0], parts[1], if (parts.size == 3) parts[2] else null)
        }

        /** 同一个库同时有模块规则和版本规则时，报错用版本规则。 */
        fun strictestMatch(rules: List<BanRule>, coordinate: ModuleCoordinate): BanRule? {
            var moduleRule: BanRule? = null
            for (rule in rules) {
                if (rule.group != coordinate.group || rule.name != coordinate.name) continue
                if (rule.version != null) {
                    if (rule.version == coordinate.version) return rule
                } else if (moduleRule == null) {
                    moduleRule = rule
                }
            }
            return moduleRule
        }
    }
}

/**
 * 按书写顺序合并规则。重复添加只保留一条，[remove] 按坐标删除，不计算添加次数。
 */
internal class RuleSet {
    private val notations = LinkedHashSet<String>()

    val size: Int
        get() = notations.size

    fun isEmpty(): Boolean = notations.isEmpty()

    fun add(notation: String) {
        notations.add(BanRule.parse(notation).notation)
    }

    fun remove(notation: String) {
        notations.remove(BanRule.parse(notation).notation)
    }

    fun applyLine(line: String) {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#")) return
        when {
            trimmed.startsWith("-") -> remove(trimmed.substring(1))
            trimmed.startsWith("+") -> add(trimmed.substring(1))
            else -> add(trimmed)
        }
    }

    fun toRules(): List<BanRule> = notations.map(BanRule::parse)

    companion object {
        fun resolve(operations: List<String>, readLines: (String) -> List<String>): RuleSet {
            val rules = RuleSet()
            for (operation in operations) {
                if (operation.isEmpty()) {
                    throw IllegalArgumentException("规则操作是空的")
                }
                val body = operation.substring(1)
                when (operation[0]) {
                    '+' -> rules.add(body)
                    '-' -> rules.remove(body)
                    '@' -> readLines(body).forEachIndexed { index, line ->
                        try {
                            rules.applyLine(line)
                        } catch (failure: IllegalArgumentException) {
                            throw IllegalArgumentException(
                                "${body}:${index + 1}: ${failure.message}",
                                failure
                            )
                        }
                    }
                    else -> throw IllegalArgumentException("无法识别的规则操作：$operation")
                }
            }
            return rules
        }
    }
}
