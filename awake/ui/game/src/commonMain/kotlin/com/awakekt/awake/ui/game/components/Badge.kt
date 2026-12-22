/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.components

import com.awakekt.awake.compose.foundation.background
import com.awakekt.awake.compose.foundation.border
import com.awakekt.awake.compose.foundation.layout.Arrangement
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.Column
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.defaultMinSize
import com.awakekt.awake.compose.foundation.layout.fillMaxWidth
import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.graphics.CircleShape
import com.awakekt.awake.compose.ui.graphics.RoundedCornerShape
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.text.font.FontWeight
import com.awakekt.awake.ui.game.theme.GamePalette
import com.awakekt.awake.ui.game.theme.GameRadius
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.GameType
import com.awakekt.awake.ui.game.theme.gameControlHeight
import com.awakekt.awake.ui.game.theme.gameMetrics
import com.awakekt.awake.ui.game.theme.gamePalette

/** Compact pill badge displaying short status labels, counters, or categories. */
context(_: Composer)
fun Badge(
    label: String,
    modifier: Modifier = Modifier,
    tone: BadgeTone = BadgeTone.Neutral,
) {
    val palette = gamePalette
    val shape = remember { RoundedCornerShape(GameRadius.Pill) }
    val fill = badgeFill(tone, palette)
    val ink = badgeInk(tone, palette)
    val borderColor = badgeBorder(tone, palette)

    Box(
        modifier
            .background(fill, shape)
            .border(GameSpace.Hairline, borderColor, shape)
            .padding(horizontal = BADGE_PAD_X, vertical = BADGE_PAD_Y),
        contentAlignment = Alignment.Center,
    ) {
        GameText(
            text = label,
            color = ink,
            size = GameType.Micro,
            weight = FontWeight.Medium,
            singleLine = true,
        )
    }
}

/** Small circular notification indicator dot, typically anchored to a button or tab corner. */
context(_: Composer)
fun BadgeDot(
    modifier: Modifier = Modifier,
    color: Color? = null,
    size: Dp = BADGE_DOT_SIZE,
) {
    val palette = gamePalette
    val fill = color ?: palette.destructive
    Box(
        modifier
            .size(size)
            .background(fill, CircleShape)
            .border(GameSpace.Hairline, palette.surface, CircleShape),
    )
}

/**
 * Centered empty-state placeholder for empty lists, inventories, search results, or logs.
 */
context(_: Composer)
fun EmptyState(
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    action: (
        context(Composer)
        () -> Unit
    )? = null,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    Column(
        modifier = modifier.fillMaxWidth().padding(GameSpace.Lg),
        verticalArrangement = Arrangement.spacedBy(GameSpace.Sm),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        GameText(title, color = palette.foreground, size = metrics.titleFontSize, weight = FontWeight.Medium)
        if (description != null) {
            GameText(description, color = palette.mutedForeground, size = metrics.bodyFontSize)
        }
        if (action != null) {
            Box(Modifier.padding(top = GameSpace.Xs)) { action() }
        }
    }
}

/**
 * Standard horizontal setting or key-value row with a [label], optional [subtitle], and a
 * [trailing] control slot (such as [Switch], [Slider], or [Button]).
 */
context(_: Composer)
fun SettingRow(
    label: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: context(Composer) () -> Unit,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val minHeight = gameControlHeight(compact = true)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = minHeight)
            .padding(vertical = GameSpace.Xs),
        horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(SUBTITLE_GAP),
        ) {
            GameText(label, color = palette.foreground, size = metrics.bodyFontSize)
            if (subtitle != null) {
                GameText(subtitle, color = palette.mutedForeground, size = metrics.captionFontSize)
            }
        }
        trailing()
    }
}

private fun badgeFill(tone: BadgeTone, palette: GamePalette): Color = when (tone) {
    BadgeTone.Neutral -> palette.tag
    BadgeTone.Accent -> palette.primary.withAlpha(TINT_FILL_ALPHA)
    BadgeTone.Positive -> palette.positive.withAlpha(TINT_FILL_ALPHA)
    BadgeTone.Warning -> palette.warning.withAlpha(TINT_FILL_ALPHA)
    BadgeTone.Destructive -> palette.destructive.withAlpha(TINT_FILL_ALPHA)
}

private fun badgeInk(tone: BadgeTone, palette: GamePalette): Color = when (tone) {
    BadgeTone.Neutral -> palette.tagForeground
    BadgeTone.Accent -> palette.primary
    BadgeTone.Positive -> palette.positive
    BadgeTone.Warning -> palette.warning
    BadgeTone.Destructive -> palette.destructive
}

private fun badgeBorder(tone: BadgeTone, palette: GamePalette): Color = when (tone) {
    BadgeTone.Neutral -> palette.hairline
    BadgeTone.Accent -> palette.primary.withAlpha(TINT_BORDER_ALPHA)
    BadgeTone.Positive -> palette.positive.withAlpha(TINT_BORDER_ALPHA)
    BadgeTone.Warning -> palette.warning.withAlpha(TINT_BORDER_ALPHA)
    BadgeTone.Destructive -> palette.destructive.withAlpha(TINT_BORDER_ALPHA)
}

private val BADGE_PAD_X: Dp = 6.dp
private val BADGE_PAD_Y: Dp = 2.dp
private val BADGE_DOT_SIZE: Dp = 8.dp
private val SUBTITLE_GAP: Dp = 2.dp
private const val TINT_FILL_ALPHA = 0.16f
private const val TINT_BORDER_ALPHA = 0.45f
