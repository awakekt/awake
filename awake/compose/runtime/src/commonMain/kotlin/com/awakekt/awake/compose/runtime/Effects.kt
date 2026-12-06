/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.compose.runtime

/**
 * Disposal handle returned by [DisposableEffectScope.onDispose] and invoked automatically when
 * a [DisposableEffect]'s keys change or its composition slot is forgotten.
 */
fun interface DisposableEffectResult {
    /** Releases the resource or registration acquired by the effect. */
    fun dispose()
}

/**
 * Receiver scope for [DisposableEffect] blocks providing [onDispose].
 */
object DisposableEffectScope {
    /** Creates a [DisposableEffectResult] running [onDisposeEffect] when the effect leaves or restarts. */
    inline fun onDispose(crossinline onDisposeEffect: () -> Unit): DisposableEffectResult =
        DisposableEffectResult { onDisposeEffect() }
}

@PublishedApi
internal class DisposableEffectSlot : RememberObserver {
    private var initialized = false
    private var lastKey1: Any? = null
    private var lastKey2: Any? = null
    private var lastKey3: Any? = null
    private var active: DisposableEffectResult? = null

    inline fun update(
        key1: Any?,
        key2: Any?,
        key3: Any?,
        effect: DisposableEffectScope.() -> DisposableEffectResult,
    ) {
        if (!matches(key1, key2, key3)) {
            disposeActive()
            recordKeys(key1, key2, key3)
            setActive(DisposableEffectScope.effect())
        }
    }

    @PublishedApi
    internal fun matches(key1: Any?, key2: Any?, key3: Any?): Boolean =
        initialized && lastKey1 == key1 && lastKey2 == key2 && lastKey3 == key3

    @PublishedApi
    internal fun disposeActive() {
        val current = active
        active = null
        current?.dispose()
    }

    @PublishedApi
    internal fun recordKeys(key1: Any?, key2: Any?, key3: Any?) {
        initialized = true
        lastKey1 = key1
        lastKey2 = key2
        lastKey3 = key3
    }

    @PublishedApi
    internal fun setActive(result: DisposableEffectResult) {
        active = result
    }

    override fun onForgotten() {
        disposeActive()
        initialized = false
        lastKey1 = null
        lastKey2 = null
        lastKey3 = null
    }
}

context(composer: Composer)
/**
 * Runs [effect] synchronously when this call enters composition or whenever [key1] changes, and
 * invokes the previous [DisposableEffectResult.dispose] strictly before running the new [effect]
 * (and again when the composition forgets this slot).
 *
 * Synchronous and frame-driven (no coroutines); unchanged passes allocate nothing.
 */
inline fun DisposableEffect(
    key1: Any?,
    effect: DisposableEffectScope.() -> DisposableEffectResult,
) {
    remember { DisposableEffectSlot() }.update(key1, Unkeyed, Unkeyed, effect)
}

context(composer: Composer)
/**
 * Two-key overload of [DisposableEffect] without vararg allocation.
 */
inline fun DisposableEffect(
    key1: Any?,
    key2: Any?,
    effect: DisposableEffectScope.() -> DisposableEffectResult,
) {
    remember { DisposableEffectSlot() }.update(key1, key2, Unkeyed, effect)
}

context(composer: Composer)
/**
 * Three-key overload of [DisposableEffect] without vararg allocation.
 */
inline fun DisposableEffect(
    key1: Any?,
    key2: Any?,
    key3: Any?,
    effect: DisposableEffectScope.() -> DisposableEffectResult,
) {
    remember { DisposableEffectSlot() }.update(key1, key2, key3, effect)
}

context(composer: Composer)
/**
 * Runs [effect] synchronously on every composition pass to publish Compose-owned values to
 * external non-Compose holders (such as window close handlers or host focus flags).
 */
inline fun SideEffect(effect: () -> Unit) {
    effect()
}
