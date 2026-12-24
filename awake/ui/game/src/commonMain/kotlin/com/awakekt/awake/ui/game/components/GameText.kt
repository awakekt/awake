/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.components

import com.awakekt.awake.compose.foundation.text.Text
import com.awakekt.awake.compose.foundation.text.TextOverflow
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.platform.LocalTextStyle
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.math2d.Sp
import com.awakekt.awake.core.text.font.FontWeight
import com.awakekt.awake.core.text.theme.TextOutline
import com.awakekt.awake.core.text.theme.TextShadow
import com.awakekt.awake.ui.game.theme.gameMetrics
import com.awakekt.awake.ui.game.theme.gamePalette

/**
 * Themed game text label.
 *
 * Reads foreground color from [color] (falling back to [LocalTextStyle]'s color or
 * [com.awakekt.awake.ui.game.theme.GamePalette.foreground]) and text size from [size] (falling
 * back to [com.awakekt.awake.ui.game.theme.GameMetrics.bodyFontSize]). Set [onWorld] to `true`
 * for text floating directly over a 3D scene to automatically apply [com.awakekt.awake.ui.game.theme.GamePalette.onWorld]
 * ink with a crisp drop shadow in [com.awakekt.awake.ui.game.theme.GamePalette.shade].
 */
@Suppress("LongParameterList")
context(_: Composer)
fun GameText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color? = null,
    size: Sp? = null,
    weight: FontWeight = FontWeight.Normal,
    onWorld: Boolean = false,
    outlineColor: Color? = null,
    shadow: TextShadow? = null,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    overflow: TextOverflow = if (singleLine) TextOverflow.Ellipsis else TextOverflow.Clip,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val ambient = LocalTextStyle.current
    val resolvedColor = color ?: if (onWorld) palette.onWorld else ambient.color
    val resolvedShadow = shadow ?: if (onWorld) {
        TextShadow(palette.shade.withAlpha(WORLD_SHADOW_ALPHA), WORLD_SHADOW_OFFSET, WORLD_SHADOW_OFFSET, WORLD_SHADOW_BLUR)
    } else {
        null
    }
    val resolvedOutline = outlineColor?.let { TextOutline(it, OUTLINE_WIDTH) }
    val style = ambient.copy(
        color = resolvedColor,
        size = size ?: metrics.bodyFontSize,
        weight = weight,
        shadow = resolvedShadow,
        outline = resolvedOutline,
    )
    Text(
        text = text,
        modifier = modifier,
        style = style,
        overflow = overflow,
        softWrap = !singleLine,
        maxLines = maxLines,
    )
}

private const val WORLD_SHADOW_ALPHA = 0.85f
private const val WORLD_SHADOW_OFFSET = 1f
private const val WORLD_SHADOW_BLUR = 2f
private const val OUTLINE_WIDTH = 1f
