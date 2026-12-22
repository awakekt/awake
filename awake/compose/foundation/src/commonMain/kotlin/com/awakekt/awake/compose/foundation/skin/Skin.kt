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
import com.awakekt.awake.core.color.Color

/**
 * An immutable set of named UI parts and optional per-part ink colors: image parts cut from a
 * sheet, procedural parts drawn directly into a [DrawScope] or from a [SurfaceStyle], or a mix of
 * both. Build it with [skin], layer overrides with [plus], provide it with [LocalSkin], and draw a
 * part by its key with [skinPart][com.awakekt.awake.compose.foundation.skin.skinPart],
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
    private val inks: Map<PartKey<*>, Map<SheetState, Color>> = emptyMap(),
    private val base: Skin? = null,
) {
    private var resolvedFor: ImageBitmap? = null
    private val resolved = HashMap<PartKey<*>, Any>()

    /** Every part this skin (and any layered base skin) declares. */
    val keys: Set<PartKey<*>> get() = if (base == null) specs.keys else base.keys + specs.keys

    /** Whether this skin (or any layered base skin) declares [key]. */
    operator fun contains(key: PartKey<*>): Boolean = key in specs || base?.contains(key) == true

    /**
     * Returns a layered [Skin] where parts and ink colors declared in [override] take precedence
     * over `this`, and any missing keys fall back to `this`. Each skin retains its own image sheet
     * resolver, allowing bitmap sheets and procedural skins to compose cleanly.
     */
    operator fun plus(override: Skin): Skin =
        Skin(override.sheet, override.pixelsPerDp, override.specs, override.inks, base = this)

    /** The part [key] names, or `null` while the sheet has not decoded or this skin lacks the part. */
    fun <R : Any> resolve(key: PartKey<R>): R? = if (key !in specs) {
        base?.resolve(key)
    } else {
        sheet()?.let { image ->
            if (image !== resolvedFor) {
                resolved.clear()
                resolvedFor = image
            }
            @Suppress("UNCHECKED_CAST")
            (resolved[key] as R?)
                ?: (specs[key] as PartSpec<R>?)?.resolve(image, pixelsPerDp)?.also { resolved[key] = it }
        }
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
        else -> base?.sliceInsets(key)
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
        else -> base?.drawFrame(scope, key) ?: false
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
        else -> base?.drawStates(scope, key, state) ?: false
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
        else -> base?.drawBar(scope, key, value, direction) ?: false
    }

    /**
     * Returns the foreground ink color declared for [key] in [state] (falling back from `Pressed`
     * or `Focused` to `Hovered` and then to `Normal`), or `null` if neither this skin nor its base
     * overrides the ink for [key].
     */
    fun ink(key: PartKey<*>, state: SheetState = SheetState.Normal): Color? =
        inks[key]?.let { resolveSheetState(it, state) } ?: base?.ink(key, state)

    /** The keys of [required] this skin does not declare, in order. */
    fun missing(required: Collection<PartKey<*>>): List<PartKey<*>> = required.filter { it !in this }

    /** Fails naming every part of [required] this skin lacks; for a test or the start of an app. */
    fun requireParts(required: Collection<PartKey<*>>) {
        val lacking = missing(required)
        require(lacking.isEmpty()) { "The skin lacks ${lacking.size} part(s): ${lacking.joinToString { it.name }}." }
    }
}

/** Declares the parts and optional ink colors of a [Skin]; see [skin]. */
class SkinBuilder internal constructor() {
    internal val specs = LinkedHashMap<PartKey<*>, PartSpec<*>>()
    internal val inks = LinkedHashMap<PartKey<*>, Map<SheetState, Color>>()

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

    /**
     * Declares [key] as a precomputed procedural [SurfaceStyle] frame with zero per-frame
     * allocations.
     */
    fun frame(
        key: FrameKey,
        surface: SurfaceStyle,
        slice: SliceInsets = SliceInsets.None,
    ) {
        val painter = SurfacePainter(surface)
        add(key, DrawnFrameSpec(slice) { painter.draw(this) })
    }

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

    /**
     * Declares [key] as precomputed procedural [SurfaceStyle] faces keyed by [SheetState].
     * [SheetState.Normal] is required; unspecified states fall back (`Pressed`/`Focused` to
     * `Hovered`, then `Normal`).
     */
    fun states(
        key: StatesKey,
        surfaces: Map<SheetState, SurfaceStyle>,
    ) {
        require(SheetState.Normal in surfaces) { "Stateful surface '${key.name}' requires a SheetState.Normal entry." }
        val painters = surfaces.mapValues { (_, style) -> SurfacePainter(style) }
        val table = Array(SheetState.entries.size) { ordinal ->
            resolveSheetState(painters, SheetState.entries[ordinal])
        }
        add(key, DrawnStatesSpec { state -> table[state.ordinal]?.draw(this) })
    }

    /** Declares a uniform foreground ink [color] for [key] across all interaction states. */
    fun ink(key: PartKey<*>, color: Color) = ink(key, mapOf(SheetState.Normal to color))

    /**
     * Declares per-state foreground ink [colors] for [key]. [SheetState.Normal] is required;
     * unspecified states fall back (`Pressed`/`Focused` to `Hovered`, then `Normal`).
     */
    fun ink(key: PartKey<*>, colors: Map<SheetState, Color>) {
        require(SheetState.Normal in colors) { "Ink colors for '${key.name}' require a SheetState.Normal entry." }
        require(inks.put(key, colors.toMap()) == null) { "Ink colors for ${key.name} are declared twice." }
    }
}

/**
 * Returns the foreground ink color declared for [key] for the interaction state resolved from
 * [source], [enabled], and [selected], or `null` when not overridden.
 */
fun Skin.ink(
    key: PartKey<*>,
    source: InteractionSource,
    enabled: Boolean = true,
    selected: Boolean = false,
): Color? = ink(key, buttonState(source, enabled, selected))

private fun <T> resolveSheetState(map: Map<SheetState, T>, state: SheetState): T? {
    val fallback = when (state) {
        SheetState.Pressed, SheetState.Focused -> SheetState.Hovered
        else -> null
    }
    return map[state] ?: fallback?.let(map::get) ?: map[SheetState.Normal]
}

/**
 * Builds a procedural [Skin] without an image sheet: declare parts with the drawing or
 * [SurfaceStyle] overloads of [SkinBuilder.frame], [SkinBuilder.states], and [SkinBuilder.bar].
 * [pixelsPerDp] scales any [SliceInsets] declared on those parts.
 */
fun skin(pixelsPerDp: Float = 1f, declare: SkinBuilder.() -> Unit): Skin =
    skin({ null }, pixelsPerDp, declare)

/**
 * Builds a [Skin] from the sheet [image] (a function, for a decode that finishes later) and the
 * parts [declare] adds. [pixelsPerDp] is the art's scale, as [com.awakekt.awake.compose.ui.graphics.ImageFill] takes it.
 */
fun skin(image: () -> ImageBitmap?, pixelsPerDp: Float = 1f, declare: SkinBuilder.() -> Unit): Skin {
    val builder = SkinBuilder().apply(declare)
    return Skin(image, pixelsPerDp, builder.specs.toMap(), builder.inks.toMap())
}

/** Builds a [Skin] from an already decoded [image]; see the function form. */
fun skin(image: ImageBitmap, pixelsPerDp: Float = 1f, declare: SkinBuilder.() -> Unit): Skin =
    skin({ image }, pixelsPerDp, declare)
