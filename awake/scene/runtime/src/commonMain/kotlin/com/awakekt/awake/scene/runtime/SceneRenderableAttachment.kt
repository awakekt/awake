/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.ecs.World
import com.awakekt.awake.scene.binding.Scene
import com.awakekt.awake.scene.rendering.mesh.MeshBounds
import com.awakekt.awake.scene.rendering.mesh.MeshRenderer
import com.awakekt.awake.scene.rendering.mesh.SceneRenderableRequest
import kotlinx.coroutines.CancellationException

/**
 * Resolves pending [SceneRenderableRequest] instances in the scene by attaching instantiated [MeshRenderer]
 * components and optional bounding volumes to their respective entities.
 *
 * @param factory Factory closure mapping a [SceneRenderableRequest] to an active [MeshRenderer].
 */
fun Scene.attachRenderableComponents(
    factory: (SceneRenderableRequest) -> MeshRenderer,
) {
    requests<SceneRenderableRequest>().forEach { request -> world.attachRenderable(request, factory(request)) }
}

/**
 * Resolves pending [SceneRenderableRequest] instances with per-entity error isolation: if [factory]
 * throws a non-cancellation [Exception] for one entity, [onFailure] is invoked for that request and
 * the remaining entities in the scene still receive their [MeshRenderer] components.
 *
 * @param onFailure Callback notified for each entity whose renderable failed to resolve.
 * @param factory Factory closure mapping a [SceneRenderableRequest] to an active [MeshRenderer].
 */
@Suppress("TooGenericExceptionCaught")
fun Scene.attachRenderableComponents(
    onFailure: (SceneRenderableRequest, Exception) -> Unit,
    factory: (SceneRenderableRequest) -> MeshRenderer,
) {
    requests<SceneRenderableRequest>().forEach { request ->
        try {
            world.attachRenderable(request, factory(request))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            onFailure(request, failure)
        }
    }
}

/** Gives [request]'s entity [renderer], and the bounds of its mesh when it has them. */
internal fun World.attachRenderable(request: SceneRenderableRequest, renderer: MeshRenderer) {
    add(request.entity, renderer)
    renderer.mesh.localBounds?.let { add(request.entity, MeshBounds(it)) }
}
