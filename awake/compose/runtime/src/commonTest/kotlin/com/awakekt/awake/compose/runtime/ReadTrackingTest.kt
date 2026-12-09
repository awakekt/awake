/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.runtime

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

private class Polled(var source: Int) : PolledState<Int>() {
    override fun read(): Int = source
}

class ReadTrackingTest {

    private val root = FakeNode()
    private val composition = Composition(FakeApplier(root), root)

    @Test
    fun aCompositionIsInvalidUntilItsFirstPass() {
        assertTrue(composition.isInvalid)
        composition.reconcile { }
        assertFalse(composition.isInvalid)
    }

    @Test
    fun aWriteToAStateThePassReadInvalidatesIt() {
        val count = mutableStateOf(0)
        composition.reconcile { count.value }

        count.value = 1

        assertTrue(composition.isInvalid)
    }

    @Test
    fun aWriteToAStateThePassDidNotReadDoesNot() {
        val read = mutableStateOf(0)
        val unread = mutableStateOf(0)
        composition.reconcile { read.value }

        unread.value = 1

        assertFalse(composition.isInvalid)
    }

    @Test
    fun aWriteOfAnEqualValueDoesNot() {
        val name = mutableStateOf("a")
        composition.reconcile { name.value }

        name.value = "a"

        assertFalse(composition.isInvalid)
    }

    @Test
    fun aReconcileClearsTheInvalidation() {
        val count = mutableStateOf(0)
        val seen = mutableListOf<Int>()
        composition.reconcile { seen += count.value }
        count.value = 1

        composition.reconcile { seen += count.value }

        assertFalse(composition.isInvalid)
        assertEquals(listOf(0, 1), seen)
    }

    @Test
    fun aStateTheLatestPassStoppedReadingNoLongerInvalidates() {
        val count = mutableStateOf(0)
        var readIt = true
        val content: context(Composer)
        () -> Unit = { if (readIt) count.value }
        composition.reconcile(content)
        readIt = false
        composition.reconcile(content)

        count.value = 1

        assertFalse(composition.isInvalid)
    }

    @Test
    fun aWriteAfterTheReadInTheSamePassLeavesItInvalid() {
        val count = mutableStateOf(0)
        composition.reconcile {
            count.value
            count.value = 1
        }

        assertTrue(composition.isInvalid)
    }

    @Test
    fun aWriteInvalidatesEveryCompositionThatReadIt() {
        val other = Composition(FakeApplier(FakeNode()))
        val count = mutableStateOf(0)
        composition.reconcile { count.value }
        other.reconcile { count.value }

        count.value = 1

        assertTrue(composition.isInvalid)
        assertTrue(other.isInvalid)
    }

    @Test
    fun aNestedPassRecordsItsReadsToItsOwnComposition() {
        val inner = Composition(FakeApplier(FakeNode()))
        val outerState = mutableStateOf(0)
        val innerState = mutableStateOf(0)
        composition.reconcile {
            outerState.value
            inner.reconcile { innerState.value }
        }

        innerState.value = 1

        assertTrue(inner.isInvalid)
        assertFalse(composition.isInvalid)
        outerState.value = 1
        assertTrue(composition.isInvalid)
    }

    @Test
    fun readsOutsideAPassAreNotTracked() {
        val count = mutableStateOf(0)
        composition.reconcile { }
        count.value

        count.value = 1

        assertFalse(composition.isInvalid)
    }

    @Test
    fun invalidateMarksThePassOutOfDate() {
        composition.reconcile { }

        composition.invalidate()

        assertTrue(composition.isInvalid)
    }

    @Test
    fun aDisposedCompositionIsNotReachedByWrites() {
        val count = mutableStateOf(0)
        composition.reconcile { count.value }
        composition.dispose()
        composition.reconcile { }

        count.value = 1

        assertFalse(composition.isInvalid)
    }

    @Test
    fun aPassThatThrowsStaysInvalid() {
        assertFailsWith<IllegalStateException> { composition.reconcile { error("boom") } }

        assertTrue(composition.isInvalid)
        composition.reconcile { }
        assertFalse(composition.isInvalid)
    }

    @Test
    fun aPolledStateThatChangesInvalidatesThePassThatReadIt() {
        val polled = Polled(1)
        composition.reconcile { polled.value }
        assertFalse(composition.isInvalid)

        polled.source = 2

        assertTrue(composition.isInvalid)
        polled.source = 1
        assertFalse(composition.isInvalid)
    }

    @Test
    fun aPolledStateThePassDidNotReadDoesNot() {
        val polled = Polled(1)
        composition.reconcile { }

        polled.source = 2

        assertFalse(composition.isInvalid)
    }

    @Test
    fun aPolledIntStateInvalidatesOnChangeAndClearsWhenReverted() {
        val polled = PolledInt(1_000)
        val delegated by polled
        composition.reconcile {
            assertEquals(1_000, polled.intValue)
            assertEquals(1_000, delegated)
        }
        assertFalse(composition.isInvalid)

        polled.source = 1_001
        assertTrue(composition.isInvalid)

        polled.source = 1_000
        assertFalse(composition.isInvalid)
    }

    @Test
    fun aPolledIntStateThePassDidNotReadDoesNotInvalidate() {
        val polled = PolledInt(500)
        composition.reconcile { }

        polled.source = 501

        assertFalse(composition.isInvalid)
    }

    @Test
    fun aPolledIntStateGrowsBeyondInitialCapacityAndExplainsCause() {
        val sources = List(12) { PolledInt(1_000 + it) }
        composition.explains = true
        composition.reconcile {
            ReadOwner.current = "hud-counter"
            for (i in sources.indices) {
                sources[i].intValue
            }
            ReadOwner.current = null
        }
        assertFalse(composition.isInvalid)

        sources[10].source = 9_999

        assertTrue(composition.isInvalid)
        assertEquals(PhaseReadCause.PolledChanged, composition.cause)
        assertSame(sources[10], composition.causeSource)
        assertEquals("hud-counter", composition.causeOwner)
    }

    @Test
    fun aPolledIntStateWorksAcrossTwoObserversAndDerivedState() {
        val polled = PolledInt(2_000)
        val derived = derivedStateOf { polled.intValue > 2_000 }
        val otherRoot = FakeNode()
        val other = Composition(FakeApplier(otherRoot), otherRoot)

        composition.reconcile { assertEquals(false, derived.value) }
        other.reconcile { assertEquals(2_000, polled.intValue) }
        assertFalse(composition.isInvalid)
        assertFalse(other.isInvalid)

        polled.source = 2_001
        assertTrue(composition.isInvalid)
        assertTrue(other.isInvalid)
        assertEquals(true, derived.value)
    }
}

private class PolledInt(var source: Int) : PolledIntState() {
    override fun readInt(): Int = source
}
