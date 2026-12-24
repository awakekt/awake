/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.game.components

/** Visual hierarchy variant for [Button]. */
enum class ButtonVariant {
    /** Filled accent gradient for the single primary forward action in a view. */
    Primary,

    /** Neutral bordered button for secondary or reversible actions beside a primary button. */
    Outline,

    /** Soft destructive crimson fill and border for irreversible confirmation actions. */
    Destructive,

    /** Quiet borderless action showing a subtle wash only on hover or press. */
    Ghost,

    /** Quiet borderless destructive trigger highlighting in destructive ink on hover or press. */
    GhostDestructive,
}
