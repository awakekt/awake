/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.sample.gameuishowcase.ui

import com.awakekt.awake.compose.foundation.Image
import com.awakekt.awake.compose.foundation.background
import com.awakekt.awake.compose.foundation.layout.Arrangement
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.Column
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.fillMaxSize
import com.awakekt.awake.compose.foundation.layout.fillMaxWidth
import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.foundation.layout.width
import com.awakekt.awake.compose.foundation.rememberScrollState
import com.awakekt.awake.compose.foundation.verticalScroll
import com.awakekt.awake.compose.game.LocalOverlayWindowPlaceStore
import com.awakekt.awake.compose.game.LocalWindowSize
import com.awakekt.awake.compose.game.WindowSizeBox
import com.awakekt.awake.compose.game.dragSource
import com.awakekt.awake.compose.game.dropTarget
import com.awakekt.awake.compose.game.rememberDragDropState
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.provides
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.draw.drawBehind
import com.awakekt.awake.compose.ui.platform.LocalFrameClock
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
)

private val ShowcaseHotbarItems = listOf(
    HotbarItem("Solar Blade", "Mythic Weapon", "+120 Attack, +15% Crit Rate", Color.fromHex(0xB89A5E), "+9", null),
    HotbarItem("Elixir of Vigor", "Consumable", "Restores 2,500 HP instantly.", null, null, "24"),
    HotbarItem("Aegis Ward", "Defense Skill", "Absorbs 3,000 damage for 8s.", Color.fromHex(0x5E7E9C), null, null),
    HotbarItem("Astral Dash", "Mobility Skill", "Blink forward 12m.", null, null, null),
    HotbarItem("Phoenix Seal", "Epic Relic", "Revive with 60% HP.", Color.fromHex(0x9E5E5E), "Lv5", "3"),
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
                    val viewport = LocalWindowSize.current
                    val open = state.partyOpen.value ?: (viewport.width.value >= 840f && !viewport.isCompact)
                    if (!open || !viewport.isCompact) {
                        TopSkinBar(state, open)
                        LeftHudColumn(state)
                    }
                    if (open) {
                        FloatingShowcaseWindow(state)
                    }
                    if (state.dialogOpen.value) {
                        Dialog(
                            title = "Enter ${state.party.value}?",
                            onDismiss = { state.dialogOpen.value = false },
                            modifier = Modifier.testTag("showcase.dialog"),
                            actions = {
                                Button("Cancel", onClick = { state.dialogOpen.value = false }, variant = ButtonVariant.Outline)
                                Button("Ready", onClick = { state.joined.value = state.party.value; state.dialogOpen.value = false }, variant = ButtonVariant.Primary)
                            },
                        ) {
                            GameText("Your party is ready to enter ${state.party.value}.")
                            GameText("Active skin: ${active.label}")
                        }
                    }
                }
            }
        }
    }
}

context(_: Composer)
private fun TopSkinBar(state: GameUiShowcaseState, open: Boolean) {
    val palette = gamePalette
    val active = state.preset.value
    val narrow = LocalWindowSize.current.width.value < 840f
    Row(
        modifier = Modifier.fillMaxWidth().background(palette.background).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetweenHorizontal,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!narrow) GameText("Awake  /  Game UI", size = GameType.Title, weight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Xs), verticalAlignment = Alignment.CenterVertically) {
            for (preset in ShowcaseSkinPreset.entries) {
                if (narrow && preset != active) continue
                val next = if (narrow) ShowcaseSkinPreset.entries[(active.ordinal + 1) % ShowcaseSkinPreset.entries.size] else preset
                Button(
                    onClick = { state.preset.value = next },
                    variant = if (preset == active) ButtonVariant.Primary else ButtonVariant.Outline,
                    compact = true,
                    modifier = Modifier.testTag("skin.${preset.name}"),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Xs), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(preset.palette.surface).padding(3.dp).background(preset.palette.primary))
                        GameText(
                            if (narrow) "${preset.label} >" else preset.label,
                            color = if (preset == active) palette.buttonForeground else palette.foreground,
                            size = GameType.Caption,
                        )
                    }
                }
            }
        }
        if (!open) {
            Button("Party", { state.partyOpen.value = true }, compact = true, modifier = Modifier.testTag("party.open"))
        }
        Button(
            "Dialog",
            { state.invite("Sky Citadel") },
            variant = ButtonVariant.Ghost,
            compact = true,
            modifier = Modifier.testTag("showcase.openDialog"),
        )
    }
}

context(_: Composer)
private fun LeftHudColumn(state: GameUiShowcaseState) {
    val selected = ShowcaseHotbarItems[state.order.value[state.selectedSlot.value].ordinal]
    val hpNow = (state.hpFraction.value * 10_000).toInt()
    val mpNow = (state.mpFraction.value * 1_000).toInt()

    Column(
        modifier = Modifier.padding(start = 12.dp, top = 64.dp, end = 12.dp).width(310.dp).verticalScroll(rememberScrollState()),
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

        GameText("Quick slots", size = GameType.Title, weight = FontWeight.SemiBold)
        HotbarSlotsRow(state)

        TooltipCard(
            title = selected.name,
            subtitle = selected.rarity,
            maxWidth = 310.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            GameText(selected.description)
            GameText("Tap to activate or drag to swap slots.", size = GameType.Caption)
        }
        state.joined.value?.let { Badge("Joined $it", tone = BadgeTone.Positive) }
    }
}

context(_: Composer)
private fun HotbarSlotsRow(state: GameUiShowcaseState) {
    val drag = rememberDragDropState<Int>()
    val clock = LocalFrameClock.current
    val size = ((LocalWindowSize.current.width.value - 44f) / 5f).coerceIn(36f, 58f)
    Row(horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Xs)) {
        state.order.value.forEachIndexed { index, icon ->
            val item = ShowcaseHotbarItems[icon.ordinal]
            val end = state.cooldownEnds.getValue(icon)
            val left = if (end.value > 0f) (end.value - clock.totalSeconds).coerceAtLeast(0f) else 0f
            // Stop observing frame time when this slot is ready again.
            if (left == 0f && end.value > 0f) end.value = 0f
            val target = "slot.$index"
            val hover = drag.active?.let { drag.targetAt(it.screenX, it.screenY) == target } ?: false
            Slot(
                size = size.dp,
                tint = item.tint,
                selected = hover || state.selectedSlot.value == index,
                dimmed = drag.active?.payload == index,
                hotkey = (index + 1).toString(),
                tag = item.tag,
                count = item.count,
                cooldownFraction = left / 2f,
                cooldownLabel = if (left > 0f) kotlin.math.ceil(left).toInt().toString() else null,
                contentDescription = item.name,
                onClick = {
                    state.selectedSlot.value = index
                    if (clock.totalSeconds >= end.value) end.value = clock.totalSeconds + 2f
                },
                modifier = Modifier.testTag("hud.slot.$index").dropTarget(drag, target).dragSource(drag, index) {
                    for (drop in drag.drainForOwner("slot")) {
                        val to = drop.targetId?.substringAfter('.')?.toIntOrNull() ?: continue
                        state.swap(drop.payload, to)
                    }
                    drag.consumeUnclaimed { true }
                },
            ) {
                Image(icon.bitmap, null, Modifier.size(33.dp).background(Color.fromHex(0x182032)))
            }
        }
    }
}

context(_: Composer)
private fun FloatingShowcaseWindow(state: GameUiShowcaseState) {
    val viewport = LocalWindowSize.current
    Window(
        id = "party-finder",
        title = "Party Finder",
        width = if (state.wide.value) 680.dp else (viewport.width.value - 348f).coerceIn(480f, 592f).dp,
        initialX = if (viewport.width.value >= 840f) 336.dp else 12.dp,
        initialY = 64.dp,
        placeStore = state.placeStore,
        onClose = { state.partyOpen.value = false },
        headerActions = {
            if (!LocalWindowSize.current.isCompact) {
                Button(
                    if (state.wide.value) "Shrink" else "Expand",
                    { state.wide.value = !state.wide.value },
                    compact = true,
                    modifier = Modifier.testTag("party.resize"),
                )
                Button(
                    "Reset",
                    { state.wide.value = false; state.placeStore.clear("party-finder") },
                    compact = true,
                    modifier = Modifier.testTag("party.reset"),
                )
            }
        },
        modifier = Modifier.testTag("showcase.window"),
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(GameSpace.Sm)) {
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
}

context(_: Composer)
private fun BrowseTabBody(state: GameUiShowcaseState) {
    Input(
        state = state.filterState,
        placeholder = "Search parties...",
        modifier = Modifier.fillMaxWidth(),
    )
    val query = state.filterState.text.trim()
    val matches = remember(query) { parties.filter { it.name.contains(query, ignoreCase = true) } }
    val pages = ((matches.size + 2) / 3).coerceAtLeast(1)
    val page = state.page.value.coerceAtMost(pages - 1)
    if (matches.isEmpty()) GameText("No matching parties")
    for (index in page * 3 until minOf(page * 3 + 3, matches.size)) {
        val party = matches[index]
        PartyListingRow(
            party.name,
            party.meta,
            party.tag,
            party.tone,
            if (party.tag == "Open") "Join" else "Apply",
            if (party.tag == "Open") ButtonVariant.Primary else ButtonVariant.Outline,
        ) { state.invite(party.name) }
    }
    if (pages > 1) Pagination(page = page, pageCount = pages, onPageChange = { state.page.value = it })
}

private data class Party(val name: String, val meta: String, val tag: String, val tone: BadgeTone)

private val parties = listOf(
    Party("Vanguard Raid", "Lv. 75-100   5/8 members", "Open", BadgeTone.Positive),
    Party("Sky Citadel", "Lv. 60-90   4/8 members", "Apply", BadgeTone.Accent),
    Party("Crystal Cavern", "Lv. 50-80   7/8 members", "1 Spot", BadgeTone.Warning),
    Party("Amber Vale", "Lv. 40-60   3/8 members", "Open", BadgeTone.Positive),
    Party("Frost Peak", "Lv. 65-90   6/8 members", "Apply", BadgeTone.Accent),
    Party("Sunken Keep", "Lv. 70-95   7/8 members", "1 Spot", BadgeTone.Warning),
)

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
    Panel(Modifier.fillMaxWidth().testTag("party.$name")) {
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
                    modifier = Modifier.width(112.dp),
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
