package com.aabres.rremove.internal

import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.AbstractInsnNode
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.FrameNode
import org.objectweb.asm.tree.InsnNode
import org.objectweb.asm.tree.IntInsnNode
import org.objectweb.asm.tree.LdcInsnNode
import org.objectweb.asm.tree.LineNumberNode
import org.objectweb.asm.tree.MethodNode

internal data class ClassFile(
    val path: String,
    val bytes: ByteArray
)

/**
 * ByteX shrink-r 的两遍扫描，作用在 class 而不是 dex。
 *
 * 名单里的 int 字段如果还能读到常量，就把别处的 GETSTATIC 换成 LDC，然后删掉字段。
 * 删完之后这个字段不再被使用。读不到常量、又确实还有别的引用时保留。
 * 完全没有引用的字段直接删，不要求是 int。
 */
internal object RFieldSlimmer {

    private data class FieldKey(val owner: String, val name: String, val desc: String)

    private data class Use(val from: String, val method: String, val opcode: Int)

    class Analysis(
        private val inlineValues: Map<String, Int>,
        private val deleteFields: Map<String, Set<String>>,
        private val dropClasses: Set<String>,
        private val dirtyClasses: Set<String>,
        val rClassCount: Int,
        val removed: List<RemovedField>,
        val kept: List<KeptField>
    ) {
        fun rewrite(path: String, bytes: ByteArray): Rewrite {
            if (!path.endsWith(".class")) return Rewrite.Copy
            val owner = path.removeSuffix(".class")
            if (owner in dropClasses) return Rewrite.Drop
            if (owner !in dirtyClasses) return Rewrite.Copy
            return Rewrite.Replace(rewriteClass(bytes, owner))
        }

        private fun rewriteClass(bytes: ByteArray, owner: String): ByteArray {
            val reader = ClassReader(bytes)
            val node = ClassNode()
            reader.accept(node, ClassReader.EXPAND_FRAMES)
            inlineGets(node)
            val removed = deleteFields[owner].orEmpty()
            if (removed.isNotEmpty()) {
                node.fields.removeIf { it.name in removed }
                val clinit = node.methods.firstOrNull { it.name == "<clinit>" }
                if (clinit != null) {
                    stripInitializer(clinit, owner, removed)
                    if (onlyReturn(clinit)) node.methods.remove(clinit)
                }
            }
            val writer = ClassWriter(0)
            node.accept(writer)
            return writer.toByteArray()
        }

        private fun inlineGets(node: ClassNode) {
            if (inlineValues.isEmpty()) return
            for (method in node.methods) {
                for (insn in method.instructions.toArray()) {
                    if (insn !is FieldInsnNode || insn.opcode != Opcodes.GETSTATIC) continue
                    val value = inlineValues[key(insn.owner, insn.name, insn.desc)] ?: continue
                    method.instructions.set(insn, LdcInsnNode(value))
                }
            }
        }

        private fun stripInitializer(method: MethodNode, owner: String, removed: Set<String>) {
            val drop = ArrayList<AbstractInsnNode>()
            for (insn in method.instructions) {
                if (insn !is FieldInsnNode || insn.opcode != Opcodes.PUTSTATIC) continue
                if (insn.owner != owner || insn.name !in removed) continue
                drop += insn
                val previous = previousReal(insn)
                if (previous != null && intConst(previous) != null) drop += previous
            }
            drop.forEach { method.instructions.remove(it) }
        }
    }

    sealed class Rewrite {
        data object Copy : Rewrite()
        data object Drop : Rewrite()
        class Replace(val bytes: ByteArray) : Rewrite()
    }

    fun analyze(classes: () -> Sequence<ClassFile>, patterns: List<String>): Analysis {
        val matcher = FieldNameMatcher(patterns)
        val candidates = LinkedHashMap<FieldKey, Int?>()
        val rClassFields = HashMap<String, MutableList<FieldKey>>()
        val uses = HashMap<FieldKey, MutableList<Use>>()
        val hardRefs = HashSet<String>()
        var rClassCount = 0

        for (file in classes()) {
            val reader = ClassReader(file.bytes)
            val owner = reader.className
            val isR = RClassNames.isRInternal(owner)
            if (isR) rClassCount++
            reader.accept(object : org.objectweb.asm.ClassVisitor(Opcodes.ASM9) {
                override fun visitField(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    value: Any?
                ): org.objectweb.asm.FieldVisitor? {
                    if (!isR) return null
                    val key = FieldKey(owner, name, descriptor)
                    rClassFields.getOrPut(owner) { mutableListOf() }.add(key)
                    if ((access and Opcodes.ACC_STATIC) != 0 &&
                        matcher.matches(RClassNames.descriptor(owner), name)
                    ) {
                        val known = (value as? Int) ?: candidates[key]
                        candidates[key] = known
                    }
                    return null
                }

                override fun visitMethod(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<out String>?
                ): org.objectweb.asm.MethodVisitor {
                    return Scanner(
                        owner = owner,
                        method = name,
                        clinit = isR && name == "<clinit>",
                        matcher = matcher,
                        candidates = candidates,
                        uses = uses,
                        hardRefs = hardRefs
                    )
                }
            }, ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES)
        }

        val inlineValues = HashMap<String, Int>()
        val deleteFields = HashMap<String, MutableSet<String>>()
        val dirty = HashSet<String>()
        val removed = ArrayList<RemovedField>()
        val kept = ArrayList<KeptField>()

        for ((key, value) in candidates) {
            val external = uses[key].orEmpty().filter { use ->
                !(use.from == key.owner && use.method == "<clinit>" && use.opcode == Opcodes.PUTSTATIC)
            }
            val readsOnly = external.isNotEmpty() && external.all { it.opcode == Opcodes.GETSTATIC }
            val canInline = readsOnly && value != null && key.desc == "I"
            val unreferenced = external.isEmpty()
            if (unreferenced || canInline) {
                deleteFields.getOrPut(key.owner) { LinkedHashSet() }.add(key.name)
                dirty += key.owner
                if (canInline) {
                    inlineValues[storeKey(key)] = value
                    for (use in external) dirty += use.from
                }
                removed += RemovedField(
                    javaName = RClassNames.javaField(RClassNames.descriptor(key.owner), key.name),
                    value = value,
                    owner = key.owner,
                    inlined = canInline
                )
            } else {
                kept += KeptField(
                    javaName = RClassNames.javaField(RClassNames.descriptor(key.owner), key.name),
                    value = value,
                    owner = key.owner,
                    referencedBy = external.map { use ->
                        RClassNames.javaType(RClassNames.descriptor(use.from)) + "." + use.method
                    }.distinct().take(8)
                )
            }
        }

        val dropClasses = HashSet<String>()
        for ((owner, fields) in rClassFields) {
            val deleted = deleteFields[owner].orEmpty()
            if (deleted.isEmpty()) continue
            val stillThere = fields.any { it.name !in deleted }
            if (!stillThere && owner !in hardRefs) {
                dropClasses += owner
                dirty -= owner
            }
        }

        removed.sortBy { it.javaName }
        kept.sortBy { it.javaName }
        return Analysis(inlineValues, deleteFields, dropClasses, dirty, rClassCount, removed, kept)
    }

    private class Scanner(
        private val owner: String,
        private val method: String,
        private val clinit: Boolean,
        private val matcher: FieldNameMatcher,
        private val candidates: MutableMap<FieldKey, Int?>,
        private val uses: MutableMap<FieldKey, MutableList<Use>>,
        private val hardRefs: MutableSet<String>
    ) : org.objectweb.asm.MethodVisitor(Opcodes.ASM9) {
        private var pending: Int? = null

        override fun visitInsn(opcode: Int) {
            pending = iconst(opcode)
        }

        override fun visitIntInsn(opcode: Int, operand: Int) {
            pending = if (opcode == Opcodes.BIPUSH || opcode == Opcodes.SIPUSH) operand else null
        }

        override fun visitLdcInsn(value: Any) {
            pending = value as? Int
            val type = value as? Type ?: return
            if (type.sort == Type.OBJECT && RClassNames.isRInternal(type.internalName) && type.internalName != owner) {
                hardRefs += type.internalName
            }
        }

        override fun visitFieldInsn(opcode: Int, owner: String, name: String, descriptor: String) {
            if (RClassNames.isRInternal(owner)) {
                val key = FieldKey(owner, name, descriptor)
                if (this.clinit && opcode == Opcodes.PUTSTATIC && owner == this.owner &&
                    descriptor == "I" && pending != null && key in candidates
                ) {
                    if (candidates[key] == null) candidates[key] = pending
                }
                if (matcher.matches(RClassNames.descriptor(owner), name)) {
                    val initializer = this.clinit && opcode == Opcodes.PUTSTATIC && owner == this.owner
                    if (!initializer) {
                        uses.getOrPut(key) { mutableListOf() }.add(Use(this.owner, method, opcode))
                    }
                }
            }
            pending = null
        }

        override fun visitMethodInsn(
            opcode: Int,
            owner: String,
            name: String,
            descriptor: String,
            isInterface: Boolean
        ) {
            if (RClassNames.isRInternal(owner) && owner != this.owner) hardRefs += owner
            pending = null
        }

        override fun visitTypeInsn(opcode: Int, type: String) {
            if (RClassNames.isRInternal(type) && type != owner) hardRefs += type
            pending = null
        }

        override fun visitJumpInsn(opcode: Int, label: org.objectweb.asm.Label) {
            pending = null
        }

        override fun visitVarInsn(opcode: Int, `var`: Int) {
            pending = null
        }
    }

    private fun storeKey(key: FieldKey): String = key.owner + " " + key.name + " " + key.desc

    private fun key(owner: String, name: String, desc: String): String = "$owner $name $desc"

    private fun previousReal(insn: AbstractInsnNode): AbstractInsnNode? {
        var current = insn.previous
        while (current is LineNumberNode || current is FrameNode || current is org.objectweb.asm.tree.LabelNode) {
            current = current.previous
        }
        return current
    }

    private fun intConst(insn: AbstractInsnNode): Int? {
        iconst(insn.opcode)?.let { if (insn is InsnNode) return it }
        if (insn is IntInsnNode && (insn.opcode == Opcodes.BIPUSH || insn.opcode == Opcodes.SIPUSH)) {
            return insn.operand
        }
        if (insn is LdcInsnNode && insn.cst is Int) return insn.cst as Int
        return null
    }

    private fun iconst(opcode: Int): Int? = when (opcode) {
        Opcodes.ICONST_M1 -> -1
        Opcodes.ICONST_0 -> 0
        Opcodes.ICONST_1 -> 1
        Opcodes.ICONST_2 -> 2
        Opcodes.ICONST_3 -> 3
        Opcodes.ICONST_4 -> 4
        Opcodes.ICONST_5 -> 5
        else -> null
    }

    private fun onlyReturn(method: MethodNode): Boolean {
        val real = method.instructions.toArray().filter {
            it !is LineNumberNode && it !is FrameNode && it !is org.objectweb.asm.tree.LabelNode
        }
        return real.size == 1 && real[0].opcode == Opcodes.RETURN
    }
}
