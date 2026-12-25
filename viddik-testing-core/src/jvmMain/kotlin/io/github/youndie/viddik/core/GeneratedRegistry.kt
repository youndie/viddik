package io.github.youndie.viddik.core

import io.github.youndie.viddik.annotations.ViddikComponent

/**
 * The registry the processor generated in the module this runs against. Looked up by name because it is
 * the consumer's class, on the classpath of a running task and on no classpath viddik is compiled with.
 */
internal object GeneratedRegistry {
    const val CLASS_NAME: String = "io.github.youndie.viddik.generated.GeneratedViddikRegistry"

    /**
     * Its fixtures, or `null` when there is no registry because the module has no `@ViddikScreenshot`.
     * A `@PreviewParameter` provider runs here and is the module's code: what it throws comes out as the
     * `InvocationTargetException` reflection makes of it.
     */
    @Suppress("UNCHECKED_CAST")
    fun components(loader: ClassLoader): List<ViddikComponent>? {
        val registry =
            try {
                Class.forName(CLASS_NAME, true, loader)
            } catch (_: ClassNotFoundException) {
                return null
            }
        val instance = registry.getField("INSTANCE").get(null)
        return registry.getMethod("getComponents").invoke(instance) as List<ViddikComponent>
    }
}
