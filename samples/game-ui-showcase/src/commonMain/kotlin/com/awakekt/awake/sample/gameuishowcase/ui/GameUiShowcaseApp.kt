/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.sample.gameuishowcase.ui

import com.awakekt.awake.compose.foundation.background
import com.awakekt.awake.compose.foundation.layout.Arrangement
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.Column
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.fillMaxSize
import com.awakekt.awake.compose.foundation.layout.fillMaxWidth
import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.layout.width
import com.awakekt.awake.compose.game.LocalOverlayWindowPlaceStore
import com.awakekt.awake.compose.game.WindowSizeBox
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.provides
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.draw.drawBehind
import com.awakekt.awake.compose.ui.semantics.testTag
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.graphics2d.LinearGradient
import com.awakekt.awake.core.text.font.FontWeight
import com.awakekt.awake.ui.game.chrome.Dialog
import com.awakekt.awake.ui.game.chrome.Window
import com.awakekt.awake.ui.game.components.Badge
import com.awakekt.awake.ui.game.components.BadgeTone
import com.awakekt.awake.ui.game.components.Button
import com.awakekt.awake.ui.game.components.ButtonVariant
import com.awakekt.awake.ui.game.components.Checkbox
import com.awakekt.awake.ui.game.components.GameText
import com.awakekt.awake.ui.game.components.Input
import com.awakekt.awake.ui.game.components.Pagination
import com.awakekt.awake.ui.game.components.Panel
import com.awakekt.awake.ui.game.components.Radio
import com.awakekt.awake.ui.game.components.SettingRow
import com.awakekt.awake.ui.game.components.Slider
import com.awakekt.awake.ui.game.components.Switch
import com.awakekt.awake.ui.game.components.TabBar
import com.awakekt.awake.ui.game.components.TabItem
import com.awakekt.awake.ui.game.hud.Gauge
import com.awakekt.awake.ui.game.hud.Slot
import com.awakekt.awake.ui.game.hud.TooltipCard
import com.awakekt.awake.ui.game.hud.UnitFrame
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.GameTheme
import com.awakekt.awake.ui.game.theme.GameType
import com.awakekt.awake.ui.game.theme.gamePalette

private data class HotbarItem(
    val name: String,
    val rarity: String,
    val description: String,
    val tint: Color?,
    val tag: String?,
    val count: String?,
    val cooldown: Float,
    val cooldownLabel: String?,
)

private val ShowcaseHotbarItems = listOf(
    HotbarItem("Solar Blade", "Mythic Weapon", "+120 Attack, +15% Crit Rate", Color.fromHex(0xB89A5E), "+9", null, 0f, null),
    HotbarItem("Elixir of Vigor", "Consumable", "Restores 2,500 HP instantly.", null, null, "24", 0f, null),
    HotbarItem("Aegis Ward", "Defense Skill", "Absorbs 3,000 damage for 8s.", Color.fromHex(0x5E7E9C), null, null, 0.38f, "1.8"),
    HotbarItem("Astral Dash", "Mobility Skill", "Blink forward 12m.", null, null, null, 0f, null),
    HotbarItem("Phoenix Seal", "Epic Relic", "Revive with 60% HP.", Color.fromHex(0x9E5E5E), "Lv5", "3", 0f, null),
)

/**
 * Interactive skinnable `:awake:ui:game` showcase demonstrating live theme + `Skin` switching
 * across the exact same HUD, draggable window, controls, and modal dialog tree.
 */
context(_: Composer)
internal fun GameUiShowcaseApp(state: GameUiShowcaseState = remember { GameUiShowcaseState() }) {
    val active = state.preset.value
    CompositionLocalProvider(LocalOverlayWindowPlaceStore provides state.placeStore) {
        GameTheme(palette = active.palette, skin = active.skin) {
            WindowSizeBox {
                Box(
                    Modifier.fillMaxSize().drawBehind {
                        drawShadow(
                            x = 0f,
                            y = 0f,
                            width = width.toFloat(),
                            height = height.toFloat(),
                            color = active.backdropTop,
                            radius = 0f,
                            gradient = LinearGradient.vertical(active.backdropTop, active.backdropBottom),
                        )
                    },
                ) {
                    TopSkinBar(state)
                    LeftHudColumn(state)
                    FloatingShowcaseWindow(state)
                    if (state.dialogOpen.value) {
                        Dialog(
                            title = "Enter Sky Citadel?",
                            onDismiss = { state.dialogOpen.value = false },
                            modifier = Modifier.testTag("showcase.dialog"),
                            actions = {
                                Button("Cancel", onClick = { state.dialogOpen.value = false }, variant = ButtonVariant.Outline)
                                Button("Ready", onClick = { state.dialogOpen.value = false }, variant = ButtonVariant.Primary)
                            },
                        ) {
                            GameText("Your party (5/8) is ready to enter Sky Citadel (Heroic).")
                            GameText("Active skin: ${active.label}")
                        }
                    }
                }
            }
        }
    }
}

context(_: Composer)
private fun TopSkinBar(state: GameUiShowcaseState) {
    val palette = gamePalette
    val active = state.preset.value
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.background.withAlpha(0.92f))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetweenHorizontal,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GameText("Awake :ui:game", size = GameType.Title, weight = FontWeight.SemiBold)
            Badge(active.label, tone = BadgeTone.Accent)
        }
        Row(
            horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (preset in ShowcaseSkinPreset.entries) {
                Button(
                    label = preset.label,
                    onClick = { state.preset.value = preset },
                    variant = if (preset == active) ButtonVariant.Primary else ButtonVariant.Outline,
                    compact = true,
                    modifier = Modifier.testTag("skin.${preset.name}"),
                )
            }
            Button(
                label = "Dialog",
                onClick = { state.dialogOpen.value = true },
                variant = ButtonVariant.Ghost,
                compact = true,
                modifier = Modifier.testTag("showcase.openDialog"),
            )
        }
    }
}

context(_: Composer)
private fun LeftHudColumn(state: GameUiShowcaseState) {
    val selected = ShowcaseHotbarItems[state.selectedSlot.value.coerceIn(0, ShowcaseHotbarItems.lastIndex)]
    val hpNow = (state.hpFraction.value * 10_000).toInt()
    val mpNow = (state.mpFraction.value * 1_000).toInt()

    Column(
        modifier = Modifier.padding(start = 18.dp, top = 64.dp).width(310.dp),
        verticalArrangement = Arrangement.spacedBy(GameSpace.Md),
    ) {
        UnitFrame(
            name = "Vanguard",
            subtitle = "Lv. 80  Knight",
            statuses = {
                Badge("Haste", tone = BadgeTone.Positive)
                Badge("Shield", tone = BadgeTone.Accent)
            },
        ) {
            Gauge(
                fraction = state.hpFraction.value,
                label = "$hpNow / 10000 HP",
                fillColor = Color.fromHex(0x9E363A),
                animateTrail = true,
            )
            Gauge(
                fraction = state.mpFraction.value,
                label = "$mpNow / 1000 MP",
                fillColor = Color.fromHex(0x3E658C),
                fillSkinKey = MpGaugeFill,
            )
            Row(horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Xs)) {
                Button(
                    label = "-20% HP",
                    onClick = { state.hpFraction.value = (state.hpFraction.value - 0.20f).coerceAtLeast(0.15f) },
                    variant = ButtonVariant.Destructive,
                    compact = true,
                    modifier = Modifier.testTag("hud.damage"),
                )
                Button(
                    label = "Heal",
                    onClick = { state.hpFraction.value = (state.hpFraction.value + 0.25f).coerceAtMost(1f) },
                    variant = ButtonVariant.Outline,
                    compact = true,
                    modifier = Modifier.testTag("hud.heal"),
                )
            }
        }

        HotbarSlotsRow(state)

        TooltipCard(
            title = selected.name,
            subtitle = selected.rarity,
            maxWidth = 310.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            GameText(selected.description)
            GameText("Click any hotbar slot or switch skins above.", size = GameType.Caption)
        }
    }
}

context(_: Composer)
private fun HotbarSlotsRow(state: GameUiShowcaseState) {
    Row(horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Xs)) {
        ShowcaseHotbarItems.forEachIndexed { index, item ->
            Slot(
                size = 54.dp,
                tint = item.tint,
                selected = state.selectedSlot.value == index,
                hotkey = (index + 1).toString(),
                tag = item.tag,
                count = item.count,
                cooldownFraction = item.cooldown,
                cooldownLabel = item.cooldownLabel,
                contentDescription = item.name,
                onClick = { state.selectedSlot.value = index },
                modifier = Modifier.testTag("hud.slot.$index"),
            )
        }
    }
}

context(_: Composer)
private fun FloatingShowcaseWindow(state: GameUiShowcaseState) {
    Window(
        id = "party-finder",
        title = "Party Finder",
        width = 580.dp,
        height = 468.dp,
        initialX = 352.dp,
        initialY = 64.dp,
        placeStore = state.placeStore,
        onClose = { state.placeStore.clear("party-finder") },
        modifier = Modifier.testTag("showcase.window"),
    ) {
        TabBar(
            tabs = listOf(TabItem("Browse", badgeCount = 3), TabItem("Controls")),
            selectedIndex = state.selectedTab.value,
            onSelect = { state.selectedTab.value = it },
        )
        if (state.selectedTab.value == 0) {
            BrowseTabBody(state)
        } else {
            ControlsTabBody(state)
        }
    }
}

context(_: Composer)
private fun BrowseTabBody(state: GameUiShowcaseState) {
    val palette = gamePalette
    Input(
        state = state.filterState,
        placeholder = "Search party, class, or dungeon...",
        modifier = Modifier.fillMaxWidth(),
    )
    PartyListingRow("Vanguard Raid", "Lv. 75-100  5/8 members", "Open", BadgeTone.Positive, "Join", ButtonVariant.Primary) {
        state.dialogOpen.value = true
    }
    PartyListingRow("Sky Citadel", "Lv. 60-90   4/8 members", "Apply", BadgeTone.Accent, "Apply", ButtonVariant.Outline) {}
    PartyListingRow("Crystal Cavern", "Lv. 50-80   7/8 members", "1 Spot", BadgeTone.Warning, "Apply", ButtonVariant.Outline) {}
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = GameSpace.Xs),
        horizontalArrangement = Arrangement.SpaceBetweenHorizontal,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GameText("Drag title bar to move window", color = palette.mutedForeground, size = GameType.Caption)
        Pagination(page = state.page.value, pageCount = 4, onPageChange = { state.page.value = it })
    }
}

context(_: Composer)
private fun PartyListingRow(
    name: String,
    meta: String,
    tag: String,
    tone: BadgeTone,
    action: String,
    variant: ButtonVariant,
    onAction: () -> Unit,
) {
    val palette = gamePalette
    Panel(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetweenHorizontal,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GameText(name, weight = FontWeight.SemiBold)
                    Badge(tag, tone = tone)
                }
                GameText(meta, color = palette.mutedForeground, size = GameType.Caption)
            }
            Button(label = action, onClick = onAction, variant = variant, compact = true)
        }
    }
}

context(_: Composer)
private fun ControlsTabBody(state: GameUiShowcaseState) {
    Panel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(GameSpace.Sm)) {
            SettingRow("Ambient Sound", subtitle = "Spatial combat and UI audio") {
                Switch(checked = state.soundEnabled.value, onCheckedChange = { state.soundEnabled.value = it })
            }
            SettingRow("Auto-Loot Party Drops", subtitle = "Collect eligible currency automatically") {
                Checkbox(checked = state.autoLoot.value, onCheckedChange = { state.autoLoot.value = it })
            }
            SettingRow("HUD Scale", subtitle = "${(75 + state.hudScale.value * 50).toInt()}%") {
                Slider(
                    value = state.hudScale.value,
                    onValueChange = { state.hudScale.value = it },
                    modifier = Modifier.width(180.dp),
                )
            }
            SettingRow("Render Quality", subtitle = "Choose shading preset") {
                Row(horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Md)) {
                    Radio(selected = state.quality.value == 0, onClick = { state.quality.value = 0 }, label = "High")
                    Radio(selected = state.quality.value == 1, onClick = { state.quality.value = 1 }, label = "Ultra")
                }
            }
        }
    }
}
