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
import com.awakekt.awake.core.logging.Log
import com.awakekt.awake.core.logging.LogLevel
import com.awakekt.awake.core.logging.Logger
import com.awakekt.awake.core.logging.PrintLogSink
import com.awakekt.awake.engine.platform.error.AppErrorSource
import com.awakekt.awake.engine.platform.error.reportError
import com.awakekt.awake.engine.platform.lifecycle.AwakeAppLifecycle
import com.awakekt.awake.engine.window.findCanvas
import com.awakekt.awake.engine.window.runBrowserCanvas
import com.awakekt.awake.webgpu.device.createCanvasGpuContext
import io.ygdrasil.webgpu.CompositeAlphaMode
import io.ygdrasil.webgpu.GPUTextureUsage
import io.ygdrasil.webgpu.GPUUncapturedErrorCallback
import io.ygdrasil.webgpu.SurfaceConfiguration
import io.ygdrasil.webgpu.WGPUContext
import web.html.HTMLCanvasElement

/**
 * Starts [game] on the `<canvas>` with [canvasId], drawn by a [WebGpuEngine] built from [plan].
 *
 * This is the browser counterpart to `runVulkanDesktopGame(game, plan)`: the app provides its
 * [AwakeAppLifecycle] and shared [RenderPlan], and the host constructs [WebGpuEngine] after the
 * WebGPU capability check.
 *
 * @param game The application lifecycle to run.
 * @param plan The shared render plan to narrow for WebGPU and build pipelines from.
 * @param canvasId The id of the canvas element to render into.
 * @param cursor The pointer shape the UI asks for this frame, or `null` to leave the canvas's cursor
 * alone.
 */
fun launchWebGpuGame(
    game: AwakeAppLifecycle,
    plan: RenderPlan,
    canvasId: String = "awake-canvas",
    cursor: (() -> PointerCursor)? = null,
) {
    launchWebGpuGame(canvasId = canvasId, cursor = cursor) {
        WebGpuEngine(appLifecycle = game, requestedPlan = plan)
    }
}

/**
 * Starts [game] on [canvas], an already-located canvas element, drawn by a [WebGpuEngine] built
 * from [plan].
 *
 * @param game The application lifecycle to run.
 * @param plan The shared render plan to narrow for WebGPU and build pipelines from.
 * @param canvas The canvas element to render into and to size the surface from.
 * @param cursor The pointer shape the UI asks for this frame, or `null` to leave the canvas's cursor
 * alone.
 */
fun launchWebGpuGame(
    game: AwakeAppLifecycle,
    plan: RenderPlan,
    canvas: HTMLCanvasElement,
    cursor: (() -> PointerCursor)? = null,
) {
    launchWebGpuGame(canvas = canvas, cursor = cursor) {
        WebGpuEngine(appLifecycle = game, requestedPlan = plan)
    }
}

/**
 * Reusable WebGPU canvas host for authored games.
 *
 * @param canvasId The id of the canvas element to render into.
 * @param cursor The pointer shape the UI asks for this frame, or `null` to leave the canvas's cursor
 * alone. Pass the app runtime's, as the desktop hosts do: `cursor = { runtime.cursor }`. It is set
 * as the canvas's CSS `cursor` when it changes.
 * @param applicationFactory Builds the engine; see the canvas overload.
 */
fun launchWebGpuGame(
    canvasId: String = "awake-canvas",
    cursor: (() -> PointerCursor)? = null,
    applicationFactory: () -> WebGpuEngine,
) {
    launchWebGpuGame(findCanvas(canvasId).unsafeCast<HTMLCanvasElement>(), cursor, applicationFactory)
}

/**
 * Starts a WebGPU game on [canvas], an already-located canvas element.
 *
 * Fails fast, before any engine setup, when the browser exposes no WebGPU. Installs a warning-level
 * log sink if none is present so startup failures are not silent. After an asynchronous device
 * failure the host stops drawing instead of repeating the error every frame. When the device is
 * lost, the host stops drawing and reports it once through [WebGpuEngine.onDeviceLost] and the
 * app's `AppErrorHandler`; the device is not recreated, so the page reloads to draw again.
 *
 * @param canvas The canvas element to render into and to size the surface from.
 * @param cursor The pointer shape the UI asks for this frame, or `null` to leave the canvas's cursor
 * alone; see the canvas-id overload.
 * @param applicationFactory Builds the engine, called once after the capability check and before
 * the device is created.
 * @throws IllegalStateException If the browser or device does not expose WebGPU.
 */
fun launchWebGpuGame(
    canvas: HTMLCanvasElement,
    cursor: (() -> PointerCursor)? = null,
    applicationFactory: () -> WebGpuEngine,
) {
    launchWebGpuGame(canvas, cursor, maxPixelRatio = { null }, applicationFactory)
}

/**
 * Starts a WebGPU game on [canvas], as the overload without [maxPixelRatio] does, with the canvas
 * drawn at no more than [maxPixelRatio] buffer pixels per CSS pixel.
 *
 * This first cut scales the whole swapchain, UI included: the UI's density is the capped ratio, so
 * layout keeps its size on the page, but text and HUD edges are drawn at the capped ratio too.
 * [maxPixelRatio] is read on every resize and before every frame; a new value reconfigures the
 * surface on the next frame, and `null` is no cap, identical to the overload without it.
 * `Renderer.surfaceWidth`/`surfaceHeight` and pointers report the capped buffer.
 *
 * @param canvas The canvas element to render into and to size the surface from.
 * @param cursor The pointer shape the UI asks for this frame, or `null` to leave the canvas's cursor
 * alone.
 * @param maxPixelRatio The most buffer pixels per CSS pixel, or `null` for the device pixel ratio.
 * @param applicationFactory Builds the engine, called once after the capability check and before
 * the device is created.
 * @throws IllegalStateException If the browser or device does not expose WebGPU.
 */
fun launchWebGpuGame(
    canvas: HTMLCanvasElement,
    cursor: (() -> PointerCursor)? = null,
    maxPixelRatio: () -> Float?,
    applicationFactory: () -> WebGpuEngine,
) {
    startWebGpuGame(canvas, cursor, maxPixelRatio, renderScale = null, applicationFactory)
}

/**
 * The one body behind every `launchWebGpuGame` overload. [renderScale], when given, is read before
 * every frame and applied to the renderer; see the overloads that take it.
 */
internal fun startWebGpuGame(
    canvas: HTMLCanvasElement,
    cursor: (() -> PointerCursor)?,
    maxPixelRatio: () -> Float?,
    renderScale: (() -> Float)?,
    applicationFactory: () -> WebGpuEngine,
) {
    startWebGpuGame(canvas, cursor, maxPixelRatio, renderScale, cursorImage = null, applicationFactory)
}

/** [startWebGpuGame] with [cursorImage], the custom cursor image the canvas shows over [cursor]'s shape. */
@Suppress("LongParameterList")
internal fun startWebGpuGame(
    canvas: HTMLCanvasElement,
    cursor: (() -> PointerCursor)?,
    maxPixelRatio: () -> Float?,
    renderScale: (() -> Float)?,
    cursorImage: (() -> CursorImage?)?,
    applicationFactory: () -> WebGpuEngine,
) {
    startWebGpuGame(canvas, cursor, maxPixelRatio, renderScale, cursorImage, onError = null, applicationFactory)
}

/**
 * [startWebGpuGame] with an optional [onError] callback notified whenever asynchronous WebGPU
 * startup, frame execution, or uncaptured GPU device validation fails.
 */
@Suppress("LongParameterList")
internal fun startWebGpuGame(
    canvas: HTMLCanvasElement,
    cursor: (() -> PointerCursor)?,
    maxPixelRatio: () -> Float?,
    renderScale: (() -> Float)?,
    cursorImage: (() -> CursorImage?)?,
    onError: ((Throwable) -> Unit)?,
    applicationFactory: () -> WebGpuEngine,
) {
    check(browserExposesWebGpu()) {
        "WebGPU is unavailable in this browser or device. " +
            "Use a current Chrome/Edge build with WebGPU enabled and a compatible adapter."
    }

    // GraphicsEngine reports startup failures through Log; with no sink they vanish and the
    // canvas stays black with an empty console. Installed before the factory runs, so the
    // engine's own construction is covered too.
    if (!Log.hasSinks) Log.install(PrintLogSink(minimumLevel = LogLevel.Warn))
    val application = applicationFactory()
    if (renderScale != null) application.renderScaleOverride = renderScale
    var wgpuContext: WGPUContext? = null
    var runtimeFailure: String? = null

    runBrowserCanvas(
        canvas = canvas.unsafeCast<org.w3c.dom.HTMLCanvasElement>(),
        lifecycle = application,
        onResize = { _, _ ->
            if (runtimeFailure == null && !application.isDeviceLost) {
                wgpuContext?.let(::configureSurface)
            }
        },
        // A device that failed asynchronously stays failed, and a lost one is not recreated:
        // stop drawing instead of repeating the failure every frame.
        isStopped = { runtimeFailure != null || application.isDeviceLost },
        cursor = cursor,
        cursorImage = cursorImage,
        maxPixelRatio = maxPixelRatio,
        onError = onError,
        initBackend = { _, width, height ->
            val resolvedContext = createCanvasGpuContext(
                canvas,
                width,
                height,
                onError = GPUUncapturedErrorCallback { error ->
                    if (runtimeFailure == null) {
                        val message = "WebGPU uncaptured error: ${error.message}"
                        runtimeFailure = message
                        reportWebGpuRuntimeFailure(message)
                        val failure = IllegalStateException(message)
                        webGpuHostLog.error(failure) { message }
                        application.services.reportError(
                            AppErrorSource.GraphicsDevice,
                            failure,
                            subject = "webgpu-uncaptured-error",
                        )
                        onError?.let { handler -> runCatching { handler(failure) } }
                    }
                },
                onDeviceLost = { reason, message ->
                    val loss = WebGpuDeviceLost(WebGpuDeviceLostReason.of(reason), message)
                    if (application.deviceLost(loss)) {
                        reportWebGpuRuntimeFailure("WebGPU device lost ($reason): $message")
                        val failure = WebGpuDeviceLostException(loss)
                        onError?.let { handler -> runCatching { handler(failure) } }
                    }
                },
            )
            wgpuContext = resolvedContext
            if (!application.isDeviceLost) {
                configureSurface(resolvedContext)
                application.create(resolvedContext)
            }
        },
    )
}

private val webGpuHostLog = Logger("webgpu-host")

/** Capability check kept at the browser boundary so unsupported hosts fail before engine setup. */
@JsFun("() => typeof navigator !== 'undefined' && navigator.gpu != null")
private external fun browserExposesWebGpu(): Boolean

/** Reports an asynchronous device validation failure before the next animation frame. */
@JsFun("(message) => console.error(message)")
private external fun reportWebGpuRuntimeFailure(message: String)

/**
 * Configures the canvas surface using the browser's own preferred format
 * ([WGPUContext.renderingContext]'s `textureFormat`, resolved once from
 * `navigator.gpu.getPreferredCanvasFormat()`) rather than a
 * hardcoded guess -- configuring with any other format forces WebGPU to insert an extra copy
 * on every present (Chrome's console warns about exactly this). Every render pipeline in this
 * module reads the same resolved format back via `SwapchainManager.imageFormatWebGpu`, so
 * this stays the single source of truth for what the swapchain (and anything built to match
 * it, like [com.awakekt.awake.webgpu.texture.OffscreenRenderTarget]) is configured with.
 */
private fun configureSurface(wgpuContext: WGPUContext) {
    wgpuContext.surface.configure(
        SurfaceConfiguration(
            device = wgpuContext.device,
            format = wgpuContext.renderingContext.textureFormat,
            usage = GPUTextureUsage.RenderAttachment or GPUTextureUsage.CopySrc,
            alphaMode = CompositeAlphaMode.Opaque,
        ),
    )
}
