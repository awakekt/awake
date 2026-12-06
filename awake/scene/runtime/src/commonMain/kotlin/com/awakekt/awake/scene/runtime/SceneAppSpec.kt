/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.compose.di.ProvideContainer
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.core.di.Module
import com.awakekt.awake.core.di.ModuleBuilder
import com.awakekt.awake.core.host.FixedTimestepLoop
import com.awakekt.awake.ecs.System
import com.awakekt.awake.engine.compose.ComposeAppRuntime
import com.awakekt.awake.engine.platform.core.AppModule
import com.awakekt.awake.engine.platform.dsl.AppSpecBuilder
import com.awakekt.awake.scene.runtime.session.SceneBridgeRegistration
import com.awakekt.awake.scene.runtime.session.SceneSession
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.reflect.KClass

/**
 * Application module specification encapsulating all lifecycle, systems, and content for a scene.
 *
 * @property sceneName The optional descriptive name of the scene.
 * @property systems List of registered lifecycle-managed systems.
 * @property scenePopulationBlock Setup block populating entities into the world.
 * @property renderableFactory Factory resolving scene renderable requests into renderers.
 * @property assetLibraryFactory Optional factory constructing the [SceneAssetLibrary].
 * @property updateBlock Per-frame tick update callback.
 * @property ui Scene-level Compose UI overlay content lambda, or `null` if none.
 * @property onReadyBlock Lifecycle callback executed once the scene is fully initialized.
 * @property onDisposeBlock Lifecycle callback executed during scene teardown.
 * @property serviceRegistrations List of custom services to register into the application container.
 * @property infrastructureSystemsFactory Factory instantiating mandatory transform and render infrastructure systems.
 */
@Suppress("LongParameterList")
class SceneAppSpec(
    val sceneName: String?,
    val systems: List<SceneSystemRegistration>,
    // Delayed setup mechanism for entities
    val scenePopulationBlock: SceneAppLifecycleRuntime.() -> Unit,
    val renderableFactory: SceneRenderableFactory,
    internal val assetLibraryFactory: (() -> SceneAssetLibrary)?,
    val updateBlock: SceneUpdateBlock,
    val ui: SceneContent?,
    val onReadyBlock: SceneReadyBlock,
    val onDisposeBlock: SceneDisposeBlock,
    internal val serviceRegistrations: List<SceneServiceRegistration<*>>,
    // Mandatory, not user-configurable data (every scene needs transform resolution + a draw
    // pass) -- pluggable so a game can swap the render backend, but defaults to the standard
    // pair so `authoring` never has to import RenderSystem3D just to get one running. See
    // defaultInfrastructureSystems() in SceneAppLifecycleRuntime.kt.
    val infrastructureSystemsFactory: SceneAppLifecycleRuntime.() -> List<System> =
        SceneAppLifecycleRuntime::defaultInfrastructureSystems,
) : AppModule {
    /**
     * Where the scene session's [SceneSession.coroutineScope] runs its work, [Dispatchers.Default] unless
     * set: a test sets its own to run that work step by step. Read when the session is initialized.
     */
    var sessionDispatcher: CoroutineDispatcher = Dispatchers.Default

    /**
     * The most fixed steps the scene runs in one frame, 5 unless set: a frame that brings more time
     * than that runs these and drops the rest, which [SceneAppLifecycleRuntime.fixedStep] reports. A
     * higher cap lets the fixed steps keep up with real time through longer frames, at the cost of a
     * longer frame still when the steps themselves are what is slow. Read when the spec is installed;
     * at least 1. The scene DSL sets it with `maxFixedStepsPerFrame(...)`.
     */
    var maxFixedStepsPerFrame: Int = FixedTimestepLoop.DEFAULT_MAX_STEPS_PER_FRAME
        set(value) {
            require(value >= 1) { "maxFixedStepsPerFrame must be at least 1, was $value" }
            field = value
        }

    /**
     * The names of registered systems left out of the scene, empty unless set: a host that does not
     * need a system, such as a dedicated server with no camera, names it here instead of not
     * registering it. Read when the spec is installed; a name no registration has is refused then,
     * with the names that exist. The scene DSL sets it with `disableSystems(...)`.
     */
    var disabledSystems: Set<String> = emptySet()

    /**
     * What this host runs: [SceneHostRole.Full] unless set, which runs every registered system. A
     * [SceneHostRole.SimulationOnly] host leaves out the systems registered as
     * [SceneSystemRole.Presentation]. Read when the spec is installed; the scene DSL sets it with
     * `hostRole(...)`.
     */
    var hostRole: SceneHostRole = SceneHostRole.Full

    /**
     * The smallest an off-screen entity can be (bounds radius / distance from camera eye) and still
     * be drawn into shadow maps. Zero (the default) draws every caster that can reach a shadow map.
     * On-screen entities always cast shadows regardless of this threshold.
     */
    var minShadowCasterRatio: Float = 0f
        set(value) {
            require(value >= 0f && value.isFinite()) { "minShadowCasterRatio must be finite and >= 0, was $value" }
            field = value
        }

    /**
     * Registrations for [com.awakekt.awake.scene.runtime.session.SceneBridge] instances attached
     * when the session becomes ready and closed in reverse order on session teardown. Set by
     * `bridge { ... }` or `ui(bridge = { ... }) { ... }` in the scene DSL.
     */
    var bridgeRegistrations: List<SceneBridgeRegistration> = emptyList()

    /** DI [Module]s installed into this scene's scoped [com.awakekt.awake.core.di.Container]. */
    var diModules: List<Module> = emptyList()

    /** Inline DI configurators applied when this scene's scoped container is initialized. */
    var diConfigurators: List<ModuleBuilder.(SceneSession) -> Unit> = emptyList()

    /**
     * Scene-level Compose UI content that resolves scene-scoped bridges via the active
     * [SceneAppLifecycleRuntime] (used by `ui(bridgeHandle) { ... }` and
     * `ui(bridge = { ... }) { ... }`).
     */
    var sessionUi: (
        context(Composer)
        (SceneAppLifecycleRuntime) -> Unit
    )? = null

    internal val hasUi: Boolean
        get() = ui != null || sessionUi != null

    context(_: Composer)
    internal fun composeUi(runtime: SceneAppLifecycleRuntime) {
        ProvideContainer(runtime.session.container) {
            val plain = ui
            if (plain != null) plain() else sessionUi?.let { it(runtime) }
        }
    }

    /**
     * Installs this scene module into the host application specification.
     *
     * @param into The builder receiving module configuration.
     */
    override fun install(into: AppSpecBuilder) {
        installInto(into)
    }

    /**
     * Installs this scene specification into the application builder and returns the instantiated runtime.
     *
     * @param into The application builder where services and lifecycle hooks are installed.
     * @return The active [SceneAppLifecycleRuntime] instance managing this scene.
     */
    fun installInto(into: AppSpecBuilder): SceneAppLifecycleRuntime {
        check(!hasUi || into.service(ComposeAppRuntime::class) == null) {
            "A scene cannot declare legacy content { } when an application-level Compose module is installed."
        }
        val runtime = SceneAppLifecycleRuntime(this)
        runtime.initialize(into.serviceLookup())
        into.service(SceneAppLifecycleRuntime::class, runtime)
        into.service(SceneSession::class, runtime.session)
        serviceRegistrations.forEach { registration ->
            registration.install(into, runtime)
        }
        into.ready { renderer -> runtime.ready(renderer) }
        into.render { frame -> runtime.update(frame) }
        into.resize { width, height -> runtime.resize(width, height) }
        into.pause { runtime.pause() }
        into.resume { runtime.resume() }
        into.dispose { runtime.dispose() }
        return runtime
    }
}

/**
 * Service registration record binding a service class type to its runtime factory.
 *
 * @param T The registered service interface or class type.
 * @property type The [KClass] reflection handle of the registered service.
 * @property factory Factory lambda producing the service instance within a [SceneAppLifecycleRuntime] scope.
 */
class SceneServiceRegistration<T : Any>(
    val type: KClass<T>,
    val factory: SceneAppLifecycleRuntime.() -> T,
) {
    /**
     * Installs this service into the target application container.
     *
     * @param into The application builder where the service is registered.
     * @param runtime The active [SceneAppLifecycleRuntime] context.
     */
    fun install(into: AppSpecBuilder, runtime: SceneAppLifecycleRuntime) {
        into.service(type, runtime.factory())
    }
}
