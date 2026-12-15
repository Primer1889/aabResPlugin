package com.aabres.resguard.internal

import com.android.aapt.Resources
import org.gradle.api.logging.Logging
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ArscValueRemoveTest {

    private val logger = Logging.getLogger(ArscValueRemoveTest::class.java)
    private val anydpiXml = "res/mipmap-anydpi-v26/ic_launcher.xml"
    private val anydpiPng = "res/mipmap-anydpi-v26/ic_launcher.png"
    private val anydpiRound = "res/mipmap-anydpi-v26/ic_launcher_round.xml"
    private val mdpiWebp = "res/mipmap-mdpi-v4/ic_launcher.webp"
    private val xxhdpiPng = "res/mipmap-xxhdpi-v4/ic_launcher.png"
    private val anydpiV24 = "res/mipmap-anydpi-v24/ic_launcher.xml"
    private val xxxhdpiV26 = "res/mipmap-xxxhdpi-v26/ic_launcher.webp"

    @Test
    fun directoryPatternMatchesXmlAndPngButNotOtherDensities() {
        val matcher = ArscRemoveMatcher(listOf("  ", "mipmap-anydpi-v26"))
        assertTrue(matcher.matchesResourcePath(anydpiXml))
        assertTrue(matcher.matchesResourcePath(anydpiPng))
        assertTrue(matcher.matchesResourcePath(anydpiRound))
        assertFalse(matcher.matchesResourcePath(mdpiWebp))
        assertFalse(matcher.matchesResourcePath(xxhdpiPng))
        assertFalse(matcher.matchesResourcePath(anydpiV24))
        assertFalse(matcher.matchesResourcePath(xxxhdpiV26))
        assertFalse(matcher.matchesResourcePath("hello mipmap-anydpi-v26"))
        assertTrue(matcher.matchesZipEntry("base/res/mipmap-anydpi-v26/ic_launcher.xml"))
        assertTrue(matcher.matchesZipEntry("res/mipmap-anydpi-v26/ic_launcher.png"))
        assertFalse(matcher.matchesZipEntry("resources.arsc"))
        assertFalse(matcher.matchesZipEntry("base/resources.pb"))
        assertEquals(
            "res/mipmap-anydpi-v26/ic_launcher.xml",
            matcher.canonicalResourcePath("base/res/mipmap-anydpi-v26/ic_launcher.xml")
        )
    }

    @Test
    fun tighterRegexKeepsRoundIcon() {
        val matcher = ArscRemoveMatcher(listOf("""res/mipmap-anydpi-v26/ic_launcher\.(xml|png)"""))
        assertTrue(matcher.matchesResourcePath(anydpiXml))
        assertTrue(matcher.matchesResourcePath(anydpiPng))
        assertFalse(matcher.matchesResourcePath(anydpiRound))
        assertFalse(matcher.matchesResourcePath(xxhdpiPng))
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidRegexFails() {
        ArscRemoveMatcher(listOf("["))
    }

    @Test
    fun removesOnlyMatchingConfigValues() {
        val strings = listOf(
            anydpiXml, anydpiRound, anydpiPng, mdpiWebp, xxhdpiPng, anydpiV24, xxxhdpiV26,
            "hello mipmap-anydpi-v26"
        )
        val arsc = minimalArsc(
            valueStrings = strings,
            types = listOf("mipmap", "string"),
            keys = listOf("ic_launcher", "ic_launcher_round", "ic_launcher_png", "hello"),
            typeChunks = listOf(
                typeChunk(
                    typeId = 1,
                    entries = listOf(
                        fileEntry(0, 0),
                        fileEntry(1, 1),
                        fileEntry(2, 2)
                    )
                ),
                typeChunk(typeId = 1, entries = listOf(fileEntry(0, 3))),
                typeChunk(typeId = 1, entries = listOf(fileEntry(0, 4))),
                typeChunk(typeId = 1, entries = listOf(fileEntry(0, 5))),
                typeChunk(typeId = 1, entries = listOf(fileEntry(0, 6))),
                typeChunk(typeId = 2, entries = listOf(fileEntry(3, 7)))
            )
        )

        val result = ArscValueRemover.remove(arsc, ArscRemoveMatcher(listOf("mipmap-anydpi-v26")))
        assertNotNull(result)
        val removed = result!!
        assertEquals(listOf(anydpiXml, anydpiRound, anydpiPng), removed.removedPaths)
        assertEquals(arsc.size, removed.bytes.size)
        assertEquals(removed.bytes.size, tableSize(removed.bytes))

        val chunks = typeChunkBytes(removed.bytes)
        assertEquals(6, chunks.size)
        assertEquals(listOf(null, null, null), densePaths(chunks[0], strings))
        assertEquals(listOf(mdpiWebp), densePaths(chunks[1], strings))
        assertEquals(listOf(xxhdpiPng), densePaths(chunks[2], strings))
        assertEquals(listOf(anydpiV24), densePaths(chunks[3], strings))
        assertEquals(listOf(xxxhdpiV26), densePaths(chunks[4], strings))
        assertEquals(listOf("hello mipmap-anydpi-v26"), densePaths(chunks[5], strings))
    }

    @Test
    fun extendedTypeHeaderClearsMatchedEntry() {
        val strings = listOf(anydpiXml, mdpiWebp)
        val arsc = minimalArsc(
            valueStrings = strings,
            types = listOf("mipmap"),
            keys = listOf("ic_launcher"),
            typeChunks = listOf(
                typeChunk(typeId = 1, entries = listOf(fileEntry(0, 0)), headerExtra = 64),
                typeChunk(typeId = 1, entries = listOf(fileEntry(0, 1)), headerExtra = 64)
            )
        )
        val chunkBefore = typeChunkBytes(arsc)[0]
        assertEquals(84, ByteBuffer.wrap(chunkBefore).order(ByteOrder.LITTLE_ENDIAN).getShort(2).toInt() and 0xFFFF)

        val result = ArscValueRemover.remove(arsc, ArscRemoveMatcher(listOf("mipmap-anydpi-v26")))
        assertNotNull(result)
        val chunks = typeChunkBytes(result!!.bytes)
        assertEquals(listOf(null), densePaths(chunks[0], strings))
        assertEquals(listOf(mdpiWebp), densePaths(chunks[1], strings))
    }

    @Test
    fun offset16ClearsOnlyTheMatchedSlot() {
        val strings = listOf(anydpiXml, xxhdpiPng)
        val arsc = minimalArsc(
            valueStrings = strings,
            types = listOf("mipmap"),
            keys = listOf("ic_launcher", "other"),
            typeChunks = listOf(
                typeChunk(
                    typeId = 1,
                    entries = listOf(fileEntry(0, 0), fileEntry(1, 1)),
                    offset16 = true
                )
            )
        )
        val result = ArscValueRemover.remove(arsc, ArscRemoveMatcher(listOf("mipmap-anydpi-v26")))
        assertNotNull(result)
        val chunk = typeChunkBytes(result!!.bytes).single()
        assertEquals(listOf(null, xxhdpiPng), densePaths(chunk, strings))
        val flags = chunk[9].toInt() and 0xFF
        assertEquals(0x02, flags)
    }

    @Test
    fun sparseRemovalShrinksIndexAndKeepsLaterChunk() {
        val strings = listOf(anydpiXml, mdpiWebp)
        val arsc = minimalArsc(
            valueStrings = strings,
            types = listOf("mipmap"),
            keys = listOf("ic_launcher"),
            typeChunks = listOf(
                typeChunk(
                    typeId = 1,
                    entries = listOf(fileEntry(0, 0), null, fileEntry(0, 1)),
                    sparse = true
                ),
                typeChunk(typeId = 1, entries = listOf(fileEntry(0, 1)))
            )
        )
        val result = ArscValueRemover.remove(arsc, ArscRemoveMatcher(listOf("mipmap-anydpi-v26")))
        assertNotNull(result)
        val removed = result!!
        assertEquals(listOf(anydpiXml), removed.removedPaths)
        assertTrue(removed.bytes.size < arsc.size)
        assertEquals(removed.bytes.size, tableSize(removed.bytes))

        val chunks = typeChunkBytes(removed.bytes)
        assertEquals(2, chunks.size)
        val sparse = chunks[0]
        val buf = ByteBuffer.wrap(sparse).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(sparse.size, buf.getInt(4))
        assertEquals(0x01, sparse[9].toInt() and 0xFF)
        assertEquals(1, buf.getInt(12))
        val headerSize = buf.getShort(2).toInt() and 0xFFFF
        val entriesStart = buf.getInt(16)
        val keptIndex = buf.getShort(headerSize).toInt() and 0xFFFF
        val keptOff = (buf.getShort(headerSize + 2).toInt() and 0xFFFF) * 4
        assertEquals(2, keptIndex)
        assertEquals(mdpiWebp, pathAt(sparse, entriesStart, keptOff, strings))
        assertEquals(listOf(mdpiWebp), densePaths(chunks[1], strings))
        assertEquals(removed.bytes.size, packageEnd(removed.bytes))
    }

    @Test
    fun removalRunsBeforeNameRewriteSoRemainingFileCanBeRenamed() {
        val arsc = minimalArsc(
            valueStrings = listOf(anydpiXml, mdpiWebp),
            types = listOf("mipmap"),
            keys = listOf("ic_launcher"),
            typeChunks = listOf(
                typeChunk(typeId = 1, entries = listOf(fileEntry(0, 0))),
                typeChunk(typeId = 1, entries = listOf(fileEntry(0, 1)))
            )
        )
        val stripped = ArscValueRemover.remove(arsc, ArscRemoveMatcher(listOf("mipmap-anydpi-v26")))
        assertNotNull(stripped)
        val newPath = "res/abc/d.webp"
        val rewritten = ArscRewriter.rewrite(stripped!!.bytes, mapOf(mdpiWebp to newPath))
        assertNotNull(rewritten)
        assertEquals("mipmap/d", rewritten!!.nameMapping["mipmap/ic_launcher"])

        val strings = ArscRewriter.readTableGlobalStrings(rewritten.bytes)!!.strings
        val chunks = typeChunkBytes(rewritten.bytes)
        val paths = chunks.map { densePaths(it, strings) }
        assertTrue(paths.any { it == listOf<String?>(null) })
        assertTrue(paths.any { it == listOf(newPath) })
    }

    @Test
    fun emptyPatternLeavesArscUntouched() {
        val arsc = minimalArsc(
            valueStrings = listOf(anydpiXml),
            types = listOf("mipmap"),
            keys = listOf("ic_launcher"),
            typeChunks = listOf(typeChunk(typeId = 1, entries = listOf(fileEntry(0, 0))))
        )
        assertNull(ArscValueRemover.remove(arsc, ArscRemoveMatcher.NONE))
    }

    @Test
    fun apkDropsMatchedFilesEvenWhenWhitelistedAndKeepsOtherDensities() {
        val strings = listOf(anydpiXml, anydpiPng, mdpiWebp, xxhdpiPng, "res/layout/activity_main.xml")
        val arsc = minimalArsc(
            valueStrings = strings,
            types = listOf("mipmap", "layout"),
            keys = listOf("ic_launcher", "activity_main"),
            typeChunks = listOf(
                typeChunk(typeId = 1, entries = listOf(fileEntry(0, 0))),
                typeChunk(typeId = 1, entries = listOf(fileEntry(0, 1))),
                typeChunk(typeId = 1, entries = listOf(fileEntry(0, 2))),
                typeChunk(typeId = 1, entries = listOf(fileEntry(0, 3))),
                typeChunk(typeId = 2, entries = listOf(fileEntry(1, 4)))
            )
        )
        val input = File.createTempFile("resguard-arsc-in", ".apk")
        val output = File.createTempFile("resguard-arsc-out", ".apk")
        try {
            ZipOutputStream(input.outputStream()).use { zip ->
                put(zip, "resources.arsc", arsc)
                put(zip, anydpiXml, byteArrayOf(1))
                put(zip, anydpiPng, byteArrayOf(2))
                put(zip, mdpiWebp, byteArrayOf(3))
                put(zip, xxhdpiPng, byteArrayOf(4))
                put(zip, "res/layout/activity_main.xml", "<layout/>".toByteArray())
            }
            val mapping = StringBuilder()
            ResObfuscator.processZip(
                mode = ResObfuscator.Mode.APK,
                enabled = true,
                verbose = false,
                whiteList = listOf("res/mipmap*/ic_launcher*"),
                arscRemoveList = listOf("mipmap-anydpi-v26"),
                input = input,
                output = output,
                mappingSink = mapping,
                logger = logger
            )
            ZipFile(output).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.toSet()
                assertFalse(names.contains(anydpiXml))
                assertFalse(names.contains(anydpiPng))
                assertTrue(names.contains(mdpiWebp))
                assertTrue(names.contains(xxhdpiPng))
                assertFalse(names.contains("res/layout/activity_main.xml"))
                val outArsc = zip.getInputStream(zip.getEntry("resources.arsc")).use { it.readBytes() }
                val valueStrings = ArscRewriter.readTableGlobalStrings(outArsc)!!.strings
                val paths = typeChunkBytes(outArsc).map { densePaths(it, valueStrings) }
                assertTrue(paths.any { it == listOf<String?>(null) })
                assertTrue(paths.contains(listOf(mdpiWebp)))
                assertTrue(paths.contains(listOf(xxhdpiPng)))
                val layoutPaths = paths.mapNotNull { it.singleOrNull() }.filter { it.endsWith(".xml") }
                assertEquals(1, layoutPaths.size)
                assertNotEquals("res/layout/activity_main.xml", layoutPaths.single())
            }
            val text = mapping.toString()
            assertTrue(text.contains("## 资源值删除"))
            assertTrue(text.contains(anydpiXml))
            assertTrue(text.contains(anydpiPng))
            assertFalse(text.contains("$anydpiXml ->"))
            assertFalse(text.contains(mdpiWebp))
            assertFalse(text.contains(xxhdpiPng))
        } finally {
            input.delete()
            output.delete()
        }
    }

    @Test
    fun disabledPluginDoesNotRemove() {
        val input = File.createTempFile("resguard-off-in", ".apk")
        val output = File.createTempFile("resguard-off-out", ".apk")
        try {
            ZipOutputStream(input.outputStream()).use { zip ->
                put(zip, anydpiXml, byteArrayOf(1))
            }
            ResObfuscator.processZip(
                mode = ResObfuscator.Mode.APK,
                enabled = false,
                verbose = false,
                whiteList = emptyList(),
                arscRemoveList = listOf("mipmap-anydpi-v26"),
                input = input,
                output = output,
                mappingSink = StringBuilder(),
                logger = logger
            )
            ZipFile(output).use { zip ->
                assertNotNull(zip.getEntry(anydpiXml))
            }
        } finally {
            input.delete()
            output.delete()
        }
    }

    @Test
    fun bundleRemovesMatchedConfigValueAndKeepsEntryId() {
        val table = Resources.ResourceTable.newBuilder()
            .addPackage(
                Resources.Package.newBuilder()
                    .setPackageId(Resources.PackageId.newBuilder().setId(0x7f))
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("mipmap")
                            .addEntry(fileConfigs("ic_launcher", 4, listOf(mdpiWebp, anydpiXml, anydpiPng, xxhdpiPng, xxxhdpiV26)))
                            .addEntry(fileConfigs("ic_launcher_round", 5, listOf(anydpiRound)))
                    )
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("layout")
                            .addEntry(fileConfigs("activity_main", 1, listOf("res/layout/activity_main.xml")))
                    )
            )
            .build()
        val input = File.createTempFile("resguard-pb-in", ".aab")
        val output = File.createTempFile("resguard-pb-out", ".aab")
        try {
            ZipOutputStream(input.outputStream()).use { zip ->
                put(zip, "base/resources.pb", table.toByteArray())
                put(zip, "base/$anydpiXml", byteArrayOf(1))
                put(zip, "base/$anydpiPng", byteArrayOf(2))
                put(zip, "base/$anydpiRound", byteArrayOf(3))
                put(zip, "base/$mdpiWebp", byteArrayOf(4))
                put(zip, "base/$xxhdpiPng", byteArrayOf(5))
                put(zip, "base/$xxxhdpiV26", byteArrayOf(6))
                put(zip, "base/res/layout/activity_main.xml", "<layout/>".toByteArray())
            }
            val mapping = StringBuilder()
            ResObfuscator.processZip(
                mode = ResObfuscator.Mode.BUNDLE,
                enabled = true,
                verbose = false,
                whiteList = listOf("res/mipmap*/ic_launcher*"),
                arscRemoveList = listOf("mipmap-anydpi-v26"),
                input = input,
                output = output,
                mappingSink = mapping,
                logger = logger,
                hook = BundleResourceHook
            )
            ZipFile(output).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.toSet()
                assertFalse(names.contains("base/$anydpiXml"))
                assertFalse(names.contains("base/$anydpiPng"))
                assertFalse(names.contains("base/$anydpiRound"))
                assertTrue(names.contains("base/$mdpiWebp"))
                assertTrue(names.contains("base/$xxhdpiPng"))
                assertTrue(names.contains("base/$xxxhdpiV26"))
                val pb = zip.getInputStream(zip.getEntry("base/resources.pb")).use { it.readBytes() }
                val out = Resources.ResourceTable.parseFrom(pb)
                val launcher = out.getPackage(0).getType(0).getEntry(0)
                assertEquals(4, launcher.entryId.id)
                assertEquals("ic_launcher", launcher.name)
                assertEquals(
                    listOf(mdpiWebp, xxhdpiPng, xxxhdpiV26),
                    launcher.configValueList.map { it.value.item.file.path }
                )
                val round = out.getPackage(0).getType(0).getEntry(1)
                assertEquals(5, round.entryId.id)
                assertEquals("ic_launcher_round", round.name)
                assertEquals(0, round.configValueCount)
                val layout = out.getPackage(0).getType(1).getEntry(0)
                assertEquals(1, layout.entryId.id)
                assertFalse(layout.getConfigValue(0).value.item.file.path == "res/layout/activity_main.xml")
            }
            val text = mapping.toString()
            assertTrue(text.contains("## 资源值删除"))
            assertTrue(text.contains(anydpiXml))
            assertTrue(text.contains(anydpiPng))
            assertTrue(text.contains(anydpiRound))
            assertFalse(text.contains(mdpiWebp))
        } finally {
            input.delete()
            output.delete()
        }
    }

    private fun fileConfigs(name: String, entryId: Int, paths: List<String>): Resources.Entry.Builder {
        val entry = Resources.Entry.newBuilder()
            .setName(name)
            .setEntryId(Resources.EntryId.newBuilder().setId(entryId))
        for (path in paths) {
            entry.addConfigValue(
                Resources.ConfigValue.newBuilder().setValue(
                    Resources.Value.newBuilder().setItem(
                        Resources.Item.newBuilder().setFile(
                            Resources.FileReference.newBuilder().setPath(path)
                        )
                    )
                )
            )
        }
        return entry
    }

    private fun put(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun tableSize(arsc: ByteArray): Int =
        ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN).getInt(4)

    private fun packageStart(arsc: ByteArray): Int {
        val table = ArscRewriter.readTableGlobalStrings(arsc)!!
        return table.tableHeaderSize + table.poolChunkSize
    }

    private fun packageSize(arsc: ByteArray): Int =
        ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN).getInt(packageStart(arsc) + 4)

    private fun packageEnd(arsc: ByteArray): Int = packageStart(arsc) + packageSize(arsc)

    private fun typeChunkBytes(arsc: ByteArray): List<ByteArray> {
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        val pkgStart = packageStart(arsc)
        val pkgEnd = packageEnd(arsc)
        val keyStringsOff = buf.getInt(pkgStart + 276)
        val keyPoolSize = buf.getInt(pkgStart + keyStringsOff + 4)
        var pos = pkgStart + keyStringsOff + keyPoolSize
        val chunks = ArrayList<ByteArray>()
        while (pos + 8 <= pkgEnd) {
            val chunkType = buf.getShort(pos).toInt() and 0xFFFF
            val chunkSize = buf.getInt(pos + 4)
            if (chunkSize < 8 || pos + chunkSize > pkgEnd) break
            if (chunkType == 0x0201) chunks += arsc.copyOfRange(pos, pos + chunkSize)
            pos += chunkSize
        }
        return chunks
    }

    private fun densePaths(chunk: ByteArray, valueStrings: List<String>): List<String?> {
        val buf = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        val headerSize = buf.getShort(2).toInt() and 0xFFFF
        val flags = chunk[9].toInt() and 0xFF
        val entryCount = buf.getInt(12)
        val entriesStart = buf.getInt(16)
        val offset16 = (flags and 0x02) != 0
        return List(entryCount) { index ->
            val entryOffset = if (offset16) {
                val stored = buf.getShort(headerSize + index * 2).toInt() and 0xFFFF
                if (stored == 0xFFFF) -1 else stored * 4
            } else {
                buf.getInt(headerSize + index * 4)
            }
            if (entryOffset == -1) null else pathAt(chunk, entriesStart, entryOffset, valueStrings)
        }
    }

    private fun pathAt(chunk: ByteArray, entriesStart: Int, entryOffset: Int, valueStrings: List<String>): String {
        val index = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
            .getInt(entriesStart + entryOffset + 12)
        return valueStrings[index]
    }

    private fun minimalArsc(
        valueStrings: List<String>,
        types: List<String>,
        keys: List<String>,
        typeChunks: List<ByteArray>
    ): ByteArray {
        val global = utf16Pool(valueStrings)
        val typePool = utf16Pool(types)
        val keyPool = utf16Pool(keys)
        val rest = typeChunks.fold(ByteArray(0)) { acc, chunk -> acc + chunk }
        val pkgSize = 288 + typePool.size + keyPool.size + rest.size
        val pkg = ByteBuffer.allocate(pkgSize).order(ByteOrder.LITTLE_ENDIAN)
        pkg.putShort(0x0200)
        pkg.putShort(288)
        pkg.putInt(pkgSize)
        pkg.putInt(0x7f)
        pkg.position(12)
        pkg.put("app".toByteArray(Charsets.UTF_16LE))
        pkg.position(268)
        pkg.putInt(288)
        pkg.putInt(0)
        pkg.putInt(288 + typePool.size)
        pkg.putInt(0)
        pkg.putInt(0)
        pkg.put(typePool)
        pkg.put(keyPool)
        pkg.put(rest)

        val tableSize = 12 + global.size + pkgSize
        val table = ByteBuffer.allocate(tableSize).order(ByteOrder.LITTLE_ENDIAN)
        table.putShort(0x0002)
        table.putShort(12)
        table.putInt(tableSize)
        table.putInt(1)
        table.put(global)
        table.put(pkg.array())
        return table.array()
    }

    private fun typeChunk(
        typeId: Int,
        entries: List<ByteArray?>,
        offset16: Boolean = false,
        sparse: Boolean = false,
        headerExtra: Int = 0
    ): ByteArray {
        if (sparse) return sparseChunk(typeId, entries)
        val data = ArrayList<ByteArray>()
        val stored = IntArray(entries.size)
        var cursor = 0
        for (index in entries.indices) {
            val entry = entries[index]
            if (entry == null) {
                stored[index] = if (offset16) 0xFFFF else -1
            } else {
                stored[index] = if (offset16) cursor / 4 else cursor
                data += entry
                cursor += entry.size
            }
        }
        val indexBytes = if (offset16) entries.size * 2 else entries.size * 4
        val headerSize = 20 + headerExtra
        val entriesStart = (headerSize + indexBytes + 3) and 3.inv()
        val buf = ByteBuffer.allocate(entriesStart + cursor).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0x0201)
        buf.putShort(headerSize.toShort())
        buf.putInt(buf.capacity())
        buf.put(typeId.toByte())
        buf.put(if (offset16) 0x02 else 0)
        buf.putShort(0)
        buf.putInt(entries.size)
        buf.putInt(entriesStart)
        while (buf.position() < headerSize) buf.put(0)
        if (offset16) {
            stored.forEach { buf.putShort(it.toShort()) }
        } else {
            stored.forEach { buf.putInt(it) }
        }
        while (buf.position() < entriesStart) buf.put(0)
        data.forEach { buf.put(it) }
        return buf.array()
    }

    private fun sparseChunk(typeId: Int, entries: List<ByteArray?>): ByteArray {
        val records = ArrayList<Triple<Int, Int, ByteArray>>()
        var cursor = 0
        for (index in entries.indices) {
            val entry = entries[index] ?: continue
            records += Triple(index, cursor / 4, entry)
            cursor += entry.size
        }
        val headerSize = 20
        val entriesStart = headerSize + records.size * 4
        val buf = ByteBuffer.allocate(entriesStart + cursor).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0x0201)
        buf.putShort(headerSize.toShort())
        buf.putInt(buf.capacity())
        buf.put(typeId.toByte())
        buf.put(0x01)
        buf.putShort(0)
        buf.putInt(records.size)
        buf.putInt(entriesStart)
        for ((index, offsetDiv4, _) in records) {
            buf.putShort(index.toShort())
            buf.putShort(offsetDiv4.toShort())
        }
        for ((_, _, entry) in records) buf.put(entry)
        return buf.array()
    }

    private fun fileEntry(key: Int, stringIndex: Int): ByteArray {
        val buf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(8)
        buf.putShort(0)
        buf.putInt(key)
        buf.putShort(8)
        buf.put(0)
        buf.put(0x03)
        buf.putInt(stringIndex)
        return buf.array()
    }

    private fun utf16Pool(strings: List<String>): ByteArray {
        val encoded = strings.map { text ->
            val chars = text.toByteArray(Charsets.UTF_16LE)
            ByteBuffer.allocate(2 + chars.size + 2).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(text.length.toShort())
                put(chars)
                putShort(0)
            }.array()
        }
        val headerSize = 28
        var block = 0
        val offsets = encoded.map { bytes ->
            val off = block
            block += bytes.size
            off
        }
        val pad = (4 - block % 4) % 4
        val stringsStart = headerSize + strings.size * 4
        val chunkSize = stringsStart + block + pad
        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0x0001)
        buf.putShort(headerSize.toShort())
        buf.putInt(chunkSize)
        buf.putInt(strings.size)
        buf.putInt(0)
        buf.putInt(0)
        buf.putInt(stringsStart)
        buf.putInt(0)
        offsets.forEach { buf.putInt(it) }
        encoded.forEach { buf.put(it) }
        repeat(pad) { buf.put(0) }
        return buf.array()
    }
}
