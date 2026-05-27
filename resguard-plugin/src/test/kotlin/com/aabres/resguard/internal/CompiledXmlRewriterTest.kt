package com.aabres.resguard.internal

import com.android.aapt.Resources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompiledXmlRewriterTest {

    @Test
    fun rewritesProtoXmlStyleReference() {
        val manifest = Resources.XmlNode.newBuilder()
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

        val mapping = mapOf("style/Theme.AabResGuardDemo" to "style/a")
        val out = CompiledXmlRewriter.rewrite(manifest.toByteArray(), mapping)
        assertNotNull(out)
        val parsed = Resources.XmlNode.parseFrom(out!!)
        val value = parsed.element.getAttribute(0).value
        assertEquals("@style/a", value)
    }

    @Test
    fun shouldRewriteManifestPath() {
        assertTrue(CompiledXmlRewriter.shouldRewrite("base/manifest/AndroidManifest.xml"))
        assertTrue(CompiledXmlRewriter.shouldRewrite("AndroidManifest.xml"))
    }
}
