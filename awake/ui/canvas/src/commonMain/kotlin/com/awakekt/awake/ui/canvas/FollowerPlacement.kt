/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.canvas

import com.awakekt.awake.compose.runtime.PolledState
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.ModifierNodeElement
import com.awakekt.awake.compose.ui.graphics.drawscope.DrawScope
import com.awakekt.awake.compose.ui.graphics.drawscope.withTranslationAndAlpha
import com.awakekt.awake.compose.ui.layout.Measurable
import com.awakekt.awake.compose.ui.layout.MeasureResult
import com.awakekt.awake.compose.ui.layout.MeasureScope
import com.awakekt.awake.compose.ui.layout.Placeable
import com.awakekt.awake.compose.ui.layout.PlacementScope
import com.awakekt.awake.compose.ui.node.DrawModifierNode
import com.awakekt.awake.compose.ui.node.LayoutModifierNode
import com.awakekt.awake.compose.ui.platform.FrameClock
import com.awakekt.awake.compose.ui.unit.Constraints
import com.awakekt.awake.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// Followers are planned while placing, not while composing (#1512): a node that moves moves its
// follower in placement alone, so a host that skips unchanged composition and measure places and
// draws it without composing or measuring anything. Composition runs again, in the same frame, only
// for what it holds: which followers are drawn, and each one's size, scale, density and pin, by
// [FollowerPlans.composeRevision].

/**
 * Scaled canvas dimensions, density, and follower thinning limits used when planning followers.
 * Owned and updated in place by [CanvasOverlayState] so planning passes allocate nothing per frame.
 */
internal class FollowerViewport {
    var width: Float = Float.NaN
        private set
    var height: Float = Float.NaN
        private set
    var density: Float = Float.NaN
        private set
    var limits: List<CanvasFollowLimit> = emptyList()
        private set

    fun matches(width: Float, height: Float, density: Float, limits: List<CanvasFollowLimit>): Boolean {
        val sameMetrics = width == this.width && height == this.height && density == this.density
        return sameMetrics && (limits === this.limits || limits == this.limits)
    }

    fun update(width: Float, height: Float, density: Float, limits: List<CanvasFollowLimit>) {
        this.width = width
        this.height = height
        this.density = density
        this.limits = limits
    }

    fun clear() {
        width = Float.NaN
        height = Float.NaN
        density = Float.NaN
        limits = emptyList()
    }
}

/**
 * Plans every follower, then places the content: put on the box the followers are drawn in, so the
 * plans are current before any follower reads its own while it is placed.
 */
internal fun Modifier.planningFollowers(
    tree: CanvasTree,
    frameClock: FrameClock,
    viewport: FollowerViewport,
    particleClock: CanvasParticlesClock,
): Modifier = this then PlanningFollowersElement(tree, frameClock, viewport, particleClock)

private class PlanningFollowersElement(
    private val tree: CanvasTree,
    private val frameClock: FrameClock,
    private val viewport: FollowerViewport,
    private val particleClock: CanvasParticlesClock,
) : ModifierNodeElement<PlanningFollowersNode>() {
    override fun create(): PlanningFollowersNode = PlanningFollowersNode()

    override fun update(node: PlanningFollowersNode) {
        node.tree = tree
        node.frameClock = frameClock
        node.viewport = viewport
        node.particleClock = particleClock
    }

    override fun toString(): String = "planningFollowers()"
}

private class PlanningFollowersNode :
    Modifier.Node(),
    LayoutModifierNode {
    var tree: CanvasTree? = null
    var frameClock: FrameClock? = null
    var viewport: FollowerViewport? = null
    var particleClock: CanvasParticlesClock? = null
    private var placeable: Placeable? = null

    private val placeBlock: PlacementScope.() -> Unit = {
        val currentTree = tree
        val clock = frameClock
        if (currentTree != null && clock != null) {
            val currentViewport = viewport
            val particles = particleClock
            if (currentViewport != null && particles != null) {
                currentTree.planFollowersOnce(clock.frame, currentViewport, particles)
                val followers = currentTree.followers
                if (followers.composedChanged()) followers.composeRevision.value++
            }
        }
        placeable?.placeRelativeAt(0, 0)
    }

    override fun onDetach() {
        tree = null
        frameClock = null
        viewport = null
        particleClock = null
        placeable = null
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val child = measurable.measure(constraints)
        placeable = child
        return layout(child.width, child.height, place = placeBlock)
    }
}

/**
 * Plans every follower for [frame] against [viewport], and steps the emitters of followers not
 * drawn by [particleClock]; again in the same frame only when [viewport] changes, which a layout
 * that measures its content twice gives, so a frame that places, then composes, then places again
 * plans and projects each follower once.
 */
internal fun CanvasTree.planFollowersOnce(
    frame: Long,
    viewport: FollowerViewport,
    particleClock: CanvasParticlesClock,
) {
    val key = followers.plannedFor
    if (key.matches(frame, viewport)) return
    key.set(frame, viewport)
    planFollowers(viewport.width, viewport.height, viewport.density, viewport.limits)
    stepUncomposedVisibleFollowers(this, particleClock)
}

/** What the followers were last planned for: a frame and a canvas. */
internal class FollowerPlanKey {
    private var frame = -1L
    private var width = Float.NaN
    private var height = Float.NaN
    private var density = Float.NaN
    private var limits: List<CanvasFollowLimit>? = null

    fun matches(frame: Long, viewport: FollowerViewport): Boolean {
        val sameFrame = frame == this.frame && width == viewport.width && height == viewport.height
        val sameConfig = density == viewport.density && (limits === viewport.limits || limits == viewport.limits)
        return sameFrame && sameConfig
    }

    fun set(frame: Long, viewport: FollowerViewport) {
        this.frame = frame
        this.width = viewport.width
        this.height = viewport.height
        this.density = viewport.density
        this.limits = viewport.limits
    }

    fun reset() {
        frame = -1L
        width = Float.NaN
        height = Float.NaN
        density = Float.NaN
        limits = null
    }
}

/**
 * Places a follower where its [plan] puts it this frame, on whole pixels with the remainder drawn
 * as a translation, as `Modifier.offset` does, and draws it faded as the plan says.
 *
 * Uses one combined [LayoutModifierNode] + [DrawModifierNode] with a pre-allocated placement
 * delegate and [DrawScope.withTranslationAndAlpha] so moving followers allocate zero modifier
 * elements, placement closures, `ContentDrawScope` wrappers, or nested draw lambdas (#1512).
 */
internal fun Modifier.followerPlaced(plan: FollowerPlan): Modifier = this then FollowerPlacedElement(plan)

private class FollowerPlacedElement(
    private val plan: FollowerPlan,
) : ModifierNodeElement<FollowerPlacedNode>() {
    override fun create(): FollowerPlacedNode = FollowerPlacedNode(plan)

    override fun update(node: FollowerPlacedNode) {
        node.plan = plan
    }

    override fun equals(other: Any?): Boolean = this === other || (other is FollowerPlacedElement && plan === other.plan)

    override fun hashCode(): Int = plan.hashCode()

    override fun toString(): String = "followerPlaced()"
}

private class FollowerPlacedNode(
    var plan: FollowerPlan,
) : Modifier.Node(),
    LayoutModifierNode,
    DrawModifierNode {
    private var placeable: Placeable? = null
    private var measureDensity: Float = 1f

    private val placeBlock: PlacementScope.() -> Unit = {
        val child = placeable
        if (child != null) {
            val currentPlan = plan
            val x = currentPlan.x * measureDensity
            val y = currentPlan.y * measureDensity
            val placedX = x.roundToInt()
            val placedY = y.roundToInt()
            currentPlan.look.update(currentPlan.alpha, x - placedX, y - placedY)
            child.placeRelativeAt(placedX, placedY)
        }
    }

    override fun onDetach() {
        placeable = null
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val child = measurable.measure(constraints)
        placeable = child
        measureDensity = density
        return layout(child.width, child.height, place = placeBlock)
    }

    override fun DrawScope.draw(drawContent: () -> Unit) {
        val currentPlan = plan
        val look = currentPlan.look
        // Read so a retained draw repaints this follower when its fade or remainder changes (#1512).
        look.value
        val alpha = currentPlan.alpha
        val dx = if (layoutDirection == LayoutDirection.Rtl) -look.residualX else look.residualX
        val dy = look.residualY
        val hasResidual = dx != 0f || dy != 0f
        val hasFade = alpha < 1f
        when {
            !hasFade && !hasResidual -> drawContent()
            !hasFade -> translate(dx, dy, drawContent)
            !hasResidual -> withAlpha(alpha, drawContent)
            else -> withTranslationAndAlpha(dx, dy, alpha, drawContent)
        }
    }
}

/**
 * Places a pinned follower's [arrow] on [owner]'s edge toward its target at placement time, and
 * records [CanvasElement.arrowAngle] for draw-time rotation so changing [CanvasElement.pinAngle]
 * while pinned never recomposes or re-measures (#1512).
 */
internal fun Modifier.pinArrowPlaced(owner: CanvasElement, arrow: CanvasElement, ratio: Float): Modifier =
    this then PinArrowPlacedElement(owner, arrow, ratio)

private class PinArrowPlacedElement(
    private val owner: CanvasElement,
    private val arrow: CanvasElement,
    private val ratio: Float,
) : ModifierNodeElement<PinArrowPlacedNode>() {
    override fun create(): PinArrowPlacedNode = PinArrowPlacedNode(owner, arrow, ratio)

    override fun update(node: PinArrowPlacedNode) {
        node.owner = owner
        node.arrow = arrow
        node.ratio = ratio
    }

    override fun toString(): String = "pinArrowPlaced()"
}

private class PinArrowPlacedNode(
    var owner: CanvasElement,
    var arrow: CanvasElement,
    var ratio: Float,
) : Modifier.Node(),
    LayoutModifierNode {
    private var placeable: Placeable? = null
    private var measureDensity: Float = 1f

    private val placeBlock: PlacementScope.() -> Unit = {
        val child = placeable
        if (child != null) {
            val angle = owner.pinAngle
            arrow.arrowAngle = angle
            val radians = angle / PIN_DEGREES_PER_RADIAN
            val dx = cos(radians)
            val dy = sin(radians)
            val halfWidth = owner.width / 2f
            val halfHeight = owner.height / 2f
            val alongX = if (abs(dx) > PIN_EDGE_EPSILON) halfWidth / abs(dx) else Float.MAX_VALUE
            val alongY = if (abs(dy) > PIN_EDGE_EPSILON) halfHeight / abs(dy) else Float.MAX_VALUE
            val along = minOf(alongX, alongY)
            val x = halfWidth + dx * along - arrow.width * ratio / 2f
            val y = halfHeight + dy * along - arrow.height * ratio / 2f
            child.placeRelativeAt((x * measureDensity).roundToInt(), (y * measureDensity).roundToInt())
        }
    }

    override fun onDetach() {
        placeable = null
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val child = measurable.measure(constraints)
        placeable = child
        measureDensity = density
        return layout(child.width, child.height, place = placeBlock)
    }
}

/** Whether any follower's plan now differs from what the last composition was built for. */
private fun FollowerPlans.composedChanged(): Boolean {
    for (i in 0 until planList.size) {
        val plan = planList[i]
        if (plan.composed.differs(plan)) return true
    }
    return false
}

/** What a follower's composition was built from: whether it was composed at all, its size, scale and density, and its pin state. */
internal class FollowerComposed {
    private var drawn = false
    private var width = 0f
    private var height = 0f
    private var scale = 0f
    private var density = 0f
    private var pinned = false

    /** Forgets the last composition's record: called before a composition, which records each follower it composes. */
    fun reset() {
        drawn = false
    }

    /** Records [plan] as a composition builds its follower from it. */
    fun record(plan: FollowerPlan) {
        drawn = true
        width = plan.width
        height = plan.height
        scale = plan.scale
        density = plan.density
        pinned = plan.element.pinned
    }

    /** Whether [plan] needs a composition other than the one recorded. */
    fun differs(plan: FollowerPlan): Boolean {
        val element = plan.element
        val built = width == plan.width && height == plan.height && scale == plan.scale && density == plan.density &&
            pinned == element.pinned
        return plan.drawn != drawn || (drawn && !built)
    }
}

/** A follower's fade and sub-pixel remainder, as a value a retained draw polls: a new one only when either changes. */
internal class FollowerLook : PolledState<Any>() {
    private var alpha = Float.NaN
    var residualX = 0f
        private set
    var residualY = 0f
        private set
    private var token = Any()

    fun update(alpha: Float, residualX: Float, residualY: Float) {
        if (alpha == this.alpha && residualX == this.residualX && residualY == this.residualY) return
        this.alpha = alpha
        this.residualX = residualX
        this.residualY = residualY
        token = Any()
    }

    override fun read(): Any = token
}

private const val PIN_EDGE_EPSILON = 1e-4f
private const val PIN_DEGREES_PER_RADIAN = (180.0 / PI).toFloat()
