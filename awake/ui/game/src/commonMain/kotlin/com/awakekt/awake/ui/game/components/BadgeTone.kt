/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.game.components

/** Semantic visual tone for [Badge]. */
enum class BadgeTone {
    /** Neutral tag fill (`palette.tag` / `palette.tagForeground`). */
    Neutral,

    /** Highlighted accent pill (`palette.primary`). */
    Accent,

    /** Success or active-status pill (`palette.positive`). */
    Positive,

    /** Attention or caution pill (`palette.warning`). */
    Warning,

    /** Error or critical-status pill (`palette.destructive`). */
    Destructive,
}
