package com.aabres.rremove.internal

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ZipRewriterTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun replacesDexAndKeepsAlignment() {
        val input = folder.newFile("in.apk")
        val dex = ByteArray(32) { 1 }
        val arsc = "arsc-bytes".toByteArray()
        val so = ByteArray(100) { 2 }
        val text = "hello-resource".toByteArray()
        ZipOutputStream(input.outputStream()).use { zip ->
            stored(zip, "classes.dex", dex)
            stored(zip, "resources.arsc", arsc)
            stored(zip, "lib/arm64-v8a/liba.so", so)
            stored(zip, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n".toByteArray())
            val entry = ZipEntry("res/a.txt")
            zip.putNextEntry(entry)
            zip.write(text)
            zip.closeEntry()
        }

        val replacement = ByteArray(5000) { 0xAB.toByte() }
        val output = File(folder.root, "out.apk")
        ZipRewriter.rewrite(input, output, mapOf("classes.dex" to replacement))

        ZipFile(output).use { zip ->
            assertArrayEquals(replacement, zip.getInputStream(zip.getEntry("classes.dex")).use { it.readBytes() })
            assertArrayEquals(arsc, zip.getInputStream(zip.getEntry("resources.arsc")).use { it.readBytes() })
            assertArrayEquals(so, zip.getInputStream(zip.getEntry("lib/arm64-v8a/liba.so")).use { it.readBytes() })
            assertArrayEquals(text, zip.getInputStream(zip.getEntry("res/a.txt")).use { it.readBytes() })
            assertEquals(null, zip.getEntry("META-INF/MANIFEST.MF"))
        }

        val bytes = output.readBytes()
        assertEquals(0, localDataOffset(bytes, "classes.dex") % 4)
        assertEquals(0, localDataOffset(bytes, "resources.arsc") % 4)
        assertEquals(0, localDataOffset(bytes, "lib/arm64-v8a/liba.so") % 4096)
    }

    @Test
    fun packageProcessorRemovesFieldInsideApk() {
        val owner = TestDex.DRAWABLE
        val dex = TestDex.bytes(
            TestDex.type(
                owner,
                listOf(
                    TestDex.intField(owner, "vigame_button_download"),
                    TestDex.intField(owner, "other_icon")
                ),
                listOf(
                    TestDex.clinit(
                        owner,
                        listOf(
                            "vigame_button_download" to 0x7f0803a8,
                            "other_icon" to 0x11
                        )
                    )
                )
            )
        )
        val input = folder.newFile("app.apk")
        ZipOutputStream(input.outputStream()).use { zip ->
            stored(zip, "classes4.dex", dex)
            stored(zip, "resources.arsc", byteArrayOf(9, 9, 9))
        }
        val output = File(folder.root, "app-out.apk")

        val result = PackageProcessor.process(input, output, true, listOf("vigame*"), "APK")

        assertTrue(result.rewritten)
        assertTrue(result.report.contains("com.tencent.turingfd.sdk.R.drawable.vigame_button_download = 0x7f0803a8"))
        assertTrue(result.report.contains("removed: 1"))
        ZipFile(output).use { zip ->
            val outDex = zip.getInputStream(zip.getEntry("classes4.dex")).use { it.readBytes() }
            assertEquals(setOf("other_icon"), TestDex.fieldNames(outDex, owner))
            assertArrayEquals(byteArrayOf(9, 9, 9), zip.getInputStream(zip.getEntry("resources.arsc")).use { it.readBytes() })
        }
    }

    private fun stored(zip: ZipOutputStream, name: String, data: ByteArray) {
        val crc = CRC32()
        crc.update(data)
        val entry = ZipEntry(name)
        entry.method = ZipEntry.STORED
        entry.size = data.size.toLong()
        entry.compressedSize = data.size.toLong()
        entry.crc = crc.value
        zip.putNextEntry(entry)
        zip.write(data)
        zip.closeEntry()
    }

    private fun localDataOffset(bytes: ByteArray, name: String): Int {
        val needle = name.toByteArray(Charsets.UTF_8)
        var from = 0
        while (from < bytes.size) {
            val idx = indexOf(bytes, needle, from)
            if (idx < 0) error("找不到 $name")
            if (idx >= 30 &&
                bytes[idx - 30] == 0x50.toByte() &&
                bytes[idx - 29] == 0x4b.toByte() &&
                bytes[idx - 28] == 0x03.toByte() &&
                bytes[idx - 27] == 0x04.toByte()
            ) {
                val extraLen = (bytes[idx - 2].toInt() and 0xff) or ((bytes[idx - 1].toInt() and 0xff) shl 8)
                return idx + needle.size + extraLen
            }
            from = idx + 1
        }
        error("找不到 $name 的 local header")
    }

    private fun indexOf(data: ByteArray, needle: ByteArray, from: Int): Int {
        if (needle.isEmpty()) return from
        for (i in from..data.size - needle.size) {
            var ok = true
            for (j in needle.indices) {
                if (data[i + j] != needle[j]) {
                    ok = false
                    break
                }
            }
            if (ok) return i
        }
        return -1
    }
}
