package com.aabres.resguard.internal

import com.android.aapt.Resources
import org.gradle.api.logging.Logger

/**
 * 把 AAB 内资源文件改名后，同步更新 `base/resources.pb`：
 *
 * 1. 更新所有 FileReference.path → 新路径，防止 bundletool 的 `ResourceTableValidator` 抛
 *    "Module 'base' contains resource files that are not referenced from the resource table"。
 * 2. 重写 `Entry.name`：
 *    - 文件路径已进入当次路径映射的 Entry，条目名跟新文件名；
 *    - `style` 类型的 Entry 全部改名；
 *    - `id`、`string` 里条目名命中 [idObfuscatePatterns] 的改名。其它类型不按名称规则改。
 *    只改名称，不改 entry id，也不改类型名。
 *    bundletool 生成的 APK `resources.arsc` 中 Name 字段会与短名对齐。
 *
 * resources.pb 是 aapt2 生成的 protobuf 资源索引表
 * （[com.android.aapt.Resources.ResourceTable]），遍历路径：
 *   ResourceTable → Package → Type → Entry → ConfigValue → Value → Item.FileReference.path
 * Style / Array / Plural 里嵌套的 Item 也要一并扫描。
 */
internal object AabResourceTableRewriter : ResObfuscator.Hook {

    private const val STYLE_TYPE_NAME = "style"
    private const val ID_TYPE_NAME = "id"

    override fun rewriteEntry(
        entryName: String,
        rawBytes: ByteArray,
        mapping: Map<String, String>,
        mappingSink: StringBuilder,
        logger: Logger
    ): ByteArray? {
        if (!BundlePathMapping.isResourcesPb(entryName)) return null
        return rewriteResourcesPb(entryName.replace('\\', '/'), rawBytes, mapping, mappingSink, logger)
    }

    /**
     * @param tableEntryPath ZIP 内路径，如 `base/resources.pb` 或 `feature/resources.pb`
     */
    fun rewriteResourcesPb(
        tableEntryPath: String,
        rawBytes: ByteArray,
        mapping: Map<String, String>,
        mappingSink: StringBuilder,
        logger: Logger,
        mappingRegistry: ResourceMappingRegistry? = null,
        idObfuscatePatterns: List<String> = emptyList(),
        removeMatcher: ArscRemoveMatcher = ArscRemoveMatcher.NONE,
        removedPaths: MutableCollection<String>? = null
    ): ByteArray? {
        val strippedMapping = BundlePathMapping.stripForResourceTable(mapping, tableEntryPath)
        val idMatcher = IdNameMatcher(idObfuscatePatterns)

        val table = Resources.ResourceTable.parseFrom(rawBytes)
        val builder = table.toBuilder()

        var pathUpdated = 0
        var nameUpdated = 0
        var idUpdated = 0
        var removedCount = 0
        val nameMapping = LinkedHashMap<String, String>()

        for (pi in 0 until builder.packageCount) {
            val pkg = builder.getPackageBuilder(pi)
            val styleTypeIndices = collectStyleTypeIndices(pkg)
            val nameGen = NameGenerator()
            val usedByType = HashMap<String, MutableSet<String>>()
            val typeNames = HashSet<String>()
            for (ti in 0 until pkg.typeCount) {
                val type = pkg.getTypeBuilder(ti)
                if (type.name.isNotEmpty()) typeNames.add(type.name)
                val occupied = usedByType.getOrPut(type.name) { HashSet() }
                for (ei in 0 until type.entryCount) {
                    occupied.add(type.getEntryBuilder(ei).name)
                }
            }
            for (occupied in usedByType.values) occupied.addAll(typeNames)

            for (ti in 0 until pkg.typeCount) {
                val type = pkg.getTypeBuilder(ti)
                val styleType = ti in styleTypeIndices && !isIdTypeName(type.name)
                for (ei in 0 until type.entryCount) {
                    val entry = type.getEntryBuilder(ei)
                    removedCount += removeMatchingConfigValues(entry, removeMatcher, removedPaths)

                    val entryFilePaths = mutableListOf<String>()
                    for (ci in 0 until entry.configValueCount) {
                        collectFilePaths(entry.getConfigValue(ci).value, entryFilePaths)
                    }
                    for (ci in 0 until entry.configValueCount) {
                        val (pathCount, _) = updateValue(
                            entry.getConfigValueBuilder(ci).valueBuilder,
                            strippedMapping
                        )
                        pathUpdated += pathCount
                    }
                    val sampleNewZipPath = entryFilePaths.firstNotNullOfOrNull {
                        ResourceMapping.lookupMappedZipPath(strippedMapping, it)
                    }
                    val renameByFile = entryFilePaths.isNotEmpty() &&
                        entryFilePaths.all {
                            ResourceMapping.isPathScheduledForObfuscation(strippedMapping, it)
                        }
                    val nameMatchesRule = idMatcher.matches(type.name, entry.name)
                    val obfuscateStyleEntry = styleType
                    // 文件型资源已经按路径改名时，沿用文件短名。名称规则只处理 id / string。
                    val obfuscateByPattern = entryFilePaths.isEmpty() &&
                        !obfuscateStyleEntry &&
                        nameMatchesRule
                    val renameEntryName = obfuscateByPattern || obfuscateStyleEntry || renameByFile

                    if (renameEntryName) {
                        val oldName = entry.name
                        val typeLabel = type.name.ifEmpty {
                            if (obfuscateStyleEntry) STYLE_TYPE_NAME else ID_TYPE_NAME
                        }
                        // style 和无文件的名称规则都不从路径派生 entry 名
                        val fromPath = if (obfuscateStyleEntry || obfuscateByPattern) {
                            null
                        } else {
                            sampleNewZipPath?.let(ResourceMapping::obfuscatedNamesFromZipPath)
                        }
                        val occupied = usedByType.getOrPut(type.name) { HashSet() }
                        val newName = UniqueEntryNames.allocate(
                            preferred = fromPath?.second,
                            oldName = oldName,
                            occupied = occupied,
                            nameGen = nameGen
                        )
                        entry.name = newName
                        // 不修改 Type.name：同 type 下白名单条目须保持 layout/drawable 等逻辑类型名。
                        if (oldName != newName) {
                            nameMapping["$typeLabel/$oldName"] = "$typeLabel/$newName"
                            if (obfuscateByPattern) idUpdated++
                        }
                        nameUpdated++
                    }
                }
            }
            if (nameMapping.isNotEmpty()) {
                remapPackageReferences(pkg, nameMapping)
            }
        }

        if (pathUpdated == 0 && nameUpdated == 0 && removedCount == 0) {
            logger.lifecycle(
                "[ResGuard] $tableEntryPath 扫描完成，无需更新（pathMapping=${strippedMapping.size} 条）"
            )
            return null
        }
        mappingRegistry?.recordResourceNames(nameMapping)
        logger.lifecycle(
            "[ResGuard] $tableEntryPath 同步更新：FileReference=$pathUpdated 个，Entry.name=$nameUpdated 个，" +
                "值删除=$removedCount 个，资源 ID=$idUpdated 个（pathMapping=${strippedMapping.size} 条）"
        )
        return builder.build().toByteArray()
    }

    /** 只删文件型配置值。同一次 entry 里没被命中的密度保留，entry id 不动。 */
    private fun removeMatchingConfigValues(
        entry: Resources.Entry.Builder,
        matcher: ArscRemoveMatcher,
        removedPaths: MutableCollection<String>?
    ): Int {
        if (!matcher.enabled || entry.configValueCount == 0) return 0
        val drop = ArrayList<Int>()
        for (index in 0 until entry.configValueCount) {
            val value = entry.getConfigValue(index).value
            if (!value.hasItem() || !value.item.hasFile()) continue
            val path = value.item.file.path
            if (!matcher.matchesResourcePath(path)) continue
            drop += index
            removedPaths?.add(matcher.canonicalResourcePath(path))
        }
        for (index in drop.asReversed()) {
            entry.removeConfigValue(index)
        }
        return drop.size
    }

    /**
     * 识别 style 类型下标：Type.name、TypeId 关联、或任一 Entry 含 Style/PROTO_XML values 文件。
     */
    private fun collectStyleTypeIndices(pkg: Resources.Package.Builder): Set<Int> {
        val styleTypes = HashSet<Int>()
        for (ti in 0 until pkg.typeCount) {
            val type = pkg.getType(ti)
            if (isStyleTypeName(type.name)) {
                styleTypes.add(ti)
                continue
            }
            for (ei in 0 until type.entryCount) {
                if (entryHasStyleValue(type.getEntry(ei))) {
                    styleTypes.add(ti)
                    break
                }
            }
        }
        return styleTypes
    }

    private fun isStyleTypeName(name: String): Boolean =
        name.equals(STYLE_TYPE_NAME, ignoreCase = true)

    private fun isIdTypeName(name: String): Boolean =
        name.equals(ID_TYPE_NAME, ignoreCase = true)

    /** 资源表内部的 Reference.name 与已改名的条目保持一致，数值 id 不动。 */
    private fun remapPackageReferences(
        pkg: Resources.Package.Builder,
        nameMapping: Map<String, String>
    ) {
        for (ti in 0 until pkg.typeCount) {
            val type = pkg.getTypeBuilder(ti)
            for (ei in 0 until type.entryCount) {
                val entry = type.getEntryBuilder(ei)
                for (ci in 0 until entry.configValueCount) {
                    remapValueReferences(entry.getConfigValueBuilder(ci).valueBuilder, nameMapping)
                }
            }
        }
    }

    private fun remapValueReferences(value: Resources.Value.Builder, nameMapping: Map<String, String>) {
        when {
            value.hasItem() -> remapItemReferences(value.itemBuilder, nameMapping)
            value.hasCompoundValue() -> remapCompoundReferences(value.compoundValueBuilder, nameMapping)
        }
    }

    private fun remapItemReferences(item: Resources.Item.Builder, nameMapping: Map<String, String>) {
        if (!item.hasRef() || item.ref.name.isEmpty()) return
        val updated = ResourceNameLiterals.remapReferenceName(item.ref.name, nameMapping) ?: return
        if (updated != item.ref.name) item.refBuilder.name = updated
    }

    private fun remapCompoundReferences(
        cv: Resources.CompoundValue.Builder,
        nameMapping: Map<String, String>
    ) {
        when {
            cv.hasStyle() -> {
                val style = cv.styleBuilder
                if (style.hasParent() && style.parent.name.isNotEmpty()) {
                    val updated = ResourceNameLiterals.remapReferenceName(style.parent.name, nameMapping)
                    if (updated != null && updated != style.parent.name) style.parentBuilder.name = updated
                }
                for (i in 0 until style.entryCount) {
                    val entry = style.getEntryBuilder(i)
                    if (entry.hasKey() && entry.key.name.isNotEmpty()) {
                        val updated = ResourceNameLiterals.remapReferenceName(entry.key.name, nameMapping)
                        if (updated != null && updated != entry.key.name) entry.keyBuilder.name = updated
                    }
                    if (entry.hasItem()) remapItemReferences(entry.itemBuilder, nameMapping)
                }
            }
            cv.hasArray() -> {
                val array = cv.arrayBuilder
                for (i in 0 until array.elementCount) {
                    val element = array.getElementBuilder(i)
                    if (element.hasItem()) remapItemReferences(element.itemBuilder, nameMapping)
                }
            }
            cv.hasPlural() -> {
                val plural = cv.pluralBuilder
                for (i in 0 until plural.entryCount) {
                    val entry = plural.getEntryBuilder(i)
                    if (entry.hasItem()) remapItemReferences(entry.itemBuilder, nameMapping)
                }
            }
        }
    }

    private fun entryHasStyleValue(entry: Resources.Entry): Boolean {
        for (ci in 0 until entry.configValueCount) {
            if (valueHasStyle(entry.getConfigValue(ci).value)) return true
        }
        return false
    }

    private fun valueHasStyle(value: Resources.Value): Boolean =
        value.hasCompoundValue() && value.compoundValue.hasStyle()

    /**
     * @return (更新的 FileReference 数, 该 Value 是否引用了已改名路径)
     */
    private fun updateValue(
        valueBuilder: Resources.Value.Builder,
        mapping: Map<String, String>
    ): Pair<Int, String?> {
        return when {
            valueBuilder.hasItem() -> updateItem(valueBuilder.itemBuilder, mapping)
            valueBuilder.hasCompoundValue() -> updateCompound(valueBuilder.compoundValueBuilder, mapping)
            else -> 0 to null
        }
    }

    /** 仅当路径在当次 [mapping] 中时才改写 FileReference（白名单路径不在 mapping 内）。 */
    private fun updateItem(
        itemBuilder: Resources.Item.Builder,
        mapping: Map<String, String>
    ): Pair<Int, String?> {
        if (!itemBuilder.hasFile()) return 0 to null
        val oldPath = itemBuilder.file.path
        val newPath = ResourceMapping.lookupMappedZipPath(mapping, oldPath) ?: return 0 to null
        if (oldPath != newPath) itemBuilder.fileBuilder.path = newPath
        return (if (oldPath != newPath) 1 else 0) to newPath
    }

    private fun updateCompound(
        cvBuilder: Resources.CompoundValue.Builder,
        mapping: Map<String, String>
    ): Pair<Int, String?> {
        var count = 0
        var sampleNewPath: String? = null
        when {
            cvBuilder.hasStyle() -> {
                val sb = cvBuilder.styleBuilder
                for (i in 0 until sb.entryCount) {
                    val (c, p) = updateItem(sb.getEntryBuilder(i).itemBuilder, mapping)
                    count += c
                    if (sampleNewPath == null && p != null) sampleNewPath = p
                }
            }
            cvBuilder.hasArray() -> {
                val ab = cvBuilder.arrayBuilder
                for (i in 0 until ab.elementCount) {
                    val (c, p) = updateItem(ab.getElementBuilder(i).itemBuilder, mapping)
                    count += c
                    if (sampleNewPath == null && p != null) sampleNewPath = p
                }
            }
            cvBuilder.hasPlural() -> {
                val pb = cvBuilder.pluralBuilder
                for (i in 0 until pb.entryCount) {
                    val (c, p) = updateItem(pb.getEntryBuilder(i).itemBuilder, mapping)
                    count += c
                    if (sampleNewPath == null && p != null) sampleNewPath = p
                }
            }
        }
        return count to sampleNewPath
    }

    private fun collectFilePaths(value: Resources.Value, out: MutableList<String>) {
        when {
            value.hasItem() && value.item.hasFile() -> out.add(value.item.file.path)
            value.hasCompoundValue() -> {
                val cv = value.compoundValue
                when {
                    cv.hasStyle() -> cv.style.entryList.forEach {
                        if (it.hasItem() && it.item.hasFile()) out.add(it.item.file.path)
                    }
                    cv.hasArray() -> cv.array.elementList.forEach {
                        if (it.hasItem() && it.item.hasFile()) out.add(it.item.file.path)
                    }
                    cv.hasPlural() -> cv.plural.entryList.forEach {
                        if (it.hasItem() && it.item.hasFile()) out.add(it.item.file.path)
                    }
                }
            }
        }
    }

}
