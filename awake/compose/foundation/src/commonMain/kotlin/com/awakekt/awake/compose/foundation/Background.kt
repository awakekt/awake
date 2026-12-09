/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.foundation

import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.ModifierNodeElement
import com.awakekt.awake.compose.ui.graphics.Brush
import com.awakekt.awake.compose.ui.graphics.ImageFill
import com.awakekt.awake.compose.ui.graphics.RectangleShape
import com.awakekt.awake.compose.ui.graphics.RoundedCornerShape
import com.awakekt.awake.compose.ui.graphics.Shape
import com.awakekt.awake.compose.ui.graphics.ShapeOutline
import com.awakekt.awake.compose.ui.graphics.ShapeOutlineCache
import com.awakekt.awake.compose.ui.graphics.drawImageFill
import com.awakekt.awake.compose.ui.graphics.drawscope.DrawScope
import com.awakekt.awake.compose.ui.graphics.drawscope.drawRetainedMesh
import com.awakekt.awake.compose.ui.node.DrawModifierNode
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.LayoutDirection
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.graphics2d.ColoredTriangleMesh
import com.awakekt.awake.core.graphics2d.DrawStroke
import com.awakekt.awake.core.graphics2d.StrokeJoin
import com.awakekt.awake.core.graphics2d.drawPath
import com.awakekt.awake.core.graphics2d.tessellateStrokeAa
import com.awakekt.awake.core.graphics2d.toPath
import com.awakekt.awake.core.graphics2d.transform
import com.awakekt.awake.core.math2d.Rectangle
import com.awakekt.awake.core.math2d.Size2D
import kotlin.math.min
import com.awakekt.awake.core.math2d.Dp as StrokeWidth

/**
 * Primitive visual modifiers -- colours and shapes, no tokens and no state rules.
 *
 * `Style`, variants and theme tokens stay in `ui-shadcn`, which resolves them *into* these.
 * Real Compose splits the same way: `Modifier.background`/`border` here, Material's opinions
 * elsewhere. See `docs/reference/compose-engine/04-styling-theme.md`.
 */
fun Modifier.background(color: Color, shape: Shape = RectangleShape): Modifier =
    this then BackgroundElement(color, shape)

/** Compatibility spelling for the former uniform-radius API. */
fun Modifier.background(color: Color, cornerRadius: Dp): Modifier =
    background(color, RoundedCornerShape(cornerRadius))

/** Fills the node behind its content with [fill]: an image, or a frame cut into nine. */
fun Modifier.background(fill: ImageFill): Modifier = this then ImageFillBackgroundElement(fill)

/** Fills the node behind its content with [brush] in [shape]: a flat colour, or a gradient. */
fun Modifier.background(brush: Brush, shape: Shape = RectangleShape): Modifier = when (brush) {
    is Brush.SolidColor -> background(brush.color, shape)
    is Brush.LinearGradient -> this then CornerGradientElement(brush.colors, shape)
    is com.awakekt.awake.compose.ui.graphics.LinearGradient -> this then GradientBackgroundElement(brush, shape)
}

/**
 * Draws a border whose solid band sits *inside* the node's bounds.
 *
 * Inside, not centred on the edge: an outside-drawn border would overflow the space the parent
 * measured for this node, so a bordered child would overlap its sibling. The ring's centreline is
 * therefore inset by half the stroke width, putting the opaque band flush against the node's edge
 * and no further.
 *
 * **The anti-aliased edge does extend past it**, by half of `min(AA_FRINGE_PX, strokeWidth / 2)` --
 * a quarter pixel for a 1dp border, half a pixel for anything wider. The fringe is centred on the
 * band's edge, as SVG coverage is, and is transparent at its outer edge; that is simply what an
 * anti-aliased boundary is. A caller that needs a hard guarantee of nothing painted outside the
 * node wants a clip, not a narrower border.
 */
fun Modifier.border(
    width: Dp,
    color: Color,
    shape: Shape = RectangleShape,
    sides: BorderSides = BorderSides.All,
): Modifier = this then BorderElement(width, color, shape, sides)

/** Compatibility spelling for the former uniform-radius API. */
fun Modifier.border(
    width: Dp,
    color: Color,
    cornerRadius: Dp,
    sides: BorderSides = BorderSides.All,
): Modifier = border(width, color, RoundedCornerShape(cornerRadius), sides)

/**
 * The edges a [border] paints. Kept independent from any component or layout direction.
 *
 * @property top Whether the top edge is painted.
 * @property end Whether the end edge is painted.
 * @property bottom Whether the bottom edge is painted.
 * @property start Whether the start edge is painted.
 */
data class BorderSides(
    val top: Boolean = true,
    val end: Boolean = true,
    val bottom: Boolean = true,
    val start: Boolean = true,
) {
    /** Whether all four edges are painted, which lets a border trace one closed outline. */
    val isAll: Boolean get() = top && end && bottom && start

    /** Ready-made side sets. */
    companion object {
        /** Every edge painted, the default for a border. */
        val All = BorderSides()

        /** No edge painted, so the border draws nothing. */
        val None = BorderSides(false, false, false, false)
    }
}

private class ImageFillBackgroundElement(
    private val fill: ImageFill,
) : ModifierNodeElement<ImageFillBackgroundNode>() {
    override fun create(): ImageFillBackgroundNode = ImageFillBackgroundNode()
    override fun update(node: ImageFillBackgroundNode) {
        node.fill = fill
    }
    override fun equals(other: Any?): Boolean =
        this === other || (other is ImageFillBackgroundElement && fill == other.fill)
    override fun hashCode(): Int = fill.hashCode()
    override fun toString(): String = "background(imageFill)"
}

private class ImageFillBackgroundNode :
    Modifier.Node(),
    DrawModifierNode {
    lateinit var fill: ImageFill
    override fun DrawScope.draw(drawContent: () -> Unit) {
        drawImageFill(fill)
        drawContent()
    }
    override fun toString(): String = "background(imageFill)"
}

private class BackgroundElement(
    private val color: Color,
    private val shape: Shape,
) : ModifierNodeElement<BackgroundNode>() {
    override fun create(): BackgroundNode = BackgroundNode()
    override fun update(node: BackgroundNode) {
        node.color = color
        node.shape = shape
    }
    override fun equals(other: Any?): Boolean =
        this === other || (other is BackgroundElement && color == other.color && shape == other.shape)
    override fun hashCode(): Int = 31 * color.hashCode() + shape.hashCode()
    override fun toString(): String = "background($color, shape=$shape)"
}

private class BackgroundNode :
    Modifier.Node(),
    DrawModifierNode {
    lateinit var color: Color
    lateinit var shape: Shape
    private val outlines = ShapeOutlineCache()

    override fun onDetach() {
        outlines.clear()
    }

    override fun DrawScope.draw(drawContent: () -> Unit) {
        when (val outline = outlines.outline(shape, width, height, density, layoutDirection)) {
            is ShapeOutline.Rectangle -> drawRect(color = color)
            is ShapeOutline.Rounded -> drawRoundedRect(color = color, radius = outline.radius)
            is ShapeOutline.RoundedCorners -> drawPath(outline.path, color)
            is ShapeOutline.Generic -> drawPath(outline.path, color)
        }
        drawContent()
    }

    override fun toString(): String = "background($color, shape=$shape)"
}

private class BorderElement(
    private val strokeWidth: Dp,
    private val color: Color,
    private val shape: Shape,
    private val sides: BorderSides,
) : ModifierNodeElement<BorderNode>() {
    override fun create(): BorderNode = BorderNode()
    override fun update(node: BorderNode) {
        node.strokeWidth = strokeWidth
        node.color = color
        node.shape = shape
        node.sides = sides
    }
    override fun equals(other: Any?): Boolean = this === other || (
        other is BorderElement &&
            strokeWidth == other.strokeWidth &&
            color == other.color &&
            shape == other.shape &&
            sides == other.sides
        )
    override fun hashCode(): Int {
        var result = strokeWidth.hashCode()
        result = 31 * result + color.hashCode()
        result = 31 * result + shape.hashCode()
        return 31 * result + sides.hashCode()
    }
    override fun toString(): String = "border($strokeWidth, $color, shape=$shape, sides=$sides)"
}

private class BorderNode :
    Modifier.Node(),
    DrawModifierNode {
    var strokeWidth: Dp = 0.dp
    lateinit var color: Color
    lateinit var shape: Shape
    var sides: BorderSides = BorderSides.All

    // Building a border outline costs what tessellating a whole icon costs: an offset ring per
    // side, a round join per arc segment, then an anti-aliased fringe over all of it. It changes
    // only when this node's size or paint does, so it is built then rather than every frame --
    // the same reason Compose's own BorderModifierNode caches through CacheDrawModifierNode. Held
    // on the node, which outlives the frame; see LayoutNode's retained modifier chain.
    // What the cached mesh was built from, held in fields so checking it allocates nothing (#1742).
    private var builtWidth = 0
    private var builtHeight = 0
    private var builtStroke = 0f
    private var builtColor: Color? = null
    private var builtShape: Shape? = null
    private var builtSides = BorderSides.All
    private var builtDensity = 0f
    private var builtDirection = LayoutDirection.Ltr
    private var cachedMesh: ColoredTriangleMesh? = null
    private val outlines = ShapeOutlineCache()
    private var retainedMeshKey: Any = Any()

    override fun onDetach() {
        outlines.clear()
        builtColor = null
        builtShape = null
        cachedMesh = null
    }

    override fun DrawScope.draw(drawContent: () -> Unit) {
        drawContent()
        val stroke = strokeWidth.value * density
        if (stroke > 0f && sides != BorderSides.None) drawBorder(stroke)
    }

    private fun DrawScope.drawBorder(stroke: Float) {
        // A whole border on a uniformly rounded shape is one analytic quad: two triangles where the
        // tessellated ring cost about a thousand, and closer to the true band (AnalyticBorderAccuracyTest,
        // #1545). A square one stays a ring: a few dozen triangles, and exact on its square corners.
        val roundedRadius = if (sides.isAll) uniformRadius() else 0f
        if (roundedRadius > 0f) {
            drawRoundedRectBorder(color = color, radius = roundedRadius, strokeWidth = stroke)
            return
        }
        cachedMesh?.let { if (builtFrom(stroke)) return drawRetainedMesh(it, retainedMeshKey) }
        // Centred on a box inset by half the stroke width, so the ring's solid band lands inside
        // this node's bounds -- the same "inside, not centred on the edge" contract the old
        // edge-strip draw had, but as one continuous stroked outline instead of four independent
        // rects that could never represent a shared corner arc. Its anti-aliased fringe straddles
        // the band's edge; see the doc on Modifier.border.
        val inset = stroke / 2f
        val bounds = Rectangle(
            inset,
            inset,
            (width - stroke).coerceAtLeast(0f),
            (height - stroke).coerceAtLeast(0f),
        )
        // Tessellated node-local, so moving the node reuses this rather than rebuilding it.
        val mesh = borderOutlinePath(bounds, shape, sides, density, inset, layoutDirection).tessellateStrokeAa(
            DrawStroke(
                width = StrokeWidth(stroke),
                // Rounded outlines are already flattened into arc segments. Round joins prevent
                // miter spikes at those approximation points.
                join = if (shape is RoundedCornerShape) StrokeJoin.Round else StrokeJoin.Miter,
            ),
            color,
        )
        builtWidth = width
        builtHeight = height
        builtStroke = stroke
        builtColor = color
        builtShape = shape
        builtSides = sides
        builtDensity = density
        builtDirection = layoutDirection
        cachedMesh = mesh
        retainedMeshKey = Any()
        drawRetainedMesh(mesh, retainedMeshKey)
    }

    /** The radius of a uniformly rounded [shape] at this size, or 0 for any other outline. */
    private fun DrawScope.builtFrom(stroke: Float): Boolean =
        width == builtWidth && height == builtHeight && stroke == builtStroke && color == builtColor &&
            shape == builtShape && sides == builtSides && density == builtDensity && layoutDirection == builtDirection

    /** The radius of a uniformly rounded [shape] at this size, or 0 for any other outline. */
    private fun DrawScope.uniformRadius(): Float =
        (outlines.outline(shape, width, height, density, layoutDirection) as? ShapeOutline.Rounded)?.radius ?: 0f

    override fun toString(): String = "border($strokeWidth, $color, shape=$shape, sides=$sides)"
}

/**
 * The centreline a border traces: the whole perimeter, or only the sides that were asked for.
 *
 * Split out of [BorderNode] so the node's draw is "check the cache, build, hand over triangles"
 * and the shape decisions live in one place beside [partialBorderPath], which is the same kind of
 * work for the partial case.
 */
private fun borderOutlinePath(
    bounds: Rectangle,
    shape: Shape,
    sides: BorderSides,
    density: Float,
    inset: Float,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): com.awakekt.awake.core.graphics2d.DrawPath {
    if (!sides.isAll) return partialBorderPath(bounds, shape, sides, density, inset, layoutDirection)
    val outline = when (shape) {
        is RoundedCornerShape -> shape.createOutline(bounds, density, radiusInset = inset, layoutDirection = layoutDirection)
        else -> shape.createOutline(Size2D(bounds.width, bounds.height), density, layoutDirection)
    }
    return when (outline) {
        is ShapeOutline.Rectangle -> com.awakekt.awake.core.graphics2d.DrawShape.Rectangle.toPath(bounds)
        is ShapeOutline.Rounded -> com.awakekt.awake.core.graphics2d.DrawShape.RoundedRectangle(outline.radius.dp)
            .toPath(bounds)
        is ShapeOutline.RoundedCorners -> outline.path
        is ShapeOutline.Generic -> if (shape is RoundedCornerShape) {
            outline.path
        } else {
            outline.path.transform(translateX = bounds.x, translateY = bounds.y)
        }
    }
}

internal fun partialBorderPath(
    bounds: Rectangle,
    shape: Shape,
    sides: BorderSides,
    density: Float,
    inset: Float,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
) = drawPath {
    val radii = when (shape) {
        RectangleShape -> CornerRadii.Zero
        is RoundedCornerShape -> CornerRadii.of(shape, bounds, density, inset, layoutDirection)
        else -> error("Partial borders require RectangleShape or RoundedCornerShape")
    }
    val left = bounds.x
    val top = bounds.y
    val right = bounds.x + bounds.width
    val bottom = bounds.y + bounds.height

    if (sides.top) {
        moveTo(left + radii.topStart, top)
        lineTo(right - radii.topEnd, top)
    }
    if (sides.end) {
        moveTo(right, top + radii.topEnd)
        lineTo(right, bottom - radii.bottomEnd)
    }
    if (sides.bottom) {
        moveTo(right - radii.bottomEnd, bottom)
        lineTo(left + radii.bottomStart, bottom)
    }
    if (sides.start) {
        moveTo(left, bottom - radii.bottomStart)
        lineTo(left, top + radii.topStart)
    }
    if (sides.top && sides.end && radii.topEnd > 0f) {
        moveTo(right - radii.topEnd, top)
        arcTo(right - 2f * radii.topEnd, top, right, top + 2f * radii.topEnd, -90f, 90f)
    }
    if (sides.end && sides.bottom && radii.bottomEnd > 0f) {
        moveTo(right, bottom - radii.bottomEnd)
        arcTo(right - 2f * radii.bottomEnd, bottom - 2f * radii.bottomEnd, right, bottom, 0f, 90f)
    }
    if (sides.bottom && sides.start && radii.bottomStart > 0f) {
        moveTo(left + radii.bottomStart, bottom)
        arcTo(left, bottom - 2f * radii.bottomStart, left + 2f * radii.bottomStart, bottom, 90f, 90f)
    }
    if (sides.start && sides.top && radii.topStart > 0f) {
        moveTo(left, top + radii.topStart)
        arcTo(left, top, left + 2f * radii.topStart, top + 2f * radii.topStart, 180f, 90f)
    }
}

private data class CornerRadii(
    val topStart: Float,
    val topEnd: Float,
    val bottomEnd: Float,
    val bottomStart: Float,
) {
    companion object {
        val Zero = CornerRadii(0f, 0f, 0f, 0f)

        fun of(
            shape: RoundedCornerShape,
            bounds: Rectangle,
            density: Float,
            inset: Float,
            layoutDirection: LayoutDirection,
        ): CornerRadii {
            val outline = shape.createOutline(bounds, density, inset, layoutDirection)
            return when (outline) {
                is ShapeOutline.Rounded -> CornerRadii(outline.radius, outline.radius, outline.radius, outline.radius)
                is ShapeOutline.RoundedCorners -> CornerRadii(
                    outline.topLeft,
                    outline.topRight,
                    outline.bottomRight,
                    outline.bottomLeft,
                )
                else -> Zero
            }
        }
    }
}
