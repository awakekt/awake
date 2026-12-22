/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.components

import com.awakekt.awake.compose.foundation.clickable
import com.awakekt.awake.compose.foundation.focusable
import com.awakekt.awake.compose.foundation.hoverable
import com.awakekt.awake.compose.foundation.interaction.InteractionSource
import com.awakekt.awake.compose.foundation.layout.Arrangement
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.defaultMinSize
import com.awakekt.awake.compose.foundation.layout.height
import com.awakekt.awake.compose.foundation.layout.offset
import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.skin.LocalSkin
import com.awakekt.awake.compose.foundation.skin.ink
import com.awakekt.awake.compose.foundation.skin.skinPart
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.provides
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.draw.drawBehind
import com.awakekt.awake.compose.ui.graphics.drawscope.DrawScope
import com.awakekt.awake.compose.ui.input.key.KeyEvent
import com.awakekt.awake.compose.ui.input.key.KeyEventType
import com.awakekt.awake.compose.ui.input.key.onKeyEvent
import com.awakekt.awake.compose.ui.platform.LocalTextStyle
import com.awakekt.awake.compose.ui.semantics.SemanticsProperties
import com.awakekt.awake.compose.ui.semantics.SemanticsRole
import com.awakekt.awake.compose.ui.semantics.semantics
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.graphics2d.LinearGradient
import com.awakekt.awake.core.input.Key
import com.awakekt.awake.core.text.font.FontWeight
import com.awakekt.awake.ui.game.theme.GamePalette
import com.awakekt.awake.ui.game.theme.GameRadius
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.gameControlHeight
import com.awakekt.awake.ui.game.theme.gameMetrics
import com.awakekt.awake.ui.game.theme.gamePalette

/**
 * Skinnable, touch-aware game button with a text [label].
 *
 * Honors [GameSkinKeys.ButtonFace] and its per-state ink from [LocalSkin] for non-ghost variants;
 * unskinned buttons paint directly in the active [GamePalette] with zero recomposition on hover or
 * press. Supports pointer clicks, keyboard `Enter`/`Space` activation, semantic `Role.Button`, and
 * an optional top-end notification [badge].
 */
@Suppress("LongParameterList")
context(_: Composer)
fun Button(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ButtonVariant = ButtonVariant.Outline,
    enabled: Boolean = true,
    compact: Boolean = false,
    badge: Boolean = false,
    interactionSource: InteractionSource? = null,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val owned = remember { InteractionSource() }
    val interaction = interactionSource ?: owned
    val skin = LocalSkin.current
    val isGhost = variant == ButtonVariant.Ghost || variant == ButtonVariant.GhostDestructive
    val skinned = !isGhost && skin != null && GameSkinKeys.ButtonFace in skin
    val labelMod = modifier.semantics { this[SemanticsProperties.Label] = label }

    ButtonChrome(
        onClick = onClick,
        modifier = labelMod,
        variant = variant,
        enabled = enabled,
        compact = compact,
        badge = badge,
        interaction = interaction,
        skinned = skinned,
    ) {
        val fontSize = if (compact) metrics.captionFontSize else metrics.controlFontSize
        val skinInk = if (skinned) skin.ink(GameSkinKeys.ButtonFace, interaction, enabled) else null
        val ink = skinInk ?: buttonInkColor(variant, palette, interaction, enabled)
        GameText(
            text = label,
            color = ink,
            size = fontSize,
            weight = if (variant == ButtonVariant.Primary) FontWeight.Medium else FontWeight.Normal,
            singleLine = true,
        )
    }
}

/**
 * Skinnable, touch-aware game button hosting arbitrary [content] (for example icon + label or
 * icon-only actions).
 */
@Suppress("LongParameterList")
context(_: Composer)
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ButtonVariant = ButtonVariant.Outline,
    enabled: Boolean = true,
    compact: Boolean = false,
    badge: Boolean = false,
    interactionSource: InteractionSource? = null,
    content: context(Composer) () -> Unit,
) {
    val owned = remember { InteractionSource() }
    val interaction = interactionSource ?: owned
    val skin = LocalSkin.current
    val isGhost = variant == ButtonVariant.Ghost || variant == ButtonVariant.GhostDestructive
    val skinned = !isGhost && skin != null && GameSkinKeys.ButtonFace in skin

    ButtonChrome(
        onClick = onClick,
        modifier = modifier,
        variant = variant,
        enabled = enabled,
        compact = compact,
        badge = badge,
        interaction = interaction,
        skinned = skinned,
        content = content,
    )
}

@Suppress("LongParameterList")
context(_: Composer)
private fun ButtonChrome(
    onClick: () -> Unit,
    modifier: Modifier,
    variant: ButtonVariant,
    enabled: Boolean,
    compact: Boolean,
    badge: Boolean,
    interaction: InteractionSource,
    skinned: Boolean,
    content: context(Composer) () -> Unit,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val btnHeight = gameControlHeight(compact = compact)
    val horizontalPad = if (compact) GameSpace.Sm else GameSpace.Md
    val skin = LocalSkin.current
    val defaultInk = if (skinned) {
        skin?.ink(GameSkinKeys.ButtonFace, interaction, enabled) ?: palette.foreground
    } else {
        buttonInkColor(variant, palette, interaction, enabled)
    }

    val interactive = modifier
        .defaultMinSize(minWidth = if (compact) COMPACT_MIN_WIDTH else metrics.buttonMinWidth)
        .height(btnHeight)
        .hoverable(interaction, enabled = enabled)
        .let { if (enabled) it.clickable(interaction, onClick) else it }
        .focusable(enabled = enabled, interactionSource = interaction)
        .onKeyEvent { event ->
            if (enabled && isActivationKey(event)) {
                onClick()
                true
            } else {
                false
            }
        }
        .semantics(mergeDescendants = true) {
            this[SemanticsProperties.Role] = SemanticsRole.Button
            if (!enabled) this[SemanticsProperties.Disabled] = true
        }

    val painted = if (skinned) {
        interactive.skinPart(GameSkinKeys.ButtonFace, interaction, enabled)
    } else {
        interactive.drawBehind {
            drawButtonSurface(variant, palette, interaction, enabled)
        }
    }

    Box(painted) {
        Box(
            Modifier.align(Alignment.Center).padding(horizontal = horizontalPad),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(color = defaultInk)) {
                Row(
                    horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    content()
                }
            }
        }
        if (badge) {
            BadgeDot(Modifier.align(Alignment.TopEnd).offset(BADGE_OFFSET, (-BADGE_OFFSET.value).dp))
        }
    }
}

private fun buttonInkColor(
    variant: ButtonVariant,
    palette: GamePalette,
    interaction: InteractionSource,
    enabled: Boolean,
): Color {
    // Only read interaction state for ghost variants whose label ink shifts on hover/press;
    // primary, outline, and destructive keep static ink so hover/press stays draw-only with zero recomposition.
    val base = when (variant) {
        ButtonVariant.Primary -> palette.buttonForeground
        ButtonVariant.Outline -> palette.foreground
        ButtonVariant.Destructive -> palette.destructive
        ButtonVariant.Ghost -> {
            val active = enabled && (interaction.isHovered || interaction.isPressed)
            if (active) palette.foreground else palette.mutedForeground
        }
        ButtonVariant.GhostDestructive -> {
            val active = enabled && (interaction.isHovered || interaction.isPressed)
            if (active) palette.destructive else palette.mutedForeground
        }
    }
    return if (enabled) base else base.withAlpha(base.a * DISABLED_ALPHA)
}

private fun DrawScope.drawButtonSurface(
    variant: ButtonVariant,
    palette: GamePalette,
    interaction: InteractionSource,
    enabled: Boolean,
) {
    val share = if (enabled) 1f else DISABLED_ALPHA
    val hovered = enabled && interaction.isHovered
    val pressed = enabled && interaction.isPressed
    val radius = GameRadius.Control.value * density
    val borderW = GameSpace.Hairline.value * density
    val w = width.toFloat()
    val h = height.toFloat()

    when (variant) {
        ButtonVariant.Primary -> drawPrimaryFace(w, h, radius, borderW, palette, hovered, pressed, share)
        ButtonVariant.Outline -> drawOutlineFace(w, h, radius, borderW, palette, hovered, pressed, share)
        ButtonVariant.Destructive -> drawDestructiveFace(w, h, radius, borderW, palette, hovered, pressed, share)
        ButtonVariant.Ghost,
        ButtonVariant.GhostDestructive,
        -> drawGhostFace(w, h, radius, variant, palette, hovered, pressed)
    }
}

@Suppress("LongParameterList")
private fun DrawScope.drawPrimaryFace(
    w: Float,
    h: Float,
    radius: Float,
    borderW: Float,
    palette: GamePalette,
    hovered: Boolean,
    pressed: Boolean,
    share: Float,
) {
    val top = shiftTone(palette.buttonTop, hovered, pressed).withAlpha(palette.buttonTop.a * share)
    val bottom = shiftTone(palette.buttonBottom, hovered, pressed).withAlpha(palette.buttonBottom.a * share)
    val gradient = LinearGradient.vertical(top, bottom)
    drawShadow(
        x = 0f,
        y = 0f,
        width = w,
        height = h,
        color = top,
        radius = radius,
        gradient = gradient,
    )
    drawRoundedRectBorder(
        x = 0f,
        y = 0f,
        width = w,
        height = h,
        color = palette.buttonEdge.withAlpha(palette.buttonEdge.a * share),
        strokeWidth = borderW,
        radius = radius,
    )
}

@Suppress("LongParameterList")
private fun DrawScope.drawOutlineFace(
    w: Float,
    h: Float,
    radius: Float,
    borderW: Float,
    palette: GamePalette,
    hovered: Boolean,
    pressed: Boolean,
    share: Float,
) {
    val fillAlpha = when {
        pressed -> OUTLINE_PRESS_ALPHA
        hovered -> OUTLINE_HOVER_ALPHA
        else -> 0f
    }
    if (fillAlpha > 0f) {
        drawRoundedRect(0f, 0f, w, h, palette.muted.withAlpha(fillAlpha), radius)
    }
    drawRoundedRectBorder(
        x = 0f,
        y = 0f,
        width = w,
        height = h,
        color = palette.border.withAlpha(palette.border.a * share),
        strokeWidth = borderW,
        radius = radius,
    )
}

@Suppress("LongParameterList")
private fun DrawScope.drawDestructiveFace(
    w: Float,
    h: Float,
    radius: Float,
    borderW: Float,
    palette: GamePalette,
    hovered: Boolean,
    pressed: Boolean,
    share: Float,
) {
    val baseAlpha = when {
        pressed -> DANGER_PRESS_ALPHA
        hovered -> DANGER_HOVER_ALPHA
        else -> if (palette.isLight) DANGER_LIGHT_ALPHA else DANGER_DARK_ALPHA
    }
    drawRoundedRect(0f, 0f, w, h, palette.destructive.withAlpha(baseAlpha * share), radius)
    drawRoundedRectBorder(
        x = 0f,
        y = 0f,
        width = w,
        height = h,
        color = palette.destructive.withAlpha(DANGER_EDGE_ALPHA * share),
        strokeWidth = borderW,
        radius = radius,
    )
}

@Suppress("LongParameterList")
private fun DrawScope.drawGhostFace(
    w: Float,
    h: Float,
    radius: Float,
    variant: ButtonVariant,
    palette: GamePalette,
    hovered: Boolean,
    pressed: Boolean,
) {
    val danger = variant == ButtonVariant.GhostDestructive
    val tint = if (danger) palette.destructive else palette.muted
    val alpha = when {
        pressed -> if (danger) GHOST_DANGER_PRESS_ALPHA else GHOST_PRESS_ALPHA
        hovered -> if (danger) GHOST_DANGER_HOVER_ALPHA else GHOST_HOVER_ALPHA
        else -> 0f
    }
    if (alpha > 0f) {
        drawRoundedRect(0f, 0f, w, h, tint.withAlpha(alpha), radius)
    }
}

private fun shiftTone(color: Color, hovered: Boolean, pressed: Boolean): Color = when {
    pressed -> color.lerp(Color.Black, PRESSED_SHIFT)
    hovered -> color.brighten(HOVER_SHIFT)
    else -> color
}

internal fun isActivationKey(event: KeyEvent): Boolean {
    if (event.type != KeyEventType.Down) return false
    val unmodified = !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed
    return unmodified && (event.key == Key.Enter || event.key == Key.Space)
}

private val COMPACT_MIN_WIDTH: Dp = 44.dp
private val BADGE_OFFSET: Dp = 3.dp
private const val DISABLED_ALPHA = 0.45f
private const val PRESSED_SHIFT = 0.14f
private const val HOVER_SHIFT = 0.08f
private const val OUTLINE_HOVER_ALPHA = 0.42f
private const val OUTLINE_PRESS_ALPHA = 0.68f
private const val GHOST_HOVER_ALPHA = 0.45f
private const val GHOST_PRESS_ALPHA = 0.70f
private const val GHOST_DANGER_HOVER_ALPHA = 0.14f
private const val GHOST_DANGER_PRESS_ALPHA = 0.24f
private const val DANGER_DARK_ALPHA = 0.16f
private const val DANGER_LIGHT_ALPHA = 0.10f
private const val DANGER_HOVER_ALPHA = 0.24f
private const val DANGER_PRESS_ALPHA = 0.34f
private const val DANGER_EDGE_ALPHA = 0.55f
