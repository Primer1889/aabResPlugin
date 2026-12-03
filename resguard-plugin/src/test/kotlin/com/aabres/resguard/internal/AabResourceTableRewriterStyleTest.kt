package com.aabres.resguard.internal

import com.android.aapt.Resources
import org.gradle.api.logging.Logging
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AabResourceTableRewriterStyleTest {

    private val logger = Logging.getLogger(AabResourceTableRewriterStyleTest::class.java)

    @Test
    fun rewritesStyleEntryNamesWithoutFileMapping() {
        val table = Resources.ResourceTable.newBuilder()
            .addPackage(
                Resources.Package.newBuilder()
                    .setPackageId(Resources.PackageId.newBuilder().setId(0x7f))
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("style")
                            .addEntry(
                                Resources.Entry.newBuilder()
                                    .setName("Theme.App")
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

        val raw = table.toByteArray()
        val registry = ResourceMappingRegistry()
        val result = AabResourceTableRewriter.rewriteResourcesPb(
            "base/resources.pb",
            raw,
            emptyMap(),
            StringBuilder(),
            logger,
            registry
        )

        assertNotNull(result)
        val out = Resources.ResourceTable.parseFrom(result!!)
        val entryName = out.getPackage(0).getType(0).getEntry(0).name
        assertEquals("style", out.getPackage(0).getType(0).name)
        assertEquals("a", entryName)
        val mappingSink = StringBuilder()
        registry.appendToMappingSink(mappingSink)
        assertEquals("## res 文件名映射\nstyle/Theme.App -> style/a\n", mappingSink.toString())
    }

    @Test
    fun rewritesStyleWhenTypeNameEmptyButCompoundStylePresent() {
        val table = Resources.ResourceTable.newBuilder()
            .addPackage(
                Resources.Package.newBuilder()
                    .setPackageId(Resources.PackageId.newBuilder().setId(0x7f))
                    .addType(
                        Resources.Type.newBuilder()
                            .addEntry(
                                Resources.Entry.newBuilder()
                                    .setName("Theme.App")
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

        val registry = ResourceMappingRegistry()
        val result = AabResourceTableRewriter.rewriteResourcesPb(
            "base/resources.pb",
            table.toByteArray(),
            emptyMap(),
            StringBuilder(),
            logger,
            registry
        )

        assertNotNull(result)
        assertEquals("a", Resources.ResourceTable.parseFrom(result!!).getPackage(0).getType(0).getEntry(0).name)
        assertEquals("style/Theme.App", registry.toXmlNameMapping().keys.single())
    }

    @Test
    fun doesNotRewriteStringEntriesWithoutFileMapping() {
        val table = Resources.ResourceTable.newBuilder()
            .addPackage(
                Resources.Package.newBuilder()
                    .setPackageId(Resources.PackageId.newBuilder().setId(0x7f))
                    .addType(
                        Resources.Type.newBuilder()
                            .setName("string")
                            .addEntry(
                                Resources.Entry.newBuilder()
                                    .setName("app_name")
                                    .addConfigValue(
                                        Resources.ConfigValue.newBuilder()
                                            .setValue(
                                                Resources.Value.newBuilder()
                                                    .setItem(
                                                        Resources.Item.newBuilder()
                                                            .setStr(
                                                                Resources.String.newBuilder()
                                                                    .setValue("Demo")
                                                            )
                                                    )
                                            )
                                    )
                            )
                    )
            )
            .build()

        val result = AabResourceTableRewriter.rewriteResourcesPb(
            "base/resources.pb",
            table.toByteArray(),
            emptyMap(),
            StringBuilder(),
            logger
        )

        assertNull(result)
    }
}
