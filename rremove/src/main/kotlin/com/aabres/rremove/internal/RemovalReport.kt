package com.aabres.rremove.internal

internal data class RemovedField(
    val javaName: String,
    val value: Int?,
    val owner: String,
    val inlined: Boolean
)

internal data class KeptField(
    val javaName: String,
    val value: Int?,
    val owner: String,
    val referencedBy: List<String>
)

internal object RemovalReport {

    fun format(
        variant: String,
        patterns: List<String>,
        rClassCount: Int,
        removed: List<RemovedField>,
        kept: List<KeptField>
    ): String {
        return buildString {
            appendLine("# rremove 删除报告")
            appendLine("variant: $variant")
            appendLine("stage: classes")
            appendLine("rules: ${patterns.joinToString()}")
            appendLine("R classes: $rClassCount")
            appendLine("removed: ${removed.size}")
            appendLine("kept: ${kept.size}")
            appendLine()
            appendLine("## 已删除")
            if (removed.isEmpty()) {
                appendLine("(none)")
            } else {
                for (field in removed) {
                    val how = if (field.inlined) "inlined" else "unreferenced"
                    appendLine("${fieldLine(field.javaName, field.value, field.owner)} $how")
                }
            }
            appendLine()
            appendLine("## 命中规则但仍被使用，未删除")
            if (kept.isEmpty()) {
                appendLine("(none)")
            } else {
                for (field in kept) {
                    appendLine(fieldLine(field.javaName, field.value, field.owner))
                    for (caller in field.referencedBy) {
                        appendLine("  $caller")
                    }
                }
            }
        }
    }

    fun disabled(variant: String): String {
        return buildString {
            appendLine("# rremove 删除报告")
            appendLine("variant: $variant")
            appendLine("stage: classes")
            appendLine("enable: false")
            appendLine("removed: 0")
            appendLine()
            appendLine("插件已关闭，未改写 class。")
        }
    }

    fun noRules(variant: String): String {
        return buildString {
            appendLine("# rremove 删除报告")
            appendLine("variant: $variant")
            appendLine("stage: classes")
            appendLine("rules: (empty)")
            appendLine("removed: 0")
            appendLine()
            appendLine("removeList 为空，未删除字段。")
        }
    }

    private fun fieldLine(javaName: String, value: Int?, owner: String): String {
        val valueText = if (value == null) "" else " = 0x${value.toUInt().toString(16).padStart(8, '0')}"
        return "$javaName$valueText ($owner)"
    }
}
