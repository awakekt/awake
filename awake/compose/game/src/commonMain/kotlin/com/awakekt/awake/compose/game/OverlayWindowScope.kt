/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.game

import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.ui.Modifier

/**
 * Declarative scope inside [OverlayWindowHost] used to declare floating and modal windows
 * without manual world registries or imperative `register`/`unregister` lifecycle boilerplate.
 */
class OverlayWindowScope internal constructor() {
    internal class Entry(
        val id: String,
        val visible: Boolean,
        val modifier: Modifier,
        val modal: Boolean,
        val dismissOnOutsideClick: Boolean,
        val dismissOnEscape: Boolean,
        val onClose: (() -> Unit)?,
        val content: context(Composer)
        () -> Unit,
    )

    internal val entries = ArrayList<Entry>()
    internal val entriesById = HashMap<String, Entry>()

    internal fun reset() {
        entries.clear()
        entriesById.clear()
    }

    /**
     * Declares an overlay window identified by [id].
     *
     * When [visible] transitions from `false` to `true`, [OverlayWindowHost] promotes [id] to the
     * front of the stack automatically. Clicking anywhere inside [modifier]'s bounds promotes a
     * floating window to the front without consuming child button clicks, and [onClose] is invoked
     * on Escape dismissal (when [dismissOnEscape] is `true`), outside-click dismissal (when
     * [modal] and [dismissOnOutsideClick] are `true`), and [OverlayWindowStack.closeFront].
     *
     * Setting [modal] to `true` renders the window in a modal dialog layer that traps Tab focus,
     * blocks pointer clicks behind it, sets `InputOwnership.isModalOpen`, and takes Escape
     * precedence over floating windows.
     */
    @Suppress("LongParameterList")
    fun window(
        id: String,
        visible: Boolean,
        modifier: Modifier = Modifier,
        modal: Boolean = false,
        dismissOnOutsideClick: Boolean = false,
        dismissOnEscape: Boolean = true,
        onClose: (() -> Unit)? = null,
        content: context(Composer) () -> Unit,
    ) {
        require(id.isNotBlank()) { "Overlay window id must not be blank" }
        val entry = Entry(
            id = id,
            visible = visible,
            modifier = modifier,
            modal = modal,
            dismissOnOutsideClick = dismissOnOutsideClick,
            dismissOnEscape = dismissOnEscape,
            onClose = onClose,
            content = content,
        )
        entries.add(entry)
        entriesById[id] = entry
    }
}
