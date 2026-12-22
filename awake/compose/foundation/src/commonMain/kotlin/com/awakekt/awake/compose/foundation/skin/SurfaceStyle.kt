/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.foundation.skin

import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.ModifierNodeElement
import com.awakekt.awake.compose.ui.graphics.drawscope.DrawScope
import com.awakekt.awake.compose.ui.node.DrawModifierNode
import com.awakekt.awake.core.color.Color

/**
 * Pure value description of a procedural UI surface drawn with zero per-frame allocations.
 *
 * Supports solid fills, two-stop or multi-stop vertical gradients, concentric bevel borders
 * ([edge], [bevelMid], [bevelInner]), raised/sunken edge accents ([highlight], [shade]), an outer
 * drop [shadow], a top caption [band] (with optional [bandGroove] ridges and [bandLine] divider),
 * recessed [innerShade], ruled body [stripe]s, a sunken inset [well] with [wellShade], a footer
 * [foot] strip, and asymmetric corner radii ([topRadius]) with optional [tabSeam] dividers.
 *
 * Plug directly into a [Skin] via [SkinBuilder.frame] or [SkinBuilder.states], or paint onto a
 * standalone node with [Modifier.surfaceStyle]. All distances are in dp.
 *
 * @property top Fill color (or top color of a two-stop vertical gradient when [bottom] differs).
 * @property bottom Bottom color of a two-stop vertical gradient; defaults to [top].
 * @property stops Optional multi-stop vertical gradient colors (two or more override [top]/[bottom]).
 * @property edge Outer border color, or `null` for no border.
 * @property edgeWidth Outer border thickness in dp.
 * @property bevelMid Optional second concentric border ring color, 1 dp inside [edge].
 * @property bevelInner Optional third concentric border ring color, 2 dp inside [edge].
 * @property shadow Optional drop shadow color drawn beneath the surface.
 * @property shadowOffset Offset in dp for [shadow] along both X and Y axes.
 * @property radius Corner radius in dp (applies to all four corners unless [topRadius] is set).
 * @property topRadius Optional top corner radius in dp for asymmetric tabs/headers; `null` inherits [radius].
 * @property highlight Optional 1 dp top inner bevel highlight color.
 * @property shade Optional bottom inner bevel shade color.
 * @property band Optional top caption band start color.
 * @property bandBottom Top caption band end color; defaults to [band].
 * @property bandGroove Optional alternating horizontal groove tint inside the caption band.
 * @property bandHeight Caption band height in dp.
 * @property bandLine Optional 1 dp divider line along the bottom of the caption band.
 * @property innerShade Optional recessed shadow tint cast below the header/top bevel.
 * @property innerShadeDepth Depth of [innerShade] in dp.
 * @property foot Optional footer strip start color.
 * @property footBottom Footer strip end color; defaults to [foot].
 * @property footHeight Footer strip height in dp.
 * @property stripe Optional horizontal ruled-line color across the body area.
 * @property stripeEvery Vertical spacing in dp between ruled [stripe]s.
 * @property well Optional recessed inset well fill color.
 * @property wellEdge Optional 1 dp border color around the inset well.
 * @property wellShade Optional inner top/side shadow color inside the inset well.
 * @property wellLeft Left inset of the well in dp.
 * @property wellTop Top inset of the well in dp.
 * @property wellRight Right inset of the well in dp.
 * @property wellBottom Bottom inset of the well in dp.
 * @property tabSeam Optional right-edge seam color for asymmetric tab rows.
 */
@Suppress("LongParameterList")
data class SurfaceStyle(
    val top: Color,
    val bottom: Color = top,
    val stops: List<Color> = emptyList(),
    val edge: Color? = null,
    val edgeWidth: Float = 1f,
    val bevelMid: Color? = null,
    val bevelInner: Color? = null,
    val shadow: Color? = null,
    val shadowOffset: Float = DEFAULT_SHADOW_OFFSET,
    val radius: Float = 0f,
    val topRadius: Float? = null,
    val highlight: Color? = null,
    val shade: Color? = null,
    val band: Color? = null,
    val bandBottom: Color? = band,
    val bandGroove: Color? = null,
    val bandHeight: Float = 0f,
    val bandLine: Color? = null,
    val innerShade: Color? = null,
    val innerShadeDepth: Float = 0f,
    val foot: Color? = null,
    val footBottom: Color? = foot,
    val footHeight: Float = 0f,
    val stripe: Color? = null,
    val stripeEvery: Float = 0f,
    val well: Color? = null,
    val wellEdge: Color? = null,
    val wellShade: Color? = null,
    val wellLeft: Float = 0f,
    val wellTop: Float = 0f,
    val wellRight: Float = 0f,
    val wellBottom: Float = 0f,
    val tabSeam: Color? = null,
) {
    /** Default geometry constants for [SurfaceStyle]. */
    companion object {
        /** Default drop shadow X/Y offset in dp. */
        const val DEFAULT_SHADOW_OFFSET: Float = 2f
    }
}

/**
 * Paints [style] behind this node's content using a remembered, zero-allocation [SurfacePainter].
 * Does nothing when [style] is `null`.
 */
context(_: Composer)
fun Modifier.surfaceStyle(style: SurfaceStyle?): Modifier {
    style ?: return this
    val painter = remember(style) { SurfacePainter(style) }
    return this then SurfaceStyleElement(painter)
}

private data class SurfaceStyleElement(
    private val painter: SurfacePainter,
) : ModifierNodeElement<SurfaceStyleNode>() {
    override fun create(): SurfaceStyleNode = SurfaceStyleNode(painter)

    override fun update(node: SurfaceStyleNode) {
        node.painter = painter
    }

    override fun toString(): String = "surfaceStyle()"
}

private class SurfaceStyleNode(
    var painter: SurfacePainter,
) : Modifier.Node(),
    DrawModifierNode {
    override fun DrawScope.draw(drawContent: () -> Unit) {
        painter.draw(this)
        drawContent()
    }

    override fun toString(): String = "surfaceStyle()"
}
