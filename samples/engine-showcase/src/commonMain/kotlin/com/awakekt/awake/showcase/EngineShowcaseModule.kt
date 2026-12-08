/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.showcase

import com.awakekt.awake.asset.shaderpack.LitShadowUniformLayout
import com.awakekt.awake.core.geometry.generate.generate
import com.awakekt.awake.ecs.System
import com.awakekt.awake.ecs.World
import com.awakekt.awake.engine.bootstrap.dsl.appModule
import com.awakekt.awake.engine.platform.core.AppModule
import com.awakekt.awake.particles.ParticleSystem
import com.awakekt.awake.physics.jolt.createJoltPhysicsWorld
import com.awakekt.awake.render.renderer.Renderer
import com.awakekt.awake.scene.authoring.infrastructure.cameraInputSystem
import com.awakekt.awake.scene.authoring.infrastructure.cameraSystem
import com.awakekt.awake.scene.authoring.infrastructure.gameplayInput
import com.awakekt.awake.scene.authoring.infrastructure.playerInputSystem
import com.awakekt.awake.scene.authoring.scene
import com.awakekt.awake.scene.particles.TransformPlacement
import com.awakekt.awake.scene.rendering.animation.AnimationSystem
import com.awakekt.awake.scene.rendering.debug.WorldDebugSettings
import com.awakekt.awake.scene.rendering.debug.debugVisualizationLines
import com.awakekt.awake.scene.runtime.SceneAppLifecycleRuntime
import com.awakekt.awake.scene.runtime.SceneContent
import com.awakekt.awake.scene.runtime.defaultInfrastructureSystems
import com.awakekt.awake.showcase.examples.CharacterExampleDriver
import com.awakekt.awake.showcase.examples.EcsStressExampleDriver
import com.awakekt.awake.showcase.examples.FkVsIkExampleDriver
import com.awakekt.awake.showcase.examples.ManyFollowersExampleDriver
import com.awakekt.awake.showcase.examples.Runtime2dExampleDriver
import com.awakekt.awake.showcase.examples.ShowcasePhysics
import com.awakekt.awake.showcase.examples.SpatialAudioExampleDriver
import com.awakekt.awake.showcase.examples.SwarmMotionSystem
import com.awakekt.awake.showcase.examples.TerrainPhysicsExampleDriver
import com.awakekt.awake.showcase.ui.ShowcaseOverlay

/** The independent engine-demo host. [initialShowcaseId] is injectable for focused smoke tests. */
internal fun engineShowcaseModule(
    initialShowcaseId: String = DEFAULT_SHOWCASE_ID,
    options: ShowcaseLaunchOptions = ShowcaseLaunchOptions(),
): AppModule {
    require(EngineShowcases.any { it.id == initialShowcaseId }) { "Unknown showcase '$initialShowcaseId'." }
    EcsStressExampleDriver.preset(options.stressEntities)
    ManyFollowersExampleDriver.preset(options.followers, options.benchmark)
    val loader = EngineShowcaseLoader()
    val selection = ShowcaseSelection(initialShowcaseId)
    val framebufferDebugger = ShowcaseFramebufferDebugger()
    var activeRuntime: SceneAppLifecycleRuntime? = null

    return appModule {
        scene("engine-showcase") {
            assets {
                mesh("cube") { renderer.createMesh(generate { cube(size = 1f, colored = true) }) }
                mesh("ground") { renderer.createMesh(generate { plane(size = 10f, colored = false) }) }
                material("lit-shadow") { renderer.createMaterial(uniformFloatCount = LitShadowUniformLayout.total) }
                registerEngineShowcaseAssets()
            }
            frameSystem("showcase-driver") {
                val runtime = this
                object : System {
                    override fun update(world: World, delta: Float) {
                        // Before advancing, not after: a switch requested by the UI last frame
                        // replaces the world the driver is about to read.
                        selection.consumeRequest()?.let { loader.activate(it, runtime) }
                        val activeShowcase = EngineShowcases.first { it.id == selection.current }
                        ShowcaseDebugToggles.applyTo(world, runtime.renderer, activeShowcase.debugOptions)
                        loader.advance(selection.current, runtime, delta)
                    }
                }
            }
            shaderSwapSystem()
            // Orbit and zoom, on every showcase. The camera stack already existed
            // (CameraRig/CameraSystem/CameraInputSystem) and nothing here installed it, so every
            // demonstration was a fixed viewpoint -- you could not look at the thing being
            // demonstrated from anywhere else.
            cameraInputSystem()
            cameraSystem()
            // After cameraSystem, so it corrects the eye the rig just computed.
            frameSystem("cameraCollision") { CharacterExampleDriver.cameraCollisionSystem() }
            frameSystem("animation") { AnimationSystem() }
            // Iterates an empty family unless the ECS stress showcase has spawned its entities.
            frameSystem("swarm") { SwarmMotionSystem() }
            frameSystem("particles") { ParticleSystem(TransformPlacement) }
            // Fixed, not frame: physics is the one system here that integrates, so it is the one
            // that must not see a variable delta.
            fixedSystem("physics") { ShowcasePhysics.system() }
            // After physics, because it reads the contacts PhysicsSystem published for that step.
            fixedSystem("goalZone") { TerrainPhysicsExampleDriver.goalZoneSystem() }
            // Fixed too, and for the same reason: a character that integrates gravity on a frame
            // delta falls at a different speed on every machine.
            fixedSystem("character") {
                CharacterExampleDriver.system(
                    input = { gameplayInput() },
                )
            }
            // Fills MovementControl from the keyboard; the character driver reads it.
            playerInputSystem()
            if (options.perfLog) frameSystem("perf-log") { ShowcasePerfLog(this) { selection.current } }
            infrastructureSystems {
                defaultInfrastructureSystems() +
                    ShowcaseExtraDebugLinesSystem(renderer) +
                    ShowcaseFramebufferCaptureSystem(this, framebufferDebugger)
            }
            onReady {
                activeRuntime = this
                prepareShowcase(loader, selection, options)
            }
            // A Jolt world owns native allocations that outlive the JVM's idea of garbage, and
            // this one is reachable from an object that outlives the app module.
            onDispose {
                Runtime2dExampleDriver.detach(this)
                activeRuntime = null
                disposeShowcaseResources(framebufferDebugger, renderer)
            }
            ui(showcaseUi(selection, framebufferDebugger) { activeRuntime })
        }
    }
}

private suspend fun SceneAppLifecycleRuntime.prepareShowcase(
    loader: EngineShowcaseLoader,
    selection: ShowcaseSelection,
    options: ShowcaseLaunchOptions,
) {
    if (options.perfLog) perfStatsEnabled = true
    // Terrain activation needs a live physics world before attaching its bodies.
    ShowcasePhysics.world = createJoltPhysicsWorld()
    loader.preload()
    loader.activate(selection.current, this)
}

private fun showcaseUi(
    selection: ShowcaseSelection,
    debugger: ShowcaseFramebufferDebugger,
    runtime: () -> SceneAppLifecycleRuntime?,
): SceneContent = {
    ShowcaseOverlay(
        selection,
        EngineShowcases,
        debugger,
        phaseTimingsEnabled = runtime()?.perfStatsEnabled == true,
        onPhaseTimingsChange = { runtime()?.perfStatsEnabled = it },
    )
}

private fun disposeShowcaseResources(
    framebufferDebugger: ShowcaseFramebufferDebugger,
    renderer: Renderer,
) {
    framebufferDebugger.dispose(renderer)
    ShowcasePhysics.world?.destroy()
    ShowcasePhysics.world = null
    SpatialAudioExampleDriver.dispose()
}

internal const val DEFAULT_SHOWCASE_ID = "point-lights"

/**
 * Merges showcase-specific debug lines (such as [FkVsIkExampleDriver]'s spline, handles, twist
 * ticks, and rig skeletons) with [debugVisualizationLines] in one [Renderer.drawDebugLines] call
 * so neither overwrites the other.
 */
private class ShowcaseExtraDebugLinesSystem(
    private val renderer: Renderer,
) : System {
    private var drewExtra = false

    override fun update(world: World, delta: Float) {
        val extra = FkVsIkExampleDriver.debugOverlayLines()
        if (extra.isEmpty()) {
            if (drewExtra) {
                val settings = world.family<WorldDebugSettings>().components().firstOrNull()
                renderer.drawDebugLines(
                    if (settings != null) debugVisualizationLines(world, renderer, settings) else emptyList(),
                )
                drewExtra = false
            }
            return
        }
        val settings = world.family<WorldDebugSettings>().components().firstOrNull()
        val base = if (settings != null) debugVisualizationLines(world, renderer, settings) else emptyList()
        renderer.drawDebugLines(if (base.isEmpty()) extra else base + extra)
        drewExtra = true
    }
}
