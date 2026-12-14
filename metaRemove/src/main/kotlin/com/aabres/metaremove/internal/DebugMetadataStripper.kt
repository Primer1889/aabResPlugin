package com.aabres.metaremove.internal

import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.AnnotationNode
import org.objectweb.asm.tree.ClassNode

/**
 * 从命中包名前缀的类上删掉 [DESCRIPTOR]。
 *
 * 类自己的二进制名，或注解参数 `c` 里的原始类名，任一命中即可。
 * 混淆过的依赖里，类名已经变了，原始包名还在 `c` 上。
 */
internal object DebugMetadataStripper {

    const val DESCRIPTOR = "Lkotlin/coroutines/jvm/internal/DebugMetadata;"

    fun strip(bytes: ByteArray, prefixes: Collection<String>): StripResult? {
        if (prefixes.none { it.trim().trimEnd('.').isNotEmpty() }) return null
        val reader = ClassReader(bytes)
        val metadata = readMetadata(reader)
        if (!metadata.present) return null
        val selected = PackagePrefixMatcher.matches(reader.className, prefixes) ||
            metadata.classNames.any { PackagePrefixMatcher.matches(it, prefixes) }
        if (!selected) return null
        return StripResult(
            RemovedClass(reader.className.replace('/', '.'), metadata.classNames.firstOrNull()),
            rewrite(bytes)
        )
    }

    private fun readMetadata(reader: ClassReader): MetadataInfo {
        val info = MetadataInfo()
        reader.accept(
            object : ClassVisitor(Opcodes.ASM9) {
                override fun visitAnnotation(descriptor: String, visible: Boolean): AnnotationVisitor? {
                    return readAnnotation(descriptor, info)
                }

                override fun visitField(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    value: Any?
                ): FieldVisitor {
                    return object : FieldVisitor(Opcodes.ASM9) {
                        override fun visitAnnotation(descriptor: String, visible: Boolean): AnnotationVisitor? {
                            return readAnnotation(descriptor, info)
                        }
                    }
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
                            return readAnnotation(descriptor, info)
                        }
                    }
                }
            },
            ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES
        )
        return info
    }

    private fun readAnnotation(descriptor: String, info: MetadataInfo): AnnotationVisitor? {
        if (descriptor != DESCRIPTOR) return null
        info.present = true
        return object : AnnotationVisitor(Opcodes.ASM9) {
            override fun visit(name: String?, value: Any?) {
                if (name == "c" && value is String && value.isNotEmpty()) {
                    info.classNames += value
                }
            }
        }
    }

    private fun rewrite(bytes: ByteArray): ByteArray {
        val node = ClassNode()
        ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES)
        node.visibleAnnotations = drop(node.visibleAnnotations)
        node.invisibleAnnotations = drop(node.invisibleAnnotations)
        for (method in node.methods) {
            method.visibleAnnotations = drop(method.visibleAnnotations)
            method.invisibleAnnotations = drop(method.invisibleAnnotations)
        }
        for (field in node.fields) {
            field.visibleAnnotations = drop(field.visibleAnnotations)
            field.invisibleAnnotations = drop(field.invisibleAnnotations)
        }
        val writer = ClassWriter(0)
        node.accept(writer)
        return writer.toByteArray()
    }

    private fun drop(annotations: List<AnnotationNode>?): MutableList<AnnotationNode>? {
        if (annotations.isNullOrEmpty()) return null
        val kept = annotations.filterNot { it.desc == DESCRIPTOR }
        return kept.takeIf { it.isNotEmpty() }?.toMutableList()
    }

    private class MetadataInfo(
        var present: Boolean = false,
        val classNames: MutableList<String> = mutableListOf()
    )
}

internal class StripResult(
    val removed: RemovedClass,
    val bytes: ByteArray
)
