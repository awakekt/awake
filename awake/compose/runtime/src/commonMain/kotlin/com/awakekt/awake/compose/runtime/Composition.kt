/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.runtime

/**
 * Retains `remember` slots and node identity across root passes.
 *
 * The free [reconcile] function stays one-shot, for tests and small callers that build a tree once.
 * A host that composes every frame owns a Composition and calls this method each time.
 *
 * Each pass records the [State] objects it reads. A host that composes only when something changed
 * asks [isInvalid] before a pass; a host that composes every frame, such as the UI host, ignores it.
 * Invalidation covers the whole composition: there is no restarting a single scope.
 */
class Composition(
    applier: Applier,
    root: Any? = null,
    parentLocals: ProvidedLocals? = null,
) {
    private val composer = Composer(applier, root, parentLocals)
    private val reads = ReadObserver()

    /**
     * Whether the latest pass is out of date: no pass has run yet, a [SnapshotMutableState] it read
     * was written with a different value, a [PolledState] it read now returns a different value, or
     * [invalidate] was called. A [reconcile] clears it; a write during the pass, after the state was
     * read, leaves it set.
     */
    val isInvalid: Boolean get() = reads.isInvalid()

    /**
     * Whether holders of plain state should report their reads to this composition's passes, see
     * [readsAreTracked]. Off by default: a host that composes every frame has no use for them.
     */
    var tracksChanges: Boolean
        get() = reads.tracksChanges
        set(value) {
            reads.tracksChanges = value
        }

    /**
     * Takes [locals] as the composition locals this composition starts from, in place of those it was
     * created with (#1774). A subcomposition calls it before each pass with its parent's locals as
     * they are now, so a provided value that changed since the subcomposition was made reaches what
     * it composes. Unchanged locals cost nothing.
     */
    fun updateParentLocals(locals: ProvidedLocals?) {
        composer.locals.resetTo(locals)
    }

    /** Marks the latest pass out of date, for a change no tracked [State] carries. */
    fun invalidate() {
        reads.markInvalid(PhaseReadCause.Invalidated)
    }

    /**
     * Whether the first change that puts the latest pass out of date is kept, for [cause] (#1512): a
     * debug aid for a host that wants to say what invalidated a composition, as [PhaseReads.explains]
     * does for measure. Off by default; while off nothing is kept and nothing is allocated.
     */
    var explains: Boolean
        get() = reads.explains
        set(value) {
            reads.explains = value
        }

    /** What first put the latest pass out of date, while [explains]; read it after [isInvalid]. */
    val cause: PhaseReadCause get() = reads.cause

    /** The state or polled source behind [cause], if it has one. */
    val causeSource: Any? get() = reads.causeSource

    /** The [ReadOwner.current] of the read behind [cause], if one was set while it was read. */
    val causeOwner: Any? get() = reads.causeOwner

    /**
     * Optional recomposition telemetry sink receiving pass metrics and [traceCompositionScope]
     * samples. Null by default, incurring zero allocations in steady-state passes.
     */
    var telemetry: CompositionTelemetry? = null

    /**
     * Runs one root pass of [content] against the retained tree: reuses what matches, creates what is
     * new, drops what this pass no longer declares, and returns the composer it ran with.
     *
     * The pass's [State] reads replace the previous pass's. A nested pass -- a subcomposition run
     * inside this one -- records its reads to its own composition, not this one. A pass run while a
     * [PhaseReads] records makes that record invalid while this composition is. A pass that throws
     * stays invalid.
     */
    fun reconcile(content: context(Composer) () -> Unit): Composer {
        val activeTelemetry = telemetry
        val passCause = if (activeTelemetry != null) reads.cause else PhaseReadCause.None
        val startEmitted = composer.emittedNodes
        val startCreated = composer.createdNodes
        val startMoved = composer.movedNodes
        val previousTelemetry = composer.telemetry
        val enclosing = ReadTracking.current
        reads.beginPass()
        // A pass run while a host records what measure read ([PhaseReads]), such as a subcomposition,
        // invalidates that record while it is invalid, and tracks plain holders if the record does.
        enclosing?.recordNested(reads)
        val ownTracking = reads.tracksChanges
        if (enclosing?.tracksChanges == true) reads.tracksChanges = true
        ReadTracking.current = reads
        composer.telemetry = activeTelemetry
        var completed = false
        try {
            composer.beginRoot()
            content(composer)
            composer.finishRoot()
            completed = true
        } finally {
            composer.telemetry = previousTelemetry
            ReadTracking.current = enclosing
            reads.tracksChanges = ownTracking
            if (!completed) {
                reads.invalid = true
            } else if (activeTelemetry != null) {
                activeTelemetry.recordPass(
                    emittedNodes = composer.emittedNodes - startEmitted,
                    createdNodes = composer.createdNodes - startCreated,
                    movedNodes = composer.movedNodes - startMoved,
                    cause = passCause,
                )
            }
        }
        return composer
    }

    internal fun forgetReads() = reads.forget()

    /**
     * Drops the whole retained tree: every node goes, and every remembered [RememberObserver] is told
     * it was forgotten. Call it when the host stops composing this tree. A later [reconcile] starts
     * from an empty tree. The composition forgets what it read, so no write reaches it afterwards.
     */
    fun dispose() {
        reads.forget()
        composer.disposeRoot()
    }
}
