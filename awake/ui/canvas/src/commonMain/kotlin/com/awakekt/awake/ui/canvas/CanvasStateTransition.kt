/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("LongParameterList")

package com.awakekt.awake.ui.canvas

import com.awakekt.awake.compose.foundation.background
import com.awakekt.awake.compose.foundation.border
import com.awakekt.awake.compose.foundation.style.StyleScope
import com.awakekt.awake.compose.foundation.style.StyleState
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.runtime.rememberGroup
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.draw.alpha
import com.awakekt.awake.compose.ui.draw.dropShadow
import com.awakekt.awake.compose.ui.graphics.Brush
import com.awakekt.awake.compose.ui.graphics.ImageBitmap
import com.awakekt.awake.compose.ui.graphics.ImageFill
import com.awakekt.awake.compose.ui.graphics.RoundedCornerShape
import com.awakekt.awake.compose.ui.graphics.Shape
import com.awakekt.awake.compose.ui.graphics.shadow.Shadow
import com.awakekt.awake.compose.ui.platform.FrameStep
import com.awakekt.awake.compose.ui.platform.LocalFrameClock
import com.awakekt.awake.compose.ui.unit.DpOffset
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color

context(_: Composer)
internal fun rememberCanvasStyleState(
    style: CanvasStyle,
    baseBack: Color,
    baseText: Color,
    state: StyleState,
    isDisabled: Boolean,
    themeTransitionSeconds: Float?,
): ResolvedCanvasState = rememberGroup(CanvasStyleStateGroup) {
    val clock = LocalFrameClock.current
    val transition = remember { CanvasStyleTransition() }
    // Once a frame, however many times the frame composes this (#1764).
    val step = remember { FrameStep() }
    val mask = stateMask(state, isDisabled)
    val duration = style.transitionSeconds ?: themeTransitionSeconds ?: 0f
    val target = transition.targetFor(style, baseBack, baseText, state, isDisabled, mask)
    // The clock only while a transition runs or starts: a settled element reads none (#1512).
    val delta = if (transition.moves(mask, duration)) step.delta(clock) else 0f
    transition.advance(target, mask, duration, delta)
}

internal data class ResolvedCanvasState(
    val fill: ResolvedCanvasFill,
    val images: List<CanvasImage>,
    val borderColor: Color?,
    val textColor: Color,
    val shadow: ResolvedCanvasShadow?,
    val alpha: Float,
    val scale: Float,
) {
    /** The topmost [ImageFill] among [images] that resolves against [bitmaps], or null when none does. */
    fun resolveImageFill(bitmaps: Map<String, ImageBitmap>): ImageFill? {
        for (i in images.lastIndex downTo 0) {
            val fill = images[i].fill(bitmaps)
            if (fill != null) return fill
        }
        return null
    }

    fun applyTo(
        scope: StyleScope,
        style: CanvasStyle,
        bitmaps: Map<String, ImageBitmap>,
        applyAlpha: Boolean = true,
        extraAlpha: Float = 1f,
    ) {
        style.cornerRadius?.let { scope.cornerRadius(it.dp) }
        shadow?.let { scope.dropShadow(it.toShadow()) }
        fill.applyTo(scope)
        resolveImageFill(bitmaps)?.let(scope::backgroundImage)
        scope.textColor(textColor)
        val combinedAlpha = (alpha * extraAlpha).coerceIn(0f, 1f)
        if (applyAlpha && combinedAlpha < 1f) scope.alpha(combinedAlpha)
        val borderWidth = style.borderWidth
        if (borderWidth != null && borderWidth > 0f && borderColor != null) {
            scope.border(borderWidth.dp, borderColor)
        }
    }

    /**
     * Applies this resolved canvas surface directly as Compose modifiers without allocating a
     * per-frame `Style { }`, `ResolvedStyle`, or invisible transparent background quad (#1512).
     */
    fun applySurface(
        base: Modifier,
        cornerRadius: Float,
        borderWidth: Float,
        imageFill: ImageFill?,
        applyAlpha: Boolean,
        extraAlpha: Float,
    ): Modifier {
        val combinedAlpha = (alpha * extraAlpha).coerceIn(0f, 1f)
        val faded = if (applyAlpha && combinedAlpha < 1f) base.alpha(combinedAlpha) else base
        val hasFill = fill.hasVisibleFill()
        val hasBorder = borderWidth > 0f && borderColor != null
        val shape = surfaceShape(cornerRadius, shadow != null || hasFill || hasBorder)
        return applySurfaceLayers(faded, shape, hasFill, hasBorder, borderWidth, imageFill)
    }

    private fun applySurfaceLayers(
        base: Modifier,
        shape: Shape?,
        hasFill: Boolean,
        hasBorder: Boolean,
        borderWidth: Float,
        imageFill: ImageFill?,
    ): Modifier {
        var modifier = base
        if (shadow != null && shape != null) modifier = modifier.dropShadow(shape, shadow.toShadow())
        if (hasFill && shape != null) modifier = fill.applyBackground(modifier, shape)
        if (imageFill != null) modifier = modifier.background(imageFill)
        if (hasBorder && shape != null && borderColor != null) modifier = modifier.border(borderWidth.dp, borderColor, shape)
        return modifier
    }

    fun lerpTo(target: ResolvedCanvasState, t: Float): ResolvedCanvasState = ResolvedCanvasState(
        fill = fill.lerpTo(target.fill, t),
        images = target.images,
        borderColor = lerpOptionalColor(borderColor, target.borderColor, t),
        textColor = lerpPremultiplied(textColor, target.textColor, t),
        shadow = ResolvedCanvasShadow.lerp(shadow, target.shadow, t),
        alpha = lerpFloat(alpha, target.alpha, t),
        scale = lerpFloat(scale, target.scale, t),
    )
}

private fun surfaceShape(cornerRadius: Float, needed: Boolean): Shape? = when {
    !needed -> null
    cornerRadius == 0f -> ZeroCanvasCornerShape
    else -> RoundedCornerShape(cornerRadius.dp)
}

internal sealed interface ResolvedCanvasFill {
    fun applyTo(scope: StyleScope)

    fun hasVisibleFill(): Boolean

    fun applyBackground(modifier: Modifier, shape: Shape): Modifier

    fun lerpTo(target: ResolvedCanvasFill, t: Float): ResolvedCanvasFill

    data class Solid(val color: Color) : ResolvedCanvasFill {
        override fun applyTo(scope: StyleScope) = scope.background(color)

        override fun hasVisibleFill(): Boolean = color.a > 0f

        override fun applyBackground(modifier: Modifier, shape: Shape): Modifier = modifier.background(color, shape)

        override fun lerpTo(target: ResolvedCanvasFill, t: Float): ResolvedCanvasFill = when (target) {
            is Solid -> Solid(lerpPremultiplied(color, target.color, t))
            is Gradient -> toGradient(target.horizontal).lerpGradient(target, t)
        }

        fun toGradient(horizontal: Boolean): Gradient = Gradient(color, null, color, horizontal)
    }

    data class Gradient(
        val start: Color,
        val middle: Color?,
        val end: Color,
        val horizontal: Boolean,
    ) : ResolvedCanvasFill {
        private fun toBrush(): Brush = if (middle != null) {
            val stops = listOf(start, middle, end)
            if (horizontal) Brush.horizontalGradient(stops) else Brush.verticalGradient(stops)
        } else {
            if (horizontal) Brush.horizontal(start, end) else Brush.vertical(start, end)
        }

        override fun applyTo(scope: StyleScope) {
            scope.background(toBrush())
        }

        override fun hasVisibleFill(): Boolean = true

        override fun applyBackground(modifier: Modifier, shape: Shape): Modifier = modifier.background(toBrush(), shape)

        override fun lerpTo(target: ResolvedCanvasFill, t: Float): ResolvedCanvasFill = when (target) {
            is Solid -> lerpGradient(target.toGradient(horizontal), t)
            is Gradient -> if (horizontal == target.horizontal) {
                lerpGradient(target, t)
            } else if (t < HALF) {
                this
            } else {
                target
            }
        }

        fun lerpGradient(target: Gradient, t: Float): Gradient {
            val mid = if (middle == null && target.middle == null) {
                null
            } else {
                val fromMid = middle ?: lerpPremultiplied(start, end, HALF)
                val toMid = target.middle ?: lerpPremultiplied(target.start, target.end, HALF)
                lerpPremultiplied(fromMid, toMid, t)
            }
            return Gradient(
                start = lerpPremultiplied(start, target.start, t),
                middle = mid,
                end = lerpPremultiplied(end, target.end, t),
                horizontal = horizontal,
            )
        }
    }

    companion object {
        val TransparentSolid: Solid = Solid(Color.Transparent)

        fun solid(color: Color): Solid = if (color == Color.Transparent) TransparentSolid else Solid(color)

        fun of(gradient: CanvasGradient): Gradient = Gradient(
            start = colorOf(gradient.start, Color.Transparent),
            middle = gradient.middle?.let { colorOf(it, Color.Transparent) },
            end = colorOf(gradient.end, Color.Transparent),
            horizontal = gradient.horizontal,
        )

        fun resolve(
            style: CanvasStyle,
            baseBack: Color,
            s0: CanvasStateStyle?,
            s1: CanvasStateStyle?,
            s2: CanvasStateStyle?,
        ): ResolvedCanvasFill {
            var fill: ResolvedCanvasFill = solid(baseBack)
            style.background?.let { fill = solid(colorOf(it, Color.Transparent)) }
            style.gradient?.let { fill = of(it) }
            s0?.let { fill = applyStateFill(fill, it) }
            s1?.let { fill = applyStateFill(fill, it) }
            s2?.let { fill = applyStateFill(fill, it) }
            return fill
        }

        private fun applyStateFill(current: ResolvedCanvasFill, active: CanvasStateStyle): ResolvedCanvasFill {
            var fill = current
            active.background?.let { fill = solid(colorOf(it, Color.Transparent)) }
            active.gradient?.let { fill = of(it) }
            return fill
        }
    }
}

internal data class ResolvedCanvasShadow(
    val color: Color,
    val offsetX: Float,
    val offsetY: Float,
    val blur: Float,
    val spread: Float,
) {
    fun toShadow(): Shadow = Shadow(
        radius = blur.coerceAtLeast(0f).dp,
        color = color,
        spread = spread.dp,
        offset = DpOffset(offsetX.dp, offsetY.dp),
    )

    companion object {
        fun of(shadow: CanvasShadow): ResolvedCanvasShadow = ResolvedCanvasShadow(
            color = colorOf(shadow.color, Color.Transparent),
            offsetX = shadow.offsetX,
            offsetY = shadow.offsetY,
            blur = shadow.blur.coerceAtLeast(0f),
            spread = shadow.spread,
        )

        fun lerp(a: ResolvedCanvasShadow?, b: ResolvedCanvasShadow?, t: Float): ResolvedCanvasShadow? = when {
            a == null && b == null -> null
            a == null && b != null -> b.copy(color = b.color.withAlpha(b.color.a * t))
            a != null && b == null -> a.copy(color = a.color.withAlpha(a.color.a * (1f - t)))
            else -> {
                val from = checkNotNull(a)
                val to = checkNotNull(b)
                ResolvedCanvasShadow(
                    color = lerpPremultiplied(from.color, to.color, t),
                    offsetX = lerpFloat(from.offsetX, to.offsetX, t),
                    offsetY = lerpFloat(from.offsetY, to.offsetY, t),
                    blur = lerpFloat(from.blur, to.blur, t),
                    spread = lerpFloat(from.spread, to.spread, t),
                )
            }
        }
    }
}

internal fun CanvasStyle.resolveState(
    baseBack: Color,
    baseText: Color,
    state: StyleState,
    isDisabled: Boolean,
): ResolvedCanvasState {
    val s0 = if (state.isHovered) hovered else null
    val s1 = if (state.isPressed) pressed else null
    val s2 = if (isDisabled) disabled ?: CanvasStyle.DIMMED else null
    val resolvedBorder = pickOverride(borderColor, s0?.borderColor, s1?.borderColor, s2?.borderColor)
        ?.let { colorOf(it, Color.Transparent) }
    val resolvedText = pickOverride(textColor, s0?.textColor, s1?.textColor, s2?.textColor)
        ?.let { colorOf(it, Color.White) } ?: baseText
    val resolvedShadow = pickOverride(shadow, s0?.shadow, s1?.shadow, s2?.shadow)?.let(ResolvedCanvasShadow::of)
    val resolvedAlpha = (pickOverride(alpha, s0?.alpha, s1?.alpha, s2?.alpha) ?: 1f).coerceIn(0f, 1f)
    val rawScale = pickOverride(null, s0?.scale, s1?.scale, s2?.scale)
    val resolvedScale = if (rawScale != null && rawScale.isFinite()) rawScale.coerceAtLeast(0f) else 1f
    return ResolvedCanvasState(
        fill = ResolvedCanvasFill.resolve(this, baseBack, s0, s1, s2),
        images = resolvePictures(image, s0?.image, s1?.image, s2?.image),
        borderColor = resolvedBorder,
        textColor = resolvedText,
        shadow = resolvedShadow,
        alpha = resolvedAlpha,
        scale = resolvedScale,
    )
}

private fun <T> pickOverride(base: T?, s0: T?, s1: T?, s2: T?): T? = s2 ?: s1 ?: s0 ?: base

private fun resolvePictures(
    base: CanvasImage?,
    s0: CanvasImage?,
    s1: CanvasImage?,
    s2: CanvasImage?,
): List<CanvasImage> {
    val hasBase = base != null || s0 != null
    val hasActive = s1 != null || s2 != null
    if (!hasBase && !hasActive) return emptyList()
    val list = ArrayList<CanvasImage>(4)
    if (base != null) list.add(base)
    if (s0 != null) list.add(s0)
    if (s1 != null) list.add(s1)
    if (s2 != null) list.add(s2)
    return list
}

private class CanvasStyleTransition {
    private var initialized = false
    private var mask = 0
    private var from: ResolvedCanvasState? = null
    private var current: ResolvedCanvasState? = null
    private var duration = 0f
    private var elapsed = 0f

    // Memoized target for unchanged (style, baseBack, baseText, mask) so steady-state frames allocate nothing (#1512).
    private var cachedStyle: CanvasStyle? = null
    private var cachedBaseBack: Color? = null
    private var cachedBaseText: Color? = null
    private var cachedMask: Int = -1
    private var cachedTarget: ResolvedCanvasState? = null

    fun targetFor(
        style: CanvasStyle,
        baseBack: Color,
        baseText: Color,
        state: StyleState,
        isDisabled: Boolean,
        stateMask: Int,
    ): ResolvedCanvasState {
        val last = cachedTarget
        val sameColors = stateMask == cachedMask && baseBack == cachedBaseBack && baseText == cachedBaseText
        val sameStyle = style === cachedStyle || style == cachedStyle
        if (last != null && sameColors && sameStyle) return last
        return style.resolveState(baseBack, baseText, state, isDisabled).also { resolved ->
            cachedStyle = style
            cachedBaseBack = baseBack
            cachedBaseText = baseText
            cachedMask = stateMask
            cachedTarget = resolved
        }
    }

    /** Whether [advance] with [stateMask] and [durationSeconds] would move time: a transition runs, or starts. */
    fun moves(stateMask: Int, durationSeconds: Float): Boolean =
        initialized && (duration > 0f || (stateMask != mask && durationSeconds.isFinite() && durationSeconds > 0f))

    fun advance(target: ResolvedCanvasState, stateMask: Int, durationSeconds: Float, deltaSeconds: Float): ResolvedCanvasState {
        val cleanDuration = if (durationSeconds.isFinite() && durationSeconds > 0f) durationSeconds else 0f
        val firstFrame = !initialized
        if (firstFrame) {
            initialized = true
            mask = stateMask
        } else if (stateMask != mask) {
            from = current ?: target
            mask = stateMask
            duration = cleanDuration
            elapsed = 0f
        }
        val resolved = if (firstFrame || cleanDuration <= 0f || duration <= 0f) {
            from = null
            duration = 0f
            target
        } else {
            elapsed += if (deltaSeconds.isFinite() && deltaSeconds > 0f) deltaSeconds else 0f
            val t = (elapsed / duration).coerceIn(0f, 1f)
            if (t >= 1f) {
                from = null
                duration = 0f
                target
            } else {
                (from ?: target).lerpTo(target, t)
            }
        }
        current = resolved
        return resolved
    }
}

private val ZeroCanvasCornerShape: Shape = RoundedCornerShape(0.dp)

private fun stateMask(state: StyleState, isDisabled: Boolean): Int =
    (if (state.isHovered) HOVERED_BIT else 0) or
        (if (state.isPressed) PRESSED_BIT else 0) or
        (if (isDisabled) DISABLED_BIT else 0)

private fun lerpOptionalColor(a: Color?, b: Color?, t: Float): Color? = when {
    a == null && b == null -> null
    a == null && b != null -> b.withAlpha(b.a * t)
    a != null && b == null -> a.withAlpha(a.a * (1f - t))
    else -> lerpPremultiplied(checkNotNull(a), checkNotNull(b), t)
}

/** Interpolates in premultiplied RGBA so fading to or from transparent never passes through dark grey. */
private fun lerpPremultiplied(a: Color, b: Color, t: Float): Color {
    val alpha = lerpFloat(a.a, b.a, t).coerceIn(0f, 1f)
    if (alpha <= 0f) return Color.Transparent
    val r = (lerpFloat(a.r * a.a, b.r * b.a, t) / alpha).coerceIn(0f, 1f)
    val g = (lerpFloat(a.g * a.a, b.g * b.a, t) / alpha).coerceIn(0f, 1f)
    val blue = (lerpFloat(a.b * a.a, b.b * b.a, t) / alpha).coerceIn(0f, 1f)
    return Color(r, g, blue, alpha)
}

private fun lerpFloat(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private object CanvasStyleStateGroup

private const val HOVERED_BIT = 1
private const val PRESSED_BIT = 2
private const val DISABLED_BIT = 4
private const val HALF = 0.5f
