package com.aabres.metaremove.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.util.CheckClassAdapter
import java.io.PrintWriter
import java.io.StringWriter

class DebugMetadataStripperTest {

    @Test
    fun stripsWhenClassPackageMatchesAndDropsLeakedStrings() {
        val original = classBytes(
            internalName = "com/mckj/resource/Foo\$onReceive\$1",
            metadataClass = "com.mckj.resource.Foo\$onReceive\$1"
        )
        val result = DebugMetadataStripper.strip(original, listOf("com.mckj.resource"))
        assertNotNull(result)
        val bytes = result!!.bytes
        val found = inspect(bytes)
        assertFalse(found.annotations.contains(DebugMetadataStripper.DESCRIPTOR))
        assertTrue(found.annotations.contains("Ljava/lang/Deprecated;"))
        assertTrue(found.annotations.contains("Lkotlin/Metadata;"))
        assertEquals("KeepMe.kt", found.source)
        assertEquals("com/mckj/resource/Foo\$onReceive\$1", found.className)
        val text = utf(bytes)
        assertFalse(text.contains("CommonNotificationRescheduleReceiver.kt"))
        assertValid(bytes)
    }

    @Test
    fun stripsObfuscatedClassWhenMetadataClassMatches() {
        val original = classBytes(
            internalName = "com/ngytts/zsewxb\$ooo0O0oo",
            metadataClass = "com.mckj.resource.notification2.common.turbo." +
                "CommonNotificationRescheduleReceiver\$onReceive\$1"
        )
        val result = DebugMetadataStripper.strip(original, listOf("  com.mckj.resource.  "))
        assertNotNull(result)
        assertEquals("com.ngytts.zsewxb\$ooo0O0oo", result!!.removed.className)
        assertTrue(result.removed.metadataClass!!.startsWith("com.mckj.resource."))
        val text = utf(result.bytes)
        assertFalse(text.contains("CommonNotificationRescheduleReceiver"))
        assertTrue(text.contains("zsewxb"))
        assertFalse(inspect(result.bytes).annotations.contains(DebugMetadataStripper.DESCRIPTOR))
        assertValid(result.bytes)
    }

    @Test
    fun stripsWhenBinaryNameMatchesEvenIfMetadataClassIsElsewhere() {
        val original = classBytes(
            internalName = "com/ngytts/zsewxb\$ooo0O0oo",
            metadataClass = "com.other.Original"
        )
        val result = DebugMetadataStripper.strip(original, listOf("com.ngytts"))
        assertNotNull(result)
        assertFalse(utf(result!!.bytes).contains("com.other.Original"))
    }

    @Test
    fun keepsAnnotationWhenNeitherNameMatches() {
        val original = classBytes(
            internalName = "com/ngytts/zsewxb\$ooo0O0oo",
            metadataClass = "com.mckj.resource2.Foo"
        )
        assertNull(DebugMetadataStripper.strip(original, listOf("com.mckj.resource")))
        assertNull(DebugMetadataStripper.strip(original, listOf("com.other")))
    }

    @Test
    fun siblingPackageKeepsAnnotation() {
        val original = classBytes(
            internalName = "com/mckj/resource2/Foo",
            metadataClass = "com.mckj.resource2.Foo"
        )
        assertNull(DebugMetadataStripper.strip(original, listOf("com.mckj.resource")))
    }

    @Test
    fun classWithoutAnnotationStaysNull() {
        val original = classBytes(
            internalName = "com/mckj/resource/Foo",
            debugMetadata = false
        )
        assertNull(DebugMetadataStripper.strip(original, listOf("com.mckj.resource")))
    }

    @Test
    fun stripsMethodAnnotationWhenMetadataClassMatches() {
        val original = classBytes(
            internalName = "com/ngytts/Hidden",
            debugMetadata = false,
            methodAnnotation = true,
            metadataClass = "com.mckj.resource.Foo\$onReceive\$1"
        )
        val result = DebugMetadataStripper.strip(original, listOf("com.mckj.resource"))
        assertNotNull(result)
        val found = inspect(result!!.bytes)
        assertFalse(found.annotations.contains(DebugMetadataStripper.DESCRIPTOR))
        assertFalse(found.methodAnnotations.contains(DebugMetadataStripper.DESCRIPTOR))
        assertFalse(utf(result.bytes).contains("CommonNotificationRescheduleReceiver"))
        assertValid(result.bytes)
    }

    @Test
    fun emptyPrefixesRemoveNothing() {
        val original = classBytes(internalName = "com/mckj/resource/Foo")
        assertNull(DebugMetadataStripper.strip(original, emptyList()))
        assertNull(DebugMetadataStripper.strip(original, listOf(" ", ".")))
    }

    private fun classBytes(
        internalName: String,
        metadataClass: String = "com.mckj.resource.Foo\$onReceive\$1",
        debugMetadata: Boolean = true,
        methodAnnotation: Boolean = false
    ): ByteArray {
        val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
        writer.visit(
            Opcodes.V1_8,
            Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL,
            internalName,
            null,
            "java/lang/Object",
            null
        )
        writer.visitSource("KeepMe.kt", null)
        visitDeprecated(writer.visitAnnotation("Ljava/lang/Deprecated;", true))
        visitMetadata(writer.visitAnnotation("Lkotlin/Metadata;", true))
        if (debugMetadata) {
            visitDebug(writer.visitAnnotation(DebugMetadataStripper.DESCRIPTOR, true), metadataClass)
        }
        val method = writer.visitMethod(
            Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL,
            "invokeSuspend",
            "(Ljava/lang/Object;)Ljava/lang/Object;",
            null,
            null
        )
        if (methodAnnotation) {
            visitDebug(method.visitAnnotation(DebugMetadataStripper.DESCRIPTOR, true), metadataClass)
        }
        method.visitCode()
        method.visitInsn(Opcodes.ACONST_NULL)
        method.visitInsn(Opcodes.ARETURN)
        method.visitMaxs(0, 0)
        method.visitEnd()
        writer.visitEnd()
        return writer.toByteArray()
    }

    private fun visitDeprecated(annotation: AnnotationVisitor) {
        annotation.visitEnd()
    }

    private fun visitMetadata(annotation: AnnotationVisitor) {
        val versions = annotation.visitArray("mv")
        versions.visit(null, 2)
        versions.visit(null, 1)
        versions.visit(null, 0)
        versions.visitEnd()
        annotation.visitEnd()
    }

    private fun visitDebug(annotation: AnnotationVisitor, metadataClass: String) {
        annotation.visit(
            "c",
            metadataClass
        )
        annotation.visit("f", "CommonNotificationRescheduleReceiver.kt")
        val lines = annotation.visitArray("l")
        lines.visit(null, 42)
        lines.visitEnd()
        annotation.visit("m", "invokeSuspend")
        annotation.visitEnd()
    }

    private fun inspect(bytes: ByteArray): Inspected {
        val annotations = mutableListOf<String>()
        val methodAnnotations = mutableListOf<String>()
        var source: String? = null
        var className = ""
        ClassReader(bytes).accept(
            object : ClassVisitor(Opcodes.ASM9) {
                override fun visit(
                    version: Int,
                    access: Int,
                    name: String,
                    signature: String?,
                    superName: String?,
                    interfaces: Array<out String>?
                ) {
                    className = name
                }

                override fun visitSource(file: String?, debug: String?) {
                    source = file
                }

                override fun visitAnnotation(descriptor: String, visible: Boolean): AnnotationVisitor? {
                    annotations += descriptor
                    return null
                }

                override fun visitMethod(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<out String>?
                ): MethodVisitor {
                    return object : MethodVisitor(Opcodes.ASM9) {
                        override fun visitAnnotation(descriptor: String, visible: Boolean): AnnotationVisitor? {
                            methodAnnotations += descriptor
                            annotations += descriptor
                            return null
                        }
                    }
                }
            },
            0
        )
        return Inspected(className, source, annotations, methodAnnotations)
    }

    private fun assertValid(bytes: ByteArray) {
        val errors = StringWriter()
        CheckClassAdapter.verify(ClassReader(bytes), false, PrintWriter(errors))
        assertEquals(errors.toString(), "", errors.toString())
    }

    private fun utf(bytes: ByteArray): String = String(bytes, Charsets.ISO_8859_1)

    private data class Inspected(
        val className: String,
        val source: String?,
        val annotations: List<String>,
        val methodAnnotations: List<String>
    )
}
