package com.aabres.metaremove

import com.aabres.metaremove.internal.DebugMetadataStripper
import com.aabres.metaremove.internal.RemovalReport
import com.aabres.metaremove.internal.RemovedClass
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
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
import java.io.FileOutputStream
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.zip.ZipFile

abstract class MetaRemoveClassesTask : DefaultTask() {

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
    abstract val packagePrefixes: SetProperty<String>

    @get:Input
    abstract val variantName: Property<String>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun stripMetadata() {
        val enabled = removeEnabled.getOrElse(true)
        val prefixes = packagePrefixes.getOrElse(emptySet())
            .map { it.trim().trimEnd('.') }
            .filter { it.isNotEmpty() }
            .distinct()
        val variant = variantName.get()
        val removed = mutableListOf<RemovedClass>()
        val report = when {
            !enabled -> {
                writeOutput(emptyList(), null)
                RemovalReport.disabled(variant)
            }
            prefixes.isEmpty() -> {
                writeOutput(emptyList(), null)
                RemovalReport.noPrefixes(variant)
            }
            else -> {
                val classCount = writeOutput(prefixes, removed)
                RemovalReport.format(variant, prefixes, classCount, removed)
            }
        }
        val removedCount = if (enabled && prefixes.isNotEmpty()) removed.size else 0
        logger.lifecycle(
            "[metaRemove] classes variant=$variant, enable=$enabled, prefixes=${prefixes.size}, removed=$removedCount"
        )
        val file = reportFile.get().asFile
        file.parentFile?.mkdirs()
        file.writeText(report, Charsets.UTF_8)
    }

    private fun writeOutput(prefixes: List<String>, removed: MutableList<RemovedClass>?): Int {
        val outFile = output.get().asFile
        outFile.parentFile?.mkdirs()
        val seen = HashSet<String>()
        val services = LinkedHashMap<String, ByteArray>()
        var classes = 0
        JarOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { jar ->
            forEachEntry { path, bytes ->
                if (path.startsWith("META-INF/services/")) {
                    services[path] = concat(services[path], bytes)
                    return@forEachEntry
                }
                if (!seen.add(path)) return@forEachEntry
                val content = if (path.endsWith(".class")) {
                    classes++
                    if (removed != null) rewriteClass(path, bytes, prefixes, removed) else bytes
                } else {
                    bytes
                }
                writeEntry(jar, path, content)
            }
            for ((path, bytes) in services) {
                if (seen.add(path)) writeEntry(jar, path, bytes)
            }
        }
        return classes
    }

    private fun rewriteClass(
        path: String,
        bytes: ByteArray,
        prefixes: List<String>,
        removed: MutableList<RemovedClass>
    ): ByteArray {
        try {
            val result = DebugMetadataStripper.strip(bytes, prefixes) ?: return bytes
            removed += result.removed
            return result.bytes
        } catch (failure: RuntimeException) {
            throw GradleException("metaRemove 无法解析 class：$path", failure)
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
        val entry = JarEntry(path)
        entry.time = 0L
        jar.putNextEntry(entry)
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
