/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.project.runtime

import com.awakekt.awake.core.audio.AudioPlayerFactory
import com.awakekt.awake.core.io.AssetPath
import com.awakekt.awake.core.logging.Logger
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.InterpolatedSystem
import com.awakekt.awake.ecs.System
import com.awakekt.awake.ecs.UnscaledSystem
import com.awakekt.awake.ecs.World
import com.awakekt.awake.engine.platform.error.AppErrorSource
import com.awakekt.awake.engine.platform.error.childScope
import com.awakekt.awake.particles.Particle2DSystem
import com.awakekt.awake.project.GatedAssetSource
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.pipeline.CullMode
import com.awakekt.awake.scene.audio.AudioSource
import com.awakekt.awake.scene.audio.SceneAudioSource
import com.awakekt.awake.scene.authoring.infrastructure.gameplayInput
import com.awakekt.awake.scene.binding.Scene
import com.awakekt.awake.scene.binding.SceneComponentRegistry
import com.awakekt.awake.scene.binding.destroy
import com.awakekt.awake.scene.binding.instantiate
import com.awakekt.awake.scene.binding.renderableRequests
import com.awakekt.awake.scene.controls.GameplayInput
import com.awakekt.awake.scene.director.DirectorSystem
import com.awakekt.awake.scene.director.InputReplaySession
import com.awakekt.awake.scene.director.InputReplaySystem
import com.awakekt.awake.scene.director.SceneCameraDirector
import com.awakekt.awake.scene.director.StageSightlineProbe
import com.awakekt.awake.scene.director.WorldStageQuery
import com.awakekt.awake.scene.document.SceneNode
import com.awakekt.awake.scene.gltf.GltfAssetResolver
import com.awakekt.awake.scene.rendering.mesh.PbrMaterial
import com.awakekt.awake.scene.runtime.PlannedSystem
import com.awakekt.awake.scene.runtime.SceneAppLifecycleRuntime
import com.awakekt.awake.scene.runtime.SceneAssetResolver
import com.awakekt.awake.scene.runtime.SceneHostRole
import com.awakekt.awake.scene.runtime.SceneMeshLevels
import com.awakekt.awake.scene.runtime.SceneMeshLoad
import com.awakekt.awake.scene.runtime.SpawnedNode
import com.awakekt.awake.scene.runtime.attachRenderableComponents
import com.awakekt.awake.scene.runtime.prewarm
import com.awakekt.awake.scene.runtime.schedule.guardedFor
import com.awakekt.awake.scene.runtime.timeScale
import com.awakekt.awake.scene.scene2d.SortingLayers
import com.awakekt.awake.scene.scene2d.SpriteClipSystem
import com.awakekt.awake.scene.scene2d.SpriteLocomotionSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.reflect.KClass

/**
 * Plays [project]'s scenes in one app scene, one at a time, for [runProject]: the playing scene's
 * entities, its systems in [fixedSystems], [preAnimationSystems] and [frameSystems], and the
 * [SceneSwitch] that moves the project to another of its scenes.
 *
 * A request reads the next scene off the frame thread, in [LoadedProject.sceneLoads], in a child of the
 * scene session's scope, so disposing the session stops a load in flight. The scene that
 * asked plays on meanwhile, and the next takes its place at a safe point on the frame thread: the start
 * of a fixed step, or of the frame's own systems once the fixed steps have run. Nothing else in the
 * frame runs then, so no system sees the world change under it.
 *
 * The next scene is put in before the last one is taken out: its systems are built and its entities
 * made and drawn first, so a scene that fails there is taken out again and the last plays on. Then the
 * last one's systems close, its sounds stop, its spawned nodes despawn, its entities go with every
 * other entity the world held, and its physics world is destroyed.
 *
 * With a [SceneAppLifecycleRuntime.systemObserver] installed, each of the playing scene's systems is
 * reported under its plan name, and the three systems below are reported for the runner's own steps
 * around them (see [runMarked]).
 *
 * The runner's own steps run inside `project-fixed`, `project-pre-animation` and `project-frame`, which
 * the schedule guards as one system each, so they contain their failures themselves: a step that throws
 * must not end any of those systems, which would be skipped for the rest of the scene and stop the
 * project from switching at all. A failure reaches the app's `AppErrorHandler` once, and the runner is
 * able to switch again at once.
 * - **A switch that fails before the last scene is taken out** is reported as `AppErrorSource.SceneSwitch`,
 *   with the scene's path as its subject and a retry that asks for it again, and the last scene plays on.
 * - **A switch that fails after** has no last scene to go back to, so the next one is the scene that
 *   plays. The teardown runs every step even when one throws, so none of the old scene stays in the
 *   world; the failure is reported in the same way, once the new scene is committed and set up.
 * - **A failure of the switch's own bookkeeping** is reported the same way, and the playing scene's
 *   systems still run that step.
 * - **Attaching the models of spawned nodes** is treated as a system: its failure is reported once as
 *   `AppErrorSource.System` with the subject `SpawnedModels`, and the attaching is skipped until the next
 *   scene. The scene's systems run that frame regardless.
 *
 * With no handler registered each failure is thrown, as before.
 *
 * Every step of a request is published as [state], on the frame thread: the load's progress is handed
 * over from the loading coroutine and applied at the same safe points, so the state never changes
 * under a system's update.
 */
// TooManyFunctions: the steps of a switch, each small so that its failure is contained where it can be told apart.
@Suppress("TooManyFunctions")
internal class ProjectSceneRunner(
    private val project: LoadedProject,
    private val disabledSystems: Set<String> = emptySet(),
    private val hostRole: SceneHostRole = SceneHostRole.Full,
    private val directorOverride: DirectorRuntimeOverride? = null,
    private val retainSceneDocument: Boolean = false,
) : SceneSwitch,
    SceneSwitchStatus {
    /** Resolves the playing scene's glTF models for the app's asset library, whichever scene plays. */
    val models = PlayingModels(project.models)

    /** Carries out a switch that has loaded, then runs the playing scene's fixed systems. */
    val fixedSystems: InterpolatedSystem = FixedSystems()

    /**
     * Carries out a switch that has loaded, gives spawned nodes their models, and runs the playing
     * scene's pre-animation systems before world matrices are propagated.
     */
    val preAnimationSystems: System = PreAnimationSystems()

    /** Carries out a switch that has loaded, then gives spawned nodes their models and runs the frame systems. */
    val frameSystems: System = FrameSystems()

    private val status = SwitchStatePublisher()
    override val state: StateFlow<SceneSwitchState> get() = status.state

    private lateinit var runtime: SceneAppLifecycleRuntime

    // The manifest's, checked when the project loaded, so each layer is named once.
    private val sortingLayers = SortingLayers(project.manifest.sortingLayers)
    private var systems: SceneSystemSet? = null

    // The playing scene's plan names for the app's system observer; built once an observer is installed.
    private var marks: ProjectSystemMarks? = null

    private fun marksFor(set: SceneSystemSet): ProjectSystemMarks =
        marks?.takeIf { it.set === set } ?: ProjectSystemMarks(set).also { marks = it }

    /** What the playing scene planned, in run order; empty between scenes. */
    fun plannedSystems(): List<PlannedSystem> = systems?.planned.orEmpty()
    private var instance: Scene? = null

    // The playing scene's clips and particle images, shared by its systems and the runtime's prewarms;
    // closed with its systems.
    private var playLoads: PlayedSceneLoads? = null

    // The platform's player, opened for the first scene with sound and kept for the ones after it rather
    // than opened again: a browser starts a page's sound only from a tap, which a switch is not. Closed
    // with the app's scene.
    private val audio = lazy { AudioPlayerFactory.create() }

    // A child of the session's scope, made by the first request: the runtime is bound by then.
    private var loads: CoroutineScope? = null
    private val finished = Channel<FinishedLoad>(Channel.UNLIMITED)

    // Read and written on the frame thread only.
    private var loadingPath: String? = null
    private var loading: Job? = null
    private var requests = 0
    private var stopped = false
    private var spawnedModelsFailed = false
    private var frameOpen = false

    private val replaySession: InputReplaySession? = directorOverride?.inputTake?.let { take ->
        InputReplaySession(take).also { directorOverride.activeReplaySession = it }
    }
    private val input: () -> GameplayInput = { replaySession?.currentGameplayInput() ?: runtime.gameplayInput() }
    private val spawner: (SceneNode) -> SpawnedNode = { node -> runtime.spawn(project, node) }

    init {
        project.played = true
    }

    /** Runs in [runtime]'s schedule: what its fixed-step system factory calls, before the scene populates. */
    fun bind(runtime: SceneAppLifecycleRuntime): InterpolatedSystem {
        this.runtime = runtime
        return fixedSystems
    }

    /** Plays the project's entry scene, as the runtime's scene populates. */
    fun start() {
        val scene = project.playing
        val sceneLoads = loadsFor(scene)
        systems = runCatching { systemsFor(scene, sceneLoads) }.onFailure { sceneLoads.close() }.getOrThrow()
        playLoads = sceneLoads
        instance = runtime.instantiate(scene, project.componentRegistry)
        scene.releasePreloadHolds()
        if (!retainSceneDocument) scene.releaseDocumentAfterInstantiation()
        begin()
        // A gated entry scene: the placeholder plays, and the real entry loads once the gate opens.
        project.pendingEntryScene?.let { entry ->
            project.pendingEntryScene = null
            request(entry)
        }
    }

    override fun request(path: String) {
        if (stopped || path == loadingPath) return
        loading?.cancel()
        val number = ++requests
        loadingPath = path
        status.requested(path)
        val scope = loads ?: runtime.session.coroutineScope.childScope(project.sceneLoads).also { loads = it }
        loading = scope.launch {
            val report = ProgressReporter { status.report(number, it) }
            project.awaitContent(path) { waiting -> status.reportWaiting(number, path, waiting) }
            val result = project.readScene(path, report::report)
            // A load that finishes as the scene stops has nothing left to play it.
            if (finished.trySend(FinishedLoad(number, path, result)).isFailure) result.getOrNull()?.close()
        }
    }

    /** Stops playing when the app's scene stops: the systems close, and what still loads is dropped. */
    fun stop() {
        if (stopped) return
        stopped = true
        frameOpen = false
        status.stopped()
        systems?.close()
        systems = null
        marks = null
        playLoads = null
        instance = null
        models.target = GltfAssetResolver()
        if (audio.isInitialized()) audio.value.dispose()
        loads?.cancel()
        loads = null
        loading = null
        loadingPath = null
        finished.close()
        while (true) {
            val load = finished.tryReceive().getOrNull() ?: break
            load.result.getOrNull()?.close()
        }
        project.spawnedModels.close()
    }

    /**
     * At a safe point: plays the scene the current request loaded, or logs why it can't. A failure that
     * the switch's steps do not contain themselves is reported here, so the step never ends the system
     * that called it; with no handler registered it is thrown.
     */
    // TooGenericExceptionCaught: whatever carrying out a switch throws must leave the system able to run, and to switch again.
    @Suppress("TooGenericExceptionCaught")
    private fun carryOut() {
        val path = loadingPath ?: return
        try {
            status.applyProgress(requests)
            playFinishedLoad()
        } catch (failure: Exception) {
            status.failed(path, failure)
            report(failure, path)
        }
    }

    private fun playFinishedLoad() {
        var load = finished.tryReceive().getOrNull()
        while (load != null && load.number != requests) {
            // Replaced by a later request before it finished.
            load.result.getOrNull()?.close()
            load = finished.tryReceive().getOrNull()
        }
        if (load == null) return
        loadingPath = null
        loading = null
        load.result.fold(
            onSuccess = { next ->
                status.loaded(load.path)
                switchTo(next)
            },
            onFailure = { failure ->
                status.failed(load.path, failure)
                refuse(runtime, load.path, project.playing.path, failure) { request(load.path) }
            },
        )
    }

    /** Logs a failure to play [path] and hands it to the app's handler with a retry, or throws it when there is none. */
    private fun report(failure: Exception, path: String) {
        log.error(failure) { "Switching to $path failed: ${failure.message}" }
        if (!runtime.reportError(AppErrorSource.SceneSwitch, failure, retry = { request(path) }, subject = path)) throw failure
    }

    // TooGenericExceptionCaught: a scene that fails as it is put in, whatever the reason, must leave the playing one running.
    @Suppress("TooGenericExceptionCaught")
    private fun switchTo(next: ProjectScene) {
        val world = runtime.world
        val leaving = project.playing
        val before = world.liveEntities()
        models.target = next.models
        var nextSystems: SceneSystemSet? = null
        var nextInstance: Scene? = null
        val nextLoads = loadsFor(next)
        try {
            nextSystems = systemsFor(next, nextLoads)
            nextInstance = runtime.instantiate(next, project.componentRegistry)
        } catch (failure: Exception) {
            // The systems close the loads they were built with.
            nextSystems?.close() ?: nextLoads.close()
            world.destroyAllBut(before)
            models.target = leaving.models
            next.close()
            status.failed(next.path, failure)
            refuse(runtime, next.path, leaving.path, failure) { request(next.path) }
            return
        }
        // From here the next scene is in the world and the last is on its way out, so there is no going
        // back: the next scene plays whatever the teardown or the setup does, and a failure is reported
        // once it does.
        val teardownFailure = leave(world, leaving, before)
        project.playing = next
        next.releasePreloadHolds()
        if (!retainSceneDocument) next.releaseDocumentAfterInstantiation()
        systems = nextSystems
        playLoads = nextLoads
        instance = nextInstance
        spawnedModelsFailed = false
        var setupFailure: Exception? = null
        try {
            begin()
        } catch (failure: Exception) {
            setupFailure = failure
        }
        status.swapped(next.path)
        teardownFailure?.let { report(it, next.path) }
        setupFailure?.let { report(it, next.path) }
    }

    /**
     * Closes [leaving]: its systems, sounds, spawned nodes, every entity [before] held, and its physics
     * world. Each step runs even when an earlier one threw, so that none of the scene stays behind in the
     * world; the first failure is returned, with the others suppressed in it, and null when none threw.
     */
    // TooGenericExceptionCaught: a step of the teardown that throws must not keep the others from running.
    @Suppress("TooGenericExceptionCaught")
    private fun leave(world: World, leaving: ProjectScene, before: List<Entity>): Exception? {
        var failed: Exception? = null
        fun step(block: () -> Unit) {
            try {
                block()
            } catch (failure: Exception) {
                failed?.addSuppressed(failure) ?: run { failed = failure }
            }
        }
        val closing = systems
        systems = null
        marks = null
        playLoads = null
        step { closing?.close() }
        step {
            world.queryEach(AudioSource::class) { _, source -> source.stop() }
            if (audio.isInitialized()) audio.value.stopMusic()
        }
        step { leaving.despawnAll() }
        val released = instance
        instance = null
        step {
            released?.let { scene ->
                runtime.release(scene)
                scene.destroy()
            }
        }
        // What else joined the scene: a fallback camera, what its systems made, what the host added.
        step { before.forEach { if (world.isAlive(it)) world.destroy(it) } }
        // Frees the images its UI asked for by path, with its canvas's.
        step { runtime.canvasImages = emptyMap() }
        step { leaving.close() }
        return failed
    }

    /**
     * What every scene does once its entities are in: its canvas images, which its UI's images by path
     * start from, fonts and strings, its camera and its skinned clips.
     */
    private fun begin() {
        playLoads?.register(runtime.requireAssetLibrary())
        // Before the canvas images, which start the scene's own image cache over these files.
        runtime.assetSource = project.files
        runtime.canvasImages = project.content[CoreSceneContent.CanvasImages].orEmpty()
        runtime.canvasFonts = project.content[CoreSceneContent.CanvasFonts].orEmpty()
        runtime.canvasStrings = project.strings
        runtime.sortingLayers = sortingLayers
        activatePrimaryCamera(runtime.world)
        runtime.startSkinnedAnimations(project.models)
    }

    /**
     * Gives the nodes spawned since the last frame their models, once those have loaded. A failure is
     * reported once per scene (avoiding error-handler storms) while still allowing subsequent frames to
     * attach newly loaded models; with no handler registered it is thrown.
     */
    // TooGenericExceptionCaught: whatever attaching a model throws must not end the frame systems.
    @Suppress("TooGenericExceptionCaught")
    private fun attachSpawnedModels() {
        try {
            project.spawnedModels.attachLoaded(runtime)
        } catch (failure: Exception) {
            if (!spawnedModelsFailed) {
                // Before the handler runs, so a handler that steps the frame again does not report it twice.
                spawnedModelsFailed = true
                if (!runtime.reportError(AppErrorSource.System, failure, subject = SPAWNED_MODELS)) {
                    spawnedModelsFailed = false
                    throw failure
                }
            }
            log.error(failure) { "Attaching spawned models failed: ${failure.message}" }
        }
    }

    /**
     * The systems [scene] runs in the app's world, less what the app's infrastructure already runs over
     * it: `defaultInfrastructureSystems` advances sprite clips, and a second clip system would advance
     * them twice a frame.
     */
    private fun systemsFor(scene: ProjectScene, sceneLoads: PlayedSceneLoads): SceneSystemSet {
        val hostRuns = buildSet {
            if (runtime.hasInfrastructureSystem(SpriteLocomotionSystem::class)) add(SPRITE_LOCOMOTION_SYSTEM)
            if (runtime.hasInfrastructureSystem(SpriteClipSystem::class)) add(SPRITE_CLIPS_SYSTEM)
            if (runtime.hasInfrastructureSystem(Particle2DSystem::class)) add(PARTICLES_2D_SYSTEM)
        }
        val hostServices = services(scene, sceneLoads)
        val built = sceneSystemSetFor(scene.document, hostServices, project.capabilities, disabledSystems, hostRuns)

        val extraFixed = buildList {
            replaySession?.let { add(InputReplaySystem(it)) }
        }
        val extraFrame = buildList {
            if (directorOverride != null) {
                val clips = buildMap {
                    hostServices.content[CoreSceneContent.AudioClips]?.let(::putAll)
                    putAll(directorOverride.extraAudioClips)
                }
                val probes = SceneCameraCollisionProbes(
                    hostServices.physics,
                    hostServices.content[StreamedTerrainFeature.Terrain]?.terrain?.heights,
                )
                val sightline = hostServices.physics?.let { physics ->
                    PhysicsStageSightlineProbe(physics, built.fixed.filterIsInstance<com.awakekt.awake.scene.physics.PhysicsSystem>().firstOrNull())
                } ?: StageSightlineProbe.None
                val dirSystem = DirectorSystem(
                    stageQuery = WorldStageQuery(collisionProbes = probes, sightlineProbe = sightline),
                    audioPlayer = directorOverride.audioPlayer ?: hostServices.audio,
                    audioClips = clips,
                    overrideScript = directorOverride.script,
                    loopOverride = directorOverride.loop,
                    aspectRatioProvider = directorOverride.aspectRatioProvider,
                    onTimeScaleChanged = { runtime.timeScale = it },
                    onHudVisibilityChanged = { runtime.drawsSceneCanvas = it },
                )
                directorOverride.activeDirectorSystem = dirSystem
                add(dirSystem)
            }
        }

        // Each system guarded, so one that throws is reported to the app's error handler and skipped, not
        // the frame. Built once per scene; the guard adds no allocation to a frame. The set still closes the systems themselves.
        return SceneSystemSet(
            (extraFixed + built.fixed).map { it.guardedFor(runtime) },
            (built.frame + extraFrame).map { it.guardedFor(runtime) },
            {
                extraFrame.filterIsInstance<AutoCloseable>().forEach(AutoCloseable::close)
                built.close()
                sceneLoads.close()
            },
            built.preAnimation.map { it.guardedFor(runtime) },
            built.planned,
            built.physics,
        )
    }

    private fun loadsFor(scene: ProjectScene) = PlayedSceneLoads(project.files, scene.content, runtime.session.coroutineScope)

    private fun services(scene: ProjectScene, sceneLoads: PlayedSceneLoads): SceneHostServices {
        val content = scene.content + sceneLoads.content
        val base = SceneHostServices(input = input, renderer = runtime.renderer, physics = scene.physics, content = content)
            .withHostRole(hostRole)
            .withSpawner(spawner)
            .withPrewarmer(runtime::prewarm, runtime::prewarm)
            .withFixedStep(runtime.fixedStep)
            .withSceneSwitch(this)
            .withSceneSwitchStatus(this)
            .withCoroutineScope(runtime.session.coroutineScope)
            .provide(
                DirectorHostHooks::class,
                DirectorHostHooks(
                    onTimeScaleChanged = { runtime.timeScale = it },
                    onHudVisibilityChanged = { runtime.drawsSceneCanvas = it },
                ),
            )
        val audioPlayer = directorOverride?.audioPlayer
            ?: if (scene.document.uses(SceneAudioSource::class) || scene.document.uses(SceneCameraDirector::class)) audio.value else null
        return if (audioPlayer != null) base.withAudio(audioPlayer) else base
    }

    private inner class FixedSystems : InterpolatedSystem {
        override fun update(world: World, delta: Float) {
            carryOut()
            val set = systems ?: return
            val observer = runtime.systemObserver
            runMarked(set.fixed, observer?.let { marksFor(set).fixed }, observer, PROJECT_FIXED_SYSTEMS, world, delta)
        }

        override fun interpolate(world: World, alpha: Float) {
            systems?.interpolate(world, alpha)
        }
    }

    private inner class PreAnimationSystems : System {
        override fun update(world: World, delta: Float) {
            frameOpen = false
            status.frameStarted()
            project.spawnedModels.beginFrame()
            carryOut()
            attachSpawnedModels()
            val set = systems
            if (set != null) {
                val observer = runtime.systemObserver
                runMarked(set.preAnimation, observer?.let { marksFor(set).preAnimation }, observer, PROJECT_PRE_ANIMATION_SYSTEMS, world, delta)
            }
            frameOpen = true
        }
    }

    private inner class FrameSystems : UnscaledSystem {
        override fun update(world: World, delta: Float) {
            if (!frameOpen) {
                status.frameStarted()
                project.spawnedModels.beginFrame()
                carryOut()
            }
            frameOpen = false
            attachSpawnedModels()
            val set = systems
            if (set != null) {
                val observer = runtime.systemObserver
                val simDelta = delta * runtime.timeScale.coerceAtLeast(0f)
                runMarked(set.frame, observer?.let { marksFor(set).frame }, observer, PROJECT_FRAME_SYSTEMS, world, simDelta, unscaledDelta = delta)
            }
            status.frameEnded()
        }
    }

    private class FinishedLoad(val number: Int, val path: String, val result: Result<ProjectScene>)
}

/** The glTF models of whichever scene plays, for the app's asset library, which outlives a switch. */
@Suppress("TooManyFunctions") // Delegates each SceneAssetResolver hook to the active scene's resolver.
internal class PlayingModels(var target: GltfAssetResolver) : SceneAssetResolver {
    override fun canResolveMesh(name: String): Boolean = target.canResolveMesh(name)

    override fun createMesh(runtime: SceneAppLifecycleRuntime, name: String): Mesh? = target.createMesh(runtime, name)

    override fun canResolveMaterial(name: String): Boolean = target.canResolveMaterial(name)

    override fun createMaterial(runtime: SceneAppLifecycleRuntime, name: String): Material? = target.createMaterial(runtime, name)

    override fun sharedMaterialKey(name: String): String? = target.sharedMaterialKey(name)

    override fun onMaterialReused(name: String) = target.onMaterialReused(name)

    override fun materialDefaults(name: String): PbrMaterial? = target.materialDefaults(name)

    override fun materialDefaults(mesh: String, material: String): PbrMaterial? = target.materialDefaults(mesh, material)

    override fun defaultCullMode(mesh: String, material: String): CullMode? = target.defaultCullMode(mesh, material)

    override fun meshLevels(name: String): SceneMeshLevels? = target.meshLevels(name)

    override fun loadMesh(name: String, scope: CoroutineScope): SceneMeshLoad? = target.loadMesh(name, scope)

    override fun loadMaterial(name: String, scope: CoroutineScope): SceneMeshLoad? = target.loadMaterial(name, scope)

    override fun trimMemory() = target.trimMemory()
}

/**
 * Waits, telling [onWaiting], while the project's files gate the scene at [path], as a
 * [com.awakekt.awake.project.LayeredAssetSource] gates a protected scene until the app attaches the protected source.
 */
private suspend fun LoadedProject.awaitContent(path: String, onWaiting: (Boolean) -> Unit) {
    val gated = files as? GatedAssetSource ?: return
    val asset = AssetPath(path)
    if (!gated.isGated(asset)) return
    onWaiting(true)
    gated.awaitOpen(asset)
    onWaiting(false)
}

/** The scene at [path], or why it can't be played. Cancelling the load throws, as cancelling does. */
@Suppress("TooGenericExceptionCaught") // An asset source, a decoder or a capability reports a bad file in its own type.
private suspend fun LoadedProject.readScene(path: String, onProgress: (Float) -> Unit): Result<ProjectScene> = try {
    Result.success(loadScene(path, onProgress))
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}

/**
 * Makes [scene]'s entities, attaching their components with [registry] or the global ones, and their
 * renderers. When a renderer can't be made, the holds the others took in the asset library are given
 * back before it throws; its entities stay for the caller to take out.
 */
private fun SceneAppLifecycleRuntime.instantiate(scene: ProjectScene, registry: SceneComponentRegistry?): Scene {
    val made = scene.document.instantiate(world, registry ?: SceneComponentRegistry())
    var drawn = false
    try {
        made.attachRenderableComponents { request -> spec.renderableFactory(this, request) }
        drawn = true
    } finally {
        if (!drawn) release(made)
    }
    return made
}

/** Gives back the holds [scene]'s renderers took in the asset library. */
private fun SceneAppLifecycleRuntime.release(scene: Scene) {
    val library = requireAssetLibrary()
    scene.renderableRequests.forEach(library::releaseRenderable)
}

/** Destroys every live entity [kept] doesn't hold: what a scene that failed to go in left behind. */
private fun World.destroyAllBut(kept: List<Entity>) {
    val keep = kept.toHashSet()
    liveEntities().filter { it !in keep }.forEach(::destroy)
}

/** Every live entity, copied: the world's own list changes as entities come and go. */
@Suppress("SpreadOperator") // An empty array, once per switch.
private fun World.liveEntities(): List<Entity> = query(*NO_COMPONENTS).toList()

/** A query naming no component types, which matches every live entity. */
private val NO_COMPONENTS = emptyArray<KClass<out Any>>()

/**
 * Logs that the scene at [path] can't be played, so the one at [playing] plays on, and hands the failure to
 * the app's error handler, if it registered one, with [retry] to ask for [path] again.
 */
private fun refuse(runtime: SceneAppLifecycleRuntime, path: String, playing: String, failure: Throwable, retry: () -> Unit) {
    log.error(failure) { "Can't play $path, so $playing plays on: ${failure.message}" }
    runtime.reportError(AppErrorSource.SceneSwitch, failure, retry = retry, subject = path)
}

private const val SPAWNED_MODELS = "SpawnedModels"

private val log = Logger("project.scenes")
