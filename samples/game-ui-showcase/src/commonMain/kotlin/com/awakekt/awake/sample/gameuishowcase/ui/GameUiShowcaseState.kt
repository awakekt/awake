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
    val page: MutableState<Int> = mutableStateOf(1)
    val soundEnabled: MutableState<Boolean> = mutableStateOf(true)
    val autoLoot: MutableState<Boolean> = mutableStateOf(true)
    val hudScale: MutableState<Float> = mutableStateOf(0.75f)
    val quality: MutableState<Int> = mutableStateOf(1)
    val dialogOpen: MutableState<Boolean> = mutableStateOf(false)
    val filterState: TextFieldState = TextFieldState("")
    val placeStore: InMemoryOverlayWindowPlaceStore = InMemoryOverlayWindowPlaceStore()
}
