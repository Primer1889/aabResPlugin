package com.aabres.resguard.internal

import com.android.aapt.Resources
import org.gradle.api.logging.Logger

/**
 * 把 AAB 内资源文件改名后，同步更新 base/resources.pb 里的 FileReference.path，
 * 防止 bundletool 的 `ResourceTableValidator` 抛出
 * "Module 'base' contains resource files that are not referenced from the resource table" 错误。
 *
 * resources.pb 是 aapt2 生成的 protobuf 格式资源索引表（schema 为
 * [com.android.aapt.Resources.ResourceTable]），遍历路径：
 *   ResourceTable -> Package -> Type -> Entry -> ConfigValue -> Value -> Item.FileReference.path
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

        var updated = 0
        for (pi in 0 until builder.packageCount) {
            val pkg = builder.getPackageBuilder(pi)
            for (ti in 0 until pkg.typeCount) {
                val type = pkg.getTypeBuilder(ti)
                for (ei in 0 until type.entryCount) {
                    val entry = type.getEntryBuilder(ei)
                    for (ci in 0 until entry.configValueCount) {
                        val value = entry.getConfigValueBuilder(ci).valueBuilder
                        updated += updateValue(value, strippedMapping)
                    }
                }
            }
        }

        if (updated == 0) {
            logger.lifecycle(
                "[ResGuard] resources.pb 扫描完成，没有需要更新的 FileReference" +
                    "（mapping=${strippedMapping.size} 条）"
            )
            return null
        }
        logger.lifecycle(
            "[ResGuard] resources.pb 同步更新 $updated 个 FileReference 路径" +
                "（mapping=${strippedMapping.size} 条）"
        )
        return builder.build().toByteArray()
    }

    private fun updateValue(
        valueBuilder: Resources.Value.Builder,
        mapping: Map<String, String>
    ): Int {
        return when {
            valueBuilder.hasItem() -> updateItem(valueBuilder.itemBuilder, mapping)
            valueBuilder.hasCompoundValue() -> updateCompound(valueBuilder.compoundValueBuilder, mapping)
            else -> 0
        }
    }

    private fun updateItem(
        itemBuilder: Resources.Item.Builder,
        mapping: Map<String, String>
    ): Int {
        if (!itemBuilder.hasFile()) return 0
        val oldPath = itemBuilder.file.path
        val newPath = mapping[oldPath] ?: return 0
        if (oldPath == newPath) return 0
        itemBuilder.fileBuilder.path = newPath
        return 1
    }

    private fun updateCompound(
        cvBuilder: Resources.CompoundValue.Builder,
        mapping: Map<String, String>
    ): Int {
        var count = 0
        when {
            cvBuilder.hasStyle() -> {
                val sb = cvBuilder.styleBuilder
                for (i in 0 until sb.entryCount) {
                    count += updateItem(sb.getEntryBuilder(i).itemBuilder, mapping)
                }
            }
            cvBuilder.hasArray() -> {
                val ab = cvBuilder.arrayBuilder
                for (i in 0 until ab.elementCount) {
                    count += updateItem(ab.getElementBuilder(i).itemBuilder, mapping)
                }
            }
            cvBuilder.hasPlural() -> {
                val pb = cvBuilder.pluralBuilder
                for (i in 0 until pb.entryCount) {
                    count += updateItem(pb.getEntryBuilder(i).itemBuilder, mapping)
                }
            }
        }
        return count
    }
}
