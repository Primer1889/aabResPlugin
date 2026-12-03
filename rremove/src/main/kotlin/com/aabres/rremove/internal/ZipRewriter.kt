package com.aabres.rremove.internal

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * 替换 zip 里的条目，并按 zipalign 重新对齐未压缩数据。
 *
 * dex、resources.arsc 按 4 字节对齐。.so 沿用包里原来的 4KB 或 16KB 对齐。
 * 回写时丢掉 META-INF 里的旧 JAR 签名，由调用方重新签名。
 */
internal object ZipRewriter {

    private val DEX_ENTRY = Regex("(?:^|.*/)classes\\d*\\.dex$")
    private const val LOCAL_SIG = 0x04034b50L
    private const val CENTRAL_SIG = 0x02014b50L
    private const val EOCD_SIG = 0x06054b50L
    private const val UTF8_FLAG = 0x0800

    fun isDexEntry(name: String): Boolean = DEX_ENTRY.matches(normalize(name))

    fun rewrite(input: File, output: File, replacements: Map<String, ByteArray>) {
        output.parentFile?.mkdirs()
        val normalized = replacements.mapKeys { normalize(it.key) }
        val soOffsets = readStoredDataOffsets(input)
        val tmp = File(output.parentFile, output.name + ".rremove-tmp")
        if (tmp.exists()) tmp.delete()
        try {
            ZipFile(input).use { zip ->
                BufferedOutputStream(FileOutputStream(tmp)).use { buffered ->
                    val out = CountingOutputStream(buffered)
                    val central = ArrayList<CentralEntry>()
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val name = normalize(entry.name)
                        if (name.isEmpty() || isJarSignature(name)) continue
                        val directory = entry.isDirectory || name.endsWith("/")
                        val uncompressed = when {
                            directory -> ByteArray(0)
                            normalized.containsKey(name) -> normalized.getValue(name)
                            else -> zip.getInputStream(entry).use { it.readBytes() }
                        }
                        val store = directory || shouldStore(name, entry.method)
                        val payload = if (store) uncompressed else deflate(uncompressed)
                        val alignment = when {
                            !store || directory -> 1
                            name.endsWith(".so") -> soAlignment(soOffsets[name] ?: -1L)
                            else -> 4
                        }
                        writeLocal(
                            out = out,
                            central = central,
                            name = name,
                            store = store,
                            crc = crc32(uncompressed),
                            uncompressedSize = uncompressed.size.toLong(),
                            payload = payload,
                            alignment = alignment
                        )
                    }
                    if (central.size > 0xFFFF) {
                        throw IllegalStateException("包内条目超过 65535，当前回写不支持 ZIP64")
                    }
                    writeCentralDirectory(out, central)
                }
            }
            if (output.exists() && !output.delete()) {
                throw IllegalStateException("无法覆盖 ${output.absolutePath}")
            }
            if (!tmp.renameTo(output)) {
                tmp.copyTo(output, overwrite = true)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun shouldStore(name: String, method: Int): Boolean {
        if (isDexEntry(name) || name.endsWith(".so") || isResourcesArsc(name)) return true
        return method == ZipEntry.STORED
    }

    private fun isResourcesArsc(name: String): Boolean {
        return name == "resources.arsc" || name.endsWith("/resources.arsc")
    }

    private fun soAlignment(originalDataOffset: Long): Int {
        if (originalDataOffset > 0L && originalDataOffset % 16384L == 0L) return 16384
        return 4096
    }

    private fun writeLocal(
        out: CountingOutputStream,
        central: MutableList<CentralEntry>,
        name: String,
        store: Boolean,
        crc: Long,
        uncompressedSize: Long,
        payload: ByteArray,
        alignment: Int
    ) {
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val localOffset = out.count
        val base = localOffset + 30 + nameBytes.size
        val padding = if (alignment <= 1) {
            0
        } else {
            val remainder = (base % alignment).toInt()
            if (remainder == 0) 0 else alignment - remainder
        }
        val compSize = payload.size.toLong()
        if (compSize > 0xFFFFFFFFL || uncompressedSize > 0xFFFFFFFFL || localOffset > 0xFFFFFFFFL) {
            throw IllegalStateException("包体超过 ZIP32 上限，无法回写: $name")
        }
        val method = if (store) ZipEntry.STORED else ZipEntry.DEFLATED
        val version = if (store) 10 else 20
        writeU32(out, LOCAL_SIG)
        writeU16(out, version)
        writeU16(out, UTF8_FLAG)
        writeU16(out, method)
        writeU16(out, 0)
        writeU16(out, 0)
        writeU32(out, crc)
        writeU32(out, compSize)
        writeU32(out, uncompressedSize)
        writeU16(out, nameBytes.size)
        writeU16(out, padding)
        out.write(nameBytes)
        if (padding > 0) out.write(ByteArray(padding))
        out.write(payload)
        central += CentralEntry(
            name = nameBytes,
            method = method,
            crc = crc,
            compSize = compSize,
            uncompSize = uncompressedSize,
            localOffset = localOffset,
            version = version
        )
    }

    private fun writeCentralDirectory(out: CountingOutputStream, central: List<CentralEntry>) {
        val cdOffset = out.count
        for (entry in central) {
            writeU32(out, CENTRAL_SIG)
            writeU16(out, 20)
            writeU16(out, entry.version)
            writeU16(out, UTF8_FLAG)
            writeU16(out, entry.method)
            writeU16(out, 0)
            writeU16(out, 0)
            writeU32(out, entry.crc)
            writeU32(out, entry.compSize)
            writeU32(out, entry.uncompSize)
            writeU16(out, entry.name.size)
            writeU16(out, 0)
            writeU16(out, 0)
            writeU16(out, 0)
            writeU16(out, 0)
            writeU32(out, 0)
            writeU32(out, entry.localOffset)
            out.write(entry.name)
        }
        val cdSize = out.count - cdOffset
        if (cdOffset > 0xFFFFFFFFL || cdSize > 0xFFFFFFFFL) {
            throw IllegalStateException("包体超过 ZIP32 上限，无法回写中央目录")
        }
        writeU32(out, EOCD_SIG)
        writeU16(out, 0)
        writeU16(out, 0)
        writeU16(out, central.size)
        writeU16(out, central.size)
        writeU32(out, cdSize)
        writeU32(out, cdOffset)
        writeU16(out, 0)
    }

    /** 只用来判断 .so 原来是 4KB 对齐还是 16KB 对齐。读失败时退回 4KB。 */
    private fun readStoredDataOffsets(file: File): Map<String, Long> {
        return try {
            val offsets = HashMap<String, Long>()
            RandomAccessFile(file, "r").use { raf ->
                while (raf.filePointer + 4 <= raf.length()) {
                    val sig = readU32(raf)
                    if (sig != LOCAL_SIG) break
                    readU16(raf)
                    val flags = readU16(raf)
                    val method = readU16(raf)
                    readU16(raf)
                    readU16(raf)
                    readU32(raf)
                    val compSize = readU32(raf)
                    val uncompSize = readU32(raf)
                    val nameLen = readU16(raf)
                    val extraLen = readU16(raf)
                    val nameBytes = ByteArray(nameLen)
                    raf.readFully(nameBytes)
                    if (extraLen > 0) raf.seek(raf.filePointer + extraLen)
                    val dataOffset = raf.filePointer
                    val name = nameBytes.toString(Charsets.UTF_8)
                    if (method == ZipEntry.STORED) offsets[normalize(name)] = dataOffset
                    val skip = when {
                        compSize != 0L && compSize != 0xFFFFFFFFL -> compSize
                        method == ZipEntry.STORED && uncompSize != 0xFFFFFFFFL -> uncompSize
                        else -> return offsets
                    }
                    raf.seek(dataOffset + skip)
                    if ((flags and 8) != 0) {
                        val maybe = readU32(raf)
                        if (maybe != 0x08074b50L) {
                            raf.seek(raf.filePointer + 8)
                        } else {
                            raf.seek(raf.filePointer + 12)
                        }
                    }
                }
            }
            offsets
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun deflate(data: ByteArray): ByteArray {
        // ZIP 的 method 8 是 raw deflate，不能带 zlib 头。
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        try {
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream(data.size / 2 + 64)
            val buf = ByteArray(8192)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) out.write(buf, 0, n)
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun crc32(data: ByteArray): Long {
        val crc = CRC32()
        crc.update(data)
        return crc.value
    }

    private fun isJarSignature(name: String): Boolean {
        if (!name.startsWith("META-INF/")) return false
        if (name.indexOf('/', "META-INF/".length) >= 0) return false
        val file = name.substring("META-INF/".length).uppercase()
        return file == "MANIFEST.MF" ||
            file.endsWith(".SF") ||
            file.endsWith(".RSA") ||
            file.endsWith(".DSA") ||
            file.endsWith(".EC")
    }

    private fun normalize(name: String): String = name.replace('\\', '/').trimStart('/')

    private fun readU16(raf: RandomAccessFile): Int {
        val b0 = raf.read()
        val b1 = raf.read()
        if (b1 < 0) throw java.io.EOFException()
        return b0 or (b1 shl 8)
    }

    private fun readU32(raf: RandomAccessFile): Long {
        val v = readU16(raf).toLong() or (readU16(raf).toLong() shl 16)
        return v and 0xffffffffL
    }

    private fun writeU16(out: OutputStream, value: Int) {
        out.write(value and 0xff)
        out.write((value shr 8) and 0xff)
    }

    private fun writeU32(out: OutputStream, value: Long) {
        writeU16(out, value.toInt())
        writeU16(out, (value shr 16).toInt())
    }

    private class CentralEntry(
        val name: ByteArray,
        val method: Int,
        val crc: Long,
        val compSize: Long,
        val uncompSize: Long,
        val localOffset: Long,
        val version: Int
    )

    private class CountingOutputStream(private val out: OutputStream) : OutputStream() {
        var count: Long = 0
            private set

        override fun write(b: Int) {
            out.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len == 0) return
            out.write(b, off, len)
            count += len
        }

        override fun flush() {
            out.flush()
        }
    }
}
