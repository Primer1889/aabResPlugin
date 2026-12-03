package com.aabres.rremove.internal

import org.jf.dexlib2.AccessFlags
import org.jf.dexlib2.DexFileFactory
import org.jf.dexlib2.HiddenApiRestriction
import org.jf.dexlib2.Opcode
import org.jf.dexlib2.Opcodes
import org.jf.dexlib2.builder.MutableMethodImplementation
import org.jf.dexlib2.builder.instruction.BuilderInstruction10x
import org.jf.dexlib2.builder.instruction.BuilderInstruction21c
import org.jf.dexlib2.builder.instruction.BuilderInstruction31i
import org.jf.dexlib2.dexbacked.DexBackedDexFile
import org.jf.dexlib2.iface.Annotation
import org.jf.dexlib2.iface.ClassDef
import org.jf.dexlib2.iface.Field
import org.jf.dexlib2.iface.Method
import org.jf.dexlib2.iface.MethodParameter
import org.jf.dexlib2.iface.instruction.NarrowLiteralInstruction
import org.jf.dexlib2.iface.instruction.ReferenceInstruction
import org.jf.dexlib2.iface.reference.FieldReference
import org.jf.dexlib2.immutable.ImmutableClassDef
import org.jf.dexlib2.immutable.ImmutableDexFile
import org.jf.dexlib2.immutable.ImmutableField
import org.jf.dexlib2.immutable.ImmutableMethod
import org.jf.dexlib2.immutable.reference.ImmutableFieldReference
import org.jf.dexlib2.immutable.value.ImmutableIntEncodedValue
import java.io.File

internal object TestDex {

    const val DRAWABLE = "Lcom/tencent/turingfd/sdk/R\$drawable;"
    const val ID = "Lcom/tencent/turingfd/sdk/R\$id;"
    const val USER = "Lcom/example/User;"

    fun intField(owner: String, name: String, initial: Int? = null): Field {
        return ImmutableField(
            owner,
            name,
            "I",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value or
                (if (initial != null) AccessFlags.FINAL.value else 0),
            initial?.let { ImmutableIntEncodedValue(it) },
            emptySet<Annotation>(),
            emptySet<HiddenApiRestriction>()
        )
    }

    fun clinit(owner: String, assigns: List<Pair<String, Int>>): Method {
        val impl = MutableMethodImplementation(1)
        for ((name, value) in assigns) {
            impl.addInstruction(BuilderInstruction31i(Opcode.CONST, 0, value))
            impl.addInstruction(
                BuilderInstruction21c(
                    Opcode.SPUT,
                    0,
                    ImmutableFieldReference(owner, name, "I")
                )
            )
        }
        impl.addInstruction(BuilderInstruction10x(Opcode.RETURN_VOID))
        return method(owner, "<clinit>", AccessFlags.STATIC.value or AccessFlags.CONSTRUCTOR.value, impl)
    }

    fun sget(owner: String, fieldOwner: String, fieldName: String): Method {
        val impl = MutableMethodImplementation(1)
        impl.addInstruction(
            BuilderInstruction21c(
                Opcode.SGET,
                0,
                ImmutableFieldReference(fieldOwner, fieldName, "I")
            )
        )
        impl.addInstruction(BuilderInstruction10x(Opcode.RETURN_VOID))
        return method(owner, "use", AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, impl)
    }

    fun type(type: String, fields: List<Field>, methods: List<Method>): ClassDef {
        return ImmutableClassDef(
            type,
            AccessFlags.PUBLIC.value or AccessFlags.FINAL.value,
            "Ljava/lang/Object;",
            emptyList<String>(),
            null,
            emptySet<Annotation>(),
            fields,
            methods
        )
    }

    fun bytes(vararg classes: ClassDef): ByteArray {
        val dex = ImmutableDexFile(Opcodes.forApi(21), classes.toList())
        val tmp = File.createTempFile("rremove-test", ".dex")
        try {
            DexFileFactory.writeDexFile(tmp.absolutePath, dex)
            return tmp.readBytes()
        } finally {
            tmp.delete()
        }
    }

    fun fieldNames(dexBytes: ByteArray, type: String): Set<String> {
        val dex = dexBytes.inputStream().use { DexBackedDexFile.fromInputStream(null, it) }
        val classDef = dex.classes.first { it.type == type }
        return classDef.fields.map { it.name }.toSet()
    }

    fun constLiterals(dexBytes: ByteArray, type: String): List<Int> {
        val dex = dexBytes.inputStream().use { DexBackedDexFile.fromInputStream(null, it) }
        val classDef = dex.classes.first { it.type == type }
        val clinit = classDef.methods.first { it.name == "<clinit>" }
        return clinit.implementation!!.instructions.mapNotNull { instr ->
            if (instr.opcode == Opcode.CONST && instr is NarrowLiteralInstruction) instr.narrowLiteral else null
        }
    }

    fun referencedFields(dexBytes: ByteArray, type: String, methodName: String): List<String> {
        val dex = dexBytes.inputStream().use { DexBackedDexFile.fromInputStream(null, it) }
        val classDef = dex.classes.first { it.type == type }
        val method = classDef.methods.first { it.name == methodName }
        return method.implementation!!.instructions.mapNotNull { instr ->
            ((instr as? ReferenceInstruction)?.reference as? FieldReference)?.name
        }
    }

    private fun method(
        owner: String,
        name: String,
        access: Int,
        impl: MutableMethodImplementation
    ): Method {
        return ImmutableMethod(
            owner,
            name,
            emptyList<MethodParameter>(),
            "V",
            access,
            emptySet<Annotation>(),
            emptySet<HiddenApiRestriction>(),
            impl
        )
    }
}
