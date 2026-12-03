package com.aabres.rremove.internal

import org.jf.dexlib2.DexFileFactory
import org.jf.dexlib2.Opcode
import org.jf.dexlib2.builder.MutableMethodImplementation
import org.jf.dexlib2.dexbacked.DexBackedDexFile
import org.jf.dexlib2.iface.ClassDef
import org.jf.dexlib2.iface.DexFile
import org.jf.dexlib2.iface.Field
import org.jf.dexlib2.iface.Method
import org.jf.dexlib2.iface.instruction.Instruction
import org.jf.dexlib2.iface.instruction.NarrowLiteralInstruction
import org.jf.dexlib2.iface.instruction.OneRegisterInstruction
import org.jf.dexlib2.iface.instruction.ReferenceInstruction
import org.jf.dexlib2.iface.reference.FieldReference
import org.jf.dexlib2.iface.value.IntEncodedValue
import org.jf.dexlib2.immutable.ImmutableClassDef
import org.jf.dexlib2.immutable.ImmutableDexFile
import org.jf.dexlib2.immutable.ImmutableMethod
import java.io.File

internal data class DexInput(
    val entryName: String,
    val bytes: ByteArray
)

internal data class RemoveResult(
    val outputs: List<ByteArray>,
    val rClassCount: Int,
    val removed: List<RemovedField>,
    val kept: List<KeptField>
)

/**
 * 从一组 dex 里删除命中规则、且没有外部引用的 R 字段。
 *
 * R 字段的赋值在自己的 `<clinit>` 里，用 sput 写进去。这种写入不算引用。
 * 其它 sget / sput / iget / iput 都算引用，字段会保留。
 */
internal object RFieldRemover {

    private data class FieldKey(val owner: String, val name: String, val type: String)

    private data class Candidate(
        val dexIndex: Int,
        val dexEntry: String,
        val key: FieldKey,
        val value: Int?
    )

    fun process(dexes: List<DexInput>, patterns: List<String>): RemoveResult {
        if (dexes.isEmpty()) {
            return RemoveResult(emptyList(), 0, emptyList(), emptyList())
        }
        val matcher = FieldNameMatcher(patterns)
        val loaded = dexes.map { input ->
            input to loadDex(input)
        }

        var rClassCount = 0
        val candidates = mutableListOf<Candidate>()
        for ((index, pair) in loaded.withIndex()) {
            val (input, dex) = pair
            for (classDef in dex.classes) {
                if (!RClassNames.isRClass(classDef.type)) continue
                rClassCount++
                val clinitValues = clinitIntValues(classDef)
                for (field in classDef.staticFields) {
                    if (!matcher.matches(classDef.type, field.name)) continue
                    candidates += Candidate(
                        dexIndex = index,
                        dexEntry = input.entryName,
                        key = FieldKey(classDef.type, field.name, field.type),
                        value = intValue(field) ?: clinitValues[field.name]
                    )
                }
            }
        }

        if (candidates.isEmpty()) {
            return RemoveResult(dexes.map { it.bytes }, rClassCount, emptyList(), emptyList())
        }

        val interesting = candidates.associateBy { it.key }
        val referencedBy = HashMap<FieldKey, MutableList<String>>()
        for ((_, dex) in loaded) {
            collectReferences(dex, interesting.keys, referencedBy)
        }

        val removed = mutableListOf<RemovedField>()
        val kept = mutableListOf<KeptField>()
        val removedByDex = HashMap<Int, MutableMap<String, MutableSet<String>>>()
        for (candidate in candidates) {
            val callers = referencedBy[candidate.key]
            val javaName = RClassNames.javaField(candidate.key.owner, candidate.key.name)
            if (callers.isNullOrEmpty()) {
                removed += RemovedField(javaName, candidate.value, candidate.dexEntry)
                val byClass = removedByDex.getOrPut(candidate.dexIndex) { HashMap() }
                byClass.getOrPut(candidate.key.owner) { LinkedHashSet() }.add(candidate.key.name)
            } else {
                kept += KeptField(javaName, candidate.value, candidate.dexEntry, callers.toList())
            }
        }

        val outputs = dexes.mapIndexed { index, input ->
            val byClass = removedByDex[index]
            if (byClass.isNullOrEmpty()) input.bytes else rewriteDex(loaded[index].second, byClass)
        }
        removed.sortBy { it.javaName }
        kept.sortBy { it.javaName }
        return RemoveResult(outputs, rClassCount, removed, kept)
    }

    private fun loadDex(input: DexInput): DexFile {
        try {
            return input.bytes.inputStream().use { stream ->
                DexBackedDexFile.fromInputStream(null, stream)
            }
        } catch (e: Exception) {
            throw IllegalStateException("无法解析 dex: ${input.entryName}", e)
        }
    }

    private fun collectReferences(
        dex: DexFile,
        interesting: Set<FieldKey>,
        referencedBy: MutableMap<FieldKey, MutableList<String>>
    ) {
        for (classDef in dex.classes) {
            for (method in classDef.methods) {
                val impl = method.implementation ?: continue
                val caller = RClassNames.javaType(classDef.type) + "." + method.name
                for (instr in impl.instructions) {
                    val ref = fieldReference(instr) ?: continue
                    val key = FieldKey(ref.definingClass, ref.name, ref.type)
                    if (key !in interesting) continue
                    if (isOwnClinitWrite(classDef.type, method.name, instr, ref)) continue
                    val callers = referencedBy.getOrPut(key) { mutableListOf() }
                    if (callers.size < 8 && caller !in callers) callers += caller
                }
            }
        }
    }

    /** R 类 `<clinit>` 里给自己的字段赋值，不是使用。 */
    private fun isOwnClinitWrite(
        classType: String,
        methodName: String,
        instr: Instruction,
        ref: FieldReference
    ): Boolean {
        return methodName == "<clinit>" &&
            classType == ref.definingClass &&
            instr.opcode.name.startsWith("sput")
    }

    private fun rewriteDex(dex: DexFile, removedByClass: Map<String, Set<String>>): ByteArray {
        val classes = dex.classes.map { classDef ->
            val removed = removedByClass[classDef.type] ?: return@map classDef
            rewriteClass(classDef, removed)
        }.toList()
        val rewritten = ImmutableDexFile(dex.opcodes, classes)
        val tmp = File.createTempFile("rremove-", ".dex")
        try {
            DexFileFactory.writeDexFile(tmp.absolutePath, rewritten)
            return tmp.readBytes()
        } catch (e: Exception) {
            throw IllegalStateException("回写 dex 失败", e)
        } finally {
            tmp.delete()
        }
    }

    private fun rewriteClass(classDef: ClassDef, removed: Set<String>): ClassDef {
        val fields = classDef.fields.filter { it.name !in removed }.toList()
        val methods = classDef.methods.map { rewriteMethod(it, removed) }.toList()
        return ImmutableClassDef(
            classDef.type,
            classDef.accessFlags,
            classDef.superclass,
            classDef.interfaces,
            classDef.sourceFile,
            classDef.annotations,
            fields,
            methods
        )
    }

    private fun rewriteMethod(method: Method, removed: Set<String>): Method {
        val impl = method.implementation ?: return method
        val mutable = MutableMethodImplementation(impl)
        val instructions = mutable.instructions
        val drop = LinkedHashSet<Int>()
        for (index in instructions.indices) {
            val instr = instructions[index]
            val ref = fieldReference(instr) ?: continue
            if (ref.definingClass != method.definingClass || ref.name !in removed) continue
            drop += index
            val register = writeRegister(instr) ?: continue
            if (index > 0 && constRegister(instructions[index - 1]) == register &&
                !keptWriteUsesRegister(instructions, index + 1, register, method.definingClass, removed)
            ) {
                drop += index - 1
            }
        }
        if (drop.isEmpty()) return method
        for (index in drop.sortedDescending()) {
            mutable.removeInstruction(index)
        }
        return ImmutableMethod(
            method.definingClass,
            method.name,
            method.parameters,
            method.returnType,
            method.accessFlags,
            method.annotations,
            method.hiddenApiRestrictions,
            mutable
        )
    }

    /** 下一条还要用同一个寄存器写一个保留字段时，不能把前面的 const 一起删掉。 */
    private fun keptWriteUsesRegister(
        instructions: List<Instruction>,
        nextIndex: Int,
        register: Int,
        owner: String,
        removed: Set<String>
    ): Boolean {
        if (nextIndex >= instructions.size) return false
        val next = instructions[nextIndex]
        if (writeRegister(next) != register) return false
        val ref = fieldReference(next) ?: return false
        return ref.definingClass == owner && ref.name !in removed
    }

    private fun clinitIntValues(classDef: ClassDef): Map<String, Int> {
        val method = classDef.methods.firstOrNull { it.name == "<clinit>" } ?: return emptyMap()
        val impl = method.implementation ?: return emptyMap()
        val registers = HashMap<Int, Int>()
        val values = HashMap<String, Int>()
        for (instr in impl.instructions) {
            val constReg = constRegister(instr)
            if (constReg != null && instr is NarrowLiteralInstruction) {
                registers[constReg] = instr.narrowLiteral
                continue
            }
            val ref = fieldReference(instr) ?: continue
            if (!instr.opcode.name.startsWith("sput") || ref.definingClass != classDef.type || ref.type != "I") {
                continue
            }
            val register = writeRegister(instr) ?: continue
            val value = registers[register] ?: continue
            values[ref.name] = value
        }
        return values
    }

    private fun intValue(field: Field): Int? {
        val initial = field.initialValue
        return if (initial is IntEncodedValue) initial.value else null
    }

    private fun fieldReference(instr: Instruction): FieldReference? {
        val reference = (instr as? ReferenceInstruction)?.reference
        return reference as? FieldReference
    }

    private fun writeRegister(instr: Instruction): Int? {
        if (!instr.opcode.name.startsWith("sput")) return null
        return (instr as? OneRegisterInstruction)?.registerA
    }

    private fun constRegister(instr: Instruction): Int? {
        if (instr !is OneRegisterInstruction) return null
        return when (instr.opcode) {
            Opcode.CONST, Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST_HIGH16 -> instr.registerA
            else -> null
        }
    }
}
