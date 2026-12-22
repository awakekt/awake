/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.foundation.skin

import com.awakekt.awake.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.sqrt

internal fun drawSurfaceChrome(painter: SurfacePainter, scope: DrawScope, w: Float, h: Float, d: Float) {
    drawBand(painter, scope, w, d)
    drawInnerShade(painter, scope, w, h, d)
    drawStripes(painter, scope, w, h, d)
    drawWell(painter, scope, w, h, d)
    drawFoot(painter, scope, w, h, d)
    drawBevelAndEdge(painter, scope, w, h, d)
}

private fun drawBand(painter: SurfacePainter, scope: DrawScope, w: Float, d: Float) {
    val style = painter.style
    val band = style.band ?: return
    val inset = painter.frameDepth
    val fillInset = if (style.bevelInner != null) (inset - 1f).coerceAtLeast(0f) else inset
    val fillTopR = (painter.topRadius - fillInset).coerceAtLeast(0f)
    val rows = painter.bandRows
    if (rows.isEmpty()) {
        val deep = (style.bandHeight - inset).coerceAtLeast(0f)
        if (deep > 0f) {
            scope.drawRoundedRect(fillInset * d, inset * d, w - fillInset * 2f * d, deep * d, band, fillTopR * d)
        }
    } else {
        for (i in rows.indices) {
            val rowFromTop = (inset - fillInset) + i
            val dx = fillInset + cornerInset(rowFromTop, fillTopR)
            val span = (w - dx * 2f * d).coerceAtLeast(0f)
            if (span > 0f) scope.drawRect(dx * d, (inset + i) * d, span, d, rows[i])
        }
    }
    style.bandLine?.let { line ->
        val y = style.bandHeight - 1f
        val dx = fillInset + cornerInset((y - fillInset).coerceAtLeast(0f), fillTopR)
        val span = (w - dx * 2f * d).coerceAtLeast(0f)
        if (span > 0f) scope.drawRect(dx * d, y * d, span, d, line)
    }
}

private fun drawInnerShade(painter: SurfacePainter, scope: DrawScope, w: Float, h: Float, d: Float) {
    val rows = painter.innerShadeRows
    if (rows.isEmpty()) return
    val style = painter.style
    val inset = painter.frameDepth
    val topY = if (style.bandHeight > 0f) style.bandHeight else inset
    val bottomY = h / d - inset - style.footHeight
    val bodyH = (bottomY - topY).coerceAtLeast(0f)
    val span = (w - inset * 2f * d).coerceAtLeast(0f)
    for (i in rows.indices) {
        if (span > 0f) scope.drawRect(inset * d, (topY + i) * d, span, d, rows[i])
    }
    val sideCount = minOf(rows.size, SIDE_SHADE_MAX)
    if (bodyH > 0f) {
        for (i in 0 until sideCount) {
            val col = rows[i]
            scope.drawRect((inset + i) * d, topY * d, d, bodyH * d, col)
            scope.drawRect(w - (inset + i + 1f) * d, topY * d, d, bodyH * d, col)
        }
    }
}

private fun drawStripes(painter: SurfacePainter, scope: DrawScope, w: Float, h: Float, d: Float) {
    val style = painter.style
    val stripe = style.stripe ?: return
    val every = style.stripeEvery * d
    if (every <= 0f) return
    val inset = painter.frameDepth
    val startY = (style.bandHeight + style.innerShadeDepth) * d
    val endY = h - (inset + style.footHeight) * d
    var y = startY + every
    val span = (w - inset * 2f * d).coerceAtLeast(0f)
    while (y < endY && span > 0f) {
        scope.drawRect(inset * d, y, span, d, stripe)
        y += every
    }
}

private fun drawWell(painter: SurfacePainter, scope: DrawScope, w: Float, h: Float, d: Float) {
    val style = painter.style
    val well = style.well ?: return
    val x = style.wellLeft * d
    val y = style.wellTop * d
    val ww = (w - x - style.wellRight * d).coerceAtLeast(0f)
    val wh = (h - y - style.wellBottom * d).coerceAtLeast(0f)
    if (ww <= 0f || wh <= 0f) return
    val wr = WELL_RADIUS * d
    scope.drawRoundedRect(x, y, ww, wh, well, wr)
    val shadeRows = painter.wellShadeRows
    val innerR = (WELL_RADIUS - 1f).coerceAtLeast(0f)
    for (i in shadeRows.indices) {
        val dx = (1f + cornerInset(i.toFloat(), innerR)) * d
        val span = (ww - dx * 2f).coerceAtLeast(0f)
        if (span > 0f) scope.drawRect(x + dx, y + (1f + i) * d, span, d, shadeRows[i])
    }
    if (shadeRows.size >= 2) {
        val sideH = (wh - WELL_RADIUS * 2f * d).coerceAtLeast(0f)
        if (sideH > 0f) {
            scope.drawRect(x + d, y + wr, d, sideH, shadeRows[1])
            scope.drawRect(x + 2f * d, y + wr, d, sideH, shadeRows[shadeRows.lastIndex])
        }
    }
    style.wellEdge?.let { scope.drawRoundedRectBorder(x, y, ww, wh, it, wr, d) }
}

private fun drawFoot(painter: SurfacePainter, scope: DrawScope, w: Float, h: Float, d: Float) {
    val rows = painter.footRows
    if (rows.isEmpty()) return
    val style = painter.style
    val inset = painter.frameDepth
    val fillInset = if (style.bevelInner != null) (inset - 1f).coerceAtLeast(0f) else inset
    val fillBotR = (style.radius - fillInset).coerceAtLeast(0f)
    val total = rows.size
    for (i in 0 until total) {
        val distFromBottom = (inset - fillInset) + (total - 1 - i)
        val dx = fillInset + cornerInset(distFromBottom, fillBotR)
        val span = (w - dx * 2f * d).coerceAtLeast(0f)
        val y = h - (inset + total - i) * d
        if (span > 0f) scope.drawRect(dx * d, y, span, d, rows[i])
    }
}

private fun drawBevelAndEdge(painter: SurfacePainter, scope: DrawScope, w: Float, h: Float, d: Float) {
    val style = painter.style
    val r = style.radius * d
    val edgeW = style.edgeWidth * d
    if (painter.asymmetricCorners) {
        drawAsymmetricEdges(style, scope, w, h, d, r, edgeW)
        return
    }
    val innerOff = edgeW + d
    style.bevelInner?.let {
        scope.drawRoundedRectBorder(
            innerOff,
            innerOff,
            w - innerOff * 2f,
            h - innerOff * 2f,
            it,
            (r - innerOff).coerceAtLeast(0f),
            d,
        )
    }
    style.bevelMid?.let {
        scope.drawRoundedRectBorder(edgeW, edgeW, w - edgeW * 2f, h - edgeW * 2f, it, (r - edgeW).coerceAtLeast(0f), d)
    }
    style.highlight?.let {
        val lead = maxOf(painter.topRadius, painter.frameDepth) * d
        val span = (w - lead * 2f).coerceAtLeast(0f)
        if (span > 0f) scope.drawRect(lead, edgeW, span, d, it)
    }
    style.edge?.let { scope.drawRoundedRectBorder(0f, 0f, w, h, it, r, edgeW) }
    style.shade?.let {
        val lead = maxOf(style.radius, style.edgeWidth) * d
        val span = (w - lead * 2f).coerceAtLeast(0f)
        if (span > 0f) scope.drawRect(lead, h - edgeW, span, edgeW, it)
    }
}

@Suppress("LongParameterList")
private fun drawAsymmetricEdges(style: SurfaceStyle, scope: DrawScope, w: Float, h: Float, d: Float, r: Float, edgeW: Float) {
    style.edge?.let { scope.drawRect(0f, 0f, w, edgeW, it) }
    style.highlight?.let { scope.drawRect(0f, edgeW, w, d, it) }
    style.shade?.let {
        val lead = maxOf(r, edgeW)
        val span = (w - lead * 2f).coerceAtLeast(0f)
        if (span > 0f) scope.drawRect(lead, h - edgeW, span, edgeW, it)
    }
    style.tabSeam?.let { seam ->
        val straightH = (h - r).coerceAtLeast(0f)
        if (straightH > 0f) scope.drawRect(w - d, 0f, d, straightH, seam)
        val steps = style.radius.toInt().coerceAtLeast(1)
        for (i in 0 until steps) {
            val dx = cornerInset((steps - 1 - i).toFloat(), style.radius)
            scope.drawRect(w - (dx + 1f) * d, straightH + i * d, d, d, seam)
        }
    }
}

private fun cornerInset(y: Float, radius: Float): Float {
    val dy = if (radius > 0f && y < radius) radius - (y + HALF_PIXEL) else 0f
    return if (dy > 0f) (radius - sqrt((radius * radius - dy * dy).coerceAtLeast(0f))).coerceAtLeast(0f) else 0f
}

private const val HALF_PIXEL = 0.5f
private const val WELL_RADIUS = 6f
private const val SIDE_SHADE_MAX = 3
