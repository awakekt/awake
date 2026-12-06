/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.core.di.Container
import com.awakekt.awake.core.state.ContextualEffectDrainer
import com.awakekt.awake.core.state.EventQueueConfig
import com.awakekt.awake.core.state.FrameEventQueue
import com.awakekt.awake.core.state.FrameEventRouter
import com.awakekt.awake.ecs.World

/**
 * Singleton ECS component hosting a [FrameEventQueue] so ECS simulation systems can emit discrete
 * typed events (`world.emitEvent(MyTrigger)`) without introducing polling counters or UI imports.
 */
class WorldEventBus(
    config: EventQueueConfig = EventQueueConfig(),
) {
    /** Underlying FIFO event queue drained at session frame boundaries. */
    val queue: FrameEventQueue<Any> = FrameEventQueue(config)
}

/** The scene-scoped DI [Container] owned by this runtime's [SceneAppLifecycleRuntime.session]. */
val SceneAppLifecycleRuntime.container: Container
    get() = session.container

/** Returns the world's [WorldEventBus], or `null` if no system has emitted an event yet. */
fun World.eventBusOrNull(): WorldEventBus? {
    family<WorldEventBus>().forEachComponent { return it }
    return null
}

/** Returns the world's [WorldEventBus], creating its singleton entity on first access. */
fun World.eventBus(): WorldEventBus {
    family<WorldEventBus>().forEachComponent { return it }
    return WorldEventBus().also { add(create(), it) }
}

/** Emits a discrete frame [event] onto this [World]'s [WorldEventBus]. */
fun World.emitEvent(event: Any): Boolean = eventBus().queue.emit(event)

/**
 * Drains discrete events emitted on [world]'s [WorldEventBus] through [router] during each
 * [ContextualEffectDrainer.sync] pass, allocating nothing on idle frames.
 */
fun <C> ContextualEffectDrainer<C>.drainWorldEvents(
    world: (C) -> World,
    router: FrameEventRouter<C, Any>,
): AutoCloseable = drainEvents(
    queue = { context -> world(context).eventBusOrNull()?.queue },
    router = router,
)
