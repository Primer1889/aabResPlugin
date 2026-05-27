package com.aabres.resguard.internal

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 重写 ResStringPool chunk（0x0001），用于 binary AndroidManifest / layout XML。
 */
internal object StringPoolChunkRewriter {

    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val UTF8_FLAG = 1 shl 8

    fun rewrite(chunkBytes: ByteArray, nameMapping: Map<String, String>): ByteArray? {
        val pool = parseStringPool(chunkBytes, 0) ?: return null
        val (newStrings, changed) = ResourceNameLiterals.applyToStrings(pool.strings, nameMapping)
        if (!changed) return null
        return buildStringPool(
            newStrings,
            pool.styleOffsetsBytes,
            pool.styleDataBytes,
            pool.flags,
            pool.isUtf8,
            pool.styleCount
        )
    }

    private data class StringPoolData(
        val chunkSize: Int,
        val stringCount: Int,
        val styleCount: Int,
        val flags: Int,
        val isUtf8: Boolean,
        val strings: List<String>,
        val styleOffsetsBytes: ByteArray,
        val styleDataBytes: ByteArray
    )

    private fun parseStringPool(arsc: ByteArray, start: Int): StringPoolData? {
        if (start < 0 || arsc.size < start + 28) return null
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        val t = buf.getShort(start).toInt() and 0xFFFF
        if (t != RES_STRING_POOL_TYPE) return null
        val headerSize = buf.getShort(start + 2).toInt() and 0xFFFF
        val chunkSize = buf.getInt(start + 4)
        val stringCount = buf.getInt(start + 8)
        val styleCount = buf.getInt(start + 12)
        val flags = buf.getInt(start + 16)
        val stringsStart = buf.getInt(start + 20)
        val stylesStart = buf.getInt(start + 24)
        if (chunkSize <= 0 || start + chunkSize > arsc.size) return null
        if (stringCount < 0 || styleCount < 0) return null

        val isUtf8 = (flags and UTF8_FLAG) != 0
        val offsets = IntArray(stringCount) { i -> buf.getInt(start + headerSize + i * 4) }
        val strings = List(stringCount) { i ->
            readString(arsc, start + stringsStart + offsets[i], isUtf8)
        }

        val styleOffsetsStart = start + headerSize + stringCount * 4
        val styleOffsetsBytes = if (styleCount > 0) {
            arsc.copyOfRange(styleOffsetsStart, styleOffsetsStart + styleCount * 4)
        } else {
            ByteArray(0)
        }
        val styleDataBytes = if (styleCount > 0 && stylesStart > 0) {
            arsc.copyOfRange(start + stylesStart, start + chunkSize)
        } else {
            ByteArray(0)
        }

        return StringPoolData(
            chunkSize, stringCount, styleCount, flags, isUtf8,
            strings, styleOffsetsBytes, styleDataBytes
        )
    }

    private fun readString(src: ByteArray, start: Int, isUtf8: Boolean): String {
        if (start < 0 || start >= src.size) return ""
        if (isUtf8) {
            var p = start
            val b0 = src[p].toInt() and 0xFF
            p += if ((b0 and 0x80) != 0) 2 else 1
            if (p >= src.size) return ""
            val c0 = src[p].toInt() and 0xFF
            val len8: Int
            if ((c0 and 0x80) != 0) {
                if (p + 1 >= src.size) return ""
                val c1 = src[p + 1].toInt() and 0xFF
                len8 = ((c0 and 0x7F) shl 8) or c1
                p += 2
            } else {
                len8 = c0
                p += 1
            }
            if (p + len8 > src.size) return ""
            return String(src, p, len8, Charsets.UTF_8)
        } else {
            var p = start
            if (p + 2 > src.size) return ""
            val u0 = (src[p].toInt() and 0xFF) or ((src[p + 1].toInt() and 0xFF) shl 8)
            val len: Int
            if ((u0 and 0x8000) != 0) {
                if (p + 4 > src.size) return ""
                val u1 = (src[p + 2].toInt() and 0xFF) or ((src[p + 3].toInt() and 0xFF) shl 8)
                len = ((u0 and 0x7FFF) shl 16) or u1
                p += 4
            } else {
                len = u0
                p += 2
            }
            if (p + len * 2 > src.size) return ""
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
