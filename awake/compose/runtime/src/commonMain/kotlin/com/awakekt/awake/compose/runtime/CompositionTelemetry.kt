/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.runtime

/**
 * Aggregated recomposition metrics recorded for one named scope via [traceCompositionScope].
 *
 * @property name Scope identifier passed to [traceCompositionScope].
 * @property passes Number of times the scope executed during reconciled passes.
 * @property emittedNodes Cumulative nodes declared inside this scope across all passes.
 * @property createdNodes Cumulative brand-new nodes created inside this scope across all passes.
 */
data class CompositionScopeStat(
    val name: String,
    val passes: Long,
    val emittedNodes: Long,
    val createdNodes: Long,
)

/**
 * Aggregated recomposition blame count for one invalidation source recorded by [CompositionTelemetry].
 *
 * @property source Diagnostic label of the state or host input that invalidated composition.
 * @property passes Number of reconciled passes attributed to [source].
 */
data class CompositionInvalidatorStat(
    val source: String,
    val passes: Long,
)

/**
 * Opt-in recomposition telemetry sink attached to [Composition.telemetry].
 *
 * Off by default (`Composition.telemetry == null`), adding zero allocations to steady-state passes.
 * When attached, records pass counts, emitted/created/moved node totals, invalidation causes (when
 * [Composition.explains] is enabled), and per-scope hotspot counts via [traceCompositionScope].
 */
class CompositionTelemetry {
    private class MutableScopeStat(val name: String) {
        var passes: Long = 0L
        var emittedNodes: Long = 0L
        var createdNodes: Long = 0L

        fun toSnapshot(): CompositionScopeStat = CompositionScopeStat(
            name = name,
            passes = passes,
            emittedNodes = emittedNodes,
            createdNodes = createdNodes,
        )
    }

    private class MutableInvalidatorStat(val source: String) {
        var passes: Long = 0L

        fun toSnapshot(): CompositionInvalidatorStat = CompositionInvalidatorStat(
            source = source,
            passes = passes,
        )
    }

    private val invalidationCounts = LongArray(PhaseReadCause.entries.size)
    private val scopes = LinkedHashMap<String, MutableScopeStat>()
    private val invalidators = LinkedHashMap<String, MutableInvalidatorStat>()

    /** Total completed [Composition.reconcile] passes observed. */
    var passCount: Long = 0L
        private set

    /** Cumulative nodes emitted across all observed passes. */
    var totalEmittedNodes: Long = 0L
        private set

    /** Cumulative newly created nodes across all observed passes. */
    var totalCreatedNodes: Long = 0L
        private set

    /** Cumulative moved keyed nodes across all observed passes. */
    var totalMovedNodes: Long = 0L
        private set

    /** Nodes emitted during the most recent completed pass. */
    var lastPassEmittedNodes: Int = 0
        private set

    /** New nodes created during the most recent completed pass. */
    var lastPassCreatedNodes: Int = 0
        private set

    /** Keyed nodes moved during the most recent completed pass. */
    var lastPassMovedNodes: Int = 0
        private set

    /** Returns how many observed passes started after an invalidation attributed to [cause]. */
    fun invalidationCount(cause: PhaseReadCause): Long = invalidationCounts[cause.ordinal]

    /** Returns aggregated metrics for the scope named [name], or `null` if it has not run. */
    fun scopeStat(name: String): CompositionScopeStat? = scopes[name]?.toSnapshot()

    /**
     * Returns up to [limit] recorded scopes ordered by descending [CompositionScopeStat.emittedNodes],
     * breaking ties by descending [CompositionScopeStat.passes] and ascending [CompositionScopeStat.name].
     *
     * @param limit Maximum number of hotspot entries to return.
     * @return Ranked hotspot scope statistics.
     */
    fun topScopes(limit: Int = DEFAULT_TOP_LIMIT): List<CompositionScopeStat> {
        require(limit >= 0) { "limit must be non-negative, was $limit" }
        if (limit == 0 || scopes.isEmpty()) return emptyList()
        return scopes.values
            .map(MutableScopeStat::toSnapshot)
            .sortedWith(
                compareByDescending<CompositionScopeStat> { it.emittedNodes }
                    .thenByDescending { it.passes }
                    .thenBy { it.name },
            )
            .take(limit)
    }

    /**
     * Records one composition pass attributed to diagnostic [source] (for example, a
     * [SnapshotMutableState.label] or `"HostInputs"`). Allocation-free once [source] has been seen.
     */
    fun recordInvalidator(source: String) {
        val stat = invalidators.getOrPut(source) { MutableInvalidatorStat(source) }
        stat.passes += 1L
    }

    /**
     * Returns up to [limit] recorded invalidation sources ordered by descending
     * [CompositionInvalidatorStat.passes], breaking ties by ascending [CompositionInvalidatorStat.source].
     */
    fun topInvalidators(limit: Int = DEFAULT_TOP_LIMIT): List<CompositionInvalidatorStat> {
        require(limit >= 0) { "limit must be non-negative, was $limit" }
        if (limit == 0 || invalidators.isEmpty()) return emptyList()
        return invalidators.values
            .map(MutableInvalidatorStat::toSnapshot)
            .sortedWith(
                compareByDescending<CompositionInvalidatorStat> { it.passes }
                    .thenBy { it.source },
            )
            .take(limit)
    }

    /** Clears all accumulated pass, invalidation, and scope counters. */
    fun reset() {
        passCount = 0L
        totalEmittedNodes = 0L
        totalCreatedNodes = 0L
        totalMovedNodes = 0L
        lastPassEmittedNodes = 0
        lastPassCreatedNodes = 0
        lastPassMovedNodes = 0
        invalidationCounts.fill(0L)
        scopes.clear()
        invalidators.clear()
    }

    internal fun recordPass(emittedNodes: Int, createdNodes: Int, movedNodes: Int, cause: PhaseReadCause) {
        passCount += 1L
        totalEmittedNodes += emittedNodes
        totalCreatedNodes += createdNodes
        totalMovedNodes += movedNodes
        lastPassEmittedNodes = emittedNodes
        lastPassCreatedNodes = createdNodes
        lastPassMovedNodes = movedNodes
        invalidationCounts[cause.ordinal] += 1L
    }

    @PublishedApi
    internal fun recordScope(name: String, emittedNodes: Int, createdNodes: Int) {
        val stat = scopes.getOrPut(name) { MutableScopeStat(name) }
        stat.passes += 1L
        stat.emittedNodes += emittedNodes
        stat.createdNodes += createdNodes
    }

    /** Constants for [CompositionTelemetry] queries. */
    companion object {
        /** Default maximum number of scopes returned by [topScopes]. */
        const val DEFAULT_TOP_LIMIT: Int = 10
    }
}

context(composer: Composer)
/**
 * Measures [block] under [name] when [Composition.telemetry] is attached to the active composition.
 *
 * When telemetry is not attached (`null`), executes [block] directly with zero overhead or allocation.
 *
 * @param T Return type of [block].
 * @param name Stable diagnostic name identifying the composable subtree.
 * @param block Composable subtree to execute and measure.
 * @return Result returned by [block].
 */
inline fun <T> traceCompositionScope(name: String, block: () -> T): T {
    val active = composer.telemetry ?: return block()
    val startEmitted = composer.emittedNodes
    val startCreated = composer.createdNodes
    return try {
        block()
    } finally {
        active.recordScope(
            name = name,
            emittedNodes = composer.emittedNodes - startEmitted,
            createdNodes = composer.createdNodes - startCreated,
        )
    }
}
