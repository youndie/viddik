@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)
// `LocalSystemTheme` is what `isSystemInDarkTheme()` reads, and Compose 1.13 deprecates it as public by
// mistake without anything else to set. The day it goes, this file stops compiling, which is the place
// to find out: without it every dark preview would quietly be drawn light.
@file:Suppress("DEPRECATION")

package io.github.youndie.viddik.core.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.reflect.ComposableMethod
import androidx.compose.runtime.reflect.asComposableMethod
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import io.github.youndie.viddik.LocalViddikDarkTheme
import io.github.youndie.viddik.annotations.AUTO_HEIGHT
import io.github.youndie.viddik.annotations.ViddikComponent
import io.github.youndie.viddik.core.TallerThanAutoHeight
import org.objectweb.asm.Type
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier as JavaModifier

/**
 * What a preview may take for granted because Android Studio gives it: the inspection mode that
 * components ask before they reach for the network, and a system theme that is the `uiMode` it named.
 */
@Composable
internal fun PreviewContent(
    preview: Preview,
    wrapper: PreviewWrapper?,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalInspectionMode provides true,
        LocalSystemTheme provides if (preview.dark) SystemTheme.Dark else SystemTheme.Light,
        LocalViddikDarkTheme provides preview.dark,
    ) {
        val height =
            if (preview.height == AUTO_HEIGHT) Modifier.heightIn(max = Preview.SCREEN_HEIGHT.dp) else Modifier
        val background = preview.background?.let { Modifier.background(Color(it)) } ?: Modifier
        Box(height.then(background)) {
            if (wrapper == null) content() else wrapper.Wrap(content)
        }
    }
}

/**
 * [draw] of a preview, which is as high as its content. A dialog in one is not held by that: it is a window
 * of its own, and gets a screen to be in. A fixture is told instead to name its height.
 */
internal fun <T> drawingPreview(
    preview: ViddikComponent,
    draw: (ViddikComponent) -> T,
): T =
    try {
        draw(preview)
    } catch (_: TallerThanAutoHeight) {
        draw(preview.copy(height = Preview.SCREEN_HEIGHT))
    }

/** A composable function known by its place in a class file, private ones included. */
internal class PreviewFunction(
    private val loader: ClassLoader,
    private val owner: String,
    private val name: String,
    private val descriptor: String,
) {
    /** Not before it is drawn: a list of names has no business initialising the module's classes. */
    private val method by lazy {
        Class
            .forName(owner, true, loader)
            .declaredMethods
            .first { it.name == name && Type.getMethodDescriptor(it) == descriptor }
            .composable()
    }

    @Composable
    fun Invoke(arguments: List<Any?>) {
        call(method, currentComposer, { instanceOf(loader, owner) }, arguments)
    }
}

/** An `androidx.compose.ui.tooling.preview.PreviewWrapperProvider` of the module. */
internal class PreviewWrapper(
    private val loader: ClassLoader,
    private val name: String,
) {
    @Composable
    fun Wrap(content: @Composable () -> Unit) {
        val provider = instanceOf(loader, name)
        val method = provider.javaClass.methods.first { it.name == "Wrap" && !it.isBridge }
        call(method.composable(), currentComposer, { provider }, listOf(content))
    }
}

private fun Method.composable(): ComposableMethod {
    isAccessible = true
    return asComposableMethod() ?: error("$this is not a composable function")
}

private fun call(
    method: ComposableMethod,
    composer: Composer,
    receiver: () -> Any,
    arguments: List<Any?>,
) {
    val static = JavaModifier.isStatic(method.asMethod().modifiers)
    val passed = arguments.zip(method.parameterTypes) { value, type -> unboxed(value, type) }
    try {
        method.invoke(composer, if (static) null else receiver(), *passed.toTypedArray())
    } catch (failure: InvocationTargetException) {
        throw unwrapped(failure)
    }
}

/** A `Color` out of a provider is an object, and a function that takes a `Color` is compiled to take a `long`. */
private fun unboxed(
    value: Any?,
    type: Class<*>,
): Any? {
    if (value == null || type.kotlin.javaObjectType.isInstance(value)) return value
    val unbox = value.javaClass.declaredMethods.firstOrNull { it.name == "unbox-impl" } ?: return value
    return unbox.apply { isAccessible = true }.invoke(value)
}

internal fun unwrapped(failure: Exception): Throwable =
    if (failure is InvocationTargetException) failure.targetException else failure

/** The `object` it is, or a new one. */
internal fun instanceOf(
    loader: ClassLoader,
    className: String,
): Any {
    val type = Class.forName(className, true, loader)
    type.declaredFields
        .firstOrNull { it.name == "INSTANCE" && it.type == type }
        ?.let { return it.apply { isAccessible = true }.get(null) }
    return type.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
}

/** `PreviewParameterProvider.values`, of either of the two interfaces of that name. */
internal fun valuesOf(provider: Any): Sequence<*> =
    provider.javaClass
        .getMethod("getValues")
        .apply { isAccessible = true }
        .invoke(provider) as Sequence<*>
