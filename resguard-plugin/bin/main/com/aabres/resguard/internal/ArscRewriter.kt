package com.aabres.resguard.internal

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 重写 APK resources.arsc 的**全局值字符串池**中的文件路径。
 *
 * 背景：resources.arsc 是 AAPT2 输出的二进制资源索引表（`com.android.internal.R.ResTable`
 * 格式，见 AOSP `frameworks/base/libs/androidfw/include/ResourceTypes.h`）。
 * 文件型资源（layout/drawable/xml/raw/font/color 等）在 arsc 中通过一个 TYPE_STRING 的
 * Res_value 指向**全局值字符串池**里的路径字符串。ZIP 内文件改名后必须同步改写该字符串池，
 * 否则运行时 AssetManager 仍按旧路径查找，抛 Resources.NotFoundException。
 *
 * 本实现：
 * 1. 只改动"首个 RES_STRING_POOL_TYPE chunk"（即全局值池）；type / key 字符串池与所有
 *    TYPE/TYPE_SPEC chunk 全部原样透传，避免触碰 ResTable_entry 结构。
 * 2. 同时支持 UTF-8 / UTF-16 两种编码（由 chunk flags 的 UTF8_FLAG 控制）。
 * 3. 修正最外层 ResTable 的 size 字段以反映字符串池尺寸变化。
 *
 * 参考：
 * - AOSP `ResourceTypes.h` 中 `ResStringPool_header`
 * - AndResGuard `ARSCDecoder`
 */
internal object ArscRewriter {

    private const val RES_TABLE_TYPE = 0x0002
    private const val RES_STRING_POOL_TYPE = 0x0001

    /** ResStringPool_header.flags 里标记 UTF-8 编码的位。 */
    private const val UTF8_FLAG = 1 shl 8

    /**
     * @return 修改后的 arsc 字节；若字符串池中没有任何匹配项或格式异常则返回 null，由调用方直接透传。
     */
    fun rewriteGlobalValuePool(arsc: ByteArray, mapping: Map<String, String>): ByteArray? {
        if (arsc.size < 12 || mapping.isEmpty()) return null

        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)

        val tableType = buf.getShort(0).toInt() and 0xFFFF
        if (tableType != RES_TABLE_TYPE) return null
        val tableHeaderSize = buf.getShort(2).toInt() and 0xFFFF

        val spStart = tableHeaderSize
        if (arsc.size < spStart + 28) return null
        val spType = buf.getShort(spStart).toInt() and 0xFFFF
        if (spType != RES_STRING_POOL_TYPE) return null
        val spHeaderSize = buf.getShort(spStart + 2).toInt() and 0xFFFF
        val spSize = buf.getInt(spStart + 4)
        val stringCount = buf.getInt(spStart + 8)
        val styleCount = buf.getInt(spStart + 12)
        val flags = buf.getInt(spStart + 16)
        val stringsStart = buf.getInt(spStart + 20)
        val stylesStart = buf.getInt(spStart + 24)
        val isUtf8 = (flags and UTF8_FLAG) != 0

        if (stringCount <= 0) return null

        val offsets = IntArray(stringCount) { i -> buf.getInt(spStart + spHeaderSize + i * 4) }
        val strings = Array(stringCount) { i ->
            readString(arsc, spStart + stringsStart + offsets[i], isUtf8)
        }

        var changed = 0
        val newStrings = Array(stringCount) { i ->
            val src = strings[i]
            val dst = mapping[src]
            if (dst != null && dst != src) {
                changed++
                dst
            } else src
        }
        if (changed == 0) return null

        // 保留样式段原样（样式偏移数组 + 样式数据），文件路径改名不会影响 StyledString
        val styleOffsetsStart = spStart + spHeaderSize + stringCount * 4
        val styleOffsetsBytes = if (styleCount > 0) {
            arsc.copyOfRange(styleOffsetsStart, styleOffsetsStart + styleCount * 4)
        } else ByteArray(0)
        val styleDataBytes = if (styleCount > 0 && stylesStart > 0) {
            arsc.copyOfRange(spStart + stylesStart, spStart + spSize)
        } else ByteArray(0)

        val newSpBytes = buildStringPool(
            newStrings.toList(),
            styleOffsetsBytes,
            styleDataBytes,
            flags,
            isUtf8,
            styleCount
        )

        val restStart = spStart + spSize
        val tail = arsc.copyOfRange(restStart, arsc.size)

        val newSize = tableHeaderSize + newSpBytes.size + tail.size
        val out = ByteArray(newSize)
        System.arraycopy(arsc, 0, out, 0, tableHeaderSize)
        ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).putInt(4, newSize)
        System.arraycopy(newSpBytes, 0, out, tableHeaderSize, newSpBytes.size)
        System.arraycopy(tail, 0, out, tableHeaderSize + newSpBytes.size, tail.size)
        return out
    }

    private fun readString(src: ByteArray, start: Int, isUtf8: Boolean): String {
        if (isUtf8) {
            var p = start
            val b0 = src[p].toInt() and 0xFF
            p += if ((b0 and 0x80) != 0) 2 else 1
            val c0 = src[p].toInt() and 0xFF
            val len8: Int
            if ((c0 and 0x80) != 0) {
                val c1 = src[p + 1].toInt() and 0xFF
                len8 = ((c0 and 0x7F) shl 8) or c1
                p += 2
            } else {
                len8 = c0
                p += 1
            }
            return String(src, p, len8, Charsets.UTF_8)
        } else {
            var p = start
            val u0 = (src[p].toInt() and 0xFF) or ((src[p + 1].toInt() and 0xFF) shl 8)
            val len: Int
            if ((u0 and 0x8000) != 0) {
                val u1 = (src[p + 2].toInt() and 0xFF) or ((src[p + 3].toInt() and 0xFF) shl 8)
                len = ((u0 and 0x7FFF) shl 16) or u1
                p += 4
            } else {
                len = u0
                p += 2
            }
            return String(src, p, len * 2, Charsets.UTF_16LE)
        }
    }

    private fun encodeString(s: String, isUtf8: Boolean): ByteArray {
        return if (isUtf8) {
            val utf8 = s.toByteArray(Charsets.UTF_8)
            val len16Bytes = encodeLen8(s.length)
            val len8Bytes = encodeLen8(utf8.size)
            val out = ByteArray(len16Bytes.size + len8Bytes.size + utf8.size + 1)
            var p = 0
            len16Bytes.copyInto(out, p); p += len16Bytes.size
            len8Bytes.copyInto(out, p); p += len8Bytes.size
            utf8.copyInto(out, p); p += utf8.size
            out[p] = 0
            out
        } else {
            val utf16 = s.toByteArray(Charsets.UTF_16LE)
            val lenBytes = encodeLen16(s.length)
            val out = ByteArray(lenBytes.size + utf16.size + 2)
            var p = 0
            lenBytes.copyInto(out, p); p += lenBytes.size
            utf16.copyInto(out, p); p += utf16.size
            out[p] = 0; out[p + 1] = 0
            out
        }
    }

    /** UTF-8 变长长度：< 0x80 用 1 字节；否则 2 字节，首字节高位置 1。 */
    private fun encodeLen8(len: Int): ByteArray {
        return if (len >= 0x80) {
            byteArrayOf(
                (((len shr 8) and 0x7F) or 0x80).toByte(),
                (len and 0xFF).toByte()
            )
        } else {
            byteArrayOf(len.toByte())
        }
    }

    /** UTF-16 变长长度：< 0x8000 用 1 个 u16；否则 2 个 u16，首 u16 高位置 1。 */
    private fun encodeLen16(len: Int): ByteArray {
        return if (len >= 0x8000) {
            val hi = ((len shr 16) and 0x7FFF) or 0x8000
            val lo = len and 0xFFFF
            byteArrayOf(
                (hi and 0xFF).toByte(), ((hi shr 8) and 0xFF).toByte(),
                (lo and 0xFF).toByte(), ((lo shr 8) and 0xFF).toByte()
            )
        } else {
            byteArrayOf((len and 0xFF).toByte(), ((len shr 8) and 0xFF).toByte())
        }
    }

    private fun buildStringPool(
        strings: List<String>,
        styleOffsetsBytes: ByteArray,
        styleDataBytes: ByteArray,
        flags: Int,
        isUtf8: Boolean,
        styleCount: Int
    ): ByteArray {
        val stringCount = strings.size
        val encoded = strings.map { encodeString(it, isUtf8) }

        val stringOffsets = IntArray(stringCount)
        var stringsBlockSize = 0
        for (i in 0 until stringCount) {
            stringOffsets[i] = stringsBlockSize
            stringsBlockSize += encoded[i].size
        }
        val stringsPad = (4 - (stringsBlockSize % 4)) % 4
        val paddedStringsBlockSize = stringsBlockSize + stringsPad

        val stylesBlockSize = styleDataBytes.size
        val stylesPad = if (styleCount > 0) (4 - (stylesBlockSize % 4)) % 4 else 0
        val paddedStylesBlockSize = stylesBlockSize + stylesPad

        val headerSize = 28
        val offsetsSize = stringCount * 4 + styleCount * 4
        val stringsStart = headerSize + offsetsSize
        val stylesStart = if (styleCount > 0) stringsStart + paddedStringsBlockSize else 0
        val chunkSize = headerSize + offsetsSize + paddedStringsBlockSize + paddedStylesBlockSize

        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(RES_STRING_POOL_TYPE.toShort())
        buf.putShort(headerSize.toShort())
        buf.putInt(chunkSize)
        buf.putInt(stringCount)
        buf.putInt(styleCount)
        buf.putInt(flags)
        buf.putInt(stringsStart)
        buf.putInt(stylesStart)

        for (o in stringOffsets) buf.putInt(o)
        buf.put(styleOffsetsBytes)

        for (e in encoded) buf.put(e)
        repeat(stringsPad) { buf.put(0) }

        buf.put(styleDataBytes)
        repeat(stylesPad) { buf.put(0) }

        return buf.array()
    }
}
