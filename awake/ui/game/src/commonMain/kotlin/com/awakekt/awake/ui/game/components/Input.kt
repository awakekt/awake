/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.components

import com.awakekt.awake.compose.foundation.interaction.InteractionSource
import com.awakekt.awake.compose.foundation.layout.fillMaxWidth
import com.awakekt.awake.compose.foundation.layout.height
import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.relocation.BringIntoViewRequester
import com.awakekt.awake.compose.foundation.relocation.bringIntoViewRequester
import com.awakekt.awake.compose.foundation.skin.LocalSkin
import com.awakekt.awake.compose.foundation.skin.Skin
import com.awakekt.awake.compose.foundation.skin.ink
import com.awakekt.awake.compose.foundation.skin.skinPart
import com.awakekt.awake.compose.foundation.text.BasicTextField
import com.awakekt.awake.compose.foundation.text.TextFieldState
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.draw.drawBehind
import com.awakekt.awake.compose.ui.focus.onFocusChanged
import com.awakekt.awake.core.text.theme.TextStyle
import com.awakekt.awake.ui.game.theme.GamePalette
import com.awakekt.awake.ui.game.theme.GameRadius
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.gameControlHeight
import com.awakekt.awake.ui.game.theme.gameMetrics
import com.awakekt.awake.ui.game.theme.gamePalette

/**
 * Skinnable single-line game text input field backed by [BasicTextField].
 *
 * Honors [GameSkinKeys.InputFace] and per-state ink from [LocalSkin], automatically scrolls itself
 * into view via [BringIntoViewRequester] when focused inside a scrollable dialog or form, and scales
 * its height for touch targets under [com.awakekt.awake.ui.game.theme.LocalGameTouch].
 */
@Suppress("LongParameterList")
context(_: Composer)
fun Input(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    enabled: Boolean = true,
    compact: Boolean = false,
    mask: Char? = null,
    revealLastTyped: Boolean = false,
    onSubmit: (() -> Unit)? = null,
    interactionSource: InteractionSource? = null,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val skin = LocalSkin.current
    val owned = remember { InteractionSource() }
    val interaction = interactionSource ?: owned
    val bringIntoView = remember { BringIntoViewRequester() }
    val skinned = skin != null && GameSkinKeys.InputFace in skin
    val fieldHeight = gameControlHeight(compact = compact)
    val ink = (if (skinned) skin.ink(GameSkinKeys.InputFace, interaction, enabled) else null) ?: palette.foreground
    val effectiveInk = if (enabled) ink else ink.withAlpha(ink.a * INPUT_DISABLED_ALPHA)

    val chrome = modifier
        .fillMaxWidth()
        .height(fieldHeight)
        .bringIntoViewRequester(bringIntoView)
        .onFocusChanged { focused -> if (focused) bringIntoView.bringIntoView() }
        .inputSurface(skin, palette, interaction, enabled)
        .padding(horizontal = GameSpace.Sm, vertical = GameSpace.Xs)

    BasicTextField(
        state = state,
        modifier = chrome,
        style = TextStyle(size = metrics.controlFontSize, color = effectiveInk),
        interactionSource = interaction,
        placeholder = placeholder,
        placeholderColor = palette.mutedForeground,
        singleLine = true,
        mask = mask,
        revealLastTyped = revealLastTyped,
        onSubmit = onSubmit,
        enabled = enabled,
    )
}

context(_: Composer)
private fun Modifier.inputSurface(
    skin: Skin?,
    palette: GamePalette,
    interaction: InteractionSource,
    enabled: Boolean,
): Modifier = if (skin != null && GameSkinKeys.InputFace in skin) {
    skinPart(GameSkinKeys.InputFace, interaction, enabled)
} else {
    drawBehind {
        val radius = GameRadius.Control.value * density
        val borderW = GameSpace.Hairline.value * density
        val share = if (enabled) 1f else INPUT_DISABLED_ALPHA
        val borderColor = if (enabled && interaction.isFocused) {
            palette.primary
        } else {
            palette.border.withAlpha(palette.border.a * share)
        }
        drawRoundedRect(0f, 0f, width.toFloat(), height.toFloat(), palette.muted.withAlpha(palette.muted.a * share), radius)
        drawRoundedRectBorder(
            x = 0f,
            y = 0f,
            width = width.toFloat(),
            height = height.toFloat(),
            color = borderColor,
            radius = radius,
            strokeWidth = borderW,
        )
    }
}

private const val INPUT_DISABLED_ALPHA = 0.5f
