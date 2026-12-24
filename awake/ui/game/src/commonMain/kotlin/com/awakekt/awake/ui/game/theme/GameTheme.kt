/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.theme

import com.awakekt.awake.compose.foundation.skin.LocalSkin
import com.awakekt.awake.compose.foundation.skin.Skin
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.CompositionLocal
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.compositionLocalOf
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.provides
import com.awakekt.awake.compose.ui.platform.LocalTextStyle
import com.awakekt.awake.compose.ui.unit.Dp

/** Ambient [GamePalette] read by `:awake:ui:game` components; defaults to [GamePalettes.Dark]. */
val LocalGamePalette: CompositionLocal<GamePalette> = compositionLocalOf { GamePalettes.Dark }

/** Ambient [GameMetrics] read by `:awake:ui:game` components; defaults to [GameMetrics.Default]. */
val LocalGameMetrics: CompositionLocal<GameMetrics> = compositionLocalOf { GameMetrics.Default }

/** Ambient touch-input hint (`true` enlarges interactive targets to [GameMetrics.touchTargetHeight]). */
val LocalGameTouch: CompositionLocal<Boolean> = compositionLocalOf { false }

/** Current ambient [GamePalette]. */
context(_: Composer)
val gamePalette: GamePalette get() = LocalGamePalette.current

/** Current ambient [GameMetrics]. */
context(_: Composer)
val gameMetrics: GameMetrics get() = LocalGameMetrics.current

/** Whether the enclosing host uses finger-sized touch targets ([LocalGameTouch]). */
context(_: Composer)
val isGameTouch: Boolean get() = LocalGameTouch.current

/**
 * Returns the interactive height for standard game buttons and fields: at least
 * [GameMetrics.touchTargetHeight] when [isGameTouch] is `true`, otherwise [GameMetrics.controlHeight].
 */
context(_: Composer)
fun gameControlHeight(compact: Boolean = false): Dp {
    val metrics = gameMetrics
    val pointer = if (compact) metrics.compactControlHeight else metrics.controlHeight
    return if (isGameTouch && metrics.touchTargetHeight.value > pointer.value) {
        metrics.touchTargetHeight
    } else {
        pointer
    }
}

/**
 * Installs a game design-system theme into the composition subtree.
 *
 * Provides [palette], [metrics], [touch], baseline [LocalTextStyle] ink, and an optional [skin]
 * (via [LocalSkin]). When [skin] is `null`, the enclosing [LocalSkin] is preserved unless
 * [clearSkin] is `true`.
 */
context(_: Composer)
fun GameTheme(
    palette: GamePalette = GamePalettes.Dark,
    metrics: GameMetrics = GameMetrics.Default,
    touch: Boolean = LocalGameTouch.current,
    skin: Skin? = LocalSkin.current,
    clearSkin: Boolean = false,
    content: context(Composer) () -> Unit,
) {
    val resolvedSkin = if (clearSkin) null else skin
    val textStyle = LocalTextStyle.current.copy(color = palette.foreground, size = metrics.bodyFontSize)
    CompositionLocalProvider(
        LocalGamePalette provides palette,
        LocalGameMetrics provides metrics,
        LocalGameTouch provides touch,
        LocalSkin provides resolvedSkin,
        LocalTextStyle provides textStyle,
        content = content,
    )
}

/**
 * Switches [content] to [GamePalette.onTrack] so text and badges drawn atop dark HUD tracks or an
 * unpanelled 3D world stay high-contrast under light themes without altering dark themes.
 */
context(_: Composer)
fun GameOnTrack(content: context(Composer) () -> Unit) {
    val currentPalette = gamePalette
    val trackPalette = currentPalette.onTrack()
    if (trackPalette === currentPalette) {
        content()
    } else {
        val textStyle = LocalTextStyle.current.copy(color = trackPalette.foreground)
        CompositionLocalProvider(
            LocalGamePalette provides trackPalette,
            LocalTextStyle provides textStyle,
            content = content,
        )
    }
}
