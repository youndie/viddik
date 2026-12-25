package io.github.youndie.viddik.gradle

import org.gradle.api.GradleException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** What `viddik { timeZone = ... }` puts on the screenshot tasks' forked JVMs. */
class ViddikTimeZoneTest {
    @Test
    fun `an id travels as it is written`() {
        listOf("UTC", "GMT", "Europe/Berlin", "GMT+03:00").forEach { id ->
            assertEquals(mapOf("user.timezone" to id), timeZoneSystemProperties(id))
        }
    }

    @Test
    fun `an id the JVM would quietly read as GMT fails the build`() {
        listOf("Europe/Berlni", "+03:00", "utc", "").forEach { id ->
            assertFailsWith<GradleException>(id) { timeZoneSystemProperties(id) }
        }
    }
}
