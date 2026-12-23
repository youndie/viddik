package io.github.youndie.viddik.core.loop

import java.io.File
import java.net.URL
import java.net.URLClassLoader
import java.net.URLConnection
import java.util.Collections
import java.util.Enumeration

/**
 * The module's classes and resources as one build left them, for one render.
 *
 * A new one per render is what makes an edit of any kind visible without a hot-swapping JVM: a changed
 * signature, a new class, a private top-level value initialised when the class loaded. Everything that
 * does not change between edits — Compose, Skiko, viddik — stays in [parent], loaded and compiled by
 * the JIT, and that is where the speed comes from.
 *
 * Child-first, so that a class in both comes from here. [hot] is the module's own output, the other
 * modules of the build, and every library that stands on Compose resources: that library keeps what it
 * has read in statics and reads through the loader of its own class, so left in [parent] it would find
 * no resource of the module at all, or yesterday's.
 */
internal class Generation(
    hot: List<File>,
    parent: ClassLoader,
) : URLClassLoader(hot.map { it.toURI().toURL() }.toTypedArray(), parent) {
    override fun loadClass(
        name: String,
        resolve: Boolean,
    ): Class<*> =
        synchronized(getClassLoadingLock(name)) {
            val loaded =
                findLoadedClass(name)
                    ?: try {
                        findClass(name)
                    } catch (notHere: ClassNotFoundException) {
                        parent.loadClass(name)
                    }
            if (resolve) resolveClass(loaded)
            loaded
        }

    override fun getResource(name: String): URL? = findResource(name) ?: parent.getResource(name)

    override fun getResources(name: String): Enumeration<URL> =
        Collections.enumeration(
            findResources(name).toList() + parent.getResources(name).toList(),
        )

    /** Whether [className] was loaded from here, that is, belongs to the module and not to a library. */
    fun owns(className: String): Boolean =
        synchronized(getClassLoadingLock(className)) { findLoadedClass(className) != null }

    /**
     * Runs [block] with this as the context class loader, of this thread and of AWT's event thread, and
     * closes the files afterwards.
     */
    inline fun <T> use(block: (Generation) -> T): T {
        val thread = Thread.currentThread()
        val before = thread.contextClassLoader
        // Before this thread's loader is changed: the first to touch AWT leaves its own there for good.
        val events = GenerationEvents(this).apply { install() }
        thread.contextClassLoader = this
        try {
            return block(this)
        } finally {
            thread.contextClassLoader = before
            events.remove()
            close()
        }
    }

    internal companion object {
        /**
         * Jars read through a URL are cached by path for the life of the JVM. The jar of a sibling
         * module is rewritten under the same path by every edit in it: the cache would serve the old
         * one, and on Windows would also hold it open so that Gradle could not write the new one.
         */
        fun disableJarCaching() {
            URLConnection.setDefaultUseCaches("jar", false)
        }
    }
}
