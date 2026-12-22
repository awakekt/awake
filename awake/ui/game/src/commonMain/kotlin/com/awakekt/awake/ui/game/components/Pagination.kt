/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.components

import com.awakekt.awake.compose.foundation.layout.Arrangement
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.gameMetrics
import com.awakekt.awake.ui.game.theme.gamePalette

/**
 * Compact, touch-aware pagination bar (`Prev` / `page / pageCount` / `Next`) for paged inventories,
 * party/guild directories, leaderboards, and market listings.
 *
 * [page] is 0-based (`0 until pageCount`); displays 1-based page numbers to the player.
 */
@Suppress("LongParameterList")
context(_: Composer)
fun Pagination(
    page: Int,
    pageCount: Int,
    onPageChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    previousLabel: String = "Prev",
    nextLabel: String = "Next",
) {
    val safeCount = pageCount.coerceAtLeast(1)
    val safePage = page.coerceIn(0, safeCount - 1)
    val palette = gamePalette
    val metrics = gameMetrics

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            label = previousLabel,
            onClick = { onPageChange((safePage - 1).coerceAtLeast(0)) },
            variant = ButtonVariant.Outline,
            enabled = safePage > 0,
            compact = true,
        )
        GameText(
            text = "${safePage + 1} / $safeCount",
            color = palette.mutedForeground,
            size = metrics.captionFontSize,
            singleLine = true,
        )
        Button(
            label = nextLabel,
            onClick = { onPageChange((safePage + 1).coerceAtMost(safeCount - 1)) },
            variant = ButtonVariant.Outline,
            enabled = safePage < safeCount - 1,
            compact = true,
        )
    }
}
