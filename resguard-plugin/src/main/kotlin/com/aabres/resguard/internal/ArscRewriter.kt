package com.aabres.resguard.internal

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 重写 APK `resources.arsc` 的字符串池：
 *
 * 1. **全局值字符串池**（ResTable 后的第一个 RES_STRING_POOL_TYPE chunk）中的文件路径。
 *    文件型资源（layout/drawable/...）在 arsc 中通过 Res_value(dataType=TYPE_STRING) 指向该池
 *    中的路径字符串；ZIP 内文件改名后必须同步改写，否则运行时 AssetManager 会按旧路径查找失败。
 *
 * 2. **type 字符串池** 与 ZIP 短目录一致（JADX / APK Analyzer 左侧 Types 读此池，不是读 ZIP 路径）：
 *    - 根据当次 [pathMapping] 将 `drawable`/`anim`/`layout` 等改为 `a`/`m`/`adb` 等短名；
 *    - 白名单 `layout` 混排时另建 `layout` typeId，已混淆条目用短目录 type。
 * 3. **key 字符串池**：仅对全部路径均参与混淆的 entry 改 Name；白名单保持原名。
 *    - 引用了已改名文件路径的 entry 会重命名；`style` 类型（COMPLEX）条目会整体重命名。
 *    - `id` 类型里命中 [idObfuscatePatterns] 的条目改 Name。数值资源 ID（entry 下标）不变。
 *    其它 strings/colors/dimens 仍保持原名，避免 `Resources.getIdentifier()` 误伤。
 *
 * 参考：
 * - AOSP `frameworks/base/libs/androidfw/include/ResourceTypes.h`
 *   （`ResStringPool_header`, `ResTable_header`, `ResTable_package`, `ResTable_type`,
 *    `ResTable_entry`, `Res_value`）
 * - AndResGuard `ARSCDecoder`
 */
internal object ArscRewriter {

    // --- Chunk type ---
    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_TABLE_TYPE = 0x0002
    private const val RES_TABLE_PACKAGE_TYPE = 0x0200
    private const val RES_TABLE_TYPE_TYPE = 0x0201

    /** ResStringPool_header.flags: UTF-8 编码位。 */
    private const val UTF8_FLAG = 1 shl 8

    /** Res_value.dataType: TYPE_STRING（指向全局值池）。 */
    private const val TYPE_STRING = 0x03

    /** ResTable_type.flags */
    private const val TYPE_FLAG_SPARSE = 0x01
    private const val TYPE_FLAG_OFFSET16 = 0x02

    /** ResTable_entry.flags */
    private const val ENTRY_FLAG_COMPLEX = 0x0001
    private const val ENTRY_FLAG_COMPACT = 0x0008

    /** ResTable_type / type 字符串池中的 style 类型名。 */
    private const val STYLE_TYPE_NAME = "style"

    /** values 内联类型：不参与「文件目录 → 短目录」的 type 池替换。 */
    private val INLINE_VALUE_TYPES = setOf(
        "attr", "id", "string", "bool", "integer", "dimen", "color",
        "array", "plural", "style", "attr-private", "macro", "fraction"
    )

    private const val NO_ENTRY_U32 = -1 // 0xFFFFFFFF
    private const val NO_ENTRY_U16 = 0xFFFF

    /** ResTable_package 标准头大小（AAPT2 输出）。 */
    private const val PKG_HEADER_SIZE_MIN = 288

    data class Result(
        val bytes: ByteArray,
        val pathChanged: Int,
        val keyChanged: Int,
        val typeChanged: Int,
        val packagesProcessed: Int,
        /** `type/oldName -> type/newName`，供映射文件输出。 */
        val nameMapping: Map<String, String> = emptyMap(),
        /** 白名单迁到新 typeId 后的 `oldResId -> newResId`，用于修补 XML/DEX。 */
        val resourceIdRemap: Map<Int, Int> = emptyMap()
    )

    private data class TypeChangePlan(
        val typePool: MutableList<String>,
        /** typeId(1-based) → 混淆后短目录名，写入 type 池对应下标。 */
        val poolRenameByTypeId: Map<Int, String>,
        /** 原 typeId → 白名单资源使用的 layout 等 typeId。 */
        val mixedWhitelistTypeId: Map<Int, Int>
    )

    /**
     * 同时重写全局值池中的文件路径以及每个 package 中被引用了已改名路径的 entry 的 Name。
     *
     * @return 若未发生任何改动或格式异常则返回 null（调用方直接透传原字节）。
     */
    fun rewrite(
        arsc: ByteArray,
        pathMapping: Map<String, String>,
        idObfuscatePatterns: List<String> = emptyList()
    ): Result? {
        if (arsc.size < 12) return null
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)

        if ((buf.getShort(0).toInt() and 0xFFFF) != RES_TABLE_TYPE) return null
        val tableHeaderSize = buf.getShort(2).toInt() and 0xFFFF
        val tableSize = buf.getInt(4)
        if (tableSize <= 0 || tableSize > arsc.size) return null

        // 1) 全局值池
        val gStart = tableHeaderSize
        val gPool = parseStringPool(arsc, gStart) ?: return null

        var pathChanged = 0
        val newValueStrings = gPool.strings.map { s ->
            val r = ResourceMapping.lookupMappedZipPath(pathMapping, s)
            if (r != null && r != s) {
                pathChanged++
                r
            } else {
                s
            }
        }
        val newGlobalPoolBytes = if (pathChanged > 0) {
            buildStringPool(
                newValueStrings,
                gPool.styleOffsetsBytes,
                gPool.styleDataBytes,
                gPool.flags,
                gPool.isUtf8,
                gPool.styleCount
            )
        } else {
            arsc.copyOfRange(gStart, gStart + gPool.chunkSize)
        }

        // 2) 遍历 ResTable 剩余 chunks，对 ResTable_package 做 key 池重写
        val resultChunks = mutableListOf<ByteArray>()
        val nameMapping = LinkedHashMap<String, String>()
        val resourceIdRemap = LinkedHashMap<Int, Int>()
        var keyChanged = 0
        var typeChanged = 0
        var packagesProcessed = 0
        var pos = gStart + gPool.chunkSize
        while (pos < tableSize) {
            if (pos + 8 > arsc.size) break
            val cType = buf.getShort(pos).toInt() and 0xFFFF
            val cSize = buf.getInt(pos + 4)
            if (cSize <= 0 || pos + cSize > tableSize) break

            if (cType == RES_TABLE_PACKAGE_TYPE) {
                packagesProcessed++
                val pkgResult = rewritePackage(
                    arsc, pos, cSize,
                    newValueStrings, pathMapping, idObfuscatePatterns
                )
                resultChunks += pkgResult.bytes
                keyChanged += pkgResult.keyChanged
                typeChanged += pkgResult.typeChanged
                nameMapping.putAll(pkgResult.nameMapping)
                resourceIdRemap.putAll(pkgResult.resourceIdRemap)
            } else {
                resultChunks += arsc.copyOfRange(pos, pos + cSize)
            }
            pos += cSize
        }

        if (pathChanged == 0 && keyChanged == 0 && typeChanged == 0 && resourceIdRemap.isEmpty()) {
            return null
        }

        // 3) 拼装并修正 ResTable total size
        val newSize = tableHeaderSize + newGlobalPoolBytes.size + resultChunks.sumOf { it.size }
        val out = ByteArray(newSize)
        System.arraycopy(arsc, 0, out, 0, tableHeaderSize)
        ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).putInt(4, newSize)
        var off = tableHeaderSize
        System.arraycopy(newGlobalPoolBytes, 0, out, off, newGlobalPoolBytes.size)
        off += newGlobalPoolBytes.size
        for (c in resultChunks) {
            System.arraycopy(c, 0, out, off, c.size)
            off += c.size
        }
        return Result(
            out, pathChanged, keyChanged, typeChanged, packagesProcessed, nameMapping, resourceIdRemap
        )
    }

    private data class PackageRewriteResult(
        val bytes: ByteArray,
        val keyChanged: Int,
        val typeChanged: Int,
        val nameMapping: Map<String, String>,
        val resourceIdRemap: Map<Int, Int> = emptyMap()
    )

    /**
     * 重写单个 ResTable_package chunk：同步替换 type / key 字符串池中需混淆的字符串。
     *
     * @return 新的 package chunk 字节、被重命名的 type/key 数。
     */
    private fun rewritePackage(
        arsc: ByteArray,
        pkgStart: Int,
        pkgSize: Int,
        valuePoolStrings: List<String>,
        pathMapping: Map<String, String>,
        idObfuscatePatterns: List<String>
    ): PackageRewriteResult {
        val packageId = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN).getInt(pkgStart + 8)
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        val pkgHeaderSize = buf.getShort(pkgStart + 2).toInt() and 0xFFFF

        // 常见 AAPT2 输出 header = 288 字节；更小的不解析 key 池
        if (pkgHeaderSize < PKG_HEADER_SIZE_MIN) {
            return PackageRewriteResult(arsc.copyOfRange(pkgStart, pkgStart + pkgSize), 0, 0, emptyMap())
        }

        val typeStringsOff = buf.getInt(pkgStart + 268)
        val keyStringsOff = buf.getInt(pkgStart + 276)
        if (typeStringsOff <= 0 || keyStringsOff <= 0 ||
            typeStringsOff >= pkgSize || keyStringsOff >= pkgSize ||
            keyStringsOff <= typeStringsOff
        ) {
            return PackageRewriteResult(arsc.copyOfRange(pkgStart, pkgStart + pkgSize), 0, 0, emptyMap())
        }

        val typePool = parseStringPool(arsc, pkgStart + typeStringsOff)
            ?: return PackageRewriteResult(arsc.copyOfRange(pkgStart, pkgStart + pkgSize), 0, 0, emptyMap())
        val keyPool = parseStringPool(arsc, pkgStart + keyStringsOff)
            ?: return PackageRewriteResult(arsc.copyOfRange(pkgStart, pkgStart + pkgSize), 0, 0, emptyMap())

        // 后续 chunks（typeSpec / type / overlayable / library / staged-alias 等）起点
        val restStart = pkgStart + keyStringsOff + keyPool.chunkSize
        val restEnd = pkgStart + pkgSize

        // 先收集每个 key 引用的全部文件路径；仅当所有路径均在 pathMapping 中（即全部参与混淆）才改 entry 名。
        val keyPaths = HashMap<Int, MutableSet<String>>()
        val styleKeys = HashSet<Int>()
        val keyTypeNames = HashMap<Int, String>()
        val keyNewZipPaths = HashMap<Int, String>()
        val keyTypes = HashMap<Int, MutableSet<String>>()
        val idKeys = HashSet<Int>()
        val idKeyHasCompact = HashSet<Int>()
        var p = restStart
        while (p + 8 <= restEnd) {
            val cType = buf.getShort(p).toInt() and 0xFFFF
            val cSize = buf.getInt(p + 4)
            if (cSize <= 0 || p + cSize > restEnd) break
            if (cType == RES_TABLE_TYPE_TYPE) {
                collectPathsFromType(
                    arsc, p, cSize, valuePoolStrings, typePool.strings,
                    keyPaths, styleKeys, keyTypeNames
                )
                collectKeyUsage(
                    arsc, p, cSize, typePool.strings,
                    keyTypes, idKeys, idKeyHasCompact
                )
            }
            p += cSize
        }

        val keysToRename = resolveKeysToRename(keyPaths, styleKeys, pathMapping, keyNewZipPaths)

        val typePlan = planTypeChanges(
            typePool.strings, pathMapping, keyPaths, keyTypeNames, keysToRename, styleKeys
        )
        val needsTypeWork = typePlan.poolRenameByTypeId.isNotEmpty() ||
            typePlan.mixedWhitelistTypeId.isNotEmpty()
        val idPlans = selectIdKeys(
            idKeys, keyTypes, keyPool.strings, idObfuscatePatterns, keysToRename
        )

        if (keysToRename.isEmpty() && !needsTypeWork && idPlans.isEmpty()) {
            return PackageRewriteResult(arsc.copyOfRange(pkgStart, pkgStart + pkgSize), 0, 0, emptyMap())
        }

        val nameGen = NameGenerator()
        val usedNames = HashSet<String>().apply {
            addAll(keyPool.strings)
            addAll(typePlan.typePool.filter { it.isNotEmpty() })
        }
        val newTypeStrings = typePlan.typePool.toList()
        var typeChanged = typePlan.poolRenameByTypeId.size + typePlan.mixedWhitelistTypeId.size
        val typeStrBytes = if (typeChanged > 0 || typePlan.mixedWhitelistTypeId.isNotEmpty()) {
            buildStringPool(
                newTypeStrings,
                typePool.styleOffsetsBytes,
                typePool.styleDataBytes,
                typePool.flags,
                typePool.isUtf8,
                typePool.styleCount
            )
        } else {
            arsc.copyOfRange(
                pkgStart + typeStringsOff,
                pkgStart + typeStringsOff + typePool.chunkSize
            )
        }

        // 生成新 key 列表：保留原有顺序（index 不变），只替换指定 index 的字符串。
        val newKeyStrings = keyPool.strings.toMutableList()
        val nameMapping = LinkedHashMap<String, String>()
        var changed = 0
        for (idx in keysToRename) {
            if (idx < 0 || idx >= newKeyStrings.size) continue
            val oldName = newKeyStrings[idx]
            val fromPath = keyNewZipPaths[idx]?.let(ResourceMapping::obfuscatedNamesFromZipPath)
            val newName = if (fromPath != null) {
                fromPath.second
            } else {
                var n: String
                do {
                    n = nameGen.next()
                } while (n in usedNames)
                n
            }
            if (newName !in usedNames) usedNames.add(newName)
            usedNames.remove(oldName)
            newKeyStrings[idx] = newName
            if (oldName != newName) {
                val oldType = keyTypeNames[idx] ?: "res"
                nameMapping["$oldType/$oldName"] = "$oldType/$newName"
            }
            changed++
        }

        val idIndexPatches = LinkedHashMap<Int, Int>()
        for (plan in idPlans) {
            var newName: String
            do {
                newName = nameGen.next()
            } while (newName in usedNames)
            if (plan.shared) {
                val newIdx = newKeyStrings.size
                if (plan.key in idKeyHasCompact && newIdx > 0xFFFF) continue
                usedNames.add(newName)
                newKeyStrings.add(newName)
                idIndexPatches[plan.key] = newIdx
            } else {
                usedNames.add(newName)
                usedNames.remove(plan.oldName)
                newKeyStrings[plan.key] = newName
            }
            if (plan.oldName != newName) {
                nameMapping["id/${plan.oldName}"] = "id/$newName"
            }
            changed++
        }

        if (changed == 0 && typeChanged == 0) {
            return PackageRewriteResult(arsc.copyOfRange(pkgStart, pkgStart + pkgSize), 0, 0, emptyMap())
        }

        val newKeyPoolBytes = buildStringPool(
            newKeyStrings,
            keyPool.styleOffsetsBytes,
            keyPool.styleDataBytes,
            keyPool.flags,
            keyPool.isUtf8,
            keyPool.styleCount
        )
        val (bodyChunks, idRemap) = if (typePlan.mixedWhitelistTypeId.isNotEmpty()) {
            ArscPackageTypeSplitter.rebuildBodyChunks(
                arsc, restStart, restEnd,
                typePlan.mixedWhitelistTypeId,
                keysToRename, keyPaths, packageId
            )
        } else {
            listOf(arsc.copyOfRange(restStart, restEnd)) to emptyMap<Int, Int>()
        }
        val idTypeId = typePool.strings.indexOfFirst { it.equals("id", ignoreCase = true) }
            .let { if (it >= 0) it + 1 else -1 }
        val patchedBody = if (idIndexPatches.isEmpty() || idTypeId <= 0) {
            bodyChunks
        } else {
            bodyChunks.map { patchIdEntryKeys(it, idTypeId, idIndexPatches) }
        }

        val newPkgSize = pkgHeaderSize + typeStrBytes.size + newKeyPoolBytes.size +
            patchedBody.sumOf { it.size }
        val newPkg = ByteArray(newPkgSize)
        // 复制 header 并修正 size/偏移字段
        System.arraycopy(arsc, pkgStart, newPkg, 0, pkgHeaderSize)
        ByteBuffer.wrap(newPkg).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(4, newPkgSize)
            putInt(268, pkgHeaderSize)                              // typeStrings
            putInt(276, pkgHeaderSize + typeStrBytes.size)          // keyStrings
        }

        var off = pkgHeaderSize
        System.arraycopy(typeStrBytes, 0, newPkg, off, typeStrBytes.size); off += typeStrBytes.size
        System.arraycopy(newKeyPoolBytes, 0, newPkg, off, newKeyPoolBytes.size); off += newKeyPoolBytes.size
        for (chunk in patchedBody) {
            System.arraycopy(chunk, 0, newPkg, off, chunk.size)
            off += chunk.size
        }

        return PackageRewriteResult(newPkg, changed, typeChanged, nameMapping, idRemap)
    }

    /**
     * 从当次 [pathMapping] 推导逻辑 type → ZIP 短目录，并写回 type 字符串池。
     * 不依赖 arsc 内是否扫到 TYPE_STRING 路径（库资源大量为 COMPLEX，旧逻辑会漏改 type 池）。
     */
    private fun planTypeChanges(
        typePoolStrings: List<String>,
        pathMapping: Map<String, String>,
        keyPaths: Map<Int, Set<String>>,
        keyTypeNames: Map<Int, String>,
        keysToRename: Set<Int>,
        styleKeys: Set<Int>
    ): TypeChangePlan {
        val poolMut = typePoolStrings.toMutableList()
        val poolRename = LinkedHashMap<Int, String>()
        val mixedSplit = LinkedHashMap<Int, Int>()
        val logicalToShort = buildLogicalTypeToShortDir(pathMapping)

        for (typeId in 1..typePoolStrings.size) {
            val logicalName = poolMut[typeId - 1]
            if (logicalName.isEmpty() || logicalName in INLINE_VALUE_TYPES) continue

            val shortDir = logicalToShort[logicalName] ?: continue

            val hasWhitelistInType = keyTypeNames.entries.any { (key, type) ->
                type == logicalName && key !in styleKeys && key in keyPaths && key !in keysToRename
            }

            poolMut[typeId - 1] = shortDir
            poolRename[typeId] = shortDir

            if (hasWhitelistInType) {
                mixedSplit[typeId] = ArscPackageTypeSplitter.allocateTypeId(poolMut, logicalName)
            }
        }

        return TypeChangePlan(poolMut, poolRename, mixedSplit)
    }

    /** 如 `res/drawable/a.png` → `res/m/b.png` 得到 `drawable` → `m`。 */
    private fun buildLogicalTypeToShortDir(pathMapping: Map<String, String>): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for ((old, new) in pathMapping) {
            val logical = ResourceMapping.logicalKeyFromZipPath(old) ?: continue
            val resourceType = logical.substringBefore('/')
            if (resourceType.isEmpty() || resourceType in INLINE_VALUE_TYPES) continue
            val shortDir = ResourceMapping.obfuscatedNamesFromZipPath(new)?.first ?: continue
            result.putIfAbsent(resourceType, shortDir)
        }
        return result
    }

    /**
     * 汇总应改名的 key：style 全改；文件型 entry 仅当其关联的**全部**文件路径都在 [pathMapping] 中
     * （白名单未改名的路径不在 mapping 里，对应 entry 保持原 key 名与 layout 等 type）。
     */
    private fun resolveKeysToRename(
        keyPaths: Map<Int, Set<String>>,
        styleKeys: Set<Int>,
        pathMapping: Map<String, String>,
        keyNewZipPaths: MutableMap<Int, String>
    ): Set<Int> {
        val result = HashSet<Int>(styleKeys)
        for ((key, paths) in keyPaths) {
            if (key in styleKeys) continue
            if (paths.isEmpty()) continue
            if (!paths.all { ResourceMapping.isPathScheduledForObfuscation(pathMapping, it) }) continue
            result.add(key)
            paths.firstNotNullOfOrNull { ResourceMapping.lookupMappedZipPath(pathMapping, it) }
                ?.let { keyNewZipPaths[key] = it }
        }
        return result
    }

    private data class IdKeyPlan(val key: Int, val oldName: String, val shared: Boolean)

    /**
     * 选出需要改名的 id key。key 字符串若还被其它 type 使用，则不能原地改写，改走新增字符串并回写 entry。
     */
    private fun selectIdKeys(
        idKeys: Set<Int>,
        keyTypes: Map<Int, Set<String>>,
        keyStrings: List<String>,
        patterns: List<String>,
        alreadyRenamed: Set<Int>
    ): List<IdKeyPlan> {
        if (idKeys.isEmpty() || patterns.isEmpty()) return emptyList()
        val matcher = IdNameMatcher(patterns)
        val plans = ArrayList<IdKeyPlan>()
        for (key in idKeys.sorted()) {
            if (key in alreadyRenamed || key < 0 || key >= keyStrings.size) continue
            val oldName = keyStrings[key]
            if (!matcher.matches(oldName)) continue
            val shared = keyTypes[key].orEmpty().any { !it.equals("id", ignoreCase = true) }
            plans += IdKeyPlan(key, oldName, shared)
        }
        return plans
    }

    /**
     * 记录每个 key 被哪些 type 使用，并收集 type 为 id 的 key。compact entry 的 key 在 size 字段里。
     */
    private fun collectKeyUsage(
        arsc: ByteArray,
        chunkStart: Int,
        chunkSize: Int,
        typePoolStrings: List<String>,
        keyTypes: MutableMap<Int, MutableSet<String>>,
        idKeys: MutableSet<Int>,
        idKeyHasCompact: MutableSet<Int>
    ) {
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        val chunkHeaderSize = buf.getShort(chunkStart + 2).toInt() and 0xFFFF
        val typeId = buf.get(chunkStart + 8).toInt() and 0xFF
        val typeName = resolveTypeName(typeId, typePoolStrings) ?: return
        val flags = buf.get(chunkStart + 9).toInt() and 0xFF
        val entryCount = buf.getInt(chunkStart + 12)
        val entriesStart = buf.getInt(chunkStart + 16)
        if (entryCount <= 0 || entriesStart <= 0 || entriesStart > chunkSize) return

        val sparse = (flags and TYPE_FLAG_SPARSE) != 0
        val offset16 = (flags and TYPE_FLAG_OFFSET16) != 0
        val offsetsStart = chunkStart + chunkHeaderSize
        val offsets = IntArray(entryCount)
        when {
            sparse -> {
                for (i in 0 until entryCount) {
                    offsets[i] = (buf.getShort(offsetsStart + i * 4 + 2).toInt() and 0xFFFF) * 4
                }
            }
            offset16 -> {
                for (i in 0 until entryCount) {
                    val v = buf.getShort(offsetsStart + i * 2).toInt() and 0xFFFF
                    offsets[i] = if (v == NO_ENTRY_U16) NO_ENTRY_U32 else v * 4
                }
            }
            else -> {
                for (i in 0 until entryCount) {
                    offsets[i] = buf.getInt(offsetsStart + i * 4)
                }
            }
        }

        val isId = typeName.equals("id", ignoreCase = true)
        for (off in offsets) {
            if (off == NO_ENTRY_U32) continue
            val entryPos = chunkStart + entriesStart + off
            if (entryPos + 4 > chunkStart + chunkSize) continue
            val entryFlags = buf.getShort(entryPos + 2).toInt() and 0xFFFF
            val compact = (entryFlags and ENTRY_FLAG_COMPACT) != 0
            val key = if (compact) {
                buf.getShort(entryPos).toInt() and 0xFFFF
            } else {
                if (entryPos + 8 > chunkStart + chunkSize) continue
                buf.getInt(entryPos + 4)
            }
            if (key < 0) continue
            keyTypes.getOrPut(key) { HashSet() }.add(typeName)
            if (isId) {
                idKeys.add(key)
                if (compact) idKeyHasCompact.add(key)
            }
        }
    }

    /** 把 id 类型 entry 的 key 下标改到新字符串。共享 key 不能原地改名时使用。 */
    private fun patchIdEntryKeys(body: ByteArray, idTypeId: Int, retarget: Map<Int, Int>): ByteArray {
        if (retarget.isEmpty() || body.size < 8) return body
        val out = body.copyOf()
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        var changed = false
        while (pos + 8 <= out.size) {
            val cType = buf.getShort(pos).toInt() and 0xFFFF
            val cSize = buf.getInt(pos + 4)
            if (cSize <= 0 || pos + cSize > out.size) break
            if (cType == RES_TABLE_TYPE_TYPE && cSize >= 20 &&
                (out[pos + 8].toInt() and 0xFF) == idTypeId
            ) {
                if (patchTypeChunkIdKeys(out, pos, cSize, retarget)) changed = true
            }
            pos += cSize
        }
        return if (changed) out else body
    }

    private fun patchTypeChunkIdKeys(
        chunk: ByteArray,
        chunkStart: Int,
        chunkSize: Int,
        retarget: Map<Int, Int>
    ): Boolean {
        val buf = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        val chunkHeaderSize = buf.getShort(chunkStart + 2).toInt() and 0xFFFF
        val flags = buf.get(chunkStart + 9).toInt() and 0xFF
        val entryCount = buf.getInt(chunkStart + 12)
        val entriesStart = buf.getInt(chunkStart + 16)
        if (entryCount <= 0 || entriesStart <= 0 || entriesStart > chunkSize) return false

        val sparse = (flags and TYPE_FLAG_SPARSE) != 0
        val offset16 = (flags and TYPE_FLAG_OFFSET16) != 0
        val offsetsStart = chunkStart + chunkHeaderSize
        var changed = false
        for (i in 0 until entryCount) {
            val off = when {
                sparse -> (buf.getShort(offsetsStart + i * 4 + 2).toInt() and 0xFFFF) * 4
                offset16 -> {
                    val v = buf.getShort(offsetsStart + i * 2).toInt() and 0xFFFF
                    if (v == NO_ENTRY_U16) NO_ENTRY_U32 else v * 4
                }
                else -> buf.getInt(offsetsStart + i * 4)
            }
            if (off == NO_ENTRY_U32) continue
            val entryPos = chunkStart + entriesStart + off
            if (entryPos + 4 > chunkStart + chunkSize) continue
            val entryFlags = buf.getShort(entryPos + 2).toInt() and 0xFFFF
            val compact = (entryFlags and ENTRY_FLAG_COMPACT) != 0
            val key = if (compact) {
                buf.getShort(entryPos).toInt() and 0xFFFF
            } else {
                if (entryPos + 8 > chunkStart + chunkSize) continue
                buf.getInt(entryPos + 4)
            }
            val newKey = retarget[key] ?: continue
            if (compact) {
                if (newKey > 0xFFFF) continue
                buf.putShort(entryPos, newKey.toShort())
            } else {
                buf.putInt(entryPos + 4, newKey)
            }
            changed = true
        }
        return changed
    }

    /**
     * 扫描 ResTable_type：记录每个 key 关联的文件路径；style 类型记入 [styleKeys]。
     */
    private fun collectPathsFromType(
        arsc: ByteArray,
        chunkStart: Int,
        chunkSize: Int,
        valuePoolStrings: List<String>,
        typePoolStrings: List<String>,
        keyPaths: MutableMap<Int, MutableSet<String>>,
        styleKeys: MutableSet<Int>,
        keyTypeNames: MutableMap<Int, String>
    ) {
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        val chunkHeaderSize = buf.getShort(chunkStart + 2).toInt() and 0xFFFF
        val typeId = buf.get(chunkStart + 8).toInt() and 0xFF
        val typeName = resolveTypeName(typeId, typePoolStrings)
        val obfuscateAllEntries = typeName == STYLE_TYPE_NAME

        val flags = buf.get(chunkStart + 9).toInt() and 0xFF
        val entryCount = buf.getInt(chunkStart + 12)
        val entriesStart = buf.getInt(chunkStart + 16)
        if (entryCount <= 0 || entriesStart <= 0 || entriesStart > chunkSize) return

        val sparse = (flags and TYPE_FLAG_SPARSE) != 0
        val offset16 = (flags and TYPE_FLAG_OFFSET16) != 0

        val offsetsStart = chunkStart + chunkHeaderSize
        val offsets = IntArray(entryCount)
        when {
            sparse -> {
                // 稀疏模式: 每条记录为 (u16 idx, u16 offset/4)，entryCount 即稀疏记录数
                for (i in 0 until entryCount) {
                    val off = (buf.getShort(offsetsStart + i * 4 + 2).toInt() and 0xFFFF) * 4
                    offsets[i] = off
                }
            }
            offset16 -> {
                for (i in 0 until entryCount) {
                    val v = buf.getShort(offsetsStart + i * 2).toInt() and 0xFFFF
                    offsets[i] = if (v == NO_ENTRY_U16) NO_ENTRY_U32 else v * 4
                }
            }
            else -> {
                for (i in 0 until entryCount) {
                    offsets[i] = buf.getInt(offsetsStart + i * 4)
                }
            }
        }

        for (off in offsets) {
            if (off == NO_ENTRY_U32) continue
            val entryPos = chunkStart + entriesStart + off
            if (entryPos + 8 > chunkStart + chunkSize) continue

            val entrySize = buf.getShort(entryPos).toInt() and 0xFFFF
            val entryFlags = buf.getShort(entryPos + 2).toInt() and 0xFFFF
            val key = buf.getInt(entryPos + 4)
            if (obfuscateAllEntries) {
                styleKeys.add(key)
                typeName?.let { keyTypeNames[key] = it }
                continue
            }

            if ((entryFlags and ENTRY_FLAG_COMPACT) != 0) continue
            if ((entryFlags and ENTRY_FLAG_COMPLEX) != 0) continue

            val valPos = entryPos + entrySize
            if (valPos + 8 > chunkStart + chunkSize) continue
            val valType = buf.get(valPos + 3).toInt() and 0xFF
            if (valType != TYPE_STRING) continue

            val data = buf.getInt(valPos + 4)
            if (data < 0 || data >= valuePoolStrings.size) continue
            val s = valuePoolStrings[data]
            keyPaths.getOrPut(key) { HashSet() }.add(s)
            typeName?.let { keyTypeNames[key] = it }
        }
    }

    /** typeId 为 1-based 下标，对应 [typePoolStrings] 中的类型名（如 style、layout）。 */
    private fun resolveTypeName(typeId: Int, typePoolStrings: List<String>): String? {
        if (typeId <= 0 || typeId > typePoolStrings.size) return null
        return typePoolStrings[typeId - 1]
    }

    // ---------- StringPool 解析 / 构造 ----------

    private data class StringPoolData(
        val chunkSize: Int,
        val stringCount: Int,
        val styleCount: Int,
        val flags: Int,
        val isUtf8: Boolean,
        val strings: List<String>,
        val styleOffsetsBytes: ByteArray,
        val styleDataBytes: ByteArray
    )

    private fun parseStringPool(arsc: ByteArray, start: Int): StringPoolData? {
        if (start < 0 || arsc.size < start + 28) return null
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        val t = buf.getShort(start).toInt() and 0xFFFF
        if (t != RES_STRING_POOL_TYPE) return null
        val headerSize = buf.getShort(start + 2).toInt() and 0xFFFF
        val chunkSize = buf.getInt(start + 4)
        val stringCount = buf.getInt(start + 8)
        val styleCount = buf.getInt(start + 12)
        val flags = buf.getInt(start + 16)
        val stringsStart = buf.getInt(start + 20)
        val stylesStart = buf.getInt(start + 24)
        if (chunkSize <= 0 || start + chunkSize > arsc.size) return null
        if (stringCount < 0 || styleCount < 0) return null

        val isUtf8 = (flags and UTF8_FLAG) != 0
        val offsets = IntArray(stringCount) { i -> buf.getInt(start + headerSize + i * 4) }
        val strings = List(stringCount) { i ->
            readString(arsc, start + stringsStart + offsets[i], isUtf8)
        }

        val styleOffsetsStart = start + headerSize + stringCount * 4
        val styleOffsetsBytes = if (styleCount > 0)
            arsc.copyOfRange(styleOffsetsStart, styleOffsetsStart + styleCount * 4)
        else ByteArray(0)
        val styleDataBytes = if (styleCount > 0 && stylesStart > 0)
            arsc.copyOfRange(start + stylesStart, start + chunkSize)
        else ByteArray(0)

        return StringPoolData(
            chunkSize, stringCount, styleCount, flags, isUtf8,
            strings, styleOffsetsBytes, styleDataBytes
        )
    }

    private fun readString(src: ByteArray, start: Int, isUtf8: Boolean): String {
        if (isUtf8) {
            var p = start
            val b0 = src[p].toInt() and 0xFF
            p += if ((b0 and 0x80) != 0) 2 else 1
            val c0 = src[p].toInt() and 0xFF
            val len8: Int
            if ((c0 and 0x80) != 0) {
                val c1 = src[p + 1].toInt() and 0xFF
                len8 = ((c0 and 0x7F) shl 8) or c1
                p += 2
            } else {
                len8 = c0
                p += 1
            }
            return String(src, p, len8, Charsets.UTF_8)
        } else {
            var p = start
            val u0 = (src[p].toInt() and 0xFF) or ((src[p + 1].toInt() and 0xFF) shl 8)
            val len: Int
            if ((u0 and 0x8000) != 0) {
                val u1 = (src[p + 2].toInt() and 0xFF) or ((src[p + 3].toInt() and 0xFF) shl 8)
                len = ((u0 and 0x7FFF) shl 16) or u1
                p += 4
            } else {
                len = u0
                p += 2
            }
            return String(src, p, len * 2, Charsets.UTF_16LE)
        }
    }

    private fun encodeString(s: String, isUtf8: Boolean): ByteArray {
        return if (isUtf8) {
            val utf8 = s.toByteArray(Charsets.UTF_8)
            val len16Bytes = encodeLen8(s.length)
            val len8Bytes = encodeLen8(utf8.size)
            val out = ByteArray(len16Bytes.size + len8Bytes.size + utf8.size + 1)
            var p = 0
            len16Bytes.copyInto(out, p); p += len16Bytes.size
            len8Bytes.copyInto(out, p); p += len8Bytes.size
            utf8.copyInto(out, p); p += utf8.size
            out[p] = 0
            out
        } else {
            val utf16 = s.toByteArray(Charsets.UTF_16LE)
            val lenBytes = encodeLen16(s.length)
            val out = ByteArray(lenBytes.size + utf16.size + 2)
            var p = 0
            lenBytes.copyInto(out, p); p += lenBytes.size
            utf16.copyInto(out, p); p += utf16.size
            out[p] = 0; out[p + 1] = 0
            out
        }
    }

    /** UTF-8 变长长度：< 0x80 用 1 字节；否则 2 字节，首字节高位置 1。 */
    private fun encodeLen8(len: Int): ByteArray {
        return if (len >= 0x80) {
            byteArrayOf(
                (((len shr 8) and 0x7F) or 0x80).toByte(),
                (len and 0xFF).toByte()
            )
        } else {
            byteArrayOf(len.toByte())
        }
    }

    /** UTF-16 变长长度：< 0x8000 用 1 个 u16；否则 2 个 u16，首 u16 高位置 1。 */
    private fun encodeLen16(len: Int): ByteArray {
        return if (len >= 0x8000) {
            val hi = ((len shr 16) and 0x7FFF) or 0x8000
            val lo = len and 0xFFFF
            byteArrayOf(
                (hi and 0xFF).toByte(), ((hi shr 8) and 0xFF).toByte(),
                (lo and 0xFF).toByte(), ((lo shr 8) and 0xFF).toByte()
            )
        } else {
            byteArrayOf((len and 0xFF).toByte(), ((len shr 8) and 0xFF).toByte())
        }
    }

    private fun buildStringPool(
        strings: List<String>,
        styleOffsetsBytes: ByteArray,
        styleDataBytes: ByteArray,
        flags: Int,
        isUtf8: Boolean,
        styleCount: Int
    ): ByteArray {
        val stringCount = strings.size
        val encoded = strings.map { encodeString(it, isUtf8) }

        val stringOffsets = IntArray(stringCount)
        var stringsBlockSize = 0
        for (i in 0 until stringCount) {
            stringOffsets[i] = stringsBlockSize
            stringsBlockSize += encoded[i].size
        }
        val stringsPad = (4 - (stringsBlockSize % 4)) % 4
        val paddedStringsBlockSize = stringsBlockSize + stringsPad

        val stylesBlockSize = styleDataBytes.size
        val stylesPad = if (styleCount > 0) (4 - (stylesBlockSize % 4)) % 4 else 0
        val paddedStylesBlockSize = stylesBlockSize + stylesPad

        val headerSize = 28
        val offsetsSize = stringCount * 4 + styleCount * 4
        val stringsStart = headerSize + offsetsSize
        val stylesStart = if (styleCount > 0) stringsStart + paddedStringsBlockSize else 0
        val chunkSize = headerSize + offsetsSize + paddedStringsBlockSize + paddedStylesBlockSize

        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(RES_STRING_POOL_TYPE.toShort())
        buf.putShort(headerSize.toShort())
        buf.putInt(chunkSize)
        buf.putInt(stringCount)
        buf.putInt(styleCount)
        buf.putInt(flags)
        buf.putInt(stringsStart)
        buf.putInt(stylesStart)

        for (o in stringOffsets) buf.putInt(o)
        buf.put(styleOffsetsBytes)

        for (e in encoded) buf.put(e)
        repeat(stringsPad) { buf.put(0) }

        buf.put(styleDataBytes)
        repeat(stylesPad) { buf.put(0) }

        return buf.array()
    }
}
