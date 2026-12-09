/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime.ui

import com.awakekt.awake.compose.di.LocalContainer
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.ProvidedLocals
import com.awakekt.awake.core.di.Container
import com.awakekt.awake.core.text.font.UiFont
import com.awakekt.awake.core.text.font.UiFonts
import com.awakekt.awake.ecs.World
import com.awakekt.awake.engine.compose.composeAppModule
import com.awakekt.awake.engine.platform.core.AppModule
import com.awakekt.awake.engine.platform.dsl.AppServiceLookup
import com.awakekt.awake.engine.platform.dsl.AppSpecBuilder
import com.awakekt.awake.engine.platform.dsl.requireService
import com.awakekt.awake.engine.platform.quality.RenderQualitySettings
import com.awakekt.awake.render.renderer.Renderer
import com.awakekt.awake.scene.runtime.EMPTY_FRAME_STATS
import com.awakekt.awake.scene.runtime.LocalFrameStats
import com.awakekt.awake.scene.runtime.LocalRenderQuality
import com.awakekt.awake.scene.runtime.LocalRenderer
import com.awakekt.awake.scene.runtime.LocalWorld
import com.awakekt.awake.scene.runtime.SceneAppLifecycleRuntime
import com.awakekt.awake.scene.runtime.SceneContent
import com.awakekt.awake.scene.runtime.SceneFrameStats
import com.awakekt.awake.scene.runtime.frameStats
import com.awakekt.awake.scene.runtime.session.SceneSession

/**
 * Adapts scene locals to the application-level Compose host.
 *
 * Install this module before the scene module so UI primitives are staged before the scene render
 * pass presents the frame.
 */
fun sceneComposeAppModule(
    content: SceneContent,
    font: UiFont = UiFonts.default(),
): AppModule = SceneComposeAppModule(content, font)

private class SceneComposeAppModule(
    private val content: SceneContent,
    private val font: UiFont,
) : AppModule {
    override fun install(into: AppSpecBuilder) {
        val existingScene = into.service(SceneAppLifecycleRuntime::class)
        check(existingScene == null || !existingScene.spec.hasUi) {
            "An application-level Compose module cannot be installed when a scene has declared legacy content { }."
        }
        val binder = SceneLocalsBinder(into.serviceLookup())
        into.ready { activeRenderer -> binder.onReady(activeRenderer) }
        into.dispose { binder.dispose() }
        into.install(
            composeAppModule(
                content = {
                    val locals = binder.syncLocals()
                    CompositionLocalProvider(locals, content)
                },
                font = font,
                presentWithoutScene = false,
            ),
        )
    }
}

internal class SceneLocalsBinder(
    private val services: AppServiceLookup,
) {
    private var session: SceneSession? = null
    private var renderer: Renderer? = null
    private var renderQuality: RenderQualitySettings? = null
    private var sceneLocals = ProvidedLocals()
    private var lastWorld: World? = null
    private var lastRenderer: Renderer? = null
    private var lastRenderQuality: RenderQualitySettings? = null
    private var hasSetRenderQuality = false
    private var lastContainer: Container? = null
    private var lastFrameStats: SceneFrameStats? = null
    private var cachedRuntime: SceneAppLifecycleRuntime? = null

    fun onReady(activeRenderer: Renderer) {
        session = services.requireService(SceneSession::class)
        renderer = activeRenderer
        renderQuality = services.service(RenderQualitySettings::class)
        cachedRuntime = services.service(SceneAppLifecycleRuntime::class)
    }

    fun dispose() {
        session = null
        renderer = null
        renderQuality = null
        sceneLocals = ProvidedLocals()
        lastWorld = null
        lastRenderer = null
        lastRenderQuality = null
        hasSetRenderQuality = false
        lastContainer = null
        lastFrameStats = null
        cachedRuntime = null
    }

    fun syncLocals(): ProvidedLocals {
        syncSessionLocals()
        val runtime = cachedRuntime ?: services.service(SceneAppLifecycleRuntime::class)?.also {
            cachedRuntime = it
        }
        val stats = runtime?.frameStats() ?: EMPTY_FRAME_STATS
        if (stats !== lastFrameStats) {
            lastFrameStats = stats
            sceneLocals.set(LocalFrameStats, stats)
        }
        return sceneLocals
    }

    private fun syncSessionLocals() {
        val activeSession = checkNotNull(session) { "SceneLocalsBinder synced before onReady or after dispose." }
        val activeRenderer = checkNotNull(renderer) { "SceneLocalsBinder synced before onReady or after dispose." }
        val world = activeSession.world
        if (world !== lastWorld) {
            lastWorld = world
            sceneLocals.set(LocalWorld, world)
        }
        if (activeRenderer !== lastRenderer) {
            lastRenderer = activeRenderer
            sceneLocals.set(LocalRenderer, activeRenderer)
        }
        if (!hasSetRenderQuality || renderQuality !== lastRenderQuality) {
            hasSetRenderQuality = true
            lastRenderQuality = renderQuality
            sceneLocals.set(LocalRenderQuality, renderQuality)
        }
        val container = activeSession.container
        if (container !== lastContainer) {
            lastContainer = container
            sceneLocals.set(LocalContainer, container)
        }
    }
}
