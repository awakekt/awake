/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.navigation.walkable

import com.awakekt.awake.core.math.Mat4
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * An outline on the ground plane, in world X and Z: what an obstacle covers or where an area lies.
 *
 * Covers the shapes static colliders reduce to on a grid: a box's footprint ([Rect]), a cylinder's,
 * sphere's or upright capsule's ([Circle]), and an arbitrary triangle mesh collider ([Mesh]).
 */
sealed class NavFootprint {
    /** Smallest world X the footprint reaches. */
    abstract val minX: Float

    /** Smallest world Z the footprint reaches. */
    abstract val minZ: Float

    /** Largest world X the footprint reaches. */
    abstract val maxX: Float

    /** Largest world Z the footprint reaches. */
    abstract val maxZ: Float

    /**
     * Whether world ([x], [z]) lies inside the outline, edges included.
     *
     * @param x World X.
     * @param z World Z.
     * @return True inside or on the edge.
     */
    abstract fun contains(x: Float, z: Float): Boolean

    /**
     * Whether the outline touches the square of half-width [half] centred on ([x], [z]): a sample's
     * cell. The bake tests cells rather than centres, so a wall thinner than a sample still blocks.
     */
    internal abstract fun overlapsCell(x: Float, z: Float, half: Float): Boolean

    /**
     * An axis-aligned rectangle.
     *
     * @property minX Smallest world X.
     * @property minZ Smallest world Z.
     * @property maxX Largest world X.
     * @property maxZ Largest world Z.
     */
    class Rect(
        override val minX: Float,
        override val minZ: Float,
        override val maxX: Float,
        override val maxZ: Float,
    ) : NavFootprint() {
        init {
            require(minX <= maxX && minZ <= maxZ) { "NavFootprint.Rect min must not exceed max; was ($minX, $minZ)..($maxX, $maxZ)." }
        }

        override fun contains(x: Float, z: Float): Boolean = x in minX..maxX && z in minZ..maxZ

        override fun overlapsCell(x: Float, z: Float, half: Float): Boolean =
            x + half >= minX && x - half <= maxX && z + half >= minZ && z - half <= maxZ
    }

    /**
     * A circle.
     *
     * @property centerX World X of the centre.
     * @property centerZ World Z of the centre.
     * @property radius Metres from the centre to the edge.
     */
    class Circle(val centerX: Float, val centerZ: Float, val radius: Float) : NavFootprint() {
        init {
            require(radius >= 0f && radius.isFinite()) { "NavFootprint.Circle radius must be non-negative and finite; was $radius." }
        }

        override val minX: Float get() = centerX - radius
        override val minZ: Float get() = centerZ - radius
        override val maxX: Float get() = centerX + radius
        override val maxZ: Float get() = centerZ + radius

        override fun contains(x: Float, z: Float): Boolean {
            val dx = x - centerX
            val dz = z - centerZ
            return dx * dx + dz * dz <= radius * radius
        }

        /** The square's nearest point to the centre is inside the circle. */
        override fun overlapsCell(x: Float, z: Float, half: Float): Boolean {
            val dx = centerX - centerX.coerceIn(x - half, x + half)
            val dz = centerZ - centerZ.coerceIn(z - half, z + half)
            return dx * dx + dz * dz <= radius * radius
        }
    }

    /**
     * A static triangle mesh projected onto the ground plane, transformed into world space once at
     * construction (#1810).
     *
     * Both flat/sloped surfaces and zero-XZ-area vertical walls (fences, thin barriers) are tested
     * accurately against every sample cell they cross.
     *
     * @param vertices Packed XYZ positions (`3 * vertexCount` floats) in local space.
     * @param indices Triangle index triplets (`3 * triangleCount` ints) into [vertices].
     * @param transform Local-to-world 4×4 transform applied to [vertices]; defaults to identity.
     */
    class Mesh(
        vertices: FloatArray,
        indices: IntArray,
        transform: Mat4 = Mat4(),
    ) : NavFootprint() {
        internal val worldVertices: FloatArray
        internal val triangleIndices: IntArray

        /** Number of triangles in this mesh footprint. */
        val triangleCount: Int

        override val minX: Float
        override val minZ: Float
        override val maxX: Float
        override val maxZ: Float

        /** Smallest world Y reached by any referenced vertex, or `0f` when empty. */
        val minY: Float

        /** Largest world Y reached by any referenced vertex, or `0f` when empty. */
        val maxY: Float

        init {
            require(vertices.size % AXES == 0) { "NavFootprint.Mesh vertices length must be a multiple of 3; was ${vertices.size}." }
            require(indices.size % AXES == 0) { "NavFootprint.Mesh indices length must be a multiple of 3; was ${indices.size}." }
            val vertexCount = vertices.size / AXES
            val m = transform.data
            val transformed = FloatArray(vertices.size)
            for (v in 0 until vertexCount) {
                val base = v * AXES
                val lx = vertices[base]
                val ly = vertices[base + 1]
                val lz = vertices[base + 2]
                val wx = m[0] * lx + m[4] * ly + m[8] * lz + m[12]
                val wy = m[1] * lx + m[5] * ly + m[9] * lz + m[13]
                val wz = m[2] * lx + m[6] * ly + m[10] * lz + m[14]
                require(wx.isFinite() && wy.isFinite() && wz.isFinite()) {
                    "NavFootprint.Mesh transformed vertex $v must be finite; was ($wx, $wy, $wz)."
                }
                transformed[base] = wx
                transformed[base + 1] = wy
                transformed[base + 2] = wz
            }
            val copiedIndices = indices.copyOf()
            var loX = Float.POSITIVE_INFINITY
            var loY = Float.POSITIVE_INFINITY
            var loZ = Float.POSITIVE_INFINITY
            var hiX = Float.NEGATIVE_INFINITY
            var hiY = Float.NEGATIVE_INFINITY
            var hiZ = Float.NEGATIVE_INFINITY
            for (i in copiedIndices.indices) {
                val vi = copiedIndices[i]
                require(vi in 0 until vertexCount) {
                    "NavFootprint.Mesh index[$i] = $vi is out of range 0 until $vertexCount."
                }
                val base = vi * AXES
                loX = min(loX, transformed[base])
                loY = min(loY, transformed[base + 1])
                loZ = min(loZ, transformed[base + 2])
                hiX = max(hiX, transformed[base])
                hiY = max(hiY, transformed[base + 1])
                hiZ = max(hiZ, transformed[base + 2])
            }
            worldVertices = transformed
            triangleIndices = copiedIndices
            triangleCount = copiedIndices.size / AXES
            if (triangleCount == 0) {
                minX = 0f
                minY = 0f
                minZ = 0f
                maxX = 0f
                maxY = 0f
                maxZ = 0f
            } else {
                minX = loX
                minY = loY
                minZ = loZ
                maxX = hiX
                maxY = hiY
                maxZ = hiZ
            }
        }

        override fun contains(x: Float, z: Float): Boolean {
            var hit = false
            if (withinBounds(x, z, pad = 0f)) {
                var t = 0
                while (t < triangleCount && !hit) {
                    val base = t * AXES
                    val a = triangleIndices[base] * AXES
                    val b = triangleIndices[base + 1] * AXES
                    val c = triangleIndices[base + 2] * AXES
                    hit = pointInTriangleXz(
                        x,
                        z,
                        worldVertices[a],
                        worldVertices[a + 2],
                        worldVertices[b],
                        worldVertices[b + 2],
                        worldVertices[c],
                        worldVertices[c + 2],
                    )
                    t++
                }
            }
            return hit
        }

        override fun overlapsCell(x: Float, z: Float, half: Float): Boolean {
            var hit = false
            if (withinBounds(x, z, pad = half)) {
                var t = 0
                while (t < triangleCount && !hit) {
                    hit = triangleOverlapsCell(t, x, z, half)
                    t++
                }
            }
            return hit
        }

        private fun withinBounds(x: Float, z: Float, pad: Float): Boolean {
            val inX = x + pad >= minX && x - pad <= maxX
            val inZ = z + pad >= minZ && z - pad <= maxZ
            return triangleCount > 0 && inX && inZ
        }

        internal fun triangleOverlapsCell(triangleIndex: Int, x: Float, z: Float, half: Float): Boolean {
            val base = triangleIndex * AXES
            val a = triangleIndices[base] * AXES
            val b = triangleIndices[base + 1] * AXES
            val c = triangleIndices[base + 2] * AXES
            return triangleOverlapsSquareXz(
                worldVertices[a], worldVertices[a + 2],
                worldVertices[b], worldVertices[b + 2],
                worldVertices[c], worldVertices[c + 2],
                x - half, z - half, x + half, z + half,
            )
        }
    }
}

/**
 * A static collider as the bake sees it: a [footprint] that spans world heights [minY] to [maxY].
 *
 * Whether it blocks depends on the ground under each sample and on the agent. It blocks when its top
 * is more than [NavAgent.stepHeight] above the ground, so a kerb is stepped over, and its underside
 * is less than [NavAgent.height] above the ground, so an arch or a balcony is walked under.
 *
 * @property footprint The outline it covers.
 * @property minY World Y of its underside.
 * @property maxY World Y of its top.
 */
class NavObstacle(val footprint: NavFootprint, val minY: Float, val maxY: Float) {
    /** Creates an obstacle spanning [mesh]'s transformed world Y bounds (`[mesh.minY, mesh.maxY]`). */
    constructor(mesh: NavFootprint.Mesh) : this(mesh, mesh.minY, mesh.maxY)

    init {
        require(minY <= maxY) { "NavObstacle minY must not exceed maxY; was $minY..$maxY." }
    }

    /**
     * Whether this obstacle stops [agent] standing on ground at height [groundY].
     *
     * @param groundY World Y of the ground under the sample.
     * @param agent The body being placed.
     * @return True when the obstacle is too high to step over and too low to walk under.
     */
    fun blocks(groundY: Float, agent: NavAgent): Boolean =
        maxY > groundY + agent.stepHeight && minY < groundY + agent.height
}

/**
 * Water the agent will not wade into: ground more than [maxDepth] below [surfaceY] is blocked.
 *
 * A level and a depth, and nothing about how the water looks or where it is: that is the game's
 * water. A river or lake with more than one level is passed as [NavAreas.noWalk] footprints instead.
 *
 * @property surfaceY World Y of the water's surface.
 * @property maxDepth Metres of water the agent wades through. Zero keeps it out of any water.
 */
class NavWater(val surfaceY: Float, val maxDepth: Float = 0f) {
    init {
        require(maxDepth >= 0f) { "NavWater maxDepth must be non-negative; was $maxDepth." }
    }

    /**
     * Whether ground at [groundY] is too deep under this water to stand on.
     *
     * @param groundY World Y of the ground.
     * @return True when the water there is deeper than [maxDepth].
     */
    fun blocks(groundY: Float): Boolean = surfaceY - groundY > maxDepth
}

/**
 * Everything besides terrain that decides where an agent may stand, for one bake.
 *
 * @property obstacles Static colliders, tested against each sample's ground height.
 * @property noWalk Outlines blocked whatever is under them: a game's "keep out" areas.
 * @property water Water too deep to wade, or null for none.
 */
class NavAreas(
    val obstacles: List<NavObstacle> = emptyList(),
    val noWalk: List<NavFootprint> = emptyList(),
    val water: NavWater? = null,
) {
    /** The empty set, for a bake from terrain alone. */
    companion object {
        /** No obstacles, no areas, no water. */
        val NONE: NavAreas = NavAreas()
    }
}

private const val AXES = 3
