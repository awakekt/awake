/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.components

import com.awakekt.awake.compose.foundation.focusable
import com.awakekt.awake.compose.foundation.hoverable
import com.awakekt.awake.compose.foundation.interaction.InteractionSource
import com.awakekt.awake.compose.foundation.layout.Spacer
import com.awakekt.awake.compose.foundation.layout.fillMaxWidth
import com.awakekt.awake.compose.foundation.layout.height
import com.awakekt.awake.compose.foundation.skin.LocalSkin
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.getValue
import com.awakekt.awake.compose.runtime.mutableStateOf
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.runtime.setValue
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.ModifierNodeElement
import com.awakekt.awake.compose.ui.draw.drawBehind
import com.awakekt.awake.compose.ui.graphics.drawscope.DrawScope
import com.awakekt.awake.compose.ui.input.key.KeyEventType
import com.awakekt.awake.compose.ui.input.key.onKeyEvent
import com.awakekt.awake.compose.ui.input.pointer.PointerEvent
import com.awakekt.awake.compose.ui.input.pointer.PointerEventPass
import com.awakekt.awake.compose.ui.input.pointer.PointerEventType
import com.awakekt.awake.compose.ui.layout.onSizeChanged
import com.awakekt.awake.compose.ui.node.PointerInputNode
import com.awakekt.awake.compose.ui.platform.LocalDensity
import com.awakekt.awake.compose.ui.semantics.SemanticsProperties
import com.awakekt.awake.compose.ui.semantics.SemanticsRole
import com.awakekt.awake.compose.ui.semantics.semantics
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.input.Key
import com.awakekt.awake.ui.game.theme.GamePalette
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.gameControlHeight
import com.awakekt.awake.ui.game.theme.gamePalette
import kotlin.math.roundToInt

/**
 * Skinnable horizontal slider supporting click-to-seek, continuous pointer drag, optional discrete
 * [steps], and keyboard `ArrowLeft`/`ArrowRight`/`ArrowUp`/`ArrowDown` stepping.
 *
 * Honors [GameSkinKeys.SliderTrack] and [GameSkinKeys.SliderThumb] when present in [LocalSkin].
 */
@Suppress("LongParameterList")
context(_: Composer)
fun Slider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    min: Float = 0f,
    max: Float = 1f,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: () -> Unit = {},
    interactionSource: InteractionSource? = null,
) {
    val palette = gamePalette
    val skin = LocalSkin.current
    val density = LocalDensity.current
    val owned = remember { InteractionSource() }
    val interaction = interactionSource ?: owned
    val dragState = remember { GameSliderState() }
    val height = gameControlHeight(compact = true)
    val thumbPx = SLIDER_THUMB_SIZE.value * density
    dragState.thumbPx = thumbPx
    dragState.onFinished = onValueChangeFinished

    val resolved = applyPendingSliderInput(
        dragState = dragState,
        value = value,
        min = min,
        max = max,
        steps = steps,
        enabled = enabled,
        onValueChange = onValueChange,
    )
    val fraction = sliderFraction(resolved, min, max)

    val sliderMod = modifier
        .fillMaxWidth()
        .height(height)
        .onSizeChanged { w, _ -> dragState.widthPx = w.toFloat() }
        .hoverable(interaction, enabled = enabled)
        .focusable(enabled = enabled, interactionSource = interaction)
        .then(GameSliderPointerElement(dragState, enabled))
        .onKeyEvent { event ->
            if (!enabled || event.type != KeyEventType.Down) {
                false
            } else {
                val delta = keyStepDelta(event.key, min, max, steps)
                if (delta != 0f) {
                    dragState.pendingDelta += delta
                    dragState.revision++
                    true
                } else {
                    false
                }
            }
        }
        .semantics {
            this[SemanticsProperties.Role] = SemanticsRole.Slider
            if (!enabled) this[SemanticsProperties.Disabled] = true
        }
        .drawBehind {
            drawGameSlider(
                fraction = fraction,
                palette = palette,
                skin = skin,
                interaction = interaction,
                enabled = enabled,
            )
        }

    Spacer(sliderMod)
}

@Suppress("LongParameterList")
private fun applyPendingSliderInput(
    dragState: GameSliderState,
    value: Float,
    min: Float,
    max: Float,
    steps: Int,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
): Float {
    @Suppress("UNUSED_VARIABLE")
    val observed = dragState.revision
    val clamped = value.coerceIn(min, max)
    if (!enabled) {
        dragState.pendingX = null
        dragState.pendingDelta = 0f
        return clamped
    }
    val pointerX = dragState.pendingX
    val next = when {
        pointerX != null && dragState.widthPx > 0f -> {
            dragState.pendingX = null
            val raw = valueFromPointer(pointerX, dragState.widthPx, dragState.thumbPx, min, max)
            snapValue(raw, min, max, steps).also(onValueChange)
        }
        dragState.pendingDelta != 0f -> {
            val moved = (clamped + dragState.pendingDelta).coerceIn(min, max)
            dragState.pendingDelta = 0f
            snapValue(moved, min, max, steps).also(onValueChange)
        }
        else -> clamped
    }
    return next
}

private fun DrawScope.drawGameSlider(
    fraction: Float,
    palette: GamePalette,
    skin: com.awakekt.awake.compose.foundation.skin.Skin?,
    interaction: InteractionSource,
    enabled: Boolean,
) {
    val alpha = if (enabled) 1f else SLIDER_DISABLED_ALPHA
    val w = width.toFloat()
    val h = height.toFloat()
    val thumbPx = SLIDER_THUMB_SIZE.value * density
    val trackH = SLIDER_TRACK_HEIGHT.value * density
    val halfThumb = thumbPx / 2f
    val trackLeft = halfThumb.coerceAtMost(w / 2f)
    val trackW = (w - trackLeft * 2f).coerceAtLeast(1f)
    val trackTop = (h - trackH) / 2f
    val thumbX = trackLeft + trackW * fraction - halfThumb
    val thumbY = (h - thumbPx) / 2f

    withAlpha(alpha) {
        if (skin != null && GameSkinKeys.SliderTrack in skin) {
            skin.drawFrame(this, GameSkinKeys.SliderTrack)
        } else {
            drawRoundedRect(trackLeft, trackTop, trackW, trackH, palette.track, trackH / 2f)
            drawRoundedRectBorder(
                x = trackLeft,
                y = trackTop,
                width = trackW,
                height = trackH,
                color = palette.hairline,
                radius = trackH / 2f,
                strokeWidth = GameSpace.Hairline.value * density,
            )
        }
        val fillW = (trackW * fraction).coerceAtLeast(0f)
        if (fillW > 0f) {
            drawRoundedRect(trackLeft, trackTop, fillW, trackH, palette.accentFill, trackH / 2f)
        }
        if (skin != null && GameSkinKeys.SliderThumb in skin) {
            translate(thumbX, thumbY) {
                skin.drawStates(this, GameSkinKeys.SliderThumb, interaction, enabled)
            }
        } else {
            val thumbBorder = if (interaction.isFocused || interaction.isHovered) palette.primary else palette.border
            drawRoundedRect(thumbX, thumbY, thumbPx, thumbPx, palette.foreground, thumbPx / 2f)
            drawRoundedRectBorder(
                x = thumbX,
                y = thumbY,
                width = thumbPx,
                height = thumbPx,
                color = thumbBorder,
                radius = thumbPx / 2f,
                strokeWidth = SLIDER_THUMB_BORDER.value * density,
            )
        }
    }
}

private fun sliderFraction(value: Float, min: Float, max: Float): Float {
    val span = max - min
    return if (span <= 0f) 0f else ((value - min) / span).coerceIn(0f, 1f)
}

private fun valueFromPointer(pointerX: Float, widthPx: Float, thumbPx: Float, min: Float, max: Float): Float {
    val half = thumbPx / 2f
    val trackW = (widthPx - thumbPx).coerceAtLeast(1f)
    val fraction = ((pointerX - half) / trackW).coerceIn(0f, 1f)
    return min + fraction * (max - min)
}

private fun snapValue(value: Float, min: Float, max: Float, steps: Int): Float {
    val clamped = value.coerceIn(min, max)
    if (steps <= 0 || max <= min) return clamped
    val intervals = steps + 1
    val stepSize = (max - min) / intervals
    val index = ((clamped - min) / stepSize).roundToInt().coerceIn(0, intervals)
    return (min + index * stepSize).coerceIn(min, max)
}

private fun keyStepDelta(key: Key, min: Float, max: Float, steps: Int): Float {
    val span = (max - min).coerceAtLeast(0f)
    val step = if (steps > 0) span / (steps + 1) else span * DEFAULT_KEY_STEP_FRACTION
    return when (key) {
        Key.ArrowRight, Key.ArrowUp -> step
        Key.ArrowLeft, Key.ArrowDown -> -step
        else -> 0f
    }
}

private class GameSliderState {
    var widthPx: Float = 0f
    var thumbPx: Float = 0f
    var pendingX: Float? = null
    var pendingDelta: Float = 0f
    var onFinished: () -> Unit = {}
    var revision: Int by mutableStateOf(0)
}

private class GameSliderPointerElement(
    private val state: GameSliderState,
    private val enabled: Boolean,
) : ModifierNodeElement<GameSliderPointerNode>() {
    override fun create(): GameSliderPointerNode = GameSliderPointerNode(state, enabled)
    override fun update(node: GameSliderPointerNode) {
        node.state = state
        node.enabled = enabled
    }
    override fun toString(): String = "gameSliderPointer(enabled=$enabled)"
}

private class GameSliderPointerNode(
    var state: GameSliderState,
    var enabled: Boolean,
) : Modifier.Node(),
    PointerInputNode {
    override fun onPointerEvent(event: PointerEvent, pass: PointerEventPass) {
        if (!enabled || pass != PointerEventPass.Main) return
        when (event.type) {
            PointerEventType.Press -> {
                state.pendingX = event.x.toFloat()
                state.revision++
                event.consume()
            }
            PointerEventType.Move -> if (event.isCaptureHolder) {
                state.pendingX = event.x.toFloat()
                state.revision++
                event.consume()
            }
            PointerEventType.Release -> if (event.isCaptureHolder) {
                state.onFinished()
                event.consume()
            }
            else -> Unit
        }
    }
}

private val SLIDER_TRACK_HEIGHT: Dp = 6.dp
private val SLIDER_THUMB_SIZE: Dp = 18.dp
private val SLIDER_THUMB_BORDER: Dp = 1.5f.dp
private const val SLIDER_DISABLED_ALPHA = 0.45f
private const val DEFAULT_KEY_STEP_FRACTION = 0.05f
