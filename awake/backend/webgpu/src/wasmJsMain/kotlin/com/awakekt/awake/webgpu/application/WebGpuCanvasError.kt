/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.awakekt.awake.webgpu.application

import com.awakekt.awake.asset.shaders.RenderPlan
import com.awakekt.awake.core.input.CursorImage
import com.awakekt.awake.core.input.PointerCursor
import com.awakekt.awake.engine.platform.lifecycle.AwakeAppLifecycle
import com.awakekt.awake.engine.window.findCanvas
import web.html.HTMLCanvasElement

/*
 * The launchWebGpuGame overloads that accept an explicit [onError] callback for asynchronous
 * browser startup, Frame-1 / per-frame exceptions, and WebGPU uncaptured device errors. Overloads,
 * not new defaulted parameters on existing functions, so published signatures remain binary-compatible.
 */

/**
 * Starts [game] on the `<canvas>` with [canvasId], drawn by a [WebGpuEngine] built from [plan],
 * forwarding asynchronous startup, frame, and uncaptured WebGPU errors to [onError].
 */
@Suppress("LongParameterList")
fun launchWebGpuGame(
    game: AwakeAppLifecycle,
    plan: RenderPlan,
    canvasId: String = "awake-canvas",
    cursor: (() -> PointerCursor)? = null,
    cursorImage: (() -> CursorImage?)? = null,
    maxPixelRatio: () -> Float? = { null },
    renderScale: (() -> Float)? = null,
    onError: (Throwable) -> Unit,
) {
    launchWebGpuGame(
        game = game,
        plan = plan,
        canvas = findCanvas(canvasId).unsafeCast<HTMLCanvasElement>(),
        cursor = cursor,
        cursorImage = cursorImage,
        maxPixelRatio = maxPixelRatio,
        renderScale = renderScale,
        onError = onError,
    )
}

/**
 * Starts [game] on [canvas], drawn by a [WebGpuEngine] built from [plan], forwarding asynchronous
 * startup, frame, and uncaptured WebGPU errors to [onError].
 */
@Suppress("LongParameterList")
fun launchWebGpuGame(
    game: AwakeAppLifecycle,
    plan: RenderPlan,
    canvas: HTMLCanvasElement,
    cursor: (() -> PointerCursor)? = null,
    cursorImage: (() -> CursorImage?)? = null,
    maxPixelRatio: () -> Float? = { null },
    renderScale: (() -> Float)? = null,
    onError: (Throwable) -> Unit,
) {
    startWebGpuGame(canvas, cursor, maxPixelRatio, renderScale, cursorImage, onError) {
        WebGpuEngine(appLifecycle = game, requestedPlan = plan)
    }
}

/**
 * Starts the engine [applicationFactory] builds on the `<canvas>` with [canvasId], forwarding
 * asynchronous startup, frame, and uncaptured WebGPU errors to [onError].
 */
@Suppress("LongParameterList")
fun launchWebGpuGame(
    canvasId: String = "awake-canvas",
    cursor: (() -> PointerCursor)? = null,
    cursorImage: (() -> CursorImage?)? = null,
    maxPixelRatio: () -> Float? = { null },
    renderScale: (() -> Float)? = null,
    onError: (Throwable) -> Unit,
    applicationFactory: () -> WebGpuEngine,
) {
    launchWebGpuGame(
        canvas = findCanvas(canvasId).unsafeCast<HTMLCanvasElement>(),
        cursor = cursor,
        cursorImage = cursorImage,
        maxPixelRatio = maxPixelRatio,
        renderScale = renderScale,
        onError = onError,
        applicationFactory = applicationFactory,
    )
}

/**
 * Starts the engine [applicationFactory] builds on [canvas], forwarding asynchronous startup,
 * frame, and uncaptured WebGPU errors to [onError].
 *
 * @throws IllegalStateException If the browser or device does not expose WebGPU.
 */
@Suppress("LongParameterList")
fun launchWebGpuGame(
    canvas: HTMLCanvasElement,
    cursor: (() -> PointerCursor)? = null,
    cursorImage: (() -> CursorImage?)? = null,
    maxPixelRatio: () -> Float? = { null },
    renderScale: (() -> Float)? = null,
    onError: (Throwable) -> Unit,
    applicationFactory: () -> WebGpuEngine,
) {
    startWebGpuGame(canvas, cursor, maxPixelRatio, renderScale, cursorImage, onError, applicationFactory)
}
