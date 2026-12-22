/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.foundation.skin

import com.awakekt.awake.compose.ui.graphics.RoundedCornerShape
import com.awakekt.awake.compose.ui.graphics.ShapeOutline
import com.awakekt.awake.compose.ui.graphics.ShapeOutlineCache
import com.awakekt.awake.compose.ui.graphics.drawscope.DrawScope
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.graphics2d.UiLinearGradient
import com.awakekt.awake.core.math2d.Size2D

/**
 * Precomputed, zero-allocation painter for one [SurfaceStyle], constructed once when a [Skin] is
 * built or inside `remember(style)`.
 */
internal class SurfacePainter(
    val style: SurfaceStyle,
) {
    val topRadius: Float = style.topRadius ?: style.radius
    val asymmetricCorners: Boolean = topRadius != style.radius
    private val shape: RoundedCornerShape = if (asymmetricCorners) {
        RoundedCornerShape(topRadius.dp, topRadius.dp, style.radius.dp, style.radius.dp)
    } else {
        RoundedCornerShape(style.radius.dp)
    }
    private val outlineCache = ShapeOutlineCache()
    private val twoStopGradient: UiLinearGradient? = if (style.stops.size < 2 && style.top != style.bottom) {
        UiLinearGradient(style.top, style.top, style.bottom, style.bottom)
    } else {
        null
    }
    private val multiStopGradients: Array<UiLinearGradient> = if (style.stops.size >= 2) {
        Array(style.stops.size - 1) { i ->
            val top = style.stops[i]
            val bottom = style.stops[i + 1]
            UiLinearGradient(top, top, bottom, bottom)
        }
    } else {
        emptyArray()
    }
    val frameDepth: Float = frameDepthOf(style)
    val bandRows: Array<Color> = buildBandRows(style, frameDepth)
    val footRows: Array<Color> = buildFootRows(style)
    val innerShadeRows: Array<Color> = buildFadeRows(style.innerShade, style.innerShadeDepth)
    val wellShadeRows: Array<Color> = buildFadeRows(style.wellShade, WELL_SHADE_DEPTH)

    /** Paints the shadow, base fill, and procedural chrome into [scope] without allocating. */
    fun draw(scope: DrawScope) {
        val d = scope.density
        val w = scope.width.toFloat()
        val h = scope.height.toFloat()
        if (w <= 0f || h <= 0f) return
        style.shadow?.let { shadow ->
            val offset = style.shadowOffset * d
            scope.drawRoundedRect(offset, offset, w, h, shadow, style.radius * d)
        }
        drawBaseFill(scope, w, h, d)
        drawSurfaceChrome(this, scope, w, h, d)
    }

    private fun drawBaseFill(scope: DrawScope, w: Float, h: Float, d: Float) {
        val r = style.radius * d
        when {
            multiStopGradients.isNotEmpty() -> drawMultiStopFill(scope, w, h, d)
            twoStopGradient != null -> drawTwoStopFill(scope, twoStopGradient, r)
            asymmetricCorners -> drawAsymmetricSolidFill(scope)
            else -> scope.drawRoundedRect(0f, 0f, w, h, style.top, r)
        }
    }

    private fun drawTwoStopFill(scope: DrawScope, gradient: UiLinearGradient, radiusPx: Float) {
        if (!asymmetricCorners) {
            scope.drawShadow(color = gradient.topLeft, radius = radiusPx, gradient = gradient)
            return
        }
        when (val outline = outlineCache.outline(shape, scope.width, scope.height, scope.density, scope.layoutDirection)) {
            is ShapeOutline.Rectangle -> scope.drawShadow(color = gradient.topLeft, gradient = gradient)
            is ShapeOutline.Rounded -> scope.drawShadow(color = gradient.topLeft, radius = outline.radius, gradient = gradient)
            is ShapeOutline.RoundedCorners -> scope.clippedPath(outline.path) {
                scope.drawShadow(color = gradient.topLeft, gradient = gradient)
            }
            is ShapeOutline.Generic -> scope.clippedPath(outline.path) {
                scope.drawShadow(color = gradient.topLeft, gradient = gradient)
            }
        }
    }

    private fun drawMultiStopFill(scope: DrawScope, w: Float, h: Float, d: Float) {
        val drawBands = {
            val count = multiStopGradients.size
            val bandH = h / count
            for (i in 0 until count) {
                val seg = multiStopGradients[i]
                val y = bandH * i
                val segH = if (i == count - 1) h - y else bandH
                scope.drawShadow(0f, y, w, segH, color = seg.topLeft, gradient = seg)
            }
        }
        if (style.radius <= 0f && topRadius <= 0f) {
            drawBands()
            return
        }
        when (val outline = outlineCache.outline(shape, scope.width, scope.height, d, scope.layoutDirection)) {
            is ShapeOutline.Rectangle -> drawBands()
            is ShapeOutline.Rounded -> {
                val path = RoundedCornerShape(style.radius.dp).createOutline(Size2D(w, h), d, scope.layoutDirection)
                if (path is ShapeOutline.RoundedCorners) {
                    scope.clippedPath(path.path, block = drawBands)
                } else {
                    scope.clipped(block = drawBands)
                }
            }
            is ShapeOutline.RoundedCorners -> scope.clippedPath(outline.path, block = drawBands)
            is ShapeOutline.Generic -> scope.clippedPath(outline.path, block = drawBands)
        }
    }

    private fun drawAsymmetricSolidFill(scope: DrawScope) {
        when (val outline = outlineCache.outline(shape, scope.width, scope.height, scope.density, scope.layoutDirection)) {
            is ShapeOutline.Rectangle -> scope.drawRect(color = style.top)
            is ShapeOutline.Rounded -> scope.drawRoundedRect(color = style.top, radius = outline.radius)
            is ShapeOutline.RoundedCorners -> scope.drawPath(outline.path, style.top)
            is ShapeOutline.Generic -> scope.drawPath(outline.path, style.top)
        }
    }
}

private fun frameDepthOf(style: SurfaceStyle): Float {
    var depth = style.edgeWidth
    if (style.bevelMid != null) depth += 1f
    if (style.bevelInner != null) depth += 1f
    return depth
}

private fun buildBandRows(style: SurfaceStyle, inset: Float): Array<Color> {
    val band = style.band
    val bottom = style.bandBottom ?: band
    val groove = style.bandGroove
    val flat = band == bottom && groove == null
    if (band == null || bottom == null || flat) return emptyArray()
    val lineRows = if (style.bandLine != null) 1f else 0f
    val count = (style.bandHeight - inset - lineRows).toInt().coerceAtLeast(1)
    val rim = style.edge ?: band
    val grooveEnd = groove?.let { it.lerp(style.bandLine ?: bottom, GROOVE_END_MIX) }
    return Array(count) { i ->
        val t = i / (count - 1f).coerceAtLeast(1f)
        bandRowColor(i, t, band, bottom, rim, groove, grooveEnd)
    }
}

@Suppress("LongParameterList")
private fun bandRowColor(
    i: Int,
    t: Float,
    band: Color,
    bottom: Color,
    rim: Color,
    groove: Color?,
    grooveEnd: Color?,
): Color = when {
    groove == null -> band.lerp(bottom, t)
    i == 0 -> rim.lerp(band, FIRST_ROW_MIX)
    i == 1 -> rim.lerp(band, SECOND_ROW_MIX)
    i % 2 == 1 -> groove.lerp(grooveEnd ?: groove, t)
    else -> band.lerp(bottom, t)
}

private fun buildFootRows(style: SurfaceStyle): Array<Color> {
    val top = style.foot ?: return emptyArray()
    val count = style.footHeight.toInt().coerceAtLeast(1)
    val bottom = style.footBottom ?: top
    return Array(count) { i -> top.lerp(bottom, i / (count - 1f).coerceAtLeast(1f)) }
}

private fun buildFadeRows(color: Color?, depth: Float): Array<Color> {
    if (color == null || depth <= 0f) return emptyArray()
    val count = depth.toInt().coerceAtLeast(1)
    return Array(count) { i -> color.withAlpha(color.a * (1f - i.toFloat() / count)) }
}

private const val WELL_SHADE_DEPTH = 4f
private const val GROOVE_END_MIX = 0.35f
private const val FIRST_ROW_MIX = 0.35f
private const val SECOND_ROW_MIX = 0.7f
