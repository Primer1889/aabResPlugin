package com.aabres.resguard.internal

/**
 * 在资源表改名后，同步更新 Manifest / res XML 中的 @style/ 等字面量引用。
 */
internal object CompiledXmlRewriter {

    fun shouldRewrite(entryPath: String): Boolean {
        val n = entryPath.replace('\\', '/').lowercase()
        if (!n.endsWith(".xml")) return false
        if (n.contains("/resources.pb") || n.contains("/resources.arsc")) return false
        return n.contains("/res/") ||
            n.endsWith("androidmanifest.xml") ||
            n.contains("/manifest/")
    }

    fun rewrite(bytes: ByteArray, nameMapping: Map<String, String>): ByteArray? {
        if (nameMapping.isEmpty()) return null
        ProtoXmlRewriter.tryRewrite(bytes, nameMapping)?.let { return it }
        return BinaryXmlRewriter.rewrite(bytes, nameMapping)
    }
}
