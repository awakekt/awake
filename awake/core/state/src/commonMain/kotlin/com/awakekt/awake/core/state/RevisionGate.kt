/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.state

/**
 * Reusable zero-allocation 64-bit primitive hash accumulator for dirty-checking mutable simulation
 * state before projecting an immutable UI snapshot.
 *
 * Call [begin], chain primitive [add] calls, and pass [finish] into [RevisionGate.changed].
 * Allocates nothing on hot 60 Hz frame loops.
 */
class StateFingerprint {
    private var hash: Long = OFFSET_BASIS

    /** Resets the accumulator for a new frame projection check. */
    fun begin(): StateFingerprint {
        hash = OFFSET_BASIS
        return this
    }

    /** Mixes a primitive [Int] field into the fingerprint. */
    fun add(value: Int): StateFingerprint {
        hash = (hash xor value.toLong()) * FNV_PRIME
        return this
    }

    /** Mixes a primitive [Long] field into the fingerprint. */
    fun add(value: Long): StateFingerprint {
        hash = (hash xor value) * FNV_PRIME
        return this
    }

    /** Mixes a primitive [Float] field using its exact IEEE-754 bits. */
    fun add(value: Float): StateFingerprint = add(value.toBits())

    /** Mixes a primitive [Boolean] field into the fingerprint. */
    fun add(value: Boolean): StateFingerprint = add(if (value) 1 else 0)

    /** Mixes a nullable reference's hash code into the fingerprint. */
    fun addNullable(value: Any?): StateFingerprint = add(value?.hashCode() ?: 0)

    /** Finalizes and returns the 64-bit fingerprint. */
    fun finish(): Long = hash

    private companion object {
        const val OFFSET_BASIS: Long = -3750763034362895579L
        const val FNV_PRIME: Long = 1099511628211L
    }
}

/**
 * Zero-allocation change gate reporting `true` only on the first observation or whenever the
 * supplied integer/long revision or [StateFingerprint] differs from the previous observation.
 *
 * Eliminates ad-hoc `private var syncedVersion = -1` polling fields in frame bridges.
 */
class RevisionGate {
    private var initialized: Boolean = false
    private var lastValue: Long = 0L

    /** True once [changed] has observed at least one value since creation or [reset]. */
    val hasObserved: Boolean get() = initialized

    /** Returns `true` on the first call or whenever [revision] differs from the previous value. */
    fun changed(revision: Int): Boolean = changed(revision.toLong())

    /** Returns `true` on the first call or whenever [revision] differs from the previous value. */
    fun changed(revision: Long): Boolean {
        if (initialized && revision == lastValue) return false
        initialized = true
        lastValue = revision
        return true
    }

    /** Clears the remembered revision so the next [changed] call reports `true`. */
    fun reset() {
        initialized = false
        lastValue = 0L
    }
}
