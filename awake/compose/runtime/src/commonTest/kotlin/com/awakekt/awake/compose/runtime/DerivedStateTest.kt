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
import kotlin.test.assertTrue

class DerivedStateTest {
    @Test
    fun cachesUntilUpstreamStateChanges() {
        val a = mutableStateOf(2)
        val b = mutableStateOf(3)
        var evaluations = 0
        val sum = derivedStateOf {
            evaluations++
            a.value + b.value
        }

        assertEquals(5, sum.value)
        assertEquals(5, sum.value)
        assertEquals(1, evaluations)

        a.value = 10
        assertEquals(13, sum.value)
        assertEquals(13, sum.value)
        assertEquals(2, evaluations)

        // Writing an equal value does not invalidate dependencies.
        b.value = 3
        assertEquals(13, sum.value)
        assertEquals(2, evaluations)
    }

    @Test
    fun skipsOuterCompositionInvalidationWhenDerivedResultIsUnchanged() {
        val weight = mutableStateOf(10)
        val maxWeight = mutableStateOf(100)
        var evaluations = 0
        val overloaded = derivedStateOf {
            evaluations++
            weight.value > maxWeight.value
        }

        val root = FakeNode()
        val composition = Composition(FakeApplier(root), root)
        var observed = false
        composition.reconcile {
            observed = overloaded.value
        }

        assertFalse(observed)
        assertEquals(1, evaluations)
        assertFalse(composition.isInvalid)

        // Upstream state changes, but derived Boolean stays false -> composition stays valid.
        weight.value = 50
        assertFalse(composition.isInvalid)
        assertEquals(2, evaluations)

        // Upstream state crosses threshold -> derived Boolean flips to true -> composition invalidates.
        weight.value = 120
        assertTrue(composition.isInvalid)
        assertEquals(3, evaluations)

        composition.reconcile {
            observed = overloaded.value
        }
        assertTrue(observed)
        assertFalse(composition.isInvalid)
    }

    @Test
    fun updatesTrackedDependenciesDynamicallyAndChainsNestedDerivedStates() {
        val usePrimary = mutableStateOf(true)
        val primary = mutableStateOf(1)
        val fallback = mutableStateOf(100)
        var baseEvaluations = 0
        var outerEvaluations = 0

        val selected = derivedStateOf {
            baseEvaluations++
            if (usePrimary.value) primary.value else fallback.value
        }
        val doubled = derivedStateOf {
            outerEvaluations++
            selected.value * 2
        }

        assertEquals(2, doubled.value)
        assertEquals(1, baseEvaluations)
        assertEquals(1, outerEvaluations)

        // Unread branch does not trigger recomputation.
        fallback.value = 200
        assertEquals(2, doubled.value)
        assertEquals(1, baseEvaluations)
        assertEquals(1, outerEvaluations)

        // Switching branch stops tracking primary and tracks fallback instead.
        usePrimary.value = false
        assertEquals(400, doubled.value)
        assertEquals(2, baseEvaluations)
        assertEquals(2, outerEvaluations)

        primary.value = 999
        assertEquals(400, doubled.value)
        assertEquals(2, baseEvaluations)
        assertEquals(2, outerEvaluations)
    }

    @Test
    fun tracksPolledStateSourcesAndRecoversAfterCalculationException() {
        var externalValue = 5
        val polled = object : PolledState<Int>() {
            override fun read(): Int = externalValue
        }
        var shouldThrow = false
        val derived = derivedStateOf {
            if (shouldThrow) error("boom")
            polled.value * 10
        }

        assertEquals(50, derived.value)
        externalValue = 7
        shouldThrow = true
        assertFailsWith<IllegalStateException> { derived.value }

        // Failed evaluation must leave the derived state invalid so the next read retries.
        shouldThrow = false
        assertEquals(70, derived.value)
    }
}
