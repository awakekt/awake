/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.compose.di.ProvideContainer
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.foundation.text.Text
import com.awakekt.awake.compose.runtime.mutableStateOf
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.core.input.Input
import com.awakekt.awake.core.text.font.UiFont
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.World
import com.awakekt.awake.engine.platform.dsl.AppServiceLookup
import com.awakekt.awake.engine.platform.lifecycle.AppFrame
import com.awakekt.awake.render.command.GpuDrawPreparationSource
import com.awakekt.awake.render.command.GpuDrawPreparer
import com.awakekt.awake.render.command.GpuPassInput
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.renderer.Renderer
import com.awakekt.awake.render.testing.NoopRenderer
import com.awakekt.awake.render.texture.PbrTextureSet
import com.awakekt.awake.render.texture.RenderTarget
import com.awakekt.awake.render.texture.TextureAsset
import com.awakekt.awake.scene.canvas.CanvasViews
import com.awakekt.awake.scene.document.SceneNode
import com.awakekt.awake.scene.document.SceneVec3
import com.awakekt.awake.scene.rendering.camera.SceneCamera
import com.awakekt.awake.scene.rendering.sky.Skybox
import com.awakekt.awake.ui.canvas.CanvasViewRefresh
import kotlinx.coroutines.test.runTest
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies [SceneViewport] and [rememberEmbeddedScene]: exact draw-time pixel sizing, target
 * caching, opaque vs transparent coverage, [CanvasViewRefresh.Always] / [CanvasViewRefresh.OnRequest]
 * semantics, compatibility with `ComposeHost` frame skipping, and [rememberEmbeddedScene] disposal.
 */
class SceneViewportTest {
    private class RecordingRenderer :
        NoopRenderer(),
        GpuDrawPreparationSource {
        val calls = ArrayList<String>()
        val viewInputs = ArrayList<GpuPassInput>()
        val live = HashSet<RenderTarget>()
        private val targetOf = HashMap<Material, RenderTarget>()

        override val gpuDrawPreparer = GpuDrawPreparer { _, _, _ -> null }

        override fun createRenderTarget(width: Int, height: Int): RenderTarget = object : RenderTarget {
            override val width = width
            override val height = height
            override fun destroy() {
                live -= this
            }
        }.also { live += it }

        override fun createMaterial(
            texture: TextureAsset?,
            renderTarget: RenderTarget?,
            uniformFloatCount: Int,
            pbrTextures: PbrTextureSet?,
        ): Material = super.createMaterial(texture, renderTarget, uniformFloatCount, pbrTextures)
            .also { if (renderTarget != null) targetOf[it] = renderTarget }

        override fun draw(input: GpuPassInput) {
            calls += "frame"
        }

        override fun submitToTexture(target: RenderTarget, input: GpuPassInput) {
            check(target in live) { "rendered into a freed target" }
            calls += "view ${target.width}x${target.height}"
            viewInputs += input
        }

        override fun drawUi(primitives: List<UiDrawPrimitive>, font: UiFont?) {
            val sampled = primitives.filterIsInstance<UiDrawPrimitive.Texture>().map { targetOf.getValue(it.material as Material) }
            check(sampled.all { it in live }) { "sampled a freed target" }
            calls += "ui ${sampled.map { "${it.width}x${it.height}" }}"
        }
    }

    private class ViewportHarness(
        val renderer: RecordingRenderer = RecordingRenderer(),
        val input: Input = Input(),
    ) {
        val widthDp = mutableStateOf(100f)
        val transparent = mutableStateOf(false)
        val refresh = mutableStateOf(CanvasViewRefresh.Always)
        val shown = mutableStateOf(true)
        lateinit var embedded: EmbeddedScene
        val runtime = SceneAppLifecycleRuntime(
            SceneAppSpec(
                sceneName = "viewport-test",
                systems = emptyList(),
                scenePopulationBlock = {},
                renderableFactory = { error("unused") },
                assetLibraryFactory = null,
                updateBlock = { _, _ -> },
                ui = {
                    if (shown.value) {
                        SceneViewport(
                            scene = embedded,
                            transparent = transparent.value,
                            refresh = refresh.value,
                            modifier = Modifier.size(widthDp.value.dp, 50.dp),
                        )
                    }
                },
                onReadyBlock = {
                    embedded = createEmbeddedScene {
                        camera(SceneCamera(eye = SceneVec3(0f, 1f, 3f), center = SceneVec3(0f, 1f, 0f)))
                    }
                    embedded.world.add(embedded.world.create(), Skybox())
                },
                onDisposeBlock = { embedded.close() },
                serviceRegistrations = emptyList(),
            ),
        ).apply { initialize(inputServices(input)) }

        suspend fun start() = runtime.ready(renderer)

        fun stepFrame(): List<String> {
            renderer.calls.clear()
            runtime.update(AppFrame(1f / 60f, 400f, 300f, input.snapshot(), density = 2f))
            return renderer.calls.toList()
        }

        fun dispose() = runtime.dispose()
    }

    @Test
    fun sceneViewportRendersAtExactPixelSizeHandlesResizeTransparencyAndHiding() = runTest {
        val harness = ViewportHarness()
        harness.start()

        assertEquals(listOf("frame", "view 200x100", "ui [200x100]"), harness.stepFrame())
        val firstTarget = harness.renderer.live.single()
        assertTrue(harness.renderer.viewInputs.last().environment.showSky)
        assertTrue(harness.runtime.uiPrimitives.filterIsInstance<UiDrawPrimitive.Quad>().any { it.color == Color.Black })

        assertEquals(listOf("frame", "view 200x100", "ui [200x100]"), harness.stepFrame())
        assertSame(firstTarget, harness.renderer.live.single())

        harness.transparent.value = true
        assertEquals(listOf("frame", "view 200x100", "ui [200x100]"), harness.stepFrame())
        assertSame(firstTarget, harness.renderer.live.single())
        assertEquals(Color.Transparent, harness.renderer.viewInputs.last().environment.clearColor)
        assertFalse(harness.renderer.viewInputs.last().environment.showSky)
        assertTrue(harness.runtime.uiPrimitives.filterIsInstance<UiDrawPrimitive.Quad>().isEmpty())

        harness.widthDp.value = 60f
        assertEquals(listOf("frame", "view 120x100", "ui [120x100]"), harness.stepFrame())
        assertEquals(listOf(120 to 100), harness.renderer.live.map { it.width to it.height })

        harness.shown.value = false
        assertEquals(listOf("frame", "ui []"), harness.stepFrame())
        assertTrue(harness.renderer.live.isEmpty())
        harness.dispose()
    }

    @Test
    fun sceneViewportPreservesOnRequestRefreshAndEmbeddedInvalidation() = runTest {
        val harness = ViewportHarness()
        harness.refresh.value = CanvasViewRefresh.OnRequest
        harness.start()

        assertEquals(listOf("frame", "view 200x100", "ui [200x100]"), harness.stepFrame())
        assertEquals(listOf("frame", "ui [200x100]"), harness.stepFrame())

        harness.embedded.invalidateViews()
        assertEquals(listOf("frame", "view 200x100", "ui [200x100]"), harness.stepFrame())
        assertEquals(listOf("frame", "ui [200x100]"), harness.stepFrame())

        harness.embedded.advance(1f / 60f)
        assertEquals(listOf("frame", "view 200x100", "ui [200x100]"), harness.stepFrame())
        assertEquals(listOf("frame", "ui [200x100]"), harness.stepFrame())

        harness.dispose()
    }

    @Test
    fun sceneViewportPreservesSkipUnchangedCompositionAndMeasureWhileKeepingTargetsAlive() {
        val host = ComposeHost(density = 2f).apply {
            skipUnchangedComposition = true
            skipUnchangedMeasure = true
            retainUnchangedDraw = true
        }
        val requestedSizes = mutableListOf<Pair<Int, Int>>()
        val fakeMaterial = object : Material {
            override fun updateUniformBuffer(uniformFloats: FloatArray) = Unit
            override fun destroy() = Unit
        }
        val views = CanvasViews { _, _, width, height ->
            requestedSizes += width to height
            fakeMaterial
        }
        val camera = Entity.of(7, 1)
        var compositions = 0

        fun runFrame() = host.frame(FrameInput(viewportWidth = 400, viewportHeight = 300, deltaSeconds = 1f / 60f)) {
            compositions += 1
            Row {
                SceneViewport(views = views, camera = camera, modifier = Modifier.size(80.dp, 40.dp))
                Text("Static Label")
            }
        }

        val first = runFrame()
        assertEquals(1, compositions)
        assertEquals(listOf(160 to 80), requestedSizes)
        assertEquals(1, first.primitives.filterIsInstance<UiDrawPrimitive.Texture>().size)

        repeat(3) {
            assertEquals(1, runFrame().primitives.filterIsInstance<UiDrawPrimitive.Texture>().size)
        }
        assertEquals(1, compositions)
        assertEquals(3, host.skippedCompositions)
        assertEquals(3, host.skippedMeasures)
        assertEquals(4, requestedSizes.size)

        // Also run a verified skip frame to confirm skipped paint matches fresh paint bit for bit.
        host.verifySkippedCompositions = true
        runFrame()
        assertEquals(0, host.staleSkips)
        host.dispose()
    }

    @Test
    fun sceneViewportWithoutCameraThrowsWhenDefaultCameraMissingAndSkipsZeroSizedBounds() {
        val noCameraScene = EmbeddedScene.headless()
        val host = ComposeHost()
        assertFailsWith<IllegalStateException> {
            host.frame(FrameInput(200, 200, deltaSeconds = 1f / 60f)) {
                SceneViewport(scene = noCameraScene, modifier = Modifier.size(60.dp, 60.dp))
            }
        }

        var textureCalls = 0
        val countingViews = CanvasViews { _, _, _, _ ->
            textureCalls += 1
            "unused"
        }
        val output = host.frame(FrameInput(200, 200, deltaSeconds = 1f / 60f)) {
            Box(Modifier.size(0.dp, 0.dp)) {
                SceneViewport(views = countingViews, camera = Entity.of(1, 0), modifier = Modifier.size(0.dp, 0.dp))
            }
        }
        assertEquals(0, textureCalls)
        assertTrue(output.primitives.filterIsInstance<UiDrawPrimitive.Texture>().isEmpty())
        host.dispose()
        noCameraScene.close()
    }

    @Test
    fun rememberEmbeddedSceneResolvesFromAmbientContainerAndReturnsNullWhenMissing() {
        val runtime = SceneAppLifecycleRuntime(
            SceneAppSpec(
                sceneName = "remember-ambient",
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
        ).apply { initialize(inputServices(Input())) }
        val host = ComposeHost()

        var missing: EmbeddedScene? = EmbeddedScene.headless()
        host.frame(FrameInput(200, 200, deltaSeconds = 1f / 60f)) {
            missing = rememberEmbeddedScene(key = "no-host")
        }
        assertNull(missing)

        var ambientScene: EmbeddedScene? = null
        host.frame(FrameInput(200, 200, deltaSeconds = 1f / 60f)) {
            ProvideContainer(runtime.session.container) {
                ambientScene = rememberEmbeddedScene(key = "ambient") { camera(SceneCamera()) }
            }
        }
        val resolved = assertNotNull(ambientScene)
        assertNotNull(resolved.camera)
        assertFalse(resolved.isClosed)

        host.dispose()
        assertTrue(resolved.isClosed)
        runtime.dispose()
    }

    @Test
    fun rememberEmbeddedSceneRecreatesOnKeyChangeAndClosesOnExit() {
        val created = mutableListOf<EmbeddedScene>()
        val fakeHost = object : EmbeddedSceneHost {
            override val renderer: Renderer = NoopRenderer()
            override fun prewarm(node: SceneNode): ScenePrewarm = error("unused")
            override fun canvasViews(world: World): CanvasViews = CanvasViews { _, _, _, _ -> null }
            override fun invalidateCanvasViews(camera: Entity, world: World) = Unit
            override fun create(configure: EmbeddedSceneSpec.() -> Unit): EmbeddedScene =
                EmbeddedScene.headless(configure = configure).also { created += it }
        }
        val host = ComposeHost()
        val activeKey = mutableStateOf("character-a")
        val showViewport = mutableStateOf(true)
        var remembered: EmbeddedScene? = null

        fun step() {
            host.frame(FrameInput(200, 200, deltaSeconds = 1f / 60f)) {
                if (showViewport.value) {
                    remembered = rememberEmbeddedScene(key = activeKey.value, host = fakeHost) {
                        camera(SceneCamera())
                    }
                }
            }
        }

        step()
        val first = assertNotNull(remembered)
        assertEquals(1, created.size)
        assertFalse(first.isClosed)

        step()
        assertSame(first, remembered)
        assertEquals(1, created.size)

        activeKey.value = "character-b"
        step()
        val second = assertNotNull(remembered)
        assertNotSame(first, second)
        assertTrue(first.isClosed)
        assertFalse(second.isClosed)

        showViewport.value = false
        step()
        assertTrue(second.isClosed)
        host.dispose()
    }
}

private fun inputServices(input: Input): AppServiceLookup = object : AppServiceLookup {
    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> service(type: KClass<T>): T? = if (type == Input::class) input as T else null
}
