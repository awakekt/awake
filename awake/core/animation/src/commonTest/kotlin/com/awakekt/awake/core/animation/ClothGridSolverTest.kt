/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Vec3f
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ClothGridSolverTest {

    @Test
    fun gustDoesNotPullTheHemPastItsReachOnALongPanel() {
        val columns = 19
        val rows = 23
        val spacing = 0.04f
        val targets = panel(columns, rows, spacing)
        val solver = ClothGridSolver(columns, targets, IntArray(columns) { it })
        val out = FloatArray(targets.size)
        repeat(120) {
            solver.step(targets, accelerationZ = 17f)
            solver.writePositions(out)
            val distance = distance(out, columns * (rows - 1), Vec3f(0f, 0f, 0f))
            assertTrue(distance <= (rows - 1) * spacing + 1e-5f, "Distance from top seam: $distance")
        }
    }

    @Test
    fun gustMovesHemWhileAnimatedSeamStaysAttachedAndLinksKeepTheirLengths() {
        val width = 6
        val anchors = panel(width, 9, 0.1f)
        val solver = ClothGridSolver(width, anchors, IntArray(width) { it })
        val out = FloatArray(anchors.size)
        repeat(90) { tick ->
            for (i in 0 until width) anchors[i * 3] += 0.002f
            solver.step(anchors, accelerationZ = if (tick < 60) 12f else 0f)
            solver.writePositions(out)
            for (j in 0 until width * 3) assertEquals(anchors[j], out[j])
            assertTrue(out.all { it.isFinite() })
            if (tick == 59) assertTrue(out.last() > 0.2f)
        }
        for (i in 0 until width * solver.rows) {
            if (i % width != 0) checkLength(out, i - 1, i)
            if (i >= width) checkLength(out, i - width, i)
        }
    }

    @Test
    fun resetClearsMotionAndReplayingTheSameTicksReproducesThePanel() {
        val targets = panel(3, 5)
        val solver = ClothGridSolver(3, targets, intArrayOf(0, 2))
        val out = targets.copyOf()
        repeat(25) { solver.step(targets, accelerationZ = 8f) }
        solver.writePositions(out)
        solver.reset(targets)
        val replay = FloatArray(out.size)
        solver.writePositions(replay)
        assertContentEquals(targets, replay)
        repeat(25) { solver.step(targets, accelerationZ = 8f) }
        solver.writePositions(replay)
        assertContentEquals(out, replay)
        val translated = targets.map { it + 10f }.toFloatArray()
        solver.reset(translated)
        solver.step(translated, accelerationY = 0f)
        solver.writePositions(replay)
        assertContentEquals(translated, replay)
    }

    @Test
    fun diagonalsCorrectShearEvenWhenAllFourSidesHaveRestLength() {
        val rest = panel(2, 2)
        val sheared = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0.6f, -0.8f, 0f, 1.6f, -0.8f, 0f)
        fun freeCorner(shear: Float): Float {
            val solver = ClothGridSolver(2, rest, intArrayOf(0, 1), ClothGridConfig(shearStiffness = shear))
            solver.reset(sheared)
            solver.step(rest, accelerationY = 0f)
            val out = FloatArray(rest.size)
            solver.writePositions(out)
            return out[6]
        }
        assertEquals(0.6f, freeCorner(0f), 1e-5f)
        assertTrue(abs(freeCorner(1f)) < 0.1f)
    }

    @Test
    fun bendLinksResistFoldingAtAnOtherwiseFreeHinge() {
        val rest = panel(2, 3)
        val folded = rest.copyOf()
        folded[13] = -1f
        folded[14] = 1f
        folded[16] = -1f
        folded[17] = 1f
        fun deflection(bend: Float): Float {
            val solver = ClothGridSolver(2, rest, intArrayOf(0, 1, 2, 3), ClothGridConfig(bendStiffness = bend))
            solver.reset(folded)
            solver.step(rest, accelerationY = 0f)
            val out = FloatArray(rest.size)
            solver.writePositions(out)
            return out.last()
        }
        assertEquals(1f, deflection(0f), 1e-5f)
        assertTrue(deflection(1f) < 0.7f)
    }

    @Test
    fun capsuleProjectsEvenOnItsAxisAndLeavesPinsUntouched() {
        val rest = panel(2, 3)
        val solver = ClothGridSolver(2, rest, intArrayOf(0, 1))
        val out = FloatArray(rest.size)
        val capsule = ClothCapsule(Vec3f(0f, 0f, 0f), Vec3f(0f, -1.9f, 0f), 0.3f)
        solver.step(rest, accelerationY = 0f, colliders = listOf(capsule))
        solver.writePositions(out)
        assertContentEquals(rest.copyOf(6), out.copyOf(6))
        assertTrue(out[6] * out[6] + out[8] * out[8] >= 0.08999f)
        assertTrue(distance(out, 4, capsule.end) >= 0.29999f)
    }

    @Test
    fun coincidentEndpointsGiveASphereThatCanMoveWithoutRebuildingTheGrid() {
        val rest = panel(2, 2)
        val solver = ClothGridSolver(2, rest, intArrayOf(0, 1))
        val center = Vec3f(0f, -1f, 0f)
        val colliders = listOf(ClothCapsule(center, center, 0.2f))
        val out = FloatArray(rest.size)
        for (i in 0..1) {
            center.x = i.toFloat()
            solver.step(rest, accelerationY = 0f, colliders = colliders)
            solver.writePositions(out)
            assertTrue(distance(out, 2 + i, center) >= 0.19999f)
        }
    }

    @Test
    fun invalidInputsFailBeforeChangingTheSimulation() {
        val rest = panel(2, 2)
        val pins = intArrayOf(0, 1)
        assertFailsWith<IllegalArgumentException> { ClothGridSolver(1, rest, pins) }
        assertFailsWith<IllegalArgumentException> { ClothGridSolver(3, rest, pins) }
        assertFailsWith<IllegalArgumentException> { ClothGridSolver(2, FloatArray(12), pins) }
        assertFailsWith<IllegalArgumentException> { ClothGridSolver(2, rest, intArrayOf(4)) }
        assertFailsWith<IllegalArgumentException> { ClothGridConfig(stepSeconds = Float.NaN) }
        assertFailsWith<IllegalArgumentException> { ClothGridConfig(iterations = 0) }
        val solver = ClothGridSolver(2, rest, pins)
        val invalid = rest.copyOf().apply { this[3] = Float.NaN }
        assertFailsWith<IllegalArgumentException> { solver.step(invalid) }
        assertFailsWith<IllegalArgumentException> { solver.reset(invalid) }
        assertFailsWith<IllegalArgumentException> { solver.step(rest, accelerationX = Float.NaN) }
        val out = FloatArray(rest.size)
        solver.writePositions(out)
        assertContentEquals(rest, out)
    }

    private fun panel(width: Int, height: Int, spacing: Float = 1f): FloatArray {
        val positions = FloatArray(width * height * 3)
        for (vertex in 0 until width * height) {
            positions[vertex * 3] = (vertex % width) * spacing
            positions[vertex * 3 + 1] = -(vertex / width) * spacing
        }
        return positions
    }

    private fun checkLength(points: FloatArray, a: Int, b: Int) {
        val point = Vec3f(points[a * 3], points[a * 3 + 1], points[a * 3 + 2])
        assertEquals(0.1f, distance(points, b, point), 0.008f)
    }

    private fun distance(points: FloatArray, index: Int, center: Vec3f): Float {
        val dx = points[index * 3] - center.x
        val dy = points[index * 3 + 1] - center.y
        val dz = points[index * 3 + 2] - center.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
}
