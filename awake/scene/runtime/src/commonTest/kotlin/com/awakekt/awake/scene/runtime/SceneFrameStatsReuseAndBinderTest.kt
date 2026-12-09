/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.compose.di.LocalContainer
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.ProvidedLocals
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.ui.layout.MeasurePolicy
import com.awakekt.awake.compose.ui.layout.composeInto
import com.awakekt.awake.compose.ui.node.LayoutNode
import com.awakekt.awake.core.di.Container
import com.awakekt.awake.ecs.World
import com.awakekt.awake.engine.platform.dsl.AppSpecBuilder
import com.awakekt.awake.engine.platform.quality.RenderQualitySettings
import com.awakekt.awake.render.renderer.RenderPassCounts
import com.awakekt.awake.render.renderer.RenderPassStats
import com.awakekt.awake.render.renderer.Renderer
import com.awakekt.awake.render.testing.NoopRenderer
import com.awakekt.awake.scene.runtime.session.SceneSession
import com.awakekt.awake.scene.runtime.ui.SceneLocalsBinder
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * Verifies steady-state [SceneFrameStats] reuse inside [SceneAppLifecycleRuntime.frameStats] and
 * [SceneLocalsBinder]'s [ProvidedLocals] reuse and disposal cleanup.
 */
class SceneFrameStatsReuseAndBinderTest {
    private val renderer = object : NoopRenderer() {
        var passes: RenderPassStats? = SAMPLE_PASSES
        var renderPasses: Int = 4
        override val framePassStats: RenderPassStats? get() = passes
        override val frameRenderPasses: Int get() = renderPasses
    }

    private fun createRuntime(): SceneAppLifecycleRuntime = SceneAppLifecycleRuntime(
        SceneAppSpec(
            sceneName = "test-scene",
            systems = emptyList(),
            scenePopulationBlock = {},
            renderableFactory = { error("unused") },
            assetLibraryFactory = null,
            updateBlock = { _, _ -> },
            ui = null,
            onReadyBlock = {},
            onDisposeBlock = {},
            serviceRegistrations = emptyList(),
            infrastructureSystemsFactory = { emptyList() },
        ),
    ).also { it.initialize(AppSpecBuilder().serviceLookup()) }

    @Test
    fun frameStatsReusesSteadySnapshotInvalidatesOnChangeAndClearsOnDispose() = runTest {
        val runtime = createRuntime()
        runtime.ready(renderer)

        val first = runtime.frameStats()
        val second = runtime.frameStats()
        assertSame(first, second, "unchanged stats must return the exact same SceneFrameStats instance")
        assertSame(EMPTY_PHASE_STATS, first.phases, "disabled perfStats must share EMPTY_PHASE_STATS")

        renderer.renderPasses = 11
        val updatedPasses = runtime.frameStats()
        assertNotSame(first, updatedPasses, "changed renderer pass count must produce a fresh snapshot")
        assertEquals(11, updatedPasses.renderPasses)
        assertSame(updatedPasses, runtime.frameStats())

        renderer.passes = SAMPLE_PASSES.copy(ui = RenderPassCounts(drawCalls = 9, instances = 9, triangles = 120))
        val updatedStats = runtime.frameStats()
        assertNotSame(updatedPasses, updatedStats, "changed RenderPassStats must produce a fresh snapshot")
        assertSame(updatedStats, runtime.frameStats())

        runtime.perfStatsEnabled = true
        val perfFirst = runtime.frameStats()
        val perfSecond = runtime.frameStats()
        assertSame(perfFirst, perfSecond, "steady stats with perfStatsEnabled must also reuse the cached snapshot")

        runtime.dispose()
        assertNull(runtime.cachedFrameStats, "dispose must drop the cached SceneFrameStats reference")
    }

    @Test
    fun sceneLocalsBinderReusesProvidedLocalsAndReleasesReferencesOnDispose() = runTest {
        val runtime = createRuntime()
        runtime.ready(renderer)
        val quality = RenderQualitySettings()
        val services = AppSpecBuilder().apply {
            service(SceneSession::class, runtime.session)
            service(SceneAppLifecycleRuntime::class, runtime)
            service(RenderQualitySettings::class, quality)
        }.serviceLookup()
        val binder = SceneLocalsBinder(services)

        binder.onReady(renderer)
        val firstLocals = binder.syncLocals()
        val secondLocals = binder.syncLocals()
        assertSame(firstLocals, secondLocals, "steady syncLocals must reuse one ProvidedLocals instance")

        var seenWorld: World? = null
        var seenRenderer: Renderer? = null
        var seenQuality: RenderQualitySettings? = null
        var seenContainer: Container? = null
        var seenStats: SceneFrameStats? = null
        composeWith(firstLocals) {
            seenWorld = LocalWorld.current
            seenRenderer = LocalRenderer.current
            seenQuality = LocalRenderQuality.current
            seenContainer = LocalContainer.current
            seenStats = LocalFrameStats.current
        }
        assertSame(runtime.session.world, seenWorld)
        assertSame(renderer, seenRenderer)
        assertSame(quality, seenQuality)
        assertSame(runtime.session.container, seenContainer)
        assertSame(runtime.frameStats(), seenStats)

        renderer.renderPasses = 7
        val updatedLocals = binder.syncLocals()
        assertSame(firstLocals, updatedLocals, "updating LocalFrameStats must mutate ProvidedLocals in place")
        composeWith(updatedLocals) { seenStats = LocalFrameStats.current }
        assertEquals(7, seenStats?.renderPasses)

        binder.dispose()
        assertFailsWith<IllegalStateException> { binder.syncLocals() }

        binder.onReady(renderer)
        val reboundLocals = binder.syncLocals()
        assertNotSame(firstLocals, reboundLocals, "dispose must replace ProvidedLocals with a fresh instance")
        composeWith(reboundLocals) { seenStats = LocalFrameStats.current }
        assertEquals(7, seenStats?.renderPasses)
        runtime.dispose()
    }

    @Test
    fun sceneLocalsBinderProvidesSharedEmptyFrameStatsWhenNoRuntimeServiceIsRegistered() {
        val runtime = createRuntime()
        val services = AppSpecBuilder().apply {
            service(SceneSession::class, runtime.session)
        }.serviceLookup()
        val binder = SceneLocalsBinder(services)

        binder.onReady(renderer)
        val locals = binder.syncLocals()

        var seenStats: SceneFrameStats? = null
        var seenQuality: RenderQualitySettings? = RenderQualitySettings()
        composeWith(locals) {
            seenStats = LocalFrameStats.current
            seenQuality = LocalRenderQuality.current
        }
        assertSame(EMPTY_FRAME_STATS, seenStats)
        assertNull(seenQuality)
        binder.dispose()
        runtime.dispose()
    }

    private fun composeWith(
        locals: ProvidedLocals,
        content: context(Composer) () -> Unit,
    ) {
        val root = LayoutNode(EMPTY_ROOT)
        composeInto(root) {
            CompositionLocalProvider(locals, content)
        }
        root.children.clear()
    }

    private companion object {
        val EMPTY_ROOT = MeasurePolicy { _, constraints ->
            layout(constraints.minWidth, constraints.minHeight) {}
        }

        val SAMPLE_PASSES = RenderPassStats(
            sceneOpaque = RenderPassCounts(drawCalls = 12, instances = 20, triangles = 4_000),
            sceneTransparent = RenderPassCounts(drawCalls = 2, instances = 2, triangles = 200),
            shadowPasses = emptyList(),
            ui = RenderPassCounts(drawCalls = 4, instances = 4, triangles = 64),
            other = RenderPassCounts(drawCalls = 0, instances = 0, triangles = 0),
        )
    }
}
