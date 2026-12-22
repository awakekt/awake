/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.foundation.skin

import com.awakekt.awake.compose.foundation.interaction.InteractionSource
import com.awakekt.awake.compose.foundation.sheet.SheetAxis
import com.awakekt.awake.compose.foundation.sheet.SheetState
import com.awakekt.awake.compose.foundation.sheet.SliceInsets
import com.awakekt.awake.compose.foundation.sheet.buttonState
import com.awakekt.awake.compose.ui.graphics.FillDirection
import com.awakekt.awake.compose.ui.graphics.ImageBitmap
import com.awakekt.awake.compose.ui.graphics.ImageFill
import com.awakekt.awake.compose.ui.graphics.drawImageFill
import com.awakekt.awake.compose.ui.graphics.drawImageFillBar
import com.awakekt.awake.compose.ui.graphics.drawscope.DrawScope

/**
 * An immutable set of named UI parts: either image parts cut from a sheet, procedural parts drawn
 * directly into a [DrawScope], or a mix of both. Build it with [skin], provide it with
 * [LocalSkin], and draw a part by its key with [skinPart][com.awakekt.awake.compose.foundation.skin.skinPart],
 * [skinBar][com.awakekt.awake.compose.foundation.skin.skinBar], or [drawFrame]/[drawStates]/[drawBar].
 *
 * **Before a bitmap sheet has decoded** [resolve] answers `null` and bitmap parts draw nothing: no
 * crash, no placeholder. Procedural parts draw immediately with no image sheet required. The sheet
 * is read through a function so a web host can hand it over once its decode finishes; bitmap parts
 * resolve on first use and are reused until the function answers a different image, so a draw does
 * one map read and allocates nothing.
 *
 * Not thread-safe: resolve and draw on the thread that draws.
 */
class Skin internal constructor(
    private val sheet: () -> ImageBitmap?,
    /** The art's scale: source pixels per dp. */
    val pixelsPerDp: Float,
    private val specs: Map<PartKey<*>, PartSpec<*>>,
) {
    private var resolvedFor: ImageBitmap? = null
    private val resolved = HashMap<PartKey<*>, Any>()

    /** Every part this skin declares. */
    val keys: Set<PartKey<*>> get() = specs.keys

    /** Whether this skin declares [key]. */
    operator fun contains(key: PartKey<*>): Boolean = key in specs

    /** The part [key] names, or `null` while the sheet has not decoded or this skin lacks the part. */
    fun <R : Any> resolve(key: PartKey<R>): R? {
        val image = sheet() ?: return null
        if (image !== resolvedFor) {
            resolved.clear()
            resolvedFor = image
        }
        @Suppress("UNCHECKED_CAST")
        return (resolved[key] as R?) ?: (specs[key] as PartSpec<R>?)?.resolve(image, pixelsPerDp)?.also { resolved[key] = it }
    }

    /**
     * The nine-slice insets of the frame or bar [key] names, in [pixelsPerDp] units, or `null` if
     * this skin lacks it. Known before any sheet has decoded, so a layout can pad by it from the
     * first frame.
     */
    fun sliceInsets(key: PartKey<ImageFill>): SliceInsets? = when (val spec = specs[key]) {
        is FrameSpec -> spec.slice
        is DrawnFrameSpec -> spec.slice
        is DrawnBarSpec -> spec.slice
        else -> null
    }

    /**
     * Paints the [key] frame into [scope] -- either its procedural draw callback or its resolved
     * nine-slice image -- and returns `true` when something was painted (`false` if this skin lacks
     * [key] or its bitmap sheet has not decoded yet).
     */
    fun drawFrame(scope: DrawScope, key: FrameKey): Boolean = when (val spec = specs[key]) {
        is DrawnFrameSpec -> {
            spec.draw(scope)
            true
        }
        is FrameSpec -> resolve(key)?.let {
            scope.drawImageFill(it)
            true
        } ?: false
        else -> false
    }

    /**
     * Paints the [key] state face into [scope] for the interaction state resolved from [source],
     * [enabled], and [selected], returning `true` when something was painted.
     */
    fun drawStates(
        scope: DrawScope,
        key: StatesKey,
        source: InteractionSource,
        enabled: Boolean = true,
        selected: Boolean = false,
    ): Boolean = drawStates(scope, key, buttonState(source, enabled, selected))

    /**
     * Paints the [key] state face into [scope] for [state], returning `true` when something was
     * painted.
     */
    fun drawStates(scope: DrawScope, key: StatesKey, state: SheetState): Boolean = when (val spec = specs[key]) {
        is DrawnStatesSpec -> {
            spec.draw(scope, state)
            true
        }
        is StatesSpec -> resolve(key)?.let {
            scope.drawImageFill(it.fill(state))
            true
        } ?: false
        else -> false
    }

    /**
     * Paints the [key] bar filled to [value] (`0f..1f`) along [direction] into [scope], returning
     * `true` when something was painted.
     */
    fun drawBar(
        scope: DrawScope,
        key: BarKey,
        value: Float,
        direction: FillDirection = FillDirection.LeftToRight,
    ): Boolean = when (val spec = specs[key]) {
        is DrawnBarSpec -> {
            spec.draw(scope, value.coerceIn(0f, 1f), direction)
            true
        }
        is FrameSpec -> resolve(key)?.let {
            scope.drawImageFillBar(it, value, direction)
            true
        } ?: false
        else -> false
    }

    /** The keys of [required] this skin does not declare, in order. */
    fun missing(required: Collection<PartKey<*>>): List<PartKey<*>> = required.filter { it !in specs }

    /** Fails naming every part of [required] this skin lacks; for a test or the start of an app. */
    fun requireParts(required: Collection<PartKey<*>>) {
        val lacking = missing(required)
        require(lacking.isEmpty()) { "The skin lacks ${lacking.size} part(s): ${lacking.joinToString { it.name }}." }
    }
}

/** Declares the parts of a [Skin]; see [skin]. */
class SkinBuilder internal constructor() {
    internal val specs = LinkedHashMap<PartKey<*>, PartSpec<*>>()

    private fun add(key: PartKey<*>, spec: PartSpec<*>) {
        require(specs.put(key, spec) == null) { "The part ${key.name} is declared twice." }
    }

    /** Declares [key] as the [rect] of the sheet, cut by [slice]; edges and centre repeat per the flags. */
    fun frame(
        key: FrameKey,
        rect: SheetRect,
        slice: SliceInsets = SliceInsets.None,
        repeatEdges: Boolean = false,
        repeatCenter: Boolean = false,
        hollow: Boolean = false,
    ) = add(key, FrameSpec(rect, slice, repeatEdges, repeatCenter, hollow))

    /**
     * Declares [key] as a procedural frame drawn by [draw]. Optional [slice] insets (in the skin's
     * [Skin.pixelsPerDp] units) let containers such as cards pad their content clear of the border.
     */
    fun frame(
        key: FrameKey,
        slice: SliceInsets = SliceInsets.None,
        draw: DrawScope.() -> Unit,
    ) = add(key, DrawnFrameSpec(slice, draw))

    /** Declares [key] as a bar fill, the [rect] of the sheet cut by [slice] so its end caps stay whole. */
    fun bar(key: BarKey, rect: SheetRect, slice: SliceInsets = SliceInsets.None, repeatEdges: Boolean = false) =
        add(key, FrameSpec(rect, slice, repeatEdges, repeatCenter = false, hollow = false))

    /**
     * Declares [key] as a procedural bar fill drawn by [draw] for the current progress `value`
     * (`0f..1f`) and [FillDirection]. Optional [slice] insets are reported via [Skin.sliceInsets].
     */
    fun bar(
        key: BarKey,
        slice: SliceInsets = SliceInsets.None,
        draw: DrawScope.(value: Float, direction: FillDirection) -> Unit,
    ) = add(key, DrawnBarSpec(slice, draw))

    /**
     * Declares [key] as [states] laid out in equal frames along [axis] inside [rect], so [rect] is
     * the whole strip, not one frame. Each frame is cut by [slice]; [tiled] repeats edges and centre.
     */
    fun states(
        key: StatesKey,
        rect: SheetRect,
        states: List<SheetState> = listOf(SheetState.Normal, SheetState.Hovered, SheetState.Pressed, SheetState.Disabled),
        axis: SheetAxis = SheetAxis.Row,
        slice: SliceInsets = SliceInsets.None,
        tiled: Boolean = false,
    ) = add(key, StatesSpec(rect, states, axis, slice, tiled))

    /**
     * Declares [key] as a procedural stateful face drawn by [draw] for the widget's resolved
     * [SheetState] (normal, hovered, pressed, disabled, selected, or focused).
     */
    fun states(
        key: StatesKey,
        draw: DrawScope.(SheetState) -> Unit,
    ) = add(key, DrawnStatesSpec(draw))
}

/**
 * Builds a procedural [Skin] without an image sheet: declare parts with the drawing overloads of
 * [SkinBuilder.frame], [SkinBuilder.states], and [SkinBuilder.bar]. [pixelsPerDp] scales any
 * [SliceInsets] declared on those parts.
 */
fun skin(pixelsPerDp: Float = 1f, declare: SkinBuilder.() -> Unit): Skin =
    skin({ null }, pixelsPerDp, declare)

/**
 * Builds a [Skin] from the sheet [image] (a function, for a decode that finishes later) and the
 * parts [declare] adds. [pixelsPerDp] is the art's scale, as [com.awakekt.awake.compose.ui.graphics.ImageFill] takes it.
 */
fun skin(image: () -> ImageBitmap?, pixelsPerDp: Float = 1f, declare: SkinBuilder.() -> Unit): Skin {
    val builder = SkinBuilder().apply(declare)
    return Skin(image, pixelsPerDp, builder.specs.toMap())
}

/** Builds a [Skin] from an already decoded [image]; see the function form. */
fun skin(image: ImageBitmap, pixelsPerDp: Float = 1f, declare: SkinBuilder.() -> Unit): Skin =
    skin({ image }, pixelsPerDp, declare)
