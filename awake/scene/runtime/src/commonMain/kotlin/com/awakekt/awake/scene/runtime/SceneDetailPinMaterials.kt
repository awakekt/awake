/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.core.logging.Logger
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.World
import com.awakekt.awake.ecs.componentStore
import com.awakekt.awake.ecs.componentType
import com.awakekt.awake.ecs.get
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.rendering.animation.SocketAttachmentComponent
import com.awakekt.awake.scene.rendering.mesh.DetailPin
import com.awakekt.awake.scene.rendering.mesh.LodGroup
import com.awakekt.awake.scene.rendering.mesh.MeshRenderer
import com.awakekt.awake.scene.rendering.mesh.SceneRenderableRequest
import com.awakekt.awake.scene.rendering.mesh.isDetailPinned
import kotlinx.coroutines.CoroutineScope

/**
 * Keeps already-resolved renderables' GPU materials synchronized with [DetailPin] changes at runtime:
 *
 * - When an entity (or an ancestor through [Transform.parent] / enabled [SocketAttachmentComponent])
 *   gains [DetailPin] while `Renderer.textureMipSkip` is positive, its material upgrades
 *   asynchronously to `mipSkip = 0` (full resolution) without stalling the frame.
 * - When a previously upgraded entity loses [DetailPin] while global `textureMipSkip > 0`, it
 *   downgrades back to the renderer's active `textureMipSkip` and releases the full-res GPU hold so
 *   transient targets never accumulate full-res VRAM.
 *
 * Steady-state frames where pins, socket attachments, and global `textureMipSkip`
 * have not changed return in O(1) with zero allocations.
 */
internal class SceneDetailPinMaterials(
    private val library: SceneAssetLibrary,
) {
    private val pinnedUpgrades = mutableSetOf<SceneRenderableRequest>()
    private val pendingRefreshes = linkedMapOf<SceneRenderableRequest, PendingRefresh>()
    private val pollScratch = ArrayList<PendingRefresh>()

    private var lastPinRev = Int.MIN_VALUE
    private var lastSocketRev = Int.MIN_VALUE
    private var lastRendererMipSkip = Int.MIN_VALUE

    /** Marks [request] as currently holding a pin-exempt full-res material while global mip-skip is active. */
    fun noteResolved(request: SceneRenderableRequest, pinned: Boolean, targetMipSkip: Int, rendererMipSkip: Int) {
        pinnedUpgrades.syncUpgradeMembership(request, pinned, targetMipSkip, rendererMipSkip)
    }

    /** Cancels and removes any tracked state for [request] when its renderable is released. */
    fun onRelease(request: SceneRenderableRequest) {
        pinnedUpgrades -= request
        pendingRefreshes.remove(request)?.load?.close()
    }

    /** Drops all pending loads and tracked upgrade state on library teardown. */
    fun dispose() {
        pendingRefreshes.values.forEach { it.load.close() }
        pendingRefreshes.clear()
        pinnedUpgrades.clear()
        pollScratch.clear()
        lastPinRev = Int.MIN_VALUE
        lastSocketRev = Int.MIN_VALUE
        lastRendererMipSkip = Int.MIN_VALUE
    }

    /** Steps in-flight async material reloads and reconciles any newly pinned or unpinned renderables. */
    fun sync(
        runtime: SceneAppLifecycleRuntime,
        scope: CoroutineScope?,
        resolvedList: List<SceneRenderableRequest>,
        resolvedHoldsList: List<ResolvedRequestHolds>,
        resolvedRequests: Map<SceneRenderableRequest, ResolvedRequestHolds>,
    ) {
        if (!runtime.session.hasWorld) return
        val rendererMipSkip = runtime.activeTextureMipSkip()
        if (pendingRefreshes.isNotEmpty()) pollPending(runtime, scope, resolvedRequests, rendererMipSkip)
        if (rendererMipSkip == 0 && pinnedUpgrades.isEmpty() && pendingRefreshes.isEmpty()) return
        val world = runtime.world
        if (recordRevisionsIfChanged(world, rendererMipSkip)) {
            val hasPins = (world.componentStore(DETAIL_PIN_TYPE)?.size ?: 0) > 0
            if (hasPins || pinnedUpgrades.isNotEmpty() || pendingRefreshes.isNotEmpty()) {
                for (i in 0 until resolvedList.size) {
                    reconcileEntry(runtime, world, scope, resolvedList[i], resolvedHoldsList[i], rendererMipSkip, hasPins)
                }
            }
        }
    }

    private fun recordRevisionsIfChanged(world: World, rendererMipSkip: Int): Boolean {
        val pinRev = world.componentStore(DETAIL_PIN_TYPE)?.revision ?: 0
        val socketRev = world.componentStore(SOCKET_TYPE)?.revision ?: 0
        val changed = pinRev != lastPinRev || socketRev != lastSocketRev || rendererMipSkip != lastRendererMipSkip
        if (changed) {
            lastPinRev = pinRev
            lastSocketRev = socketRev
            lastRendererMipSkip = rendererMipSkip
        }
        return changed
    }

    @Suppress("LongParameterList")
    private fun reconcileEntry(
        runtime: SceneAppLifecycleRuntime,
        world: World,
        scope: CoroutineScope?,
        request: SceneRenderableRequest,
        holds: ResolvedRequestHolds,
        rendererMipSkip: Int,
        hasPins: Boolean,
    ) {
        if (!world.isAlive(request.entity)) {
            onRelease(request)
            return
        }
        val currentMipSkip = holds.activeMipSkip
        val pinned = hasPins && world.isDetailPinned(request.entity)
        val wasPinnedUpgrade = currentMipSkip == 0 && pinnedUpgrades.isNotEmpty() && request in pinnedUpgrades
        val desired = desiredMipSkip(pinned, wasPinnedUpgrade, currentMipSkip, rendererMipSkip)
        if (desired == currentMipSkip) {
            if (pendingRefreshes.isNotEmpty()) pendingRefreshes.remove(request)?.load?.close()
            pinnedUpgrades.reconcileUpgradeMembership(request, pinned, wasPinnedUpgrade, currentMipSkip, rendererMipSkip)
            return
        }
        val existing = if (pendingRefreshes.isNotEmpty()) pendingRefreshes[request] else null
        if (existing == null || existing.targetMipSkip != desired) {
            if (existing != null) pendingRefreshes.remove(request)?.load?.close()
            requestOrSwap(runtime, scope, request, holds, pinned, desired, rendererMipSkip)
        }
    }

    private fun requestOrSwap(
        runtime: SceneAppLifecycleRuntime,
        scope: CoroutineScope?,
        request: SceneRenderableRequest,
        holds: ResolvedRequestHolds,
        pinned: Boolean,
        targetMipSkip: Int,
        rendererMipSkip: Int,
    ) {
        val load = scope?.let { library.loadMaterial(request.meshRenderer.material, it, targetMipSkip) }
        if (load != null) {
            pendingRefreshes[request] = PendingRefresh(request, targetMipSkip, load)
        } else {
            applySwap(runtime, request, holds, pinned, targetMipSkip, rendererMipSkip)
        }
    }

    private fun pollPending(
        runtime: SceneAppLifecycleRuntime,
        scope: CoroutineScope?,
        resolvedRequests: Map<SceneRenderableRequest, ResolvedRequestHolds>,
        rendererMipSkip: Int,
    ) {
        pollScratch.clear()
        for (refresh in pendingRefreshes.values) pollScratch.add(refresh)
        try {
            for (i in 0 until pollScratch.size) {
                pollEntry(runtime, scope, resolvedRequests, pollScratch[i], rendererMipSkip)
            }
        } finally {
            pollScratch.clear()
        }
    }

    private fun pollEntry(
        runtime: SceneAppLifecycleRuntime,
        scope: CoroutineScope?,
        resolvedRequests: Map<SceneRenderableRequest, ResolvedRequestHolds>,
        refresh: PendingRefresh,
        rendererMipSkip: Int,
    ) {
        if (pendingRefreshes[refresh.request] !== refresh || !refresh.load.poll()) return
        pendingRefreshes.remove(refresh.request)
        val failure = refresh.load.failure
        refresh.load.close()
        if (failure != null) {
            val matName = refresh.request.meshRenderer.material
            log.error(failure) {
                "Failed to reload material '$matName' for DetailPin mipSkip=${refresh.targetMipSkip}: ${failure.message}"
            }
            return
        }
        val holds = resolvedRequests[refresh.request]
        if (holds != null && runtime.world.isAlive(refresh.request.entity)) {
            val pinned = runtime.world.isDetailPinned(refresh.request.entity)
            val stillDesired = desiredMipSkip(pinned, refresh.request in pinnedUpgrades, holds.activeMipSkip, rendererMipSkip)
            if (stillDesired == refresh.targetMipSkip) {
                // A prewarm or an earlier entry at a different mip-skip may have already uploaded and
                // released the CPU images; re-check through requestOrSwap so it reloads cleanly.
                requestOrSwap(runtime, scope, refresh.request, holds, pinned, refresh.targetMipSkip, rendererMipSkip)
            }
        }
    }

    // TooGenericExceptionCaught: a single material refresh failure must not crash the frame loop.
    @Suppress("TooGenericExceptionCaught")
    private fun applySwap(
        runtime: SceneAppLifecycleRuntime,
        request: SceneRenderableRequest,
        holds: ResolvedRequestHolds,
        pinned: Boolean,
        targetMipSkip: Int,
        rendererMipSkip: Int,
    ) {
        if (holds.activeMipSkip == targetMipSkip) return
        val materialName = request.meshRenderer.material
        val newMaterial = try {
            library.requireMaterial(runtime, materialName, targetMipSkip)
        } catch (failure: Exception) {
            log.error(failure) { "Could not swap material '$materialName' to mipSkip=$targetMipSkip: ${failure.message}" }
            return
        }
        val world = runtime.world
        val entity = request.entity
        world.get<MeshRenderer>(entity)?.let { current -> world.add(entity, current.copy(material = newMaterial)) }
        world.get<LodGroup>(entity)?.let { group -> replaceLodMaterial(world, entity, group, newMaterial) }
        holds.replaceActiveMipSkip(library, materialName, targetMipSkip)
        pinnedUpgrades.syncUpgradeMembership(request, pinned, targetMipSkip, rendererMipSkip)
        runtime.noteRenderableAttached(world, entity)
    }

    private class PendingRefresh(
        val request: SceneRenderableRequest,
        val targetMipSkip: Int,
        val load: SceneMeshLoad,
    )

    private companion object {
        val DETAIL_PIN_TYPE = componentType<DetailPin>()
        val SOCKET_TYPE = componentType<SocketAttachmentComponent>()
    }
}

private fun desiredMipSkip(pinned: Boolean, wasPinnedUpgrade: Boolean, currentMipSkip: Int, rendererMipSkip: Int): Int = when {
    pinned && currentMipSkip > 0 -> 0
    !pinned && wasPinnedUpgrade && rendererMipSkip > 0 -> rendererMipSkip
    else -> currentMipSkip
}

private fun MutableSet<SceneRenderableRequest>.reconcileUpgradeMembership(
    request: SceneRenderableRequest,
    pinned: Boolean,
    wasPinnedUpgrade: Boolean,
    currentMipSkip: Int,
    rendererMipSkip: Int,
) {
    if (pinned && currentMipSkip == 0 && rendererMipSkip > 0) {
        if (!wasPinnedUpgrade) this += request
    } else if (wasPinnedUpgrade && (!pinned || rendererMipSkip == 0)) {
        this -= request
    }
}

private fun MutableSet<SceneRenderableRequest>.syncUpgradeMembership(
    request: SceneRenderableRequest,
    pinned: Boolean,
    currentMipSkip: Int,
    rendererMipSkip: Int,
) {
    if (pinned && currentMipSkip == 0 && rendererMipSkip > 0) {
        this += request
    } else if (isNotEmpty()) {
        this -= request
    }
}

private fun replaceLodMaterial(world: World, entity: Entity, group: LodGroup, material: Material) {
    val updated = group.copy(levels = group.levels.map { it.copy(material = material) }).also { copy ->
        copy.policy = group.policy
        copy.follow = group.follow
        copy.minScreenCoverage = group.minScreenCoverage
        copy.boundingRadius = group.boundingRadius
    }
    world.add(entity, updated)
}

/**
 * Tracks the exact `mipSkip` held for each active [SceneAssetLibrary.resolve] call on a
 * [SceneRenderableRequest], so [SceneAssetLibrary.releaseRenderable] always releases the exact
 * variant that was acquired even across live `DetailPin` swaps or `textureMipSkip` changes.
 */
internal class ResolvedRequestHolds(
    initialMipSkip: Int,
    var listIndex: Int,
) {
    private var primaryMipSkip: Int = initialMipSkip
    private var primaryCount: Int = 1
    private var extraMipSkips: MutableList<Int>? = null

    val activeMipSkip: Int
        get() {
            val extras = extraMipSkips
            return if (extras != null && extras.isNotEmpty()) extras[extras.lastIndex] else primaryMipSkip
        }

    val isEmpty: Boolean get() = primaryCount == 0 && extraMipSkips.isNullOrEmpty()

    fun add(mipSkip: Int) {
        if (extraMipSkips == null && mipSkip == primaryMipSkip) {
            primaryCount++
        } else {
            val extras = extraMipSkips ?: ArrayList<Int>(2).also { extraMipSkips = it }
            extras.add(mipSkip)
        }
    }

    fun removeLast(): Int {
        val extras = extraMipSkips
        if (!extras.isNullOrEmpty()) {
            return extras.removeAt(extras.lastIndex)
        }
        primaryCount--
        return primaryMipSkip
    }

    /**
     * Replaces all holds for this request with [newMipSkip], releasing the previously held mip-skip
     * entries in [library] after the caller already acquired one hold at [newMipSkip].
     */
    fun replaceActiveMipSkip(library: SceneAssetLibrary, materialName: String, newMipSkip: Int) {
        var previousTotal = primaryCount
        val previousPrimary = primaryMipSkip
        val extras = extraMipSkips
        if (extras != null) previousTotal += extras.size

        repeat(primaryCount) { library.releaseMaterial(materialName, previousPrimary) }
        if (extras != null) {
            for (i in 0 until extras.size) library.releaseMaterial(materialName, extras[i])
            extras.clear()
        }
        primaryMipSkip = newMipSkip
        primaryCount = 1
        while (primaryCount < previousTotal) {
            library.addMaterialHold(materialName, newMipSkip)
            primaryCount++
        }
    }
}

private val log = Logger("scene-detail-pin-materials")
