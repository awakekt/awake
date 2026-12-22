/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.components

import com.awakekt.awake.compose.foundation.background
import com.awakekt.awake.compose.foundation.border
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.BoxScope
import com.awakekt.awake.compose.foundation.layout.Spacer
import com.awakekt.awake.compose.foundation.layout.fillMaxHeight
import com.awakekt.awake.compose.foundation.layout.fillMaxWidth
import com.awakekt.awake.compose.foundation.layout.height
import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.layout.width
import com.awakekt.awake.compose.foundation.skin.FrameKey
import com.awakekt.awake.compose.foundation.skin.LocalSkin
import com.awakekt.awake.compose.foundation.skin.skinPart
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.provides
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.graphics.RoundedCornerShape
import com.awakekt.awake.compose.ui.platform.LocalTextStyle
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.ui.game.theme.GameRadius
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.gamePalette

/**
 * Skinnable game panel / card container.
 *
 * Draws [GameSkinKeys.PanelFrame] when declared by [LocalSkin], otherwise falls back to
 * [com.awakekt.awake.ui.game.theme.GamePalette.surface] with a 1 dp
 * [com.awakekt.awake.ui.game.theme.GamePalette.border] rim.
 */
context(_: Composer)
fun Panel(
    modifier: Modifier = Modifier,
    padding: Dp = GameSpace.Md,
    cornerRadius: Dp = GameRadius.Panel,
    contentAlignment: Alignment = Alignment.TopStart,
    skinKey: FrameKey = GameSkinKeys.PanelFrame,
    content: context(Composer) BoxScope.() -> Unit,
) {
    val palette = gamePalette
    val skin = LocalSkin.current
    val skinned = skin != null && skinKey in skin
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val surfaceMod = if (skinned) {
        modifier.skinPart(skinKey)
    } else {
        modifier
            .background(palette.surface, shape)
            .border(GameSpace.Hairline, palette.border, shape)
    }
    val padded = if (padding.value > 0f) surfaceMod.padding(padding) else surfaceMod
    val ink = skin?.ink(skinKey)
    if (ink != null) {
        CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(color = ink)) {
            Box(padded, contentAlignment = contentAlignment, content = content)
        }
    } else {
        Box(padded, contentAlignment = contentAlignment, content = content)
    }
}

/**
 * Skinnable recessed well inside a [Panel] or window (for example a grid container, stats box,
 * or preview stage).
 *
 * Draws [GameSkinKeys.WellFrame] when declared by [LocalSkin], otherwise falls back to
 * [com.awakekt.awake.ui.game.theme.GamePalette.muted] with a subtle hairline border.
 */
context(_: Composer)
fun Well(
    modifier: Modifier = Modifier,
    padding: Dp = GameSpace.Sm,
    cornerRadius: Dp = GameRadius.Control,
    contentAlignment: Alignment = Alignment.TopStart,
    content: context(Composer) BoxScope.() -> Unit,
) {
    val palette = gamePalette
    val skin = LocalSkin.current
    val skinned = skin != null && GameSkinKeys.WellFrame in skin
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val surfaceMod = if (skinned) {
        modifier.skinPart(GameSkinKeys.WellFrame)
    } else {
        modifier
            .background(palette.muted, shape)
            .border(GameSpace.Hairline, palette.hairline, shape)
    }
    val padded = if (padding.value > 0f) surfaceMod.padding(padding) else surfaceMod
    Box(padded, contentAlignment = contentAlignment, content = content)
}

/**
 * Thin horizontal or vertical hairline separator colored with
 * [com.awakekt.awake.ui.game.theme.GamePalette.hairline].
 */
context(_: Composer)
fun Divider(
    modifier: Modifier = Modifier,
    vertical: Boolean = false,
    thickness: Dp = GameSpace.Hairline,
    color: Color? = null,
) {
    val resolved = color ?: gamePalette.hairline
    val sized = if (vertical) {
        modifier.width(thickness).fillMaxHeight()
    } else {
        modifier.fillMaxWidth().height(thickness)
    }
    Spacer(sized.background(resolved))
}

internal fun Dp.coerceAtLeastDp(minimum: Dp): Dp = if (value < minimum.value) minimum else this

internal val DefaultZeroDp: Dp = 0.dp
