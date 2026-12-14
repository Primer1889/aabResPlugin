package com.aabres.resguard.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 文件型资源在 ZIP 改名后，resources.arsc 的 entry Name 跟着新文件名走，type 保持原名（与 AAB 一致）。
 * 全局值池路径会先被替换；判断是否混淆时若误用新路径，Name 会保持原名，JADX 能完整还原。
 */
class ArscFileEntryRewriteTest {

    @Test
    fun fileEntryNameFollowsObfuscatedZipPathAndTypeStays() {
        val oldPath = "res/drawable/tooltip_frame_dark.xml"
        val newPath = "res/mns/niiy.xml"
        val arsc = minimalArsc(
            valueStrings = listOf(oldPath),
            types = listOf("drawable"),
            keys = listOf("tooltip_frame_dark"),
            typeChunks = listOf(typeChunk(typeId = 1, entries = listOf(fileEntry(key = 0, stringIndex = 0))))
        )

        val result = ArscRewriter.rewrite(
            arsc,
            mapOf(oldPath to newPath)
        )
        assertNotNull(result)
        val rewritten = result!!
        assertEquals("drawable/niiy", rewritten.nameMapping["drawable/tooltip_frame_dark"])
        assertTrue(rewritten.keyChanged > 0)
        assertEquals(0, rewritten.typeChanged)
        assertTrue(rewritten.resourceIdRemap.isEmpty())

        val table = parseTable(rewritten.bytes)
        assertEquals(listOf(newPath), table.valueStrings)
        assertEquals(listOf("drawable"), table.types)
        assertEquals(listOf("niiy"), table.keys)
        assertEquals(listOf("niiy"), table.entryNames(typeName = "drawable"))
        assertFalse(containsUtf16(rewritten.bytes, "tooltip_frame_dark"))
    }

    @Test
    fun whitelistFileKeepsOriginalNameOnOriginalType() {
        val mapped = "res/drawable/tooltip_frame_dark.xml"
        val kept = "res/drawable/keep.png"
        val arsc = minimalArsc(
            valueStrings = listOf(mapped, kept),
            types = listOf("drawable"),
            keys = listOf("tooltip_frame_dark", "keep"),
            typeChunks = listOf(
                typeChunk(
                    typeId = 1,
                    entries = listOf(
                        fileEntry(key = 0, stringIndex = 0),
                        fileEntry(key = 1, stringIndex = 1)
                    )
                )
            )
        )

        val result = ArscRewriter.rewrite(arsc, mapOf(mapped to "res/mns/niiy.xml"))
        assertNotNull(result)
        val rewritten = result!!
        assertEquals("drawable/niiy", rewritten.nameMapping["drawable/tooltip_frame_dark"])
        assertFalse(rewritten.nameMapping.containsKey("drawable/keep"))

        val table = parseTable(rewritten.bytes)
        assertEquals(listOf("drawable"), table.types)
        assertEquals(listOf("niiy", "keep"), table.entryNames(typeName = "drawable"))
        assertTrue(rewritten.resourceIdRemap.isEmpty())
        assertTrue(table.valueStrings.contains("res/mns/niiy.xml"))
        assertTrue(table.valueStrings.contains(kept))
        assertFalse(containsUtf16(rewritten.bytes, "tooltip_frame_dark"))
    }

    private data class Table(
        val valueStrings: List<String>,
        val types: List<String>,
        val keys: List<String>,
        val namesByType: Map<String, List<String>>
    ) {
        fun entryNames(typeName: String): List<String> = namesByType[typeName].orEmpty()
    }

    private fun parseTable(arsc: ByteArray): Table {
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        val tableHeader = buf.getShort(2).toInt() and 0xFFFF
        val (globalSize, valueStrings) = readPool(arsc, tableHeader)
        val pkgStart = tableHeader + globalSize
        val typeStringsOff = buf.getInt(pkgStart + 268)
        val keyStringsOff = buf.getInt(pkgStart + 276)
        val (_, types) = readPool(arsc, pkgStart + typeStringsOff)
        val (keyPoolSize, keys) = readPool(arsc, pkgStart + keyStringsOff)
        val restStart = pkgStart + keyStringsOff + keyPoolSize
        val restEnd = pkgStart + buf.getInt(pkgStart + 4)
        val namesByType = LinkedHashMap<String, MutableList<String>>()
        var pos = restStart
        while (pos + 8 <= restEnd) {
            val cType = buf.getShort(pos).toInt() and 0xFFFF
            val cSize = buf.getInt(pos + 4)
            if (cSize < 8 || pos + cSize > restEnd) break
            if (cType == 0x0201 && cSize >= 20) {
                val typeId = arsc[pos + 8].toInt() and 0xFF
                val typeName = types.getOrNull(typeId - 1) ?: ""
                val headerSize = buf.getShort(pos + 2).toInt() and 0xFFFF
                val entryCount = buf.getInt(pos + 12)
                val entriesStart = buf.getInt(pos + 16)
                val names = namesByType.getOrPut(typeName) { ArrayList() }
                for (i in 0 until entryCount) {
                    val off = buf.getInt(pos + headerSize + i * 4)
                    if (off == -1) continue
                    val key = buf.getInt(pos + entriesStart + off + 4)
                    names += keys.getOrElse(key) { "" }
                }
            }
            pos += cSize
        }
        return Table(valueStrings, types, keys, namesByType)
    }

    private fun readPool(arsc: ByteArray, start: Int): Pair<Int, List<String>> {
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        val headerSize = buf.getShort(start + 2).toInt() and 0xFFFF
        val chunkSize = buf.getInt(start + 4)
        val stringCount = buf.getInt(start + 8)
        val stringsStart = buf.getInt(start + 20)
        val strings = List(stringCount) { i ->
            val off = buf.getInt(start + headerSize + i * 4)
            readUtf16(arsc, start + stringsStart + off)
        }
        return chunkSize to strings
    }

    private fun readUtf16(src: ByteArray, start: Int): String {
        val len = (src[start].toInt() and 0xFF) or ((src[start + 1].toInt() and 0xFF) shl 8)
        return String(src, start + 2, len * 2, Charsets.UTF_16LE)
    }

    private fun containsUtf16(bytes: ByteArray, text: String): Boolean {
        val needle = text.toByteArray(Charsets.UTF_16LE)
        if (needle.isEmpty() || needle.size > bytes.size) return false
        for (i in 0..bytes.size - needle.size) {
            if (bytes.copyOfRange(i, i + needle.size).contentEquals(needle)) return true
        }
        return false
    }

    private fun minimalArsc(
        valueStrings: List<String>,
        types: List<String>,
        keys: List<String>,
        typeChunks: List<ByteArray>
    ): ByteArray {
        val global = utf16Pool(valueStrings)
        val typePool = utf16Pool(types)
        val keyPool = utf16Pool(keys)
        val rest = typeChunks.fold(ByteArray(0)) { acc, chunk -> acc + chunk }
        val pkgSize = 288 + typePool.size + keyPool.size + rest.size
        val pkg = ByteBuffer.allocate(pkgSize).order(ByteOrder.LITTLE_ENDIAN)
        pkg.putShort(0x0200)
        pkg.putShort(288)
        pkg.putInt(pkgSize)
        pkg.putInt(0x7f)
        pkg.position(12)
        pkg.put("app".toByteArray(Charsets.UTF_16LE))
        pkg.position(268)
        pkg.putInt(288)
        pkg.putInt(0)
        pkg.putInt(288 + typePool.size)
        pkg.putInt(0)
        pkg.putInt(0)
        pkg.put(typePool)
        pkg.put(keyPool)
        pkg.put(rest)

        val tableSize = 12 + global.size + pkgSize
        val table = ByteBuffer.allocate(tableSize).order(ByteOrder.LITTLE_ENDIAN)
        table.putShort(0x0002)
        table.putShort(12)
        table.putInt(tableSize)
        table.putInt(1)
        table.put(global)
        table.put(pkg.array())
        return table.array()
    }

    private fun typeChunk(typeId: Int, entries: List<ByteArray>): ByteArray {
        val headerSize = 20
        val entriesStart = headerSize + entries.size * 4
        var cursor = 0
        val offsets = entries.map { entry ->
            val off = cursor
            cursor += entry.size
            off
        }
        val buf = ByteBuffer.allocate(entriesStart + cursor).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0x0201)
        buf.putShort(headerSize.toShort())
        buf.putInt(buf.capacity())
        buf.put(typeId.toByte())
        buf.put(0)
        buf.putShort(0)
        buf.putInt(entries.size)
        buf.putInt(entriesStart)
        offsets.forEach { buf.putInt(it) }
        entries.forEach { buf.put(it) }
        return buf.array()
    }

    /** ResTable_entry + Res_value(TYPE_STRING)，data 指向全局值池里的文件路径。 */
    private fun fileEntry(key: Int, stringIndex: Int): ByteArray {
        val buf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(8)
        buf.putShort(0)
        buf.putInt(key)
        buf.putShort(8)
        buf.put(0)
        buf.put(0x03)
        buf.putInt(stringIndex)
        return buf.array()
    }

    private fun utf16Pool(strings: List<String>): ByteArray {
        val encoded = strings.map { text ->
            val chars = text.toByteArray(Charsets.UTF_16LE)
            ByteBuffer.allocate(2 + chars.size + 2).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(text.length.toShort())
                put(chars)
                putShort(0)
            }.array()
        }
        val headerSize = 28
        var block = 0
        val offsets = encoded.map { bytes ->
            val off = block
            block += bytes.size
            off
        }
        val pad = (4 - block % 4) % 4
        val stringsStart = headerSize + strings.size * 4
        val chunkSize = stringsStart + block + pad
        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0x0001)
        buf.putShort(headerSize.toShort())
        buf.putInt(chunkSize)
        buf.putInt(strings.size)
        buf.putInt(0)
        buf.putInt(0)
        buf.putInt(stringsStart)
        buf.putInt(0)
        offsets.forEach { buf.putInt(it) }
        encoded.forEach { buf.put(it) }
        repeat(pad) { buf.put(0) }
        return buf.array()
    }
}
