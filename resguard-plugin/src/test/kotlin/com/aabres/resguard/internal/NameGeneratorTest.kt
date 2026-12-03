package com.aabres.resguard.internal

import org.gradle.api.logging.Logging
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NameGeneratorTest {

    @Test
    fun sequentialNamesGrowByLength() {
        val generator = NameGenerator(reserved = emptySet())
        assertEquals("a", generator.next())
        repeat(24) { generator.next() }
        assertEquals(1, generator.next().length)
        assertEquals(2, generator.next().length)

        val threeChar = NameGenerator(reserved = emptySet())
        repeat(701) { threeChar.next() }
        assertEquals(2, threeChar.next().length)
        assertEquals(3, threeChar.next().length)

        val fourChar = NameGenerator(reserved = emptySet())
        repeat(18_277) { fourChar.next() }
        assertEquals(3, fourChar.next().length)
        assertEquals(4, fourChar.next().length)
    }

    @Test
    fun randomNamesDifferAcrossSeedsAndStayUnique() {
        fun take(seed: Long): List<String> {
            val generator = NameGenerator(random = Random(seed))
            return List(32) { generator.next() }
        }

        val first = take(1)
        val again = take(1)
        val other = take(2)
        assertEquals(first, again)
        assertNotEquals(first, other)
        assertEquals(first.size, first.toSet().size)
        assertTrue(first.all { it.matches(Regex("[a-z]{2,4}")) })
    }

    @Test
    fun randomNamesSkipExistingResourceNames() {
        val blocked = setOf("raw", "anim", "menu", "font", "icon", "cfu")
        val generator = NameGenerator.randomAvoiding(blocked)
        val names = List(200) { generator.next() }
        assertEquals(names.size, names.toSet().size)
        assertTrue(names.none { it in blocked })
    }

    @Test
    fun pathMappingDoesNotReuseExistingDirOrFileNames() {
        val logger = Logging.getLogger("NameGeneratorTest")
        val input = File.createTempFile("resguard-uniq", ".aab")
        val output = File.createTempFile("resguard-uniq-out", ".aab")
        try {
            ZipOutputStream(input.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("base/res/raw/keep.png"))
                zip.write(byteArrayOf(1))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("base/res/layout/foo.xml"))
                zip.write("<layout/>".toByteArray())
                zip.closeEntry()
            }
            val sink = StringBuilder()
            ResObfuscator.processZip(
                mode = ResObfuscator.Mode.BUNDLE,
                enabled = true,
                verbose = false,
                whiteList = listOf("res/raw/*"),
                input = input,
                output = output,
                mappingSink = sink,
                logger = logger
            )
            val line = sink.lineSequence()
                .first { it.startsWith("base/res/layout/foo.xml -> ") }
            val target = line.substringAfter(" -> ").removePrefix("base/res/")
            val newDir = target.substringBefore('/')
            val newStem = target.substringAfter('/').substringBeforeLast('.')
            val blocked = setOf("raw", "layout", "keep", "foo")
            assertTrue(newDir !in blocked)
            assertTrue(newStem !in blocked)
            assertTrue(newDir != newStem)
        } finally {
            input.delete()
            output.delete()
        }
    }

    @Test
    fun sameArchiveGetsDifferentPathMappingsOnEachRun() {
        val logger = Logging.getLogger("NameGeneratorTest")
        val input = File.createTempFile("resguard-rand", ".aab")
        val output = File.createTempFile("resguard-rand-out", ".aab")
        try {
            ZipOutputStream(input.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("base/res/layout/vigame_splash_layout.xml"))
                zip.write("<layout/>".toByteArray())
                zip.closeEntry()
            }
            fun mapping(): String {
                val sink = StringBuilder()
                ResObfuscator.processZip(
                    mode = ResObfuscator.Mode.BUNDLE,
                    enabled = true,
                    verbose = false,
                    whiteList = emptyList(),
                    input = input,
                    output = output,
                    mappingSink = sink,
                    logger = logger
                )
                return sink.lineSequence().first { it.startsWith("base/res/layout/vigame_splash_layout.xml -> ") }
            }
            assertNotEquals(mapping(), mapping())
        } finally {
            input.delete()
            output.delete()
        }
    }
}
