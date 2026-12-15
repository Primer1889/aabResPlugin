package com.aabres.resguard.internal

import org.gradle.api.logging.Logger
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * 资源混淆核心：读取 APK 或 AAB（均为 ZIP 格式），对 res 目录下非白名单文件进行短名重写，
 * 并将重命名映射追加写入调用方提供的 [StringBuilder]。
 *
 * 设计说明：
 * - APK 模式：混淆 res 目录下的资源；resources.arsc、AndroidManifest.xml 等保留在白名单中。
 * - AAB 模式：混淆 base 下的 res 目录；resources.pb、manifest 目录等保留在白名单中。
 * - 不会修改 resources.arsc 或 resources.pb 本身；如需达到 AndResGuard 级别的完整混淆，
 *   需要后续接入 AAPT2 proto / ARSC 二进制解析来同步更新资源索引表，已通过 [Hook] 预留扩展点。
 * - 输出的 ZIP 始终保持与输入相同的目录结构与压缩级别，避免打包后签名校验失败。
 * - 每次 [processZip] 新建 [ResourceMappingRegistry] 与 [NameGenerator]，不读取历史映射文件。
 */
internal object ResObfuscator {

    enum class Mode { APK, BUNDLE }

    /**
     * 可选扩展：外部可通过 [Hook] 对 resources.arsc / resources.pb 做进一步修正。
     * 默认实现为直通返回 null 表示不改写。
     */
    interface Hook {
        fun rewriteEntry(
            entryName: String,
            rawBytes: ByteArray,
            mapping: Map<String, String>,
            mappingSink: StringBuilder,
            logger: Logger
        ): ByteArray?

        companion object {
            val NOOP: Hook = object : Hook {
                override fun rewriteEntry(
                    entryName: String,
                    rawBytes: ByteArray,
                    mapping: Map<String, String>,
                    mappingSink: StringBuilder,
                    logger: Logger
                ): ByteArray? = null
            }
        }
    }

    /**
     * 处理单个 ZIP（APK 或 AAB 的 base）：
     * - 若 [enabled] 为 false，执行直通复制。映射文件不记录跳过原因。
     * - 否则对非白名单 res 文件做路径和文件名混淆。[idObfuscateList] 不参与路径筛选。
     * - [arscRemoveList] 命中的资源路径会从资源表删掉对应配置值，文件也不再写入输出包。
     */
    fun processZip(
        mode: Mode,
        enabled: Boolean,
        verbose: Boolean,
        whiteList: List<String>,
        idObfuscateList: List<String> = emptyList(),
        arscRemoveList: List<String> = emptyList(),
        input: File,
        output: File,
        mappingSink: StringBuilder,
        logger: Logger,
        hook: Hook = Hook.NOOP
    ) {
        output.parentFile?.mkdirs()

        mappingSink.appendLine("## archive: ${input.name}")
        logger.lifecycle(
            "[ResGuard] processZip START mode=$mode, in=${input.absolutePath} (${input.length()}B), " +
                "out=${output.absolutePath}, hook=${hook.javaClass.simpleName}"
        )
        val removeMatcher = ArscRemoveMatcher(arscRemoveList)
        if (!enabled) {
            logger.lifecycle("[ResGuard] enable=false，直通复制: ${input.name}")
            input.copyTo(output, overwrite = true)
            return
        }
        if (removeMatcher.enabled) {
            logger.lifecycle("[ResGuard] 资源值删除规则: ${removeMatcher.patterns.joinToString()}")
        }

        val matcher = GlobMatcher(whiteList)
        val resPrefix = when (mode) {
            Mode.APK -> "res/"
            Mode.BUNDLE -> "base/res/"
        }
        logger.lifecycle(
            "[ResGuard] 仅处理 $resPrefix 目录下的资源文件，其它条目（manifest/arsc/dex/assets/lib/META-INF 等）原样透传"
        )
        whiteList.filter { !isResWhitelistPatternInScope(it) }.takeIf { it.isNotEmpty() }?.let { outOfScope ->
            logger.info(
                "[ResGuard] 注意：以下白名单项不针对 res 路径匹配（仅写 res/ 或 base/res/ 的规则会参与 res 白名单）：$outOfScope"
            )
        }

        val originalEntries = mutableListOf<String>()
        ZipFile(input).use { zf ->
            val it = zf.entries()
            while (it.hasMoreElements()) {
                originalEntries += it.nextElement().name
            }
        }
        val resScopeCount = originalEntries.count { !it.endsWith("/") && it.startsWith(resPrefix) }
        logger.lifecycle(
            "[ResGuard] 扫描完成：共 ${originalEntries.size} 个条目，其中 $resScopeCount 个落在 $resPrefix 范围内"
        )

        // 路径和文件名每次打包重新随机，但不能占用包里已经存在的目录名或文件名。
        val generator = NameGenerator.randomAvoiding(existingResNames(originalEntries, resPrefix))
        val dirNameCache = HashMap<String, String>()
        val mappingRegistry = ResourceMappingRegistry()
        val usedNewNames = HashSet<String>()

        for (name in originalEntries) {
            val normalized = normalizeZipEntryName(name)
            if (normalized.endsWith("/")) continue
            if (!normalized.startsWith(resPrefix)) continue
            if (removeMatcher.matchesZipEntry(normalized)) continue
            if (matchesResWhitelist(matcher, normalized, mode)) {
                continue
            }

            val inner = normalized.substring(resPrefix.length)
            val slash = inner.indexOf('/')
            if (slash <= 0) continue
            val typeDir = inner.substring(0, slash)
            val fileName = inner.substring(slash + 1)
            val ext = ResourceMapping.fileSuffix(fileName)

            val newTypeDir = dirNameCache.getOrPut(typeDir) { generator.next() }
            var newFile: String
            do {
                newFile = generator.next() + ext
            } while (!usedNewNames.add("$newTypeDir/$newFile"))

            mappingRegistry.recordZipPath(normalized, "$resPrefix$newTypeDir/$newFile")
        }

        val pathMapping = mappingRegistry.pathMapping()
        val tablePayloadOverrides = HashMap<String, ByteArray>()
        val resourceIdRemap = LinkedHashMap<Int, Int>()
        val removedPaths = LinkedHashSet<String>()
        if (idObfuscateList.isNotEmpty()) {
            logger.lifecycle("[ResGuard] 资源名称混淆规则: ${idObfuscateList.joinToString()}")
        }
        preRewriteResourceTables(
            input, pathMapping, mappingSink, logger, mappingRegistry, tablePayloadOverrides,
            resourceIdRemap, idObfuscateList, removeMatcher, removedPaths
        )

        var hookRewritten = tablePayloadOverrides.size
        var resourceTableRewritten = tablePayloadOverrides.size
        var xmlRewritten = 0
        val outputFile = resolveOutputFile(input, output)
        ZipFile(input).use { zf ->
            ZipOutputStream(BufferedOutputStream(FileOutputStream(outputFile))).use { zos ->
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                val iter = zf.entries()
                while (iter.hasMoreElements()) {
                    val entry = iter.nextElement()
                    val oldName = normalizeZipEntryName(entry.name)
                    if (removeMatcher.matchesZipEntry(oldName)) {
                        if (!entry.isDirectory) {
                            removedPaths += removeMatcher.canonicalResourcePath(oldName)
                            if (verbose) logger.lifecycle("[ResGuard] 删除资源文件 $oldName")
                        }
                        continue
                    }
                    val newName = pathMapping[oldName] ?: oldName

                    val raw = if (entry.isDirectory) ByteArray(0)
                    else zf.getInputStream(entry).use { stream -> stream.readBytes() }

                    var payload = tablePayloadOverrides[oldName] ?: raw
                    if (payload === raw) {
                        val rewritten = hook.rewriteEntry(oldName, raw, pathMapping, mappingSink, logger)
                        if (rewritten != null) {
                            payload = rewritten
                            hookRewritten++
                            if (BundlePathMapping.isResourcesPb(oldName) ||
                                BundlePathMapping.isResourcesArsc(oldName)
                            ) {
                                resourceTableRewritten++
                            }
                        }
                    }

                    if (resourceIdRemap.isNotEmpty() &&
                        !BundlePathMapping.isResourcesArsc(oldName) &&
                        !BundlePathMapping.isResourcesPb(oldName)
                    ) {
                        val dex = DexChecksum.isDexEntry(oldName)
                        val patched = if (dex) {
                            DexResourceIdPatcher.patch(payload, resourceIdRemap)
                        } else {
                            ResourceIdPatcher.patchBytes(payload, resourceIdRemap)
                        }
                        if (patched != null) {
                            if (dex) DexChecksum.recompute(patched)
                            payload = patched
                        }
                    }

                    val xmlNameMapping = mappingRegistry.toXmlNameMapping()
                    if (CompiledXmlRewriter.shouldRewrite(oldName) && xmlNameMapping.isNotEmpty()) {
                        val xmlOut = CompiledXmlRewriter.rewrite(payload, xmlNameMapping)
                        if (xmlOut != null) {
                            payload = xmlOut
                            xmlRewritten++
                        }
                    }

                    val outEntry = cloneEntry(entry, newName, payload)
                    zos.putNextEntry(outEntry)
                    if (!entry.isDirectory) zos.write(payload)
                    zos.closeEntry()

                    if (verbose && oldName != newName) {
                        logger.lifecycle("[ResGuard] $oldName -> $newName")
                    }
                }
            }
        }

        mappingRegistry.appendToMappingSink(mappingSink)
        if (removedPaths.isNotEmpty()) {
            mappingSink.appendLine()
            mappingSink.appendLine("## 资源值删除")
            for (path in removedPaths) mappingSink.appendLine(path)
        }

        if (outputFile != output) {
            outputFile.copyTo(output, overwrite = true)
            outputFile.delete()
        }

        logger.lifecycle(
            "[ResGuard] processZip DONE mode=$mode, ${input.name} -> ${output.name}, " +
                "重命名 ${pathMapping.size} 项, 目录 ${dirNameCache.size} 个, 资源表 $resourceTableRewritten 个, " +
                "XML 引用 $xmlRewritten 个, 资源映射 ${mappingRegistry.size()} 条, " +
                "资源值删除 ${removedPaths.size} 条, 输出大小=${output.length()}B"
        )
        if (mode == Mode.BUNDLE && enabled && resourceTableRewritten == 0) {
            logger.warn(
                "[ResGuard] AAB 内未改写任何 resources.pb/resources.arsc；" +
                    "style 等资源名将无法混淆。请确认 bundle 含 base/resources.pb 且已执行 bundle<Variant> 后再跑 resGuard<Variant>Bundle。"
            )
        }
        if (enabled && !mappingRegistry.isEmpty() && xmlRewritten == 0) {
            logger.warn(
                "[ResGuard] 已收集 ${mappingRegistry.size()} 条资源映射，但未改写任何 Manifest/res XML。" +
                    "请确认 AAB/APK 内 Manifest 与 layout 为可解析的 compiled XML。"
            )
        }
    }

    private fun normalizeZipEntryName(name: String): String =
        name.replace('\\', '/').trimStart('/')

    /** 已有资源目录、逻辑类型名、文件主名。新短名必须避开它们。 */
    private fun existingResNames(entries: List<String>, resPrefix: String): Set<String> {
        val names = HashSet<String>()
        for (raw in entries) {
            val normalized = normalizeZipEntryName(raw)
            if (normalized.endsWith('/') || !normalized.startsWith(resPrefix)) continue
            val inner = normalized.substring(resPrefix.length)
            val slash = inner.indexOf('/')
            if (slash <= 0) continue
            val typeDir = inner.substring(0, slash)
            val fileName = inner.substring(slash + 1)
            if (typeDir.isNotEmpty()) {
                names.add(typeDir)
                val logicalType = typeDir.substringBefore('-')
                if (logicalType.isNotEmpty()) names.add(logicalType)
            }
            val stem = ResourceMapping.entryStem(fileName)
            if (stem.isNotEmpty() && !fileName.endsWith('/')) names.add(stem)
        }
        return names
    }

    /** 避免 input 与 output 为同一路径时覆写损坏 ZIP。 */
    private fun resolveOutputFile(input: File, output: File): File {
        if (input.absolutePath != output.absolutePath) return output
        return File(output.parentFile, "${output.name}.resguard-work.zip")
    }

    /**
     * 先改写 resources.pb / resources.arsc 并收集 `type/oldName -> type/newName`，
     * 以便后续 Manifest / layout XML 同步替换 @style/ 等字面量。
     */
    private fun preRewriteResourceTables(
        input: File,
        pathMapping: Map<String, String>,
        mappingSink: StringBuilder,
        logger: Logger,
        mappingRegistry: ResourceMappingRegistry,
        tablePayloadOverrides: MutableMap<String, ByteArray>,
        resourceIdRemap: MutableMap<Int, Int>,
        idObfuscateList: List<String>,
        removeMatcher: ArscRemoveMatcher,
        removedPaths: MutableCollection<String>
    ) {
        ZipFile(input).use { zf ->
            val iter = zf.entries()
            while (iter.hasMoreElements()) {
                val entry = iter.nextElement()
                if (entry.isDirectory) continue
                val oldName = normalizeZipEntryName(entry.name)
                val raw = zf.getInputStream(entry).use { it.readBytes() }
                when {
                    BundlePathMapping.isResourcesPb(oldName) -> {
                        AabResourceTableRewriter.rewriteResourcesPb(
                            oldName, raw, pathMapping, mappingSink, logger, mappingRegistry, idObfuscateList,
                            removeMatcher, removedPaths
                        )?.let { tablePayloadOverrides[oldName] = it }
                    }
                    BundlePathMapping.isResourcesArsc(oldName) -> {
                        ApkResourceTableRewriter.rewriteResourcesArsc(
                            oldName, raw, pathMapping, mappingSink, logger, mappingRegistry,
                            resourceIdRemap, idObfuscateList, removeMatcher, removedPaths
                        )?.let { tablePayloadOverrides[oldName] = it }
                    }
                }
            }
        }
        if (!mappingRegistry.isEmpty()) {
            logger.lifecycle(
                "[ResGuard] 资源映射 ${mappingRegistry.size()} 条（当次构建生成），将同步到 Manifest/res XML"
            )
        }
    }

    /**
     * APK 路径为 `res/...`，AAB 为 `base/res/...`。白名单统一写 `res/...` 时，对 AAB 条目去掉 `base/` 再匹配；
     * 仅写 `base/res/...` 时，对 APK 补上 `base/` 再匹配。
     */
    private fun matchesResWhitelist(matcher: GlobMatcher, path: String, mode: Mode): Boolean {
        val n = path.replace('\\', '/')
        if (matcher.matches(n)) return true
        return when (mode) {
            Mode.BUNDLE -> {
                n.startsWith("base/res/") && matcher.matches(n.removePrefix("base/"))
            }
            Mode.APK -> {
                n.startsWith("res/") && matcher.matches("base/$n")
            }
        }
    }

    /**
     * 白名单是否可能命中「当前模式下的 res 条目」。
     * 统一写法：只配 `res/...` 即可；AAB 下实际路径为 `base/res/...`，由 [matchesResWhitelist] 做等价匹配。
     */
    private fun isResWhitelistPatternInScope(pattern: String): Boolean {
        val p = pattern.trim()
        return p.startsWith("res/") || p.startsWith("base/res/")
    }

    /**
     * 克隆 ZipEntry，保留原有的 STORED 或 DEFLATED 方式；对 STORED 需要重新计算 CRC 与 size。
     */
    private fun cloneEntry(src: ZipEntry, newName: String, payload: ByteArray): ZipEntry {
        val ze = ZipEntry(newName)
        ze.method = src.method
        ze.time = src.time
        if (src.comment != null) ze.comment = src.comment
        if (src.extra != null) ze.extra = src.extra
        if (src.method == ZipEntry.STORED) {
            val crc = CRC32()
            crc.update(payload)
            ze.size = payload.size.toLong()
            ze.compressedSize = payload.size.toLong()
            ze.crc = crc.value
        }
        return ze
    }
}

