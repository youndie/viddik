package io.github.youndie.viddik.core.loop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What a failed build printed, turned into the lines worth reading. */
class GradleFailureTest {
    @Test
    fun `the compiler's lines are the answer when there are any`() {
        val failure =
            GradleLoopBuild.failureIn(
                """
                w: file:///home/me/A.kt:1:1 something else
                e: file:///home/me/A.kt:3:5 Unresolved reference 'x'.
                e: file:///home/me/A.kt:3:5 Unresolved reference 'x'.
                e: file:///C:/me/B.kt:7:1 Expecting '}'.

                FAILURE: Build failed with an exception.
                * What went wrong:
                Execution failed for task ':app:compileKotlinDesktop'.
                """.trimIndent(),
            )

        assertTrue(failure.compile)
        assertEquals(
            listOf("e: /home/me/A.kt:3:5 Unresolved reference 'x'.", "e: C:/me/B.kt:7:1 Expecting '}'."),
            failure.messages,
        )
    }

    @Test
    fun `without them it is what Gradle says went wrong, less the advice`() {
        val failure =
            GradleLoopBuild.failureIn(
                """
                FAILURE: Build failed with an exception.

                * What went wrong:
                Could not resolve all files for configuration ':app:desktopTestRuntimeClasspath'.

                > Could not find com.example:nothing:1.0.

                * Try:
                > Run with --info option to get more log output.
                """.trimIndent(),
            )

        assertFalse(failure.compile)
        assertEquals(
            listOf(
                "Could not resolve all files for configuration ':app:desktopTestRuntimeClasspath'.",
                "> Could not find com.example:nothing:1.0.",
            ),
            failure.messages,
        )
    }

    @Test
    fun `anything else is passed on as it is`() {
        assertEquals(listOf("the daemon said no"), GradleLoopBuild.failureIn("\nthe daemon said no\n").messages)
    }
}
