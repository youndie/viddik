package io.github.youndie.viddik.gradle

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ViddikLoopScriptsTest {
    @Test
    fun `an argument survives the launcher's own quoting`() {
        assertEquals("\"-Dname=a b#c\"", ViddikLoopPrepareTask.quotedArgument("-Dname=a b#c"))
        assertEquals(
            "\"C:\\\\Program Files\\\\x.jar\"",
            ViddikLoopPrepareTask.quotedArgument("C:\\Program Files\\x.jar"),
        )
        assertEquals("\"say \\\"hi\\\"\"", ViddikLoopPrepareTask.quotedArgument("say \"hi\""))
    }

    /** A directory in either would make a copied checkout ask the original's process. */
    @Test
    fun `the scripts find their files beside themselves`() {
        val unix = ViddikLoopPrepareTask.unixScript("/opt/it's/java")
        assertContains(unix, "'/opt/it'\\''s/java' \"@\$dir/client.args\" \"\$dir\" \"\$@\"")
        assertFalse("\r" in unix)

        val windows = ViddikLoopPrepareTask.windowsScript("C:\\Java\\bin\\java")
        assertContains(windows, "\"C:\\Java\\bin\\java\" \"@%~dp0client.args\" \"%~dp0.\" %*\r\n")
    }
}
