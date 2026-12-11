package com.aabres.resguard.internal

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 只在 dex 的常量位置替换资源 ID：`const` 立即数、fill-array-data、
 * encoded_array / annotation 里的 4 字节 int。
 *
 * 按字节滑动会把 field_id 的 `type_idx + name_idx` 误认成资源 ID。
 * `R` 字段的类型是 `I`（type_idx 很小），name_idx 又常落在 `0x7f****`，
 * 拼起来就是 `0x7fTT00ee`。改掉 name_idx 后 field_ids 不再有序，ART 直接拒绝打开 dex。
 */
internal object DexResourceIdPatcher {

    private const val ENDIAN_CONSTANT = 0x12345678
    private const val MAP_OFF = 52

    private const val TYPE_CODE_ITEM = 0x2001
    private const val TYPE_ANNOTATION_ITEM = 0x2004
    private const val TYPE_ENCODED_ARRAY_ITEM = 0x2005

    private const val VALUE_INT = 0x04
    private const val VALUE_ARRAY = 0x1c
    private const val VALUE_ANNOTATION = 0x1d
    private const val VALUE_NULL = 0x1e
    private const val VALUE_BOOLEAN = 0x1f

    private val INSTRUCTION_UNITS: ByteArray = buildInstructionUnits()

    fun patch(dex: ByteArray, idRemap: Map<Int, Int>): ByteArray? {
        if (idRemap.isEmpty() || !looksLikeDex(dex)) return null
        val mapOff = getInt(dex, MAP_OFF)
        val sections = readMap(dex, mapOff) ?: return null
        val out = dex.copyOf()
        var changed = false
        for (section in sections) {
            val sectionChanged = when (section.type) {
                TYPE_CODE_ITEM -> patchCodeItems(out, section, idRemap)
                TYPE_ENCODED_ARRAY_ITEM -> patchEncodedArrays(out, section, idRemap)
                TYPE_ANNOTATION_ITEM -> patchAnnotations(out, section, idRemap)
                else -> false
            } ?: return null
            changed = changed || sectionChanged
        }
        return if (changed) out else null
    }

    private fun patchCodeItems(dex: ByteArray, section: MapSection, idRemap: Map<Int, Int>): Boolean? {
        var offset = section.offset
        var changed = false
        repeat(section.count) {
            offset = align4(offset)
            if (offset + 16 > dex.size) return null
            val triesSize = getUShort(dex, offset + 6)
            val insnsSize = getInt(dex, offset + 12)
            if (insnsSize < 0) return null
            val insnsOff = offset + 16
            val insnsEnd = insnsOff + insnsSize * 2
            if (insnsEnd > dex.size) return null
            val insnsChanged = patchInsns(dex, insnsOff, insnsEnd, idRemap) ?: return null
            changed = changed || insnsChanged
            offset = codeItemEnd(dex, insnsEnd, insnsSize, triesSize) ?: return null
        }
        return changed
    }

    private fun patchInsns(dex: ByteArray, start: Int, end: Int, idRemap: Map<Int, Int>): Boolean? {
        var ip = start
        var changed = false
        while (ip < end) {
            if (ip + 2 > end) return null
            val unit = getUShort(dex, ip)
            val payloadUnits = payloadUnits(dex, ip, end, unit)
            if (payloadUnits != null) {
                if (unit == 0x0300) {
                    val patched = patchFillArrayData(dex, ip, end, idRemap) ?: return null
                    changed = changed || patched
                }
                val next = ip + payloadUnits * 2
                if (next > end) return null
                ip = next
                continue
            }
            val op = unit and 0xff
            val width = INSTRUCTION_UNITS[op].toInt()
            if (width == 0 || ip + width * 2 > end) return null
            if (op == 0x14) {
                val literal = getInt(dex, ip + 2)
                val replacement = idRemap[literal]
                if (replacement != null) {
                    putInt(dex, ip + 2, replacement)
                    changed = true
                }
            }
            ip += width * 2
        }
        return if (ip == end) changed else null
    }

    /** element_width == 4 时，数组元素才可能是资源 ID。 */
    private fun patchFillArrayData(dex: ByteArray, payload: Int, end: Int, idRemap: Map<Int, Int>): Boolean? {
        if (payload + 8 > end) return null
        val width = getUShort(dex, payload + 2)
        val size = getInt(dex, payload + 4)
        if (size < 0) return null
        if (width != 4) return false
        var data = payload + 8
        if (data + size * 4 > end) return null
        var changed = false
        repeat(size) {
            val value = getInt(dex, data)
            val replacement = idRemap[value]
            if (replacement != null) {
                putInt(dex, data, replacement)
                changed = true
            }
            data += 4
        }
        return changed
    }

    private fun payloadUnits(dex: ByteArray, ip: Int, end: Int, unit: Int): Int? {
        if (unit != 0x0100 && unit != 0x0200 && unit != 0x0300) return null
        if (ip + 4 > end) return null
        val size = getUShort(dex, ip + 2)
        return when (unit) {
            0x0100 -> 4 + size * 2
            0x0200 -> 2 + size * 4
            else -> {
                if (ip + 8 > end) return null
                val width = getUShort(dex, ip + 2)
                val count = getInt(dex, ip + 4)
                if (count < 0 || width < 0) return null
                var bytes = 8 + count * width
                if (bytes % 2 != 0) bytes += 1
                bytes / 2
            }
        }
    }

    private fun codeItemEnd(dex: ByteArray, insnsEnd: Int, insnsSize: Int, triesSize: Int): Int? {
        if (triesSize == 0) return insnsEnd
        var offset = insnsEnd
        if (insnsSize and 1 != 0) offset += 2
        if (offset + triesSize * 8 > dex.size) return null
        offset += triesSize * 8
        val handlers = readUleb(dex, offset) ?: return null
        offset = handlers.second
        repeat(handlers.first) {
            val size = readSleb(dex, offset) ?: return null
            offset = size.second
            val count = if (size.first < 0) -size.first else size.first
            repeat(count) {
                offset = (readUleb(dex, offset) ?: return null).second
                offset = (readUleb(dex, offset) ?: return null).second
            }
            if (size.first <= 0) {
                offset = (readUleb(dex, offset) ?: return null).second
            }
        }
        return offset
    }

    private fun patchEncodedArrays(dex: ByteArray, section: MapSection, idRemap: Map<Int, Int>): Boolean? {
        var offset = section.offset
        var changed = false
        repeat(section.count) {
            val size = readUleb(dex, offset) ?: return null
            offset = size.second
            repeat(size.first) {
                val value = patchEncodedValue(dex, offset, idRemap) ?: return null
                changed = changed || value.changed
                offset = value.next
            }
        }
        return changed
    }

    private fun patchAnnotations(dex: ByteArray, section: MapSection, idRemap: Map<Int, Int>): Boolean? {
        var offset = section.offset
        var changed = false
        repeat(section.count) {
            if (offset >= dex.size) return null
            offset += 1
            val typeIdx = readUleb(dex, offset) ?: return null
            offset = typeIdx.second
            val size = readUleb(dex, offset) ?: return null
            offset = size.second
            repeat(size.first) {
                offset = (readUleb(dex, offset) ?: return null).second
                val value = patchEncodedValue(dex, offset, idRemap) ?: return null
                changed = changed || value.changed
                offset = value.next
            }
        }
        return changed
    }

    private fun patchEncodedValue(dex: ByteArray, offset: Int, idRemap: Map<Int, Int>): EncodedValue? {
        if (offset >= dex.size) return null
        val header = dex[offset].toInt() and 0xff
        val valueType = header and 0x1f
        val valueArg = header ushr 5
        var next = offset + 1
        when (valueType) {
            VALUE_NULL, VALUE_BOOLEAN -> return EncodedValue(next, false)
            VALUE_ARRAY -> {
                val size = readUleb(dex, next) ?: return null
                next = size.second
                var changed = false
                repeat(size.first) {
                    val child = patchEncodedValue(dex, next, idRemap) ?: return null
                    changed = changed || child.changed
                    next = child.next
                }
                return EncodedValue(next, changed)
            }
            VALUE_ANNOTATION -> {
                val typeIdx = readUleb(dex, next) ?: return null
                next = typeIdx.second
                val size = readUleb(dex, next) ?: return null
                next = size.second
                var changed = false
                repeat(size.first) {
                    next = (readUleb(dex, next) ?: return null).second
                    val child = patchEncodedValue(dex, next, idRemap) ?: return null
                    changed = changed || child.changed
                    next = child.next
                }
                return EncodedValue(next, changed)
            }
        }
        val byteCount = valueArg + 1
        if (next + byteCount > dex.size) return null
        var changed = false
        if (valueType == VALUE_INT && byteCount == 4) {
            val value = getInt(dex, next)
            val replacement = idRemap[value]
            if (replacement != null) {
                putInt(dex, next, replacement)
                changed = true
            }
        }
        return EncodedValue(next + byteCount, changed)
    }

    private fun readMap(dex: ByteArray, mapOff: Int): List<MapSection>? {
        if (mapOff <= 0 || mapOff + 4 > dex.size) return null
        val count = getInt(dex, mapOff)
        if (count < 0 || mapOff + 4 + count * 12 > dex.size) return null
        val sections = ArrayList<MapSection>(count)
        var offset = mapOff + 4
        repeat(count) {
            val type = getUShort(dex, offset)
            val size = getInt(dex, offset + 4)
            val itemOff = getInt(dex, offset + 8)
            if (size < 0 || itemOff < 0 || itemOff > dex.size) return null
            sections += MapSection(type, size, itemOff)
            offset += 12
        }
        return sections
    }

    private fun readUleb(dex: ByteArray, offset: Int): Pair<Int, Int>? {
        var result = 0
        var shift = 0
        var i = offset
        while (i < dex.size && shift <= 28) {
            val b = dex[i].toInt() and 0xff
            i++
            result = result or ((b and 0x7f) shl shift)
            if (b and 0x80 == 0) return result to i
            shift += 7
        }
        return null
    }

    private fun readSleb(dex: ByteArray, offset: Int): Pair<Int, Int>? {
        var result = 0
        var shift = 0
        var i = offset
        var b = 0
        while (i < dex.size && shift <= 28) {
            b = dex[i].toInt() and 0xff
            i++
            result = result or ((b and 0x7f) shl shift)
            shift += 7
            if (b and 0x80 == 0) {
                if (shift < 32 && (b and 0x40) != 0) {
                    result = result or (-1 shl shift)
                }
                return result to i
            }
        }
        return null
    }

    private fun looksLikeDex(dex: ByteArray): Boolean {
        return dex.size >= 0x70 &&
            getInt(dex, 40) == ENDIAN_CONSTANT &&
            dex[0] == 'd'.code.toByte() &&
            dex[1] == 'e'.code.toByte() &&
            dex[2] == 'x'.code.toByte() &&
            dex[3] == '\n'.code.toByte()
    }

    private fun align4(offset: Int): Int = (offset + 3) and 3.inv()

    private fun getUShort(dex: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(dex, offset, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff

    private fun getInt(dex: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(dex, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int

    private fun putInt(dex: ByteArray, offset: Int, value: Int) {
        ByteBuffer.wrap(dex, offset, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(value)
    }

    private data class MapSection(val type: Int, val count: Int, val offset: Int)
    private data class EncodedValue(val next: Int, val changed: Boolean)

    private fun buildInstructionUnits(): ByteArray {
        val width = ByteArray(256)
        fun set(range: IntRange, units: Int) {
            for (op in range) width[op] = units.toByte()
        }
        width[0x00] = 1
        width[0x01] = 1
        width[0x02] = 2
        width[0x03] = 3
        width[0x04] = 1
        width[0x05] = 2
        width[0x06] = 3
        width[0x07] = 1
        width[0x08] = 2
        width[0x09] = 3
        set(0x0a..0x11, 1)
        width[0x12] = 1
        width[0x13] = 2
        width[0x14] = 3
        width[0x15] = 2
        width[0x16] = 2
        width[0x17] = 3
        width[0x18] = 5
        width[0x19] = 2
        width[0x1a] = 2
        width[0x1b] = 3
        width[0x1c] = 2
        set(0x1d..0x1e, 1)
        set(0x1f..0x20, 2)
        width[0x21] = 1
        set(0x22..0x23, 2)
        set(0x24..0x26, 3)
        set(0x27..0x28, 1)
        width[0x29] = 2
        set(0x2a..0x2c, 3)
        set(0x2d..0x3d, 2)
        set(0x44..0x6d, 2)
        set(0x6e..0x72, 3)
        set(0x74..0x78, 3)
        set(0x7b..0x8f, 1)
        set(0x90..0xaf, 2)
        set(0xb0..0xcf, 1)
        set(0xd0..0xe2, 2)
        set(0xfa..0xfb, 4)
        set(0xfc..0xfd, 3)
        set(0xfe..0xff, 2)
        return width
    }
}
