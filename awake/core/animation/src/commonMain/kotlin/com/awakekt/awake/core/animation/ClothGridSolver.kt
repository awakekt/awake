/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Vec3f
import kotlin.math.sqrt

/**
 * [stepSeconds] sets the fixed tick duration in seconds, up to 50 ms. [iterations] is the number
 * of constraint passes per tick. [drag] removes a fraction of velocity each tick. [shearStiffness]
 * and [bendStiffness] are correction fractions per solver iteration.
 */
data class ClothGridConfig(
    val stepSeconds: Float = 1f / 60f,
    val iterations: Int = 6,
    val drag: Float = 0.035f,
    val shearStiffness: Float = 0.7f,
    val bendStiffness: Float = 0.12f,
) {
    init {
        require(stepSeconds > 0f && stepSeconds <= 0.05f)
        require(iterations > 0)
        require(drag in 0f..1f)
        require(shearStiffness in 0f..1f)
        require(bendStiffness in 0f..1f)
    }
}

/**
 * A collision capsule in the grid's coordinate space, with [radius] in metres. Move [start]
 * and [end] in place before each tick to follow an animated limb. Using the same point for
 * both ends gives a sphere.
 */
class ClothCapsule(val start: Vec3f, val end: Vec3f, val radius: Float) {
    init {
        require(radius.isFinite() && radius > 0f)
    }
}

/**
 * Position-based cloth for a rectangular panel. [restPositions] holds row-major XYZ triples
 * in metres, with [columns] particles per row. [pinned] contains vertex indices driven by
 * animation. Construction copies both arrays. Each panel owns its history and uses [config]
 * to set its fixed tick and constraint response.
 *
 * Adjacent particles resist stretch. Diagonals resist shear and two-edge spans resist folding.
 * Each free particle can approach its nearest rest pin, but a tether limits its reach to the
 * original straight-line distance. Use an unfolded panel as the rest shape.
 * Contacts project free particles only, so use a grid fine enough for the collision shapes.
 * This discrete solver does not resolve self-collisions or continuous collisions.
 */
class ClothGridSolver(
    val columns: Int,
    restPositions: FloatArray,
    pinned: IntArray,
    val config: ClothGridConfig = ClothGridConfig(),
) {
    private val count = restPositions.size / XYZ
    private val fixed = BooleanArray(count)
    private val rest = restPositions.copyOf()
    private val current = rest.copyOf()
    private val previous = rest.copyOf()
    private val contact = Vec3f()
    private val links: Array<Link>

    /** Number of vertex rows, including any pinned rows. */
    val rows: Int

    init {
        require(columns >= 2 && rest.size % XYZ == 0 && count % columns == 0)
        rows = count / columns
        require(rows >= 2 && rest.all { it.isFinite() })
        for (index in pinned) {
            require(index in fixed.indices) { "Pin index outside grid: $index" }
            fixed[index] = true
        }
        links = buildLinks(pinned)
    }

    /** Clear velocities after a teleport. The original constraint lengths stay intact. */
    fun reset(positions: FloatArray) {
        require(positions.size == rest.size && positions.all { it.isFinite() })
        positions.copyInto(current)
        positions.copyInto(previous)
    }

    /** Write the full simulated panel in the same layout as the input, ready for skinning or drawing. */
    fun writePositions(out: FloatArray) {
        require(out.size >= current.size)
        current.copyInto(out)
    }

    /**
     * Advance one fixed tick. Only pinned triples are read from the full [targets] grid.
     * Supply total acceleration (gravity plus wind or inertial force per unit mass) in m/s².
     * Run once per simulation tick independent of presentation frame rate.
     */
    fun step(
        targets: FloatArray,
        accelerationX: Float = 0f,
        accelerationY: Float = -9.81f,
        accelerationZ: Float = 0f,
        colliders: List<ClothCapsule> = emptyList(),
    ) {
        require(targets.size == rest.size)
        require(accelerationX.isFinite() && accelerationY.isFinite() && accelerationZ.isFinite())
        for (i in colliders.indices) {
            require(colliders[i].start.finite() && colliders[i].end.finite())
        }
        checkPins(targets)
        val dt2 = config.stepSeconds * config.stepSeconds
        for (vertex in fixed.indices) {
            val i = vertex * XYZ
            if (fixed[vertex]) {
                targets.copyInto(current, i, i, i + XYZ)
            } else {
                advance(i, accelerationX * dt2)
                advance(i + 1, accelerationY * dt2)
                advance(i + 2, accelerationZ * dt2)
            }
        }
        repeat(config.iterations) {
            for (link in links) relax(link)
            if (colliders.isNotEmpty()) projectContacts(colliders)
        }
    }

    private fun checkPins(targets: FloatArray) {
        for (vertex in fixed.indices) {
            if (!fixed[vertex]) continue
            val i = vertex * XYZ
            require(targets[i].isFinite() && targets[i + 1].isFinite() && targets[i + 2].isFinite())
        }
    }

    private fun advance(i: Int, displacement: Float) {
        val position = current[i]
        current[i] += (position - previous[i]) * (1f - config.drag) + displacement
        previous[i] = position
    }

    private fun projectContacts(colliders: List<ClothCapsule>) {
        for (vertex in fixed.indices) {
            if (fixed[vertex]) continue
            val i = vertex * XYZ
            contact.set(current[i], current[i + 1], current[i + 2])
            for (j in colliders.indices) {
                val capsule = colliders[j]
                projectCapsule(contact, capsule.start, capsule.end, capsule.radius)
            }
            current[i] = contact.x
            current[i + 1] = contact.y
            current[i + 2] = contact.z
        }
    }

    private fun buildLinks(pinned: IntArray): Array<Link> {
        val result = mutableListOf<Link>()
        for (a in fixed.indices) {
            val col = a % columns
            val row = a / columns
            if (col + 1 < columns) result.connect(a, a + 1, 1f)
            if (row + 1 < rows) result.connect(a, a + columns, 1f)
            if (col + 1 < columns && row + 1 < rows) {
                result.connect(a, a + columns + 1, config.shearStiffness)
                result.connect(a + 1, a + columns, config.shearStiffness)
            }
            if (col + 2 < columns) result.connect(a, a + 2, config.bendStiffness)
            if (row + 2 < rows) result.connect(a, a + columns * 2, config.bendStiffness)
        }
        // Project these last so long panels need fewer passes to propagate tension up to the seam.
        for (vertex in fixed.indices) {
            if (fixed[vertex] || pinned.isEmpty()) continue
            val pin = pinned.minBy { restDistance(vertex, it) }
            result.add(Link(vertex * XYZ, pin * XYZ, restDistance(vertex, pin), 1f, 0f, tether = true))
        }
        return result.toTypedArray()
    }

    private fun restDistance(a: Int, b: Int): Float {
        val i = a * XYZ
        val j = b * XYZ
        val dx = rest[j] - rest[i]
        val dy = rest[j + 1] - rest[i + 1]
        val dz = rest[j + 2] - rest[i + 2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun MutableList<Link>.connect(a: Int, b: Int, strength: Float) {
        if (strength == 0f || fixed[a] && fixed[b]) return
        val length = restDistance(a, b)
        require(length.isFinite() && length > 0f) { "Invalid rest link between $a and $b" }
        val share = if (fixed[a] || fixed[b]) strength else strength * 0.5f
        add(Link(a * XYZ, b * XYZ, length, if (fixed[a]) 0f else share, if (fixed[b]) 0f else share))
    }

    private fun relax(link: Link) {
        val a = link.a
        val b = link.b
        val dx = current[b] - current[a]
        val dy = current[b + 1] - current[a + 1]
        val dz = current[b + 2] - current[a + 2]
        val distance = sqrt(dx * dx + dy * dy + dz * dz)
        if (link.tether && distance <= link.length) return
        if (distance == 0f) {
            // A folded pair has no current direction. Separate along its rest vector.
            for (k in 0 until XYZ) correct(link, k, rest[a + k] - rest[b + k])
            return
        }
        val scale = (distance - link.length) / distance
        correct(link, 0, dx * scale)
        correct(link, 1, dy * scale)
        correct(link, 2, dz * scale)
    }

    private fun correct(link: Link, axis: Int, correction: Float) {
        current[link.a + axis] += correction * link.weightA
        current[link.b + axis] -= correction * link.weightB
    }

    private class Link(
        val a: Int,
        val b: Int,
        val length: Float,
        val weightA: Float,
        val weightB: Float,
        val tether: Boolean = false,
    )

    private companion object {
        const val XYZ = 3
    }
}

private fun Vec3f.finite() = x.isFinite() && y.isFinite() && z.isFinite()
