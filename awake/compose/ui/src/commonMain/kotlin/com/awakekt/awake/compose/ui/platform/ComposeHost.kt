/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.ui.platform

import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.CompositionTelemetry
import com.awakekt.awake.compose.runtime.PhaseReadCause
import com.awakekt.awake.compose.runtime.ProvidedLocals
import com.awakekt.awake.compose.runtime.SnapshotMutableState
import com.awakekt.awake.compose.ui.focus.FocusOwner
import com.awakekt.awake.compose.ui.focus.applyPendingFocusRequests
import com.awakekt.awake.compose.ui.graphics.Painter
import com.awakekt.awake.compose.ui.input.key.KeyEventType
import com.awakekt.awake.compose.ui.input.key.KeyInputDispatcher
import com.awakekt.awake.compose.ui.input.pointer.PointerEvent
import com.awakekt.awake.compose.ui.input.pointer.PointerEventType
import com.awakekt.awake.compose.ui.input.pointer.PointerInputDispatcher
import com.awakekt.awake.compose.ui.input.pointer.PointerModifiers
import com.awakekt.awake.compose.ui.layout.LayoutComposition
import com.awakekt.awake.compose.ui.layout.LayoutStats
import com.awakekt.awake.compose.ui.layout.Measurable
import com.awakekt.awake.compose.ui.layout.MeasurePolicy
import com.awakekt.awake.compose.ui.layout.MeasureResult
import com.awakekt.awake.compose.ui.layout.MeasureScope
import com.awakekt.awake.compose.ui.layout.PlacementScope
import com.awakekt.awake.compose.ui.node.LayoutNode
import com.awakekt.awake.compose.ui.node.activeEscapeDismissLayer
import com.awakekt.awake.compose.ui.node.activeModalLayer
import com.awakekt.awake.compose.ui.semantics.SemanticsNode
import com.awakekt.awake.compose.ui.semantics.SemanticsTreeBuilder
import com.awakekt.awake.compose.ui.semantics.sameSemanticsAs
import com.awakekt.awake.compose.ui.unit.Constraints
import com.awakekt.awake.core.graphics2d.flattened
import com.awakekt.awake.core.input.ClipboardCommand
import com.awakekt.awake.core.input.Key
import kotlin.time.TimeSource

/**
 * One UI frame, start to finish.
 *
 * ```
 * dispatchInput(input)   // hit-test LAST frame's placed tree
 * reconcile(root)        // the content lambda runs EXACTLY ONCE
 * measure -> place       // constraints down, sizes up
 * paint                  // -> FrameOutput
 * ```
 *
 * **Input runs before reconcile, not after.** It is resolved against geometry that already exists,
 * which is what removes the one-frame lag immediate mode has -- the removed `ui-core` hit-tested against
 * bounds it was still computing as it went.
 *
 * The host owns the pointer edge detection, the focus owner and the painter, so a caller does not
 * have to know the order these run in. Getting that order wrong is silent: paint before place and
 * every primitive lands at the previous frame's position.
 */
@Suppress("TooManyFunctions") // One frame pipeline (input, compose, layout, paint) plus its clipboard and disposal.
class ComposeHost(
    density: Float = 1f,
    private val fontScale: Float = 1f,
    layoutDirection: com.awakekt.awake.compose.ui.unit.LayoutDirection =
        com.awakekt.awake.compose.ui.unit.LayoutDirection.Ltr,
) {
    /** Physical pixels per device-independent unit. A `var`, not the constructor's fixed value:
     * a host's real display scale is often unknown until the window exists, which is after this
     * class is constructed (see `SceneAppLifecycleRuntime.uiHost`'s own doc comment). Kept in
     * sync with [root]'s own density field, which every layout measurement actually reads. */
    var density: Float = density
        set(value) {
            field = value
            root.density = value
        }

    /**
     * The direction start and end resolve against.
     *
     * Setting it updates [root] at once, and composition sees it through
     * [com.awakekt.awake.compose.ui.unit.LocalLayoutDirection] on the next frame.
     */
    var layoutDirection: com.awakekt.awake.compose.ui.unit.LayoutDirection = layoutDirection
        set(value) {
            field = value
            root.layoutDirection = value
        }

    /**
     * What covers the window's edges, which composition sees through [LocalWindowInsets] on the
     * next frame. A host sets it when the platform reports a change, not every frame.
     */
    var windowInsets: WindowInsets = WindowInsets.None

    /** The root layout node. It fills the viewport, and the composed content becomes its children. */
    val root: LayoutNode = LayoutNode(RootMeasurePolicy, density, fontScale, layoutDirection)
    private val composition = LayoutComposition(root)

    private val dispatcher = PointerInputDispatcher()
    private val painter = Painter()
    private val semanticsBuilder = SemanticsTreeBuilder()
    private val keyDispatcher = KeyInputDispatcher(dispatcher.focusOwner)

    /** Advanced once per frame, before content runs, so every animation in a pass agrees on now. */
    val frameClock: FrameClock = FrameClock()

    /** Shared adaptive beat clock for paced HUD updates, provided via [LocalUiBeat]. */
    val uiBeat: UiBeat = UiBeat()

    /**
     * Skips the composition pass of a frame in which nothing it read has changed. Off by default.
     *
     * When on, [frame] runs [content] only if a [com.awakekt.awake.compose.runtime.State] the last
     * pass read was written with a different value, a polled state it read now differs, the frame
     * clock moved while the pass read it, or the density, viewport, window insets, pointer modifiers
     * or layout direction differ from the last composed pass. Measure, place, paint, input, focus and
     * semantics run every frame either way, so the output is the same as with it off **provided the
     * content reads only tracked state and the values above**. A content lambda that reads a plain
     * `var` another frame changed would show the old value: keep that data in `mutableStateOf`, call
     * [invalidate] or answer [externalChanges] when it changes, or leave this off. Content must not
     * rely on running every frame. [verifySkippedCompositions] finds reads the host does not observe.
     */
    var skipUnchangedComposition: Boolean = false
        set(value) {
            field = value
            // Plain holders (hover, press, focus counts, the clock) only create tracking state for
            // a host that skips, so the default path allocates what it always did.
            composition.tracksChanges = value
        }

    /** How many frames [skipUnchangedComposition] spared a composition pass. */
    var skippedCompositions: Int = 0
        private set

    /**
     * Also skips measuring, on a frame whose composition [skipUnchangedComposition] skipped, when
     * nothing the last measure read has changed (#1512, the placement-only path). Off by default.
     * **It does nothing unless [skipUnchangedComposition] is on too**: a frame that composes always
     * measures, every node of it, and there is no per-node measure skip. [explainMeasure] says why a
     * frame whose composition was skipped measured anyway.
     *
     * Placement, position resolution, paint, input, focus and semantics still run every frame, so a
     * value read while placing or drawing -- `Modifier.offset { }`, `Modifier.graphicsLayer { }`, a
     * world anchor's provider -- moves its node without measuring it, its subtree or anything else.
     * What a measure policy reads is recorded as composition's reads are: a written
     * [com.awakekt.awake.compose.runtime.State], a changed polled state, or a subcomposition that
     * would compose again makes the next frame measure. A policy that reads a plain `var` another
     * frame changed, such as text from a `() -> String` lambda over a plain field, would keep its
     * old size: keep that value in `mutableStateOf`, call [invalidate] when it changes, or leave this
     * off. [verifySkippedCompositions] compares a skipped frame with a measured one and finds such reads.
     */
    var skipUnchangedMeasure: Boolean = false

    /**
     * How many frames composed a second time because their placement wrote state the composition
     * read, such as a size from `onSizeChanged`: the frame is drawn at that size, not a frame late.
     */
    var placementRecompositions: Int = 0
        private set

    /**
     * Records, in [frameCounts]'s `measureCause`, `measureCauseSource` and `measureCauseOwner`, why a
     * frame whose composition was skipped measured anyway: the first state written, polled value
     * changed, subcomposition out of date or `invalidate()` since the last measure, and the layout
     * node whose measure read it (#1512). A debug aid, off by default; while off it records nothing
     * and allocates nothing.
     */
    var explainMeasure: Boolean
        get() = measureSkip.explains
        set(value) {
            measureSkip.explains = value
        }

    /**
     * Records, in [frameCounts]'s `composeCause`, `composeCauseSource` and `composeCauseOwner`,
     * why a frame composed instead of skipping: the first state written, polled value changed,
     * external invalidation, or host input change since the last pass. When [telemetry] is also
     * attached, each composed pass tallies its invalidation source for [CompositionTelemetry.topInvalidators].
     * Off by default; while off nothing is recorded or allocated.
     */
    var explainComposition: Boolean = false
        set(value) {
            field = value
            syncCompositionExplains()
        }

    /**
     * Records, in [frameCounts]'s `placementCause`, `placementCauseSource` and `placementCauseOwner`,
     * what placement changed that composition read on a frame that therefore composed twice
     * ([placementRecompositions]): the state written or polled source that changed (#1512). A debug
     * aid, off by default; while off it records nothing and allocates nothing.
     */
    var explainPlacement: Boolean = false
        set(value) {
            field = value
            syncCompositionExplains()
        }

    /**
     * Optional recomposition telemetry sink receiving pass counts, [traceCompositionScope] metrics,
     * and invalidator attribution when [explainComposition] is enabled. Null by default.
     */
    var telemetry: CompositionTelemetry?
        get() = composition.telemetry
        set(value) {
            composition.telemetry = value
        }

    private fun syncCompositionExplains() {
        composition.explains = explainComposition || explainPlacement
    }

    /** How many frames [skipUnchangedMeasure] placed without measuring. */
    var skippedMeasures: Int = 0
        private set

    private val measureSkip = MeasureSkip()

    /**
     * Replays a subtree's last draw output instead of drawing it, **only on a frame that composed
     * nothing and measured nothing**: one where [skipUnchangedComposition] and [skipUnchangedMeasure]
     * both skipped their pass (#1512 stage e). Both skips are decided for the whole frame, so if any
     * state the UI read changed (a timer, a bar, a moving mark), the frame composes, measures and paints
     * everything, and this replays nothing. Without both skips on, it does nothing at all. Off by
     * default.
     *
     * On such a frame, a subtree replays when nothing its draw read has changed. What each node's draw
     * links read is recorded as measure's reads are: a written [com.awakekt.awake.compose.runtime.State]
     * or a changed polled state (the frame clock, for anything animating) repaints that node. A subtree
     * also repaints when a node in it changed size, draw rect or offset from its parent, when what
     * encloses it (alpha, a transform, a clip) differs, and always when it draws an offscreen layer
     * (`graphicsLayer`) or escapes its clip (`unclipped`). A subtree that moved as a whole replays its
     * primitives unchanged inside a `TranslatePush` and `TranslatePop`, so [FrameOutput.primitives] may
     * hold translate ranges: read positions through `flattened()`. Where a range cannot reproduce a
     * fresh paint bit for bit, the subtree is copied translated, or drawn afresh. A draw block that
     * reads a plain `var` another frame changed would show its old drawing: keep that value in
     * `mutableStateOf`, call [invalidate], or leave this off. [verifySkippedCompositions] compares a
     * retained frame with a fresh paint.
     *
     * The painter keeps the last frame's primitives to replay from, so while this is on,
     * [FrameOutput.primitives] stays unchanged until the frame after next.
     */
    var retainUnchangedDraw: Boolean = false

    /**
     * Replays unchanged subtrees even on frames that composed or measured (for example, when one
     * HUD counter, bar, or status badge updates while sibling panels, buttons, and labels stay
     * untouched). Off by default; takes effect only while [retainUnchangedDraw] is on.
     *
     * A subtree replays on a composed or measured frame only when every node in it kept its draw
     * modifier inputs, child structure, z-order, density/font-scale/layout-direction, size, draw
     * rects, relative offsets, and draw-phase state reads since the previous paint.
     */
    var retainUnchangedSubtrees: Boolean = false

    /**
     * Builds the accessibility and testing semantics tree (`FrameOutput.semantics`) on each frame.
     * True by default so editors, screen readers, and UI tests observe the full tree.
     *
     * Set to `false` for in-game HUDs with no active accessibility consumer to skip the per-frame
     * semantics tree walk and release retained `SemanticsNode` caches; [FrameOutput.semantics] then
     * returns `emptyList()`.
     */
    var buildSemantics: Boolean = true
        set(value) {
            field = value
            if (!value) semanticsBuilder.clear()
        }

    /** How many subtrees [retainUnchangedDraw] replayed instead of drawing them. */
    val retainedDraws: Int get() = painter.retainedDraws

    /** What the last [frame] composed, measured, drew and replayed; see [ComposeFrameCounts]. */
    val frameCounts: ComposeFrameCounts = ComposeFrameCounts()

    // The composer's emitted count after the last pass, so a pass's own nodes are a difference.
    private var emittedSeen = 0

    /**
     * Asked once a frame, before deciding to skip, whether state the content reads outside the
     * snapshot system changed: an ECS field, a plain `var`, a list a system rewrites. Returning
     * `true` makes this frame compose, as [invalidate] does. A consumer whose UI state lives in
     * such fields sets it to a check its own systems already know the answer to, and can then turn
     * [skipUnchangedComposition] on (#1544). Not called while [skipUnchangedComposition] is off.
     */
    var externalChanges: (() -> Boolean)? = null

    /**
     * Debug aid for [skipUnchangedComposition]: on a frame it would skip, compose anyway and compare
     * the paint output with what the skipped frame would have drawn. A difference means the content
     * read something the host does not observe; it counts in [staleSkips] and is reported to
     * [onStaleSkip]. With [retainUnchangedDraw] on, the skipped frame's paint replays what it would
     * have replayed, so a draw read the host does not observe is found the same way. The frame shows the composed output, so this behaves like skipping off. Costs
     * a second paint per frame: use it in tests and debug builds.
     */
    var verifySkippedCompositions: Boolean = false

    /** Told of each stale skip [verifySkippedCompositions] found, with the first differing primitive. */
    var onStaleSkip: ((StaleSkip) -> Unit)? = null

    /** Frames [verifySkippedCompositions] found would have drawn stale output had they skipped. */
    var staleSkips: Int = 0
        private set

    /**
     * Frames whose semantics tree, handed back or rebuilt around kept configurations because nothing
     * it was built from seemed to change, differed from a fresh build (#1512). Counted only while
     * [verifySkippedCompositions] is on, which then builds the tree a second time on such frames. A
     * count above zero means a semantics link changed a configuration in place instead of returning
     * a new one, which `SemanticsModifierNode` forbids, so taps and accessibility read stale values.
     */
    var staleSemantics: Int = 0
        private set

    private var externallyInvalid = false

    /**
     * Marks state read outside the snapshot system as changed: the next frame composes even if
     * [skipUnchangedComposition] would skip it. Cheap and idempotent; call it from wherever that
     * state changes, or answer through [externalChanges] once a frame.
     */
    fun invalidate() {
        externallyInvalid = true
    }

    private val compositionInputs = CompositionInputs()

    /** Disabled-by-default composition attribution for Stage 2 profiling. */
    val compositionStats: ComposeFrameStats = ComposeFrameStats()

    /** Shared with the dispatcher, so a Tab key and a click agree on who has focus. */
    val focusOwner: FocusOwner get() = dispatcher.focusOwner

    // Level-to-edge state. A press held for 60 frames is one Press, not 60.
    private var lastPointerDown = false
    private var lastPointerX = FrameInput.UNKNOWN_POINTER
    private var lastPointerY = FrameInput.UNKNOWN_POINTER
    private val touchPointers = mutableMapOf<Long, PointerFrame>()
    private val seenTouchPointers = mutableSetOf<Long>()
    private val disappearedTouchPointers = mutableListOf<PointerFrame>()

    // Nothing has been placed before the first frame, so there is no geometry to hit-test against.
    private var placedOnce = false
    private var imeOwner: LayoutNode? = null

    /** Told around each stage of [frame]; see [ComposeFrameStages]. Null, the default, calls nothing. */
    var frameStages: ComposeFrameStages? = null

    // Reset per frame: "did the UI take this frame's wheel" is a per-frame answer.
    private var scrollConsumed = false

    // Set by [dispatchPointerInput] so a matching [frame] call in the same frame reuses the
    // already-dispatched pointer/wheel events instead of running them twice.
    private var dispatchedInput: FrameInput? = null

    /**
     * Dispatches this frame's pointer and wheel events against the previous frame's placed tree and
     * returns the resulting [InputOwnership] immediately.
     *
     * Call this before gameplay systems advance when the host wants systems to read this frame's UI
     * claims rather than the previous frame's (#1851). A subsequent [frame] call with the same
     * [input] instance skips repeating pointer dispatch and keeps the resulting [InputOwnership.isScrollConsumed].
     */
    fun dispatchPointerInput(input: FrameInput): InputOwnership {
        scrollConsumed = false
        focusOwner.applyPendingFocusRequests(root)
        if (placedOnce) dispatchInput(input)
        dispatchedInput = input
        return currentInputOwnership()
    }

    /**
     * Runs one frame for [input], composing [content], and returns what to draw and what the platform
     * should do.
     *
     * Pointer input is resolved against the previous frame's placed tree, so the first frame
     * dispatches none. Typed text and key events are dispatched after layout, so a field that only
     * just appeared can still take them.
     */
    fun frame(input: FrameInput, content: context(Composer) () -> Unit): FrameOutput {
        val stages = frameStages
        val measuresBefore = LayoutStats.nodeMeasures
        val paintedBefore = painter.nodesPainted
        val replayedBefore = painter.retainedDraws
        frameCounts.nodesComposed = 0
        frameCounts.composeCaused(PhaseReadCause.None, null, null)
        frameCounts.placementCaused(PhaseReadCause.None, null, null)
        val alreadyDispatched = dispatchedInput === input
        dispatchedInput = null
        if (!alreadyDispatched) {
            scrollConsumed = false
            // Before input, as documented: a `FocusRequester.requestFocus()`/`freeFocus()` queued
            // since the last frame -- typically from outside composition entirely -- takes effect
            // before this frame's click or key can see a stale focus owner.
            focusOwner.applyPendingFocusRequests(root)
            if (placedOnce) dispatchInput(input)
        }
        // Before content, not after: an animation reads the clock as it is declared, so advancing
        // afterwards would paint every frame one step stale.
        frameClock.advance(input.deltaSeconds)
        uiBeat.advance(input.deltaSeconds)
        var composed = composeAndLayout(stages, input) { composeOrSkip(content, input) }
        // Why this frame measured: the first layout's cause. A second pass below always composes, so
        // its own cause is None and would hide why a skipped composition measured.
        frameCounts.measureCause = measureSkip.cause
        frameCounts.measureCauseSource = measureSkip.causeSource
        frameCounts.measureCauseOwner = measureSkip.causeOwner
        // A size composition read and placement wrote (`onSizeChanged` into state, as a canvas sizes
        // its content) composes and lays out once more in this frame, so nothing is drawn a frame late
        // at its old size, or on the first frame at a guessed one (#1512). Once, so a write every
        // placement cannot loop; a frame where placement wrote nothing pays one poll.
        if (placementInvalidated) {
            composed = composeAndLayout(stages, input) { compose(content, input).let { true } }
            placementRecompositions++
        }
        val measureSkipped = lastMeasureSkipped
        frameCounts.composed = composed
        frameCounts.measured = !measureSkipped
        frameCounts.nodesMeasured = LayoutStats.nodeMeasures - measuresBefore
        if (measureSkipped) skippedMeasures++
        placedOnce = true

        // After layout, so a field that only just appeared can still take this frame's typing.
        dispatchText(input)
        dispatchKeys(input)
        val ownership = currentInputOwnership()
        val clipboardText = answerClipboardCommands(input.clipboardCommands)

        stages?.begin(ComposeFrameStage.Draw)
        val paint = painter.paintOutput(
            root,
            retain = retainUnchangedDraw,
            reuse = measureSkipped || retainUnchangedSubtrees,
        )
        stages?.end(ComposeFrameStage.Draw)
        frameCounts.nodesDrawn = painter.nodesPainted - paintedBefore
        frameCounts.subtreesReplayed = painter.retainedDraws - replayedBefore
        return FrameOutput(
            primitives = paint.primitives,
            graphicsLayers = paint.layers,
            semantics = if (buildSemantics) semanticsBuilder.build(root).also(::verifySemantics) else emptyList(),
            ownership = ownership,
            // The platform raises a soft keyboard while a field holds focus; on desktop nothing
            // acts on it, which is why it is a request rather than a call.
            effects = PlatformEffects(
                requestKeyboard = ownership.isTextInputFocused,
                cursor = dispatcher.hoveredCursor,
                cursorImage = dispatcher.hoveredCursorImage,
                passwordKeyboard = focusOwner.focused?.textInputs?.any { it.isPassword } == true,
                clipboardText = clipboardText,
            ),
        )
    }

    private fun currentInputOwnership(): InputOwnership {
        val focusedTextInputs = focusOwner.focused?.textInputs.orEmpty()
        return InputOwnership(
            isCaptured = dispatcher.hasCapture,
            isOverScrollable = dispatcher.isOverScrollable,
            isScrollConsumed = scrollConsumed,
            isTextInputFocused = focusedTextInputs.isNotEmpty(),
            isModalOpen = root.activeModalLayer() != null || dispatcher.isModalOpen,
            // Blocked only if EVERY focused input is single-line: one multi-line field among them still
            // needs Up/Down for its own caret.
            isTextInputSingleLine = focusedTextInputs.all { it.isSingleLine },
            textInputPassThroughKeys = if (focusedTextInputs.isEmpty()) {
                emptySet()
            } else {
                focusedTextInputs.flatMapTo(mutableSetOf()) { it.passThroughKeys }
            },
            capturedPointerIds = dispatcher.capturedPointerIds,
            isPointerOverUi = dispatcher.isPointerOverUi,
        )
    }

    private fun verifySemantics(semantics: List<SemanticsNode>) {
        if (verifySkippedCompositions && semanticsBuilder.reusedLast &&
            !semantics.sameSemanticsAs(SemanticsTreeBuilder().build(root))
        ) {
            staleSemantics++
        }
    }

    /**
     * Drops the composed tree: every node goes, and every remembered
     * [com.awakekt.awake.compose.runtime.RememberObserver] is told it was forgotten, so a store or
     * scope the UI remembered is released. Call it when the host stops being drawn, before the
     * renderer it drew with goes away.
     *
     * Disposing twice is harmless. A [frame] after this composes from an empty tree, as the first
     * frame did.
     */
    fun dispose() {
        dispatcher.clearHover(lastPointerX, lastPointerY)
        composition.dispose()
        compositionInputs.reset()
        measureSkip.invalidate()
        semanticsBuilder.clear()
        placedOnce = false
        dispatchedInput = null
        scrollConsumed = false
        lastPointerDown = false
        lastPointerX = FrameInput.UNKNOWN_POINTER
        lastPointerY = FrameInput.UNKNOWN_POINTER
        imeOwner = null
    }

    /**
     * What a copy command (Ctrl/Cmd+C, a context menu) should place on the clipboard: the focused
     * field's selection, or `null` when nothing is focused, nothing is selected, or the field
     * refuses -- a password field always does.
     *
     * A clipboard adapter reads from here rather than from a `TextFieldState`: the state holds the
     * real text and cannot know that the field drawing it is masked.
     */
    fun copyFocusedSelection(): String? = focusOwner.focused?.textInputs.orEmpty().firstNotNullOfOrNull {
        it.copySelection()
    }

    /** The last of [commands] that produced text wins, as a second Ctrl+C overwrites the first. */
    private fun answerClipboardCommands(commands: List<ClipboardCommand>): String? {
        var answer: String? = null
        for (i in commands.indices) {
            val text = when (commands[i]) {
                ClipboardCommand.Copy -> copyFocusedSelection()
                ClipboardCommand.Cut -> cutFocusedSelection()
            }
            if (text != null) answer = text
        }
        return answer
    }

    /** Like [copyFocusedSelection], and removes the returned text from the field. */
    fun cutFocusedSelection(): String? = focusOwner.focused?.textInputs.orEmpty().firstNotNullOfOrNull {
        it.cutSelection()
    }

    private var placementInvalidated = false
    private var lastMeasureSkipped = false

    /**
     * Runs [composeStep] and lays the tree out after it; whether it composed. Notes in
     * [placementInvalidated] whether placement invalidated a composition that was valid before it.
     */
    private inline fun composeAndLayout(stages: ComposeFrameStages?, input: FrameInput, composeStep: () -> Boolean): Boolean {
        stages?.begin(ComposeFrameStage.Compose)
        val composed = composeStep()
        stages?.end(ComposeFrameStage.Compose)
        // A node that this pass stopped declaring cannot keep focus, and a modal that just opened
        // takes it from whatever was behind it.
        focusOwner.revalidate(root)
        val validBeforeLayout = !composition.isInvalid
        stages?.begin(ComposeFrameStage.Measure)
        lastMeasureSkipped = layout(input, composed)
        stages?.end(ComposeFrameStage.Measure)
        placementInvalidated = validBeforeLayout && composition.isInvalid
        // Before the second composition below starts a pass and forgets it.
        if (placementInvalidated && explainPlacement && frameCounts.placementCause == PhaseReadCause.None) {
            frameCounts.placementCaused(composition.cause, composition.causeSource, composition.causeOwner)
        }
        return composed
    }

    /** Composes [content] for [input], or skips a composition nothing invalidated; whether it composed. */
    private fun composeOrSkip(content: context(Composer) () -> Unit, input: FrameInput): Boolean {
        var composed = true
        if (skipUnchangedComposition && !needsComposition(input)) {
            if (verifySkippedCompositions) {
                verifySkip(content, input)
            } else {
                composed = false
                skippedCompositions++
            }
        } else {
            recordCompositionCause(input)
            if (compositionStats.enabled) {
                val started = TimeSource.Monotonic.markNow()
                compose(content, input)
                compositionStats.recordComposition(started.elapsedNow().inWholeNanoseconds)
            } else {
                compose(content, input)
            }
        }
        return composed
    }

    private fun recordCompositionCause(input: FrameInput) {
        val activeTelemetry = telemetry
        if (!explainComposition && activeTelemetry == null) return
        val cause: PhaseReadCause
        val source: Any?
        val owner: Any?
        when {
            composition.isInvalid -> {
                cause = composition.cause
                source = composition.causeSource
                owner = composition.causeOwner
            }
            externallyInvalid -> {
                cause = PhaseReadCause.Invalidated
                source = "External"
                owner = null
            }
            compositionInputs.differsFrom(density, input, windowInsets, layoutDirection) -> {
                cause = PhaseReadCause.Invalidated
                source = "HostInputs"
                owner = null
            }
            else -> {
                cause = PhaseReadCause.None
                source = null
                owner = null
            }
        }
        if (explainComposition) frameCounts.composeCaused(cause, source, owner)
        if (activeTelemetry != null && cause != PhaseReadCause.None) {
            activeTelemetry.recordInvalidator(invalidatorLabel(cause, source))
        }
    }

    private fun invalidatorLabel(cause: PhaseReadCause, source: Any?): String = when (source) {
        is SnapshotMutableState<*> -> source.label ?: "UnnamedState"
        is String -> source
        null -> cause.name
        else -> source::class.simpleName ?: cause.name
    }

    private fun needsComposition(input: FrameInput): Boolean {
        if (externalChanges?.invoke() == true) externallyInvalid = true
        return externallyInvalid || composition.isInvalid ||
            compositionInputs.differsFrom(density, input, windowInsets, layoutDirection)
    }

    /** Lays the tree out for this frame; returns whether [skipUnchangedMeasure] skipped measuring it. */
    private fun layout(input: FrameInput, composed: Boolean): Boolean = measureSkip.layout(
        root,
        Constraints.fixed(input.viewportWidth, input.viewportHeight),
        enabled = skipUnchangedComposition && skipUnchangedMeasure,
        composed = composed,
    )

    /**
     * [verifySkippedCompositions]: paints the tree as the skipped frame would -- placed only, when
     * [skipUnchangedMeasure] would have skipped measuring too -- composes, measures, and compares.
     */
    private fun verifySkip(content: context(Composer) () -> Unit, input: FrameInput) {
        val measureSkipped = layout(input, composed = false)
        if (composition.isInvalid) {
            // Placing wrote state the composition read, so the host would compose again in this
            // frame: it is not a skipped frame, and there is nothing stale to find (#1512).
            compose(content, input)
            layout(input, composed = true)
            return
        }
        // Flattened, so a subtree a retained draw replays inside a translate range compares by where
        // it lands, as a fresh paint draws it, not by how the list spells it (#1512).
        val skipped = painter.paintOutput(
            root,
            retain = retainUnchangedDraw,
            reuse = measureSkipped || retainUnchangedSubtrees,
        ).primitives.toList().flattened()
        compose(content, input)
        layout(input, composed = true)
        val composed = painter.paintOutput(root, retain = retainUnchangedDraw, reuse = false).primitives.flattened()
        val index = firstDifference(skipped, composed)
        if (index >= 0) {
            staleSkips++
            val stale = StaleSkip(index, skipped.getOrNull(index), composed.getOrNull(index))
            // Named only when someone listens: finding it paints the composed tree once more.
            if (onStaleSkip != null && index < composed.size) stale.owner = painter.ownerOf(root, index)
            onStaleSkip?.invoke(stale)
        }
    }

    private fun compose(content: context(Composer) () -> Unit, input: FrameInput): Composer {
        externallyInvalid = false
        compositionInputs.record(density, input, windowInsets, layoutDirection)
        return composeContent(content, input).also { composer ->
            frameCounts.nodesComposed += composer.emittedNodes - emittedSeen
            emittedSeen = composer.emittedNodes
        }
    }

    private var hostDensity: Float = Float.NaN
    private var hostViewportWidth: Int = -1
    private var hostViewportHeight: Int = -1
    private var hostViewportSize: ViewportSize = ViewportSize(0, 0)
    private var hostWindowInsets: WindowInsets? = null
    private var hostPointerModifiers: PointerModifiers? = null
    private var hostLayoutDirection: com.awakekt.awake.compose.ui.unit.LayoutDirection? = null
    private val hostLocals: ProvidedLocals = ProvidedLocals().apply {
        set(LocalDensity, density)
        set(LocalFontScale, fontScale)
        set(LocalFrameClock, frameClock)
        set(LocalUiBeat, uiBeat)
        set(LocalViewportSize, hostViewportSize)
        set(LocalWindowInsets, windowInsets)
        set(LocalPointerModifiers, PointerModifiers.None)
        set(com.awakekt.awake.compose.ui.unit.LocalLayoutDirection, layoutDirection)
    }
    private var activeComposeContent: (
        context(Composer)
        () -> Unit
    )? = null
    private val hostComposeWrapper: context(Composer)
    () -> Unit = {
        CompositionLocalProvider(hostLocals, activeComposeContent!!)
    }

    private fun composeContent(content: context(Composer) () -> Unit, input: FrameInput): Composer {
        // The constructor's density reaches the *root* node directly, but every other node reads
        // it from the local -- so without this the whole tree below the root laid out at 1x and
        // a HiDPI display rendered half-size, silently. Entries are updated only when changed so a
        // steady-state composition allocates nothing for the host's ambient locals.
        if (hostDensity != density) {
            hostDensity = density
            hostLocals.set(LocalDensity, density)
        }
        if (hostViewportWidth != input.viewportWidth || hostViewportHeight != input.viewportHeight) {
            hostViewportWidth = input.viewportWidth
            hostViewportHeight = input.viewportHeight
            hostViewportSize = ViewportSize(input.viewportWidth, input.viewportHeight)
            hostLocals.set(LocalViewportSize, hostViewportSize)
        }
        if (hostWindowInsets != windowInsets) {
            hostWindowInsets = windowInsets
            hostLocals.set(LocalWindowInsets, windowInsets)
        }
        if (hostPointerModifiers != input.pointerModifiers) {
            hostPointerModifiers = input.pointerModifiers
            hostLocals.set(LocalPointerModifiers, input.pointerModifiers)
        }
        if (hostLayoutDirection != layoutDirection) {
            hostLayoutDirection = layoutDirection
            hostLocals.set(com.awakekt.awake.compose.ui.unit.LocalLayoutDirection, layoutDirection)
        }
        activeComposeContent = content
        return try {
            composition.compose(hostComposeWrapper)
        } finally {
            activeComposeContent = null
        }
    }

    /**
     * Hands this frame's typing to the focused node, and to nothing else.
     *
     * Routed by focus rather than by pointer position: a keyboard has no coordinates, and the whole
     * point of a caret is that typing goes where it is rather than where the mouse is.
     */
    private fun dispatchText(input: FrameInput) {
        val focused = focusOwner.focused
        // The IME can finish an old composition after focus has already moved to another field.
        input.imeCommit?.let { text ->
            (imeOwner ?: focused)?.textInputs?.forEach { it.onImeCommit(text) }
            imeOwner = null
        }
        input.imeComposition?.let { composition ->
            val owner = imeOwner ?: focused?.takeIf { it.textInputs.isNotEmpty() }
            imeOwner = owner
            owner?.textInputs?.forEach { it.onImeComposition(composition) }
        }
        val links = focused?.textInputs ?: return
        for (i in links.indices) {
            if (input.typedText.isNotEmpty()) links[i].onTextTyped(input.typedText)
            for (command in input.editActions) links[i].onEditAction(command)
        }
    }

    /**
     * Routes this frame's keys along the focus path, then lets Tab move focus.
     *
     * Traversal runs last and only on an unconsumed Tab, so a node that wants the key for itself --
     * an editor inserting an indent -- takes it and the ring stays put.
     */
    private fun dispatchKeys(input: FrameInput) {
        val events = input.keyEvents
        for (i in events.indices) {
            val event = events[i]
            if (event.type == KeyEventType.Down && event.key == Key.Escape) {
                root.activeEscapeDismissLayer()?.onDismissRequest?.let { dismiss ->
                    dismiss()
                    event.consume()
                }
            }
            keyDispatcher.dispatch(root, event)
            keyDispatcher.handleFocusTraversal(root, event)
        }
    }

    /**
     * Turns this frame's pointer level into the events the dispatcher takes.
     *
     * Move goes first: a press that also moved should hit-test where the pointer *is*, and hover
     * has to settle before a click decides what it landed on.
     */
    private fun dispatchInput(input: FrameInput) {
        dispatcher.clearFrameModal()
        dispatchTouchInput(input)
        val x = input.pointerX
        val y = input.pointerY
        // One read per frame, shared by every pointer event it dispatches: they all happened
        // at the same instant, so they all saw the same modifiers.
        val mods = input.pointerModifiers
        if (x == FrameInput.UNKNOWN_POINTER || y == FrameInput.UNKNOWN_POINTER) {
            // The pointer left the window. Nothing to hit-test, but a held press still has to end,
            // or the node it captured keeps the pointer forever.
            if (lastPointerDown) release(lastPointerX, lastPointerY, mods)
            dispatcher.clearHover(lastPointerX, lastPointerY)
            lastPointerX = FrameInput.UNKNOWN_POINTER
            lastPointerY = FrameInput.UNKNOWN_POINTER
            return
        }

        var dispatchedMouse = false
        if (x != lastPointerX || y != lastPointerY) {
            // First move after the pointer appears has no previous position to difference against;
            // a delta measured from UNKNOWN_POINTER would be an enormous jump on the first frame.
            val known = lastPointerX != FrameInput.UNKNOWN_POINTER
            dispatcher.dispatch(
                root,
                PointerEvent(PointerEventType.Move, modifiers = mods),
                x,
                y,
                dx = if (known) x - lastPointerX else 0,
                dy = if (known) y - lastPointerY else 0,
            )
            dispatchedMouse = true
        }
        if (input.pointerPressed || (input.pointerDown && !lastPointerDown)) {
            dispatcher.dispatch(root, PointerEvent(PointerEventType.Press, modifiers = mods), x, y)
            dispatchedMouse = true
        }
        // After the primary press so a context menu opening on this frame is not immediately
        // dismissed by a primary press that also arrived, and before Release for the same reason.
        if (input.secondaryPointerPressed) {
            dispatcher.dispatch(root, PointerEvent(PointerEventType.SecondaryPress, modifiers = mods), x, y)
            dispatchedMouse = true
        }
        if (input.pointerDown) dispatcher.advanceTime(root, x, y, input.deltaSeconds)
        if (input.pointerReleased || (!input.pointerDown && lastPointerDown)) {
            release(x, y, mods)
            dispatchedMouse = true
        }
        if (input.scrollDeltaY != 0f) {
            scrollConsumed =
                dispatcher.dispatch(root, PointerEvent(PointerEventType.Wheel, input.scrollDeltaY, modifiers = mods), x, y)
            dispatchedMouse = true
        }
        if (!dispatchedMouse) {
            dispatcher.refreshHover(root, x, y)
        }

        lastPointerDown = input.pointerDown
        lastPointerX = x
        lastPointerY = y
    }

    /** Routes every active touch independently; the mouse remains pointer id zero. */
    private fun dispatchTouchInput(input: FrameInput) {
        if (input.pointers.isEmpty() && touchPointers.isEmpty()) return
        val mods = input.pointerModifiers
        seenTouchPointers.clear()
        for (touch in input.pointers) {
            require(touch.pointerId != 0L) { "PointerFrame id 0 is reserved for FrameInput's mouse pointer." }
            require(seenTouchPointers.add(touch.pointerId)) { "FrameInput contains duplicate pointer id ${touch.pointerId}." }
            val previous = touchPointers[touch.pointerId]
            if (previous != null && (previous.x != touch.x || previous.y != touch.y)) {
                dispatcher.dispatch(
                    root,
                    PointerEvent(PointerEventType.Move, pointerId = touch.pointerId, modifiers = mods),
                    touch.x,
                    touch.y,
                    dx = touch.x - previous.x,
                    dy = touch.y - previous.y,
                )
            }
            if (touch.pressed || (touch.down && previous?.down != true)) {
                dispatcher.dispatch(root, PointerEvent(PointerEventType.Press, pointerId = touch.pointerId, modifiers = mods), touch.x, touch.y)
            }
            if (touch.down) dispatcher.advanceTime(root, touch.x, touch.y, input.deltaSeconds, touch.pointerId)
            if (touch.released || (!touch.down && previous?.down == true)) {
                dispatcher.dispatch(root, PointerEvent(PointerEventType.Release, pointerId = touch.pointerId, modifiers = mods), touch.x, touch.y)
            }
            if (touch.down) touchPointers[touch.pointerId] = touch else touchPointers.remove(touch.pointerId)
        }
        // A platform normally includes every active contact. If one vanishes unexpectedly, release
        // its capture at the last known position rather than stranding a drag indefinitely.
        disappearedTouchPointers.clear()
        for ((pointerId, touch) in touchPointers) {
            if (pointerId !in seenTouchPointers) disappearedTouchPointers += touch
        }
        for (touch in disappearedTouchPointers) {
            dispatcher.dispatch(root, PointerEvent(PointerEventType.Release, pointerId = touch.pointerId, modifiers = mods), touch.x, touch.y)
            touchPointers.remove(touch.pointerId)
        }
    }

    private fun release(x: Int, y: Int, modifiers: PointerModifiers) {
        dispatcher.dispatch(root, PointerEvent(PointerEventType.Release, modifiers = modifiers), x, y)
        lastPointerDown = false
    }
}

/**
 * Fills the viewport and stacks its children at the origin.
 *
 * The root is the one node whose size is dictated rather than measured -- it is the window. Children
 * get the viewport's constraints loosened, so a child may be smaller but never has to be.
 */
private val PlaceNothing: PlacementScope.() -> Unit = {}

private object RootMeasurePolicy : MeasurePolicy {
    override fun MeasureScope.measure(
        measurables: List<Measurable>,
        constraints: Constraints,
    ): MeasureResult {
        val count = measurables.size
        val childConstraints = Constraints.of(0, constraints.maxWidth, 0, constraints.maxHeight)
        return when (count) {
            0 -> layout(constraints.maxWidth, constraints.maxHeight, place = PlaceNothing)
            1 -> {
                val single = measurables[0].measure(childConstraints)
                layoutSingle(constraints.maxWidth, constraints.maxHeight, single, 0, 0, relative = false)
            }
            else -> {
                val placements = placementBuffer(count)
                for (i in 0 until count) {
                    placements.setPlaceable(i, measurables[i].measure(childConstraints))
                    placements.setAbsolute(i, 0, 0)
                }
                layout(constraints.maxWidth, constraints.maxHeight, placements)
            }
        }
    }
}
