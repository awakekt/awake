/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.hud

import com.awakekt.awake.compose.foundation.clickable
import com.awakekt.awake.compose.foundation.focusable
import com.awakekt.awake.compose.foundation.gestures.doubleClickable
import com.awakekt.awake.compose.foundation.gestures.onSecondaryPress
import com.awakekt.awake.compose.foundation.hoverable
import com.awakekt.awake.compose.foundation.interaction.InteractionSource
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.BoxScope
import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.foundation.skin.LocalSkin
import com.awakekt.awake.compose.foundation.skin.Skin
import com.awakekt.awake.compose.foundation.skin.skinPart
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.draw.drawBehind
import com.awakekt.awake.compose.ui.draw.drawWithContent
import com.awakekt.awake.compose.ui.input.key.onKeyEvent
import com.awakekt.awake.compose.ui.semantics.SemanticsProperties
import com.awakekt.awake.compose.ui.semantics.SemanticsRole
import com.awakekt.awake.compose.ui.semantics.semantics
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.text.font.FontWeight
import com.awakekt.awake.ui.game.components.GameText
import com.awakekt.awake.ui.game.components.isActivationKey
import com.awakekt.awake.ui.game.theme.GamePalette
import com.awakekt.awake.ui.game.theme.GameRadius
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.GameType
import com.awakekt.awake.ui.game.theme.gameMetrics
import com.awakekt.awake.ui.game.theme.gamePalette
import com.awakekt.awake.ui.game.theme.isGameTouch

/**
 * Skinnable square game slot for inventories, equipment dolls, hotbars, skill trees, and crafting
 * benches.
 *
 * Supports optional rarity/accent [tint], [selected] highlight, [dimmed] unusable veil, vertical
 * [cooldownFraction] curtain (`0f..1f`) with centered [cooldownLabel], corner [hotkey], [tag]
 * (for example `+10`), and bottom-end [count] readouts. Chain
 * [com.awakekt.awake.compose.game.dragSource] and [com.awakekt.awake.compose.game.dropTarget] onto
 * [modifier] for cross-window drag and drop.
 *
 * Honors [GameSkinKeys.SlotFrame] from [LocalSkin].
 */
@Suppress("LongParameterList")
context(_: Composer)
fun Slot(
    modifier: Modifier = Modifier,
    size: Dp? = null,
    tint: Color? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    dimmed: Boolean = false,
    hotkey: String? = null,
    tag: String? = null,
    count: String? = null,
    cooldownFraction: Float = 0f,
    cooldownLabel: String? = null,
    contentDescription: String? = null,
    onClick: (() -> Unit)? = null,
    onDoubleClick: (() -> Unit)? = null,
    onSecondaryClick: (() -> Unit)? = null,
    interactionSource: InteractionSource? = null,
    content: context(Composer) BoxScope.() -> Unit = {},
) {
    val palette = gamePalette
    val skin = LocalSkin.current
    val owned = remember { InteractionSource() }
    val interaction = interactionSource ?: owned
    val resolvedSize = resolveSlotSize(size)
    val clampedCooldown = cooldownFraction.coerceIn(0f, 1f)

    val slotMod = modifier
        .size(resolvedSize)
        .slotInput(
            interaction = interaction,
            selected = selected,
            enabled = enabled,
            contentDescription = contentDescription,
            onClick = onClick,
            onDoubleClick = onDoubleClick,
            onSecondaryClick = onSecondaryClick,
        )
        .slotSurface(skin, palette, interaction, tint, selected, enabled)
        .slotOverlayVeil(palette, clampedCooldown, dimmed || !enabled)
        .padding(SLOT_INSET)

    Box(slotMod, contentAlignment = Alignment.Center) {
        content()
        GameSlotLabels(hotkey, tag, count, clampedCooldown, cooldownLabel)
    }
}

context(_: Composer)
private fun resolveSlotSize(explicit: Dp?): Dp {
    val metrics = gameMetrics
    return explicit ?: if (isGameTouch && metrics.touchTargetHeight.value > metrics.slotSize.value) {
        metrics.touchTargetHeight
    } else {
        metrics.slotSize
    }
}

@Suppress("LongParameterList")
context(_: Composer)
private fun Modifier.slotInput(
    interaction: InteractionSource,
    selected: Boolean,
    enabled: Boolean,
    contentDescription: String?,
    onClick: (() -> Unit)?,
    onDoubleClick: (() -> Unit)?,
    onSecondaryClick: (() -> Unit)?,
): Modifier {
    val interactive = onClick != null || onDoubleClick != null || onSecondaryClick != null
    val clickMod = when {
        !enabled -> this
        onDoubleClick != null -> doubleClickable(onClick = onClick ?: {}, onDoubleClick = onDoubleClick)
        onClick != null -> clickable(interaction, onClick)
        else -> this
    }
    return clickMod
        .hoverable(interaction, enabled = enabled && interactive)
        .let { if (enabled && onSecondaryClick != null) it.onSecondaryPress { _, _ -> onSecondaryClick() } else it }
        .focusable(enabled = enabled && interactive, interactionSource = interaction)
        .slotKeyboardAndSemantics(interactive, selected, enabled, contentDescription, onClick)
}

private fun Modifier.slotKeyboardAndSemantics(
    interactive: Boolean,
    selected: Boolean,
    enabled: Boolean,
    contentDescription: String?,
    onClick: (() -> Unit)?,
): Modifier = onKeyEvent { event ->
    val trigger = enabled && onClick != null && isActivationKey(event)
    if (trigger) onClick()
    trigger
}.semantics(mergeDescendants = true) {
    if (interactive) this[SemanticsProperties.Role] = SemanticsRole.Button
    if (selected) this[SemanticsProperties.Selected] = true
    if (!enabled) this[SemanticsProperties.Disabled] = true
    if (contentDescription != null) this[SemanticsProperties.Label] = contentDescription
}

@Suppress("LongParameterList")
context(_: Composer)
private fun Modifier.slotSurface(
    skin: Skin?,
    palette: GamePalette,
    interaction: InteractionSource,
    tint: Color?,
    selected: Boolean,
    enabled: Boolean,
): Modifier = if (skin != null && GameSkinKeys.SlotFrame in skin) {
    skinPart(GameSkinKeys.SlotFrame, interaction, enabled, selected)
} else {
    drawBehind {
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = GameRadius.Control.value * density
        val baseFill = tint?.withAlpha(SLOT_TINT_FILL_ALPHA) ?: palette.muted
        val borderColor = when {
            selected -> palette.primary
            tint != null -> tint.withAlpha(SLOT_TINT_BORDER_ALPHA)
            enabled && interaction.isHovered -> palette.primary.withAlpha(SLOT_HOVER_BORDER_ALPHA)
            else -> palette.border
        }
        val borderWidth = (if (selected) SLOT_SELECTED_BORDER else GameSpace.Hairline).value * density
        drawRoundedRect(0f, 0f, w, h, baseFill, radius)
        drawRoundedRectBorder(
            x = 0f,
            y = 0f,
            width = w,
            height = h,
            color = borderColor,
            radius = radius,
            strokeWidth = borderWidth,
        )
    }
}

private fun Modifier.slotOverlayVeil(
    palette: GamePalette,
    clampedCooldown: Float,
    veilDimmed: Boolean,
): Modifier = drawWithContent {
    drawContent()
    val w = width.toFloat()
    val h = height.toFloat()
    val radius = GameRadius.Control.value * density
    if (clampedCooldown > 0f) {
        val coverH = h * clampedCooldown
        drawRoundedRect(0f, h - coverH, w, coverH, palette.shade.withAlpha(COOLDOWN_VEIL_ALPHA), radius)
    }
    if (veilDimmed) {
        drawRoundedRect(0f, 0f, w, h, palette.shade.withAlpha(DIMMED_VEIL_ALPHA), radius)
    }
}

context(_: Composer)
private fun BoxScope.GameSlotLabels(
    hotkey: String?,
    tag: String?,
    count: String?,
    clampedCooldown: Float,
    cooldownLabel: String?,
) {
    val palette = gamePalette
    if (hotkey != null) {
        GameText(hotkey, Modifier.align(Alignment.TopStart), size = GameType.Micro, weight = FontWeight.Medium, onWorld = true, singleLine = true)
    }
    if (tag != null) {
        GameText(tag, Modifier.align(Alignment.TopEnd), color = palette.primary, size = GameType.Micro, weight = FontWeight.SemiBold, onWorld = true, singleLine = true)
    }
    if (count != null) {
        GameText(count, Modifier.align(Alignment.BottomEnd), size = GameType.Micro, weight = FontWeight.SemiBold, onWorld = true, singleLine = true)
    }
    if (clampedCooldown > 0f && cooldownLabel != null) {
        GameText(cooldownLabel, Modifier.align(Alignment.Center), size = GameType.Caption, weight = FontWeight.Bold, onWorld = true, singleLine = true)
    }
}

private val SLOT_INSET: Dp = 3.dp
private val SLOT_SELECTED_BORDER: Dp = 2.dp
private const val SLOT_TINT_FILL_ALPHA = 0.18f
private const val SLOT_TINT_BORDER_ALPHA = 0.75f
private const val SLOT_HOVER_BORDER_ALPHA = 0.70f
private const val COOLDOWN_VEIL_ALPHA = 0.60f
private const val DIMMED_VEIL_ALPHA = 0.45f
