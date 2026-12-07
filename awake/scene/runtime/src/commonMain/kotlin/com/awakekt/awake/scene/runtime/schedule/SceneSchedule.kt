/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime.schedule

import com.awakekt.awake.core.host.FixedTimestepLoop
import com.awakekt.awake.ecs.InterpolatedSystem
import com.awakekt.awake.ecs.System
import com.awakekt.awake.ecs.UnscaledSystem
import com.awakekt.awake.ecs.World
import com.awakekt.awake.scene.core.transform.TransformSystem
import com.awakekt.awake.scene.rendering.RenderSystem3D
import com.awakekt.awake.scene.runtime.PlannedSystem
import com.awakekt.awake.scene.runtime.SceneAppLifecycleRuntime
import com.awakekt.awake.scene.runtime.SceneAppSpec
import com.awakekt.awake.scene.runtime.SceneSystemHandle
import com.awakekt.awake.scene.runtime.SceneSystemPhase
import com.awakekt.awake.scene.runtime.requireKnownSystemNames
import kotlin.reflect.KClass
import kotlin.time.TimeSource

/**
 * Owns one scene's ECS execution order.
 *
 * Systems retain their feature ownership; this type only assigns them to fixed, pre-animation,
 * frame, or standard infrastructure stages. It deliberately has no UI, renderer staging, document,
 * or app lifecycle responsibilities.
 */
class SceneSchedule private constructor(
    private val spec: SceneAppSpec?,
    maxFixedStepsPerFrame: Int,
    private val closeSystemsOnDispose: Boolean,
) : AutoCloseable {
    internal constructor(spec: SceneAppSpec) : this(
        spec = spec,
        maxFixedStepsPerFrame = spec.maxFixedStepsPerFrame,
        closeSystemsOnDispose = false,
    )

    internal constructor(
        entries: List<StandaloneEntry>,
        infrastructure: List<Pair<String, System>>,
        maxFixedStepsPerFrame: Int = FixedTimestepLoop.DEFAULT_MAX_STEPS_PER_FRAME,
    ) : this(
        spec = null,
        maxFixedStepsPerFrame = maxFixedStepsPerFrame,
        closeSystemsOnDispose = true,
    ) {
        planned = listOf(SceneSystemPhase.Fixed, SceneSystemPhase.PreAnimation, SceneSystemPhase.Frame).flatMap { phase ->
            entries.filter { it.phase == phase }.map { PlannedSystem(it.name, phase) }
        }
        infrastructureSystems = infrastructure.map { it.second }
        guardedInfrastructure = infrastructureSystems
        infrastructureNames = infrastructure.map { "infrastructure:${it.first}" }
        infrastructureInitialized = true
        for (index in entries.indices) {
            val entry = entries[index]
            ownedSystems += entry.system
            when (entry.phase) {
                SceneSystemPhase.Fixed -> {
                    fixedSystems += entry.system
                    fixedNames += entry.name
                    if (entry.system is InterpolatedSystem) {
                        interpolatedSystems += entry.system
                        interpolatedNames += "${entry.name}.interpolate"
                    }
                }
                SceneSystemPhase.PreAnimation -> {
                    preAnimationSystems += entry.system
                    preAnimationNames += entry.name
                }
                SceneSystemPhase.Frame -> {
                    frameSystems += entry.system
                    frameNames += entry.name
                }
            }
        }
        for (index in infrastructureSystems.indices) {
            ownedSystems += infrastructureSystems[index]
        }
        val transformIndex = infrastructureSystems.indexOfFirst { it is TransformSystem }
        preFrameTransform = when {
            transformIndex >= 0 -> if (frameSystems.isNotEmpty()) guardedInfrastructure[transformIndex] else null
            preAnimationSystems.isNotEmpty() -> TransformSystem()
            else -> null
        }
    }

    internal data class StandaloneEntry(
        val phase: SceneSystemPhase,
        val name: String,
        val system: System,
    )

    /**
     * The scene's fixed-step loop, capped at [SceneAppSpec.maxFixedStepsPerFrame] steps a frame. The
     * runtime gives it to systems as its [com.awakekt.awake.core.host.FixedStepReport].
     */
    internal val fixedTimestepLoop = FixedTimestepLoop(maxStepsPerFrame = maxFixedStepsPerFrame)
    private val registeredSystems = linkedMapOf<SceneSystemHandle<out System>, System>()
    private val ownedSystems = mutableListOf<System>()
    private val fixedSystems = mutableListOf<System>()

    /**
     * The subset of [fixedSystems] that can show a partly-elapsed step.
     *
     * Held separately rather than filtered per frame: this runs once per rendered frame and a
     * filter over every system would allocate at exactly that rate.
     */
    private val interpolatedSystems = mutableListOf<InterpolatedSystem>()
    private val preAnimationSystems = mutableListOf<System>()
    private val frameSystems = mutableListOf<System>()
    private var infrastructureSystems: List<System> = emptyList()
    private var infrastructureInitialized = false

    // What runs each frame: the systems above, each guarded so one that throws is reported to the app's
    // error handler and skipped (see guardedFor). Built once; the lists above keep the systems themselves.
    private var guardedInfrastructure: List<System> = emptyList()
    private var preFrameTransform: System? = null

    // Each system's name for [observer], in step with the list it runs from; built once.
    private val fixedNames = mutableListOf<String>()
    private val interpolatedNames = mutableListOf<String>()
    private val preAnimationNames = mutableListOf<String>()
    private val frameNames = mutableListOf<String>()
    private var infrastructureNames: List<String> = emptyList()

    /** Told around each system run, when installed; see [SceneSystemObserver]. Null calls nothing. */
    internal var observer: SceneSystemObserver? = null

    /** The name [observer] was last told began and has not yet ended, or null between systems. */
    internal var openMark: String? = null
        private set

    /** Whether [advance] splits its time into [gameMs] and [renderMs]. Off, it reads no clock. */
    internal var timed = false

    /** Simulation time multiplier (`1f` normal, `< 1f` slow motion, `0f` hitstop); [UnscaledSystem]s ignore this. */
    internal var timeScale: Float = 1f

    private var gameNanos = 0L
    private var renderNanos = 0L

    /**
     * Fixed, pre-animation, and frame systems, interpolation included, in the last *completed*
     * [advance]. A system reading this mid-advance, such as a frame-time logger, sees the previous
     * frame whole rather than this one half-counted.
     */
    internal var gameMs: Float = 0f
        private set

    /** Infrastructure systems -- transforms, scene extraction, recording and present -- likewise. */
    internal var renderMs: Float = 0f
        private set

    /**
     * The systems the spec registered and did not disable, in the order they run: fixed, then
     * pre-animation, then frame. Infrastructure systems are not listed.
     */
    internal var planned: List<PlannedSystem> = emptyList()
        private set

    internal fun initialize(runtime: SceneAppLifecycleRuntime) {
        val sceneSpec = checkNotNull(spec) { "Standalone SceneSchedule does not use initialize(runtime)." }
        requireKnownSystemNames(sceneSpec.disabledSystems, sceneSpec.systems.map { it.handle.name }, "the scene app")
        val kept = sceneSpec.systems.filter { it.handle.name !in sceneSpec.disabledSystems && sceneSpec.hostRole.runs(it.role) }
        planned = listOf(SceneSystemPhase.Fixed, SceneSystemPhase.PreAnimation, SceneSystemPhase.Frame).flatMap { phase ->
            kept.filter { it.phase == phase }.map { PlannedSystem(it.handle.name, phase, it.role) }
        }
        infrastructureSystems = sceneSpec.infrastructureSystemsFactory(runtime)
        infrastructureInitialized = true
        guardedInfrastructure = infrastructureSystems.map { it.guardedFor(runtime) }
        infrastructureNames = infrastructureSystems.map { "infrastructure:${it::class.simpleName ?: it}" }
        kept.forEach { registration ->
            val system = registration.factory(runtime)
            registeredSystems[registration.handle] = system
            val guarded = system.guardedFor(runtime)
            val name = registration.handle.name
            when (registration.phase) {
                SceneSystemPhase.Fixed -> {
                    fixedSystems += guarded
                    fixedNames += name
                    if (guarded is InterpolatedSystem) {
                        interpolatedSystems += guarded
                        interpolatedNames += "$name.interpolate"
                    }
                }
                SceneSystemPhase.PreAnimation -> {
                    preAnimationSystems += guarded
                    preAnimationNames += name
                }
                SceneSystemPhase.Frame -> {
                    frameSystems += guarded
                    frameNames += name
                }
            }
        }
        val transformIndex = infrastructureSystems.indexOfFirst { it is TransformSystem }
        preFrameTransform = when {
            transformIndex >= 0 -> if (frameSystems.isNotEmpty()) guardedInfrastructure[transformIndex] else null
            preAnimationSystems.isNotEmpty() -> TransformSystem().guardedFor(runtime)
            else -> null
        }
    }

    internal fun synchronize(world: World) {
        runFrame(world, 0f, 0f)
    }

    /**
     * Steps all scheduled phases against [world] by [delta] seconds.
     *
     * Runs fixed-timestep systems, interpolates any [InterpolatedSystem]s, then runs pre-animation,
     * frame, and infrastructure stages in order.
     */
    fun update(world: World, delta: Float) {
        advance(world, delta) {}
    }

    internal fun advance(
        world: World,
        delta: Float,
        fixedUpdate: (Float) -> Unit,
    ) {
        gameNanos = 0L
        renderNanos = 0L
        val simDelta = delta * timeScale.coerceAtLeast(0f)
        fixedTimestepLoop.advance(
            frameDelta = simDelta,
            fixedUpdate = { step ->
                gameNanos += timed(timed) {
                    runAll(fixedSystems, fixedNames, world, step, step)
                    observed(SceneSystemObserver.APP_UPDATE) { fixedUpdate(step) }
                }
            },
            render = { alpha ->
                // Before the frame systems, because they are what reads a Transform to draw it:
                // interpolating after them would show the blend one frame late.
                gameNanos += timed(timed) {
                    for (index in interpolatedSystems.indices) {
                        observed(interpolatedNames[index]) { interpolatedSystems[index].interpolate(world, alpha) }
                    }
                }
                runFrame(world, simDelta, delta)
            },
        )
        gameMs = gameNanos / NANOS_PER_MS
        renderMs = renderNanos / NANOS_PER_MS
    }

    // Safe: SceneSystemHandle<T> is the key used when the system was registered via
    // `register(handle, system)`, so the stored value is always the same T the caller holds.
    @Suppress("UNCHECKED_CAST")
    internal fun <T : System> system(handle: SceneSystemHandle<T>): T =
        registeredSystems[handle] as? T ?: error("System ${handle.name} not found")

    internal fun system(name: String): System =
        registeredSystems.entries.firstOrNull { it.key.name == name }?.value
            ?: error("System $name not found")

    /** Whether the infrastructure has a system of [type]; false before [initialize]. */
    internal fun runsInfrastructure(type: KClass<out System>): Boolean =
        infrastructureInitialized && infrastructureSystems.any { type.isInstance(it) }

    /** The infrastructure's scene renderer, or null before [initialize] or when it has none. */
    internal val renderSystem: RenderSystem3D?
        get() = if (infrastructureInitialized) {
            infrastructureSystems.firstNotNullOfOrNull { it as? RenderSystem3D }
        } else {
            null
        }

    /**
     * Disposes this schedule, closing any owned [AutoCloseable] systems in reverse registration
     * order and clearing all scheduled stages. Idempotent when called more than once.
     */
    override fun close() {
        val failure = if (closeSystemsOnDispose) closeSystemsReversed(ownedSystems) else null
        ownedSystems.clear()
        registeredSystems.clear()
        fixedSystems.clear()
        interpolatedSystems.clear()
        preAnimationSystems.clear()
        frameSystems.clear()
        fixedNames.clear()
        interpolatedNames.clear()
        preAnimationNames.clear()
        frameNames.clear()
        infrastructureNames = emptyList()
        infrastructureSystems = emptyList()
        infrastructureInitialized = false
        guardedInfrastructure = emptyList()
        preFrameTransform = null
        failure?.let { throw it }
    }

    private fun runFrame(world: World, simDelta: Float, unscaledDelta: Float) {
        gameNanos += timed(timed) { runAll(preAnimationSystems, preAnimationNames, world, simDelta, unscaledDelta) }
        renderNanos += timed(timed) {
            preFrameTransform?.let { transforms -> observed(PRE_FRAME_TRANSFORMS) { transforms.update(world, simDelta) } }
        }
        gameNanos += timed(timed) { runAll(frameSystems, frameNames, world, simDelta, unscaledDelta) }
        renderNanos += timed(timed) { runAll(guardedInfrastructure, infrastructureNames, world, simDelta, unscaledDelta) }
    }

    private fun runAll(systems: List<System>, names: List<String>, world: World, simDelta: Float, unscaledDelta: Float) {
        for (index in systems.indices) {
            val system = systems[index]
            val step = if (system is UnscaledSystem) unscaledDelta else simDelta
            observed(names[index]) { system.update(world, step) }
        }
    }

    /** Runs [block] between [observer]'s marks for [name], or bare when none is installed. */
    private inline fun observed(name: String, block: () -> Unit) {
        val observer = observer
        if (observer == null) {
            block()
            return
        }
        observer.before(name)
        openMark = name
        block()
        openMark = null
        observer.after(name)
    }

    private companion object {
        const val NANOS_PER_MS = 1_000_000f
        const val PRE_FRAME_TRANSFORMS = "infrastructure:pre-frame transforms"
    }
}

/** Nanoseconds [block] took while [enabled], else 0 without reading the clock. */
private inline fun timed(enabled: Boolean, block: () -> Unit): Long {
    if (!enabled) {
        block()
        return 0L
    }
    val start = TimeSource.Monotonic.markNow()
    block()
    return start.elapsedNow().inWholeNanoseconds
}

@Suppress("TooGenericExceptionCaught")
private fun closeSystemsReversed(systems: List<System>): Throwable? {
    var failure: Throwable? = null
    var index = systems.size - 1
    while (index >= 0) {
        val closeable = systems[index] as? AutoCloseable
        if (closeable != null) {
            try {
                closeable.close()
            } catch (error: Throwable) {
                if (failure == null) failure = error else failure.addSuppressed(error)
            }
        }
        index -= 1
    }
    return failure
}
