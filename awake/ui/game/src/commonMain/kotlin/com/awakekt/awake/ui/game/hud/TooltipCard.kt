/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.hud

import com.awakekt.awake.compose.foundation.layout.Arrangement
import com.awakekt.awake.compose.foundation.layout.Column
import com.awakekt.awake.compose.foundation.layout.ColumnScope
import com.awakekt.awake.compose.foundation.layout.widthIn
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.text.font.FontWeight
import com.awakekt.awake.ui.game.components.Divider
import com.awakekt.awake.ui.game.components.GameText
import com.awakekt.awake.ui.game.components.Panel
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.gameMetrics
import com.awakekt.awake.ui.game.theme.gamePalette

/**
 * Skinnable game tooltip card for item, skill, buff, or stat hover inspection.
 *
 * Honors [GameSkinKeys.TooltipFrame] from [com.awakekt.awake.compose.foundation.skin.LocalSkin].
 */
context(_: Composer)
fun TooltipCard(
    title: String,
    modifier: Modifier = Modifier,
    titleColor: Color? = null,
    subtitle: String? = null,
    maxWidth: Dp = DEFAULT_TOOLTIP_MAX_WIDTH,
    content: (
        context(Composer)
        ColumnScope.() -> Unit
    )? = null,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    Panel(
        modifier = modifier.widthIn(min = MIN_TOOLTIP_WIDTH, max = maxWidth),
        padding = GameSpace.Sm,
        skinKey = GameSkinKeys.TooltipFrame,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(GameSpace.Xs)) {
            GameText(
                text = title,
                color = titleColor ?: palette.primary,
                size = metrics.bodyFontSize,
                weight = FontWeight.SemiBold,
            )
            if (subtitle != null) {
                GameText(
                    text = subtitle,
                    color = palette.mutedForeground,
                    size = metrics.captionFontSize,
                )
            }
            if (content != null) {
                Divider()
                content()
            }
        }
    }
}

private val MIN_TOOLTIP_WIDTH: Dp = 140.dp
private val DEFAULT_TOOLTIP_MAX_WIDTH: Dp = 280.dp
