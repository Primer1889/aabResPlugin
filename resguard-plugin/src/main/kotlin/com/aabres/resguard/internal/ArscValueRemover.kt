package com.aabres.resguard.internal

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 从 `resources.arsc` 里删掉命中正则的文件型配置值。
 *
 * 一个资源（如 `ic_launcher`）在不同密度 / API 上各有一条 [ResTable_type] 记录。
 * 只把命中的那条标成 NO_ENTRY，其它配置、条目名和数值 ID 保持原样。
 * 字符串池里的路径留着，避免改写下标。运行时遇到 NO_ENTRY 会回退到更不具体的配置。
 *
 * 稀疏表（FLAG_SPARSE）需要缩短索引并修正 chunk / package / table 的 size。
 * 普通偏移表只把对应槽写成 NO_ENTRY，chunk 大小不变。
 */
internal object ArscValueRemover {

    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_TABLE_PACKAGE_TYPE = 0x0200
    private const val RES_TABLE_TYPE_TYPE = 0x0201

    private const val TYPE_STRING = 0x03
    private const val TYPE_FLAG_SPARSE = 0x01
    private const val TYPE_FLAG_OFFSET16 = 0x02
    private const val ENTRY_FLAG_COMPLEX = 0x0001
    private const val ENTRY_FLAG_COMPACT = 0x0008

    private const val NO_ENTRY = -1
    private const val NO_ENTRY_U16 = 0xFFFF
    private const val PKG_HEADER_SIZE_MIN = 288

    data class Result(
        val bytes: ByteArray,
        val removedPaths: List<String>
    )

    fun remove(arsc: ByteArray, matcher: ArscRemoveMatcher): Result? {
        if (!matcher.enabled) return null
        val table = ArscRewriter.readTableGlobalStrings(arsc) ?: return null
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        val removed = LinkedHashSet<String>()
        val chunks = ArrayList<ByteArray>()
        var changed = false
        var pos = table.tableHeaderSize + table.poolChunkSize
        while (pos < table.tableSize) {
            if (pos + 8 > table.tableSize) {
                chunks += arsc.copyOfRange(pos, table.tableSize)
                break
            }
            val chunkType = buf.getShort(pos).toInt() and 0xFFFF
            val chunkSize = buf.getInt(pos + 4)
            if (chunkSize < 8 || pos + chunkSize > table.tableSize) {
                chunks += arsc.copyOfRange(pos, table.tableSize)
                break
            }
            if (chunkType == RES_TABLE_PACKAGE_TYPE) {
                val rebuilt = removeInPackage(
                    arsc, pos, chunkSize, table.strings, matcher, removed
                )
                if (rebuilt != null) {
                    changed = true
                    chunks += rebuilt
                } else {
                    chunks += arsc.copyOfRange(pos, pos + chunkSize)
                }
            } else {
                chunks += arsc.copyOfRange(pos, pos + chunkSize)
            }
            pos += chunkSize
        }
        if (!changed) return null

        val prefixLen = table.tableHeaderSize + table.poolChunkSize
        val newSize = prefixLen + chunks.sumOf { it.size }
        val out = ByteArray(newSize)
        System.arraycopy(arsc, 0, out, 0, prefixLen)
        ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).putInt(4, newSize)
        var offset = prefixLen
        for (chunk in chunks) {
            System.arraycopy(chunk, 0, out, offset, chunk.size)
            offset += chunk.size
        }
        return Result(out, removed.toList())
    }

    private fun removeInPackage(
        arsc: ByteArray,
        pkgStart: Int,
        pkgSize: Int,
        valueStrings: List<String>,
        matcher: ArscRemoveMatcher,
        removed: MutableSet<String>
    ): ByteArray? {
        if (packageChunkOutOfRange(arsc, pkgStart, pkgSize)) return null
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        val pkgHeaderSize = buf.getShort(pkgStart + 2).toInt() and 0xFFFF
        if (pkgHeaderSize < PKG_HEADER_SIZE_MIN || pkgHeaderSize > pkgSize) return null
        val keyStringsOff = buf.getInt(pkgStart + 276)
        val typeStringsOff = buf.getInt(pkgStart + 268)
        if (typeStringsOff <= 0 || keyStringsOff <= typeStringsOff || keyStringsOff >= pkgSize) return null
        val keyPoolPos = pkgStart + keyStringsOff
        if (keyPoolPos + 8 > pkgStart + pkgSize) return null
        val keyPoolType = buf.getShort(keyPoolPos).toInt() and 0xFFFF
        val keyPoolSize = buf.getInt(keyPoolPos + 4)
        if (keyPoolType != RES_STRING_POOL_TYPE || keyPoolSize < 28 || keyStringsOff + keyPoolSize > pkgSize) {
            return null
        }

        val restStart = pkgStart + keyStringsOff + keyPoolSize
        val restEnd = pkgStart + pkgSize
        val pieces = ArrayList<ByteArray>()
        var changed = false
        var pos = restStart
        while (pos + 8 <= restEnd) {
            val chunkType = buf.getShort(pos).toInt() and 0xFFFF
            val chunkSize = buf.getInt(pos + 4)
            if (chunkSize < 8 || pos + chunkSize > restEnd) {
                pieces += arsc.copyOfRange(pos, restEnd)
                pos = restEnd
                break
            }
            if (chunkType == RES_TABLE_TYPE_TYPE) {
                val edit = removeInTypeChunk(
                    arsc.copyOfRange(pos, pos + chunkSize),
                    valueStrings,
                    matcher
                )
                if (edit != null) {
                    changed = true
                    removed += edit.paths
                    pieces += edit.bytes
                } else {
                    pieces += arsc.copyOfRange(pos, pos + chunkSize)
                }
            } else {
                pieces += arsc.copyOfRange(pos, pos + chunkSize)
            }
            pos += chunkSize
        }
        if (pos < restEnd) pieces += arsc.copyOfRange(pos, restEnd)
        if (!changed) return null

        val prefixLen = restStart - pkgStart
        val rest = concat(pieces)
        val newPkg = ByteArray(prefixLen + rest.size)
        System.arraycopy(arsc, pkgStart, newPkg, 0, prefixLen)
        System.arraycopy(rest, 0, newPkg, prefixLen, rest.size)
        ByteBuffer.wrap(newPkg).order(ByteOrder.LITTLE_ENDIAN).putInt(4, newPkg.size)
        return newPkg
    }

    private fun packageChunkOutOfRange(arsc: ByteArray, pkgStart: Int, pkgSize: Int): Boolean {
        return pkgStart < 0 || pkgSize < PKG_HEADER_SIZE_MIN || pkgStart + pkgSize > arsc.size
    }

    private class TypeEdit(val bytes: ByteArray, val paths: List<String>)

    private fun removeInTypeChunk(
        chunk: ByteArray,
        valueStrings: List<String>,
        matcher: ArscRemoveMatcher
    ): TypeEdit? {
        if (chunk.size < 20) return null
        val buf = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        if ((buf.getShort(0).toInt() and 0xFFFF) != RES_TABLE_TYPE_TYPE) return null
        val headerSize = buf.getShort(2).toInt() and 0xFFFF
        val chunkSize = buf.getInt(4)
        if (chunkSize != chunk.size || headerSize < 20 || headerSize > chunk.size) return null
        val flags = buf.get(9).toInt() and 0xFF
        val entryCount = buf.getInt(12)
        val entriesStart = buf.getInt(16)
        if (entryCount < 0 || entryCount > 1_000_000 || entriesStart < headerSize || entriesStart > chunk.size) {
            return null
        }
        val sparse = (flags and TYPE_FLAG_SPARSE) != 0
        val offset16 = (flags and TYPE_FLAG_OFFSET16) != 0
        if (sparse && offset16) return null
        val indexBytes = entryCount.toLong() * if (sparse || !offset16) 4 else 2
        if (headerSize.toLong() + indexBytes > entriesStart) return null

        return if (sparse) {
            removeSparse(chunk, headerSize, entryCount, entriesStart, valueStrings, matcher)
        } else {
            removeDense(chunk, headerSize, entryCount, entriesStart, offset16, valueStrings, matcher)
        }
    }

    private fun removeDense(
        chunk: ByteArray,
        headerSize: Int,
        entryCount: Int,
        entriesStart: Int,
        offset16: Boolean,
        valueStrings: List<String>,
        matcher: ArscRemoveMatcher
    ): TypeEdit? {
        val buf = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        val out = chunk.copyOf()
        val outBuf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        val dropped = LinkedHashSet<String>()
        for (index in 0 until entryCount) {
            val entryOffset = readDenseOffset(buf, headerSize, index, offset16)
            if (entryOffset == NO_ENTRY) continue
            val path = filePath(chunk, entriesStart, entryOffset, valueStrings) ?: continue
            if (!matcher.matchesResourcePath(path)) continue
            if (offset16) {
                outBuf.putShort(headerSize + index * 2, NO_ENTRY_U16.toShort())
            } else {
                outBuf.putInt(headerSize + index * 4, NO_ENTRY)
            }
            dropped += normalizeResPath(path)
        }
        if (dropped.isEmpty()) return null
        return TypeEdit(out, dropped.toList())
    }

    private fun removeSparse(
        chunk: ByteArray,
        headerSize: Int,
        entryCount: Int,
        entriesStart: Int,
        valueStrings: List<String>,
        matcher: ArscRemoveMatcher
    ): TypeEdit? {
        val buf = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        val kept = ArrayList<Pair<Int, Int>>(entryCount)
        val dropped = LinkedHashSet<String>()
        for (index in 0 until entryCount) {
            val recordPos = headerSize + index * 4
            val entryIndex = buf.getShort(recordPos).toInt() and 0xFFFF
            val offsetDiv4 = buf.getShort(recordPos + 2).toInt() and 0xFFFF
            val path = filePath(chunk, entriesStart, offsetDiv4 * 4, valueStrings)
            if (path != null && matcher.matchesResourcePath(path)) {
                dropped += normalizeResPath(path)
            } else {
                kept += entryIndex to offsetDiv4
            }
        }
        if (dropped.isEmpty()) return null

        val removedCount = entryCount - kept.size
        val delta = removedCount * 4
        val oldIndexEnd = headerSize + entryCount * 4
        val padding = entriesStart - oldIndexEnd
        if (padding < 0 || entriesStart < delta) return null
        val newEntriesStart = entriesStart - delta
        val newSize = chunk.size - delta
        if (newEntriesStart < headerSize + kept.size * 4 || newSize < newEntriesStart) return null

        val out = ByteBuffer.allocate(newSize).order(ByteOrder.LITTLE_ENDIAN)
        out.put(chunk, 0, headerSize)
        out.putInt(4, newSize)
        out.putInt(12, kept.size)
        out.putInt(16, newEntriesStart)
        for ((entryIndex, offsetDiv4) in kept) {
            out.putShort(entryIndex.toShort())
            out.putShort(offsetDiv4.toShort())
        }
        repeat(padding) { out.put(0) }
        out.put(chunk, entriesStart, chunk.size - entriesStart)
        check(out.position() == newSize) { "ResTable_type 稀疏索引重建后大小不一致" }
        return TypeEdit(out.array(), dropped.toList())
    }

    private fun readDenseOffset(buf: ByteBuffer, headerSize: Int, index: Int, offset16: Boolean): Int {
        return if (offset16) {
            val stored = buf.getShort(headerSize + index * 2).toInt() and 0xFFFF
            if (stored == NO_ENTRY_U16) NO_ENTRY else stored * 4
        } else {
            buf.getInt(headerSize + index * 4)
        }
    }

    /** 简单文件型 entry 的路径。复杂值、紧凑 entry、非字符串值返回 null，调用方保留原样。 */
    private fun filePath(chunk: ByteArray, entriesStart: Int, entryOffset: Int, valueStrings: List<String>): String? {
        if (entryOffset < 0) return null
        val entryPos = entriesStart + entryOffset
        if (entryPos < entriesStart || entryPos + 8 > chunk.size) return null
        val buf = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        val entrySize = buf.getShort(entryPos).toInt() and 0xFFFF
        val entryFlags = buf.getShort(entryPos + 2).toInt() and 0xFFFF
        if ((entryFlags and ENTRY_FLAG_COMPACT) != 0 || (entryFlags and ENTRY_FLAG_COMPLEX) != 0) return null
        if (entrySize < 8) return null
        val valuePos = entryPos + entrySize
        if (valuePos < entryPos || valuePos + 8 > chunk.size) return null
        val valueType = chunk[valuePos + 3].toInt() and 0xFF
        if (valueType != TYPE_STRING) return null
        val stringIndex = buf.getInt(valuePos + 4)
        if (stringIndex < 0 || stringIndex >= valueStrings.size) return null
        return valueStrings[stringIndex]
    }

    private fun normalizeResPath(path: String): String = path.replace('\\', '/').trimStart('/')

    private fun concat(pieces: List<ByteArray>): ByteArray {
        val out = ByteArray(pieces.sumOf { it.size })
        var offset = 0
        for (piece in pieces) {
            System.arraycopy(piece, 0, out, offset, piece.size)
            offset += piece.size
        }
        return out
    }
}
