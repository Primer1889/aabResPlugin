package com.aabres.resguard.internal

/**
 * 将 `type/oldName -> type/newName` 映射应用到 XML 字面量（@style/xxx、name="xxx" 等）。
 */
internal object ResourceNameLiterals {

    fun apply(text: String, nameMapping: Map<String, String>): String {
        if (nameMapping.isEmpty() || text.isEmpty()) return text
        var result = text
        val ordered = nameMapping.entries.sortedByDescending { it.key.length }
        for ((key, newKey) in ordered) {
            val slash = key.indexOf('/')
            if (slash <= 0) continue
            val type = key.substring(0, slash)
            val oldName = key.substring(slash + 1)
            val (newType, newName) = resolveNewTypeAndName(type, newKey)
            if (oldName == newName && type == newType) continue

            result = result.replace("@+$type/$oldName", "@+$newType/$newName")
            result = result.replace("@$type/$oldName", "@$newType/$newName")
            result = result.replace("?$type/$oldName", "?$newType/$newName")
            result = result.replace(":$type/$oldName", ":$newType/$newName")
            result = replaceBounded(result, "$type/$oldName", "$newType/$newName")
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

    /**
     * 改写 proto Reference.name。
     * 常见形式：`id/foo`、`pkg:id/foo`、`@+id/foo`、`@id/foo`，或仅条目名 `foo`。
     */
    fun remapReferenceName(refName: String, nameMapping: Map<String, String>): String? {
        if (refName.isEmpty() || nameMapping.isEmpty()) return null
        val applied = apply(refName, nameMapping)
        if (applied != refName) return applied
        val ordered = nameMapping.entries.sortedByDescending { it.key.length }
        for ((key, newKey) in ordered) {
            val slash = key.indexOf('/')
            if (slash <= 0) continue
            val oldName = key.substring(slash + 1)
            if (refName != oldName) continue
            val (_, newName) = resolveNewTypeAndName(key.substring(0, slash), newKey)
            return newName
        }
        return null
    }

    /** 仅当前一个字符不是标识符字符时才替换，避免 `someid/foo` 被 `id/foo` 命中。 */
    private fun replaceBounded(text: String, needle: String, replacement: String): String {
        if (needle.isEmpty() || !text.contains(needle)) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val idx = text.indexOf(needle, i)
            if (idx < 0) {
                sb.append(text, i, text.length)
                break
            }
            val prev = if (idx == 0) null else text[idx - 1]
            val bounded = prev == null || (!prev.isLetterOrDigit() && prev != '_')
            if (bounded) {
                sb.append(text, i, idx)
                sb.append(replacement)
                i = idx + needle.length
            } else {
                sb.append(text, i, idx + 1)
                i = idx + 1
            }
        }
        return sb.toString()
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
