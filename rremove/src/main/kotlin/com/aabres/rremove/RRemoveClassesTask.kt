package com.aabres.rremove

import com.aabres.rremove.internal.ClassFile
import com.aabres.rremove.internal.RFieldSlimmer
import com.aabres.rremove.internal.RemovalReport
import org.gradle.api.DefaultTask
import org.gradle.api.file.Directory
import org.gradle.api.file.RegularFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.zip.ZipFile

abstract class RRemoveClassesTask : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val jars: ListProperty<RegularFile>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val dirs: ListProperty<Directory>

    @get:OutputFile
    abstract val output: RegularFileProperty

    @get:Input
    abstract val removeEnabled: Property<Boolean>

    @get:Input
    abstract val removeList: SetProperty<String>

    @get:Input
    abstract val variantName: Property<String>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun slim() {
        val enabled = removeEnabled.getOrElse(true)
        val patterns = removeList.getOrElse(emptySet()).map { it.trim() }.filter { it.isNotEmpty() }
        val variant = variantName.get()
        logger.lifecycle("[rremove] classes variant=$variant, enable=$enabled, rules=${patterns.size}")

        val report = if (!enabled) {
            writeOutput(null)
            RemovalReport.disabled(variant)
        } else if (patterns.isEmpty()) {
            writeOutput(null)
            RemovalReport.noRules(variant)
        } else {
            val analysis = RFieldSlimmer.analyze({ classes() }, patterns)
            writeOutput(analysis)
            RemovalReport.format(variant, patterns, analysis.rClassCount, analysis.removed, analysis.kept)
        }
        val file = reportFile.get().asFile
        file.parentFile?.mkdirs()
        file.writeText(report, Charsets.UTF_8)
        logger.lifecycle("[rremove] 删除报告: ${file.absolutePath}")
        report.lineSequence().forEach { line -> logger.lifecycle(line) }
    }

    private fun classes(): Sequence<ClassFile> = sequence {
        val seen = HashSet<String>()
        forEachEntry { path, bytes ->
            if (path.endsWith(".class") && seen.add(path)) {
                yield(ClassFile(path, bytes))
            }
        }
    }

    private fun writeOutput(analysis: RFieldSlimmer.Analysis?) {
        val outFile = output.get().asFile
        outFile.parentFile?.mkdirs()
        val seen = HashSet<String>()
        val services = LinkedHashMap<String, ByteArray>()
        JarOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { jar ->
            forEachEntry { path, bytes ->
                if (path.startsWith("META-INF/services/")) {
                    services[path] = concat(services[path], bytes)
                    return@forEachEntry
                }
                if (!seen.add(path)) return@forEachEntry
                val action = analysis?.rewrite(path, bytes)
                when (action) {
                    is RFieldSlimmer.Rewrite.Drop -> Unit
                    is RFieldSlimmer.Rewrite.Replace -> writeEntry(jar, path, action.bytes)
                    else -> writeEntry(jar, path, bytes)
                }
            }
            for ((path, bytes) in services) {
                if (seen.add(path)) writeEntry(jar, path, bytes)
            }
        }
    }

    private inline fun forEachEntry(block: (String, ByteArray) -> Unit) {
        for (dir in dirs.get()) {
            val root = dir.asFile
            if (!root.isDirectory) continue
            root.walkTopDown().filter { it.isFile }.forEach { file ->
                val path = root.toPath().relativize(file.toPath()).toString().replace('\\', '/')
                block(normalize(path), file.readBytes())
            }
        }
        for (jar in jars.get()) {
            val file = jar.asFile
            if (!file.isFile) continue
            ZipFile(file).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val path = normalize(entry.name)
                    if (path.isEmpty()) continue
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    block(path, bytes)
                }
            }
        }
    }

    private fun writeEntry(jar: JarOutputStream, path: String, bytes: ByteArray) {
        jar.putNextEntry(JarEntry(path))
        jar.write(bytes)
        jar.closeEntry()
    }

    private fun concat(existing: ByteArray?, extra: ByteArray): ByteArray {
        if (existing == null || existing.isEmpty()) return extra
        if (extra.isEmpty()) return existing
        val newline = existing.last() != '\n'.code.toByte()
        val out = ByteArray(existing.size + extra.size + if (newline) 1 else 0)
        existing.copyInto(out)
        var offset = existing.size
        if (newline) out[offset++] = '\n'.code.toByte()
        extra.copyInto(out, offset)
        return out
    }

    private fun normalize(path: String): String = path.replace('\\', '/').trimStart('/')
}
