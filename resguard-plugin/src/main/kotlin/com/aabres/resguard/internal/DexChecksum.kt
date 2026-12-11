package com.aabres.resguard.internal

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.Adler32

/**
 * 资源 ID 替换会改 dex 正文。ART 加载前核对文件头里的 SHA-1 和 Adler32，
 * 不重写这两项时整份 dex 被拒绝，表现为 ClassNotFoundException。
 */
internal object DexChecksum {

    private const val CHECKSUM_OFF = 8
    private const val SIGNATURE_OFF = 12
    private const val SIGNATURE_LEN = 20
    private const val MIN_HEADER_SIZE = 0x70

    fun isDexEntry(name: String): Boolean = name.endsWith(".dex")

    fun recompute(dex: ByteArray) {
        if (!looksLikeDex(dex)) return
        val digest = MessageDigest.getInstance("SHA-1").run {
            update(dex, SIGNATURE_OFF + SIGNATURE_LEN, dex.size - SIGNATURE_OFF - SIGNATURE_LEN)
            digest()
        }
        System.arraycopy(digest, 0, dex, SIGNATURE_OFF, SIGNATURE_LEN)
        val adler = Adler32()
        adler.update(dex, CHECKSUM_OFF + 4, dex.size - CHECKSUM_OFF - 4)
        ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN).putInt(CHECKSUM_OFF, adler.value.toInt())
    }

    private fun looksLikeDex(dex: ByteArray): Boolean {
        return dex.size >= MIN_HEADER_SIZE &&
            dex[0] == 'd'.code.toByte() &&
            dex[1] == 'e'.code.toByte() &&
            dex[2] == 'x'.code.toByte() &&
            dex[3] == '\n'.code.toByte()
    }
}
