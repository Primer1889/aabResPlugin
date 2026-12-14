package com.aabres.metaremove.internal

internal data class RemovedClass(
    val className: String,
    val metadataClass: String?
)

internal object RemovalReport {

    fun format(
        variant: String,
        prefixes: List<String>,
        classCount: Int,
        removed: List<RemovedClass>
    ): String {
        return buildString {
            appendLine("# metaRemove 移除报告")
            appendLine("variant: $variant")
            appendLine("stage: classes")
            appendLine("prefixes: ${prefixes.joinToString()}")
            appendLine("classes: $classCount")
            appendLine("removed: ${removed.size}")
            appendLine()
            appendLine("## 已移除")
            if (removed.isEmpty()) {
                appendLine("无")
            } else {
                for (item in removed) {
                    appendLine(line(item))
                }
            }
        }
    }

    fun disabled(variant: String): String {
        return buildString {
            appendLine("# metaRemove 移除报告")
            appendLine("variant: $variant")
            appendLine("stage: classes")
            appendLine("enable: false")
            appendLine("removed: 0")
            appendLine()
            appendLine("插件已关闭，未改写 class。")
        }
    }

    fun noPrefixes(variant: String): String {
        return buildString {
            appendLine("# metaRemove 移除报告")
            appendLine("variant: $variant")
            appendLine("stage: classes")
            appendLine("prefixes: (empty)")
            appendLine("removed: 0")
            appendLine()
            appendLine("packagePrefixes 为空，未移除注解。")
        }
    }

    private fun line(item: RemovedClass): String {
        val meta = item.metadataClass
        return if (meta.isNullOrBlank() || meta == item.className) {
            item.className
        } else {
            "${item.className} c=$meta"
        }
    }
}
