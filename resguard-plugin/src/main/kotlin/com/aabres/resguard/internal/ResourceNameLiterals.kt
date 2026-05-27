package com.aabres.resguard.internal

/**
 * 将 `type/oldName -> type/newName` 映射应用到 XML 字面量（@style/xxx、name="xxx" 等）。
 */
internal object ResourceNameLiterals {

    fun apply(text: String, nameMapping: Map<String, String>): String {
        if (nameMapping.isEmpty() || text.isEmpty()) return text
        var result = text
        for ((key, newKey) in nameMapping) {
            val slash = key.indexOf('/')
            if (slash <= 0) continue
            val type = key.substring(0, slash)
            val oldName = key.substring(slash + 1)
            val (newType, newName) = resolveNewTypeAndName(type, newKey)
            if (oldName == newName && type == newType) continue

            result = result.replace("@$type/$oldName", "@$newType/$newName")
            result = result.replace("?$type/$oldName", "?$newType/$newName")
            result = result.replace("name=\"$oldName\"", "name=\"$newName\"")
            result = result.replace("name='$oldName'", "name='$newName'")
            // parent="Theme.X" / parent="@style/Theme.X"
            result = result.replace("parent=\"@$type/$oldName\"", "parent=\"@$newType/$newName\"")
            result = result.replace("parent=\"$oldName\"", "parent=\"$newName\"")
            result = result.replace("parent='@$type/$oldName'", "parent='@$newType/$newName'")
            result = result.replace("parent='$oldName'", "parent='$newName'")
        }
        return result
    }

    /** [newKey] 可能是 `style/a` 或路径对齐后的 `uv/za`（无原 type 前缀）。 */
    internal fun resolveNewTypeAndName(oldType: String, newKey: String): Pair<String, String> {
        val slash = newKey.indexOf('/')
        return if (slash > 0) {
            newKey.substring(0, slash) to newKey.substring(slash + 1)
        } else {
            oldType to newKey
        }
    }

    fun applyToStrings(strings: List<String>, nameMapping: Map<String, String>): Pair<List<String>, Boolean> {
        if (nameMapping.isEmpty()) return strings to false
        var changed = false
        val out = strings.map { s ->
            val r = apply(s, nameMapping)
            if (r != s) changed = true
            r
        }
        return out to changed
    }
}
