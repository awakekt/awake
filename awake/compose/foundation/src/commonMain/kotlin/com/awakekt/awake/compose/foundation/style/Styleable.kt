/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.foundation.style

import com.awakekt.awake.compose.foundation.BorderSides
import com.awakekt.awake.compose.foundation.background
import com.awakekt.awake.compose.foundation.border
import com.awakekt.awake.compose.foundation.layout.height
import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.layout.width
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.ModifierNodeElement
import com.awakekt.awake.compose.ui.draw.alpha
import com.awakekt.awake.compose.ui.draw.dropShadow
import com.awakekt.awake.compose.ui.graphics.RoundedCornerShape
import com.awakekt.awake.compose.ui.graphics.Shape
import com.awakekt.awake.compose.ui.node.SemanticsModifierNode
import com.awakekt.awake.compose.ui.semantics.SemanticsConfiguration
import com.awakekt.awake.compose.ui.semantics.SemanticsProperties
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color

/**
 * Resolves [styles] against [state] and applies the result as ordinary modifiers.
 *
 * Resolved at build time rather than through a node of its own, which is what a retained tree makes
 * possible: the state is known before the chain is assembled, so a style is just a way of writing
 * modifiers, not a new mechanism the layout engine has to understand.
 *
 * **Order is the box model, and it is not cosmetic.** External padding sits outside the background
 * so a neighbour is held off the painted edge; content padding sits inside it so a label is inset
 * from that same edge. Chain position decides which, since a draw link paints the box at its own
 * position -- so swapping the two would paint the background over the margin and butt the label
 * against the border.
 */
fun Modifier.styleable(state: StyleState, vararg styles: Style): Modifier =
    applyResolved(resolve(state, styles), BorderSides.All)

/** Resolves styles using a subset of a bordered node's perimeter. */
fun Modifier.styleable(state: StyleState, borderSides: BorderSides, vararg styles: Style): Modifier =
    applyResolved(resolve(state, styles), borderSides)

/** Runs the chain in order, so a later style wins over an earlier one on any property it sets. */
private fun resolve(state: StyleState, styles: Array<out Style>): ResolvedStyle {
    val resolved = ResolvedStyle()
    val scope = ResolvingStyleScope(state, resolved)
    for (i in styles.indices) {
        with(styles[i]) { scope.applyStyle() }
    }
    return resolved
}

private fun Modifier.applyResolved(resolved: ResolvedStyle, borderSides: BorderSides): Modifier {
    var modifier = this
    if (resolved.externalPaddingHorizontal.value > 0f || resolved.externalPaddingVertical.value > 0f) {
        modifier = modifier.padding(
            horizontal = resolved.externalPaddingHorizontal,
            vertical = resolved.externalPaddingVertical,
        )
    }
    resolved.width?.let { modifier = modifier.width(it) }
    resolved.height?.let { modifier = modifier.height(it) }
    if (resolved.alpha < 1f) modifier = modifier.alpha(resolved.alpha)
    modifier = modifier.applyPaintedSurface(resolved, borderSides)
    if (resolved.contentPaddingHorizontal.value > 0f || resolved.contentPaddingVertical.value > 0f) {
        modifier = modifier.padding(
            horizontal = resolved.contentPaddingHorizontal,
            vertical = resolved.contentPaddingVertical,
        )
    }
    return modifier.styleSemantics(resolved)
}

private fun Modifier.applyPaintedSurface(resolved: ResolvedStyle, borderSides: BorderSides): Modifier {
    var modifier = this
    val hasShapeFill = resolved.shadow != null || resolved.background != null || resolved.backgroundBrush != null
    val borderColor = resolved.borderColor
    val hasBorder = borderColor != null && resolved.borderWidth.value > 0f
    val resolvedShape = if (hasShapeFill || hasBorder) resolved.resolvedShape() else ZeroCornerShape
    if (hasShapeFill || resolved.backgroundImage != null) {
        modifier = modifier.paint(resolved, resolvedShape)
    }
    if (hasBorder && borderColor != null) {
        modifier = modifier.border(resolved.borderWidth, borderColor, resolvedShape, borderSides)
    }
    return modifier
}

private fun ResolvedStyle.resolvedShape(): Shape =
    shape ?: if (cornerRadius.value == 0f) ZeroCornerShape else RoundedCornerShape(cornerRadius)

/** The shadow under the background, the background colour or gradient, and the image over it. */
private fun Modifier.paint(resolved: ResolvedStyle, shape: Shape): Modifier {
    var modifier = this
    resolved.shadow?.let { modifier = modifier.dropShadow(shape, it) }
    resolved.background?.let { modifier = modifier.background(it, shape) }
    resolved.backgroundBrush?.let { modifier = modifier.background(it, shape) }
    resolved.backgroundImage?.let { modifier = modifier.background(it) }
    return modifier
}

/**
 * Records the resolved content inset for parity diagnostics.
 *
 * Dp, not pixels: a semantics configuration is built before measurement, so there is no density here
 * to convert with. The reader scales it.
 *
 * Uses a retained [SemanticsModifierNode] (and a shared singleton when every metric is zero) so
 * recomposing with unchanged style metrics allocates neither a [SemanticsConfiguration] nor boxed
 * floats or pairs (#1512).
 */
private fun Modifier.styleSemantics(resolved: ResolvedStyle): Modifier {
    val paddingH = resolved.contentPaddingHorizontal.value
    val paddingV = resolved.contentPaddingVertical.value
    val borderWidth = resolved.borderWidth.value
    val cornerRadius = resolved.cornerRadius.value
    return if (isZeroStyleMetrics(paddingH, paddingV, borderWidth, cornerRadius)) {
        this then ZeroStyleSemanticsElement
    } else {
        this then StyleSemanticsElement(paddingH, paddingV, borderWidth, cornerRadius)
    }
}

private fun isZeroStyleMetrics(paddingH: Float, paddingV: Float, borderWidth: Float, cornerRadius: Float): Boolean {
    val zeroPadding = paddingH == 0f && paddingV == 0f
    val zeroOutline = borderWidth == 0f && cornerRadius == 0f
    return zeroPadding && zeroOutline
}

internal val ZeroCornerShape: Shape = RoundedCornerShape(0.dp)

private val ZeroStyleSemanticsConfig: SemanticsConfiguration = SemanticsConfiguration().apply {
    this[SemanticsProperties.ContentPadding] = 0f to 0f
    this[SemanticsProperties.BorderWidth] = 0f
    this[SemanticsProperties.CornerRadius] = 0f
}

private object ZeroStyleSemanticsElement : ModifierNodeElement<ZeroStyleSemanticsNode>() {
    override fun create(): ZeroStyleSemanticsNode = ZeroStyleSemanticsNode()
    override fun update(node: ZeroStyleSemanticsNode) = Unit
    override fun toString(): String = "styleSemantics(0, 0, 0, 0)"
}

private class ZeroStyleSemanticsNode :
    Modifier.Node(),
    SemanticsModifierNode {
    override val semanticsConfiguration: SemanticsConfiguration get() = ZeroStyleSemanticsConfig
}

private class StyleSemanticsElement(
    private val paddingH: Float,
    private val paddingV: Float,
    private val borderWidth: Float,
    private val cornerRadius: Float,
) : ModifierNodeElement<StyleSemanticsNode>() {
    override fun create(): StyleSemanticsNode = StyleSemanticsNode()

    override fun update(node: StyleSemanticsNode) {
        node.update(paddingH, paddingV, borderWidth, cornerRadius)
    }

    override fun toString(): String = "styleSemantics($paddingH, $paddingV, $borderWidth, $cornerRadius)"
}

private class StyleSemanticsNode :
    Modifier.Node(),
    SemanticsModifierNode {
    private var lastPaddingH = Float.NaN
    private var lastPaddingV = Float.NaN
    private var lastBorderWidth = Float.NaN
    private var lastCornerRadius = Float.NaN
    override var semanticsConfiguration: SemanticsConfiguration = ZeroStyleSemanticsConfig
        private set

    fun update(paddingH: Float, paddingV: Float, borderWidth: Float, cornerRadius: Float) {
        val samePadding = paddingH == lastPaddingH && paddingV == lastPaddingV
        val sameOutline = borderWidth == lastBorderWidth && cornerRadius == lastCornerRadius
        if (samePadding && sameOutline) return
        lastPaddingH = paddingH
        lastPaddingV = paddingV
        lastBorderWidth = borderWidth
        lastCornerRadius = cornerRadius
        semanticsConfiguration = if (isZeroStyleMetrics(paddingH, paddingV, borderWidth, cornerRadius)) {
            ZeroStyleSemanticsConfig
        } else {
            SemanticsConfiguration().apply {
                this[SemanticsProperties.ContentPadding] = paddingH to paddingV
                this[SemanticsProperties.BorderWidth] = borderWidth
                this[SemanticsProperties.CornerRadius] = cornerRadius
            }
        }
    }
}

/** The colour a styled component's text should take, or null when the style says nothing. */
fun resolveTextColor(state: StyleState, vararg styles: Style): Color? =
    resolve(state, styles).textColor
