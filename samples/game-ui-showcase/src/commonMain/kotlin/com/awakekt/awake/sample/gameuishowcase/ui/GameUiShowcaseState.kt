/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.sample.gameuishowcase.ui

import com.awakekt.awake.compose.foundation.text.TextFieldState
import com.awakekt.awake.compose.game.InMemoryOverlayWindowPlaceStore
import com.awakekt.awake.compose.runtime.MutableState
import com.awakekt.awake.compose.runtime.mutableStateOf

internal class GameUiShowcaseState(
    initialPreset: ShowcaseSkinPreset = ShowcaseSkinPreset.DefaultDark,
) {
    val preset: MutableState<ShowcaseSkinPreset> = mutableStateOf(initialPreset)
    val selectedTab: MutableState<Int> = mutableStateOf(0)
    val selectedSlot: MutableState<Int> = mutableStateOf(0)
    val hpFraction: MutableState<Float> = mutableStateOf(0.84f)
    val mpFraction: MutableState<Float> = mutableStateOf(0.62f)
    val page = mutableStateOf(0)
    val partyOpen = mutableStateOf<Boolean?>(null)
    val wide = mutableStateOf(false)
    val party = mutableStateOf("Sky Citadel")
    val joined = mutableStateOf<String?>(null)
    val order = mutableStateOf(ShowcaseIcon.entries.toList())
    val cooldownEnds = ShowcaseIcon.entries.associateWith { mutableStateOf(0f) }
    val soundEnabled: MutableState<Boolean> = mutableStateOf(true)
    val autoLoot: MutableState<Boolean> = mutableStateOf(true)
    val hudScale: MutableState<Float> = mutableStateOf(0.75f)
    val quality: MutableState<Int> = mutableStateOf(1)
    val dialogOpen: MutableState<Boolean> = mutableStateOf(false)
    val filterState: TextFieldState = TextFieldState("")
    val placeStore: InMemoryOverlayWindowPlaceStore = InMemoryOverlayWindowPlaceStore()

    fun swap(from: Int, to: Int) {
        val items = order.value.toMutableList()
        items[from] = items.set(to, items[from])
        order.value = items
        selectedSlot.value = to
    }

    fun invite(name: String) {
        party.value = name
        dialogOpen.value = true
    }
}
