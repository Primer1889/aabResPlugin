package com.aabres.resguard.internal

import com.android.aapt.Resources
import org.gradle.api.logging.Logging
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ResObfuscatorBundleIntegrationTest {

    private val logger = Logging.getLogger(ResObfuscatorBundleIntegrationTest::class.java)

    @Test
    fun bundleProcessZipObfuscatesStyleInResourcesPb() {
        val table = Resources.ResourceTable.newBuilder()
            .addPackage(
                Resources.Package.newBuilder()
                    .setPackageId(Resources.PackageId.newBuilder().setId(0x7f))
                    .setPackageName("com.example.app")
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("style")
                            .setTypeId(Resources.TypeId.newBuilder().setId(5))
                            .addEntry(
                                Resources.Entry.newBuilder()
                                    .setName("Theme.AabResGuardDemo")
                                    .addConfigValue(
                                        Resources.ConfigValue.newBuilder()
                                            .setValue(
                                                Resources.Value.newBuilder()
                                                    .setCompoundValue(
                                                        Resources.CompoundValue.newBuilder()
                                                            .setStyle(
                                                                Resources.Style.newBuilder()
                                                                    .setParent(
                                                                        Resources.Reference.newBuilder()
                                                                            .setName("Theme.Material")
                                                                    )
                                                            )
                                                    )
                                            )
                                    )
                            )
                    )
            )
            .build()

        val input = File.createTempFile("resguard-in", ".aab")
        val output = File.createTempFile("resguard-out", ".aab")
        try {
            writeMinimalBundle(input, table.toByteArray())

            val mappingSink = StringBuilder()
            ResObfuscator.processZip(
                mode = ResObfuscator.Mode.BUNDLE,
                enabled = true,
                verbose = true,
                whiteList = emptyList(),
                input = input,
                output = output,
                mappingSink = mappingSink,
                logger = logger,
                hook = BundleResourceHook
            )

            val outPb = readZipEntry(output, "base/resources.pb")
            assertNotNull(outPb)
            val outTable = Resources.ResourceTable.parseFrom(outPb)
            val entryName = outTable.getPackage(0).getType(0).getEntry(0).name
            assertEquals("a", entryName)

            val mappingText = mappingSink.toString()
            assertTrue(mappingText.contains("## mappings"))
            assertEquals(1, ResourceMapping.countMappingLinesForLogical(mappingText, "style/Theme.AabResGuardDemo"))
            assertTrue(mappingText.contains("style/Theme.AabResGuardDemo -> style/a"))
        } finally {
            input.delete()
            output.delete()
        }
    }

    @Test
    fun bundleRewritesManifestStyleReference() {
        val table = Resources.ResourceTable.newBuilder()
            .addPackage(
                Resources.Package.newBuilder()
                    .setPackageId(Resources.PackageId.newBuilder().setId(0x7f))
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("style")
                            .addEntry(
                                Resources.Entry.newBuilder()
                                    .setName("Theme.AabResGuardDemo")
                                    .addConfigValue(
                                        Resources.ConfigValue.newBuilder()
                                            .setValue(
                                                Resources.Value.newBuilder()
                                                    .setCompoundValue(
                                                        Resources.CompoundValue.newBuilder()
                                                            .setStyle(Resources.Style.newBuilder())
                                                    )
                                            )
                                    )
                            )
                    )
            )
            .build()

        val manifestProto = Resources.XmlNode.newBuilder()
            .setElement(
                Resources.XmlElement.newBuilder()
                    .setName("manifest")
                    .addAttribute(
                        Resources.XmlAttribute.newBuilder()
                            .setName("theme")
                            .setValue("@style/Theme.AabResGuardDemo")
                    )
            )
            .build()

        val input = File.createTempFile("resguard-manifest-in", ".aab")
        val output = File.createTempFile("resguard-manifest-out", ".aab")
        try {
            ZipOutputStream(input.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("base/resources.pb"))
                zos.write(table.toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("base/manifest/AndroidManifest.xml"))
                zos.write(manifestProto.toByteArray())
                zos.closeEntry()
            }

            ResObfuscator.processZip(
                mode = ResObfuscator.Mode.BUNDLE,
                enabled = true,
                verbose = false,
                whiteList = emptyList(),
                input = input,
                output = output,
                mappingSink = StringBuilder(),
                logger = logger,
                hook = BundleResourceHook
            )

            val outManifest = readZipEntry(output, "base/manifest/AndroidManifest.xml")
            assertNotNull(outManifest)
            val themeAttr = Resources.XmlNode.parseFrom(outManifest!!)
                .element.getAttributeList()
                .first { it.name == "theme" }
            assertEquals("@style/a", themeAttr.value)
        } finally {
            input.delete()
            output.delete()
        }
    }

    @Test
    fun bundleUnifiedMappingOneLineForDrawableFile() {
        val table = Resources.ResourceTable.newBuilder()
            .addPackage(
                Resources.Package.newBuilder()
                    .setPackageId(Resources.PackageId.newBuilder().setId(0x7f))
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("drawable")
                            .addEntry(
                                Resources.Entry.newBuilder()
                                    .setName("icon")
                                    .addConfigValue(
                                        Resources.ConfigValue.newBuilder()
                                            .setValue(
                                                Resources.Value.newBuilder()
                                                    .setItem(
                                                        Resources.Item.newBuilder()
                                                            .setFile(
                                                                Resources.FileReference.newBuilder()
                                                                    .setPath("res/drawable/icon.png")
                                                            )
                                                    )
                                            )
                                    )
                            )
                    )
            )
            .build()

        val input = File.createTempFile("resguard-drawable-in", ".aab")
        val output = File.createTempFile("resguard-drawable-out", ".aab")
        try {
            ZipOutputStream(input.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("base/resources.pb"))
                zos.write(table.toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("base/res/drawable/icon.png"))
                zos.write(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47))
                zos.closeEntry()
            }

            val mappingSink = StringBuilder()
            ResObfuscator.processZip(
                mode = ResObfuscator.Mode.BUNDLE,
                enabled = true,
                verbose = false,
                whiteList = emptyList(),
                input = input,
                output = output,
                mappingSink = mappingSink,
                logger = logger,
                hook = BundleResourceHook
            )

            val mappingText = mappingSink.toString()
            assertFalse(mappingText.contains("## resource names"))
            assertEquals(1, ResourceMapping.countMappingLinesForLogical(mappingText, "drawable/icon"))
            assertTrue(
                "应仅输出带 base/res 的路径映射",
                mappingText.contains("drawable/icon -> base/res/")
            )
            assertFalse(
                "不应再单独输出 resources.pb 的 type/entry 短名行",
                mappingText.contains("drawable/icon -> ") &&
                    mappingText.lines().count { it.startsWith("drawable/icon ->") && !it.contains("base/res/") } > 0
            )

            val outTable = Resources.ResourceTable.parseFrom(readZipEntry(output, "base/resources.pb")!!)
            val entryName = outTable.getPackage(0).getType(0).getEntry(0).name
            val typeName = outTable.getPackage(0).getType(0).name
            assertFalse(entryName == "icon" && typeName == "drawable")

            val mappingLine = mappingText.lines().first { it.startsWith("drawable/icon ->") }
            val newZipPath = mappingLine.substringAfter(" -> ")
            val inner = newZipPath.removePrefix("base/res/")
            val newTypeDir = inner.substringBefore('/')
            val newFileBase = inner.substringAfter('/').substringBeforeLast('.')
            assertEquals(newFileBase, entryName)
            assertEquals("drawable", typeName)
        } finally {
            input.delete()
            output.delete()
        }
    }

    @Test
    fun bundleObfuscatesStyleStoredAsProtoXmlFileItem() {
        val table = Resources.ResourceTable.newBuilder()
            .addPackage(
                Resources.Package.newBuilder()
                    .setPackageId(Resources.PackageId.newBuilder().setId(0x7f))
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("style")
                            .addEntry(
                                Resources.Entry.newBuilder()
                                    .setName("Theme.AabResGuardDemo")
                                    .addConfigValue(
                                        Resources.ConfigValue.newBuilder()
                                            .setValue(
                                                Resources.Value.newBuilder()
                                                    .setItem(
                                                        Resources.Item.newBuilder()
                                                            .setFile(
                                                                Resources.FileReference.newBuilder()
                                                                    .setPath("res/values/themes.xml")
                                                                    .setType(
                                                                        Resources.FileReference.Type.PROTO_XML
                                                                    )
                                                            )
                                                    )
                                            )
                                    )
                            )
                    )
            )
            .build()

        val input = File.createTempFile("resguard-in2", ".aab")
        val output = File.createTempFile("resguard-out2", ".aab")
        try {
            writeMinimalBundle(input, table.toByteArray())
            val mappingSink = StringBuilder()
            ResObfuscator.processZip(
                mode = ResObfuscator.Mode.BUNDLE,
                enabled = true,
                verbose = false,
                whiteList = emptyList(),
                input = input,
                output = output,
                mappingSink = mappingSink,
                logger = logger,
                hook = BundleResourceHook
            )
            val outTable = Resources.ResourceTable.parseFrom(readZipEntry(output, "base/resources.pb")!!)
            assertEquals("a", outTable.getPackage(0).getType(0).getEntry(0).name)
            assertTrue(mappingSink.contains("## mappings"))
            assertTrue(mappingSink.contains("style/Theme.AabResGuardDemo -> style/a"))
        } finally {
            input.delete()
            output.delete()
        }
    }

    private fun writeMinimalBundle(file: File, resourcesPb: ByteArray) {
        ZipOutputStream(file.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("base/resources.pb"))
            zos.write(resourcesPb)
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("base/res/values/themes.xml"))
            zos.write("<resources/>".toByteArray())
            zos.closeEntry()
        }
    }

    private fun readZipEntry(zip: File, name: String): ByteArray? {
        ZipFile(zip).use { zf ->
            val entry = zf.getEntry(name) ?: return null
            return zf.getInputStream(entry).use { it.readBytes() }
        }
    }
}
