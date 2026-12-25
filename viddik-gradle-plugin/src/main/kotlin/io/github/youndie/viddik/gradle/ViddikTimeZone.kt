package io.github.youndie.viddik.gradle

import org.gradle.api.GradleException
import java.util.TimeZone

/**
 * The system property that makes [id] the default time zone of a forked test JVM.
 *
 * Checked here because nothing later would: `TimeZone.getTimeZone` answers GMT for an id it does not
 * know, so a misspelt zone would draw every golden in GMT and say nothing. That includes ids
 * `java.time.ZoneId` accepts and `user.timezone` does not, such as `+03:00`.
 */
internal fun timeZoneSystemProperties(id: String): Map<String, String> {
    if (id != "GMT" && TimeZone.getTimeZone(id).id == "GMT") {
        throw GradleException(
            "viddik { timeZone = \"$id\" } is not a time zone id such as \"UTC\", \"Europe/Berlin\" or " +
                "\"GMT+03:00\". Leave it unset for the host's time zone.",
        )
    }
    return mapOf("user.timezone" to id)
}
