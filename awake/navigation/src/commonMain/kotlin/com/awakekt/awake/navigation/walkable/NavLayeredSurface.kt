/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MatchingDeclarationName", "TooManyFunctions")

package com.awakekt.awake.navigation.walkable

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.navigation.grid.NavGroundHeight
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A walkable elevated surface (bridge deck, ramp, platform, or upper floor) baked as an additional
 * height layer over terrain in [bakeLayeredNavSurface] (#1810).
 */
sealed class NavWalkableSurface {
    /** Smallest world X covered by this surface. */
    abstract val minX: Float

    /** Smallest world Z covered by this surface. */
    abstract val minZ: Float

    /** Largest world X covered by this surface. */
    abstract val maxX: Float

    /** Largest world Z covered by this surface. */
    abstract val maxZ: Float

    /**
     * A level walkable deck covering [footprint] at [elevationY], with [thickness] extending below
     * [elevationY] so lower layers check headroom against `elevationY - thickness`.
     *
     * @property footprint Ground-plane outline of the deck.
     * @property elevationY World Y of the walkable top surface.
     * @property thickness Structural deck thickness below [elevationY] in metres (non-negative).
     */
    class Deck(
        val footprint: NavFootprint,
        val elevationY: Float,
        val thickness: Float = 0f,
    ) : NavWalkableSurface() {
        init {
            require(elevationY.isFinite()) { "NavWalkableSurface.Deck elevationY must be finite; was $elevationY." }
            require(thickness >= 0f && thickness.isFinite()) {
                "NavWalkableSurface.Deck thickness must be non-negative and finite; was $thickness."
            }
        }

        override val minX: Float get() = footprint.minX
        override val minZ: Float get() = footprint.minZ
        override val maxX: Float get() = footprint.maxX
        override val maxZ: Float get() = footprint.maxZ
    }

    /**
     * A 3D triangle mesh whose upward-facing triangles within the agent's climbable slope form
     * walkable layers (ramps, arched bridges, multi-storey floors).
     *
     * @property footprint World-space mesh triangles.
     * @property thickness Structural thickness below each triangle for under-layer headroom checks.
     */
    class Mesh(
        val footprint: NavFootprint.Mesh,
        val thickness: Float = 0f,
    ) : NavWalkableSurface() {
        init {
            require(thickness >= 0f && thickness.isFinite()) {
                "NavWalkableSurface.Mesh thickness must be non-negative and finite; was $thickness."
            }
        }

        /**
         * Builds a walkable mesh surface directly from local-space [vertices], triangle [indices],
         * and local-to-world [transform].
         */
        constructor(
            vertices: FloatArray,
            indices: IntArray,
            transform: Mat4 = Mat4(),
            thickness: Float = 0f,
        ) : this(NavFootprint.Mesh(vertices, indices, transform), thickness)

        override val minX: Float get() = footprint.minX
        override val minZ: Float get() = footprint.minZ
        override val maxX: Float get() = footprint.maxX
        override val maxZ: Float get() = footprint.maxZ
    }
}

/**
 * One baked rectangle of multi-layer [NavSurface]: each `(x, z)` cell stores zero or more
 * elevation-sorted walkable layers in packed CSR arrays so queries allocate nothing (#1810).
 *
 * Immutable once baked, so a search off the frame thread may safely read it.
 *
 * @property width Samples along X.
 * @property depth Samples along Z.
 * @property sampleSize Metres between adjacent samples.
 * @property originX World X of column 0.
 * @property originZ World Z of row 0.
 * @property maxLayerStep Maximum orthogonal elevation step between connected layers.
 */
class NavLayeredSurfaceTile internal constructor(
    val width: Int,
    val depth: Int,
    override val sampleSize: Float,
    override val originX: Float,
    override val originZ: Float,
    override val maxLayerStep: Float,
    private val cellOffsets: IntArray,
    private val heights: FloatArray,
    private val clearances: ByteArray,
) : NavSurface {
    override val isLayered: Boolean get() = true

    /** Total number of walkable layers stored across all cells of this tile. */
    val totalLayerCount: Int get() = heights.size

    /** Number of `(x, z)` columns that have at least one walkable layer. */
    val walkableColumnCount: Int
        get() {
            var count = 0
            for (c in 0 until width * depth) {
                if (cellOffsets[c + 1] > cellOffsets[c]) count++
            }
            return count
        }

    override fun clearance(x: Int, z: Int): Int {
        if (x !in 0 until width || z !in 0 until depth) return 0
        val cell = z * width + x
        var best = 0
        for (idx in cellOffsets[cell] until cellOffsets[cell + 1]) {
            val c = clearances[idx].toInt() and BYTE_MASK
            if (c > best) best = c
        }
        return best
    }

    override fun layerCount(x: Int, z: Int): Int {
        if (x !in 0 until width || z !in 0 until depth) return 0
        val cell = z * width + x
        return cellOffsets[cell + 1] - cellOffsets[cell]
    }

    override fun layerHeight(x: Int, z: Int, layer: Int): Float {
        if (x !in 0 until width || z !in 0 until depth || layer < 0) return Float.NaN
        val cell = z * width + x
        val start = cellOffsets[cell]
        val end = cellOffsets[cell + 1]
        return if (start + layer < end) heights[start + layer] else Float.NaN
    }

    override fun layerClearance(x: Int, z: Int, layer: Int): Int {
        if (x !in 0 until width || z !in 0 until depth || layer < 0) return 0
        val cell = z * width + x
        val start = cellOffsets[cell]
        val end = cellOffsets[cell + 1]
        return if (start + layer < end) clearances[start + layer].toInt() and BYTE_MASK else 0
    }
}

/**
 * Bakes a multi-layer [NavLayeredSurfaceTile] across [region] from terrain [ground], static
 * [areas], and elevated walkable [surfaces] such as bridges, ramps, and upper floors (#1810).
 *
 * Each layer at `(x, z)` is checked at its own elevation against [NavAreas.water],
 * [NavAreas.obstacles], [NavAreas.noWalk], and vertical headroom (`agent.height`) beneath any
 * layer above it. Chamfer clearance is computed across layer-connected 8-neighbours within the
 * agent's step and slope reach so bridge edges and drop-offs erode clearance just like walls.
 *
 * @param region The samples to bake.
 * @param ground World Y of the base terrain at `(x, z)`, or `NaN` where there is none.
 * @param agent The height class baked for.
 * @param areas Obstacles, no-walk outlines, and water.
 * @param surfaces Elevated walkable decks and meshes layered over terrain.
 * @param maxAgentRadius Widest agent queried across tile borders.
 * @return Immutable layered tile covering [region].
 */
@Suppress("LongParameterList")
fun bakeLayeredNavSurface(
    region: NavRegion,
    ground: NavGroundHeight,
    agent: NavAgent,
    areas: NavAreas = NavAreas.NONE,
    surfaces: List<NavWalkableSurface> = emptyList(),
    maxAgentRadius: Float = agent.radius,
): NavLayeredSurfaceTile {
    require(maxAgentRadius >= 0f && maxAgentRadius.isFinite()) {
        "maxAgentRadius must be non-negative and finite; was $maxAgentRadius."
    }
    val margin = ceil(maxAgentRadius / region.sampleSize).toInt() + MARGIN_PAD
    val bake = LayeredSurfaceBake(region, margin, agent)
    bake.addTerrain(ground)
    for (surface in surfaces) bake.addWalkableSurface(surface)
    bake.sortAndFilterLayers(areas)
    bake.relaxChamferClearance()
    return bake.finish()
}

private class CandidateLayer(
    var y: Float,
    var undersideY: Float,
    val isTerrain: Boolean,
    var clearance: Int = NavClearance.MAX,
)

private class LayeredSurfaceBake(
    private val region: NavRegion,
    private val margin: Int,
    private val agent: NavAgent,
) {
    private val width = region.width + margin * 2
    private val depth = region.depth + margin * 2
    private val step = region.sampleSize
    private val originX = region.originX - margin * step
    private val originZ = region.originZ - margin * step
    private val maxSlopeRise = tan(agent.maxSlopeDegrees * PI.toFloat() / STRAIGHT_ANGLE_DEGREES) * step
    private val maxStepRise = max(agent.stepHeight, maxSlopeRise)
    private val maxDiagonalStepRise = max(agent.stepHeight, maxSlopeRise * SQRT2)
    private val minWalkableNormalY = cos(agent.maxSlopeDegrees * PI.toFloat() / STRAIGHT_ANGLE_DEGREES)

    private val terrainHeights = FloatArray((width + 2) * (depth + 2)) { Float.NaN }
    private val cells = Array<ArrayList<CandidateLayer>?>(width * depth) { null }

    fun addTerrain(ground: NavGroundHeight) {
        for (z in -1..depth) {
            for (x in -1..width) {
                terrainHeights[terrainIndex(x, z)] = ground.heightAt(originX + x * step, originZ + z * step)
            }
        }
        for (z in 0 until depth) {
            for (x in 0 until width) {
                val y = terrainHeights[terrainIndex(x, z)]
                if (!y.isNaN()) {
                    addLayer(x, z, CandidateLayer(y = y, undersideY = Float.NEGATIVE_INFINITY, isTerrain = true))
                }
            }
        }
    }

    fun addWalkableSurface(surface: NavWalkableSurface) {
        when (surface) {
            is NavWalkableSurface.Deck -> addDeckSurface(surface)
            is NavWalkableSurface.Mesh -> addMeshSurface(surface)
        }
    }

    private fun addDeckSurface(deck: NavWalkableSurface.Deck) {
        val half = step * HALF
        val footprint = deck.footprint
        val x0 = ceil((footprint.minX - half - originX) / step).toInt().coerceAtLeast(0)
        val x1 = floor((footprint.maxX + half - originX) / step).toInt().coerceAtMost(width - 1)
        val z0 = ceil((footprint.minZ - half - originZ) / step).toInt().coerceAtLeast(0)
        val z1 = floor((footprint.maxZ + half - originZ) / step).toInt().coerceAtMost(depth - 1)
        val underside = deck.elevationY - deck.thickness
        for (z in z0..z1) {
            for (x in x0..x1) {
                if (footprint.overlapsCell(originX + x * step, originZ + z * step, half)) {
                    addLayer(x, z, CandidateLayer(y = deck.elevationY, undersideY = underside, isTerrain = false))
                }
            }
        }
    }

    private fun addMeshSurface(surface: NavWalkableSurface.Mesh) {
        val half = step * HALF
        val mesh = surface.footprint
        val verts = mesh.worldVertices
        val tris = mesh.triangleIndices
        for (t in 0 until mesh.triangleCount) {
            val base = t * TRIANGLE_AXES
            val a = tris[base] * TRIANGLE_AXES
            val b = tris[base + 1] * TRIANGLE_AXES
            val c = tris[base + 2] * TRIANGLE_AXES
            if (!isWalkableTriangleSlope(verts, a, b, c)) continue
            rasterizeWalkableTriangle(mesh, verts, t, a, b, c, half, surface.thickness)
        }
    }

    @Suppress("LongParameterList")
    private fun rasterizeWalkableTriangle(
        mesh: NavFootprint.Mesh,
        verts: FloatArray,
        triIndex: Int,
        a: Int,
        b: Int,
        c: Int,
        half: Float,
        thickness: Float,
    ) {
        val x0 = ceil((minOf(verts[a], verts[b], verts[c]) - half - originX) / step).toInt().coerceAtLeast(0)
        val x1 = floor((maxOf(verts[a], verts[b], verts[c]) + half - originX) / step).toInt().coerceAtMost(width - 1)
        val z0 = ceil((minOf(verts[a + 2], verts[b + 2], verts[c + 2]) - half - originZ) / step).toInt().coerceAtLeast(0)
        val z1 = floor((maxOf(verts[a + 2], verts[b + 2], verts[c + 2]) + half - originZ) / step).toInt().coerceAtMost(depth - 1)
        for (z in z0..z1) {
            val wz = originZ + z * step
            for (x in x0..x1) {
                val wx = originX + x * step
                if (!mesh.triangleOverlapsCell(triIndex, wx, wz, half)) continue
                val y = sampleTriangleHeight(
                    wx, wz,
                    verts[a], verts[a + 1], verts[a + 2],
                    verts[b], verts[b + 1], verts[b + 2],
                    verts[c], verts[c + 1], verts[c + 2],
                )
                addLayer(x, z, CandidateLayer(y = y, undersideY = y - thickness, isTerrain = false))
            }
        }
    }

    private fun isWalkableTriangleSlope(verts: FloatArray, a: Int, b: Int, c: Int): Boolean {
        val e1x = verts[b] - verts[a]
        val e1y = verts[b + 1] - verts[a + 1]
        val e1z = verts[b + 2] - verts[a + 2]
        val e2x = verts[c] - verts[a]
        val e2y = verts[c + 1] - verts[a + 1]
        val e2z = verts[c + 2] - verts[a + 2]
        val nx = e1y * e2z - e1z * e2y
        val ny = e1z * e2x - e1x * e2z
        val nz = e1x * e2y - e1y * e2x
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        return len > NORMAL_EPSILON && abs(ny) / len >= minWalkableNormalY - SLOPE_EPSILON
    }

    private fun addLayer(x: Int, z: Int, layer: CandidateLayer) {
        val index = z * width + x
        val list = cells[index] ?: ArrayList<CandidateLayer>(INITIAL_CELL_LAYERS).also { cells[index] = it }
        list.add(layer)
    }

    fun sortAndFilterLayers(areas: NavAreas) {
        for (z in 0 until depth) {
            for (x in 0 until width) {
                val list = cells[z * width + x] ?: continue
                normalizeCellLayers(list)
                applyHeadroomAndWater(x, z, list, areas.water)
            }
        }
        applyAreaBlocks(areas)
    }

    private fun normalizeCellLayers(list: ArrayList<CandidateLayer>) {
        // Insertion sort by elevation ascending (typically 1..3 layers per cell).
        for (i in 1 until list.size) {
            val key = list[i]
            var j = i - 1
            while (j >= 0 && list[j].y > key.y) {
                list[j + 1] = list[j]
                j--
            }
            list[j + 1] = key
        }
        // Merge near-coplanar duplicates so adjacent mesh triangles don't produce redundant layers.
        var write = 0
        for (i in list.indices) {
            val cur = list[i]
            if (write > 0 && abs(cur.y - list[write - 1].y) <= LAYER_MERGE_EPS) {
                if (!cur.isTerrain || cur.y > list[write - 1].y) {
                    list[write - 1] = cur
                }
            } else if (write < MAX_LAYERS_PER_CELL) {
                list[write++] = cur
            }
        }
        while (list.size > write) list.removeAt(list.size - 1)
    }

    private fun applyHeadroomAndWater(x: Int, z: Int, list: ArrayList<CandidateLayer>, water: NavWater?) {
        for (i in list.indices) {
            val layer = list[i]
            val blockedByHeadroom = i + 1 < list.size && (list[i + 1].undersideY - layer.y) < agent.height
            val blockedByWater = water != null && water.blocks(layer.y)
            val blockedBySlope = layer.isTerrain && !terrainLayerWithinSlope(x, z, layer.y)
            if (blockedByHeadroom || blockedByWater || blockedBySlope) {
                layer.clearance = 0
            }
        }
    }

    private fun terrainLayerWithinSlope(x: Int, z: Int, hereY: Float): Boolean =
        terrainNeighborAcceptable(x - 1, z, hereY) &&
            terrainNeighborAcceptable(x + 1, z, hereY) &&
            terrainNeighborAcceptable(x, z - 1, hereY) &&
            terrainNeighborAcceptable(x, z + 1, hereY)

    private fun terrainNeighborAcceptable(nx: Int, nz: Int, hereY: Float): Boolean {
        val there = terrainHeights[terrainIndex(nx, nz)]
        return there.isNaN() || abs(there - hereY) <= maxSlopeRise || hasElevatedStepLayer(nx, nz, hereY)
    }

    private fun hasElevatedStepLayer(nx: Int, nz: Int, hereY: Float): Boolean {
        val neighborLayers = if (nx in 0 until width && nz in 0 until depth) cells[nz * width + nx] else null
        var found = false
        if (neighborLayers != null) {
            var i = 0
            while (i < neighborLayers.size && !found) {
                val candidate = neighborLayers[i]
                found = !candidate.isTerrain && abs(candidate.y - hereY) <= maxStepRise
                i++
            }
        }
        return found
    }

    private fun applyAreaBlocks(areas: NavAreas) {
        for (area in areas.noWalk) blockArea(area) { true }
        for (obstacle in areas.obstacles) blockArea(obstacle.footprint) { y -> obstacle.blocks(y, agent) }
    }

    private fun blockArea(footprint: NavFootprint, predicate: (layerY: Float) -> Boolean) {
        val half = step * HALF
        val x0 = ceil((footprint.minX - half - originX) / step).toInt().coerceAtLeast(0)
        val x1 = floor((footprint.maxX + half - originX) / step).toInt().coerceAtMost(width - 1)
        val z0 = ceil((footprint.minZ - half - originZ) / step).toInt().coerceAtLeast(0)
        val z1 = floor((footprint.maxZ + half - originZ) / step).toInt().coerceAtMost(depth - 1)
        for (z in z0..z1) {
            val wz = originZ + z * step
            for (x in x0..x1) {
                val list = cells[z * width + x]
                if (list != null && footprint.overlapsCell(originX + x * step, wz, half)) {
                    blockCellLayers(list, predicate)
                }
            }
        }
    }

    private fun blockCellLayers(list: ArrayList<CandidateLayer>, predicate: (layerY: Float) -> Boolean) {
        for (i in list.indices) {
            val layer = list[i]
            if (layer.clearance > 0 && predicate(layer.y)) layer.clearance = 0
        }
    }

    fun relaxChamferClearance() {
        var changed = true
        var pass = 0
        while (changed && pass < MAX_CHAMFER_PASSES) {
            changed = forwardChamferPass()
            if (backwardChamferPass()) changed = true
            pass++
        }
    }

    private fun forwardChamferPass(): Boolean {
        var changed = false
        for (z in 0 until depth) {
            for (x in 0 until width) {
                if (relaxCell(x, z, forward = true)) changed = true
            }
        }
        return changed
    }

    private fun backwardChamferPass(): Boolean {
        var changed = false
        for (z in depth - 1 downTo 0) {
            for (x in width - 1 downTo 0) {
                if (relaxCell(x, z, forward = false)) changed = true
            }
        }
        return changed
    }

    private fun relaxCell(x: Int, z: Int, forward: Boolean): Boolean {
        val list = cells[z * width + x] ?: return false
        var changed = false
        val sign = if (forward) -1 else 1
        for (i in list.indices) {
            val layer = list[i]
            if (layer.clearance == 0) continue
            var best = layer.clearance
            best = min(best, connectedClearance(x + sign, z, layer.y, maxStepRise) + ORTHOGONAL)
            best = min(best, connectedClearance(x + sign, z + sign, layer.y, maxDiagonalStepRise) + DIAGONAL)
            best = min(best, connectedClearance(x, z + sign, layer.y, maxStepRise) + ORTHOGONAL)
            best = min(best, connectedClearance(x - sign, z + sign, layer.y, maxDiagonalStepRise) + DIAGONAL)
            if (best < layer.clearance) {
                layer.clearance = best
                changed = true
            }
        }
        return changed
    }

    private fun connectedClearance(nx: Int, nz: Int, y: Float, maxRise: Float): Int {
        var best = 0
        if (nx !in 0 until width || nz !in 0 until depth) {
            best = NavClearance.MAX
        } else {
            val list = cells[nz * width + nx]
            if (list != null) {
                for (i in list.indices) {
                    val candidate = list[i]
                    if (abs(candidate.y - y) <= maxRise && candidate.clearance > best) {
                        best = candidate.clearance
                    }
                }
            }
        }
        return best
    }

    fun finish(): NavLayeredSurfaceTile {
        val offsets = IntArray(region.width * region.depth + 1)
        val total = populateOffsets(offsets)
        val heights = FloatArray(total)
        val clearances = ByteArray(total)
        populateLayerArrays(heights, clearances)
        return NavLayeredSurfaceTile(
            width = region.width,
            depth = region.depth,
            sampleSize = step,
            originX = region.originX,
            originZ = region.originZ,
            maxLayerStep = maxStepRise,
            cellOffsets = offsets,
            heights = heights,
            clearances = clearances,
        )
    }

    private fun populateOffsets(offsets: IntArray): Int {
        var total = 0
        for (z in 0 until region.depth) {
            for (x in 0 until region.width) {
                offsets[z * region.width + x] = total
                total += countWalkableInCell(cells[(z + margin) * width + x + margin])
            }
        }
        offsets[region.width * region.depth] = total
        return total
    }

    private fun populateLayerArrays(heights: FloatArray, clearances: ByteArray) {
        var cursor = 0
        for (z in 0 until region.depth) {
            for (x in 0 until region.width) {
                cursor = writeWalkableCell(cells[(z + margin) * width + x + margin], heights, clearances, cursor)
            }
        }
    }

    private fun countWalkableInCell(list: ArrayList<CandidateLayer>?): Int {
        if (list == null) return 0
        var count = 0
        for (i in list.indices) {
            if (list[i].clearance > 0) count++
        }
        return count
    }

    private fun writeWalkableCell(
        list: ArrayList<CandidateLayer>?,
        heights: FloatArray,
        clearances: ByteArray,
        startCursor: Int,
    ): Int {
        if (list == null) return startCursor
        var cursor = startCursor
        for (i in list.indices) {
            val layer = list[i]
            if (layer.clearance > 0) {
                heights[cursor] = layer.y
                clearances[cursor] = layer.clearance.toByte()
                cursor++
            }
        }
        return cursor
    }

    private fun terrainIndex(x: Int, z: Int): Int = (z + 1) * (width + 2) + x + 1
}

private const val MARGIN_PAD = 2
private const val STRAIGHT_ANGLE_DEGREES = 180f
private const val HALF = 0.5f
private const val TRIANGLE_AXES = 3
private const val BYTE_MASK = 0xFF
private const val INITIAL_CELL_LAYERS = 2
private const val MAX_LAYERS_PER_CELL = 15
private const val LAYER_MERGE_EPS = 0.05f
private const val NORMAL_EPSILON = 1e-6f
private const val SLOPE_EPSILON = 1e-4f
private const val MAX_CHAMFER_PASSES = 8
private const val ORTHOGONAL = NavClearance.UNITS_PER_SAMPLE
private const val DIAGONAL = 4
private val SQRT2 = sqrt(2f)
