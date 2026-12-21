/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.engine.platform

import com.awakekt.awake.core.input.Input
import com.awakekt.awake.engine.platform.config.WindowConfig
import com.awakekt.awake.engine.platform.dsl.AppServiceLookup
import com.awakekt.awake.engine.platform.lifecycle.DisplayInsets
import kotlin.reflect.KClass

/**
 * The window/surface shell a backend drives, plus the subsystems a game reaches through it.
 *
 * Subsystem properties get added here as they land -- the same role libGDX's `Application`
 * accessors play, minus its `Gdx.*` statics: each one is injected, never global. Planned shape:
 * - `val audio: Audio` once the audio milestone starts
 * - `val files: Files` if `core.utils.Resource` outgrows being a plain object
 *
 * No `graphics` accessor is planned. Awake pushes what libGDX's `Graphics` lets you pull:
 * delta and viewport size are parameters of `AppLifecycle.update`, the GPU context is the
 * `Renderer` handed to `AppLifecycle.ready`, and fps/frame-time live on `FrameStats`. Nothing
 * is left for such a property to hold.
 */
@Suppress("TooManyFunctions") // One call per thing a host drives or reports; each host makes only those it can.
interface WindowLifecycle {
    /** Input event accumulator driving this window session. */
    val input: Input

    /** Configuration describing window dimensions and presentation options, or `null`. */
    val windowConfig: WindowConfig? get() = null

    /**
     * The app's services, for a window host that runs work of its own for this window, such as a
     * browser canvas starting its backend in a child of the app's
     * [com.awakekt.awake.engine.platform.error.AppCoroutineScope] (see
     * [com.awakekt.awake.engine.platform.error.appChildScope]). A [GraphicsEngine] answers with its
     * app's; a lifecycle that belongs to no app, such as a test's, has none.
     */
    val services: AppServiceLookup get() = NoAppServices

    /**
     * Initializes the platform window and rendering surface.
     *
     * @param surface Platform-specific window or surface handle, or `null` for offscreen or default creation.
     */
    fun create(surface: Any? = null)

    /**
     * Advances the window simulation and renders one frame.
     *
     * @param delta Elapsed time in seconds since the previous frame.
     */
    fun update(delta: Float)

    /** Pauses window rendering and notifies underlying subsystems. */
    fun pause()

    /** Resumes window rendering and notifies underlying subsystems. */
    fun resume()

    /**
     * Resizes the window viewport and adjusts swapchain bounds.
     *
     * @param x Window horizontal position in pixels.
     * @param y Window vertical position in pixels.
     * @param width New window width in pixels.
     * @param height New window height in pixels.
     */
    fun resize(x: Int, y: Int, width: Int, height: Int)

    /** Destroys the window and releases platform handles. */
    fun dispose()

    /** The window lost its surface (Android: the app went to the background). The renderer and
     * the app stay alive; nothing is drawn until [restoreSurface]. */
    fun releaseSurface() = Unit

    /** A new [surface] replaces the one given up in [releaseSurface]. */
    fun restoreSurface(surface: Any) = Unit

    /**
     * Sets the display's physical pixels per dp, from a platform whose surface can't report it (Android).
     *
     * @param density Physical pixels per dp display density.
     */
    fun setDensity(density: Float) = Unit

    /**
     * Sets what covers the window's edges, in dp, as the platform reports it: a notch or cutout,
     * rounded corners, system bars drawn over the game. Each frame after carries it as
     * [com.awakekt.awake.engine.platform.lifecycle.AppFrame.safeArea].
     *
     * @param insets The covered edges, in dp from each.
     */
    fun setSafeArea(insets: DisplayInsets) = Unit

    /**
     * Sets what the on-screen keyboard covers, in dp: its height on the bottom edge while shown,
     * [DisplayInsets.None] when hidden. Each frame after carries it as
     * [com.awakekt.awake.engine.platform.lifecycle.AppFrame.ime]. A host without one never calls it.
     *
     * @param insets The covered edges, in dp from each.
     */
    fun setImeInsets(insets: DisplayInsets) = Unit

    /** Reports the system-gesture edges separately from the visual safe area, in dp. */
    fun setSystemGestureInsets(insets: DisplayInsets) = Unit

    /**
     * Sets the screen's real dots per inch, physical pixels to a physical inch, from a platform that
     * can tell. Each frame after carries it as
     * [com.awakekt.awake.engine.platform.lifecycle.AppFrame.dpi]; 0 or less leaves it unknown.
     *
     * @param dpi The screen's physical pixels per inch.
     */
    fun setDpi(dpi: Float) = Unit

    /**
     * Reports whether the host window or browser document currently holds input focus. Each frame
     * after carries it as [com.awakekt.awake.engine.platform.lifecycle.AppFrame.isFocused].
     */
    fun setWindowFocused(focused: Boolean) = Unit

    /**
     * Reports whether the host is intentionally throttling frames in the background (such as an
     * unfocused desktop window under `backgroundFrameRate` or a hidden browser tab). Each frame
     * after carries it as [com.awakekt.awake.engine.platform.lifecycle.AppFrame.isBackgroundThrottled],
     * and [GraphicsEngine] pauses dynamic resolution automatically while true.
     */
    fun setBackgroundThrottled(throttled: Boolean) = Unit
}

/** The services of a lifecycle that belongs to no app: none. */
private object NoAppServices : AppServiceLookup {
    override fun <T : Any> service(type: KClass<T>): T? = null
}
