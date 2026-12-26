package io.github.youndie.viddik.core.preview

import io.github.youndie.viddik.annotations.AUTO_HEIGHT
import io.github.youndie.viddik.annotations.ViddikComponent
import io.github.youndie.viddik.annotations.ViddikPreviewLabel
import io.github.youndie.viddik.core.ViddikEngine
import org.objectweb.asm.Type
import java.io.File

/**
 * Finds the plain `@Preview` functions of a module in its compiled classes and makes each of them
 * something viddik can draw.
 *
 * Not in the sources with KSP, the way `@ViddikScreenshot` is found, for two reasons that both follow
 * from where previews are. They sit in the main source sets, and viddik's processor runs over the test
 * one, to which main is a library. And most of them are `private`, so no generated code could call them.
 * A class file has both the annotation and the function, whatever its visibility.
 *
 * What a class file does not have is `androidx.compose.desktop.ui.tooling.preview.Preview`, the old
 * desktop-only annotation: its retention is source, and it is gone once the file is compiled.
 */
internal class PreviewScanner(
    private val classes: List<File>,
    private val loader: ClassLoader,
) {
    /** What an annotation class carries, itself included; the same few are met on every preview. */
    private val expanded = HashMap<String, Found>()

    /** Every preview but those that are one of the module's [fixtures], none of them with a fixture's golden. */
    fun scan(fixtures: List<ViddikComponent> = emptyList()): List<ViddikComponent> =
        unambiguous(
            fixtures,
            classes
                .flatMap(::composablesIn)
                .flatMap { (owner, methods) -> methods.flatMap { previewsOf(owner, it) } },
        )

    private class Found(
        val previews: List<ReadAnnotation> = emptyList(),
        val wrappers: List<String> = emptyList(),
    ) {
        operator fun plus(other: Found) = Found(previews + other.previews, wrappers + other.wrappers)
    }

    /** With the package it came from, which is only said when two previews would share a name without it. */
    private class Entry(
        val packageName: String,
        val component: ViddikComponent,
    )

    private fun previewsOf(
        owner: String,
        method: ReadMethod,
    ): List<Entry> {
        // It is in the registry already, under the name and the size its author gave it.
        if (isFixture(method)) return emptyList()
        val found = method.annotations.fold(Found()) { all, next -> all + expand(next, depth = 0) }
        if (found.previews.isEmpty()) return emptyList()

        val function = PreviewFunction(loader, owner, method.name, method.descriptor)
        val provider =
            method.parameterAnnotations.firstOrNull { classNameOf(it) in PREVIEW_PARAMETERS }
        val functionName = method.name.substringBefore('$').substringBefore('-')
        return found.previews.flatMapIndexed { index, annotation ->
            val preview = Preview(annotation)
            val name =
                when {
                    preview.name.isNotBlank() -> "$functionName - ${preview.name}"
                    found.previews.size > 1 -> "$functionName - #$index"
                    else -> functionName
                }
            val group = preview.group.ifBlank { owner.substringAfterLast('.').removeSuffix("Kt") }
            arguments(provider).map { argument ->
                Entry(
                    owner.substringBeforeLast('.', ""),
                    ViddikComponent(
                        name = name + argument.suffix,
                        group = group,
                        width = preview.width,
                        height = preview.height,
                        fontScale = preview.fontScale,
                        content = {
                            PreviewContent(preview, found.wrappers.firstOrNull()?.let { PreviewWrapper(loader, it) }) {
                                function.Invoke(argument.values())
                            }
                        },
                    ),
                )
            }
        }
    }

    private fun expand(
        annotation: ReadAnnotation,
        depth: Int,
    ): Found {
        val name = classNameOf(annotation)
        return when {
            name in PREVIEWS -> {
                Found(previews = listOf(annotation))
            }

            name.removeSuffix(CONTAINER) in PREVIEWS -> {
                @Suppress("UNCHECKED_CAST")
                Found(previews = annotation.arguments["value"] as? List<ReadAnnotation> ?: emptyList())
            }

            name == PREVIEW_WRAPPER -> {
                Found(wrappers = listOfNotNull((annotation.arguments["wrapper"] as? Type)?.className))
            }

            // An annotation cycle is something the compiler permits.
            depth > MAX_MULTIPREVIEW_DEPTH || PLATFORM.any(name::startsWith) -> {
                Found()
            }

            else -> {
                expanded.getOrPut(name) {
                    val bytes = loader.getResourceAsStream("${name.replace('.', '/')}.class")?.use { it.readBytes() }
                    bytes
                        ?.let(PreviewAnnotations::ofClass)
                        .orEmpty()
                        .fold(Found()) { all, next -> all + expand(next, depth + 1) }
                }
            }
        }
    }

    /** The one value a preview is called with, if any, and what it adds to the name. */
    private class Argument(
        val suffix: String,
        val values: () -> List<Any?>,
    )

    /**
     * A provider is the module's own code and runs here, for a list of names as well. One that throws
     * costs its own preview and no other: the failure is kept, and thrown to whoever wants the picture.
     */
    private fun arguments(provider: ReadAnnotation?): List<Argument> {
        if (provider == null) return listOf(Argument("") { emptyList() })
        return try {
            val limit = provider.arguments["limit"] as? Int ?: Int.MAX_VALUE
            valuesOf(instanceOf(loader, (provider.arguments["provider"] as Type).className))
                .take(limit)
                .mapIndexed { index, value ->
                    val label =
                        ((value as? ViddikPreviewLabel)?.previewLabel ?: lasting(value.toString())).take(MAX_LABEL)
                    Argument(" - $label #$index") { listOf(value) }
                }.toList()
        } catch (failure: Exception) {
            listOf(Argument("") { throw unwrapped(failure) })
        }
    }

    /**
     * [text] without what is another in every process. The name is the golden's file name: with a hash in
     * it, no run would find the golden the one before it recorded.
     */
    private fun lasting(text: String) = text.replace(IDENTITY, "")

    /**
     * Two files called `Screen.kt` are nothing unusual, and neither is a `Preview` function in each. Told
     * apart by the golden's file name rather than by the name: `Day` and `Night` in Cyrillic are two names
     * and one file, since everything but Latin letters is an underscore there, and so are `Card` and
     * `card` on a disk that ignores case.
     */
    private fun unambiguous(
        fixtures: List<ViddikComponent>,
        entries: List<Entry>,
    ): List<ViddikComponent> {
        val counts = entries.groupingBy { goldenOf(it.component) }.eachCount()
        val used = fixtures.mapTo(HashSet(), ::goldenOf)
        val shared = used + counts.filterValues { it > 1 }.keys
        used += counts.keys
        return entries.map { entry ->
            val component = entry.component
            if (goldenOf(component) !in shared) return@map component
            val qualified = component.copy(group = "${entry.packageName}.${component.group}".trimStart('.'))
            generateSequence(0, Int::inc)
                .map { if (it == 0) qualified else qualified.copy(name = "${qualified.name} ($it)") }
                .first { used.add(goldenOf(it)) }
        }
    }

    private fun goldenOf(component: ViddikComponent) = ViddikEngine.fileNameFor(component).lowercase()

    internal companion object {
        /**
         * The `@ViddikScreenshot` functions compiled into [classes], for a module that has no registry.
         * They are found by KSP and by nothing else, so whoever draws without one has to say that they are
         * not drawn: a run that leaves them out in silence is green about something it never looked at.
         */
        fun fixturesIn(classes: List<File>): List<String> =
            classes
                .flatMap(::composablesIn)
                .flatMap { (owner, methods) -> methods.filter(::isFixture).map { "$owner.${it.name}" } }

        /** What to say of [fixtures], as [fixturesIn] found them. */
        fun withoutRegistry(fixtures: List<String>): String {
            val named = fixtures.take(MAX_NAMED).joinToString()
            val rest = if (fixtures.size > MAX_NAMED) " and ${fixtures.size - MAX_NAMED} more" else ""
            return "This module has @ViddikScreenshot on $named$rest, and no registry was generated with it, " +
                "so it would not be drawn. KSP is what finds it: apply `id(\"com.google.devtools.ksp\")` in the " +
                "module, at a version that supports your Kotlin version. If it is applied, the function is in the " +
                "main sources: move it to the test ones or set `viddik { showroomTargets = true }`."
        }

        private fun composablesIn(root: File): List<Pair<String, List<ReadMethod>>> =
            root
                .walkTopDown()
                .filter { it.extension == "class" }
                .sortedBy { it.path }
                .map { PreviewAnnotations.composablesOf(it.readBytes()) }
                .toList()

        private fun isFixture(method: ReadMethod) = method.annotations.any { classNameOf(it) == FIXTURE }

        private fun classNameOf(annotation: ReadAnnotation) = PreviewAnnotations.classNameOf(annotation.descriptor)

        private const val MAX_NAMED = 5
        private const val FIXTURE = "io.github.youndie.viddik.annotations.ViddikScreenshot"
        private const val CONTAINER = "\$Container"
        private const val PREVIEW_WRAPPER = "androidx.compose.ui.tooling.preview.PreviewWrapper"
        private const val MAX_MULTIPREVIEW_DEPTH = 8
        private const val MAX_LABEL = 60

        /** `Foo@1b2c3d4e`, and the class name of a lambda, which has an address in it as well. */
        private val IDENTITY = Regex("""([$][$]Lambda[^@\s]*)?@[0-9a-f]{5,8}\b""")

        /** The second one is what Compose Multiplatform had before the first became common, in 1.10. */
        private val PREVIEWS =
            setOf(
                "androidx.compose.ui.tooling.preview.Preview",
                "org.jetbrains.compose.ui.tooling.preview.Preview",
            )
        private val PREVIEW_PARAMETERS =
            setOf(
                "androidx.compose.ui.tooling.preview.PreviewParameter",
                "org.jetbrains.compose.ui.tooling.preview.PreviewParameter",
            )

        /** Annotations with nothing in them for this, on every function there is. */
        private val PLATFORM = listOf("kotlin.", "java.", "androidx.compose.runtime.", "org.jetbrains.annotations.")
    }
}

/** The arguments of one `@Preview` that a capture can do something about. */
internal class Preview(
    annotation: ReadAnnotation,
) {
    private val arguments = annotation.arguments

    val name: String = arguments["name"] as? String ?: ""
    val group: String = arguments["group"] as? String ?: ""
    val fontScale: Float = arguments["fontScale"] as? Float ?: 1f
    val dark: Boolean = ((arguments["uiMode"] as? Int ?: 0) and UI_MODE_NIGHT_MASK) == UI_MODE_NIGHT_YES

    private val device =
        (arguments["device"] as? String)
            ?.takeIf { it.startsWith(SPEC_PREFIX) }
            ?.removePrefix(SPEC_PREFIX)
            ?.split(',')
            ?.associate { it.substringBefore('=').trim() to it.substringAfter('=', "").trim().removeSuffix("dp") }
            .orEmpty()

    /** `showSystemUi` asks for a whole screen; there is no system to show, but there is its size. */
    private val screen = arguments["showSystemUi"] == true

    val width: Int = size("widthDp", "width") ?: SCREEN_WIDTH
    val height: Int = size("heightDp", "height") ?: if (screen) SCREEN_HEIGHT else AUTO_HEIGHT

    /** ARGB, or `null` for none. White is what Android Studio shows when no colour is given. */
    val background: Long? =
        if (arguments["showBackground"] == true) {
            (arguments["backgroundColor"] as? Long)?.takeIf { it != 0L } ?: WHITE
        } else {
            null
        }

    private fun size(
        argument: String,
        ofDevice: String,
    ): Int? = (arguments[argument] as? Int)?.takeIf { it > 0 } ?: device[ofDevice]?.toIntOrNull()?.takeIf { it > 0 }

    internal companion object {
        const val SCREEN_WIDTH = 400

        /**
         * How tall a preview without a height may get. What fills whatever it is given — a screen, a
         * list — has no height of its own, and the canvas it would fill otherwise is 4000 pixels.
         */
        const val SCREEN_HEIGHT = 800
        private const val WHITE = 0xFFFFFFFF
        private const val SPEC_PREFIX = "spec:"

        // android.content.res.Configuration, the same two the processor mirrors.
        private const val UI_MODE_NIGHT_MASK = 0x30
        private const val UI_MODE_NIGHT_YES = 0x20
    }
}
