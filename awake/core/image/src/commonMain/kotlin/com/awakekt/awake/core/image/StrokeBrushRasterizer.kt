/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.image

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val RGBA_CHANNELS = 4
private const val ALPHA_OFFSET = 3
private const val BYTE_MASK = 0xFF
private const val MAX_BYTE = 255f
private const val INV_255 = 1f / 255f
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val ALPHA_SHIFT = 24
private const val RGB_WHITE = 0xFFFFFF
private const val DEFAULT_HARDNESS = 0.7f
private const val DEFAULT_SPACING = 0.25f
private const val DEFAULT_TOLERANCE = 0.08f
private const val HALF = 0.5f
private const val HERMITE_A = 3f
private const val HERMITE_B = 2f
private const val EPSILON = 1e-6f

/** Brush operation applied by [StrokeBrushRasterizer]. */
enum class BrushMode {
    /** Deposits color onto the target canvas using [BrushSpec.blendMode]. */
    Paint,

    /** Reduces pixel alpha smoothly according to radial brush falloff and opacity. */
    Erase,
}

/**
 * Mutable straight-alpha RGBA8 pixel canvas (bottom-row-first, matching [DecodedImage.toRgba8Bytes]
 * and [LayeredImageCompositor]) suitable for interactive 2D/3D texture painting.
 */
class RgbaCanvas(
    /** Canvas width in pixels. */
    val width: Int,
    /** Canvas height in pixels. */
    val height: Int,
    /** Tightly packed bottom-row-first straight-alpha RGBA8 pixel buffer. */
    val rgba8: ByteArray = ByteArray(width * height * RGBA_CHANNELS),
) {
    init {
        require(width > 0 && height > 0) { "RgbaCanvas dimensions must be positive: ${width}x$height" }
        require(rgba8.size == width * height * RGBA_CHANNELS) {
            "RgbaCanvas buffer size ${rgba8.size} does not match ${width}x$height"
        }
    }

    /** Returns an independent deep copy of this canvas for undo/redo snapshots. */
    fun copy(): RgbaCanvas = RgbaCanvas(width, height, rgba8.copyOf())

    /** Clears all pixels to fully transparent black (`RGBA = 0`). */
    fun clear() {
        rgba8.fill(0)
    }

    /** Wraps this canvas as an [ImageLayer.BitmapLayer] for [LayeredImageCompositor]. */
    fun asBitmapLayer(
        opacity: Float = 1f,
        blendMode: BlendMode = BlendMode.Normal,
    ): ImageLayer.BitmapLayer = ImageLayer.BitmapLayer(
        width = width,
        height = height,
        rgba8 = rgba8,
        opacity = opacity,
        blendMode = blendMode,
    )

    /** Returns a snapshot [DecodedImage] backed by a copy of the current RGBA8 pixels. */
    fun toDecodedImage(): DecodedImage = Rgba8DecodedImage(width, height, rgba8.copyOf())
}

/** Brush parameters controlling dab size, falloff, color, mode, and horizontal UV symmetry. */
data class BrushSpec(
    /** Brush radius in canvas pixels (must be positive). */
    val radiusPx: Float,
    /** Packed 24-bit RGB brush color (`0xRRGGBB`). */
    val colorRgb: Int = RGB_WHITE,
    /** Edge hardness in `[0, 1]` (`1` = crisp circle, `0` = soft airbrush). */
    val hardness: Float = DEFAULT_HARDNESS,
    /** Maximum dab opacity in `[0, 1]`. */
    val opacity: Float = 1f,
    /** Whether the brush paints color or erases alpha. */
    val mode: BrushMode = BrushMode.Paint,
    /** Pixel blend mode used when [mode] is [BrushMode.Paint]. */
    val blendMode: BlendMode = BlendMode.Normal,
    /** When `true`, stamps a mirrored dab across the horizontal center (`x = width - 1 - cx`). */
    val mirrorX: Boolean = false,
) {
    init {
        require(radiusPx > 0f && radiusPx.isFinite()) { "Brush radiusPx must be finite and positive: $radiusPx" }
    }
}

/** Tight inclusive pixel bounding box modified by one or more paint operations. */
data class DirtyRect(
    /** Minimum modified pixel X coordinate (inclusive). */
    val minX: Int,
    /** Minimum modified pixel Y coordinate (inclusive). */
    val minY: Int,
    /** Maximum modified pixel X coordinate (inclusive). */
    val maxX: Int,
    /** Maximum modified pixel Y coordinate (inclusive). */
    val maxY: Int,
) {
    /** Width of the dirty region in pixels (`0` when [isEmpty]). */
    val width: Int get() = if (isEmpty) 0 else maxX - minX + 1

    /** Height of the dirty region in pixels (`0` when [isEmpty]). */
    val height: Int get() = if (isEmpty) 0 else maxY - minY + 1

    /** Whether this rectangle covers zero pixels. */
    val isEmpty: Boolean get() = maxX < minX || maxY < minY

    /** Returns the smallest [DirtyRect] covering both `this` and [other]. */
    fun union(other: DirtyRect): DirtyRect = when {
        isEmpty -> other
        other.isEmpty -> this
        else -> DirtyRect(
            minX = min(minX, other.minX),
            minY = min(minY, other.minY),
            maxX = max(maxX, other.maxX),
            maxY = max(maxY, other.maxY),
        )
    }

    /** Constants for [DirtyRect]. */
    companion object {
        /** Empty dirty region representing zero modified pixels. */
        val Empty: DirtyRect = DirtyRect(1, 1, 0, 0)
    }
}

/**
 * Pure multiplatform CPU brush rasterizer for interactive 2D UV and 3D mesh texture painting.
 * Stamps soft/hard round dabs, interpolated strokes, contiguous flood fills, and eyedropper
 * samples directly on [RgbaCanvas] buffers while returning tight [DirtyRect] bounds for GPU upload.
 */
object StrokeBrushRasterizer {

    /** Stamps a single circular dab centered at pixel `(centerX, centerY)`. */
    fun dab(canvas: RgbaCanvas, centerX: Float, centerY: Float, brush: BrushSpec): DirtyRect {
        val primary = stampSingleDab(canvas, centerX, centerY, brush)
        if (!brush.mirrorX) return primary
        val mirrorCx = (canvas.width - 1).toFloat() - centerX
        return primary.union(stampSingleDab(canvas, mirrorCx, centerY, brush))
    }

    /**
     * Paints an interpolated brush stroke from pixel `(fromX, fromY)` to `(toX, toY)`.
     * [spacing] controls dab step distance as a fraction of [BrushSpec.radiusPx].
     */
    fun stroke(
        canvas: RgbaCanvas,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        brush: BrushSpec,
        spacing: Float = DEFAULT_SPACING,
    ): DirtyRect {
        val stepPx = max(1f, brush.radiusPx * spacing.coerceAtLeast(EPSILON))
        val dist = hypot(toX - fromX, toY - fromY)
        val steps = max(1, ceil(dist / stepPx).toInt())
        var dirty = DirtyRect.Empty
        for (i in 0..steps) {
            val t = i.toFloat() / steps.toFloat()
            val cx = fromX + (toX - fromX) * t
            val cy = fromY + (toY - fromY) * t
            dirty = dirty.union(dab(canvas, cx, cy, brush))
        }
        return dirty
    }

    /**
     * Paints an interpolated brush stroke in normalized UV `[0, 1]` space (`v = 0` bottom row,
     * matching [LayeredImageCompositor]).
     */
    fun strokeUv(
        canvas: RgbaCanvas,
        fromU: Float,
        fromV: Float,
        toU: Float,
        toV: Float,
        brush: BrushSpec,
        spacing: Float = DEFAULT_SPACING,
    ): DirtyRect {
        val maxX = (canvas.width - 1).coerceAtLeast(0).toFloat()
        val maxY = (canvas.height - 1).coerceAtLeast(0).toFloat()
        return stroke(
            canvas = canvas,
            fromX = fromU.coerceIn(0f, 1f) * maxX,
            fromY = fromV.coerceIn(0f, 1f) * maxY,
            toX = toU.coerceIn(0f, 1f) * maxX,
            toY = toV.coerceIn(0f, 1f) * maxY,
            brush = brush,
            spacing = spacing,
        )
    }

    /**
     * Contiguous 4-connected flood fill starting at `(startX, startY)` with packed RGB [colorRgb]
     * and alpha [alpha] in `[0, 1]`. Stops where channel distance exceeds [tolerance].
     */
    fun floodFill(
        canvas: RgbaCanvas,
        startX: Int,
        startY: Int,
        colorRgb: Int,
        alpha: Float = 1f,
        tolerance: Float = DEFAULT_TOLERANCE,
    ): DirtyRect {
        if (startX !in 0 until canvas.width || startY !in 0 until canvas.height) return DirtyRect.Empty
        val buf = canvas.rgba8
        val startOff = (startY * canvas.width + startX) * RGBA_CHANNELS
        val target = byteArrayOf(buf[startOff], buf[startOff + 1], buf[startOff + 2], buf[startOff + ALPHA_OFFSET])
        val fill = packRgbaBytes(colorRgb, alpha)
        val tolByte = (tolerance.coerceIn(0f, 1f) * MAX_BYTE).roundToInt()
        return if (matchesWithinTolerance(target, 0, fill, 0, tolByte)) {
            DirtyRect.Empty
        } else {
            runFloodQueue(canvas, startX, startY, target, fill, tolByte)
        }
    }

    /** Samples the pixel at `(x, y)` as packed `0xAARRGGBB` (clamped to canvas bounds). */
    fun sampleArgb(canvas: RgbaCanvas, x: Int, y: Int): Int {
        val cx = x.coerceIn(0, canvas.width - 1)
        val cy = y.coerceIn(0, canvas.height - 1)
        val off = (cy * canvas.width + cx) * RGBA_CHANNELS
        val buf = canvas.rgba8
        val r = buf[off].toInt() and BYTE_MASK
        val g = buf[off + 1].toInt() and BYTE_MASK
        val b = buf[off + 2].toInt() and BYTE_MASK
        val a = buf[off + ALPHA_OFFSET].toInt() and BYTE_MASK
        return (a shl ALPHA_SHIFT) or (r shl RED_SHIFT) or (g shl GREEN_SHIFT) or b
    }
}

private fun stampSingleDab(canvas: RgbaCanvas, cx: Float, cy: Float, brush: BrushSpec): DirtyRect {
    val opacity = brush.opacity.coerceIn(0f, 1f)
    val r = brush.radiusPx
    val minX = max(0, floor(cx - r).toInt())
    val maxX = min(canvas.width - 1, ceil(cx + r).toInt())
    val minY = max(0, floor(cy - r).toInt())
    val maxY = min(canvas.height - 1, ceil(cy + r).toInt())
    if (opacity <= 0f || minX > maxX || minY > maxY) return DirtyRect.Empty

    val sr = ((brush.colorRgb shr RED_SHIFT) and BYTE_MASK) * INV_255
    val sg = ((brush.colorRgb shr GREEN_SHIFT) and BYTE_MASK) * INV_255
    val sb = (brush.colorRgb and BYTE_MASK) * INV_255
    val innerR = r * brush.hardness.coerceIn(0f, 1f)
    val invBand = 1f / max(r - innerR, EPSILON)
    val buf = canvas.rgba8
    val w = canvas.width

    for (y in minY..maxY) {
        val dy = y.toFloat() - cy
        val rowBase = y * w
        for (x in minX..maxX) {
            val dist = hypot(x.toFloat() - cx, dy)
            if (dist <= r) {
                val strength = (computeFalloff(dist, innerR, invBand) * opacity).coerceIn(0f, 1f)
                if (strength > EPSILON) {
                    applyDabPixel(buf, (rowBase + x) * RGBA_CHANNELS, sr, sg, sb, strength, brush)
                }
            }
        }
    }
    return DirtyRect(minX, minY, maxX, maxY)
}

private fun computeFalloff(dist: Float, innerR: Float, invBand: Float): Float {
    if (dist <= innerR) return 1f
    val t = ((dist - innerR) * invBand).coerceIn(0f, 1f)
    val s = 1f - t
    return s * s * (HERMITE_A - HERMITE_B * s)
}

@Suppress("LongParameterList")
private fun applyDabPixel(
    buf: ByteArray,
    off: Int,
    sr: Float,
    sg: Float,
    sb: Float,
    strength: Float,
    brush: BrushSpec,
) {
    val dr = (buf[off].toInt() and BYTE_MASK) * INV_255
    val dg = (buf[off + 1].toInt() and BYTE_MASK) * INV_255
    val db = (buf[off + 2].toInt() and BYTE_MASK) * INV_255
    val da = (buf[off + ALPHA_OFFSET].toInt() and BYTE_MASK) * INV_255
    if (brush.mode == BrushMode.Erase) {
        buf[off + ALPHA_OFFSET] = toByte((da * (1f - strength)).coerceIn(0f, 1f))
        return
    }
    val br = if (da > 0f) blendChannel(dr, sr, brush.blendMode) else sr
    val bg = if (da > 0f) blendChannel(dg, sg, brush.blendMode) else sg
    val bb = if (da > 0f) blendChannel(db, sb, brush.blendMode) else sb
    val invSa = 1f - strength
    val outA = strength + da * invSa
    if (outA <= EPSILON) return
    val mixR = da * br + (1f - da) * sr
    val mixG = da * bg + (1f - da) * sg
    val mixB = da * bb + (1f - da) * sb
    buf[off] = toByte((strength * mixR + da * invSa * dr) / outA)
    buf[off + 1] = toByte((strength * mixG + da * invSa * dg) / outA)
    buf[off + 2] = toByte((strength * mixB + da * invSa * db) / outA)
    buf[off + ALPHA_OFFSET] = toByte(outA)
}

@Suppress("LongParameterList")
private fun runFloodQueue(
    canvas: RgbaCanvas,
    startX: Int,
    startY: Int,
    target: ByteArray,
    fill: ByteArray,
    tolByte: Int,
): DirtyRect {
    val w = canvas.width
    val h = canvas.height
    val total = w * h
    val visited = BooleanArray(total)
    val queue = IntArray(total)
    var head = 0
    var tail = 0
    val startIdx = startY * w + startX
    visited[startIdx] = true
    queue[tail++] = startIdx

    var minX = startX
    var maxX = startX
    var minY = startY
    var maxY = startY
    val buf = canvas.rgba8

    while (head < tail) {
        val idx = queue[head++]
        val x = idx % w
        val y = idx / w
        val off = idx * RGBA_CHANNELS
        buf[off] = fill[0]
        buf[off + 1] = fill[1]
        buf[off + 2] = fill[2]
        buf[off + ALPHA_OFFSET] = fill[ALPHA_OFFSET]
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
        tail = enqueueNeighbor(x - 1, y, w, h, visited, buf, target, tolByte, queue, tail)
        tail = enqueueNeighbor(x + 1, y, w, h, visited, buf, target, tolByte, queue, tail)
        tail = enqueueNeighbor(x, y - 1, w, h, visited, buf, target, tolByte, queue, tail)
        tail = enqueueNeighbor(x, y + 1, w, h, visited, buf, target, tolByte, queue, tail)
    }
    return DirtyRect(minX, minY, maxX, maxY)
}

@Suppress("LongParameterList")
private fun enqueueNeighbor(
    nx: Int,
    ny: Int,
    w: Int,
    h: Int,
    visited: BooleanArray,
    buf: ByteArray,
    target: ByteArray,
    tolByte: Int,
    queue: IntArray,
    tail: Int,
): Int {
    val valid = nx in 0 until w && ny in 0 until h
    val nIdx = if (valid) ny * w + nx else -1
    val shouldVisit = valid && !visited[nIdx] && matchesWithinTolerance(buf, nIdx * RGBA_CHANNELS, target, 0, tolByte)
    return if (shouldVisit) {
        visited[nIdx] = true
        queue[tail] = nIdx
        tail + 1
    } else {
        tail
    }
}

private fun matchesWithinTolerance(
    a: ByteArray,
    aOff: Int,
    b: ByteArray,
    bOff: Int,
    tolByte: Int,
): Boolean {
    for (c in 0 until RGBA_CHANNELS) {
        val ca = a[aOff + c].toInt() and BYTE_MASK
        val cb = b[bOff + c].toInt() and BYTE_MASK
        if (abs(ca - cb) > tolByte) return false
    }
    return true
}

private fun packRgbaBytes(colorRgb: Int, alpha: Float): ByteArray = byteArrayOf(
    ((colorRgb shr RED_SHIFT) and BYTE_MASK).toByte(),
    ((colorRgb shr GREEN_SHIFT) and BYTE_MASK).toByte(),
    (colorRgb and BYTE_MASK).toByte(),
    toByte(alpha),
)

private fun blendChannel(d: Float, s: Float, mode: BlendMode): Float = when (mode) {
    BlendMode.Normal -> s
    BlendMode.Multiply -> d * s
    BlendMode.Screen -> 1f - (1f - d) * (1f - s)
    BlendMode.Overlay -> if (d < HALF) 2f * d * s else 1f - 2f * (1f - d) * (1f - s)
    BlendMode.SoftLight -> (1f - 2f * s) * d * d + 2f * s * d
    BlendMode.Additive -> (d + s).coerceAtMost(1f)
}

private fun toByte(v: Float): Byte = (v.coerceIn(0f, 1f) * MAX_BYTE).roundToInt().coerceIn(0, BYTE_MASK).toByte()
