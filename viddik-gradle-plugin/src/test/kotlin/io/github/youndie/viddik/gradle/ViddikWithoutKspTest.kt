package io.github.youndie.viddik.gradle

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A module without KSP may be in a build that has none, so what runs there must not name its types.
 * They are all in [ViddikKspWiring], which is called once KSP is applied. `loopTest` has such a build.
 */
class ViddikWithoutKspTest {
    @Test
    fun `the plugin class and its lambdas name no KSP type`() = assertEquals(emptyList(), withKsp("ViddikPlugin"))

    /** Or the test above would be passing over nothing. */
    @Test
    fun `the class that wires KSP does`() = assertTrue(withKsp("ViddikKspWiring").isNotEmpty())

    private fun withKsp(className: String): List<String> {
        val compiled = File(javaClass.getResource("$className.class")!!.toURI())
        return compiled.parentFile
            .listFiles { file -> file.name == compiled.name || file.name.startsWith("$className$") }!!
            .filter { "com/google/devtools/ksp" in it.readBytes().decodeToString() }
            .map { it.name }
    }
}
