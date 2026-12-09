/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.ui.graphics

import com.awakekt.awake.compose.ui.graphics.drawscope.DrawScope
import com.awakekt.awake.compose.ui.unit.LayoutDirection
import com.awakekt.awake.core.graphics2d.DrawPath
import com.awakekt.awake.core.graphics2d.DrawShape
import com.awakekt.awake.core.graphics2d.toPath
import com.awakekt.awake.core.math2d.Rectangle
import com.awakekt.awake.core.math2d.Size2D
import com.awakekt.awake.core.math2d.dp

/**
 * One draw node's last resolved [ShapeOutline], kept while its shape, size, density, and layout
 * direction stay the same.
 *
 * Only built-in immutable shapes are cached ([RectangleShape], [CircleShape], [RoundedCornerShape]).
 * Any custom [Shape] may read mutable state of its own, so it is resolved on every paint and clears
 * any retained entry. Call [clear] from `Modifier.Node.onDetach` so detached nodes do not retain
 * resolved outlines or paths.
 */
class ShapeOutlineCache {
    private var shape: Shape? = null
    private var size = 0L
    private var density = 0f
    private var direction = LayoutDirection.Ltr
    private var outline: ShapeOutline? = null

    /**
     * Returns the [ShapeOutline] of [shape] for a node of [width] by [height] pixels at [density]
     * and [direction], reusing the cached outline when inputs match an immutable shape.
     */
    fun outline(
        shape: Shape,
        width: Int,
        height: Int,
        density: Float,
        direction: LayoutDirection,
    ): ShapeOutline {
        val packedSize = (width.toLong() shl Int.SIZE_BITS) or (height.toLong() and INT_MASK)
        val kept = outline
        if (kept != null && keeps(shape, packedSize, density, direction)) return kept
        val resolved = shape.createOutline(Size2D(width.toFloat(), height.toFloat()), density, direction)
        if (isCacheable(shape)) {
            this.shape = shape
            this.size = packedSize
            this.density = density
            this.direction = direction
            outline = resolved
        } else {
            clear()
        }
        return resolved
    }

    /** Returns true when [resolved] is the entry currently held by this cache. */
    internal fun isCached(resolved: ShapeOutline): Boolean = outline === resolved

    /** Drops any retained shape and outline references. */
    fun clear() {
        shape = null
        outline = null
    }

    private fun isCacheable(shape: Shape): Boolean =
        shape === RectangleShape || shape === CircleShape || shape is RoundedCornerShape

    private fun keeps(shape: Shape, size: Long, density: Float, direction: LayoutDirection): Boolean =
        sameShape(shape, this.shape) && size == this.size && sameMetrics(density, direction)

    private fun sameShape(shape: Shape, kept: Shape?): Boolean = when {
        shape === kept -> true
        shape is RoundedCornerShape && kept is RoundedCornerShape -> sameCorners(shape, kept)
        else -> false
    }

    private fun sameCorners(a: RoundedCornerShape, b: RoundedCornerShape): Boolean {
        val sameTop = a.topStart == b.topStart && a.topEnd == b.topEnd
        val sameBottom = a.bottomEnd == b.bottomEnd && a.bottomStart == b.bottomStart
        return sameTop && sameBottom
    }

    private fun sameMetrics(density: Float, direction: LayoutDirection): Boolean =
        density == this.density && direction == this.direction
}

private const val INT_MASK = 0xFFFFFFFFL

/**
 * Node-local cache for shape clipping: caches both the resolved [ShapeOutline] and, for uniform
 * [ShapeOutline.Rounded] outlines, the tessellated rounded-rectangle clip [DrawPath] and its
 * safe-interior [Rectangle] so `ShapeClipNode` and `GraphicsLayerBlockNode` do not re-run corner
 * arc trigonometry on steady-state frames.
 */
internal class ShapeClipCache {
    private val outlines = ShapeOutlineCache()
    private var cachedRoundedOutline: ShapeOutline.Rounded? = null
    private var cachedRoundedPath: DrawPath? = null
    private var cachedSafeInterior: Rectangle? = null

    fun clear() {
        outlines.clear()
        clearRounded()
    }

    fun clip(scope: DrawScope, shape: Shape, drawContent: () -> Unit) {
        when (val outline = outlines.outline(shape, scope.width, scope.height, scope.density, scope.layoutDirection)) {
            is ShapeOutline.Rectangle -> {
                clearRounded()
                scope.clipped(0f, drawContent)
            }
            is ShapeOutline.Rounded -> clipRounded(scope, outline, drawContent)
            is ShapeOutline.RoundedCorners -> {
                clearRounded()
                scope.clippedPath(outline.path, null, drawContent)
            }
            is ShapeOutline.Generic -> {
                clearRounded()
                scope.clippedPath(outline.path, null, drawContent)
            }
        }
    }

    private fun clipRounded(scope: DrawScope, outline: ShapeOutline.Rounded, drawContent: () -> Unit) {
        val keptPath = cachedRoundedPath
        if (cachedRoundedOutline === outline && keptPath != null) {
            scope.clippedPath(keptPath, cachedSafeInterior, drawContent)
            return
        }
        val b = outline.bounds
        val r = outline.radius
        // Inset-by-radius on every side always lands inside a uniform-radius rounded rect: at
        // that inset, a corner's straight edges pass through the arc's own center, and every
        // other point is past the curved region entirely. Lets the vast majority of content
        // skip real polygon clipping -- see `clippedPath`'s doc for why that matters.
        val safeInterior = if (b.width > 2 * r && b.height > 2 * r) {
            Rectangle(b.x + r, b.y + r, b.width - 2 * r, b.height - 2 * r)
        } else {
            null
        }
        val path = DrawShape.RoundedRectangle(r.dp).toPath(b)
        if (outlines.isCached(outline)) {
            cachedRoundedOutline = outline
            cachedRoundedPath = path
            cachedSafeInterior = safeInterior
        } else {
            clearRounded()
        }
        scope.clippedPath(path, safeInterior, drawContent)
    }

    private fun clearRounded() {
        cachedRoundedOutline = null
        cachedRoundedPath = null
        cachedSafeInterior = null
    }
}
