package com.aabres.resguard.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DexResourceIdPatcherTest {

    @Test
    fun patchesConstantsWithoutReorderingFieldIds() {
        val dex = sampleDex()
        val remap = mapOf(
            0x7f0b0001 to 0x7f110001,
            0x7f0b0002 to 0x7f110002,
            0x7f0b0003 to 0x7f110003,
            0x7f0b0004 to 0x7f110004,
            0x7f0b0005 to 0x7f110005
        )
        val patched = DexResourceIdPatcher.patch(dex, remap)
        assertNotNull(patched)
        patched!!

        assertEquals(0x00007f0b, getInt(patched, 0x70 + 4))
        assertEquals(0x7f0b0004, getInt(patched, 0x80 + 8))
        assertEquals(0x7f110001, getInt(patched, constLiteral))
        assertEquals(0x7f110003, getInt(patched, arrayPayloadLiteral))
        assertEquals(0x7f110002, getInt(patched, encodedLiteral))
        assertEquals(0x7f110005, getInt(patched, annotationLiteral))
    }

    private val constLiteral = 0xA4 + 16 + 2
    private val arrayPayloadLiteral = 0x80 + 16 + 14
    private val encodedLiteral = 0xBC + 2
    private val annotationLiteral = 0xC2 + 5

    private fun sampleDex(): ByteArray {
        val dex = ByteArray(0x10C)
        val magic = "dex\n035\u0000".toByteArray(Charsets.US_ASCII)
        System.arraycopy(magic, 0, dex, 0, magic.size)
        putInt(dex, 32, dex.size)
        putInt(dex, 36, 0x70)
        putInt(dex, 40, 0x12345678)
        putInt(dex, 52, 0xCC)
        putInt(dex, 80, 2)
        putInt(dex, 84, 0x70)

        // type_idx = 4 (I) 接 name_idx = 0x7f0b，逐字节扫描会看成资源 ID 0x7f0b0004。
        putShort(dex, 0x70, 1)
        putShort(dex, 0x72, 4)
        putInt(dex, 0x74, 0x00007f0b)
        putShort(dex, 0x78, 1)
        putShort(dex, 0x7A, 4)
        putInt(dex, 0x7C, 0x00007f0c)

        putShort(dex, 0x80, 1)
        putInt(dex, 0x80 + 8, 0x7f0b0004)
        putInt(dex, 0x80 + 12, 9)
        putShort(dex, 0x80 + 16, 0x0026)
        putShort(dex, 0x80 + 18, 0x0003)
        putShort(dex, 0x80 + 20, 0x0000)
        putShort(dex, 0x80 + 22, 0x0300)
        putShort(dex, 0x80 + 24, 0x0004)
        putInt(dex, 0x80 + 26, 1)
        putInt(dex, 0x80 + 30, 0x7f0b0003)

        putShort(dex, 0xA4, 1)
        putInt(dex, 0xA4 + 12, 3)
        putShort(dex, 0xA4 + 16, 0x0014)
        putInt(dex, 0xA4 + 18, 0x7f0b0001)

        dex[0xBC] = 1
        dex[0xBD] = 0x64
        putInt(dex, 0xBE, 0x7f0b0002)

        dex[0xC2] = 1
        dex[0xC3] = 1
        dex[0xC4] = 1
        dex[0xC5] = 2
        dex[0xC6] = 0x64
        putInt(dex, 0xC7, 0x7f0b0005)

        putInt(dex, 0xCC, 5)
        writeMapItem(dex, 0xD0, 0x0004, 2, 0x70)
        writeMapItem(dex, 0xDC, 0x2001, 2, 0x80)
        writeMapItem(dex, 0xE8, 0x2004, 1, 0xC2)
        writeMapItem(dex, 0xF4, 0x2005, 1, 0xBC)
        writeMapItem(dex, 0x100, 0x1000, 1, 0xCC)
        return dex
    }

    private fun writeMapItem(dex: ByteArray, offset: Int, type: Int, size: Int, itemOff: Int) {
        putShort(dex, offset, type)
        putInt(dex, offset + 4, size)
        putInt(dex, offset + 8, itemOff)
    }

    private fun putShort(bytes: ByteArray, offset: Int, value: Int) {
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putShort(offset, value.toShort())
    }

    private fun putInt(bytes: ByteArray, offset: Int, value: Int) {
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(offset, value)
    }

    private fun getInt(bytes: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(offset)
}
