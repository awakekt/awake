/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.runtime

/**
 * Creates a read-tracked [State] whose value is lazily computed by [calculation] and cached until
 * a [State] read during the previous evaluation changes.
 *
 * Designed for synchronous, frame-driven composition (zero coroutines):
 * - Reading [State.value] when no upstream state has changed returns the cached result in O(1)
 *   without re-running [calculation] or allocating.
 * - When an upstream state changes, [calculation] runs once on the next read or invalidation check.
 *   If the newly computed result is structurally equal (`==`) to the previous value, outer
 *   compositions reading only this derived state remain valid and skip recomposition.
 * - Supports [SnapshotMutableState], [PolledState] (including `collectAsState`), and nested
 *   [derivedStateOf] chains, updating tracked dependencies dynamically as branches change.
 *
 * Pair with [remember] inside a composable:
 * ```kotlin
 * val overloaded by remember { derivedStateOf { weight.value > maxWeight.value } }
 * ```
 */
fun <T> derivedStateOf(calculation: () -> T): State<T> = DerivedState(calculation)

private class DerivedState<T>(
    private val calculation: () -> T,
) : PolledState<T>() {
    private val dependencies = ReadObserver().apply { tracksChanges = true }
    private var cached: T? = null
    private var initialized = false

    override fun read(): T {
        if (!initialized || dependencies.isInvalid()) {
            recompute()
        }
        @Suppress("UNCHECKED_CAST")
        return cached as T
    }

    private fun recompute() {
        val enclosing = ReadTracking.current
        dependencies.beginPass()
        ReadTracking.current = dependencies
        var succeeded = false
        try {
            val next = calculation()
            if (!initialized || next != cached) {
                cached = next
            }
            initialized = true
            succeeded = true
        } finally {
            ReadTracking.current = enclosing
            if (!succeeded) {
                dependencies.invalid = true
            }
        }
    }
}
