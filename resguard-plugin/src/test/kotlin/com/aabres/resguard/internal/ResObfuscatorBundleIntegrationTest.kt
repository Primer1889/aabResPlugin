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
            assertTrue(mappingText.contains("## res 文件名映射"))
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
            assertTrue(mappingText.contains("## res 路径映射"))
            assertTrue(mappingText.contains("## res 文件名映射"))
            val fileLines = mappingText.lines().filter { it.startsWith("base/res/drawable/icon.png -> ") }
            assertEquals(1, fileLines.size)
            assertFalse(
                "不应再单独输出 resources.pb 的 type/entry 短名行",
                mappingText.lines().any { it.startsWith("drawable/icon ->") }
            )

            val outTable = Resources.ResourceTable.parseFrom(readZipEntry(output, "base/resources.pb")!!)
            val entryName = outTable.getPackage(0).getType(0).getEntry(0).name
            val typeName = outTable.getPackage(0).getType(0).name
            assertFalse(entryName == "icon" && typeName == "drawable")

            val newZipPath = fileLines.single().substringAfter(" -> ")
            assertTrue(newZipPath.startsWith("base/res/"))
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
    fun whitelistSkipIsNotWrittenToMappingFile() {
        val input = File.createTempFile("resguard-wl-in", ".aab")
        val output = File.createTempFile("resguard-wl-out", ".aab")
        try {
            ZipOutputStream(input.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("base/res/anim/btn_checkbox_to_checked_box_inner_merged_animation.xml"))
                zip.write("<anim/>".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("base/res/layout/foo.xml"))
                zip.write("<layout/>".toByteArray())
                zip.closeEntry()
            }
            val mappingSink = StringBuilder()
            ResObfuscator.processZip(
                mode = ResObfuscator.Mode.BUNDLE,
                enabled = true,
                verbose = true,
                whiteList = listOf("res/anim/*"),
                input = input,
                output = output,
                mappingSink = mappingSink,
                logger = logger
            )
            val text = mappingSink.toString()
            assertFalse(text.contains("SKIP:"))
            assertFalse(text.contains("btn_checkbox_to_checked_box_inner_merged_animation"))
            assertTrue(text.contains("base/res/layout/foo.xml -> "))
        } finally {
            input.delete()
            output.delete()
        }
    }

    @Test
    fun configuredRuleLeavesUnmatchedResourcesUntouched() {
        val table = Resources.ResourceTable.newBuilder()
            .addPackage(
                Resources.Package.newBuilder()
                    .setPackageId(Resources.PackageId.newBuilder().setId(0x7f))
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("drawable")
                            .addEntry(fileEntry("abc_ab_share_pack_mtrl_alpha", "res/drawable-xxhdpi/abc_ab_share_pack_mtrl_alpha.9.png"))
                            .addEntry(fileEntry("vigame_splash_bg", "res/drawable-xxhdpi/vigame_splash_bg.9.png"))
                    )
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("color")
                            .addEntry(
                                Resources.Entry.newBuilder()
                                    .setName("vigame_theme")
                                    .setEntryId(Resources.EntryId.newBuilder().setId(9))
                            )
                    )
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("id")
                            .addEntry(
                                Resources.Entry.newBuilder()
                                    .setName("vigame_splash_tip")
                                    .setEntryId(Resources.EntryId.newBuilder().setId(1))
                            )
                            .addEntry(
                                Resources.Entry.newBuilder()
                                    .setName("title")
                                    .setEntryId(Resources.EntryId.newBuilder().setId(2))
                            )
                    )
            )
            .build()

        val input = File.createTempFile("resguard-rule-in", ".aab")
        val output = File.createTempFile("resguard-rule-out", ".aab")
        try {
            ZipOutputStream(input.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("base/resources.pb"))
                zos.write(table.toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("base/res/drawable-xxhdpi/abc_ab_share_pack_mtrl_alpha.9.png"))
                zos.write(byteArrayOf(1))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("base/res/drawable-xxhdpi/vigame_splash_bg.9.png"))
                zos.write(byteArrayOf(2))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("base/res/layout/activity_main.xml"))
                zos.write("<layout/>".toByteArray())
                zos.closeEntry()
            }

            val mappingSink = StringBuilder()
            ResObfuscator.processZip(
                mode = ResObfuscator.Mode.BUNDLE,
                enabled = true,
                verbose = true,
                whiteList = emptyList(),
                idObfuscateList = listOf("vigame*"),
                input = input,
                output = output,
                mappingSink = mappingSink,
                logger = logger,
                hook = BundleResourceHook
            )

            val text = mappingSink.toString()
            assertFalse(text.contains("SKIP:"))
            assertTrue(text.contains("base/res/drawable-xxhdpi/abc_ab_share_pack_mtrl_alpha.9.png -> "))
            assertTrue(text.contains("base/res/layout/activity_main.xml -> "))
            assertFalse(text.contains("drawable/abc_ab_share_pack_mtrl_alpha ->"))
            assertFalse(text.contains("color/vigame_theme ->"))
            assertFalse(text.contains("id/title ->"))
            assertTrue(text.contains("id/vigame_splash_tip -> id/"))
            val abcLine = text.lines()
                .single { it.startsWith("base/res/drawable-xxhdpi/abc_ab_share_pack_mtrl_alpha.9.png -> ") }
            val vigameLine = text.lines()
                .single { it.startsWith("base/res/drawable-xxhdpi/vigame_splash_bg.9.png -> ") }
            assertTrue(abcLine.substringAfter(" -> ").endsWith(".9.png"))
            assertTrue(vigameLine.substringAfter(" -> ").endsWith(".9.png"))

            ZipFile(output).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.toSet()
                assertFalse(names.contains("base/res/drawable-xxhdpi/abc_ab_share_pack_mtrl_alpha.9.png"))
                assertFalse(names.contains("base/res/layout/activity_main.xml"))
                assertTrue(names.contains(abcLine.substringAfter(" -> ")))
                assertTrue(names.contains(vigameLine.substringAfter(" -> ")))
            }

            val outTable = Resources.ResourceTable.parseFrom(readZipEntry(output, "base/resources.pb")!!)
            val drawables = outTable.getPackage(0).typeList.first { it.name == "drawable" }
            val abcPath = abcLine.substringAfter(" -> ").removePrefix("base/")
            assertEquals(ResourceMapping.entryStem(abcPath.substringAfterLast('/')), drawables.getEntry(0).name)
            assertEquals(abcPath, drawables.getEntry(0).getConfigValue(0).value.item.file.path)
            val vigamePath = vigameLine.substringAfter(" -> ").removePrefix("base/")
            assertEquals(ResourceMapping.entryStem(vigamePath.substringAfterLast('/')), drawables.getEntry(1).name)
            assertEquals(vigamePath, drawables.getEntry(1).getConfigValue(0).value.item.file.path)
            assertEquals("vigame_theme", outTable.getPackage(0).typeList.first { it.name == "color" }.getEntry(0).name)
            val ids = outTable.getPackage(0).typeList.first { it.name == "id" }
            assertEquals("a", ids.getEntry(0).name)
            assertEquals("title", ids.getEntry(1).name)
        } finally {
            input.delete()
            output.delete()
        }
    }

    private fun fileEntry(name: String, path: String): Resources.Entry.Builder =
        Resources.Entry.newBuilder()
            .setName(name)
            .addConfigValue(
                Resources.ConfigValue.newBuilder().setValue(
                    Resources.Value.newBuilder().setItem(
                        Resources.Item.newBuilder().setFile(
                            Resources.FileReference.newBuilder().setPath(path)
                        )
                    )
                )
            )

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
            assertTrue(mappingSink.contains("## res 文件名映射"))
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
