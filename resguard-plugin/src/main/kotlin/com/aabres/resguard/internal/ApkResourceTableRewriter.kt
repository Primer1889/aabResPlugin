package com.aabres.resguard.internal

import org.gradle.api.logging.Logger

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
        mapping: Map<String, String>,
        logger: Logger
    ): ByteArray? {
        if (entryName != "resources.arsc") return null
        val rewritten = ArscRewriter.rewriteGlobalValuePool(rawBytes, mapping)
        if (rewritten == null) {
            logger.lifecycle("[ResGuard] resources.arsc: 未命中任何映射条目，跳过重写")
        } else {
            logger.lifecycle(
                "[ResGuard] resources.arsc 重写完成：原大小=${rawBytes.size}B，新大小=${rewritten.size}B"
            )
        }
        return rewritten
    }
}
