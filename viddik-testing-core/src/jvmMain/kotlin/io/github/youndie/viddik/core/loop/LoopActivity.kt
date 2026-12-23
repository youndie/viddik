package io.github.youndie.viddik.core.loop

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Whether anybody still wants the process: what is being done now, and when something last was. */
internal class LoopActivity {
    private val running = AtomicInteger()
    private val last = AtomicLong(System.nanoTime())

    val none: Boolean get() = running.get() == 0

    fun touch() = last.set(System.nanoTime())

    /** A long build is not idleness. */
    fun idleLongerThan(nanos: Long): Boolean = none && System.nanoTime() - last.get() > nanos

    /** However [work] ends: one left counted would keep the process from ever ending by itself. */
    fun <T> during(work: () -> T): T {
        running.incrementAndGet()
        try {
            return work()
        } finally {
            touch()
            running.decrementAndGet()
        }
    }
}
