package com.aabres.resguard.internal

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 同一 typeId 混有已混淆与白名单文件型资源时拆分 type/typeSpec chunk。
 */
internal object ArscPackageTypeSplitter {

    private const val RES_TABLE_TYPE_SPEC_TYPE = 0x0202
    private const val RES_TABLE_TYPE_TYPE = 0x0201

    private const val TYPE_FLAG_SPARSE = 0x01
    private const val TYPE_FLAG_OFFSET16 = 0x02
    private const val ENTRY_FLAG_COMPLEX = 0x0001
    private const val ENTRY_FLAG_COMPACT = 0x0008
    private const val TYPE_STRING = 0x03
    private const val NO_ENTRY_U32 = -1
    private const val NO_ENTRY_U16 = 0xFFFF

    fun allocateTypeId(typePool: MutableList<String>, typeName: String): Int {
        val existing = typePool.indexOf(typeName)
        if (existing >= 0) return existing + 1
        typePool.add(typeName)
        return typePool.size
    }

    /** 扫描 TYPE chunk，收集白名单 entry 下标（按 key 判定）。 */
    fun collectWhitelistEntryIndices(
        arsc: ByteArray,
        restStart: Int,
        restEnd: Int,
        typeId: Int,
        keysToRename: Set<Int>,
        keyPaths: Map<Int, Set<String>>
    ): Set<Int> {
        val result = HashSet<Int>()
        var pos = restStart
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        while (pos + 8 <= restEnd) {
            val cType = buf.getShort(pos).toInt() and 0xFFFF
            val cSize = buf.getInt(pos + 4)
            if (cSize <= 0 || pos + cSize > restEnd) break
            if (cType == RES_TABLE_TYPE_TYPE && (arsc[pos + 8].toInt() and 0xFF) == typeId) {
                result += whitelistIndicesInTypeChunk(arsc, pos, cSize, keysToRename, keyPaths)
            }
            pos += cSize
        }
        return result
    }

    fun rebuildBodyChunks(
        arsc: ByteArray,
        restStart: Int,
        restEnd: Int,
        mixedTypePlans: Map<Int, Int>,
        keysToRename: Set<Int>,
        keyPaths: Map<Int, Set<String>>,
        packageId: Int
    ): Pair<List<ByteArray>, Map<Int, Int>> {
        if (mixedTypePlans.isEmpty()) {
            return listOf(arsc.copyOfRange(restStart, restEnd)) to emptyMap()
        }

        val wlIndicesByTypeId = mixedTypePlans.mapValues { (typeId, _) ->
            collectWhitelistEntryIndices(arsc, restStart, restEnd, typeId, keysToRename, keyPaths)
        }

        val idRemap = LinkedHashMap<Int, Int>()
        val out = ArrayList<ByteArray>()
        var pos = restStart
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)

        while (pos + 8 <= restEnd) {
            val cType = buf.getShort(pos).toInt() and 0xFFFF
            val cSize = buf.getInt(pos + 4)
            if (cSize <= 0 || pos + cSize > restEnd) break
            val chunk = arsc.copyOfRange(pos, pos + cSize)
            val typeId = chunk[8].toInt() and 0xFF

            when (cType) {
                RES_TABLE_TYPE_SPEC_TYPE -> {
                    val wlTypeId = mixedTypePlans[typeId]
                    if (wlTypeId != null) {
                        val wlIndices = wlIndicesByTypeId[typeId] ?: emptySet()
                        val (orig, wl) = splitTypeSpec(chunk, typeId, wlTypeId, wlIndices)
                        out += orig
                        out += wl
                        recordIdRemap(idRemap, packageId, typeId, wlTypeId, wlIndices)
                    } else {
                        out += chunk
                    }
                }
                RES_TABLE_TYPE_TYPE -> {
                    val wlTypeId = mixedTypePlans[typeId]
                    if (wlTypeId != null) {
                        val wlIndices = wlIndicesByTypeId[typeId] ?: emptySet()
                        val (orig, wl) = splitType(chunk, typeId, wlTypeId, wlIndices)
                        out += orig
                        out += wl
                    } else {
                        out += chunk
                    }
                }
                else -> out += chunk
            }
            pos += cSize
        }

        return out to idRemap
    }

    private fun whitelistIndicesInTypeChunk(
        arsc: ByteArray,
        chunkStart: Int,
        chunkSize: Int,
        keysToRename: Set<Int>,
        keyPaths: Map<Int, Set<String>>
    ): Set<Int> {
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        val chunkHeaderSize = buf.getShort(chunkStart + 2).toInt() and 0xFFFF
        val flags = buf.get(chunkStart + 9).toInt() and 0xFF
        val entryCount = buf.getInt(chunkStart + 12)
        val entriesStart = buf.getInt(chunkStart + 16)
        if (entryCount <= 0 || entriesStart <= 0) return emptySet()
        if ((flags and TYPE_FLAG_SPARSE) != 0) return emptySet()

        val offset16 = (flags and TYPE_FLAG_OFFSET16) != 0
        val offsetsStart = chunkStart + chunkHeaderSize
        val result = HashSet<Int>()
        for (i in 0 until entryCount) {
            val off = when {
                offset16 -> {
                    val v = buf.getShort(offsetsStart + i * 2).toInt() and 0xFFFF
                    if (v == NO_ENTRY_U16) NO_ENTRY_U32 else v * 4
                }
                else -> buf.getInt(offsetsStart + i * 4)
            }
            if (off == NO_ENTRY_U32) continue
            val entryPos = chunkStart + entriesStart + off
            if (entryPos + 8 > chunkStart + chunkSize) continue
            val entrySize = buf.getShort(entryPos).toInt() and 0xFFFF
            val entryFlags = buf.getShort(entryPos + 2).toInt() and 0xFFFF
            if ((entryFlags and ENTRY_FLAG_COMPACT) != 0) continue
            if ((entryFlags and ENTRY_FLAG_COMPLEX) != 0) continue
            val key = buf.getInt(entryPos + 4)
            if (key in keyPaths && key !in keysToRename) {
                result += i
            }
        }
        return result
    }

    private fun splitTypeSpec(
        chunk: ByteArray,
        origTypeId: Int,
        wlTypeId: Int,
        wlIndices: Set<Int>
    ): Pair<ByteArray, ByteArray> {
        val buf = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        val headerSize = buf.getShort(2).toInt() and 0xFFFF
        val entryCount = buf.getInt(12)
        val flagsStart = headerSize

        val orig = chunk.copyOf()
        val wl = chunk.copyOf()
        ByteBuffer.wrap(orig).order(ByteOrder.LITTLE_ENDIAN).put(8, origTypeId.toByte())
        ByteBuffer.wrap(wl).order(ByteOrder.LITTLE_ENDIAN).put(8, wlTypeId.toByte())

        val ob = ByteBuffer.wrap(orig).order(ByteOrder.LITTLE_ENDIAN)
        val wb = ByteBuffer.wrap(wl).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until entryCount) {
            val flag = buf.getInt(flagsStart + i * 4)
            if (i in wlIndices) {
                ob.putInt(flagsStart + i * 4, 0)
                wb.putInt(flagsStart + i * 4, flag)
            } else if (flag != 0) {
                wb.putInt(flagsStart + i * 4, 0)
            }
        }
        return orig to wl
    }

    private fun splitType(
        chunk: ByteArray,
        origTypeId: Int,
        wlTypeId: Int,
        wlIndices: Set<Int>
    ): Pair<ByteArray, ByteArray> {
        val buf = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        val chunkHeaderSize = buf.getShort(2).toInt() and 0xFFFF
        val flags = buf.get(9).toInt() and 0xFF
        val entryCount = buf.getInt(12)
        val entriesStart = buf.getInt(16)
        if ((flags and TYPE_FLAG_SPARSE) != 0) return chunk.copyOf() to chunk.copyOf().also {
            ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).put(8, wlTypeId.toByte())
        }

        val offset16 = (flags and TYPE_FLAG_OFFSET16) != 0
        val offsetsStart = chunkHeaderSize
        val orig = chunk.copyOf()
        val wl = chunk.copyOf()
        ByteBuffer.wrap(orig).order(ByteOrder.LITTLE_ENDIAN).put(8, origTypeId.toByte())
        ByteBuffer.wrap(wl).order(ByteOrder.LITTLE_ENDIAN).put(8, wlTypeId.toByte())

        val ob = ByteBuffer.wrap(orig).order(ByteOrder.LITTLE_ENDIAN)
        val wb = ByteBuffer.wrap(wl).order(ByteOrder.LITTLE_ENDIAN)

        for (i in wlIndices) {
            if (i < 0 || i >= entryCount) continue
            val off = when {
                offset16 -> {
                    val v = buf.getShort(offsetsStart + i * 2).toInt() and 0xFFFF
                    if (v == NO_ENTRY_U16) continue
                    v * 4
                }
                else -> {
                    val v = buf.getInt(offsetsStart + i * 4)
                    if (v == NO_ENTRY_U32) continue
                    v
                }
            }
            if (offset16) {
                ob.putShort(offsetsStart + i * 2, NO_ENTRY_U16.toShort())
                wb.putShort(offsetsStart + i * 2, (off / 4).toShort())
            } else {
                ob.putInt(offsetsStart + i * 4, NO_ENTRY_U32)
                wb.putInt(offsetsStart + i * 4, off)
            }
        }
        return orig to wl
    }

    private fun recordIdRemap(
        idRemap: MutableMap<Int, Int>,
        packageId: Int,
        origTypeId: Int,
        wlTypeId: Int,
        wlIndices: Set<Int>
    ) {
        for (i in wlIndices) {
            val oldId = (packageId shl 24) or (origTypeId shl 16) or i
            val newId = (packageId shl 24) or (wlTypeId shl 16) or i
            idRemap[oldId] = newId
        }
    }
}
