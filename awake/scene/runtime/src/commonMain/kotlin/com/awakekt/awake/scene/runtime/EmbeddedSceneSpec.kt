/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.core.host.FixedTimestepLoop
import com.awakekt.awake.ecs.System
import com.awakekt.awake.scene.binding.SceneComponentBinding
import com.awakekt.awake.scene.binding.SceneComponentModule
import com.awakekt.awake.scene.binding.SceneComponentResolver
import com.awakekt.awake.scene.core.transform.SpinSystem
import com.awakekt.awake.scene.rendering.animation.AnimationSystem
import com.awakekt.awake.scene.rendering.animation.KeyframeAnimationSystem
import com.awakekt.awake.scene.rendering.animation.LocomotionAnimationSystem
import com.awakekt.awake.scene.rendering.animation.ModularSkeletalSystem
import com.awakekt.awake.scene.rendering.animation.SocketAttachmentSystem
import com.awakekt.awake.scene.rendering.camera.SceneCamera
import com.awakekt.awake.scene.rendering.mesh.TextureClipSystem

/**
 * Declarative specification configuring an isolated [EmbeddedScene].
 *
 * Configures optional custom component bindings, resolvers, and modules on top of globally
 * registered defaults, an optional default [SceneCamera], and phased ECS systems run by the
 * embedded scene's [com.awakekt.awake.scene.runtime.schedule.SceneSchedule].
 */
class EmbeddedSceneSpec internal constructor() {
    internal val extraBindings = mutableListOf<SceneComponentBinding<*, *>>()
    internal val extraResolvers = mutableListOf<SceneComponentResolver>()
    internal val extraModules = mutableListOf<SceneComponentModule>()
    internal var defaultCamera: SceneCamera? = null
    internal var defaultCameraName: String = DEFAULT_CAMERA_NAME
    internal val systemsSpec = EmbeddedSceneSystemsSpec()
    internal var maxFixedStepsPerFrame: Int = FixedTimestepLoop.DEFAULT_MAX_STEPS_PER_FRAME

    /**
     * Registers additional two-way [SceneComponentBinding]s on top of globally registered defaults
     * for nodes spawned into this embedded scene.
     */
    fun componentBindings(vararg bindings: SceneComponentBinding<*, *>) {
        extraBindings += bindings
    }

    /**
     * Registers additional two-way [SceneComponentBinding]s on top of globally registered defaults
     * for nodes spawned into this embedded scene.
     */
    fun componentBindings(bindings: Iterable<SceneComponentBinding<*, *>>) {
        extraBindings += bindings
    }

    /**
     * Registers additional [SceneComponentResolver]s on top of globally registered defaults for
     * nodes spawned into this embedded scene.
     */
    fun componentResolvers(vararg resolvers: SceneComponentResolver) {
        extraResolvers += resolvers
    }

    /**
     * Registers every component binding in [modules] on top of globally registered defaults for
     * nodes spawned into this embedded scene.
     */
    fun componentModules(vararg modules: SceneComponentModule) {
        extraModules += modules
    }

    /**
     * Spawns a default camera entity into the embedded scene's [com.awakekt.awake.ecs.World] from
     * [camera], exposed as [EmbeddedScene.camera] and [EmbeddedScene.lens].
     *
     * @param camera Serializable camera definition converted via
     *   [com.awakekt.awake.scene.rendering.camera.CameraBinding].
     * @param name Optional [com.awakekt.awake.scene.core.Name] attached to the camera entity.
     */
    fun camera(camera: SceneCamera, name: String = DEFAULT_CAMERA_NAME) {
        defaultCamera = camera
        defaultCameraName = name
    }

    /**
     * Configures the maximum fixed simulation steps run in a single [EmbeddedScene.advance] call.
     */
    fun maxFixedStepsPerFrame(value: Int) {
        require(value >= 1) { "maxFixedStepsPerFrame must be at least 1, was $value" }
        maxFixedStepsPerFrame = value
    }

    /**
     * Configures phased ECS [System] instances executed by this embedded scene's
     * [com.awakekt.awake.scene.runtime.schedule.SceneSchedule].
     */
    fun systems(configure: EmbeddedSceneSystemsSpec.() -> Unit) {
        systemsSpec.apply(configure)
    }

    private companion object {
        const val DEFAULT_CAMERA_NAME = "EmbeddedCamera"
    }
}

/**
 * Phased ECS system builder for an [EmbeddedScene]'s
 * [com.awakekt.awake.scene.runtime.schedule.SceneSchedule].
 */
class EmbeddedSceneSystemsSpec internal constructor() {
    internal data class Entry(
        val phase: SceneSystemPhase,
        val name: String,
        val factory: (hasRenderer: Boolean) -> System,
    )

    internal val entries = mutableListOf<Entry>()
    private var standard3dAdded = false

    /**
     * Adds [system] to [phase] in registration order.
     */
    fun add(
        phase: SceneSystemPhase,
        system: System,
        name: String = system::class.simpleName ?: DEFAULT_SYSTEM_NAME,
    ) {
        entries += Entry(phase, name) { system }
    }

    /** Adds [system] to [SceneSystemPhase.Fixed]. */
    fun fixed(
        system: System,
        name: String = system::class.simpleName ?: DEFAULT_SYSTEM_NAME,
    ) = add(SceneSystemPhase.Fixed, system, name)

    /** Adds [system] to [SceneSystemPhase.PreAnimation]. */
    fun preAnimation(
        system: System,
        name: String = system::class.simpleName ?: DEFAULT_SYSTEM_NAME,
    ) = add(SceneSystemPhase.PreAnimation, system, name)

    /** Adds [system] to [SceneSystemPhase.Frame]. */
    fun frame(
        system: System,
        name: String = system::class.simpleName ?: DEFAULT_SYSTEM_NAME,
    ) = add(SceneSystemPhase.Frame, system, name)

    /**
     * Registers Awake's standard 3D presentation systems in canonical order: [SpinSystem],
     * [KeyframeAnimationSystem], [LocomotionAnimationSystem], [AnimationSystem],
     * [ModularSkeletalSystem], [SocketAttachmentSystem], and [TextureClipSystem], paired with
     * [com.awakekt.awake.scene.core.transform.TransformSystem] propagating world matrices after
     * frame systems.
     *
     * Idempotent when called more than once. Safe in both rendered and headless embedded scenes.
     */
    fun standard3dPresentation() {
        if (standard3dAdded) return
        standard3dAdded = true
        entries += Entry(SceneSystemPhase.Frame, "SpinSystem") { SpinSystem() }
        entries += Entry(SceneSystemPhase.Frame, "KeyframeAnimationSystem") { hasRenderer ->
            KeyframeAnimationSystem(hasRenderer)
        }
        entries += Entry(SceneSystemPhase.Frame, "LocomotionAnimationSystem") { LocomotionAnimationSystem() }
        entries += Entry(SceneSystemPhase.Frame, "AnimationSystem") { hasRenderer ->
            AnimationSystem(hasRenderer = hasRenderer)
        }
        entries += Entry(SceneSystemPhase.Frame, "ModularSkeletalSystem") { hasRenderer ->
            ModularSkeletalSystem(hasRenderer = hasRenderer)
        }
        entries += Entry(SceneSystemPhase.Frame, "SocketAttachmentSystem") { SocketAttachmentSystem() }
        entries += Entry(SceneSystemPhase.Frame, "TextureClipSystem") { TextureClipSystem() }
    }

    private companion object {
        const val DEFAULT_SYSTEM_NAME = "system"
    }
}
