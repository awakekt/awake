/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.game.components

/**
 * Descriptor for one tab in [TabBar].
 *
 * @property label Visible tab caption.
 * @property badgeCount Optional notification count displayed as a compact badge when `> 0`.
 * @property enabled Whether the tab can be selected.
 */
data class TabItem(
    val label: String,
    val badgeCount: Int = 0,
    val enabled: Boolean = true,
)
