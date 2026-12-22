/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.hud

import com.awakekt.awake.compose.foundation.animation.animateTrailing
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.fillMaxWidth
import com.awakekt.awake.compose.foundation.layout.height
import com.awakekt.awake.compose.foundation.skin.BarKey
import com.awakekt.awake.compose.foundation.skin.FrameKey
import com.awakekt.awake.compose.foundation.skin.LocalSkin
import com.awakekt.awake.compose.foundation.skin.Skin
import com.awakekt.awake.compose.foundation.skin.skinBar
import com.awakekt.awake.compose.foundation.skin.skinPart
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.draw.drawBehind
import com.awakekt.awake.compose.ui.graphics.FillDirection
import com.awakekt.awake.compose.ui.graphics.drawscope.DrawScope
import com.awakekt.awake.compose.ui.semantics.SemanticsProperties
import com.awakekt.awake.compose.ui.semantics.semantics
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.text.font.FontWeight
import com.awakekt.awake.ui.game.components.GameText
import com.awakekt.awake.ui.game.theme.GameOnTrack
import com.awakekt.awake.ui.game.theme.GamePalette
import com.awakekt.awake.ui.game.theme.GameRadius
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.GameType
import com.awakekt.awake.ui.game.theme.gameMetrics
import com.awakekt.awake.ui.game.theme.gamePalette

/**
 * Skinnable HUD resource gauge (HP, MP, stamina, XP, cast progress, or boss meter).
 *
 * - Supports horizontal and vertical [direction] fills.
 * - Set [animateTrail] to `true` to show a smooth trailing drain indicator behind rapid drops via
 *   [animateTrailing].
 * - Honors [trackSkinKey] (default [GameSkinKeys.GaugeTrack]) and [fillSkinKey] (default
 *   [GameSkinKeys.GaugeFill]) from [LocalSkin].
 * - Renders [label] centered in high-contrast shadowed ink over the bar via [GameOnTrack].
 */
@Suppress("LongParameterList")
context(_: Composer)
fun Gauge(
    fraction: Float,
    modifier: Modifier = Modifier,
    label: String? = null,
    fillColor: Color? = null,
    trackColor: Color? = null,
    trailColor: Color? = null,
    height: Dp? = null,
    direction: FillDirection = FillDirection.LeftToRight,
    animateTrail: Boolean = false,
    trackSkinKey: FrameKey = GameSkinKeys.GaugeTrack,
    fillSkinKey: BarKey = GameSkinKeys.GaugeFill,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val skin = LocalSkin.current
    val clamped = fraction.coerceIn(0f, 1f)
    val trailed = if (animateTrail) animateTrailing(clamped) else clamped
    val resolvedFill = fillColor ?: palette.meter
    val resolvedTrack = trackColor ?: palette.track
    val resolvedTrail = trailColor ?: resolvedFill.brighten(TRAIL_BRIGHTEN).withAlpha(TRAIL_ALPHA)

    val painted = modifier
        .fillMaxWidth()
        .height(height ?: metrics.gaugeHeight)
        .let { if (label != null) it.semantics { this[SemanticsProperties.Label] = label } else it }
        .gaugeSurface(
            skin = skin,
            palette = palette,
            clamped = clamped,
            trailed = trailed,
            direction = direction,
            fillColor = resolvedFill,
            trackColor = resolvedTrack,
            trailColor = resolvedTrail,
            trackSkinKey = trackSkinKey,
            fillSkinKey = fillSkinKey,
        )

    Box(painted, contentAlignment = Alignment.Center) {
        if (label != null) {
            GameOnTrack {
                GameText(
                    text = label,
                    size = GameType.Micro,
                    weight = FontWeight.SemiBold,
                    onWorld = true,
                    singleLine = true,
                )
            }
        }
    }
}

@Suppress("LongParameterList")
context(_: Composer)
private fun Modifier.gaugeSurface(
    skin: Skin?,
    palette: GamePalette,
    clamped: Float,
    trailed: Float,
    direction: FillDirection,
    fillColor: Color,
    trackColor: Color,
    trailColor: Color,
    trackSkinKey: FrameKey,
    fillSkinKey: BarKey,
): Modifier {
    val skinnedTrack = skin != null && trackSkinKey in skin
    val skinnedFill = skin != null && fillSkinKey in skin
    if (skinnedTrack || skinnedFill) {
        return skinnedGaugeSurface(
            skinnedTrack = skinnedTrack,
            skinnedFill = skinnedFill,
            clamped = clamped,
            trailed = trailed,
            direction = direction,
            fillColor = fillColor,
            trackColor = trackColor,
            trailColor = trailColor,
            trackSkinKey = trackSkinKey,
            fillSkinKey = fillSkinKey,
        )
    }
    return drawBehind {
        val radius = GameRadius.Sharp.value * density
        val w = width.toFloat()
        val h = height.toFloat()
        drawRoundedRect(0f, 0f, w, h, trackColor, radius)
        if (trailed > clamped) drawGaugeRect(w, h, trailed, direction, trailColor, radius)
        if (clamped > 0f) {
            drawGaugeRect(w, h, clamped, direction, fillColor, radius)
            drawGaugeHighlight(w, h, clamped, direction, radius)
        }
        drawRoundedRectBorder(
            x = 0f,
            y = 0f,
            width = w,
            height = h,
            color = palette.hairline,
            radius = radius,
            strokeWidth = GameSpace.Hairline.value * density,
        )
    }
}

@Suppress("LongParameterList")
context(_: Composer)
private fun Modifier.skinnedGaugeSurface(
    skinnedTrack: Boolean,
    skinnedFill: Boolean,
    clamped: Float,
    trailed: Float,
    direction: FillDirection,
    fillColor: Color,
    trackColor: Color,
    trailColor: Color,
    trackSkinKey: FrameKey,
    fillSkinKey: BarKey,
): Modifier = this
    .let { base ->
        if (skinnedTrack) {
            base.skinPart(trackSkinKey)
        } else {
            base.drawBehind {
                drawRoundedRect(0f, 0f, width.toFloat(), height.toFloat(), trackColor, GameRadius.Sharp.value * density)
            }
        }
    }
    .let { base ->
        if (trailed > clamped) {
            base.drawBehind {
                drawGaugeRect(width.toFloat(), height.toFloat(), trailed, direction, trailColor, GameRadius.Sharp.value * density)
            }
        } else {
            base
        }
    }
    .let { base ->
        if (skinnedFill) {
            base.skinBar(fillSkinKey, { clamped }, direction)
        } else {
            base.drawBehind {
                val radius = GameRadius.Sharp.value * density
                val w = width.toFloat()
                val h = height.toFloat()
                if (clamped > 0f) {
                    drawGaugeRect(w, h, clamped, direction, fillColor, radius)
                    drawGaugeHighlight(w, h, clamped, direction, radius)
                }
            }
        }
    }

private fun DrawScope.drawGaugeHighlight(
    w: Float,
    h: Float,
    fraction: Float,
    direction: FillDirection,
    radius: Float,
) {
    if (direction == FillDirection.LeftToRight) {
        val fillW = w * fraction
        drawRoundedRect(0f, 0f, fillW, h * HIGHLIGHT_HEIGHT_FRACTION, Color.White.withAlpha(HIGHLIGHT_ALPHA), radius)
    } else if (direction == FillDirection.RightToLeft) {
        val fillW = w * fraction
        drawRoundedRect(w - fillW, 0f, fillW, h * HIGHLIGHT_HEIGHT_FRACTION, Color.White.withAlpha(HIGHLIGHT_ALPHA), radius)
    }
}

private fun DrawScope.drawGaugeRect(
    w: Float,
    h: Float,
    fraction: Float,
    direction: FillDirection,
    color: Color,
    radius: Float,
) {
    when (direction) {
        FillDirection.LeftToRight -> drawRoundedRect(0f, 0f, w * fraction, h, color, radius)
        FillDirection.RightToLeft -> {
            val fillW = w * fraction
            drawRoundedRect(w - fillW, 0f, fillW, h, color, radius)
        }
        FillDirection.BottomToTop -> {
            val fillH = h * fraction
            drawRoundedRect(0f, h - fillH, w, fillH, color, radius)
        }
        FillDirection.TopToBottom -> drawRoundedRect(0f, 0f, w, h * fraction, color, radius)
    }
}

private const val TRAIL_BRIGHTEN = 0.25f
private const val TRAIL_ALPHA = 0.65f
private const val HIGHLIGHT_HEIGHT_FRACTION = 0.38f
private const val HIGHLIGHT_ALPHA = 0.16f
