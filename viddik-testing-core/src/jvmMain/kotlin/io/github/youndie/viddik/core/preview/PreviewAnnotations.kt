package io.github.youndie.viddik.core.preview

import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type

/** An annotation as a class file has it: only the arguments somebody wrote, defaults left out. */
internal class ReadAnnotation(
    val descriptor: String,
) {
    val arguments = HashMap<String, Any?>()
}

/** One method of a class file with the annotations on it and on its parameters. */
internal class ReadMethod(
    val name: String,
    val descriptor: String,
) {
    val annotations = mutableListOf<ReadAnnotation>()

    /** Those of every parameter together: a preview has one parameter at most that carries any viddik reads. */
    val parameterAnnotations = mutableListOf<ReadAnnotation>()
}

/**
 * Reads annotations out of class files.
 *
 * Out of the files and not through reflection because `@Preview` has binary retention: the compiler
 * writes it down and the JVM does not hand it out.
 */
internal object PreviewAnnotations {
    /** The methods of [bytes] that take a `Composer`, which every composable function is compiled to. */
    fun composablesOf(bytes: ByteArray): Pair<String, List<ReadMethod>> {
        val reader = ClassReader(bytes)
        val methods = mutableListOf<ReadMethod>()
        reader.accept(
            object : ClassVisitor(API) {
                override fun visitMethod(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<out String>?,
                ): MethodVisitor? {
                    if (access and Opcodes.ACC_SYNTHETIC != 0 || COMPOSER !in descriptor) return null
                    val method = ReadMethod(name, descriptor).also(methods::add)
                    return object : MethodVisitor(API) {
                        override fun visitAnnotation(
                            descriptor: String,
                            visible: Boolean,
                        ) = ReadAnnotation(descriptor).also(method.annotations::add).let(::Arguments)

                        override fun visitParameterAnnotation(
                            parameter: Int,
                            descriptor: String,
                            visible: Boolean,
                        ) = ReadAnnotation(descriptor).also(method.parameterAnnotations::add).let(::Arguments)
                    }
                }
            },
            SKIPPED,
        )
        return reader.className.replace('/', '.') to methods
    }

    /** The annotations on the class [bytes] is, which is where a multipreview keeps its previews. */
    fun ofClass(bytes: ByteArray): List<ReadAnnotation> {
        val found = mutableListOf<ReadAnnotation>()
        ClassReader(bytes).accept(
            object : ClassVisitor(API) {
                override fun visitAnnotation(
                    descriptor: String,
                    visible: Boolean,
                ) = ReadAnnotation(descriptor).also(found::add).let(::Arguments)
            },
            SKIPPED,
        )
        return found
    }

    /** Enums are left out: no argument viddik reads is one. */
    private class Arguments(
        private val into: ReadAnnotation,
    ) : AnnotationVisitor(API) {
        override fun visit(
            name: String,
            value: Any,
        ) {
            into.arguments[name] = value
        }

        override fun visitArray(name: String): AnnotationVisitor {
            val nested = mutableListOf<ReadAnnotation>()
            into.arguments[name] = nested
            return object : AnnotationVisitor(API) {
                override fun visitAnnotation(
                    name: String?,
                    descriptor: String,
                ) = ReadAnnotation(descriptor).also(nested::add).let(::Arguments)
            }
        }
    }

    fun classNameOf(descriptor: String): String = Type.getType(descriptor).className

    private const val API = Opcodes.ASM9
    private const val COMPOSER = "Landroidx/compose/runtime/Composer;"
    private const val SKIPPED = ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES
}
