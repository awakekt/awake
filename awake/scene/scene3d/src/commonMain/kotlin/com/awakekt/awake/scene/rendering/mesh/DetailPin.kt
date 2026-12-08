/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.rendering.mesh

import com.awakekt.awake.ecs.ComponentStore
import com.awakekt.awake.ecs.EcsTag
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.World
import com.awakekt.awake.ecs.componentStore
import com.awakekt.awake.ecs.componentType
import com.awakekt.awake.scene.binding.SceneBinding
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.document.SceneComponent
import com.awakekt.awake.scene.rendering.animation.SocketAttachmentComponent
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Keeps an entity at full detail whatever its distance or global quality bias (#1805): its
 * [LodGroup] draws level 0, and so does every group that follows it; `AnimationSystem` poses its
 * skinned model every frame, whatever `AnimationUpdateRate` would hold it for; and
 * `SceneAssetLibrary` resolves its materials at full texture resolution (`mipSkip = 0`), exempt
 * from `Renderer.textureMipSkip`.
 *
 * Data on the entity, so a game adds and removes it as the player's target, party or mount changes,
 * and a scene document carries it as `{ "component": "detail_pin" }`. Both children linked through
 * [Transform.parent] and entities whose enabled [SocketAttachmentComponent] follows a pinned entity
 * inherit the pin, so a pinned character's body parts, worn gear, weapon, or rider keep full detail.
 */
data object DetailPin : EcsTag

/** Scene form of [DetailPin]: `{ "component": "detail_pin" }`, bound by the generated `DetailPinBinding`. */
@Serializable
@SceneBinding(DetailPin::class)
@SerialName("detail_pin")
data object SceneDetailPin : SceneComponent {
    override val allowsMultiplePerNode: Boolean get() = false
}

/** How many socket attachments a pin passes through: a rider on a mount on a pinned character is three. */
const val MAX_ATTACHMENT_DEPTH: Int = 4

private const val MAX_PARENT_DEPTH: Int = 8

private val DETAIL_PIN_TYPE = componentType<DetailPin>()
private val SOCKET_TYPE = componentType<SocketAttachmentComponent>()
private val TRANSFORM_TYPE = componentType<Transform>()

/**
 * Whether [entity] carries [DetailPin] or inherits one through an enabled [SocketAttachmentComponent]
 * or [Transform.parent] chain. Allocation-free.
 */
fun World.isDetailPinned(entity: Entity): Boolean {
    val pins = componentStore(DETAIL_PIN_TYPE)
    return pins != null && pins.size > 0 && isEntityDetailPinned(
        pins = pins,
        sockets = componentStore(SOCKET_TYPE),
        transforms = componentStore(TRANSFORM_TYPE),
        entity = entity,
    )
}

/** The frame's view of which entities are pinned: read the stores once, then ask per entity. Allocation-free. */
internal class DetailPins {
    private var pins: ComponentStore<DetailPin>? = null
    private var sockets: ComponentStore<SocketAttachmentComponent>? = null
    private var transforms: ComponentStore<Transform>? = null

    /** Reads [world]'s stores for this frame. */
    fun attach(world: World): DetailPins {
        pins = world.componentStore(DETAIL_PIN_TYPE)
        sockets = world.componentStore(SOCKET_TYPE)
        transforms = world.componentStore(TRANSFORM_TYPE)
        return this
    }

    /** Whether [entity] is pinned, or follows a pinned entity through enabled socket attachments or [Transform.parent]. */
    fun isPinned(entity: Entity): Boolean {
        val activePins = pins
        return activePins != null && activePins.size > 0 && isEntityDetailPinned(activePins, sockets, transforms, entity)
    }
}

private fun isEntityDetailPinned(
    pins: ComponentStore<DetailPin>,
    sockets: ComponentStore<SocketAttachmentComponent>?,
    transforms: ComponentStore<Transform>?,
    entity: Entity,
): Boolean {
    // Non-null throughout: an `Entity?` local would box the value class once a hop, per entity per frame.
    var current = entity
    var hops = 0
    var socketHops = 0
    var pinned = false
    var hasNext = true
    while (!pinned && hasNext && hops <= MAX_PARENT_DEPTH) {
        pinned = pins.get(current) != null
        if (!pinned) {
            val socket = sockets?.get(current)
            if (socket != null) {
                hasNext = socket.enabled && socketHops < MAX_ATTACHMENT_DEPTH
                if (hasNext) {
                    current = socket.targetEntity
                    socketHops++
                }
            } else {
                val parent = transforms?.get(current)?.parent
                hasNext = parent != null
                if (parent != null) current = parent
            }
        }
        hops++
    }
    return pinned
}
