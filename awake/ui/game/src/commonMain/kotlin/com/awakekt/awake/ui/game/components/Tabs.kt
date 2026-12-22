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
import com.awakekt.awake.compose.foundation.layout.Arrangement
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.fillMaxWidth
import com.awakekt.awake.compose.foundation.layout.height
import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.selection.selectable
import com.awakekt.awake.compose.foundation.selection.selectableGroup
import com.awakekt.awake.compose.foundation.skin.LocalSkin
import com.awakekt.awake.compose.foundation.skin.Skin
import com.awakekt.awake.compose.foundation.skin.ink
import com.awakekt.awake.compose.foundation.skin.skinPart
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.draw.drawBehind
import com.awakekt.awake.compose.ui.input.key.onKeyEvent
import com.awakekt.awake.compose.ui.semantics.SemanticsProperties
import com.awakekt.awake.compose.ui.semantics.SemanticsRole
import com.awakekt.awake.compose.ui.semantics.semantics
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.text.font.FontWeight
import com.awakekt.awake.ui.game.theme.GamePalette
import com.awakekt.awake.ui.game.theme.GameRadius
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.gameControlHeight
import com.awakekt.awake.ui.game.theme.gameMetrics
import com.awakekt.awake.ui.game.theme.gamePalette

/**
 * Skinnable horizontal tab strip with `SemanticsRole.Tab` and `selectableGroup` semantics.
 *
 * Honors [GameSkinKeys.TabStripFrame] for the container strip and [GameSkinKeys.TabFace] (with
 * per-state ink) for each tab; falls back cleanly to a palette underline bar when unskinned.
 */
context(_: Composer)
fun TabBar(
    tabs: List<TabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val palette = gamePalette
    val skin = LocalSkin.current
    val skinnedStrip = skin != null && GameSkinKeys.TabStripFrame in skin
    val stripMod = modifier
        .fillMaxWidth()
        .selectableGroup()
        .let { base ->
            if (skinnedStrip) {
                base.skinPart(GameSkinKeys.TabStripFrame)
            } else {
                base.drawBehind {
                    val stroke = GameSpace.Hairline.value * density
                    drawRect(0f, height.toFloat() - stroke, width.toFloat(), stroke, palette.hairline)
                }
            }
        }

    Row(
        modifier = stripMod,
        horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in tabs.indices) {
            GameTabButton(
                item = tabs[i],
                selected = i == selectedIndex,
                compact = compact,
                modifier = Modifier.weight(1f),
                onClick = { onSelect(i) },
            )
        }
    }
}

/** Convenience [TabBar] overload accepting plain string tab labels. */
context(_: Composer)
fun TabBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    badges: Map<Int, Int> = emptyMap(),
    compact: Boolean = false,
) {
    val items = remember(labels, badges) {
        labels.mapIndexed { idx, label -> TabItem(label = label, badgeCount = badges[idx] ?: 0) }
    }
    TabBar(
        tabs = items,
        selectedIndex = selectedIndex,
        onSelect = onSelect,
        modifier = modifier,
        compact = compact,
    )
}

context(_: Composer)
private fun GameTabButton(
    item: TabItem,
    selected: Boolean,
    compact: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val skin = LocalSkin.current
    val interaction = remember { InteractionSource() }
    val tabHeight = gameControlHeight(compact = compact)
    val ink = resolveTabInk(skin, palette, interaction, item.enabled, selected)

    val interactive = modifier
        .height(tabHeight)
        .hoverable(interaction, enabled = item.enabled)
        .selectable(
            selected = selected,
            enabled = item.enabled,
            role = SemanticsRole.Tab,
            interactionSource = interaction,
            onClick = onClick,
        )
        .focusable(enabled = item.enabled, interactionSource = interaction)
        .onKeyEvent { event ->
            if (item.enabled && isActivationKey(event)) {
                onClick()
                true
            } else {
                false
            }
        }
        .semantics { this[SemanticsProperties.Label] = item.label }
        .tabSurface(skin, palette, interaction, item.enabled, selected)

    Box(interactive.padding(horizontal = GameSpace.Sm), contentAlignment = Alignment.Center) {
        Row(
            horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GameText(
                text = item.label,
                color = ink,
                size = if (compact) metrics.captionFontSize else metrics.controlFontSize,
                weight = if (selected) FontWeight.Medium else FontWeight.Normal,
                singleLine = true,
            )
            if (item.badgeCount > 0) {
                Badge(
                    label = item.badgeCount.toString(),
                    tone = if (selected) BadgeTone.Accent else BadgeTone.Neutral,
                )
            }
        }
    }
}

private fun resolveTabInk(
    skin: Skin?,
    palette: GamePalette,
    interaction: InteractionSource,
    enabled: Boolean,
    selected: Boolean,
): Color {
    val skinInk = if (skin != null && GameSkinKeys.TabFace in skin) {
        skin.ink(GameSkinKeys.TabFace, interaction, enabled, selected)
    } else {
        null
    }
    return skinInk ?: when {
        !enabled -> palette.mutedForeground.withAlpha(TAB_DISABLED_ALPHA)
        selected -> palette.primary
        interaction.isHovered -> palette.foreground
        else -> palette.mutedForeground
    }
}

context(_: Composer)
private fun Modifier.tabSurface(
    skin: Skin?,
    palette: GamePalette,
    interaction: InteractionSource,
    enabled: Boolean,
    selected: Boolean,
): Modifier = if (skin != null && GameSkinKeys.TabFace in skin) {
    skinPart(GameSkinKeys.TabFace, interaction, enabled, selected)
} else {
    drawBehind {
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = GameRadius.Control.value * density
        if (selected) {
            drawRoundedRect(0f, 0f, w, h, palette.primary.withAlpha(TAB_ACTIVE_WASH_ALPHA), radius)
            val barH = TAB_INDICATOR_HEIGHT.value * density
            drawRect(0f, h - barH, w, barH, palette.primary)
        } else if (enabled && interaction.isHovered) {
            drawRoundedRect(0f, 0f, w, h, palette.muted.withAlpha(TAB_HOVER_WASH_ALPHA), radius)
        }
    }
}

private val TAB_INDICATOR_HEIGHT: Dp = 2.dp
private const val TAB_ACTIVE_WASH_ALPHA = 0.12f
private const val TAB_HOVER_WASH_ALPHA = 0.45f
private const val TAB_DISABLED_ALPHA = 0.45f
