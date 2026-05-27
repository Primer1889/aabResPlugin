package com.aabres.resguard.internal

import com.android.aapt.Resources
import org.gradle.api.logging.Logger

/**
 * 把 AAB 内资源文件改名后，同步更新 `base/resources.pb`：
 *
 * 1. 更新所有 FileReference.path → 新路径，防止 bundletool 的 `ResourceTableValidator` 抛
 *    "Module 'base' contains resource files that are not referenced from the resource table"。
 * 2. 重写 `Entry.name`：
 *    - 至少有一个 configValue 引用了已改名文件路径的 Entry（文件型资源）；
 *    - `Type.name == "style"` 下的全部 Entry（values 内联 style，无 FileReference）。
 *    bundletool 生成的 APK `resources.arsc` 中 Name 字段会与短名对齐。
 *
 * resources.pb 是 aapt2 生成的 protobuf 资源索引表
 * （[com.android.aapt.Resources.ResourceTable]），遍历路径：
 *   ResourceTable → Package → Type → Entry → ConfigValue → Value → Item.FileReference.path
 * Style / Array / Plural 里嵌套的 Item 也要一并扫描。
 */
internal object AabResourceTableRewriter : ResObfuscator.Hook {

    private const val STYLE_TYPE_NAME = "style"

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
        mappingRegistry: ResourceMappingRegistry? = null
    ): ByteArray? {
        val strippedMapping = BundlePathMapping.stripForResourceTable(mapping, tableEntryPath)

        val table = Resources.ResourceTable.parseFrom(rawBytes)
        val builder = table.toBuilder()

        var pathUpdated = 0
        var nameUpdated = 0
        val nameMapping = LinkedHashMap<String, String>()

        for (pi in 0 until builder.packageCount) {
            val pkg = builder.getPackageBuilder(pi)
            val styleTypeIndices = collectStyleTypeIndices(pkg)
            val nameGen = NameGenerator()
            // 保留 package 中已有的 entry 名，避免生成冲突
            val usedNames = HashSet<String>()
            for (ti in 0 until pkg.typeCount) {
                val type = pkg.getTypeBuilder(ti)
                for (ei in 0 until type.entryCount) {
                    val entry = type.getEntryBuilder(ei)
                    usedNames.add(entry.name)
                }
            }

            for (ti in 0 until pkg.typeCount) {
                val type = pkg.getTypeBuilder(ti)
                val obfuscateStyleType = ti in styleTypeIndices
                for (ei in 0 until type.entryCount) {
                    val entry = type.getEntryBuilder(ei)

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
                    val renameEntryName = obfuscateStyleType ||
                        (entryFilePaths.isNotEmpty() &&
                            entryFilePaths.all {
                                ResourceMapping.isPathScheduledForObfuscation(strippedMapping, it)
                            })

                    if (renameEntryName) {
                        val oldName = entry.name
                        val typeLabel = type.name.ifEmpty { STYLE_TYPE_NAME }
                        // style 无独立文件路径语义，即使引用 values/*.xml 也勿用路径派生 entry 名
                        val fromPath = if (obfuscateStyleType) {
                            null
                        } else {
                            sampleNewZipPath?.let(ResourceMapping::obfuscatedNamesFromZipPath)
                        }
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
                        entry.name = newName
                        // 不修改 Type.name：同 type 下白名单条目须保持 layout/drawable 等逻辑类型名。
                        if (oldName != newName) {
                            nameMapping["$typeLabel/$oldName"] = "$typeLabel/$newName"
                        }
                        nameUpdated++
                    }
                }
            }
        }

        if (pathUpdated == 0 && nameUpdated == 0) {
            logger.lifecycle(
                "[ResGuard] $tableEntryPath 扫描完成，无需更新（pathMapping=${strippedMapping.size} 条）"
            )
            return null
        }
        mappingRegistry?.recordResourceNames(nameMapping)
        logger.lifecycle(
            "[ResGuard] $tableEntryPath 同步更新：FileReference=$pathUpdated 个，Entry.name=$nameUpdated 个" +
                "（pathMapping=${strippedMapping.size} 条）"
        )
        return builder.build().toByteArray()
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
