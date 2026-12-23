package io.github.youndie.viddik.core.loop

import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.Toolkit

/**
 * Has AWT's event thread work with [loader] as its context class loader, between [install] and [remove].
 *
 * A capture composes and lays out on that thread, whichever one asks for it, and Compose opens a
 * `Font(resource = …)` through the context class loader of the thread it is on. AWT gives the thread the
 * loader of whoever touched the event queue first: in the loop that was the first render, whose
 * [Generation] is closed by the second, and a font that is not found is drawn in the system's face
 * without a word.
 *
 * Around every event rather than once on the thread: AWT ends an idle event thread and starts another,
 * which begins with the loader of the first again.
 */
internal class GenerationEvents(
    private val loader: ClassLoader,
) : EventQueue() {
    fun install() = Toolkit.getDefaultToolkit().systemEventQueue.push(this)

    fun remove() = pop()

    override fun dispatchEvent(event: AWTEvent) {
        val thread = Thread.currentThread()
        val before = thread.contextClassLoader
        thread.contextClassLoader = loader
        try {
            super.dispatchEvent(event)
        } finally {
            thread.contextClassLoader = before
        }
    }
}
