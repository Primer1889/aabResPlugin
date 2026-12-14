package com.aabres.metaremove

import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty

/**
 * metaRemove 的 DSL。
 *
 * [packagePrefixes] 里的每一条是包名前缀。类自己的名字，或 `@DebugMetadata` 的 `c`，
 * 按包边界命中任一前缀时，去掉这个类上的 DebugMetadata。
 */
abstract class MetaRemoveExtension {

    /** 为 false 时不改 class，只写一份说明报告。 */
    abstract val enable: Property<Boolean>

    /** 包名前缀。空列表不会移除任何注解。 */
    abstract val packagePrefixes: SetProperty<String>

    fun packagePrefixes(vararg prefixes: String) {
        packagePrefixes.addAll(prefixes.toList())
    }

    fun packagePrefixes(prefixes: Iterable<String>) {
        packagePrefixes.addAll(prefixes.toList())
    }
}
