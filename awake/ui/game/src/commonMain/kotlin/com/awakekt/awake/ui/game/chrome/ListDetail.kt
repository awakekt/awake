/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.chrome

import com.awakekt.awake.compose.foundation.focusable
import com.awakekt.awake.compose.foundation.hoverable
import com.awakekt.awake.compose.foundation.interaction.InteractionSource
import com.awakekt.awake.compose.foundation.layout.Arrangement
import com.awakekt.awake.compose.foundation.layout.Column
import com.awakekt.awake.compose.foundation.layout.ColumnScope
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.fillMaxHeight
import com.awakekt.awake.compose.foundation.layout.fillMaxSize
import com.awakekt.awake.compose.foundation.layout.fillMaxWidth
import com.awakekt.awake.compose.foundation.layout.height
import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.layout.width
import com.awakekt.awake.compose.foundation.rememberScrollState
import com.awakekt.awake.compose.foundation.selection.selectable
import com.awakekt.awake.compose.foundation.selection.selectableGroup
import com.awakekt.awake.compose.foundation.skin.LocalSkin
import com.awakekt.awake.compose.foundation.skin.Skin
import com.awakekt.awake.compose.foundation.skin.ink
import com.awakekt.awake.compose.foundation.skin.skinPart
import com.awakekt.awake.compose.foundation.verticalScroll
import com.awakekt.awake.compose.game.LocalWindowSize
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.getValue
import com.awakekt.awake.compose.runtime.mutableStateOf
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.runtime.setValue
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.draw.drawBehind
import com.awakekt.awake.compose.ui.input.key.onKeyEvent
import com.awakekt.awake.compose.ui.semantics.SemanticsProperties
import com.awakekt.awake.compose.ui.semantics.SemanticsRole
import com.awakekt.awake.compose.ui.semantics.semantics
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.text.font.FontWeight
import com.awakekt.awake.ui.game.components.Badge
import com.awakekt.awake.ui.game.components.BadgeTone
import com.awakekt.awake.ui.game.components.Button
import com.awakekt.awake.ui.game.components.ButtonVariant
import com.awakekt.awake.ui.game.components.Divider
import com.awakekt.awake.ui.game.components.GameText
import com.awakekt.awake.ui.game.components.isActivationKey
import com.awakekt.awake.ui.game.theme.GamePalette
import com.awakekt.awake.ui.game.theme.GameRadius
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.gameControlHeight
import com.awakekt.awake.ui.game.theme.gameMetrics
import com.awakekt.awake.ui.game.theme.gamePalette

/**
 * Responsive master/detail layout driven by [LocalWindowSize].
 *
 * On desktop, tablet, and wide landscape viewports (`!windowSize.isCompact || windowSize.supportsTwoPane`),
 * displays a side-by-side section list ([navWidth]) beside a scrollable [detail] pane. On narrow
 * compact screens, automatically switches to a single-pane navigation flow where selecting a
 * section drills into [detail] with a built-in back header.
 */
@Suppress("LongParameterList")
context(_: Composer)
fun ListDetail(
    sections: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    navWidth: Dp = DEFAULT_NAV_WIDTH,
    badges: Map<Int, Int> = emptyMap(),
    backLabel: String = "Back",
    detail: context(Composer) ColumnScope.() -> Unit,
) {
    val windowSize = LocalWindowSize.current
    val twoPane = !windowSize.isCompact || windowSize.supportsTwoPane
    var showingDetail by remember { mutableStateOf(false) }

    if (twoPane) {
        GameListDetailTwoPane(sections, selectedIndex, onSelect, modifier, navWidth, badges, detail)
    } else if (showingDetail && selectedIndex in sections.indices) {
        GameListDetailCompactPage(
            title = sections[selectedIndex],
            backLabel = backLabel,
            onBack = { showingDetail = false },
            modifier = modifier,
            detail = detail,
        )
    } else {
        GameNavList(
            sections = sections,
            selectedIndex = selectedIndex,
            badges = badges,
            modifier = modifier.fillMaxSize(),
            onSelect = { index ->
                onSelect(index)
                showingDetail = true
            },
        )
    }
}

@Suppress("LongParameterList")
context(_: Composer)
private fun GameListDetailTwoPane(
    sections: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier,
    navWidth: Dp,
    badges: Map<Int, Int>,
    detail: context(Composer) ColumnScope.() -> Unit,
) {
    Row(
        modifier = modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Md),
    ) {
        GameNavList(
            sections = sections,
            selectedIndex = selectedIndex,
            badges = badges,
            modifier = Modifier.width(navWidth).fillMaxHeight(),
            onSelect = onSelect,
        )
        Divider(vertical = true)
        val detailScroll = rememberScrollState()
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(detailScroll),
            verticalArrangement = Arrangement.spacedBy(GameSpace.Sm),
            content = detail,
        )
    }
}

context(_: Composer)
private fun GameListDetailCompactPage(
    title: String,
    backLabel: String,
    onBack: () -> Unit,
    modifier: Modifier,
    detail: context(Composer) ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(GameSpace.Sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(label = backLabel, onClick = onBack, variant = ButtonVariant.Ghost, compact = true)
            GameText(text = title, size = gameMetrics.titleFontSize, weight = FontWeight.SemiBold, singleLine = true)
        }
        Divider()
        val detailScroll = rememberScrollState()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(detailScroll),
            verticalArrangement = Arrangement.spacedBy(GameSpace.Sm),
            content = detail,
        )
    }
}

context(_: Composer)
private fun GameNavList(
    sections: List<String>,
    selectedIndex: Int,
    badges: Map<Int, Int>,
    modifier: Modifier,
    onSelect: (Int) -> Unit,
) {
    val navScroll = rememberScrollState()
    Column(
        modifier = modifier.verticalScroll(navScroll).selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(GameSpace.Xs),
    ) {
        for (i in sections.indices) {
            GameNavRow(
                label = sections[i],
                selected = i == selectedIndex,
                badgeCount = badges[i] ?: 0,
                onClick = { onSelect(i) },
            )
        }
    }
}

context(_: Composer)
private fun GameNavRow(
    label: String,
    selected: Boolean,
    badgeCount: Int,
    onClick: () -> Unit,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val skin = LocalSkin.current
    val interaction = remember { InteractionSource() }
    val skinned = skin != null && GameSkinKeys.ListRowFace in skin
    val ink = (if (skinned) skin.ink(GameSkinKeys.ListRowFace, interaction, enabled = true, selected = selected) else null)
        ?: if (selected) palette.primary else palette.foreground

    val rowMod = Modifier
        .fillMaxWidth()
        .height(gameControlHeight(compact = true))
        .hoverable(interaction)
        .selectable(selected = selected, role = SemanticsRole.Tab, interactionSource = interaction, onClick = onClick)
        .focusable(interactionSource = interaction)
        .onKeyEvent { event ->
            if (isActivationKey(event)) {
                onClick()
                true
            } else {
                false
            }
        }
        .semantics { this[SemanticsProperties.Label] = label }
        .navRowSurface(skin, palette, interaction, selected)
        .padding(horizontal = GameSpace.Sm)

    Row(
        modifier = rowMod,
        horizontalArrangement = Arrangement.SpaceBetweenHorizontal,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GameText(
            text = label,
            color = ink,
            size = metrics.bodyFontSize,
            weight = if (selected) FontWeight.Medium else FontWeight.Normal,
            singleLine = true,
        )
        if (badgeCount > 0) {
            Badge(label = badgeCount.toString(), tone = if (selected) BadgeTone.Accent else BadgeTone.Neutral)
        }
    }
}

context(_: Composer)
private fun Modifier.navRowSurface(
    skin: Skin?,
    palette: GamePalette,
    interaction: InteractionSource,
    selected: Boolean,
): Modifier = if (skin != null && GameSkinKeys.ListRowFace in skin) {
    skinPart(GameSkinKeys.ListRowFace, interaction, enabled = true, selected = selected)
} else {
    drawBehind {
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = GameRadius.Control.value * density
        if (selected) {
            drawRoundedRect(0f, 0f, w, h, palette.primary.withAlpha(NAV_SELECTED_ALPHA), radius)
            drawRoundedRectBorder(
                x = 0f,
                y = 0f,
                width = w,
                height = h,
                color = palette.primary.withAlpha(NAV_SELECTED_BORDER_ALPHA),
                strokeWidth = GameSpace.Hairline.value * density,
                radius = radius,
            )
        } else if (interaction.isHovered) {
            drawRoundedRect(0f, 0f, w, h, palette.muted.withAlpha(NAV_HOVER_ALPHA), radius)
        }
    }
}

private val DEFAULT_NAV_WIDTH: Dp = 160.dp
private const val NAV_SELECTED_ALPHA = 0.14f
private const val NAV_SELECTED_BORDER_ALPHA = 0.55f
private const val NAV_HOVER_ALPHA = 0.45f
