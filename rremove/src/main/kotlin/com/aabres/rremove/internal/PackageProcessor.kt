package com.aabres.rremove.internal

import java.io.File
import java.util.zip.ZipFile

internal data class PackageResult(
    val report: String,
    val rewritten: Boolean
)

/** 读取包内全部 dex，删除符合条件的 R 字段，再写回。没有改动时原样复制。 */
internal object PackageProcessor {

    fun process(
        input: File,
        output: File,
        enabled: Boolean,
        patterns: List<String>,
        kind: String
    ): PackageResult {
        output.parentFile?.mkdirs()
        if (!enabled) {
            copy(input, output)
            return PackageResult(RemovalReport.disabled(kind, input.name), rewritten = false)
        }
        val rules = patterns.map { it.trim() }.filter { it.isNotEmpty() }
        if (rules.isEmpty()) {
            copy(input, output)
            return PackageResult(RemovalReport.noRules(kind, input.name), rewritten = false)
        }

        val dexes = ArrayList<DexInput>()
        ZipFile(input).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name.replace('\\', '/').trimStart('/')
                if (entry.isDirectory || !ZipRewriter.isDexEntry(name)) continue
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                dexes += DexInput(name, bytes)
            }
        }

        val removedResult = RFieldRemover.process(dexes, rules)
        val replacements = LinkedHashMap<String, ByteArray>()
        dexes.forEachIndexed { index, dex ->
            val updated = removedResult.outputs[index]
            if (!updated.contentEquals(dex.bytes)) replacements[dex.entryName] = updated
        }
        val report = RemovalReport.format(
            kind = kind,
            fileName = input.name,
            patterns = rules,
            dexEntries = dexes.map { it.entryName },
            rClassCount = removedResult.rClassCount,
            removed = removedResult.removed,
            kept = removedResult.kept
        )
        if (replacements.isEmpty()) {
            copy(input, output)
            return PackageResult(report, rewritten = false)
        }
        ZipRewriter.rewrite(input, output, replacements)
        return PackageResult(report, rewritten = true)
    }

    private fun copy(input: File, output: File) {
        if (input.absolutePath == output.absolutePath) return
        output.parentFile?.mkdirs()
        input.copyTo(output, overwrite = true)
    }
}
