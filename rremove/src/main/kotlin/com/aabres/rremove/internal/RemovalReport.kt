package com.aabres.rremove.internal

internal data class RemovedField(
    val javaName: String,
    val value: Int?,
    val dexEntry: String
)

internal data class KeptField(
    val javaName: String,
    val value: Int?,
    val dexEntry: String,
    val referencedBy: List<String>
)

internal object RemovalReport {

    fun format(
        kind: String,
        fileName: String,
        patterns: List<String>,
        dexEntries: List<String>,
        rClassCount: Int,
        removed: List<RemovedField>,
        kept: List<KeptField>
    ): String {
        val text = StringBuilder()
        text.appendLine("# rremove 删除报告")
        text.appendLine("kind: $kind")
        text.appendLine("file: $fileName")
        text.appendLine("rules: ${patterns.joinToString()}")
        text.appendLine("dex: ${if (dexEntries.isEmpty()) "(none)" else dexEntries.joinToString()}")
        text.appendLine("R classes: $rClassCount")
        text.appendLine("removed: ${removed.size}")
        text.appendLine("kept: ${kept.size}")
        text.appendLine()
        text.appendLine("## 已删除")
        if (removed.isEmpty()) {
            text.appendLine("(none)")
        } else {
            for (field in removed) {
                text.appendLine(fieldLine(field.javaName, field.value, field.dexEntry))
            }
        }
        text.appendLine()
        text.appendLine("## 命中规则但仍被引用，未删除")
        if (kept.isEmpty()) {
            text.appendLine("(none)")
        } else {
            for (field in kept) {
                text.appendLine(fieldLine(field.javaName, field.value, field.dexEntry))
                for (caller in field.referencedBy) {
                    text.appendLine("  $caller")
                }
            }
        }
        return text.toString()
    }

    fun disabled(kind: String, fileName: String): String {
        return buildString {
            appendLine("# rremove 删除报告")
            appendLine("kind: $kind")
            appendLine("file: $fileName")
            appendLine("enable: false")
            appendLine("removed: 0")
            appendLine()
            appendLine("插件已关闭，未修改包体。")
        }
    }

    fun noRules(kind: String, fileName: String): String {
        return buildString {
            appendLine("# rremove 删除报告")
            appendLine("kind: $kind")
            appendLine("file: $fileName")
            appendLine("rules: (empty)")
            appendLine("removed: 0")
            appendLine()
            appendLine("removeList 为空，未删除字段。")
        }
    }

    private fun fieldLine(javaName: String, value: Int?, dexEntry: String): String {
        val valueText = if (value == null) "" else " = 0x${value.toUInt().toString(16).padStart(8, '0')}"
        return "$javaName$valueText ($dexEntry)"
    }
}
