package io.github.youndie.viddik.core.loop

import androidx.compose.runtime.Composable
import io.github.youndie.viddik.core.captureComposable
import io.github.youndie.viddik.core.writePng
import io.github.youndie.viddik.demo.BLOCKS_FONT
import io.github.youndie.viddik.demo.ResourceFontPreview
import io.github.youndie.viddik.demo.ResourceFontText
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.TimeUnit

private const val FIXTURE = "Demo - Resource font"
private const val OTHER_FONT = "fonts/Roboto-Variable.ttf"
private const val PROCESS_TIMEOUT_MINUTES = 2L

/**
 * A font of the module, opened by its resource name, against what a record draws with it.
 *
 * The loop is a process of its own here, because the defect was in what a process keeps: AWT gives its
 * event thread the class loader of whoever touched the event queue first, which in a loop is the first
 * render, and in a test JVM the runner — whose loader has every resource, and hides it.
 */
class LoopResourceFontTest {
    @TempDir
    lateinit var dir: File

    @Test
    fun `every render draws a resource font as a record does and the one after its file was replaced too`() {
        val hot = File(dir, "hot")
        val classpath =
            System.getProperty("java.class.path").split(File.pathSeparator).partition { File(it, BLOCKS_FONT).isFile }
        assertEquals(1, classpath.first.size, "the test resources are to be the loop's to load: ${classpath.first}")
        File(classpath.first.single()).copyRecursively(hot)
        val other = File(dir, "other.ttf")
        other.writeBytes(javaClass.classLoader.getResourceAsStream(OTHER_FONT)!!.use { it.readBytes() })

        val output = File(dir, "output.txt")
        val process =
            ProcessBuilder(
                File(System.getProperty("java.home"), "bin/java").path,
                "-Djava.awt.headless=true",
                "-cp",
                classpath.second.joinToString(File.pathSeparator),
                LoopResourceFontProcess::class.java.name,
                hot.path,
                other.path,
                dir.path,
            ).redirectErrorStream(true).redirectOutput(output).start()
        val ended = process.waitFor(PROCESS_TIMEOUT_MINUTES, TimeUnit.MINUTES)
        if (!ended) process.destroyForcibly()
        assertEquals(0, if (ended) process.exitValue() else -1, output.readText())

        val golden = recorded { ResourceFontPreview() }
        assertArrayEquals(golden, File(dir, "first.png").readBytes(), "the first picture")
        assertArrayEquals(golden, File(dir, "second.png").readBytes(), "the second picture")
        val replaced = recorded { ResourceFontText(OTHER_FONT) }
        assertArrayEquals(replaced, File(dir, "replaced.png").readBytes(), "the picture with another font in the file")
    }

    private fun recorded(content: @Composable () -> Unit): ByteArray {
        val file = File(dir, "recorded.png")
        writePng(captureComposable(width = 160, height = 48, content = content), file)
        return file.readBytes()
    }
}

/** What the loop's process does with its renderer, without Gradle: two questions, an edit, a third. */
internal object LoopResourceFontProcess {
    @JvmStatic
    fun main(args: Array<String>) {
        val (hot, other, dir) = args.map(::File)
        Generation.disableJarCaching()
        val renderer = LoopRenderer(listOf(hot), File(dir, "out"))

        fun draw(name: String) = renderer.draw(FIXTURE).png.copyTo(File(dir, name))
        draw("first.png")
        draw("second.png")
        other.copyTo(File(hot, BLOCKS_FONT), overwrite = true)
        draw("replaced.png")
    }
}
