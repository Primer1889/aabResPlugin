package com.aabres.rremove.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.LdcInsnNode

class RFieldSlimmerTest {

    private val owner = "com/tencent/turingfd/sdk/R\$drawable"

    @Test
    fun inlinesReferencedFieldThenDeletesIt() {
        val classes = listOf(
            ClassFile("$owner.class", rClass()),
            ClassFile("com/example/User.class", userClass(owner, "vigame_button_download"))
        )
        val analysis = RFieldSlimmer.analyze({ classes.asSequence() }, listOf("vigame*"))

        assertEquals(
            listOf("com.tencent.turingfd.sdk.R.drawable.vigame_button_download"),
            analysis.removed.map { it.javaName }
        )
        assertTrue(analysis.removed.single().inlined)
        assertEquals(0x7f0803a8, analysis.removed.single().value)
        assertTrue(analysis.kept.isEmpty())

        val rBytes = (analysis.rewrite("$owner.class", classes[0].bytes) as RFieldSlimmer.Rewrite.Replace).bytes
        assertEquals(setOf("other_icon", "ap_vigame_close"), fieldNames(rBytes))
        assertFalse(methodRefs(rBytes, "<clinit>").contains("vigame_button_download"))

        val userBytes = (analysis.rewrite("com/example/User.class", classes[1].bytes) as RFieldSlimmer.Rewrite.Replace).bytes
        assertEquals(listOf(0x7f0803a8), ldcInts(userBytes, "use"))
        assertTrue(methodRefs(userBytes, "use").isEmpty())
    }

    @Test
    fun dropsRClassWhenEveryFieldIsRemoved() {
        val only = ClassFile(
            "$owner.class",
            rClass(assignOther = false)
        )
        val user = ClassFile("com/example/User.class", userClass(owner, "vigame_button_download"))
        val analysis = RFieldSlimmer.analyze({ sequenceOf(only, user) }, listOf("vigame*"))

        assertTrue(analysis.rewrite("$owner.class", only.bytes) is RFieldSlimmer.Rewrite.Drop)
        val userBytes = (analysis.rewrite(user.path, user.bytes) as RFieldSlimmer.Rewrite.Replace).bytes
        assertEquals(listOf(0x7f0803a8), ldcInts(userBytes, "use"))
    }

    @Test
    fun keepsFieldWrittenFromOutside() {
        val classes = listOf(
            ClassFile("$owner.class", rClass()),
            ClassFile("com/example/Writer.class", writerClass())
        )
        val analysis = RFieldSlimmer.analyze({ classes.asSequence() }, listOf("vigame*"))

        assertTrue(analysis.removed.isEmpty())
        assertEquals("com.example.Writer.write", analysis.kept.single().referencedBy.single())
        assertTrue(analysis.rewrite("$owner.class", classes[0].bytes) is RFieldSlimmer.Rewrite.Copy)
    }

    @Test
    fun deletesUnreferencedFieldWithoutTouchingOthers() {
        val file = ClassFile("$owner.class", rClass())
        val analysis = RFieldSlimmer.analyze({ sequenceOf(file) }, listOf("vigame*"))

        assertEquals(listOf("com.tencent.turingfd.sdk.R.drawable.vigame_button_download"), analysis.removed.map { it.javaName })
        assertFalse(analysis.removed.single().inlined)
        val bytes = (analysis.rewrite(file.path, file.bytes) as RFieldSlimmer.Rewrite.Replace).bytes
        assertEquals(setOf("other_icon", "ap_vigame_close"), fieldNames(bytes))
    }

    @Test
    fun finalFieldConstantIsInlined() {
        val type = "com/example/R\$id"
        val bytes = finalRClass(type)
        val user = userClass(type, "vigame_kept")
        val analysis = RFieldSlimmer.analyze(
            { sequenceOf(ClassFile("$type.class", bytes), ClassFile("com/example/User.class", user)) },
            listOf("regex:vigame_.*")
        )
        assertEquals("com.example.R.id.vigame_kept", analysis.removed.single().javaName)
        assertEquals(0x7f090002, analysis.removed.single().value)
        assertTrue(analysis.rewrite("$type.class", bytes) is RFieldSlimmer.Rewrite.Drop)
        val userBytes = (analysis.rewrite("com/example/User.class", user) as RFieldSlimmer.Rewrite.Replace).bytes
        assertEquals(listOf(0x7f090002), ldcInts(userBytes, "use"))
    }

    private fun rClass(assignOther: Boolean = true): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL, owner, null, "java/lang/Object", null)
        cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "vigame_button_download", "I", null, null).visitEnd()
        if (assignOther) {
            cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "other_icon", "I", null, null).visitEnd()
            cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "ap_vigame_close", "I", null, null).visitEnd()
        }
        val mv = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null)
        mv.visitLdcInsn(0x7f0803a8)
        mv.visitFieldInsn(Opcodes.PUTSTATIC, owner, "vigame_button_download", "I")
        if (assignOther) {
            mv.visitLdcInsn(0x11)
            mv.visitFieldInsn(Opcodes.PUTSTATIC, owner, "other_icon", "I")
            mv.visitLdcInsn(0x22)
            mv.visitFieldInsn(Opcodes.PUTSTATIC, owner, "ap_vigame_close", "I")
        }
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(1, 0)
        mv.visitEnd()
        cw.visitEnd()
        return cw.toByteArray()
    }

    private fun finalRClass(type: String): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL, type, null, "java/lang/Object", null)
        cw.visitField(
            Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL,
            "vigame_kept",
            "I",
            null,
            0x7f090002
        ).visitEnd()
        cw.visitEnd()
        return cw.toByteArray()
    }

    private fun userClass(fieldOwner: String, fieldName: String): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "com/example/User", null, "java/lang/Object", null)
        val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "use", "()I", null, null)
        mv.visitFieldInsn(Opcodes.GETSTATIC, fieldOwner, fieldName, "I")
        mv.visitInsn(Opcodes.IRETURN)
        mv.visitMaxs(1, 0)
        mv.visitEnd()
        cw.visitEnd()
        return cw.toByteArray()
    }

    private fun writerClass(): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "com/example/Writer", null, "java/lang/Object", null)
        val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "write", "()V", null, null)
        mv.visitLdcInsn(1)
        mv.visitFieldInsn(Opcodes.PUTSTATIC, owner, "vigame_button_download", "I")
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(1, 0)
        mv.visitEnd()
        cw.visitEnd()
        return cw.toByteArray()
    }

    private fun fieldNames(bytes: ByteArray): Set<String> {
        val node = ClassNode()
        ClassReader(bytes).accept(node, 0)
        return node.fields.map { it.name }.toSet()
    }

    private fun methodRefs(bytes: ByteArray, method: String): List<String> {
        val node = ClassNode()
        ClassReader(bytes).accept(node, 0)
        val target = node.methods.first { it.name == method }
        return target.instructions.toArray().mapNotNull { insn ->
            (insn as? FieldInsnNode)?.name
        }
    }

    private fun ldcInts(bytes: ByteArray, method: String): List<Int> {
        val node = ClassNode()
        ClassReader(bytes).accept(node, 0)
        val target = node.methods.first { it.name == method }
        return target.instructions.toArray().mapNotNull { insn ->
            (insn as? LdcInsnNode)?.cst as? Int
        }
    }
}
