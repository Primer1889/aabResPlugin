package com.aabres.resguard.internal

import com.android.aapt.Resources
import org.gradle.api.logging.Logging
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

class ResourceIdObfuscationTest {

    private val logger = Logging.getLogger(ResourceIdObfuscationTest::class.java)

    @Test
    fun wildcardMatchesEntryNameAcrossTypes() {
        val matcher = IdNameMatcher(listOf("vigame*"))
        assertTrue(matcher.matches("id", "vigame_splash_container"))
        assertTrue(matcher.matches("string", "vigame_health_title"))
        assertFalse(matcher.matches("color", "vigame"))
        assertFalse(matcher.matches("drawable", "vigame_splash_bg"))
        assertFalse(matcher.matches("string", "app_name"))
        assertFalse(matcher.matches("id", ""))
        assertTrue(IdNameMatcher(listOf("id/vigame*")).matches("id", "vigame_splash_bg"))
        assertFalse(IdNameMatcher(listOf("id/vigame*")).matches("string", "vigame_health_title"))
        assertFalse(IdNameMatcher(emptyList()).matches("id", "vigame_splash_container"))
    }

    @Test
    fun resourcesPbRenamesMatchingIdsAndKeepsEntryId() {
        val table = Resources.ResourceTable.newBuilder()
            .addPackage(
                Resources.Package.newBuilder()
                    .setPackageId(Resources.PackageId.newBuilder().setId(0x7f))
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("id")
                            .setTypeId(Resources.TypeId.newBuilder().setId(0x0a))
                            .addEntry(idEntry("vigame_splash_container", 0x070e))
                            .addEntry(idEntry("keep_me", 0x070f))
                    )
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("array")
                            .addEntry(
                                Resources.Entry.newBuilder()
                                    .setName("refs")
                                    .addConfigValue(
                                        Resources.ConfigValue.newBuilder().setValue(
                                            Resources.Value.newBuilder().setCompoundValue(
                                                Resources.CompoundValue.newBuilder().setArray(
                                                    Resources.Array.newBuilder().addElement(
                                                        Resources.Array.Element.newBuilder().setItem(
                                                            Resources.Item.newBuilder().setRef(
                                                                Resources.Reference.newBuilder()
                                                                    .setName("id/vigame_splash_container")
                                                                    .setId(0x7f0a070e)
                                                            )
                                                        )
                                                    )
                                                )
                                            )
                                        )
                                    )
                            )
                    )
            )
            .build()

        val registry = ResourceMappingRegistry()
        val result = AabResourceTableRewriter.rewriteResourcesPb(
            "base/resources.pb",
            table.toByteArray(),
            emptyMap(),
            StringBuilder(),
            logger,
            registry,
            listOf("vigame*")
        )
        assertNotNull(result)
        val out = Resources.ResourceTable.parseFrom(result)
        val idType = out.getPackage(0).getType(0)
        assertEquals("id", idType.name)
        assertEquals("a", idType.getEntry(0).name)
        assertEquals(0x070e, idType.getEntry(0).entryId.id)
        assertEquals("keep_me", idType.getEntry(1).name)
        assertEquals(0x070f, idType.getEntry(1).entryId.id)

        val ref = out.getPackage(0).getType(1).getEntry(0)
            .getConfigValue(0).value.compoundValue.array.getElement(0).item.ref
        assertEquals("id/a", ref.name)
        assertEquals(0x7f0a070e, ref.id)

        val sink = StringBuilder()
        registry.appendToMappingSink(sink)
        assertEquals(
            "## 资源 ID 映射\nid/vigame_splash_container -> id/a\n",
            sink.toString()
        )
        assertEquals(mapOf("id/vigame_splash_container" to "id/a"), registry.toXmlNameMapping())
    }

    @Test
    fun resourcesPbLeavesIdsUntouchedWithoutPatterns() {
        val table = Resources.ResourceTable.newBuilder()
            .addPackage(
                Resources.Package.newBuilder()
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("id")
                            .addEntry(idEntry("vigame_splash_container", 1))
                    )
            )
            .build()
        assertNull(
            AabResourceTableRewriter.rewriteResourcesPb(
                "base/resources.pb",
                table.toByteArray(),
                emptyMap(),
                StringBuilder(),
                logger
            )
        )
    }

    @Test
    fun protoXmlRewritesIdAttributeAndReference() {
        val xml = Resources.XmlNode.newBuilder()
            .setElement(
                Resources.XmlElement.newBuilder()
                    .setName("FrameLayout")
                    .addAttribute(
                        Resources.XmlAttribute.newBuilder()
                            .setName("id")
                            .setValue("@+id/vigame_splash_container")
                            .setCompiledItem(
                                Resources.Item.newBuilder().setRef(
                                    Resources.Reference.newBuilder()
                                        .setName("id/vigame_splash_container")
                                        .setId(0x7f0a070e)
                                )
                            )
                    )
                    .addAttribute(
                        Resources.XmlAttribute.newBuilder()
                            .setName("id")
                            .setValue("@+id/keep_me")
                    )
            )
            .build()
        val out = CompiledXmlRewriter.rewrite(
            xml.toByteArray(),
            mapOf("id/vigame_splash_container" to "id/a")
        )
        assertNotNull(out)
        val parsed = Resources.XmlNode.parseFrom(out)
        val renamed = parsed.element.getAttribute(0)
        assertEquals("@+id/a", renamed.value)
        assertEquals("id/a", renamed.compiledItem.ref.name)
        assertEquals(0x7f0a070e, renamed.compiledItem.ref.id)
        assertEquals("@+id/keep_me", parsed.element.getAttribute(1).value)
    }

    @Test
    fun bundleProcessZipObfuscatesMatchingIds() {
        val table = Resources.ResourceTable.newBuilder()
            .addPackage(
                Resources.Package.newBuilder()
                    .setPackageId(Resources.PackageId.newBuilder().setId(0x7f))
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("id")
                            .addEntry(idEntry("vigame_splash_tip", 3))
                            .addEntry(idEntry("title", 4))
                    )
            )
            .build()
        val xml = Resources.XmlNode.newBuilder()
            .setElement(
                Resources.XmlElement.newBuilder()
                    .setName("LinearLayout")
                    .addAttribute(
                        Resources.XmlAttribute.newBuilder()
                            .setName("id")
                            .setValue("@+id/vigame_splash_tip")
                            .setCompiledItem(
                                Resources.Item.newBuilder().setRef(
                                    Resources.Reference.newBuilder().setName("id/vigame_splash_tip")
                                )
                            )
                    )
            )
            .build()

        val input = File.createTempFile("resguard-id-in", ".aab")
        val output = File.createTempFile("resguard-id-out", ".aab")
        try {
            ZipOutputStream(input.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("base/resources.pb"))
                zos.write(table.toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("base/res/layout/splash.xml"))
                zos.write(xml.toByteArray())
                zos.closeEntry()
            }
            val mapping = StringBuilder()
            ResObfuscator.processZip(
                mode = ResObfuscator.Mode.BUNDLE,
                enabled = true,
                verbose = false,
                whiteList = emptyList(),
                idObfuscateList = listOf("vigame*"),
                input = input,
                output = output,
                mappingSink = mapping,
                logger = logger
            )
            ZipFile(output).use { zip ->
                val pb = zip.getInputStream(zip.getEntry("base/resources.pb")).use { it.readBytes() }
                val outTable = Resources.ResourceTable.parseFrom(pb)
                assertEquals("a", outTable.getPackage(0).getType(0).getEntry(0).name)
                assertEquals("title", outTable.getPackage(0).getType(0).getEntry(1).name)

                val xmlName = zip.entries().asSequence()
                    .map { it.name }
                    .single { it.startsWith("base/res/") && it.endsWith(".xml") }
                assertFalse(xmlName == "base/res/layout/splash.xml")
                val xmlBytes = zip.getInputStream(zip.getEntry(xmlName)).use { it.readBytes() }
                val node = Resources.XmlNode.parseFrom(xmlBytes)
                assertEquals("@+id/a", node.element.getAttribute(0).value)
                assertEquals("id/a", node.element.getAttribute(0).compiledItem.ref.name)
            }
            val text = mapping.toString()
            assertFalse(text.contains("SKIP:"))
            assertTrue(text.contains("base/res/layout/splash.xml -> "))
            assertTrue(text.contains("id/vigame_splash_tip -> id/a"))
            assertTrue(text.contains("## 资源 ID 映射"))
            assertFalse(text.contains("id/title ->"))
        } finally {
            input.delete()
            output.delete()
        }
    }

    @Test
    fun arscRenamesMatchingIdInPlace() {
        val arsc = minimalArsc(
            types = listOf("id"),
            keys = listOf("vigame_splash_container", "keep_me"),
            typeChunks = listOf(
                typeChunk(
                    typeId = 1,
                    entries = listOf(simpleEntry(0), simpleEntry(1))
                )
            )
        )
        val untouched = ArscRewriter.rewrite(arsc, emptyMap(), listOf("other*"))
        assertNull(untouched)

        val result = ArscRewriter.rewrite(arsc, emptyMap(), listOf("vigame*"))
        assertNotNull(result)
        assertEquals("id/a", result!!.nameMapping["id/vigame_splash_container"])
        assertFalse(result.nameMapping.containsKey("id/keep_me"))
        assertFalse(containsUtf16(result.bytes, "vigame_splash_container"))
        assertTrue(containsUtf16(result.bytes, "keep_me"))
        assertEquals(listOf(0, 1), entryKeys(result.bytes, typeId = 1))
    }

    @Test
    fun arscRetargetsSharedIdKeyWithoutRenamingOtherType() {
        val arsc = minimalArsc(
            types = listOf("id", "string"),
            keys = listOf("vigame_splash_container"),
            typeChunks = listOf(
                typeChunk(typeId = 1, entries = listOf(simpleEntry(0))),
                typeChunk(typeId = 2, entries = listOf(simpleEntry(0)))
            )
        )
        val result = ArscRewriter.rewrite(arsc, emptyMap(), listOf("vigame*"))
        assertNotNull(result)
        assertEquals("id/a", result!!.nameMapping["id/vigame_splash_container"])
        assertEquals("string/a", result.nameMapping["string/vigame_splash_container"])
        assertFalse(containsUtf16(result.bytes, "vigame_splash_container"))
        assertEquals(listOf(0), entryKeys(result.bytes, typeId = 1))
        assertEquals(listOf(0), entryKeys(result.bytes, typeId = 2))
    }

    @Test
    fun resourcesPbRenamesMatchingStringAndKeepsValue() {
        val table = Resources.ResourceTable.newBuilder()
            .addPackage(
                Resources.Package.newBuilder()
                    .setPackageId(Resources.PackageId.newBuilder().setId(0x7f))
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("string")
                            .addEntry(stringEntry("vigame_health_title", 0x0368, "健康提示"))
                            .addEntry(stringEntry("app_name", 0x0001, "Demo"))
                    )
            )
            .build()

        val registry = ResourceMappingRegistry()
        val result = AabResourceTableRewriter.rewriteResourcesPb(
            "base/resources.pb",
            table.toByteArray(),
            emptyMap(),
            StringBuilder(),
            logger,
            registry,
            listOf("vigame*")
        )
        assertNotNull(result)
        val type = Resources.ResourceTable.parseFrom(result).getPackage(0).getType(0)
        assertEquals("string", type.name)
        val renamed = type.getEntry(0)
        assertEquals("a", renamed.name)
        assertEquals(0x0368, renamed.entryId.id)
        assertEquals("健康提示", renamed.getConfigValue(0).value.item.str.value)
        assertEquals("app_name", type.getEntry(1).name)

        val sink = StringBuilder()
        registry.appendToMappingSink(sink)
        assertEquals(
            "## 资源 ID 映射\nstring/vigame_health_title -> string/a\n",
            sink.toString()
        )
    }

    @Test
    fun sameTypeDoesNotReuseExistingEntryName() {
        val table = Resources.ResourceTable.newBuilder()
            .addPackage(
                Resources.Package.newBuilder()
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("string")
                            .addEntry(stringEntry("a", 1, "kept"))
                            .addEntry(stringEntry("vigame_health_title", 2, "标题"))
                    )
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("id")
                            .addEntry(idEntry("vigame_splash_bg", 3))
                    )
            )
            .build()
        val result = AabResourceTableRewriter.rewriteResourcesPb(
            "base/resources.pb",
            table.toByteArray(),
            emptyMap(),
            StringBuilder(),
            logger,
            null,
            listOf("vigame*")
        )
        assertNotNull(result)
        val out = Resources.ResourceTable.parseFrom(result)
        val strings = out.getPackage(0).getType(0)
        assertEquals("a", strings.getEntry(0).name)
        assertEquals("b", strings.getEntry(1).name)
        assertEquals("c", out.getPackage(0).getType(1).getEntry(0).name)
    }

    @Test
    fun protoXmlRewritesStringReference() {
        val xml = Resources.XmlNode.newBuilder()
            .setElement(
                Resources.XmlElement.newBuilder()
                    .setName("TextView")
                    .addAttribute(
                        Resources.XmlAttribute.newBuilder()
                            .setName("text")
                            .setValue("@string/vigame_health_title")
                            .setCompiledItem(
                                Resources.Item.newBuilder().setRef(
                                    Resources.Reference.newBuilder()
                                        .setName("string/vigame_health_title")
                                )
                            )
                    )
            )
            .build()
        val out = CompiledXmlRewriter.rewrite(
            xml.toByteArray(),
            mapOf("string/vigame_health_title" to "string/a")
        )
        assertNotNull(out)
        val attr = Resources.XmlNode.parseFrom(out).element.getAttribute(0)
        assertEquals("@string/a", attr.value)
        assertEquals("string/a", attr.compiledItem.ref.name)
    }

    @Test
    fun arscRenamesMatchingStringInPlace() {
        val arsc = minimalArsc(
            types = listOf("id", "string"),
            keys = listOf("vigame_splash_bg", "vigame_health_title", "app_name"),
            typeChunks = listOf(
                typeChunk(typeId = 1, entries = listOf(simpleEntry(0))),
                typeChunk(typeId = 2, entries = listOf(simpleEntry(1), simpleEntry(2)))
            )
        )
        val result = ArscRewriter.rewrite(arsc, emptyMap(), listOf("vigame*"))
        assertNotNull(result)
        assertEquals("string/b", result!!.nameMapping["string/vigame_health_title"])
        assertEquals("id/a", result.nameMapping["id/vigame_splash_bg"])
        assertFalse(result.nameMapping.containsKey("string/app_name"))
        assertFalse(containsUtf16(result.bytes, "vigame_health_title"))
        assertTrue(containsUtf16(result.bytes, "app_name"))
        assertEquals(listOf(1, 2), entryKeys(result.bytes, typeId = 2))
    }

    private fun idEntry(name: String, entryId: Int): Resources.Entry.Builder =
        Resources.Entry.newBuilder()
            .setName(name)
            .setEntryId(Resources.EntryId.newBuilder().setId(entryId))

    private fun stringEntry(name: String, entryId: Int, value: String): Resources.Entry.Builder =
        Resources.Entry.newBuilder()
            .setName(name)
            .setEntryId(Resources.EntryId.newBuilder().setId(entryId))
            .addConfigValue(
                Resources.ConfigValue.newBuilder().setValue(
                    Resources.Value.newBuilder().setItem(
                        Resources.Item.newBuilder().setStr(
                            Resources.String.newBuilder().setValue(value)
                        )
                    )
                )
            )

    private fun containsUtf16(bytes: ByteArray, text: String): Boolean {
        val needle = text.toByteArray(Charsets.UTF_16LE)
        if (needle.isEmpty() || needle.size > bytes.size) return false
        for (i in 0..bytes.size - needle.size) {
            if (bytes.copyOfRange(i, i + needle.size).contentEquals(needle)) return true
        }
        return false
    }

    private fun entryKeys(arsc: ByteArray, typeId: Int): List<Int> {
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        val tableHeader = buf.getShort(2).toInt() and 0xFFFF
        val globalSize = buf.getInt(tableHeader + 4)
        val pkgStart = tableHeader + globalSize
        val keyStringsOff = buf.getInt(pkgStart + 276)
        val keyPoolStart = pkgStart + keyStringsOff
        val restStart = keyPoolStart + buf.getInt(keyPoolStart + 4)
        val restEnd = pkgStart + buf.getInt(pkgStart + 4)
        val keys = ArrayList<Int>()
        var pos = restStart
        while (pos + 8 <= restEnd) {
            val cType = buf.getShort(pos).toInt() and 0xFFFF
            val cSize = buf.getInt(pos + 4)
            if (cSize < 8 || pos + cSize > restEnd) break
            if (cType == 0x0201 && cSize >= 20 && (arsc[pos + 8].toInt() and 0xFF) == typeId) {
                val headerSize = buf.getShort(pos + 2).toInt() and 0xFFFF
                val entryCount = buf.getInt(pos + 12)
                val entriesStart = buf.getInt(pos + 16)
                for (i in 0 until entryCount) {
                    val off = buf.getInt(pos + headerSize + i * 4)
                    if (off == -1) continue
                    keys += buf.getInt(pos + entriesStart + off + 4)
                }
            }
            pos += cSize
        }
        return keys
    }

    private fun minimalArsc(
        types: List<String>,
        keys: List<String>,
        typeChunks: List<ByteArray>
    ): ByteArray {
        val global = utf16Pool(emptyList())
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

    private fun typeChunk(typeId: Int, entries: List<ByteArray>): ByteArray {
        val headerSize = 20
        val entriesStart = headerSize + entries.size * 4
        var cursor = 0
        val offsets = entries.map { entry ->
            val off = cursor
            cursor += entry.size
            off
        }
        val buf = ByteBuffer.allocate(entriesStart + cursor).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0x0201)
        buf.putShort(headerSize.toShort())
        buf.putInt(buf.capacity())
        buf.put(typeId.toByte())
        buf.put(0)
        buf.putShort(0)
        buf.putInt(entries.size)
        buf.putInt(entriesStart)
        offsets.forEach { buf.putInt(it) }
        entries.forEach { buf.put(it) }
        return buf.array()
    }

    private fun simpleEntry(key: Int): ByteArray {
        val buf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(8)
        buf.putShort(0)
        buf.putInt(key)
        buf.putShort(8)
        buf.put(0)
        buf.put(0)
        buf.putInt(0)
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
