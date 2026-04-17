package com.aabres.resguard.internal

/**
 * APK 专用的 [ResObfuscator.Hook]：
 *
 * ZIP 内部 `resources.arsc` 条目命中时，把全局值字符串池里与映射表匹配的路径替换为新路径，
 * 使 AssetManager 在运行时能按新路径读取文件型资源。
 */
internal object ApkResourceTableRewriter : ResObfuscator.Hook {
    override fun rewriteEntry(
        entryName: String,
        rawBytes: ByteArray,
        mapping: Map<String, String>
    ): ByteArray? {
        if (entryName != "resources.arsc") return null
        return ArscRewriter.rewriteGlobalValuePool(rawBytes, mapping)
    }
}
