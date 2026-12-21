/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.engine.platform.lifecycle

import com.awakekt.awake.core.input.InputSnapshot

/**
 * Everything one frame hands [AppLifecycle.update].
 *
 * Pushed rather than pulled: a game's update never reaches into ambient state for the frame it
 * is already being called about. [input] is the snapshot taken for this frame specifically --
 * the long-lived `Input` accumulator behind it stays an injected service, since platform
 * bridges write into it outside the frame.
 *
 * New per-frame values belong here rather than as extra `update` parameters.
 *
 * @property delta Elapsed time in seconds since the previous frame.
 * @property viewportWidth Framebuffer width in physical pixels.
 * @property viewportHeight Framebuffer height in physical pixels.
 * @property input Input state snapshot captured for this frame.
 * @property density Physical pixels per dp-equivalent display unit.
 * @property safeArea What covers the window's edges, in dp, as its platform reports it: a notch,
 *   rounded corners, system bars drawn over the game. [DisplayInsets.None] where nothing does or the
 *   host cannot tell.
 * @property dpi The screen's real dots per inch, physical pixels to a physical inch, where the
 *   platform can tell; 0 where it cannot, for a reader to fall back on 160 per dp.
 * @property systemGestureInsets Edges where the OS handles system gestures, in dp, independently
 *   of [safeArea]. Layouts can choose to avoid these edges too. None where the host reports none.
 * @property ime What the on-screen keyboard covers of the window's edges, in dp: its height on
 *   the bottom edge while it is shown. [DisplayInsets.None] where it is hidden, or the host
 *   (a desktop window) has no on-screen keyboard or cannot tell. Separate from [safeArea], which
 *   stays put as the keyboard comes and goes.
 * @property isFocused Whether the host window or browser document currently holds user focus.
 * @property isBackgroundThrottled Whether the host is intentionally capping or throttling frames
 *   because the window is unfocused or hidden (e.g., Desktop `backgroundFrameRate` or a hidden
 *   browser tab). Performance guards and dynamic resolution pause automatically while true.
 */
data class AppFrame(
    val delta: Float,
    val viewportWidth: Float,
    val viewportHeight: Float,
    val input: InputSnapshot,
    val density: Float = 1f,
    val safeArea: DisplayInsets = DisplayInsets.None,
    val dpi: Float = 0f,
    val systemGestureInsets: DisplayInsets = DisplayInsets.None,
    val ime: DisplayInsets = DisplayInsets.None,
    val isFocused: Boolean = true,
    val isBackgroundThrottled: Boolean = false,
) {
    /** The constructor as released before [ime], kept for callers compiled against it. */
    @Deprecated("Use the constructor that takes ime.", level = DeprecationLevel.HIDDEN)
    constructor(
        delta: Float,
        viewportWidth: Float,
        viewportHeight: Float,
        input: InputSnapshot,
        density: Float = 1f,
        safeArea: DisplayInsets = DisplayInsets.None,
        dpi: Float = 0f,
        systemGestureInsets: DisplayInsets = DisplayInsets.None,
    ) : this(delta, viewportWidth, viewportHeight, input, density, safeArea, dpi, systemGestureInsets, DisplayInsets.None, true, false)

    /** The constructor as released before [isFocused] and [isBackgroundThrottled], kept for callers compiled against it. */
    @Deprecated("Use the constructor that takes isFocused and isBackgroundThrottled.", level = DeprecationLevel.HIDDEN)
    @Suppress("LongParameterList")
    constructor(
        delta: Float,
        viewportWidth: Float,
        viewportHeight: Float,
        input: InputSnapshot,
        density: Float = 1f,
        safeArea: DisplayInsets = DisplayInsets.None,
        dpi: Float = 0f,
        systemGestureInsets: DisplayInsets = DisplayInsets.None,
        ime: DisplayInsets = DisplayInsets.None,
    ) : this(delta, viewportWidth, viewportHeight, input, density, safeArea, dpi, systemGestureInsets, ime, true, false)

    /** `copy` as released before [ime]; the copy keeps this frame's [ime], [isFocused], and [isBackgroundThrottled]. */
    @Deprecated("Use the copy that takes ime.", level = DeprecationLevel.HIDDEN)
    fun copy(
        delta: Float = this.delta,
        viewportWidth: Float = this.viewportWidth,
        viewportHeight: Float = this.viewportHeight,
        input: InputSnapshot = this.input,
        density: Float = this.density,
        safeArea: DisplayInsets = this.safeArea,
        dpi: Float = this.dpi,
        systemGestureInsets: DisplayInsets = this.systemGestureInsets,
    ): AppFrame = copy(
        delta, viewportWidth, viewportHeight, input, density, safeArea, dpi, systemGestureInsets,
        ime, isFocused, isBackgroundThrottled,
    )

    /** `copy` as released before [isFocused] and [isBackgroundThrottled]. */
    @Deprecated("Use the copy that takes isFocused and isBackgroundThrottled.", level = DeprecationLevel.HIDDEN)
    @Suppress("LongParameterList")
    fun copy(
        delta: Float = this.delta,
        viewportWidth: Float = this.viewportWidth,
        viewportHeight: Float = this.viewportHeight,
        input: InputSnapshot = this.input,
        density: Float = this.density,
        safeArea: DisplayInsets = this.safeArea,
        dpi: Float = this.dpi,
        systemGestureInsets: DisplayInsets = this.systemGestureInsets,
        ime: DisplayInsets = this.ime,
    ): AppFrame = copy(
        delta, viewportWidth, viewportHeight, input, density, safeArea, dpi, systemGestureInsets,
        ime, isFocused, isBackgroundThrottled,
    )
}
