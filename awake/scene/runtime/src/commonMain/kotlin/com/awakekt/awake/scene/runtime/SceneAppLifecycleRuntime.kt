/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.compose.assets.AssetImages
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.provides
import com.awakekt.awake.compose.ui.graphics.ImageBitmap
import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.compose.ui.platform.InputOwnership
import com.awakekt.awake.compose.ui.semantics.SemanticsNode
import com.awakekt.awake.core.diagnostics.DebugRegistry
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.core.host.FixedStepReport
import com.awakekt.awake.core.host.MemoryPressure
import com.awakekt.awake.core.input.CursorImage
import com.awakekt.awake.core.input.HostInputState
import com.awakekt.awake.core.input.Input
import com.awakekt.awake.core.input.InputDevice
import com.awakekt.awake.core.input.InputSnapshot
import com.awakekt.awake.core.input.Key
import com.awakekt.awake.core.input.PointerCursor
import com.awakekt.awake.core.io.AssetSource
import com.awakekt.awake.core.localization.Strings
import com.awakekt.awake.core.logging.Log
import com.awakekt.awake.core.logging.Logger
import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.core.text.font.UiFont
import com.awakekt.awake.core.text.font.UiFonts
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.System
import com.awakekt.awake.ecs.World
import com.awakekt.awake.engine.compose.ComposeAppRuntime
import com.awakekt.awake.engine.compose.GraphicsLayerCompositor
import com.awakekt.awake.engine.compose.ProvideAppCoroutineScope
import com.awakekt.awake.engine.compose.applyInsets
import com.awakekt.awake.engine.platform.core.FrameStats
import com.awakekt.awake.engine.platform.dsl.AppServiceLookup
import com.awakekt.awake.engine.platform.error.AppCoroutineScope
import com.awakekt.awake.engine.platform.error.AppErrorHandler
import com.awakekt.awake.engine.platform.error.AppErrorSource
import com.awakekt.awake.engine.platform.error.reportError
import com.awakekt.awake.engine.platform.lifecycle.AppFrame
import com.awakekt.awake.engine.platform.lifecycle.AppLifecycle
import com.awakekt.awake.engine.platform.lifecycle.AwakeAppLifecycle
import com.awakekt.awake.engine.platform.lifecycle.DisplayInsets
import com.awakekt.awake.engine.platform.quality.RenderQualitySettings
import com.awakekt.awake.particles.Particle2DSystem
import com.awakekt.awake.render.capture.FramebufferAttachment
import com.awakekt.awake.render.capture.FramebufferAttachmentData
import com.awakekt.awake.render.command.GpuDrawPreparationSource
import com.awakekt.awake.render.command.GpuDrawPreparer
import com.awakekt.awake.render.command.GpuPassInput
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.passes.sprites.SpriteRenderBatch
import com.awakekt.awake.render.renderer.BufferCreationStats
import com.awakekt.awake.render.renderer.RenderFrameStats
import com.awakekt.awake.render.renderer.RenderPassStats
import com.awakekt.awake.render.renderer.RenderViewport
import com.awakekt.awake.render.renderer.Renderer
import com.awakekt.awake.render.renderer.UiUploadStats
import com.awakekt.awake.render.texture.TextureAsset
import com.awakekt.awake.scene.binding.SceneComponentBinding
import com.awakekt.awake.scene.canvas.CanvasContentSystem
import com.awakekt.awake.scene.canvas.CanvasNodeStaticSystem
import com.awakekt.awake.scene.canvas.CanvasProjector
import com.awakekt.awake.scene.canvas.CanvasViews
import com.awakekt.awake.scene.canvas.DebugPanelSystem
import com.awakekt.awake.scene.canvas.SceneCanvas
import com.awakekt.awake.scene.canvas.globalCanvasBindings
import com.awakekt.awake.scene.core.Name
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.core.transform.TransformSystem
import com.awakekt.awake.scene.rendering.Camera
import com.awakekt.awake.scene.rendering.RenderSystem3D
import com.awakekt.awake.scene.rendering.camera.CameraViewport
import com.awakekt.awake.scene.rendering.debug.CullingDebugSource
import com.awakekt.awake.scene.rendering.debug.CullingProbe
import com.awakekt.awake.scene.rendering.debug.DebugVisualizationSystem
import com.awakekt.awake.scene.rendering.debug.RenderDiagnostics
import com.awakekt.awake.scene.runtime.schedule.RenderStageMarks
import com.awakekt.awake.scene.runtime.schedule.SceneSystemObserver
import com.awakekt.awake.scene.runtime.schedule.UiBuildStageMarks
import com.awakekt.awake.scene.runtime.session.SceneBridge
import com.awakekt.awake.scene.runtime.session.SceneBridgeHandle
import com.awakekt.awake.scene.runtime.session.SceneSession
import com.awakekt.awake.scene.scene2d.SortingLayers
import com.awakekt.awake.scene.scene2d.SpriteClipSystem
import com.awakekt.awake.scene.scene2d.Transform2DPlacement
import com.awakekt.awake.scene.trail.TrailRenderFeature
import com.awakekt.awake.scene.worldtext.WorldTextRenderFeature
import com.awakekt.awake.ui.canvas.CanvasElement
import com.awakekt.awake.ui.canvas.CanvasInsets
import com.awakekt.awake.ui.canvas.CanvasSlotContent
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt
import kotlin.reflect.KClass
import kotlin.time.TimeSource

/**
 * Orchestrates a single 3D scene session.
 *
 * @property spec The specification defining the lifecycle, systems, and content for this scene.
 */
class SceneAppLifecycleRuntime internal constructor(
    val spec: SceneAppSpec,
) : AppLifecycle {
    /** The active [SceneSession] orchestrating ECS state and scheduling for this runtime. */
    val session = SceneSession(spec)

    /** The active ECS [World] instance. */
    val world: World
        get() = session.world

    /**
     * The scene's fixed-step loop as its systems read it: the fixed steps the frame ran, and the time it
     * dropped once it had run [SceneAppSpec.maxFixedStepsPerFrame] of them. Each frame's numbers are in
     * place before the frame systems run, and a [com.awakekt.awake.core.host.TimeDroppedListener] added
     * here hears of the dropped time then. A networked game that predicts its local player sends or
     * replays the dropped steps; see [FixedStepReport].
     */
    val fixedStep: FixedStepReport
        get() = session.schedule.fixedTimestepLoop

    /** The active [Renderer] instance initialized at backend readiness. */
    lateinit var renderer: Renderer
        private set

    /** Resolver captured once at backend readiness and injected into the scene render system. */
    internal var gpuDrawPreparer: GpuDrawPreparer? = null

    /** The [SceneManager] coordinating scene hierarchy and document transitions. */
    val sceneManager: SceneManager
        get() = session.sceneManager

    // Kept apart from the property, and declared before it, so dispose can tell whether the host
    // was ever made.
    internal val uiHostHolder = lazy(::ComposeHost)

    /** Compatibility-only host for the legacy `content {}` DSL. New applications install an
     * app-level Compose module instead. */
    val uiHost: ComposeHost by uiHostHolder
    private val graphicsLayers = GraphicsLayerCompositor()

    /** Default font used for UI and debug text rendering. */
    val font: UiFont = UiFonts.default()

    /** The UI's cursor request for the current frame -- a desktop host applies it by
     * passing `cursor = { runtime.cursor }` to `runVulkanDesktopGame`. Dropped on the floor
     * before this existed: resize handles and text fields requested cursors that no platform
     * call ever consumed. */
    var cursor: PointerCursor = PointerCursor.Default
        private set

    /**
     * A custom cursor image the application asks the host to show, overriding the system [cursor]
     * shape while it is non-null; `null` leaves the system [cursor] in effect. Unlike [cursor],
     * which the UI layer drives, this is the application's to set -- for an in-world or branded
     * pointer the UI tree does not express. A desktop host applies it by passing
     * `cursorImage = pointerCursorImageOf(game)` alongside `cursor = pointerCursorOf(game)`.
     *
     * Reuse one [CursorImage] instance rather than building a new one each frame: the host caches
     * the native cursor per instance.
     *
     * A hovered node's own image, from `Modifier.pointerCursor(image)`, takes precedence over this;
     * see [effectiveCursorImage].
     */
    var cursorImage: CursorImage? = null

    /**
     * The custom cursor image the innermost hovered UI node asked for in the last frame, or `null`
     * when no hovered node asked for one (or the innermost request there is a system shape).
     */
    var hoveredCursorImage: CursorImage? = null
        private set

    /**
     * The cursor image a host shows: the [hoveredCursorImage] a hovered node asked for, else the
     * application's [cursorImage], else `null`, which leaves the system [cursor] shape in effect.
     * Whichever image is shown overrides [cursor]. `pointerCursorImageOf(game)` reads this.
     */
    val effectiveCursorImage: CursorImage?
        get() = hoveredCursorImage ?: cursorImage

    /**
     * What the UI claimed from the last frame's input.
     *
     * Read by the camera and player systems, which previously called `uiContext.finishFrame()` a
     * *second* time mid-frame to obtain it -- finishing a frame to ask a question about it. Held
     * here instead, so the frame is finished once and its answer is available to whoever runs next.
     */
    var uiOwnership: InputOwnership = InputOwnership()

    /**
     * Last frame's accessibility tree -- how a host or a test addresses a node the UI placed.
     *
     * Empty when a scene declares no `content { }` at all.
     */
    var uiSemantics: List<SemanticsNode> = emptyList()
        private set

    /**
     * Whether the scene's touch-only canvas controls are drawn, for a host on a touch screen. A scene
     * whose `canvas_controls` asks for `Auto` visibility starts from this and then follows
     * [lastInputDevice].
     */
    var showTouchControls: Boolean = false

    /**
     * The composables the scene's controls' custom slots name, by name: a game's own drawing of a
     * knob, a sweep or a badge, given the control's live state.
     */
    var canvasSlotContent: Map<String, CanvasSlotContent> = emptyMap()

    /** Which device the player last used, read from each frame's input; null until any is used. */
    val lastInputDevice: InputDevice? get() = hostInputState.lastInputDevice

    /** Host input information updated before the scene's systems, surviving scene switches. */
    val hostInputState = HostInputState()

    /**
     * The decoded images the scene's canvas elements name, by path; an element whose image is missing
     * draws without it. Setting it also starts [assetImages] again from these images, freeing what
     * the scene's UI asked for before: a played project sets it on each scene switch. With an
     * [assetSource], the canvas looks its images up through [assetImages], so an image left out of
     * these, such as a `lazy` one, is read the first time an element drawing it shows.
     */
    var canvasImages: Map<String, ImageBitmap> = emptyMap()
        set(value) {
            field = value
            uiAssets.seed = value
        }

    private val uiAssets = SceneUiAssets()
    private val memoryPressureWatcher = MemoryPressure.watch()

    /**
     * The project's files, which the runtime provides to the scene's UI as `LocalAssetSource` and
     * reads [assetImages] from: a played project's files. Null provides neither.
     */
    var assetSource: AssetSource?
        get() = uiAssets.source
        set(value) {
            uiAssets.source = value
        }

    /**
     * The images the scene's UI asks for by path, through `rememberAssetImage`, decoded once in the
     * session's coroutine scope and provided to the UI as `LocalAssetImages`. It starts from
     * [canvasImages], so a path the canvas names is not decoded twice, and is started again when they
     * are set. Null until the first frame that draws UI with an [assetSource]. A host that draws
     * `SceneCanvas` itself provides it with `ProvideAssets`.
     */
    val assetImages: AssetImages? get() = uiAssets.images

    /** The loaded font files the scene's canvas elements name, by path; an element whose file is missing draws in the default font. */
    var canvasFonts: Map<String, UiFont> = emptyMap()

    /**
     * The project's sorting layers, which place the `sortingLayer` each sprite and tilemap names: a
     * played project's manifest `sortingLayers`. With none, they all draw on
     * [SortingLayers.DEFAULT], by their sort order alone. Read every frame, by every world drawn.
     */
    var sortingLayers: SortingLayers = SortingLayers.None

    /**
     * The text the scene's keyed canvas elements show, in its active locale: a played project's
     * `strings/` tables. Null shows each element's key.
     */
    var canvasStrings: Strings? = null

    /**
     * The scene canvas's UI scale: 2 draws every element, its text and its images at twice the size.
     * A scene with a `canvas_scaler` works its scale out from the screen's size instead.
     */
    var canvasScale: Float = 1f

    /**
     * What covers the screen's edges, in dp: a notch, rounded corners, a home indicator, overscan.
     * The scene canvas keeps its anchored elements inside it, unless an element opts out with its
     * `safeArea`. Null, the default, uses what the platform reports each frame, as
     * [AppFrame.safeArea]; a host that knows better, such as an editor previewing a device, sets its
     * own.
     */
    var canvasSafeArea: CanvasInsets? = null

    /**
     * The screen's real dots per inch, for a `canvas_scaler` in `ConstantPhysicalSize`. Null, the
     * default, uses what the platform reports each frame, as [AppFrame.dpi], and 160 per dp where it
     * cannot tell; a host that knows the screen set its own.
     */
    var canvasDpi: Float? = null

    // What the platform reported with the last frame, for the canvas to fall back on.
    private var reportedSafeArea: DisplayInsets = DisplayInsets.None
    private var platformSafeArea: CanvasInsets = CanvasInsets.None
    private var platformDpi: Float = 0f

    /**
     * The scene component bindings a canvas element's `bind` reads fields through: those of the
     * registry the scene was loaded with. Null uses every globally registered binding.
     */
    var canvasBindings: List<SceneComponentBinding<*, *>>? = null

    /**
     * Whether this runtime draws the scene's canvas over its whole UI. A host that shows the game in
     * part of its window, such as an editor's game view, turns this off and draws `SceneCanvas`
     * there itself, passing [canvasProjector] and [canvasViews] so its followers and Views draw.
     */
    var drawsSceneCanvas: Boolean = true

    /**
     * Last frame's draw commands, for a test that has to assert on what was painted. A subtree that
     * moved as a whole may be in a translate range here, its positions local to it: read positions
     * through `uiPrimitives.flattened()`.
     */
    var uiPrimitives: List<UiDrawPrimitive> = emptyList()
        private set

    /** Backend-neutral 2D primitives staged by scene systems for this frame's UI composite. */
    private val stagedUiPrimitives = ArrayList<UiDrawPrimitive>()

    // The frame's UI after what systems staged this frame, joined without a copy per frame.
    private val uiJoin = UiPrimitiveJoin()

    private fun withStaged(primitives: List<UiDrawPrimitive>): List<UiDrawPrimitive> = uiJoin.join(stagedUiPrimitives, primitives)

    /**
     * Adds screen-space primitives to the current frame's UI overlay.
     *
     * Scene systems run before the runtime composites UI, so this is the explicit lifecycle seam
     * for demo render coordinators and future reusable 2D systems. It keeps them independent of a
     * backend renderer while avoiding a one-frame delay.
     */
    fun stageUi(primitives: List<UiDrawPrimitive>) {
        stagedUiPrimitives += primitives
    }

    /** Short rolling window backing [averageFrameTimeMs]/[fps] -- see `SceneAppFrame.kt`'s
     * `frameStats()`, which reads these. */
    private val recentFrames = FrameStats(percentileWindowSize = FRAME_TIME_HISTORY_SIZE)

    /** A few seconds of frames, long enough that one stall stays visible in its p99 and max. */
    internal val frameSpread = FrameStats(percentileWindowSize = FRAME_SPREAD_HISTORY_SIZE)

    /** The renderer's last frame, or null before [ready] hands this runtime one. */
    internal val rendererFrameStats: RenderFrameStats?
        get() = if (::renderer.isInitialized) renderer.frameStats else null

    /** UI mesh uploads of the renderer's last frame, or null before [ready] or when it does not count. */
    internal val rendererUiUploads: UiUploadStats?
        get() = if (::renderer.isInitialized) renderer.frameUiUploads else null

    /** The renderer's last frame split by pass, or null before [ready] or when it does not count. */
    internal val rendererPassStats: RenderPassStats?
        get() = if (::renderer.isInitialized) renderer.framePassStats else null

    /** Render passes the renderer's last frame began, or null before [ready] or when it does not count (0). */
    internal val rendererRenderPasses: Int?
        get() = if (::renderer.isInitialized) renderer.frameRenderPasses.takeIf { it > 0 } else null

    /** GPU buffers the renderer's last frame created, or null before [ready] or when it does not count. */
    internal val rendererBufferCreations: BufferCreationStats?
        get() = if (::renderer.isInitialized) renderer.frameBufferCreations else null

    private fun recordFrameTime(deltaSeconds: Float) {
        recentFrames.update(deltaSeconds)
        frameSpread.update(deltaSeconds)
    }

    /**
     * Whether the platform paused the app, as Android does when its surface goes away in the
     * background (#1709). No frames arrive while paused, so [fps] and [averageFrameTimeMs] read 0
     * rather than the last frames' values: a report sent from another thread can't take them for live.
     */
    @Volatile
    var isPaused: Boolean = false
        private set

    override fun pause() {
        isPaused = true
        recentFrames.reset()
        frameSpread.reset()
    }

    override fun resume() {
        isPaused = false
    }

    /**
     * What the default render system's culling decided, made by [defaultInfrastructureSystems] once,
     * and only when the app's debug registry has `culling` on. F9 toggles its [CullingProbe.frozen].
     */
    internal var cullingProbe: CullingProbe? = null

    /**
     * Splits the frame into its phases so a slow frame can be attributed instead of
     * guessed at. F2 toggles it (F3 and F5 are browser Find and reload, and web is where the split
     * matters most). It no longer arms anything: `ui-core`'s per-trial timing was the expensive
     * half, and the compose engine has no trial passes to time.
     *
     * Each phase is stored from the *previous* frame, because the overlay that displays them is
     * itself drawn inside phase 1 -- reading a live counter there would report a partial frame.
     *
     * Turning it on also turns on [RenderDiagnostics.drawStatsEnabled]: the scene's draws per pass
     * and why its draws did not fold into instances, in [RenderDiagnostics.drawStats].
     */
    var perfStatsEnabled: Boolean = false
        set(value) {
            field = value
            RenderDiagnostics.drawStatsEnabled = value
        }

    /**
     * Told around each scheduled system, the app's update block and the UI host's phases, for a
     * profile that reads the heap or the clock at those marks; see [SceneSystemObserver]. Null, the
     * default, calls nothing and allocates nothing. Kept across scene changes.
     */
    var systemObserver: SceneSystemObserver? = null

    // The UI host's compose, measure and draw stages, told to [systemObserver] while one is installed.
    private val uiBuildStages = UiBuildStageMarks()

    private fun installUiBuildStages() {
        val observer = systemObserver
        uiBuildStages.observer = observer
        uiHost.frameStages = if (observer == null) null else uiBuildStages
    }

    // The renderer's draw stages, told to [systemObserver] while one is installed; handed to the
    // renderer only when that changes, so a frame does not call into the backend for nothing.
    private val renderStages = RenderStageMarks(session.schedule)
    private var installedRenderStages: RenderStageMarks? = null

    private fun installRenderStages() {
        val observer = systemObserver
        renderStages.observer = observer
        val stages = if (observer == null) null else renderStages
        // The planning half is told by the scene's own render system, the drawing half by the renderer.
        session.schedule.renderSystem?.drawStages = stages
        if (stages !== installedRenderStages) {
            renderer.observeDrawStages(stages)
            installedRenderStages = stages
        }
    }

    private var uiBuildMs = 0f
    private var uiWaitMs = 0f
    private var uiStageMs = 0f
    private var simRenderMs = 0f
    internal var cachedFrameStats: SceneFrameStats? = null

    /** Zeroed while disabled rather than left holding the last armed frame -- a stale number
     * displayed next to a live one reads as live. */
    fun phaseStats(): ScenePhaseStats =
        if (perfStatsEnabled) {
            val schedule = session.schedule
            ScenePhaseStats(uiBuildMs, uiWaitMs, uiStageMs, simRenderMs, gameMs = schedule.gameMs, renderMs = schedule.renderMs)
        } else {
            EMPTY_PHASE_STATS
        }

    private inline fun <T> timePhase(record: (Float) -> Unit, block: () -> T): T {
        if (!perfStatsEnabled) return block()
        return timed(record, block)
    }

    /** [timePhase], between [systemObserver]'s marks for [name] when one is installed. */
    private inline fun <T> timePhase(name: String, record: (Float) -> Unit, block: () -> T): T {
        val observer = systemObserver ?: return timePhase(record, block)
        observer.before(name)
        val result = timePhase(record, block)
        observer.after(name)
        return result
    }

    /** The running average frame time in milliseconds over the recent sampling window. */
    val averageFrameTimeMs: Float
        get() = recentFrames.averageFrameTimeMs

    /** The estimated current frames per second based on [averageFrameTimeMs]. */
    val fps: Float
        get() = averageFrameTimeMs.takeIf { it > 0f }?.let { 1000f / it } ?: 0f

    /** The descriptive name of the scene, or `"scene"` if unnamed. */
    val sceneName: String
        get() = spec.sceneName ?: "scene"

    internal lateinit var services: AppServiceLookup

    /** The session's input accumulator, for writing focus state back at the end of a frame.
     * Reading this frame's input goes through [AppFrame.input] instead. Resolved once, not per
     * frame -- [services] is only set in [initialize], hence `lazy`. */
    private val input: Input by lazy { services.requireService(Input::class) }
    internal val renderQuality: RenderQualitySettings? by lazy { services.service(RenderQualitySettings::class) }
    private val appScope: AppCoroutineScope? by lazy { services.service(AppCoroutineScope::class) }

    /** Called at install time (see [SceneAppSpec.installInto]). */
    fun initialize(services: AppServiceLookup) {
        this.services = services
        // Install built-in scene component resolvers (Camera, Light, PbrMaterial, SpinControl,
        // MeshRenderer, PrefabLink) into the global SceneComponentRegistry. Explicit here
        // rather than in DefaultSceneComponentResolvers.init{} so tests can run without
        // triggering global state, and so subclasses can opt out or replace the set.
        DefaultSceneComponentResolvers.install()
        session.initialize(services, RuntimeEmbeddedSceneHost(this))
    }

    override suspend fun ready(renderer: Renderer) {
        this.renderer = renderer
        gpuDrawPreparer = (renderer as? GpuDrawPreparationSource)?.gpuDrawPreparer
        session.ready(this)
    }

    override fun update(frame: AppFrame) {
        val delta = frame.delta
        val viewportWidth = frame.viewportWidth
        val viewportHeight = frame.viewportHeight
        val snapshot = frame.input
        hostInputState.update(snapshot, showTouchControls)
        recordFrameTime(delta)
        // Before anything this frame can log, so every record it produces carries this frame's
        // number rather than the previous one. The runtime is the only thing that knows where a
        // frame begins, which is why it owns the counter rather than each logging call site.
        Log.advanceFrame()
        if (snapshot.wasPressed(Key.F2)) perfStatsEnabled = !perfStatsEnabled
        // F9 freezes culling while the `culling` debug source is on.
        if (snapshot.wasPressed(Key.F9)) cullingProbe?.let { it.frozen = !it.frozen }

        stagedUiPrimitives.clear()
        uiJoin.reset()

        // Dispatch this frame's UI pointer and wheel events against the previous frame's placed
        // tree before systems run, so GameplayInput and CameraSystem see this frame's UI ownership
        // rather than the previous frame's (#1851).
        val preDispatchedUiInput = dispatchPreAdvanceUiInput(frame)

        // 1. Simulation & infrastructure pump. Rendering systems stage the scene and any
        // backend-neutral 2D overlay before the runtime composites the frame below.
        val pressureVersionBeforeAdvance = MemoryPressure.version
        session.schedule.timed = perfStatsEnabled
        session.schedule.observer = systemObserver
        installRenderStages()
        timePhase({ simRenderMs = it }) {
            session.advance(delta) { step ->
                runUpdateBlock(step, snapshot)
            }
        }
        memoryPressureWatcher.drain { uiAssets.trimMemory() }
        MemoryPressure.markFrameDrained(pressureVersionBeforeAdvance)

        // A scene's own canvas elements need the UI frame even when the app declares no `ui { }`.
        val uiFrame = Unit.takeIf { spec.hasUi || world.family<CanvasElement>().size > 0 }?.let {
            // The backend only knows the real display scale once its window exists, which is after
            // `uiHost` was constructed -- see ComposeHost.density's own doc comment for why this is
            // a live per-frame assignment rather than a constructor argument.
            uiHost.density = frame.density
            uiHost.applyInsets(frame)
            // Converted only when it changes, which is rarely: a rotation or a bar showing.
            if (frame.safeArea !== reportedSafeArea) {
                reportedSafeArea = frame.safeArea
                platformSafeArea = frame.safeArea.toCanvasInsets()
            }
            platformDpi = frame.dpi
            installUiBuildStages()
            timePhase(SceneSystemObserver.UI_BUILD, { uiBuildMs = it }) {
                buildUiFrameGuarded(snapshot, delta, viewportWidth, viewportHeight, preDispatchedUiInput)
            }.also { builtFrame ->
                // Timed on its own, before staging. `drawUi` waits on this fence anyway; taking it
                // here first costs nothing and stops a GPU-bound frame from reading as an
                // expensive UI. See Renderer.awaitFrameResources.
                timePhase(SceneSystemObserver.UI_WAIT, { uiWaitMs = it }) { renderer.awaitFrameResources() }
                timePhase(SceneSystemObserver.UI_STAGE, { uiStageMs = it }) {
                    // Before the UI that samples them, so each View shows this frame's picture.
                    viewStore?.render()
                    renderer.drawUi(
                        graphicsLayers.composite(
                            renderer = renderer,
                            primitives = withStaged(builtFrame.primitives),
                            layers = builtFrame.graphicsLayers,
                            font = font,
                            viewportWidth = viewportWidth.toInt(),
                            viewportHeight = viewportHeight.toInt(),
                        ),
                        font,
                    )
                }
            }
        }

        if (uiFrame != null) {
            input.textInputFocused = uiFrame.requestKeyboard
            input.textInputPassword = uiFrame.passwordKeyboard
            uiFrame.clipboardText?.let { input.clipboardWrite = it }
            cursor = uiFrame.cursor
            hoveredCursorImage = uiFrame.cursorImage
            uiOwnership = uiFrame.ownership
            uiSemantics = uiFrame.semantics
            uiPrimitives = withStaged(uiFrame.primitives)
        } else {
            // No canvas this frame: frees every View's target.
            viewStore?.render()
            val composeRuntime = services.service(ComposeAppRuntime::class)
            if (composeRuntime != null) {
                uiOwnership = composeRuntime.inputOwnership
                cursor = composeRuntime.cursor
                hoveredCursorImage = composeRuntime.hoveredCursorImage
                composeRuntime.lastFrame?.let { last ->
                    uiSemantics = last.semantics
                    uiPrimitives = last.primitives
                }
            } else {
                hoveredCursorImage = null // No UI this frame, so nothing is hovered.
            }
        }

        if (uiFrame == null && stagedUiPrimitives.isNotEmpty()) {
            timePhase(SceneSystemObserver.UI_WAIT, { uiWaitMs = it }) { renderer.awaitFrameResources() }
            timePhase(SceneSystemObserver.UI_STAGE, { uiStageMs = it }) {
                renderer.drawUi(stagedUiPrimitives.toList(), font)
            }
            uiPrimitives = stagedUiPrimitives.toList()
        }
    }

    // Set when the app's update block threw and the handler was told: the block is skipped from then on.
    private var updateBlockFailed = false

    // Set while the UI build keeps throwing and the handler was told; cleared by the next build that succeeds.
    internal var uiBuildFailing = false

    /**
     * Runs the app's `onUpdate` block for one fixed step, so that a failure in it reaches the app's
     * `AppErrorHandler` and the app keeps running.
     *
     * The block is treated like a system, as `guardedFor` treats one: the first exception is reported once,
     * as `AppErrorSource.System` with the subject `updateBlock`, and the block is not called again for the
     * rest of this scene. The block may have left half of its work done, and one that throws every step
     * would call the handler 60 times a second. The scene's systems, the render systems and the UI still
     * run. Its next call is with the next scene, whose runtime is built afresh. With no handler registered
     * the exception is thrown to the caller, every step it recurs, as before. Only an `Exception` is
     * contained, not an `Error`.
     */
    // TooGenericExceptionCaught: the app's own block, whatever it throws, must not end the frame loop when the app has a handler.
    @Suppress("TooGenericExceptionCaught")
    private fun runUpdateBlock(step: Float, snapshot: InputSnapshot) {
        if (updateBlockFailed) return
        try {
            spec.updateBlock(this, step, snapshot)
        } catch (failure: Exception) {
            // Before the handler runs, so a handler that steps the frame again does not report the block twice.
            updateBlockFailed = true
            if (!reportError(AppErrorSource.System, failure, subject = UPDATE_BLOCK)) {
                updateBlockFailed = false
                throw failure
            }
            log.error(failure) { "The update block failed and is skipped from now on: ${failure.message}" }
        }
    }

    /**
     * Builds this frame's UI so that a failure in it reaches the app's `AppErrorHandler` and the app
     * keeps running.
     *
     * Unlike a system, the UI is not disabled: it is rebuilt from nothing every frame, keeps no half-done
     * work between frames, and is where the app is likely to show the error it was just told about, so a
     * UI that stayed off could never show it. A build that throws therefore draws nothing for that frame
     * (the scene and any UI already staged are still drawn) and the next frame builds it again. The failure
     * is reported once, as `AppErrorSource.System` with the subject `ui`, however many frames in a row
     * fail; the first build that succeeds again re-arms the report. With no handler registered the
     * exception is thrown to the caller, every frame it recurs, as before. Only an `Exception` is
     * contained, not an `Error`.
     */
    // TooGenericExceptionCaught: the app's own composables, whatever they throw, must not end the frame loop when the app has a handler.
    @Suppress("TooGenericExceptionCaught")
    private fun buildUiFrameGuarded(
        snapshot: InputSnapshot,
        delta: Float,
        viewportWidth: Float,
        viewportHeight: Float,
        preDispatchedUiInput: FrameInput?,
    ): SceneFrame = try {
        buildUiFrame(snapshot, delta, viewportWidth, viewportHeight, preDispatchedUiInput).also { uiBuildFailing = false }
    } catch (failure: Exception) {
        reportUiFailure(failure, "The UI build failed and draws nothing until it succeeds again: ${failure.message}")
        emptySceneFrame()
    }

    private fun emptySceneFrame() = SceneFrame(emptyList(), emptyList(), emptyList(), InputOwnership(), PointerCursor.Default, false)

    /** Runs the scene's declared UI, or an empty frame if it draws none. */
    private fun buildUiFrame(
        snapshot: InputSnapshot,
        delta: Float,
        viewportWidth: Float,
        viewportHeight: Float,
        preDispatchedUiInput: FrameInput?,
    ): SceneFrame {
        val hasCanvas = drawsSceneCanvas && world.family<CanvasElement>().size > 0
        if (!spec.hasUi && !hasCanvas) return emptySceneFrame()
        val frame = uiHost.frame(
            preDispatchedUiInput ?: snapshot.toFrameInput(viewportWidth.roundToInt(), viewportHeight.roundToInt(), delta),
        ) {
            // Once, on the first frame with a source: the session scope exists from then on.
            if (uiAssets.needsImages) uiAssets.prepare(session.coroutineScope)
            // Provided, not threaded: content reads what it needs instead of every composable
            // beneath it carrying the same services down.
            CompositionLocalProvider(
                LocalWorld provides world,
                LocalRenderer provides renderer,
                LocalRenderQuality provides renderQuality,
                LocalFrameStats provides frameStats(),
                // Built once per source and per cache, not per frame.
                uiAssets.sourceLocal,
                uiAssets.imagesLocal,
            ) {
                // Under the app's own UI, so a menu or pause screen covers the game's canvas.
                if (hasCanvas) {
                    SceneCanvas(
                        world,
                        showTouchControls = showTouchControls,
                        // Through the scene's image cache when there is one, so a lazy image loads
                        // the first time an element drawing it shows.
                        images = uiAssets.canvasImages,
                        scale = canvasScale,
                        projector = canvasProjector(),
                        bindings = canvasBindings ?: globalBindings,
                        views = canvasViews(),
                        fonts = canvasFonts,
                        strings = canvasStrings,
                        safeArea = canvasSafeArea ?: platformSafeArea,
                        dpi = canvasDpi ?: platformDpi,
                        inputDevice = hostInputState.lastInputDevice,
                        slotContent = canvasSlotContent,
                    )
                }
                if (spec.hasUi) ProvideAppCoroutineScope(appScope) { spec.composeUi(this@SceneAppLifecycleRuntime) }
            }
        }
        return SceneFrame(
            frame.primitives,
            frame.graphicsLayers,
            frame.semantics,
            frame.ownership,
            frame.effects.cursor,
            frame.effects.requestKeyboard,
            frame.effects.passwordKeyboard,
            frame.effects.clipboardText,
            frame.effects.cursorImage,
        )
    }

    override fun resize(width: Float, height: Float) = Unit

    // Read at the first frame that draws a canvas, once a project has registered its components.
    private val globalBindings by lazy { globalCanvasBindings() }

    /**
     * Where [world]'s nodes land on screen as this runtime draws them: what a host that draws
     * `SceneCanvas` itself passes as its `projector`, so an element that follows a node is drawn on it.
     *
     * It projects through the camera the scene's render system drew this frame with, so [world] must
     * be the world that system draws: this runtime's own, or the one its `renderWorldProvider` hands
     * it, such as an editor's Play world. A follower's box covers [world]'s own meshes. Points come
     * in the frame's pixels, which `SceneCanvas` moves into its own box, so the canvas can sit over
     * any part of the window, such as the game view the scene is drawn in.
     *
     * Call it once the backend is ready, such as from `ui { }` content. This runtime's own world's
     * projector is made once; another world's is made on each call and holds on to nothing else, so
     * a host asks for it on each frame it draws the canvas.
     *
     * @param world The world the canvas draws; this runtime's own by default.
     * @return The projector to pass to `SceneCanvas` for [world].
     */
    fun canvasProjector(world: World = this.world): CanvasProjector =
        if (world === this.world) ownCanvasProjector else SceneCanvasProjector(world, renderer.clipSpace, ::renderedCameraViewport)

    /**
     * What [world]'s View elements show: what a host that draws `SceneCanvas` itself passes as its
     * `views`, so each View shows what the camera on the node it names, in [world], sees.
     *
     * The host only passes it on; this runtime owns the pictures. Every one asked for while the
     * frame's UI is built is rendered from [world] before that UI is drawn, one that nothing asks for
     * in a frame is freed, and [dispose] frees them all. [world] can be another world than this
     * runtime's, such as an editor's Play world, as long as its meshes and materials were made by this
     * runtime's renderer, as for [readback]. A host composing outside this runtime's frame, in an
     * app-level Compose module, sees each picture one frame late.
     *
     * Call it once the backend is ready, such as from `ui { }` content. The result for this runtime's
     * own world is made once; another world's is a light handle made on each call.
     *
     * @param world The world the canvas draws; this runtime's own by default.
     * @return The views to pass to `SceneCanvas` for [world].
     */
    fun canvasViews(world: World = this.world): CanvasViews = if (world === this.world) ownCanvasViews else views().forWorld(world)

    /**
     * Draws, on the next frame, every View picture of [camera] in [world] that keeps its last one
     * ([com.awakekt.awake.ui.canvas.CanvasViewRefresh.OnRequest]): call it when what the camera shows
     * has changed, such as a portrait's subject. A View that redraws every frame needs no call.
     *
     * @param camera The camera node the Views show.
     * @param world The world the View elements are in; this runtime's own by default.
     */
    fun invalidateCanvasViews(camera: Entity, world: World = this.world) {
        viewStore?.invalidate(world, camera)
    }

    private val ownCanvasProjector by lazy { SceneCanvasProjector(world, renderer.clipSpace, ::renderedCameraViewport) }

    private fun renderedCameraViewport(): CameraViewport? = session.schedule.renderSystem?.cameraViewport

    /**
     * Whether the app's infrastructure systems, the ones [SceneAppSpec.infrastructureSystemsFactory]
     * made, include one of [type], as [defaultInfrastructureSystems] includes a [SpriteClipSystem]. A
     * host that adds a scene's own systems to this world leaves out the ones the infrastructure already
     * runs, so nothing runs twice a frame. False until the scene is ready to populate.
     */
    fun hasInfrastructureSystem(type: KClass<out System>): Boolean = session.schedule.runsInfrastructure(type)

    /**
     * The systems this scene app registered and did not disable, in the order they run: fixed, then
     * pre-animation, then frame. For diagnostics and tests. The infrastructure systems are not listed.
     */
    val plannedSystems: List<PlannedSystem> get() = session.schedule.planned

    // Every world's View pictures, made by the first canvas that asks for one.
    private var viewStore: SceneCanvasViews? = null

    private fun views(): SceneCanvasViews = viewStore
        ?: SceneCanvasViews(renderer, ::planCapture) { session.assetLibraryOrNull()?.pollTextureSettles() ?: 0 }.also { viewStore = it }

    /** Tells the canvas Views that [entity] in [world] was given a renderer, so one that keeps its picture can draw it. */
    internal fun noteRenderableAttached(world: World, entity: Entity) {
        viewStore?.attachments?.record(world, entity)
    }

    private val ownCanvasViews by lazy { views().forWorld(world) }

    internal val spriteBatch by lazy { SpriteRenderBatch(renderer, { null }) { requireAssetLibrary().textureImage(it) } }
    internal val spriteFeature by lazy { SceneSpriteRenderFeature(spriteBatch) { sortingLayers }.also(::forgetsTextures) }
    internal val tilemapFeature by lazy {
        SceneTilemapRenderFeature(renderer, { requireAssetLibrary().textureImage(it) }, layers = { sortingLayers }).also(::forgetsTextures)
    }

    // Text a scene places with world_text; it uploads nothing until a scene has some.
    internal val worldTextFeature by lazy { WorldTextRenderFeature(renderer) }
    internal val trailFeature by lazy {
        TrailRenderFeature(renderer) { session.assetLibraryOrNull()?.textureImage(it) }.also { feature ->
            forgetsTextures(object : SceneTextureUploads {
                override fun forgetTexture(name: String) = feature.forgetTexture(name)
                override fun forgetTextures() = feature.forgetTextures()
            })
        }
    }

    // A texture the library forgets is uploaded again from what it gives next.
    private fun forgetsTextures(uploads: SceneTextureUploads) {
        session.assetLibraryOrNull()?.addTextureUploads(uploads)
    }

    override fun dispose() {
        // The legacy UI first, while the renderer is still alive; a host never made is not made now.
        if (uiHostHolder.isInitialized()) uiHost.dispose()
        if (::renderer.isInitialized) {
            viewStore?.dispose()
            spriteBatch.destroy()
            tilemapFeature.destroy()
            worldTextFeature.close()
            trailFeature.close()
        }
        graphicsLayers.dispose()
        memoryPressureWatcher.close()
        cachedFrameStats = null
        session.dispose(this)
    }

    /**
     * Obtains the active [SceneAssetLibrary], throwing [IllegalStateException] if none was configured.
     *
     * @return The active [SceneAssetLibrary] instance.
     */
    fun requireAssetLibrary(): SceneAssetLibrary = session.requireAssetLibrary()

    /**
     * Resolves and returns a named [Mesh] from the scene asset library.
     *
     * @param name The asset key or identifier of the mesh.
     * @return The loaded [Mesh] instance.
     */
    fun requireMesh(name: String): Mesh = session.requireMesh(this, name)

    /**
     * Resolves and returns a named [Material] from the scene asset library.
     *
     * @param name The asset key or identifier of the material.
     * @return The loaded [Material] instance.
     */
    fun requireMaterial(name: String): Material = session.requireMaterial(this, name)

    /** The scene as [camera] sees it, drawn offscreen at [width] by [height] the way the frame draws it. */
    suspend fun readback(camera: Lens, width: Int, height: Int): TextureAsset = readback(world, Camera(camera), width, height)

    /**
     * [world] as [camera] sees it, drawn offscreen at [width] by [height] the way the frame draws this
     * runtime's own world, including [camera]'s virtual viewport. [world] can be another world than
     * this runtime's, such as the one an editor plays a scene in, so long as its meshes and materials
     * were created by this runtime's renderer and its own systems have run, so its transforms are
     * current. Call it on the frame thread.
     */
    suspend fun readback(world: World, camera: Camera, width: Int, height: Int): TextureAsset {
        val target = renderer.createRenderTarget(width, height)
        return try {
            renderer.renderToTexture(target, planCapture(world, camera, width, height))
            renderer.readPixels(target)
        } finally {
            target.destroy()
        }
    }

    /**
     * Captures one attachment from the scene's current primary-camera view.
     *
     * This is the runtime seam for tools such as the showcase framebuffer debugger. The scene
     * owns camera selection and draw-call collection; callers only choose the diagnostic
     * attachment and capture size. The render contract remains generic and the backends never
     * need to know that the result is being shown by a showcase panel.
     */
    suspend fun readbackAttachment(
        width: Int,
        height: Int,
        attachment: FramebufferAttachment,
    ): FramebufferAttachmentData = readbackAttachment(world, width, height, attachment)

    /**
     * Captures one attachment of [world] from its primary camera, as [readback] draws it. [world] can
     * be another world than this runtime's, on the same terms.
     */
    suspend fun readbackAttachment(
        world: World,
        width: Int,
        height: Int,
        attachment: FramebufferAttachment,
    ): FramebufferAttachmentData {
        val camera = primaryCamera(world) ?: return FramebufferAttachmentData.unavailable(
            attachment,
            "The world has no primary camera to capture.",
        )
        val target = renderer.createRenderTarget(width, height)
        return try {
            renderer.renderToTexture(target, planCapture(world, camera, width, height))
            renderer.readFramebufferAttachment(target, attachment)
        } finally {
            target.destroy()
        }
    }

    private fun primaryCamera(world: World): Camera? {
        val family = world.family<Camera>()
        val cameras = family.components()
        var index = 0
        while (index < family.size) {
            if (cameras[index].isPrimary) return cameras[index]
            index += 1
        }
        return null
    }

    /** Extracted by the scene's own [RenderSystem3D], so a capture draws what the frame draws. */
    private fun planCapture(world: World, camera: Camera, width: Int, height: Int): GpuPassInput =
        (session.schedule.renderSystem ?: captureRenderSystem)
            .planCapture(world, camera, width, height)

    /** Plans captures for a scene whose infrastructure has no [RenderSystem3D] of its own. */
    private val captureRenderSystem by lazy { RenderSystem3D(renderer, gpuDrawPreparer, features = listOf(spriteFeature, tilemapFeature, worldTextFeature, trailFeature)) }

    /**
     * Retrieves an optional registered application service of the specified [type].
     *
     * @param T The service type.
     * @param type The [kotlin.reflect.KClass] reflection handle of the service.
     * @return The service instance, or `null` if not registered.
     */
    fun <T : Any> service(type: kotlin.reflect.KClass<T>): T? = services.service(type)

    /**
     * Hands a failure to the app's [AppErrorHandler], if it registered one.
     *
     * @param source Where it failed.
     * @param cause What was thrown.
     * @param retry Runs the failed step again, or null; see [com.awakekt.awake.engine.platform.error.AppError.retry].
     * @param subject What failed, for the handler's message.
     * @return Whether a handler took it; false when none is registered, and the caller does what it did before.
     */
    fun reportError(source: AppErrorSource, cause: Throwable, retry: (() -> Unit)? = null, subject: String? = null): Boolean =
        services.reportError(source, cause, retry, subject)

    /**
     * Retrieves a mandatory registered application service, throwing an exception if not found.
     *
     * @param T The service type.
     * @param type The [kotlin.reflect.KClass] reflection handle of the service.
     * @return The registered service instance.
     */
    fun <T : Any> requireService(type: kotlin.reflect.KClass<T>): T = services.requireService(type)

    /**
     * Resolves a registered system by its typed [SceneSystemHandle].
     *
     * @param T The system type.
     * @param handle The typed handle of the system.
     * @return The active [System] instance.
     */
    fun <T : System> system(handle: SceneSystemHandle<T>): T =
        session.system(handle)

    /**
     * Resolves a registered system by its descriptive [name].
     *
     * @param name The name identifier of the system.
     * @return The active [System] instance.
     */
    fun system(name: String): System = session.system(name)

    /**
     * Advances a specific system by invoking its update method with [delta] seconds.
     *
     * @param T The system type.
     * @param handle The typed handle of the system to update.
     * @param delta The frame delta time in seconds.
     */
    fun <T : System> update(handle: SceneSystemHandle<T>, delta: Float) {
        val system = system(handle)
        system.update(world, delta)
    }

    /**
     * Searches for an entity whose [Name] component matches [name].
     *
     * @param name The entity name to look up.
     * @return The matching [Entity] handle, or `null` if none found.
     */
    fun findEntity(name: String): Entity? {
        var result: Entity? = null
        world.queryEach(Name::class) { entity, n ->
            if (n.value == name) result = entity
        }
        return result
    }

    /** Returns a named scene entity, creating and naming it when the scene did not declare one. */
    fun findOrCreateEntity(name: String): Entity =
        findEntity(name) ?: world.create().also { world.add(it, Name(name)) }

    /**
     * Looks up an entity by [name], throwing an [IllegalStateException] if not found.
     *
     * @param name The entity name to resolve.
     * @return The resolved [Entity] handle.
     */
    fun requireEntity(name: String): Entity =
        findEntity(name) ?: error("Entity with name '$name' not found")

    /**
     * Finds the [Transform] component of an entity with the specified [name].
     *
     * @param name The entity name to look up.
     * @return The attached [Transform] component, or `null` if the entity or component is missing.
     */
    fun findTransform(name: String): Transform? =
        findEntity(name)?.let { world.get(it, Transform::class) }

    /**
     * Retrieves the [Transform] component of an entity with the specified [name], throwing if missing.
     *
     * @param name The entity name to look up.
     * @return The attached [Transform] component.
     */
    fun requireTransform(name: String): Transform = world.get(requireEntity(name), Transform::class)
        ?: error("Entity '$name' has no Transform component")

    /**
     * Finds the [Camera] component of an entity with the specified [name].
     *
     * @param name The entity name to look up.
     * @return The attached [Camera] component, or `null` if the entity or component is missing.
     */
    fun findCamera(name: String): Camera? = findEntity(name)?.let { world.get(it, Camera::class) }

    /**
     * Retrieves the [Camera] component of an entity with the specified [name], throwing if missing.
     *
     * @param name The entity name to look up.
     * @return The attached [Camera] component.
     */
    fun requireCamera(name: String): Camera = world.get(requireEntity(name), Camera::class)
        ?: error("Entity '$name' has no Camera component")

    private companion object {
        const val FRAME_TIME_HISTORY_SIZE = 30
        const val FRAME_SPREAD_HISTORY_SIZE = 240
        const val NANOS_PER_MS = 1_000_000f
    }
}

/**
 * The smallest an off-screen entity can be (bounds radius / distance from camera eye) and still be
 * drawn into shadow maps. Zero draws every caster that can reach a shadow map; on-screen entities
 * always cast shadows regardless of this threshold.
 */
var SceneAppLifecycleRuntime.minShadowCasterRatio: Float
    get() = session.schedule.renderSystem?.minShadowCasterRatio ?: spec.minShadowCasterRatio
    set(value) {
        spec.minShadowCasterRatio = value
        session.schedule.renderSystem?.minShadowCasterRatio = value
    }

/** The standard infrastructure trio every 3D scene needs -- transform resolution, the draw
 * pass, then debug wireframes (frustum/[com.awakekt.awake.scene.rendering
 * .components.MeshBounds] boxes) drawn over whatever [RenderSystem3D] just drew. See
 * [SceneAppSpec.infrastructureSystemsFactory]'s doc comment for why this lives here instead
 * of being wired through the authoring DSL. [DebugVisualizationSystem] is a no-op (draws
 * nothing extra) unless a scene adds a
 * [com.awakekt.awake.scene.rendering.debug.WorldDebugSettings] entity and
 * toggles it on -- every existing scene is unaffected by its presence here.
 *
 * When the app registers a [DebugRegistry] service, [DebugVisualizationSystem] also draws the
 * lines of every debug source it has on, in the same call as its own toggles, and a [DebugPanelSystem]
 * shows their rows in a panel on the canvas, made when the first source is on. */
fun SceneAppLifecycleRuntime.defaultInfrastructureSystems(
    viewportProvider: () -> RenderViewport? = { null },
    renderWorldProvider: (World) -> World = { it },
    isRealtimeProvider: () -> Boolean = { true },
    isDirtyProvider: () -> Boolean = { false },
): List<System> {
    // A game turns its debug sources on by registering its DebugRegistry as an app service.
    val debugRegistry = service(DebugRegistry::class)
    // `--debug=culling` colours each mesh's bounds by what culling decided. One probe for the
    // runtime, so building the systems again doesn't register the source twice.
    val cullingProbe = cullingProbe ?: debugRegistry?.takeIf { it.isOn(CullingDebugSource.ID) }?.let { registry ->
        CullingProbe().also { probe ->
            registry.register(CullingDebugSource(probe))
            this.cullingProbe = probe
        }
    }
    return listOf(
        SpriteClipSystem(isRealtimeProvider),
        // Ahead of TransformSystem, so canvas content a state change made is placed this frame.
        CanvasContentSystem(),
        // Ahead of TransformSystem too: canvas nodes have no world matrix anyone reads.
        CanvasNodeStaticSystem(),
        TransformSystem(),
        // After TransformSystem resolves world matrices and before RenderSystem3D collects sprite quads.
        Particle2DSystem(Transform2DPlacement(), isRealtimeProvider),
        RenderSystem3D(
            renderer,
            gpuDrawPreparer,
            features = listOf(spriteFeature, tilemapFeature, worldTextFeature, trailFeature),
            viewportProvider = viewportProvider,
            renderWorldProvider = renderWorldProvider,
            isRealtimeProvider = isRealtimeProvider,
            isDirtyProvider = isDirtyProvider,
        ).also {
            it.cullingProbe = cullingProbe
            it.minShadowCasterRatio = minShadowCasterRatio
        },
        // The sources' lines draw with the world's own debug lines, in one call.
        DebugVisualizationSystem(renderer, viewportProvider, debugRegistry ?: DebugRegistry.Off),
    ) + listOfNotNull(
        // Their rows show in a canvas panel that exists only while a source is on.
        debugRegistry?.let { DebugPanelSystem(it) },
    )
}

/**
 * Returns a provider for the pointer shape [game]'s UI asks for each frame, such as a text beam
 * over a text field or a resize arrow over a handle, for a desktop or browser host's `cursor`
 * parameter.
 *
 * Reads from the installed [SceneAppLifecycleRuntime], [SceneRouterRuntime], or
 * [ComposeAppRuntime]. Throws [IllegalStateException] when [game] installs none of them.
 */
fun pointerCursorOf(game: AwakeAppLifecycle): () -> PointerCursor =
    game.service(SceneAppLifecycleRuntime::class)?.let { runtime -> { runtime.cursor } }
        ?: game.service(SceneRouterRuntime::class)?.let { router -> { router.cursor } }
        ?: game.service(ComposeAppRuntime::class)?.let { compose -> { compose.cursor } }
        ?: error("No SceneAppLifecycleRuntime, SceneRouterRuntime, or ComposeAppRuntime is registered in this app.")

/**
 * Returns a provider for the custom cursor image to show this frame, or `null` to fall back to the
 * [pointerCursorOf] system shape, for a desktop or browser host's `cursorImage` parameter.
 *
 * The image is the hovered UI node's (`Modifier.pointerCursor(image)`) if one is hovered, else the
 * application's own `cursorImage`: [SceneAppLifecycleRuntime.effectiveCursorImage] from the
 * installed [SceneAppLifecycleRuntime], [SceneRouterRuntime], or [ComposeAppRuntime]. Throws
 * [IllegalStateException] when [game] installs none of them.
 */
fun pointerCursorImageOf(game: AwakeAppLifecycle): () -> CursorImage? =
    game.service(SceneAppLifecycleRuntime::class)?.let { runtime -> { runtime.effectiveCursorImage } }
        ?: game.service(SceneRouterRuntime::class)?.let { router -> { router.effectiveCursorImage } }
        ?: game.service(ComposeAppRuntime::class)?.let { compose -> { compose.effectiveCursorImage } }
        ?: error("No SceneAppLifecycleRuntime, SceneRouterRuntime, or ComposeAppRuntime is registered in this app.")

/**
 * Resolves a registered [SceneBridge] by its typed [SceneBridgeHandle] once the scene is ready.
 */
fun <T : SceneBridge> SceneAppLifecycleRuntime.bridge(handle: SceneBridgeHandle<T>): T =
    session.bridges.get(handle)

/**
 * Simulation time scale multiplier (`1f` = real time, `< 1f` = slow motion, `0f` = hitstop).
 * Systems implementing [com.awakekt.awake.ecs.UnscaledSystem] continue receiving raw unscaled
 * frame delta regardless of this scale.
 */
var SceneAppLifecycleRuntime.timeScale: Float
    get() = session.schedule.timeScale
    set(value) {
        require(value.isFinite() && value >= 0f) { "timeScale must be finite and >= 0, got $value" }
        session.schedule.timeScale = value
    }

/** The subjects of the frame work the app supplies, as an `AppError` names them. */
private const val UPDATE_BLOCK = "updateBlock"
private const val UI_BUILD = "ui"

private val log = Logger("scene.runtime")

/** These insets as the canvas's, the same dp from each edge. */
private fun DisplayInsets.toCanvasInsets(): CanvasInsets =
    if (this == DisplayInsets.None) CanvasInsets.None else CanvasInsets(left, top, right, bottom)

private fun SceneAppLifecycleRuntime.dispatchPreAdvanceUiInput(frame: AppFrame): FrameInput? {
    val hasSceneUi = spec.hasUi || (drawsSceneCanvas && world.family<CanvasElement>().size > 0)
    var dispatched: FrameInput? = null
    if (hasSceneUi && uiHostHolder.isInitialized()) {
        uiHost.density = frame.density
        uiHost.applyInsets(frame)
        val uiFrameInput = frame.input.toFrameInput(
            frame.viewportWidth.roundToInt(),
            frame.viewportHeight.roundToInt(),
            frame.delta,
        )
        uiOwnership = dispatchUiPointerInputGuarded(uiFrameInput)
        dispatched = uiFrameInput
    } else if (!hasSceneUi) {
        services.service(ComposeAppRuntime::class)?.let { composeRuntime ->
            uiOwnership = if (composeRuntime.lastFrame != null) {
                composeRuntime.dispatchPointerInput(frame)
            } else {
                composeRuntime.inputOwnership
            }
        }
    }
    return dispatched
}

@Suppress("TooGenericExceptionCaught")
private fun SceneAppLifecycleRuntime.dispatchUiPointerInputGuarded(uiFrameInput: FrameInput): InputOwnership = try {
    uiHost.dispatchPointerInput(uiFrameInput)
} catch (failure: Exception) {
    reportUiFailure(failure, "The UI input dispatch failed and is skipped until UI recovers: ${failure.message}")
    InputOwnership()
}

private fun SceneAppLifecycleRuntime.reportUiFailure(failure: Exception, message: String) {
    if (uiBuildFailing) return
    uiBuildFailing = true
    if (!reportError(AppErrorSource.System, failure, subject = UI_BUILD)) {
        uiBuildFailing = false
        throw failure
    }
    log.error(failure) { message }
}

private inline fun <T> timed(record: (Float) -> Unit, block: () -> T): T {
    val start = TimeSource.Monotonic.markNow()
    try {
        return block()
    } finally {
        record(start.elapsedNow().inWholeNanoseconds / 1_000_000f)
    }
}
