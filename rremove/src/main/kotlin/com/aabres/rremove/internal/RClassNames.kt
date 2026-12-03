package com.aabres.rremove.internal

/**
 * R 类判定和字段的几种写法。
 *
 * `Lcom/tencent/turingfd/sdk/R$drawable;` + `vigame_button_download` 对应：
 * - 字段名 `vigame_button_download`
 * - `drawable.vigame_button_download`
 * - `com.tencent.turingfd.sdk.R.drawable.vigame_button_download`
 */
internal object RClassNames {

    private val R_CLASS = Regex("^L(?:.+/)?R(?:\\$.*)?;$")

    fun isRClass(typeDescriptor: String): Boolean = R_CLASS.matches(typeDescriptor)

    fun isRInternal(internalName: String): Boolean {
        val simple = internalName.substringAfterLast('/')
        return simple == "R" || simple.startsWith("R$")
    }

    fun descriptor(internalName: String): String = "L$internalName;"

    fun javaField(typeDescriptor: String, fieldName: String): String {
        return javaType(typeDescriptor) + "." + fieldName
    }

    fun matchNames(typeDescriptor: String, fieldName: String): List<String> {
        val internal = typeDescriptor.removePrefix("L").removeSuffix(";")
        val tail = internal.substringAfterLast('/')
        val typeName = if ('$' in tail) tail.substringAfter('$') else ""
        val names = ArrayList<String>(3)
        names += fieldName
        if (typeName.isNotEmpty()) names += "$typeName.$fieldName"
        names += javaField(typeDescriptor, fieldName)
        return names
    }

    fun javaType(typeDescriptor: String): String {
        return typeDescriptor.removePrefix("L").removeSuffix(";")
            .replace('/', '.')
            .replace('$', '.')
    }
}
