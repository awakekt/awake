/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.testing

import com.awakekt.awake.compose.ui.platform.FrameOutput
import com.awakekt.awake.compose.ui.semantics.SemanticsNode
import com.awakekt.awake.core.graphics2d.DrawCommand
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.core.text.font.WeightedUiFont
import kotlin.math.roundToInt

/**
 * Viewport size, density, and input mode evaluated by [ViewportLayoutAudit] and
 * [ViewportSizeMatrix].
 *
 * @property width Viewport width in pixels.
 * @property height Viewport height in pixels.
 * @property touch Whether this viewport represents a touch device (enabling touch-target checks).
 * @property density Display density scale passed to `ComposeHost`.
 * @property name Short label used in reports and baseline files (defaults to `"${width}x$height"`).
 */
data class ViewportProfile(
    val width: Int,
    val height: Int,
    val touch: Boolean,
    val density: Float = 1f,
    val name: String = "${width}x$height",
) {
    init {
        require(width > 0 && height > 0) { "ViewportProfile size must be positive: ${width}x$height" }
        require(density.isFinite() && density > 0f) { "ViewportProfile density must be positive: $density" }
    }

    override fun toString(): String = name
}

/**
 * Single layout rule violation detected by [ViewportLayoutAudit].
 *
 * @property key Stable, coordinate-free identifier (for example `"off-screen nav.back"` or
 *   `"overlap card.a card.b"`) suitable for shrinking-only regression baselines.
 * @property detail Human-readable coordinates and measurements for failure diagnostics.
 */
data class LayoutAuditFinding(
    val key: String,
    val detail: String,
)

/**
 * Configurable thresholds for [ViewportLayoutAudit].
 *
 * @property touchTargetPatterns Test-tag patterns checked for minimum touch target size on touch
 *   viewports; patterns ending with `*` match by prefix, others match exactly.
 * @property minTouchTargetPx Minimum width and height in pixels for wholly visible touch targets.
 * @property minTextSizePx Optional minimum rendered glyph size in pixels for regular (non-weighted)
 *   font pages inside the audited root; `null` disables text-floor auditing.
 * @property maxWideWidthFraction Optional maximum share (`0f..1f`) of the viewport width the
 *   audited root may occupy on non-touch expanded viewports; `null` disables wide-cap auditing.
 * @property expandedWidthThresholdPx Minimum viewport width in pixels considered an expanded
 *   desktop layout for [maxWideWidthFraction].
 * @property edgeSlackPx Tolerance in pixels for hairlines, borders, and pixel rounding.
 * @property textSizeSlackPx Tolerance in pixels when comparing glyph cell sizes against
 *   [minTextSizePx].
 */
data class LayoutAuditRules(
    val touchTargetPatterns: List<String> = emptyList(),
    val minTouchTargetPx: Float = DEFAULT_MIN_TOUCH_TARGET_PX,
    val minTextSizePx: Float? = null,
    val maxWideWidthFraction: Float? = null,
    val expandedWidthThresholdPx: Int = DEFAULT_EXPANDED_WIDTH_PX,
    val edgeSlackPx: Float = DEFAULT_EDGE_SLACK_PX,
    val textSizeSlackPx: Float = DEFAULT_TEXT_SIZE_SLACK_PX,
) {
    /** Default layout audit thresholds. */
    companion object {
        /** Default minimum touch target dimension in pixels. */
        const val DEFAULT_MIN_TOUCH_TARGET_PX: Float = 40f

        /** Default viewport width considered an expanded desktop layout. */
        const val DEFAULT_EXPANDED_WIDTH_PX: Int = 1024

        /** Default edge tolerance in pixels for borders and rounding. */
        const val DEFAULT_EDGE_SLACK_PX: Float = 1f

        /** Default tolerance in pixels for glyph size floor comparisons. */
        const val DEFAULT_TEXT_SIZE_SLACK_PX: Float = 0.5f
    }
}

/**
 * Clip-aware responsive layout auditor for rendered Compose frames.
 *
 * Evaluates a tagged semantic subtree against its frame's draw primitives and active clip regions
 * so scrolled-out rows are excluded and partially scrolled items are judged by their visible
 * clipped rectangle:
 * - **off-screen**: no visible tagged node extends past the viewport bounds.
 * - **overlap**: no two tagged siblings' visible clipped regions overlap.
 * - **text-size**: when `LayoutAuditRules.minTextSizePx` is set, no regular glyph inside the root
 *   renders smaller than the floor.
 * - **touch-target**: on touch viewports, every wholly visible node matching
 *   `LayoutAuditRules.touchTargetPatterns` meets the minimum touch target size.
 * - **wide**: on expanded non-touch viewports, when `LayoutAuditRules.maxWideWidthFraction` is
 *   set, the audited root stays within that width share.
 */
object ViewportLayoutAudit {
    /** Audits [rootNode] inside [frame] for [viewport] using [rules]. */
    fun audit(
        frame: ComposeComponentFrame,
        viewport: ViewportProfile,
        rootNode: SemanticsNode,
        rules: LayoutAuditRules = LayoutAuditRules(),
    ): List<LayoutAuditFinding> = audit(frame.primitives, viewport, rootNode, rules)

    /** Audits [rootNode] inside [frame] for [viewport] using [rules]. */
    fun audit(
        frame: FrameOutput,
        viewport: ViewportProfile,
        rootNode: SemanticsNode,
        rules: LayoutAuditRules = LayoutAuditRules(),
    ): List<LayoutAuditFinding> = audit(frame.primitives, viewport, rootNode, rules)

    /** Audits [rootNode] against rendered [primitives] for [viewport] using [rules]. */
    fun audit(
        primitives: List<UiDrawPrimitive>,
        viewport: ViewportProfile,
        rootNode: SemanticsNode,
        rules: LayoutAuditRules = LayoutAuditRules(),
    ): List<LayoutAuditFinding> {
        val view = AuditBox(0f, 0f, viewport.width.toFloat(), viewport.height.toFloat())
        val clips = collectSubViewportClips(primitives, view.area)
        val visibleParts = LinkedHashMap<SemanticsNode, AuditBox>()
        collectVisibleParts(rootNode, null, clips, visibleParts)
        val findings = ArrayList<LayoutAuditFinding>()
        appendOffScreen(visibleParts, view, rules.edgeSlackPx, findings)
        appendSiblingOverlaps(rootNode, visibleParts, rules.edgeSlackPx, findings)
        if (rules.minTextSizePx != null) {
            appendSmallText(primitives, rootNode, rules.minTextSizePx, rules.textSizeSlackPx, findings)
        }
        if (viewport.touch && rules.touchTargetPatterns.isNotEmpty()) {
            appendSmallTouchTargets(visibleParts, view, rules, findings)
        } else if (!viewport.touch && rules.maxWideWidthFraction != null) {
            appendWideCap(rootNode, viewport, rules, findings)
        }
        return findings
    }
}

private fun collectSubViewportClips(primitives: List<UiDrawPrimitive>, viewportArea: Float): List<AuditBox> {
    val clips = ArrayList<AuditBox>()
    for (i in primitives.indices) {
        val box = when (val command = primitives[i]) {
            is DrawCommand.ClipPush -> command.rect.let { AuditBox(it.x, it.y, it.x + it.width, it.y + it.height) }
            is DrawCommand.ClipPathPush -> command.boundsRect.let { AuditBox(it.x, it.y, it.x + it.width, it.y + it.height) }
            else -> null
        }
        if (box != null && box.area < viewportArea) clips += box
    }
    return clips
}

private fun collectVisibleParts(
    node: SemanticsNode,
    parentBox: AuditBox?,
    clips: List<AuditBox>,
    out: MutableMap<SemanticsNode, AuditBox>,
) {
    val box = node.toAuditBox()
    val tagged = node.testTag != null && node.width > 0 && node.height > 0
    if (tagged && parentBox != null && !box.meets(parentBox)) return
    if (tagged) {
        val clip = clips.filter { it.meets(box) }.minByOrNull { it.area }
        val visible = if (clip == null) box else box.intersect(clip) ?: return
        out[node] = visible
    }
    val nextParent = if (tagged) box else parentBox
    for (i in node.children.indices) {
        collectVisibleParts(node.children[i], nextParent, clips, out)
    }
}

private fun appendOffScreen(
    parts: Map<SemanticsNode, AuditBox>,
    view: AuditBox,
    slack: Float,
    out: MutableList<LayoutAuditFinding>,
) {
    for ((node, visible) in parts) {
        if (!visible.within(view, slack)) {
            out += LayoutAuditFinding(
                key = "off-screen ${node.testTag}",
                detail = "${node.testTag} visible $visible outside ${view.right.toInt()}x${view.bottom.toInt()}",
            )
        }
    }
}

private fun appendSiblingOverlaps(
    node: SemanticsNode,
    parts: Map<SemanticsNode, AuditBox>,
    slack: Float,
    out: MutableList<LayoutAuditFinding>,
) {
    val taggedChildren = ArrayList<Pair<SemanticsNode, AuditBox>>()
    for (i in node.children.indices) {
        val child = node.children[i]
        if (child.testTag != null) {
            val visible = parts[child]
            if (visible != null) taggedChildren += child to visible
        }
    }
    for (i in taggedChildren.indices) {
        val (firstNode, firstBox) = taggedChildren[i]
        for (j in i + 1 until taggedChildren.size) {
            val (secondNode, secondBox) = taggedChildren[j]
            if (firstBox.overlaps(secondBox, slack)) {
                out += LayoutAuditFinding(
                    key = "overlap ${firstNode.testTag} ${secondNode.testTag}",
                    detail = "${firstNode.testTag} ($firstBox) overlaps ${secondNode.testTag} ($secondBox)",
                )
            }
        }
    }
    for (i in node.children.indices) {
        appendSiblingOverlaps(node.children[i], parts, slack, out)
    }
}

private fun appendSmallText(
    primitives: List<UiDrawPrimitive>,
    rootNode: SemanticsNode,
    minSizePx: Float,
    slack: Float,
    out: MutableList<LayoutAuditFinding>,
) {
    var smallCount = 0
    var smallest = Float.POSITIVE_INFINITY
    val sampleLocations = ArrayList<String>(MAX_SAMPLE_LOCATIONS)
    val threshold = minSizePx - slack
    for (i in primitives.indices) {
        val glyph = primitives[i] as? DrawCommand.Glyph
        val sizePx = if (glyph != null) renderedGlyphSizePx(glyph, rootNode) else null
        if (glyph != null && sizePx != null && sizePx < threshold) {
            smallCount++
            if (sizePx < smallest) smallest = sizePx
            if (sampleLocations.size < MAX_SAMPLE_LOCATIONS) {
                sampleLocations += "${glyph.x.toInt()},${glyph.y.toInt()}"
            }
        }
    }
    if (smallCount > 0) {
        val smallestTenth = (smallest * TENTHS_SCALE).roundToInt() / TENTHS_SCALE
        out += LayoutAuditFinding(
            key = "text-size",
            detail = "$smallCount glyphs below $minSizePx px (min ${smallestTenth}px) at ${sampleLocations.joinToString()}",
        )
    }
}

private fun renderedGlyphSizePx(glyph: DrawCommand.Glyph, rootNode: SemanticsNode): Float? {
    val page = glyph.font?.takeUnless { it is WeightedUiFont } ?: return null
    val cell = (glyph.v1 - glyph.v0) * page.atlasHeight
    val inside = glyph.x >= rootNode.x &&
        glyph.y >= rootNode.y &&
        glyph.x <= rootNode.x + rootNode.width &&
        glyph.y <= rootNode.y + rootNode.height
    return if (inside && cell > 0f) glyph.h / cell * page.cellSize else null
}

private fun appendSmallTouchTargets(
    parts: Map<SemanticsNode, AuditBox>,
    view: AuditBox,
    rules: LayoutAuditRules,
    out: MutableList<LayoutAuditFinding>,
) {
    val minSide = rules.minTouchTargetPx - rules.edgeSlackPx
    for ((node, visible) in parts) {
        val tag = node.testTag.orEmpty()
        val matches = matchesAnyPattern(tag, rules.touchTargetPatterns)
        val fullBox = node.toAuditBox()
        val whollyShown = visible == fullBox && visible.within(view, rules.edgeSlackPx)
        if (matches && whollyShown && minOf(node.width, node.height) < minSide) {
            out += LayoutAuditFinding(
                key = "touch-target $tag",
                detail = "$tag (${node.width}x${node.height}) below ${rules.minTouchTargetPx}px",
            )
        }
    }
}

private fun appendWideCap(
    rootNode: SemanticsNode,
    viewport: ViewportProfile,
    rules: LayoutAuditRules,
    out: MutableList<LayoutAuditFinding>,
) {
    val fraction = rules.maxWideWidthFraction ?: return
    if (viewport.width < rules.expandedWidthThresholdPx) return
    val maxWidth = viewport.width * fraction
    if (rootNode.width > maxWidth + rules.edgeSlackPx) {
        out += LayoutAuditFinding(
            key = "wide ${rootNode.testTag ?: "root"}",
            detail = "${rootNode.width}px exceeds ${maxWidth.toInt()}px (${(fraction * PERCENT_SCALE).roundToInt()}% of ${viewport.width}px)",
        )
    }
}

private fun matchesAnyPattern(tag: String, patterns: List<String>): Boolean {
    for (i in patterns.indices) {
        val pattern = patterns[i]
        val matched = if (pattern.endsWith("*")) {
            tag.startsWith(pattern.dropLast(1))
        } else {
            tag == pattern
        }
        if (matched) return true
    }
    return false
}

private fun SemanticsNode.toAuditBox(): AuditBox =
    AuditBox(x.toFloat(), y.toFloat(), (x + width).toFloat(), (y + height).toFloat())

private data class AuditBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val area: Float get() = (right - left) * (bottom - top)

    fun meets(other: AuditBox): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

    fun overlaps(other: AuditBox, slack: Float): Boolean =
        left + slack < other.right &&
            other.left + slack < right &&
            top + slack < other.bottom &&
            other.top + slack < bottom

    fun within(other: AuditBox, slack: Float): Boolean =
        left >= other.left - slack &&
            top >= other.top - slack &&
            right <= other.right + slack &&
            bottom <= other.bottom + slack

    fun intersect(other: AuditBox): AuditBox? {
        val l = maxOf(left, other.left)
        val t = maxOf(top, other.top)
        val r = minOf(right, other.right)
        val b = minOf(bottom, other.bottom)
        return if (r > l && b > t) AuditBox(l, t, r, b) else null
    }

    override fun toString(): String =
        "${left.toInt()},${top.toInt()} ${(right - left).toInt()}x${(bottom - top).toInt()}"
}

private const val MAX_SAMPLE_LOCATIONS = 3
private const val TENTHS_SCALE = 10f
private const val PERCENT_SCALE = 100f
