package io.github.youndie.viddik.core.loop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import javax.tools.ToolProvider

class GenerationTest {
    @TempDir
    lateinit var root: File

    @Test
    fun `each generation has the classes and the resources that are on disk`() {
        val classes = File(root, "classes")
        compile("one", classes)
        File(classes, "text.txt").writeText("one")
        assertEquals("one" to "one", read(classes))

        compile("two", classes)
        File(classes, "text.txt").writeText("two")
        assertEquals("two" to "two", read(classes))
    }

    /** A sibling module: the same path, rewritten by each build, and the JVM caches jars by path. */
    @Test
    fun `a jar rewritten under its name is read anew`() {
        Generation.disableJarCaching()
        val jar = File(root, "lib.jar")
        jar(jar, "one")
        assertEquals("one" to "one", read(jar))

        assertTrue(jar.delete(), "a generation that is over holds no file open")
        jar(jar, "two")
        assertEquals("two" to "two", read(jar))
    }

    @Test
    fun `the module's own copy wins and everything else is the parent's`() {
        val classes = File(root, "classes")
        compile("mine", classes)
        Generation(listOf(classes), parentWith("theirs")).use { generation ->
            assertEquals("mine", value(generation))
            assertTrue(generation.owns("Probe"))
            assertSame(LoopFiles::class.java, generation.loadClass(LoopFiles::class.java.name))
            assertFalse(generation.owns(LoopFiles::class.java.name))
        }
    }

    @Test
    fun `it is the context class loader for as long as it is used`() {
        val before = Thread.currentThread().contextClassLoader
        Generation(emptyList(), javaClass.classLoader).use {
            assertSame(it, Thread.currentThread().contextClassLoader)
        }
        assertSame(before, Thread.currentThread().contextClassLoader)
    }

    /** A parent with a `Probe` of its own. */
    private fun parentWith(value: String): ClassLoader {
        val classes = File(root, "parent")
        compile(value, classes)
        return Generation(listOf(classes), javaClass.classLoader)
    }

    private fun read(entry: File): Pair<String, String> =
        Generation(listOf(entry), javaClass.classLoader).use { generation ->
            value(generation) to generation.getResource("text.txt")!!.readText()
        }

    private fun value(loader: ClassLoader) = loader.loadClass("Probe").getField("VALUE").get(null) as String

    /** Not a constant for the compiler, so that it is read from the class and not from this one. */
    private fun compile(
        value: String,
        into: File,
    ) {
        into.mkdirs()
        val source = File(root, "Probe.java")
        source.writeText("public class Probe { public static final String VALUE = new String(\"$value\"); }")
        val code = ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", into.path, source.path)
        assertEquals(0, code)
    }

    private fun jar(
        jar: File,
        value: String,
    ) {
        val classes = File(root, "jar-$value")
        compile(value, classes)
        File(classes, "text.txt").writeText(value)
        JarOutputStream(jar.outputStream()).use { out ->
            listOf("Probe.class", "text.txt").forEach { name ->
                out.putNextEntry(JarEntry(name))
                out.write(File(classes, name).readBytes())
                out.closeEntry()
            }
        }
    }
}
