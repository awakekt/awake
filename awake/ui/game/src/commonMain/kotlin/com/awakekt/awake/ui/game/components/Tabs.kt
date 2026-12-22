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
 * By default tabs size cleanly to their content inside a recessed segmented strip ([fill] = `false`)
 * so small tab counts never stretch into wide web-style bars; set [fill] = `true` to divide width
 * evenly. Honors [GameSkinKeys.TabStripFrame] and [GameSkinKeys.TabFace] (with per-state ink) from
 * [LocalSkin].
 */
@Suppress("LongParameterList")
context(_: Composer)
fun TabBar(
    tabs: List<TabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    fill: Boolean = false,
) {
    val palette = gamePalette
    val skin = LocalSkin.current
    val skinnedStrip = skin != null && GameSkinKeys.TabStripFrame in skin
    val stripMod = modifier
        .let { if (fill) it.fillMaxWidth() else it }
        .selectableGroup()
        .let { base ->
            if (skinnedStrip) {
                base.skinPart(GameSkinKeys.TabStripFrame).padding(TAB_STRIP_INSET)
            } else {
                base.drawBehind {
                    val w = width.toFloat()
                    val h = height.toFloat()
                    val radius = GameRadius.Control.value * density
                    drawRoundedRect(0f, 0f, w, h, palette.track.withAlpha(TAB_STRIP_ALPHA), radius)
                    drawRoundedRectBorder(
                        x = 0f,
                        y = 0f,
                        width = w,
                        height = h,
                        color = palette.hairline,
                        radius = radius,
                        strokeWidth = GameSpace.Hairline.value * density,
                    )
                }.padding(TAB_STRIP_INSET)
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
                modifier = if (fill) Modifier.weight(1f) else Modifier,
                onClick = { onSelect(i) },
            )
        }
    }
}

/** Convenience [TabBar] overload accepting plain string tab labels. */
@Suppress("LongParameterList")
context(_: Composer)
fun TabBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    badges: Map<Int, Int> = emptyMap(),
    compact: Boolean = false,
    fill: Boolean = false,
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
        fill = fill,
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
    val tabHeight = if (compact) COMPACT_TAB_HEIGHT else gameControlHeight(compact = true)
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

    val padX = if (compact) GameSpace.Sm else GameSpace.Md
    Box(interactive.padding(horizontal = padX), contentAlignment = Alignment.Center) {
        Row(
            horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GameText(
                text = item.label,
                color = ink,
                size = if (compact) metrics.captionFontSize else metrics.controlFontSize,
                weight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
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
        val radius = GameRadius.Sharp.value * density
        if (selected) {
            drawRoundedRect(0f, 0f, w, h, palette.surface, radius)
            drawRoundedRectBorder(
                x = 0f,
                y = 0f,
                width = w,
                height = h,
                color = palette.primary.withAlpha(TAB_ACTIVE_EDGE_ALPHA),
                radius = radius,
                strokeWidth = GameSpace.Hairline.value * density,
            )
            val barH = TAB_INDICATOR_HEIGHT.value * density
            val inset = TAB_INDICATOR_INSET.value * density
            drawRect(inset, h - barH, (w - inset * 2f).coerceAtLeast(0f), barH, palette.primary)
        } else if (enabled && interaction.isHovered) {
            drawRoundedRect(0f, 0f, w, h, palette.muted.withAlpha(TAB_HOVER_WASH_ALPHA), radius)
        }
    }
}

private val COMPACT_TAB_HEIGHT: Dp = 26.dp
private val TAB_STRIP_INSET: Dp = 3.dp
private val TAB_INDICATOR_HEIGHT: Dp = 2.dp
private val TAB_INDICATOR_INSET: Dp = 6.dp
private const val TAB_STRIP_ALPHA = 0.75f
private const val TAB_ACTIVE_EDGE_ALPHA = 0.55f
private const val TAB_HOVER_WASH_ALPHA = 0.45f
private const val TAB_DISABLED_ALPHA = 0.45f
