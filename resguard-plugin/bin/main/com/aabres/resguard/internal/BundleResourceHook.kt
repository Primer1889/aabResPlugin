package com.aabres.resguard.internal

import org.gradle.api.logging.Logger

/**
 * AAB 专用 [ResObfuscator.Hook]：同时处理各模块的 `resources.pb` 与 `resources.arsc`（若存在）。
 *
 * APK 仅含根目录 `resources.arsc`；AAB 常见为 `base/resources.pb`，部分 AGP 版本还会打入 `base/resources.arsc`。
 * 仅改 res 文件而不改资源表时，bundletool 从 AAB 生成的 APK 仍会保留原始 style 名。
 */
internal object BundleResourceHook : ResObfuscator.Hook {

    override fun rewriteEntry(
        entryName: String,
        rawBytes: ByteArray,
        mapping: Map<String, String>,
        mappingSink: StringBuilder,
        logger: Logger
    ): ByteArray? {
        val normalized = entryName.replace('\\', '/')
        return when {
            BundlePathMapping.isResourcesPb(normalized) ->
                AabResourceTableRewriter.rewriteResourcesPb(
                    normalized, rawBytes, mapping, mappingSink, logger
                )
            BundlePathMapping.isResourcesArsc(normalized) ->
                ApkResourceTableRewriter.rewriteResourcesArsc(
                    normalized, rawBytes, mapping, mappingSink, logger
                )
            else -> null
        }
    }
}
