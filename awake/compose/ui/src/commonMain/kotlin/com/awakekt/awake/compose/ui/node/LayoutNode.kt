/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.ui.node

import com.awakekt.awake.compose.runtime.ReadOwner
import com.awakekt.awake.compose.runtime.RememberHolder
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.ModifierNodeElement
import com.awakekt.awake.compose.ui.layout.AlignmentLine
import com.awakekt.awake.compose.ui.layout.IntrinsicMeasurable
import com.awakekt.awake.compose.ui.layout.LayerPositionProvider
import com.awakekt.awake.compose.ui.layout.LayoutPasses
import com.awakekt.awake.compose.ui.layout.LayoutStats
import com.awakekt.awake.compose.ui.layout.Measurable
import com.awakekt.awake.compose.ui.layout.MeasurePolicy
import com.awakekt.awake.compose.ui.layout.MeasureResult
import com.awakekt.awake.compose.ui.layout.MeasureScope
import com.awakekt.awake.compose.ui.layout.Placeable
import com.awakekt.awake.compose.ui.layout.PlacementBuffer
import com.awakekt.awake.compose.ui.layout.PlacementScope
import com.awakekt.awake.compose.ui.layout.onPlaced
import com.awakekt.awake.compose.ui.unit.Constraints
import com.awakekt.awake.core.input.CursorImage
import com.awakekt.awake.core.input.PointerCursor

/**
 * One node of the retained layout tree: a [MeasurePolicy], a [Modifier] chain, its children, and
 * the size and position the last layout pass gave it.
 *
 * The node is its own [Placeable], so measuring a child hands the parent the child itself rather
 * than a wrapper. The chain's own placeables and scopes are built when [modifier] changes, never
 * per pass, so measuring allocates nothing here.
 *
 * @property measurePolicy The policy that measures and places this node's [children].
 * @param density Pixels per dp for this node's measure scopes and drawing.
 * @param fontScale Extra multiplier on sp text sizes, applied on top of [density].
 * @param layoutDirection Direction used to resolve start and end placement inside this node.
 */
class LayoutNode(
    var measurePolicy: MeasurePolicy,
    density: Float = 1f,
    fontScale: Float = 1f,
    layoutDirection: com.awakekt.awake.compose.ui.unit.LayoutDirection =
        com.awakekt.awake.compose.ui.unit.LayoutDirection.Ltr,
) : Placeable(),
    Measurable,
    RememberHolder {

    /** Pixels per dp for this node's measure scopes and drawing. */
    var density: Float = density
        set(value) {
            if (field != value) {
                field = value
                drawVersion += 1
            }
        }

    /** Extra multiplier on sp text sizes, applied on top of [density]. */
    var fontScale: Float = fontScale
        set(value) {
            if (field != value) {
                field = value
                drawVersion += 1
            }
        }

    /** Direction used to resolve start and end placement inside this node. */
    var layoutDirection: com.awakekt.awake.compose.ui.unit.LayoutDirection = layoutDirection
        set(value) {
            if (field != value) {
                field = value
                drawVersion += 1
            }
        }

    /**
     * Incremented whenever this node's draw-relevant structure changes (chain rebuild, changed
     * draw-modifier element, child list mutation, or density/font-scale/layout-direction change)
     * so retained draw can replay unchanged subtrees across composed frames.
     */
    internal var drawVersion: Int = 0

    /** The node whose [children] or [layers] holds this one, or `null` for a root or detached node. */
    var parent: LayoutNode? = null
        internal set

    /** Children this node's [measurePolicy] lays out. */
    val children: NodeChildren = NodeChildren(this)

    /**
     * True when [children] is projected from a [com.awakekt.awake.compose.ui.layout.SubcomposeLayoutState]
     * during measurement rather than reconciled by the enclosing [LayoutNodeApplier]: the
     * subcompositions own those children's lifecycle and `remember` slots, so the outer applier
     * neither counts nor disposes them.
     */
    internal var subcomposedChildren: Boolean = false

    /** Backing storage for `remember` slots declared in this node's content. */
    private val _rememberSlots: MutableList<Any?> = ArrayList()

    /** `remember` slots declared in this node's content. Created once with the node, never per pass. */
    override val rememberSlots: List<Any?> get() = _rememberSlots

    /**
     * Overlays declared inside this node -- popup, dialog, tooltip.
     *
     * Separate from [children] because a layer is measured against the viewport, not against this
     * node's constraints, so the policy must never see it. It stays attached here rather than
     * hoisted to the root because an anchored popup anchors to the node that declared it. See
     * `docs/reference/compose-engine/07-overlay-layering.md`.
     */
    val layers: NodeChildren = NodeChildren(this)

    /** Total overlay layer nodes declared in [layers] and all descendant subtrees. */
    internal var subtreeLayerCount: Int = 0
        private set

    internal fun adjustSubtreeLayerCount(delta: Int) {
        if (delta == 0) return
        var cursor: LayoutNode? = this
        while (cursor != null) {
            cursor.subtreeLayerCount += delta
            cursor = cursor.parent
        }
    }

    /**
     * True for a layer that captures focus: a dialog, or a menu that should not let Tab escape it.
     *
     * Set by `Layer(modal = true)` rather than inferred from [LayerKind], because modality is a
     * property of the individual overlay -- a tooltip is never modal, but a popup may or may not be,
     * and guessing from the kind would be wrong half the time.
     */
    var isModal: Boolean = false

    /**
     * The pointer dispatch that last found a layer among this node's descendants, or 0: the hit
     * walk skips a subtree whose stamp isn't the current dispatch's, as it holds no layer to find.
     */
    internal var layerStamp: Int = 0

    /** A popup-level dismissal request, derived from the last placed tree during input dispatch. */
    var onDismissRequest: (() -> Unit)? = null

    /** Whether a press outside this layer invokes [onDismissRequest] instead of reaching the page. */
    var dismissOnOutsideClick: Boolean = false

    /** Whether Escape asks this layer to close. See `Layer`. */
    internal var dismissOnEscape: Boolean = false

    /** Optional viewport-aware placement supplied by [com.awakekt.awake.compose.ui.layout.Layer]. */
    var layerPositionProvider: LayerPositionProvider? = null

    /** Identity for reconciliation: what this node declared itself as, and any explicit `key(...)`. */
    var nodeType: Any? = null
        internal set

    /** The explicit `key(...)` this node was declared under, or `null` when it has none. */
    var nodeKey: Any? = null
        internal set

    private var appliedModifier: Modifier = Modifier

    var modifier: Modifier
        get() = appliedModifier
        set(value) {
            if (value === appliedModifier) return
            appliedModifier = value
            if (!chainInPlace.update(value)) rebuildChain()
        }

    /** Re-sets a modifier of the same shape without rebuilding the chain; see [ModifierChainInPlace]. */
    private val chainInPlace = ModifierChainInPlace(this)

    /** Full chain rebuilds, for the gate that a modifier of the same shape keeps its chain. */
    internal var chainRebuilds: Int = 0
        private set

    /** Derived from the [ParentDataModifierNode]s in [modifier] -- `weight()`, `align()`. */
    override var parentData: Any? = null
        internal set

    /** Position in the tree's coordinate space, resolved by [resolveAbsolutePositions]. */
    var absoluteX: Int = 0
        private set

    /** Vertical counterpart of [absoluteX]. */
    var absoluteY: Int = 0
        private set

    /** Visual drawing layer order relative to siblings. */
    var zIndex: Float = 0f
        internal set

    /**
     * Where this node's content actually landed, after every layout link's own placement.
     *
     * Equal to [absoluteX]/[absoluteY] for most nodes and inset for a padded one, but a
     * `Modifier.offset` places its content *outside* the box the parent gave it -- so the two
     * genuinely disagree, and hit-testing has to know about both or an offset node is unreachable
     * at every point on screen. See [contains].
     */
    var contentAbsoluteX: Int = 0
        private set

    /** Vertical counterpart of [contentAbsoluteX]. */
    var contentAbsoluteY: Int = 0
        private set

    private var links: Array<ChainLink> = emptyArray()
    internal val retainedModifierNodes = ArrayList<RetainedModifierNode?>()

    private val layoutModifiers = ArrayList<LayoutModifierNode>()
    private val drawNodes = ArrayList<DrawModifierNode>()
    private val pointerNodes = ArrayList<PointerInputNode>()
    private val semanticsNodes = ArrayList<SemanticsModifierNode>()
    private val placedNodes = ArrayList<OnPlacedModifierNode>()
    private val focusNodes = ArrayList<FocusTargetNode>()
    private val focusPropertiesNodes = ArrayList<FocusPropertiesNode>()
    private val focusRequestScratch = ArrayList<FocusRequestNode>()
    private val scrollNodes = ArrayList<ScrollableNode>()
    private val nestedScrollNodes =
        ArrayList<com.awakekt.awake.compose.ui.input.nestedscroll.NestedScrollConnection>()
    private val textInputNodes = ArrayList<TextInputNode>()
    private val keyInputNodes = ArrayList<KeyInputNode>()
    private val drawDepthScratch = ArrayList<Int>()
    private val pointerDepthScratch = ArrayList<Int>()

    // Made on the first focus or scroll link, not per node: most nodes have neither, and a node
    // is built per element per frame, so two lists each was a measurable share of the allocation.
    private var focusDepthScratch: ArrayList<Int>? = null
    private var scrollDepthScratch: ArrayList<Int>? = null

    // The four link lists below are the node's own scratch lists, published rather than copied.
    // Copying cost four ArrayLists per node per frame. The contract that makes it safe is the frame
    // order: they are refilled during reconcile and read during layout, paint and input dispatch,
    // never across a reconcile. Same tradeoff the reused MeasureResult already carries -- do not
    // retain one past a pass.

    /** Draw links, outermost first. Rebuilt with the chain, never per frame. */
    internal var drawModifiers: List<DrawModifierNode> = emptyList()
        private set

    /**
     * How many layout links sit outside each draw link, index-aligned with [drawModifiers].
     *
     * Inset walks from the outside in, so a draw modifier painted after two layout links paints into
     * what link 2 measured and where link 2 placed it. Rebuilt alongside [drawModifiers].
     */
    internal var drawDepths: IntArray = EMPTY_DEPTHS
        private set

    /** What this subtree drew in the last paint, for `ComposeHost.retainUnchangedDraw`; null until then. */
    internal var retainedDraw: com.awakekt.awake.compose.ui.graphics.RetainedDrawRecord? = null

    /** Pointer links, outermost first. Rebuilt with the chain, never per frame. */
    internal var pointerInputs: List<PointerInputNode> = emptyList()
        private set

    /**
     * How many layout links sit outside each pointer link, index-aligned with [pointerInputs].
     *
     * Inset walks like [drawDepths]: a pointer handler attached to an offset element must hit-test
     * against where the offset moved it, not where the node sat before the offset.
     */
    internal var pointerDepths: IntArray = EMPTY_DEPTHS
        private set

    /**
     * How many layout links sit outside each focus link, index-aligned with [focusTargets].
     *
     * Like [pointerDepths]: a focus target after an offset is under the pointer where the offset
     * moved it, not where the node sat before.
     */
    internal var focusDepths: IntArray = EMPTY_DEPTHS
        private set

    /** How many layout links sit outside each scroll link, index-aligned with [scrollables]. */
    internal var scrollDepths: IntArray = EMPTY_DEPTHS
        private set

    /**
     * Widest [PointerInputNode.hitMarginPx] among [pointerInputs], for the hit-test walk's own gate.
     *
     * The gate rejects a point outside the node before any link is offered it, so a link that
     * accepts a margin its node does not know about would never be reached.
     */
    internal var maxPointerHitMargin: Int = 0

    /** Semantics links, outermost first. Rebuilt with the chain, never per frame. */
    internal var semanticsModifiers: List<SemanticsModifierNode> = emptyList()
        private set

    /** Focus links, outermost first. Rebuilt with the chain, never per frame. */
    internal var focusTargets: List<FocusTargetNode> = emptyList()
        private set

    /** Focus policy links, outermost first. Rebuilt with the modifier chain. */
    internal var focusProperties: List<FocusPropertiesNode> = emptyList()
        private set

    /** Queued-focus links, outermost first. Rebuilt with the modifier chain. */
    internal var focusRequestNodes: List<FocusRequestNode> = emptyList()
        private set

    /** Scroll links, outermost first. Rebuilt with the chain, never per frame. */
    internal var scrollables: List<ScrollableNode> = emptyList()
        private set

    /** Nested scroll connections attached to this node. */
    internal var nestedScrollConnections:
        List<com.awakekt.awake.compose.ui.input.nestedscroll.NestedScrollConnection> = emptyList()
        private set

    /** Text-input links, outermost first. Rebuilt with the chain, never per frame. */
    internal var textInputs: List<TextInputNode> = emptyList()

    /** The cursor this node asks for while hovered, or null when it does not care. */
    internal var pointerCursor: PointerCursor? = null

    /**
     * The cursor image this node asks for while hovered, or null. Exclusive with [pointerCursor]: a
     * node makes one request, the last in its modifier chain, and an image request clears a shape one.
     */
    internal var pointerCursorImage: CursorImage? = null

    /** How many layout links sit outside the link that asked for [pointerCursor] or [pointerCursorImage], as [pointerDepths] counts them. */
    internal var pointerCursorDepth: Int = 0

    /** Key handlers on this node, in chain order. Routed by focus -- see [KeyInputNode]. */
    internal var keyInputs: List<KeyInputNode> = emptyList()
        private set

    private var outermost: Placeable? = null

    private val contentScope = NodeMeasureScope()
    private val contentPlaceable = ModifierPlaceable()

    private val contentMeasurable = object : Measurable {
        override val parentData: Any? get() = this@LayoutNode.parentData

        // The policy answers for its own children, which is what makes a Column sum heights where
        // a Box maxes them.
        override fun minIntrinsicWidth(height: Int) =
            with(measurePolicy) { contentScope.minIntrinsicWidth(children.asList(), height) }

        override fun maxIntrinsicWidth(height: Int) =
            with(measurePolicy) { contentScope.maxIntrinsicWidth(children.asList(), height) }

        override fun minIntrinsicHeight(width: Int) =
            with(measurePolicy) { contentScope.minIntrinsicHeight(children.asList(), width) }

        override fun maxIntrinsicHeight(width: Int) =
            with(measurePolicy) { contentScope.maxIntrinsicHeight(children.asList(), width) }

        override fun measure(constraints: Constraints): Placeable {
            val result = with(measurePolicy) { contentScope.measure(children.asList(), constraints) }
            contentPlaceable.update(result)
            return contentPlaceable
        }
    }

    override fun minIntrinsicWidth(height: Int): Int = intrinsic { minIntrinsicWidth(height) }

    override fun maxIntrinsicWidth(height: Int): Int = intrinsic { maxIntrinsicWidth(height) }

    override fun minIntrinsicHeight(width: Int): Int = intrinsic { minIntrinsicHeight(width) }

    override fun maxIntrinsicHeight(width: Int): Int = intrinsic { maxIntrinsicHeight(width) }

    /** Enters the chain at its outermost link, or the policy directly when there is none. */
    private inline fun intrinsic(query: IntrinsicMeasurable.() -> Int): Int {
        LayoutStats.recordIntrinsicQuery()
        return if (links.isEmpty()) contentMeasurable.query() else links[0].query()
    }

    override fun measure(constraints: Constraints): Placeable {
        LayoutStats.nodeMeasures++
        // Who reads, for a host explaining why it measured (#1512); untouched while none does.
        val explaining = ReadOwner.wanted
        val enclosingOwner = if (explaining) ReadOwner.current.also { ReadOwner.current = this } else null
        val outer = try {
            if (links.isEmpty()) contentMeasurable.measure(constraints) else links[0].measure(constraints)
        } finally {
            if (explaining) ReadOwner.current = enclosingOwner
        }
        outermost = outer
        setMeasuredSize(outer.width, outer.height)
        return this
    }

    override operator fun get(alignmentLine: AlignmentLine): Int =
        outermost?.get(alignmentLine) ?: AlignmentLine.Unspecified

    /** The layout pass that last placed this node, compared by [placesChild]. */
    internal var placedPass: Int = 0
        private set

    /** Runs the placement the chain and the policy deferred. */
    override fun onPlaced() {
        placedPass = LayoutPasses.current
        outermost?.placeAt(0, 0)
    }

    /**
     * Whether this node's placement placed [child] in the pass that placed this node (#1512).
     *
     * A layout may leave a child unplaced, as a world anchor leaves one that is off screen. An
     * unplaced child keeps the size and position of the pass that last placed it, but nothing that
     * walks the tree after layout reads them: it is not positioned, drawn, hit, focused or announced,
     * and its layers are not laid out. A parent places its children while it is itself being placed,
     * so a placed child carries the same pass as its parent.
     */
    internal fun placesChild(child: LayoutNode): Boolean = child.placedPass == placedPass

    /**
     * Whether this node was placed in the layout pass that placed its parent, so it is drawn, hit
     * and announced; a layout may leave a child unplaced for a frame (#1512). A root is placed once
     * any layout has placed it.
     */
    val isPlaced: Boolean get() = parent?.placesChild(this) ?: (placedPass != 0)

    /**
     * Turns the relative positions placement produced into tree-space coordinates.
     *
     * Separate from placement on purpose: a policy positions children relative to itself and never
     * needs to know where it sits, which is what lets a subtree be measured and placed in isolation.
     */
    fun resolveAbsolutePositions(parentAbsoluteX: Int = 0, parentAbsoluteY: Int = 0) {
        resolveAbsolutePositions(parentAbsoluteX, parentAbsoluteY, includeLayers = true)
    }

    internal fun resolveAbsolutePositions(parentAbsoluteX: Int, parentAbsoluteY: Int, includeLayers: Boolean) {
        absoluteX = parentAbsoluteX + x
        absoluteY = parentAbsoluteY + y
        // Children are placed relative to the content box, which the chain may have inset -- a
        // padding link offsets everything inside it.
        var contentX = absoluteX
        var contentY = absoluteY
        for (i in links.indices) {
            contentX += links[i].placeable.x
            contentY += links[i].placeable.y
        }
        contentX += contentPlaceable.x
        contentY += contentPlaceable.y
        contentAbsoluteX = contentX
        contentAbsoluteY = contentY
        for (i in placedNodes.indices) {
            placedNodes[i].onPlaced(absoluteX, absoluteY, width, height)
        }
        for (i in 0 until children.size) {
            val child = children[i]
            if (placesChild(child)) child.resolveAbsolutePositions(contentX, contentY, includeLayers)
        }
        if (includeLayers) {
            // Layers resolve against this node too -- an anchored popup needs its declaring node's
            // position -- but their size comes from the viewport, not from this node's constraints.
            for (i in 0 until layers.size) {
                layers[i].resolveAbsolutePositions(absoluteX, absoluteY, includeLayers = true)
            }
        }
    }

    /**
     * The rect a draw link at [depth] layout links deep should paint into.
     *
     * Walks inward one layout link at a time, taking the offset each link placed its content at and
     * the size that content reported. Writes into [out] rather than returning, because painting runs
     * per link per node per frame.
     */
    internal fun drawBoundsAt(depth: Int, out: IntArray) {
        var dx = 0
        var dy = 0
        var w = width
        var h = height
        for (i in 1..depth) {
            val inner = if (i < links.size) links[i].placeable else contentPlaceable
            dx += inner.x
            dy += inner.y
            w = inner.width
            h = inner.height
        }
        out[0] = dx
        out[1] = dy
        out[2] = w
        out[3] = h
    }

    private fun rebuildChain() {
        chainRebuilds += 1
        // Cleared and refilled rather than reallocated: rebuildChain runs per node per frame and
        // is never reentrant, so one set of scratch lists per node is safe and four fewer objects.
        layoutModifiers.clear()
        drawNodes.clear()
        pointerNodes.clear()
        semanticsNodes.clear()
        placedNodes.clear()
        focusNodes.clear()
        focusPropertiesNodes.clear()
        focusRequestScratch.clear()
        scrollNodes.clear()
        nestedScrollNodes.clear()
        textInputNodes.clear()
        keyInputNodes.clear()
        drawDepthScratch.clear()
        pointerDepthScratch.clear()
        focusDepthScratch.clearIfMade()
        scrollDepthScratch.clearIfMade()
        var data: Any? = null
        var cursorRequest: PointerCursor? = null
        // Not a local: the fold's lambda would capture a local it assigns in a heap box, one per
        // node per frame, which the node graph canvas's allocation ratchet counted.
        pointerCursorDepth = 0
        pointerCursorImage = null
        var nodeZIndex = 0f
        var modifierIndex = 0
        modifier.foldIn(Unit) { _, declaredElement ->
            val element = retainModifierNode(modifierIndex, declaredElement)
            modifierIndex += 1
            // Captured before adding `element` itself: `drawDepths` documents "how many layout
            // links sit OUTSIDE each draw link", so a node that is both (ScrollNode: it clips its
            // own viewport) must not count its own layout link as one of the links outside it --
            // that walked drawBoundsAt one step too far in, landing on what IT placed (its
            // unbounded-height content) instead of what it itself measured as (the viewport).
            val layoutModifiersOutside = layoutModifiers.size
            if (element is LayoutModifierNode) layoutModifiers += element
            if (element is DrawModifierNode) {
                drawNodes += element
                drawDepthScratch += layoutModifiersOutside
            }
            if (element is PointerInputNode) {
                pointerNodes += element
                pointerDepthScratch += layoutModifiers.size
            }
            if (element is SemanticsModifierNode) semanticsNodes += element
            if (element is OnPlacedModifierNode) placedNodes += element
            if (element is FocusTargetNode) {
                focusNodes += element
                focusDepthScratch = focusDepthScratch.with(layoutModifiersOutside)
            }
            if (element is FocusPropertiesNode) focusPropertiesNodes += element
            if (element is FocusRequestNode) focusRequestScratch += element
            if (element is ScrollableNode) {
                scrollNodes += element
                scrollDepthScratch = scrollDepthScratch.with(layoutModifiersOutside)
            }
            if (element is com.awakekt.awake.compose.ui.input.nestedscroll.NestedScrollNode) {
                element.onAttachedTo(this)
                nestedScrollNodes += element.connection
            }
            if (element is TextInputNode) textInputNodes += element
            if (element is KeyInputNode) keyInputNodes += element
            if (element is ZIndexModifierNode) nodeZIndex = element.modifyZIndex(nodeZIndex)
            cursorRequest = element.cursorOrKeep(cursorRequest)
            pointerCursorImage = element.cursorImageOrKeep(pointerCursorImage)
            pointerCursorDepth = element.cursorDepthOrKeep(pointerCursorDepth, layoutModifiersOutside)
            if (element is NodeAttachedModifierNode) element.onAttachedTo(this)
            if (element is ParentDataModifierNode) data = element.modifyParentData(data)
        }
        while (retainedModifierNodes.size > modifierIndex) {
            retainedModifierNodes.removeAt(retainedModifierNodes.lastIndex)?.node?.detach()
        }
        val zChanged = zIndex != nodeZIndex
        zIndex = nodeZIndex
        parentData = data
        drawModifiers = drawNodes
        drawDepths = drawDepthScratch.snapshotInto(drawDepths)
        pointerInputs = pointerNodes
        pointerDepths = pointerDepthScratch.snapshotInto(pointerDepths)
        maxPointerHitMargin = pointerNodes.maxOfOrNull { it.hitMarginPx } ?: 0
        semanticsModifiers = semanticsNodes
        focusTargets = focusNodes
        focusDepths = focusDepthScratch.snapshotIntoOrEmpty(focusDepths)
        focusProperties = focusPropertiesNodes
        focusRequestNodes = focusRequestScratch
        scrollables = scrollNodes
        scrollDepths = scrollDepthScratch.snapshotIntoOrEmpty(scrollDepths)
        nestedScrollConnections = nestedScrollNodes
        textInputs = textInputNodes
        pointerCursor = cursorRequest
        keyInputs = keyInputNodes
        if (zChanged) parent?.markDrawDirty()
        drawVersion += 1
        // A chain of the same length is re-pointed rather than rebuilt. The modifier objects are
        // new every frame -- nothing memoizes them until Stage 2's `remember` -- and rebuilding
        // meant a ChainLink, a placeable, a scope and a result object per link per node per frame.
        // That was 83% of the frame's allocation.
        if (links.size == layoutModifiers.size) {
            for (i in links.indices) links[i].node = layoutModifiers[i]
        } else {
            links = Array(layoutModifiers.size) { ChainLink(it, layoutModifiers[it]) }
        }
    }

    /** Updates the retained node at one chain position and returns the link consumers should see. */
    private fun retainModifierNode(index: Int, element: Modifier.Element): Any {
        val nodeElement = element as? ModifierNodeElement<*>
        val previous = retainedModifierNodes.getOrNull(index)
        if (nodeElement == null) {
            previous?.node?.detach()
            if (index < retainedModifierNodes.size) retainedModifierNodes[index] = null else retainedModifierNodes += null
            return element
        }
        if (previous != null && previous.elementClass.isInstance(element)) {
            previous.lastElement = element
            nodeElement.updateUnchecked(previous.node)
            return previous.node
        }
        previous?.node?.detach()
        val node = nodeElement.create()
        nodeElement.updateUnchecked(node)
        node.attachTo(this)
        val retained = RetainedModifierNode(element::class, node, element)
        if (index < retainedModifierNodes.size) retainedModifierNodes[index] = retained else retainedModifierNodes += retained
        return node
    }

    internal class RetainedModifierNode(
        val elementClass: kotlin.reflect.KClass<out Modifier.Element>,
        val node: Modifier.Node,
        var lastElement: Modifier.Element,
    )

    internal fun dispose() {
        if (subcomposedChildren) children.clearWithoutDispose() else children.clear()
        layers.clear()
        contentScope.clearPlacements()
        for (link in links) link.clearPlacements()
        for (entry in retainedModifierNodes) entry?.node?.detach()
        retainedModifierNodes.clear()
        retainedDraw = null
        appliedModifier = Modifier
    }

    /**
     * One link of the modifier chain, presented to the link outside it as a [Measurable].
     *
     * Each link owns its own scope, because [NodeMeasureScope.layout] hands back a reused result
     * object -- sharing one across links would have every link overwrite the previous one's size.
     */
    private inner class ChainLink(
        private val index: Int,
        var node: LayoutModifierNode,
    ) : Measurable {
        val placeable = ModifierPlaceable()
        private val scope = NodeMeasureScope()

        fun clearPlacements() {
            scope.clearPlacements()
        }

        override val parentData: Any? get() = this@LayoutNode.parentData

        private val inner: Measurable
            get() = if (index + 1 < links.size) links[index + 1] else contentMeasurable

        override fun minIntrinsicWidth(height: Int) =
            with(node) { scope.minIntrinsicWidth(inner, height) }

        override fun maxIntrinsicWidth(height: Int) =
            with(node) { scope.maxIntrinsicWidth(inner, height) }

        override fun minIntrinsicHeight(width: Int) =
            with(node) { scope.minIntrinsicHeight(inner, width) }

        override fun maxIntrinsicHeight(width: Int) =
            with(node) { scope.maxIntrinsicHeight(inner, width) }

        override fun measure(constraints: Constraints): Placeable {
            val inner: Measurable =
                if (index + 1 < links.size) links[index + 1] else contentMeasurable
            placeable.update(with(node) { scope.measure(inner, constraints) })
            return placeable
        }
    }

    private inner class NodeMeasureScope :
        MeasureScope,
        PlacementScope {
        override val density: Float get() = this@LayoutNode.density
        override val fontScale: Float get() = this@LayoutNode.fontScale
        override val layoutDirection: com.awakekt.awake.compose.ui.unit.LayoutDirection
            get() = this@LayoutNode.layoutDirection
        override val parentLayoutDirection: com.awakekt.awake.compose.ui.unit.LayoutDirection
            get() = this@LayoutNode.layoutDirection
        override val parentWidth: Int get() = result.width

        // Reused across passes -- `layout()` is called once per scope per pass, and a fresh result
        // object each time would be one allocation per link per node per frame.
        private val result = MutableMeasureResult()
        private var buffer: PlacementBuffer? = null
        private var single: SinglePlacer? = null

        override fun placementBuffer(count: Int): PlacementBuffer {
            val existing = buffer ?: PlacementBuffer().also { buffer = it }
            existing.prepare(count)
            return existing
        }

        @Suppress("LongParameterList")
        override fun layoutSingle(
            width: Int,
            height: Int,
            placeable: Placeable,
            x: Int,
            y: Int,
            relative: Boolean,
            alignmentLines: Map<AlignmentLine, Int>,
        ): MeasureResult {
            val placer = single ?: SinglePlacer().also { single = it }
            placer.placeable = placeable
            placer.x = x
            placer.y = y
            placer.relative = relative
            return layout(width, height, alignmentLines, placer.block)
        }

        fun clearPlacements() {
            buffer?.clear()
            single?.placeable = null
        }

        override fun layout(
            width: Int,
            height: Int,
            alignmentLines: Map<AlignmentLine, Int>,
            place: PlacementScope.() -> Unit,
        ): MeasureResult = result.apply {
            this.width = width
            this.height = height
            this.alignmentLines = alignmentLines
            this.place = place
            this.scope = this@NodeMeasureScope
        }
    }

    private class SinglePlacer {
        var placeable: Placeable? = null
        var x: Int = 0
        var y: Int = 0
        var relative: Boolean = false
        val block: PlacementScope.() -> Unit = {
            val target = placeable
            if (target != null) {
                if (relative) target.placeRelativeAt(x, y) else target.placeAbsoluteAt(x, y)
            }
        }
    }

    private class MutableMeasureResult : MeasureResult {
        override var width: Int = 0
        override var height: Int = 0
        override var alignmentLines: Map<AlignmentLine, Int> = emptyMap()
        var place: (PlacementScope.() -> Unit)? = null
        var scope: PlacementScope? = null

        override fun placeChildren() {
            val block = place ?: return
            val placementScope = scope ?: return
            placementScope.block()
        }
    }

    private class ModifierPlaceable : Placeable() {
        private var result: MeasureResult? = null

        fun update(result: MeasureResult) {
            this.result = result
            setMeasuredSize(result.width, result.height)
        }

        override fun onPlaced() {
            result?.placeChildren()
        }

        override operator fun get(alignmentLine: AlignmentLine): Int =
            result?.alignmentLines?.get(alignmentLine) ?: AlignmentLine.Unspecified
    }
}

private val EMPTY_DEPTHS = IntArray(0)

/**
 * Copies into [existing] when it is already the right length, allocating only when the shape changed.
 *
 * `toIntArray()` here cost a fresh array per node per frame -- the same trap the chain links avoid by
 * being re-pointed rather than rebuilt.
 */
private fun List<Int>.snapshotInto(existing: IntArray): IntArray {
    if (isEmpty()) return EMPTY_DEPTHS
    val target = if (existing.size == size) existing else IntArray(size)
    for (i in indices) target[i] = this[i]
    return target
}

private fun ArrayList<Int>?.clearIfMade() {
    this?.clear()
}

private fun ArrayList<Int>?.with(depth: Int): ArrayList<Int> = (this ?: ArrayList()).also { it += depth }

private fun List<Int>?.snapshotIntoOrEmpty(existing: IntArray): IntArray =
    if (this == null) EMPTY_DEPTHS else snapshotInto(existing)

/**
 * This element's cursor request, or [current] when it makes none.
 *
 * Top-level rather than a member: `rebuildChain` was already at detekt's cyclomatic ceiling and one
 * more branch tipped it over, and `LayoutNode` was at its function ceiling too. Both limits stay
 * doing their job instead of being raised for a two-line classification.
 */
internal fun Any.cursorOrKeep(current: PointerCursor?): PointerCursor? = when (this) {
    is PointerCursorNode -> cursor
    is PointerCursorImageNode -> null // A later image request replaces an earlier shape one.
    else -> current
}

/** This element's cursor image request, or [current] when it makes none; a shape request clears it. */
internal fun Any.cursorImageOrKeep(current: CursorImage?): CursorImage? = when (this) {
    is PointerCursorImageNode -> cursorImage
    is PointerCursorNode -> null
    else -> current
}

/** The layout links outside this element's cursor or cursor image request, or [current] when it makes none. */
internal fun Any.cursorDepthOrKeep(current: Int, outside: Int): Int =
    if (this is PointerCursorNode || this is PointerCursorImageNode) outside else current

/** Marks [LayoutNode.drawVersion] dirty without adding another member to [LayoutNode]. */
internal fun LayoutNode.markDrawDirty() {
    drawVersion += 1
}
