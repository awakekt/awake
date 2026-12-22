/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.hud

import com.awakekt.awake.compose.foundation.clickable
import com.awakekt.awake.compose.foundation.layout.Arrangement
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.Column
import com.awakekt.awake.compose.foundation.layout.ColumnScope
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.RowScope
import com.awakekt.awake.compose.foundation.layout.fillMaxWidth
import com.awakekt.awake.compose.foundation.layout.widthIn
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.text.font.FontWeight
import com.awakekt.awake.ui.game.components.GameText
import com.awakekt.awake.ui.game.components.Panel
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.gameMetrics
import com.awakekt.awake.ui.game.theme.gamePalette

/**
 * Reusable HUD unit frame suitable for player, target, party member, companion, or boss status
 * readouts.
 *
 * Pairs an optional leading [portrait] slot with [name], optional [subtitle] (for example level or
 * role), stacked [bars] (such as [Gauge]), and an optional [statuses] row for buffs/debuffs.
 */
@Suppress("LongParameterList")
context(_: Composer)
fun UnitFrame(
    name: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    minWidth: Dp = DEFAULT_UNIT_MIN_WIDTH,
    onClick: (() -> Unit)? = null,
    portrait: (
        context(Composer)
        () -> Unit
    )? = null,
    statuses: (
        context(Composer)
        RowScope.() -> Unit
    )? = null,
    bars: context(Composer) ColumnScope.() -> Unit,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val frameMod = modifier
        .widthIn(min = minWidth)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }

    Panel(modifier = frameMod, padding = GameSpace.Sm) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(GameSpace.Xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (portrait != null) {
                    Box(contentAlignment = Alignment.Center) { portrait() }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(GameSpace.Xs),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetweenHorizontal,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GameText(
                            text = name,
                            color = palette.foreground,
                            size = metrics.bodyFontSize,
                            weight = FontWeight.SemiBold,
                            singleLine = true,
                        )
                        if (subtitle != null) {
                            GameText(
                                text = subtitle,
                                color = palette.mutedForeground,
                                size = metrics.captionFontSize,
                                singleLine = true,
                            )
                        }
                    }
                    bars()
                }
            }
            if (statuses != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Xs),
                    verticalAlignment = Alignment.CenterVertically,
                    content = statuses,
                )
            }
        }
    }
}

private val DEFAULT_UNIT_MIN_WIDTH: Dp = 200.dp
