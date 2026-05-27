package com.aabres.resguard.internal

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 改写 binary XML（AndroidManifest、compiled layout）字符串池中的 @style/xxx 等字面量。
 */
internal object BinaryXmlRewriter {

    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_XML_TYPE = 0x0003

    fun rewrite(bytes: ByteArray, nameMapping: Map<String, String>): ByteArray? {
        if (nameMapping.isEmpty() || bytes.size < 8) return null
        return rewriteRange(bytes, 0, bytes.size, nameMapping)
    }

    private fun rewriteRange(
        src: ByteArray,
        start: Int,
        end: Int,
        nameMapping: Map<String, String>
    ): ByteArray? {
        var pos = start
        var changed = false
        val out = ByteArrayOutputStream()
        val buf = ByteBuffer.wrap(src).order(ByteOrder.LITTLE_ENDIAN)

        while (pos + 8 <= end) {
            buf.position(pos)
            val type = buf.short.toInt() and 0xFFFF
            val headerSize = buf.short.toInt() and 0xFFFF
            val chunkSize = buf.int
            if (chunkSize < 8 || pos + chunkSize > end) break

            when (type) {
                RES_STRING_POOL_TYPE -> {
                    val chunk = src.copyOfRange(pos, pos + chunkSize)
                    val newChunk = StringPoolChunkRewriter.rewrite(chunk, nameMapping)
                    if (newChunk != null) {
                        out.write(newChunk)
                        changed = true
                    } else {
                        out.write(chunk)
                    }
                }
                RES_XML_TYPE -> {
                    val bodyStart = pos + headerSize
                    val bodyEnd = pos + chunkSize
                    val newBody = rewriteRange(src, bodyStart, bodyEnd, nameMapping)
                    if (newBody != null) {
                        changed = true
                        val newSize = headerSize + newBody.size
                        writeChunkHeader(out, type, headerSize, newSize)
                        out.write(newBody)
                    } else {
                        out.write(src, pos, chunkSize)
                    }
                }
                else -> out.write(src, pos, chunkSize)
            }
            pos += chunkSize
        }

        return if (changed) out.toByteArray() else null
    }

    private fun writeChunkHeader(out: ByteArrayOutputStream, type: Int, headerSize: Int, chunkSize: Int) {
        val hdr = ByteBuffer.allocate(headerSize.coerceAtLeast(8)).order(ByteOrder.LITTLE_ENDIAN)
        hdr.putShort(type.toShort())
        hdr.putShort(headerSize.toShort())
        hdr.putInt(chunkSize)
        if (headerSize > 8) repeat(headerSize - 8) { hdr.put(0) }
        out.write(hdr.array(), 0, headerSize)
    }
}
