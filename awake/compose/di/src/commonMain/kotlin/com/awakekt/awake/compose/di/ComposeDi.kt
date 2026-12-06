/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.compose.di

import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.CompositionLocal
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.RememberObserver
import com.awakekt.awake.compose.runtime.compositionLocalOf
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.core.di.Container
import com.awakekt.awake.core.di.Module
import com.awakekt.awake.core.di.ModuleBuilder
import com.awakekt.awake.core.di.container
import com.awakekt.awake.core.di.getOrNull
import com.awakekt.awake.core.di.resolve

/**
 * Ambient [Container] provided to the current Compose tree.
 */
val LocalContainer: CompositionLocal<Container?> = compositionLocalOf { null }

context(composer: Composer)
/**
 * Obtains the current [Container] provided via [LocalContainer], throwing [IllegalStateException]
 * if no container is currently ambient.
 *
 * @return The ambient [Container] instance.
 */
fun currentContainer(): Container =
    LocalContainer.current ?: error(
        "No Container provided in CompositionLocal. " +
            "Provide one using CompositionLocalProvider(LocalContainer provides container) or ProvideContainer(container).",
    )

context(composer: Composer)
/**
 * Resolves a dependency of type [T] from the ambient [LocalContainer].
 *
 * @param T The type of the dependency to resolve.
 * @param qualifier Optional identifier distinguishing bindings of type [T].
 * @return The resolved instance of [T].
 */
inline fun <reified T : Any> resolve(qualifier: String? = null): T =
    currentContainer().resolve(qualifier)

context(composer: Composer)
/**
 * Resolves a dependency of type [T] from the ambient [LocalContainer], or null if unbound or no container is provided.
 *
 * @param T The type of the dependency to resolve.
 * @param qualifier Optional identifier distinguishing bindings of type [T].
 * @return The resolved instance of [T], or null if unbound or no container is available.
 */
inline fun <reified T : Any> resolveOrNull(qualifier: String? = null): T? =
    LocalContainer.current?.getOrNull(qualifier)

context(composer: Composer)
/**
 * Resolves and remembers a dependency of type [T] from the ambient [LocalContainer].
 *
 * @param T The type of the dependency to resolve.
 * @param qualifier Optional identifier distinguishing bindings of type [T].
 * @return The resolved and remembered instance of [T].
 */
inline fun <reified T : Any> rememberResolve(qualifier: String? = null): T {
    val container = currentContainer()
    return remember(container, qualifier) { container.resolve(qualifier) }
}

context(composer: Composer)
/**
 * Resolves and remembers a dependency of type [T] from the ambient [LocalContainer], or null if unbound or no container is provided.
 *
 * @param T The type of the dependency to resolve.
 * @param qualifier Optional identifier distinguishing bindings of type [T].
 * @return The resolved and remembered instance of [T], or null if unbound or no container is available.
 */
inline fun <reified T : Any> rememberResolveOrNull(qualifier: String? = null): T? {
    val container = LocalContainer.current
    return remember(container, qualifier) { container?.getOrNull(qualifier) }
}

context(composer: Composer)
/**
 * Convenience wrapper providing [container] to [content].
 *
 * @param container The ambient [Container] instance to provide.
 * @param content Composable block executed within the provided container scope.
 */
fun ProvideContainer(
    container: Container,
    content: context(Composer) () -> Unit,
) {
    CompositionLocalProvider(LocalContainer, container, content)
}

@PublishedApi
internal class OwnedResource<T : AutoCloseable>(val value: T) : RememberObserver {
    override fun onForgotten() {
        value.close()
    }
}

context(composer: Composer)
/**
 * Creates and remembers a child [Container] inheriting from the ambient [LocalContainer] (or a
 * standalone root container when none is provided), closing it automatically when [key] or the
 * parent container changes or when this composition slot is forgotten.
 */
fun rememberContainer(
    key: Any? = Unit,
    configure: ModuleBuilder.() -> Unit,
): Container {
    val parent = LocalContainer.current
    return remember(parent, key) {
        val child = parent?.createChild(configure) ?: container(block = configure)
        OwnedResource(child)
    }.value
}

context(composer: Composer)
/**
 * Creates a child [Container] from [module] scoped to this composition subtree, provides it via
 * [LocalContainer] to [content], and closes it automatically when [key], [module], or the parent
 * container changes or when this subtree leaves composition.
 */
fun ProvideChildContainer(
    module: Module,
    key: Any? = Unit,
    content: context(Composer) () -> Unit,
) {
    val parent = LocalContainer.current
    val child = remember(parent, module, key) {
        val created = parent?.createChild(module) ?: container(module)
        OwnedResource(created)
    }.value
    ProvideContainer(child, content)
}

context(composer: Composer)
/**
 * Creates a child [Container] configured by [configure] scoped to this composition subtree,
 * provides it via [LocalContainer] to [content], and closes it automatically on [key] change or
 * subtree exit.
 */
fun ProvideChildContainer(
    key: Any? = Unit,
    configure: ModuleBuilder.() -> Unit,
    content: context(Composer) () -> Unit,
) {
    val child = rememberContainer(key, configure)
    ProvideContainer(child, content)
}

context(composer: Composer)
/**
 * Creates and remembers an [AutoCloseable] resource (such as a screen store or controller) using
 * the ambient [LocalContainer], automatically closing it when the ambient container changes or
 * when this slot leaves composition.
 */
inline fun <reified T : AutoCloseable> rememberScoped(
    factory: Container.() -> T,
): T = rememberScoped(Unit, factory)

context(composer: Composer)
/**
 * Creates and remembers an [AutoCloseable] resource (such as a screen store or controller) using
 * the ambient [LocalContainer], automatically closing it when [key] or the ambient container
 * changes or when this slot leaves composition.
 */
inline fun <reified T : AutoCloseable> rememberScoped(
    key: Any?,
    factory: Container.() -> T,
): T {
    val active = currentContainer()
    return remember(active, key) { OwnedResource(active.factory()) }.value
}
