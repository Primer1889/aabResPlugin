package com.aabres.resguard.internal

import com.android.aapt.Resources
import org.gradle.api.logging.Logger

/**
 * 把 AAB 内资源文件改名后，同步更新 `base/resources.pb`：
 *
 * 1. 更新所有 FileReference.path → 新路径，防止 bundletool 的 `ResourceTableValidator` 抛
 *    "Module 'base' contains resource files that are not referenced from the resource table"。
 * 2. 对于"至少有一个 configValue 引用了已改名文件路径"的 Entry，重写其 `Entry.name`。
 *    这样 bundletool 生成的 APK `resources.arsc` 中对应条目的 Name 字段也会是短名，
 *    与文件路径保持一致。
 *
 * resources.pb 是 aapt2 生成的 protobuf 资源索引表
 * （[com.android.aapt.Resources.ResourceTable]），遍历路径：
 *   ResourceTable → Package → Type → Entry → ConfigValue → Value → Item.FileReference.path
 * Style / Array / Plural 里嵌套的 Item 也要一并扫描。
 */
internal object AabResourceTableRewriter : ResObfuscator.Hook {

    /** resources.pb 里的 path 不含模块名前缀（例如 "res/layout/activity_main.xml"）。 */
    private const val MODULE_PREFIX = "base/"

    override fun rewriteEntry(
        entryName: String,
        rawBytes: ByteArray,
        mapping: Map<String, String>,
        logger: Logger
    ): ByteArray? {
        if (entryName != "base/resources.pb") return null
        if (mapping.isEmpty()) {
            logger.lifecycle("[ResGuard] resources.pb: mapping 为空，跳过")
            return null
        }

        val strippedMapping: Map<String, String> = mapping
            .filterKeys { it.startsWith(MODULE_PREFIX) }
            .mapKeys { it.key.removePrefix(MODULE_PREFIX) }
            .mapValues { it.value.removePrefix(MODULE_PREFIX) }
        if (strippedMapping.isEmpty()) {
            logger.lifecycle("[ResGuard] resources.pb: 没有 $MODULE_PREFIX 前缀的映射，跳过")
            return null
        }

        val table = Resources.ResourceTable.parseFrom(rawBytes)
        val builder = table.toBuilder()

        var pathUpdated = 0
        var nameUpdated = 0

        for (pi in 0 until builder.packageCount) {
            val pkg = builder.getPackageBuilder(pi)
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
                for (ei in 0 until type.entryCount) {
                    val entry = type.getEntryBuilder(ei)

                    var entryRefRenamed = false
                    for (ci in 0 until entry.configValueCount) {
                        val value = entry.getConfigValueBuilder(ci).valueBuilder
                        val (pathCount, touched) = updateValue(value, strippedMapping)
                        pathUpdated += pathCount
                        if (touched) entryRefRenamed = true
                    }

                    if (entryRefRenamed) {
                        val oldName = entry.name
                        var newName: String
                        do {
                            newName = nameGen.next()
                        } while (newName in usedNames)
                        usedNames.add(newName)
                        usedNames.remove(oldName)
                        entry.name = newName
                        nameUpdated++
                    }
                }
            }
        }

        if (pathUpdated == 0 && nameUpdated == 0) {
            logger.lifecycle(
                "[ResGuard] resources.pb 扫描完成，无需更新（mapping=${strippedMapping.size} 条）"
            )
            return null
        }
        logger.lifecycle(
            "[ResGuard] resources.pb 同步更新：FileReference=$pathUpdated 个，Entry.name=$nameUpdated 个" +
                "（mapping=${strippedMapping.size} 条）"
        )
        return builder.build().toByteArray()
    }

    /**
     * @return (更新的 FileReference 数, 该 Value 是否引用了已改名路径)
     */
    private fun updateValue(
        valueBuilder: Resources.Value.Builder,
        mapping: Map<String, String>
    ): Pair<Int, Boolean> {
        return when {
            valueBuilder.hasItem() -> updateItem(valueBuilder.itemBuilder, mapping)
            valueBuilder.hasCompoundValue() -> updateCompound(valueBuilder.compoundValueBuilder, mapping)
            else -> 0 to false
        }
    }

    /**
     * @return (是否实际改写了 FileReference.path[0 或 1], 是否为"引用了 mapping 中路径"的 Item)
     *  若 oldPath == newPath，视为"已经是新名"——仍判定为 touched=true，以便 Entry.name 对齐。
     */
    private fun updateItem(
        itemBuilder: Resources.Item.Builder,
        mapping: Map<String, String>
    ): Pair<Int, Boolean> {
        if (!itemBuilder.hasFile()) return 0 to false
        val oldPath = itemBuilder.file.path
        val newPath = mapping[oldPath] ?: return 0 to false
        if (oldPath == newPath) return 0 to true
        itemBuilder.fileBuilder.path = newPath
        return 1 to true
    }

    private fun updateCompound(
        cvBuilder: Resources.CompoundValue.Builder,
        mapping: Map<String, String>
    ): Pair<Int, Boolean> {
        var count = 0
        var touched = false
        when {
            cvBuilder.hasStyle() -> {
                val sb = cvBuilder.styleBuilder
                for (i in 0 until sb.entryCount) {
                    val (c, t) = updateItem(sb.getEntryBuilder(i).itemBuilder, mapping)
                    count += c; if (t) touched = true
                }
            }
            cvBuilder.hasArray() -> {
                val ab = cvBuilder.arrayBuilder
                for (i in 0 until ab.elementCount) {
                    val (c, t) = updateItem(ab.getElementBuilder(i).itemBuilder, mapping)
                    count += c; if (t) touched = true
                }
            }
            cvBuilder.hasPlural() -> {
                val pb = cvBuilder.pluralBuilder
                for (i in 0 until pb.entryCount) {
                    val (c, t) = updateItem(pb.getEntryBuilder(i).itemBuilder, mapping)
                    count += c; if (t) touched = true
                }
            }
        }
        return count to touched
    }
}
