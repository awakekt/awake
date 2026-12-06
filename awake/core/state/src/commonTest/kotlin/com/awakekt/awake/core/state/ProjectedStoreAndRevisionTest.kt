/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.state

import kotlinx.coroutines.isActive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectedStoreAndRevisionTest {
    private data class SimFrame(
        var revision: Long = 1L,
        var open: Boolean = false,
        var value: Int = 10,
        val events: FrameEventQueue<String> = FrameEventQueue(),
    )

    private data class Snapshot(val label: String, val value: Int)

    private sealed interface Action {
        data class Increment(val delta: Int) : Action
    }

    @Test
    fun stateFingerprintAndRevisionGateDetectPrimitiveChangesWithoutFalsePositives() {
        val fp = StateFingerprint()
        val gate = RevisionGate()
        assertFalse(gate.hasObserved)

        val a = fp.begin().add(1).add(2L).add(3.5f).add(true).addNullable("harbor").finish()
        val b = fp.begin().add(1).add(2L).add(3.5f).add(true).addNullable("harbor").finish()
        val c = fp.begin().add(1).add(2L).add(3.6f).add(true).addNullable("harbor").finish()

        assertEquals(a, b)
        assertNotEquals(a, c)
        assertTrue(gate.changed(a))
        assertTrue(gate.hasObserved)
        assertFalse(gate.changed(b))
        assertTrue(gate.changed(c))

        gate.reset()
        assertFalse(gate.hasObserved)
        assertTrue(gate.changed(c))
    }

    @Test
    fun drainerBindProjectedSkipsHiddenProjectionsAndRoutesActions() {
        val drainer = ContextualEffectDrainer<SimFrame>()
        val projected = projectedStore<Snapshot, Action>()
        var projectCalls = 0
        val appliedActions = mutableListOf<Int>()

        drainer.bindProjected(
            store = projected,
            closeWithDrainer = true,
            isVisible = { it.open },
            project = {
                projectCalls++
                Snapshot("val", it.value)
            },
            onAction = { ctx, action ->
                when (action) {
                    is Action.Increment -> {
                        ctx.value += action.delta
                        appliedActions += action.delta
                    }
                }
            },
        )

        val frame = SimFrame(open = false, value = 10)
        drainer.sync(frame)
        assertFalse(projected.value.isShown)
        assertNull(projected.value.snapshot)
        assertEquals(0, projectCalls)

        frame.open = true
        projected.dispatchAction(Action.Increment(5))
        drainer.drainEffects(frame)
        drainer.sync(frame)

        assertEquals(listOf(5), appliedActions)
        assertEquals(15, frame.value)
        assertTrue(projected.value.isShown)
        assertEquals(Snapshot("val", 15), projected.value.snapshot)
        assertEquals(1, projectCalls)

        drainer.close()
        assertFalse(projected.coroutineScope.isActive)
    }

    @Test
    fun drainerBindWhenChangedOnRevisionAndDrainEventsSkipIdleFrames() {
        val drainer = ContextualEffectDrainer<SimFrame>()
        val counterStore = reducerStore<Int, Int, Unit>(0) { _, next -> next to null }
        val router = FrameEventRouter<SimFrame, String>()
        var revisionSyncCalls = 0
        var onRevisionCalls = 0
        val routedEvents = mutableListOf<String>()

        router.on<String> { _, event -> routedEvents += event }
        drainer.bindWhenChanged(
            store = counterStore,
            revision = { it.revision },
            closeWithDrainer = true,
            sync = { ctx, _ ->
                revisionSyncCalls++
                counterStore.dispatch(ctx.value)
            },
            onEffect = { _, _ -> },
        )
        drainer.onRevision(revision = { it.revision }) { onRevisionCalls++ }
        drainer.drainEvents(queue = { it.events }, router = router)

        val frame = SimFrame(revision = 1L, value = 10)
        drainer.sync(frame)
        drainer.sync(frame)
        assertEquals(1, revisionSyncCalls)
        assertEquals(1, onRevisionCalls)
        assertEquals(10, counterStore.value)

        frame.revision = 2L
        frame.value = 25
        frame.events.emit("opened")
        drainer.sync(frame)

        assertEquals(2, revisionSyncCalls)
        assertEquals(2, onRevisionCalls)
        assertEquals(25, counterStore.value)
        assertEquals(listOf("opened"), routedEvents)

        drainer.close()
        assertFalse(counterStore.coroutineScope.isActive)
    }
}
