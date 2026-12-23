package io.github.youndie.viddik.core.loop

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException

class LoopActivityTest {
    @Test
    fun `work is not idleness however long it takes`() {
        val activity = LoopActivity()
        activity.during {
            assertFalse(activity.none)
            assertFalse(activity.idleLongerThan(-1))
        }
        assertTrue(activity.none)
        assertTrue(activity.idleLongerThan(-1))
    }

    @Test
    fun `work that throws is over`() {
        val activity = LoopActivity()
        assertThrows<IOException> { activity.during { throw IOException("the caller hung up") } }
        assertTrue(activity.none, "it would never end by itself again")
    }
}
