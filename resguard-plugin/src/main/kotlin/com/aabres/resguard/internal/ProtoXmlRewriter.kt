package com.aabres.resguard.internal

import com.android.aapt.Resources

/**
 * 改写 aapt2 PROTO_XML（res 下 compiled xml / values）。
 */
internal object ProtoXmlRewriter {

    fun tryRewrite(bytes: ByteArray, nameMapping: Map<String, String>): ByteArray? {
        if (nameMapping.isEmpty()) return null
        return try {
            val node = Resources.XmlNode.parseFrom(bytes)
            val builder = node.toBuilder()
            if (!rewriteNode(builder, nameMapping)) return null
            builder.build().toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    private fun rewriteNode(node: Resources.XmlNode.Builder, nameMapping: Map<String, String>): Boolean {
        var changed = false
        if (node.hasElement()) {
            if (rewriteElement(node.elementBuilder, nameMapping)) changed = true
        } else if (node.hasText()) {
            val newText = ResourceNameLiterals.apply(node.text, nameMapping)
            if (newText != node.text) {
                node.text = newText
                changed = true
            }
        }
        return changed
    }

    private fun rewriteElement(el: Resources.XmlElement.Builder, nameMapping: Map<String, String>): Boolean {
        var changed = false
        for (i in 0 until el.attributeCount) {
            if (rewriteAttribute(el.getAttributeBuilder(i), nameMapping)) changed = true
        }
        for (i in 0 until el.childCount) {
            if (rewriteNode(el.getChildBuilder(i), nameMapping)) changed = true
        }
        return changed
    }

    private fun rewriteAttribute(attr: Resources.XmlAttribute.Builder, nameMapping: Map<String, String>): Boolean {
        var changed = false
        if (attr.value.isNotEmpty()) {
            val newValue = ResourceNameLiterals.apply(attr.value, nameMapping)
            if (newValue != attr.value) {
                attr.value = newValue
                changed = true
            }
        }
        if (attr.hasCompiledItem()) {
            val item = attr.compiledItemBuilder
            if (item.hasRef()) {
                val ref = item.refBuilder
                if (ref.name.isNotEmpty()) {
                    val newName = remapRefName(ref.name, nameMapping)
                    if (newName != null && newName != ref.name) {
                        ref.name = newName
                        changed = true
                    }
                }
            }
        }
        return changed
    }

    /** ref.name 可能为 "Theme.X" 或完整 "@style/Theme.X" */
    private fun remapRefName(refName: String, nameMapping: Map<String, String>): String? {
        val applied = ResourceNameLiterals.apply(refName, nameMapping)
        if (applied != refName) return applied
        for ((key, newKey) in nameMapping) {
            val slash = key.indexOf('/')
            if (slash <= 0) continue
            val oldName = key.substring(slash + 1)
            val (_, newName) = ResourceNameLiterals.resolveNewTypeAndName(
                key.substring(0, slash),
                newKey
            )
            if (refName == oldName) return newName
        }
        return null
    }
}
