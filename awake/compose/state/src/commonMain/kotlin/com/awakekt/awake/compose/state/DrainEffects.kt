/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.compose.state

import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.PolledState
import com.awakekt.awake.compose.runtime.SideEffect
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.core.state.EffectSource

/**
 * Synchronously drains one-shot effects from [source] inside Compose without launching coroutines.
 *
 * Designed for pure-UI screens and dialogs (login, menus, wizards, modals) that own a local
 * [com.awakekt.awake.core.state.ReducerStore] or [EffectSource] without an ECS `SceneBridge`.
 * Effects are drained in FIFO order during composition via [SideEffect], and a zero-allocation
 * [PolledState] watches [EffectSource.hasPendingEffects] so even effect-only dispatches (with no
 * accompanying state change) wake hosts running with `skipUnchangedComposition = true`.
 *
 * For scenes bridging UI effects into an ECS `World`, prefer `ContextualEffectDrainer` inside a
 * `SceneBridge` so effects run in `beforeAdvance` with zero-frame simulation latency.
 *
 * ```kotlin
 * DrainEffects(store) { effect ->
 *     when (effect) {
 *         is LoginEffect.ShowError -> banner.show(effect.message)
 *         LoginEffect.OpenGame -> router.goTo("play")
 *     }
 * }
 * ```
 */
context(composer: Composer)
fun <E> DrainEffects(
    source: EffectSource<E>,
    onEffect: (E) -> Unit,
) {
    val watcher = remember(source) { PendingEffectsState(source) }
    SideEffect {
        source.drainEffects(onEffect)
    }
    // Record `false` as the post-drain baseline so idle frames skip, while any later effect
    // (or a re-entrant effect queued by `onEffect`) flips `hasPendingEffects` to `true` and
    // invalidates the next frame.
    watcher.armed = false
    watcher.value
    watcher.armed = true
}

private class PendingEffectsState(
    private val source: EffectSource<*>,
) : PolledState<Boolean>() {
    var armed: Boolean = false

    override fun read(): Boolean = if (armed) source.hasPendingEffects else false
}
