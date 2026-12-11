package com.aabres.resguard.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.Adler32

class DexChecksumTest {

    @Test
    fun recomputeRestoresChecksumAfterResourceIdRewrite() {
        val dex = fakeDex(size = 0x80)
        putInt(dex, 0x70, 0x7f0b0001)
        DexChecksum.recompute(dex)

        val patched = ResourceIdPatcher.patchBytes(
            dex,
            mapOf(0x7f0b0001 to 0x7f110001),
            start = 0x70
        )!!
        assertEquals(0x7f110001, getInt(patched, 0x70))
        assertNotEquals(adler(patched), getInt(patched, 8))

        DexChecksum.recompute(patched)
        assertEquals(adler(patched), getInt(patched, 8))
        assertEquals(sha1(patched).toList(), patched.copyOfRange(12, 32).toList())
    }

    @Test
    fun resourceIdInsideDexHeaderIsLeftAlone() {
        val dex = fakeDex(size = 0x80)
        putInt(dex, 40, 0x7f0b0001)
        putInt(dex, 0x70, 0x7f0b0002)

        val patched = ResourceIdPatcher.patchBytes(
            dex,
            mapOf(0x7f0b0001 to 0x7f110001, 0x7f0b0002 to 0x7f110002),
            start = 0x70
        )!!

        assertEquals(0x7f0b0001, getInt(patched, 40))
        assertEquals(0x7f110002, getInt(patched, 0x70))
    }

    private fun fakeDex(size: Int): ByteArray {
        val dex = ByteArray(size)
        val magic = "dex\n035\u0000".toByteArray(Charsets.US_ASCII)
        System.arraycopy(magic, 0, dex, 0, magic.size)
        putInt(dex, 32, size)
        putInt(dex, 36, 0x70)
        return dex
    }

    private fun putInt(bytes: ByteArray, offset: Int, value: Int) {
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(offset, value)
    }

    private fun getInt(bytes: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(offset)

    private fun adler(dex: ByteArray): Int {
        val adler = Adler32()
        adler.update(dex, 12, dex.size - 12)
        return adler.value.toInt()
    }

    private fun sha1(dex: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-1").run {
            update(dex, 32, dex.size - 32)
            digest()
        }
}
