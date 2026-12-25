package io.github.youndie.viddik.gradle

import kotlin.test.Test
import kotlin.test.assertEquals

class ViddikLoopArgumentsTest {
    @Test
    fun `the agents of the recording are left out and the rest is not`() {
        assertEquals(
            listOf("-Xmx2g", "-Duser.language=en", "-ea"),
            loopArguments(
                listOf(
                    "-Xmx2g",
                    "-javaagent:build/kover/agent.jar=file:args",
                    "-Duser.language=en",
                    "-agentlib:jdwp=server=y",
                    "-ea",
                ),
            ),
        )
    }
}
