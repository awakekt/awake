/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.game

/**
 * Coarse responsive layout tier for a measured viewport or screen container.
 *
 * Screens branch on [WindowSizeClass] rather than hard-coding pixel checks so phone, tablet,
 * and desktop layouts stay consistent across display densities and scaled HUD roots.
 */
enum class WindowSizeClass {
    /** Compact room such as a phone (portrait or landscape) or a narrow split-screen pane. */
    Compact,

    /** Medium room such as a large phone, small tablet, or resized desktop window. */
    Medium,

    /** Expanded room such as a full tablet or desktop window with space for multi-pane layouts. */
    Expanded,
}
