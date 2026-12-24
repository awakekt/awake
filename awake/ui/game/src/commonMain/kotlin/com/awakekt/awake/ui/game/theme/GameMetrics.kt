/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.game.theme

import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.math2d.Sp
import com.awakekt.awake.core.math2d.sp

/** Standard spacing rhythm in [Dp] shared across game UI containers and controls. */
object GameSpace {
    /** 1 dp hairline thickness. */
    val Hairline: Dp = 1.dp

    /** 4 dp tight gap (icon-to-label, compact chips). */
    val Xs: Dp = 4.dp

    /** 8 dp compact gap (control groups, form rows). */
    val Sm: Dp = 8.dp

    /** 12 dp standard inset (panel padding, list gaps). */
    val Md: Dp = 12.dp

    /** 16 dp section padding (dialog body, window margins). */
    val Lg: Dp = 16.dp

    /** 24 dp major group separation. */
    val Xl: Dp = 24.dp
}

/** Standard corner radius tokens in [Dp] for game UI surfaces and controls. */
object GameRadius {
    /** Sharp 2 dp radius for tiny indicators and compact HUD bars. */
    val Sharp: Dp = 2.dp

    /** 4 dp radius for buttons, inputs, tabs, and item slots. */
    val Control: Dp = 4.dp

    /** 6 dp radius for windows, dialogs, tooltips, and cards. */
    val Panel: Dp = 6.dp

    /** Large pill radius for switches, badges, and capsule gauges. */
    val Pill: Dp = 999.dp
}

/** Standard typography scale in [Sp] for game UI controls and HUD readouts. */
object GameType {
    /** 10 sp compact corner tags, hotkeys, and stack counts. */
    val Micro: Sp = 10.sp

    /** 12 sp captions, metadata, and secondary labels. */
    val Caption: Sp = 12.sp

    /** 13 sp dense game body copy and control labels. */
    val Body: Sp = 13.sp

    /** 15 sp window and dialog titles. */
    val Title: Sp = 15.sp

    /** 18 sp section headings and empty-state titles. */
    val Heading: Sp = 18.sp
}

/**
 * Density and geometry metrics supplied through [LocalGameMetrics].
 *
 * Keeps desktop pointer layouts crisp and dense while automatically scaling interactive targets to
 * finger-safe sizes when [LocalGameTouch] is `true`.
 *
 * @property controlHeight Default height of pointer-sized buttons, inputs, and tab bars.
 * @property compactControlHeight Dense desktop height for toolbar or inline actions.
 * @property touchTargetHeight Minimum interactive target height on touch viewports (44 dp).
 * @property buttonMinWidth Default minimum width for standalone action buttons.
 * @property titleBarHeight Height of floating window and modal dialog title bars.
 * @property dialogWidth Default width of [com.awakekt.awake.ui.game.chrome.Dialog].
 * @property windowPadding Standard inner padding for windows and cards.
 * @property slotSize Default square side length for [com.awakekt.awake.ui.game.hud.Slot].
 * @property gaugeHeight Default height of [com.awakekt.awake.ui.game.hud.Gauge].
 * @property controlFontSize Text size used in buttons, tabs, and inputs.
 * @property titleFontSize Text size used in window and dialog title bars.
 * @property bodyFontSize Text size used in body copy and descriptions.
 * @property captionFontSize Text size used in subtitles, captions, and badges.
 * @property actionsCentered Whether dialog footer actions align centered instead of end-aligned.
 */
data class GameMetrics(
    val controlHeight: Dp = 36.dp,
    val compactControlHeight: Dp = 32.dp,
    val touchTargetHeight: Dp = 44.dp,
    val buttonMinWidth: Dp = 96.dp,
    val titleBarHeight: Dp = 38.dp,
    val dialogWidth: Dp = 360.dp,
    val windowPadding: Dp = GameSpace.Md,
    val slotSize: Dp = 44.dp,
    val gaugeHeight: Dp = 18.dp,
    val controlFontSize: Sp = GameType.Body,
    val titleFontSize: Sp = GameType.Title,
    val bodyFontSize: Sp = GameType.Body,
    val captionFontSize: Sp = GameType.Caption,
    val actionsCentered: Boolean = false,
) {
    /** Preset [GameMetrics] configurations. */
    companion object {
        /** Balanced default metrics suitable for desktop and touch game UIs. */
        val Default: GameMetrics = GameMetrics()

        /** Tighter metrics tailored for dense RPG/RTS windows and inspector HUDs. */
        val Compact: GameMetrics = GameMetrics(
            controlHeight = 30.dp,
            compactControlHeight = 26.dp,
            buttonMinWidth = 84.dp,
            titleBarHeight = 32.dp,
            windowPadding = GameSpace.Sm,
            slotSize = 38.dp,
            gaugeHeight = 16.dp,
        )
    }
}
