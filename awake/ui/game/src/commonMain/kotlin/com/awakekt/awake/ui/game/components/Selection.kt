/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.components

import com.awakekt.awake.compose.foundation.Canvas
import com.awakekt.awake.compose.foundation.focusable
import com.awakekt.awake.compose.foundation.hoverable
import com.awakekt.awake.compose.foundation.interaction.InteractionSource
import com.awakekt.awake.compose.foundation.layout.Arrangement
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.defaultMinSize
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.foundation.selection.selectable
import com.awakekt.awake.compose.foundation.selection.toggleable
import com.awakekt.awake.compose.foundation.skin.LocalSkin
import com.awakekt.awake.compose.foundation.skin.Skin
import com.awakekt.awake.compose.foundation.skin.skinPart
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.input.key.onKeyEvent
import com.awakekt.awake.compose.ui.semantics.SemanticsProperties
import com.awakekt.awake.compose.ui.semantics.SemanticsRole
import com.awakekt.awake.compose.ui.semantics.semantics
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.graphics2d.DrawStroke
import com.awakekt.awake.core.graphics2d.StrokeCap
import com.awakekt.awake.core.graphics2d.StrokeJoin
import com.awakekt.awake.core.graphics2d.drawPath
import com.awakekt.awake.ui.game.theme.GamePalette
import com.awakekt.awake.ui.game.theme.GameRadius
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.gameControlHeight
import com.awakekt.awake.ui.game.theme.gameMetrics
import com.awakekt.awake.ui.game.theme.gamePalette
import com.awakekt.awake.ui.game.theme.isGameTouch

/**
 * Skinnable binary toggle switch with keyboard `Enter`/`Space` support and touch-safe hit target.
 *
 * Honors [GameSkinKeys.SwitchTrack] and [GameSkinKeys.SwitchThumb] when declared in [LocalSkin].
 */
context(_: Composer)
fun Switch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: InteractionSource? = null,
) {
    val palette = gamePalette
    val skin = LocalSkin.current
    val owned = remember { InteractionSource() }
    val interaction = interactionSource ?: owned
    val touch = isGameTouch

    val interactive = modifier
        .let { if (touch) it.defaultMinSize(minHeight = gameMetrics.touchTargetHeight) else it }
        .hoverable(interaction, enabled = enabled)
        .toggleable(
            value = checked,
            enabled = enabled,
            role = SemanticsRole.Switch,
            interactionSource = interaction,
            onValueChange = onCheckedChange,
        )
        .focusable(enabled = enabled, interactionSource = interaction)
        .onKeyEvent { event ->
            if (enabled && isActivationKey(event)) {
                onCheckedChange(!checked)
                true
            } else {
                false
            }
        }

    Box(interactive, contentAlignment = Alignment.Center) {
        GameSwitchTrack(skin, palette, interaction, checked, enabled)
    }
}

context(_: Composer)
private fun GameSwitchTrack(
    skin: Skin?,
    palette: GamePalette,
    interaction: InteractionSource,
    checked: Boolean,
    enabled: Boolean,
) {
    val trackMod = Modifier.size(SWITCH_TRACK_W, SWITCH_TRACK_H)
    if (skin != null && GameSkinKeys.SwitchTrack in skin) {
        Box(trackMod.skinPart(GameSkinKeys.SwitchTrack, interaction, enabled, selected = checked)) {
            val thumbAlign = if (checked) Alignment.CenterEnd else Alignment.CenterStart
            val thumbMod = Modifier.align(thumbAlign).size(SWITCH_THUMB_SIZE)
            if (GameSkinKeys.SwitchThumb in skin) {
                Box(thumbMod.skinPart(GameSkinKeys.SwitchThumb, interaction, enabled, selected = checked))
            } else {
                Canvas(thumbMod) {
                    val sizePx = width.toFloat().coerceAtMost(height.toFloat())
                    drawRoundedRect(0f, 0f, sizePx, sizePx, palette.primaryForeground, sizePx / 2f)
                }
            }
        }
    } else {
        Canvas(trackMod) {
            val alpha = if (enabled) 1f else SELECTION_DISABLED_ALPHA
            withAlpha(alpha) {
                val w = width.toFloat()
                val h = height.toFloat()
                val fill = if (checked) palette.accentFill else palette.muted
                val edge = if (checked) palette.accentFill else palette.border
                drawRoundedRect(0f, 0f, w, h, fill, h / 2f)
                drawRoundedRectBorder(
                    x = 0f,
                    y = 0f,
                    width = w,
                    height = h,
                    color = edge,
                    radius = h / 2f,
                    strokeWidth = GameSpace.Hairline.value * density,
                )
                val inset = SWITCH_THUMB_INSET.value * density
                val thumb = (h - inset * 2f).coerceAtLeast(1f)
                val x = if (checked) w - thumb - inset else inset
                val thumbColor = if (checked) palette.primaryForeground else palette.foreground
                drawRoundedRect(x, inset, thumb, thumb, thumbColor, thumb / 2f)
            }
        }
    }
}

/**
 * Skinnable game checkbox with optional trailing [label].
 *
 * Honors [GameSkinKeys.CheckboxBox] when declared in [LocalSkin].
 */
context(_: Composer)
fun Checkbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    enabled: Boolean = true,
    interactionSource: InteractionSource? = null,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val skin = LocalSkin.current
    val owned = remember { InteractionSource() }
    val interaction = interactionSource ?: owned
    val minH = if (isGameTouch) gameControlHeight(compact = true) else CHECKBOX_SIZE

    val interactive = modifier
        .defaultMinSize(minHeight = minH)
        .hoverable(interaction, enabled = enabled)
        .toggleable(
            value = checked,
            enabled = enabled,
            role = SemanticsRole.Checkbox,
            interactionSource = interaction,
            onValueChange = onCheckedChange,
        )
        .focusable(enabled = enabled, interactionSource = interaction)
        .onKeyEvent { event ->
            if (enabled && isActivationKey(event)) {
                onCheckedChange(!checked)
                true
            } else {
                false
            }
        }
        .let { if (label != null) it.semantics { this[SemanticsProperties.Label] = label } else it }

    Row(
        modifier = interactive,
        horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GameCheckboxIndicator(skin, palette, interaction, checked, enabled)
        if (label != null) {
            val ink = if (enabled) palette.foreground else palette.mutedForeground
            GameText(label, color = ink, size = metrics.bodyFontSize, singleLine = true)
        }
    }
}

context(_: Composer)
private fun GameCheckboxIndicator(
    skin: Skin?,
    palette: GamePalette,
    interaction: InteractionSource,
    checked: Boolean,
    enabled: Boolean,
) {
    val boxMod = Modifier.size(CHECKBOX_SIZE)
    if (skin != null && GameSkinKeys.CheckboxBox in skin) {
        Box(boxMod.skinPart(GameSkinKeys.CheckboxBox, interaction, enabled, selected = checked))
    } else {
        Canvas(boxMod) {
            val alpha = if (enabled) 1f else SELECTION_DISABLED_ALPHA
            withAlpha(alpha) {
                val w = width.toFloat()
                val h = height.toFloat()
                val radius = GameRadius.Sharp.value * density
                val fill = if (checked) palette.accentFill else palette.muted
                val edge = if (checked) palette.accentFill else palette.border
                drawRoundedRect(0f, 0f, w, h, fill, radius)
                drawRoundedRectBorder(
                    x = 0f,
                    y = 0f,
                    width = w,
                    height = h,
                    color = edge,
                    radius = radius,
                    strokeWidth = GameSpace.Hairline.value * density,
                )
                if (checked) {
                    val checkPath = drawPath {
                        moveTo(w * CHECK_X0, h * CHECK_Y0)
                        lineTo(w * CHECK_X1, h * CHECK_Y1)
                        lineTo(w * CHECK_X2, h * CHECK_Y2)
                    }
                    val stroke = DrawStroke(
                        width = CHECK_STROKE_WIDTH,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    )
                    drawStrokedPath(checkPath, stroke, palette.primaryForeground)
                }
            }
        }
    }
}

/**
 * Skinnable radio button with optional trailing [label].
 *
 * Honors [GameSkinKeys.RadioFace] when declared in [LocalSkin].
 */
context(_: Composer)
fun Radio(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    enabled: Boolean = true,
    interactionSource: InteractionSource? = null,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val skin = LocalSkin.current
    val owned = remember { InteractionSource() }
    val interaction = interactionSource ?: owned
    val minH = if (isGameTouch) gameControlHeight(compact = true) else RADIO_SIZE

    val interactive = modifier
        .defaultMinSize(minHeight = minH)
        .hoverable(interaction, enabled = enabled)
        .selectable(
            selected = selected,
            enabled = enabled,
            role = SemanticsRole.RadioButton,
            interactionSource = interaction,
            onClick = onClick,
        )
        .focusable(enabled = enabled, interactionSource = interaction)
        .onKeyEvent { event ->
            if (enabled && isActivationKey(event)) {
                onClick()
                true
            } else {
                false
            }
        }
        .let { if (label != null) it.semantics { this[SemanticsProperties.Label] = label } else it }

    Row(
        modifier = interactive,
        horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GameRadioIndicator(skin, palette, interaction, selected, enabled)
        if (label != null) {
            val ink = if (enabled) palette.foreground else palette.mutedForeground
            GameText(label, color = ink, size = metrics.bodyFontSize, singleLine = true)
        }
    }
}

context(_: Composer)
private fun GameRadioIndicator(
    skin: Skin?,
    palette: GamePalette,
    interaction: InteractionSource,
    selected: Boolean,
    enabled: Boolean,
) {
    val ringMod = Modifier.size(RADIO_SIZE)
    if (skin != null && GameSkinKeys.RadioFace in skin) {
        Box(ringMod.skinPart(GameSkinKeys.RadioFace, interaction, enabled, selected = selected))
    } else {
        Canvas(ringMod) {
            val alpha = if (enabled) 1f else SELECTION_DISABLED_ALPHA
            withAlpha(alpha) {
                val w = width.toFloat()
                val h = height.toFloat()
                val half = w.coerceAtMost(h) / 2f
                val edge = if (selected) palette.accentFill else palette.border
                drawRoundedRect(0f, 0f, w, h, palette.muted, half)
                drawRoundedRectBorder(
                    x = 0f,
                    y = 0f,
                    width = w,
                    height = h,
                    color = edge,
                    radius = half,
                    strokeWidth = GameSpace.Hairline.value * density,
                )
                if (selected) {
                    val dot = w.coerceAtMost(h) * RADIO_DOT_FRACTION
                    val inset = (w - dot) / 2f
                    drawRoundedRect(inset, (h - dot) / 2f, dot, dot, palette.accentFill, dot / 2f)
                }
            }
        }
    }
}

private val SWITCH_TRACK_W: Dp = 40.dp
private val SWITCH_TRACK_H: Dp = 22.dp
private val SWITCH_THUMB_SIZE: Dp = 18.dp
private val SWITCH_THUMB_INSET: Dp = 2.dp
private val CHECKBOX_SIZE: Dp = 18.dp
private val RADIO_SIZE: Dp = 18.dp
private val CHECK_STROKE_WIDTH: Dp = 2.dp
private const val SELECTION_DISABLED_ALPHA = 0.45f
private const val CHECK_X0 = 0.22f
private const val CHECK_Y0 = 0.52f
private const val CHECK_X1 = 0.42f
private const val CHECK_Y1 = 0.72f
private const val CHECK_X2 = 0.78f
private const val CHECK_Y2 = 0.30f
private const val RADIO_DOT_FRACTION = 0.5f
