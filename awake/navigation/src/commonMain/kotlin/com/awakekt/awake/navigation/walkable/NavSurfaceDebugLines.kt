/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MatchingDeclarationName", "TooManyFunctions")

package com.awakekt.awake.navigation.walkable

import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.diagnostics.DebugLines
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.navigation.grid.BLOCKED_COLOR
import com.awakekt.awake.navigation.grid.BLOCKED_COLOR_ALTERNATE
import com.awakekt.awake.navigation.grid.CELL_OUTLINE_COLOR
import com.awakekt.awake.navigation.grid.NavGroundHeight
import com.awakekt.awake.render.renderer.LineSegment
import kotlin.math.min

/**
 * World-space debug wireframes for a baked [NavSurfaceTile]: crosses on blocked samples, optional
 * clearance markers (highlighting narrow margins for [agent]), and an optional [NavPath] polyline
 * ending in a goal cross (#1810).
 *
 * @param tile The baked surface tile to visualise.
 * @param surfaceAt Resolves ground elevation at world `(x, z)` so markers sit above terrain.
 * @param path Optional routed [NavPath] drawn at each waypoint's stored elevation.
 * @param agent Optional agent whose [NavAgent.requiredClearance] distinguishes narrow walkable
 *   samples from wide-open ones.
 * @param showClearance When true, also draws clearance ticks on standable samples.
 * @return Debug [LineSegment] list ready to merge into `Renderer.drawDebugLines`.
 */
fun navSurfaceDebugLines(
    tile: NavSurfaceTile,
    surfaceAt: (x: Float, z: Float) -> Float,
    path: NavPath? = null,
    agent: NavAgent? = null,
    showClearance: Boolean = false,
): List<LineSegment> = collectSurfaceLines(surfaceAt) { writer, out ->
    writer.write(out, tile, path, agent, showClearance)
}

/**
 * World-space debug wireframes for a [NavTiledSurface]: every loaded tile's blocked samples (in
 * alternating checkerboard colours), tile outlines, optional clearance markers, and an optional
 * [NavPath] (#1810).
 *
 * @param surface The tiled navigation surface to visualise.
 * @param surfaceAt Resolves ground elevation at world `(x, z)`.
 * @param path Optional routed [NavPath].
 * @param agent Optional agent for clearance band thresholds.
 * @param showClearance When true, also draws clearance ticks on standable samples.
 * @return Debug [LineSegment] list.
 */
fun navSurfaceDebugLines(
    surface: NavTiledSurface,
    surfaceAt: (x: Float, z: Float) -> Float,
    path: NavPath? = null,
    agent: NavAgent? = null,
    showClearance: Boolean = false,
): List<LineSegment> = collectSurfaceLines(surfaceAt) { writer, out ->
    writer.write(out, surface, path, agent, showClearance)
}

/**
 * World-space debug wireframes for any [NavSurface] (including [NavLayeredSurfaceTile]) across
 * [region], plus an optional [NavPath] (#1810).
 *
 * On layered surfaces, markers for each walkable layer sit at that layer's stored elevation
 * (`layerHeight`), so bridges and upper floors render at their actual world height.
 *
 * @param surface The surface to inspect.
 * @param region The sample window to draw.
 * @param surfaceAt Resolves ground elevation for blocked cells and single-layer samples.
 * @param path Optional routed [NavPath].
 * @param agent Optional agent for clearance band thresholds.
 * @param showClearance When true, draws clearance markers on standable samples/layers.
 * @return Debug [LineSegment] list.
 */
@Suppress("LongParameterList")
fun navSurfaceDebugLines(
    surface: NavSurface,
    region: NavRegion,
    surfaceAt: (x: Float, z: Float) -> Float,
    path: NavPath? = null,
    agent: NavAgent? = null,
    showClearance: Boolean = false,
): List<LineSegment> = collectSurfaceLines(surfaceAt) { writer, out ->
    writer.write(out, surface, region, path, agent, showClearance)
}

/**
 * Zero-allocation debug line writer for [NavSurface] overlays, matching `NavDebugWriter` so a
 * per-frame `DebugSource` can draw blocked cells, clearance bands, and active [NavPath] routes
 * directly into a [DebugLines] sink without allocating segments (#1810).
 *
 * Reuses two internal [Vec3f] scratch points; call from one thread at a time.
 *
 * @param ground Resolves ground elevation for single-layer samples and blocked columns.
 */
class NavSurfaceDebugWriter(private val ground: NavGroundHeight = NavGroundHeight.FLAT) {
    private val a = Vec3f(0f, 0f, 0f)
    private val b = Vec3f(0f, 0f, 0f)
    private var activeOut: DebugLines = NOOP_DEBUG_LINES
    private var activeArm: Float = MARKER_ARM
    private var activeRequired: Int = 1
    private var activeShowClearance: Boolean = false
    private var activeBlockedColor: Color = BLOCKED_COLOR

    /** Writes blocked markers, optional clearance markers, and optional [path] for [tile]. */
    fun write(
        out: DebugLines,
        tile: NavSurfaceTile,
        path: NavPath? = null,
        agent: NavAgent? = null,
        showClearance: Boolean = false,
    ) {
        val region = NavRegion(tile.originX, tile.originZ, tile.width, tile.depth, tile.sampleSize)
        activeBlockedColor = BLOCKED_COLOR
        writeRegion(out, tile, region, agent, showClearance)
        if (path != null) writePath(out, path)
    }

    /** Writes every resident tile of [surface], each tile's border outline, and optional [path]. */
    fun write(
        out: DebugLines,
        surface: NavTiledSurface,
        path: NavPath? = null,
        agent: NavAgent? = null,
        showClearance: Boolean = false,
    ) {
        for (tz in 0 until surface.tilesZ) {
            for (tx in 0 until surface.tilesX) {
                val tile = surface.tileAt(tx, tz) ?: continue
                val region = NavRegion(tile.originX, tile.originZ, tile.width, tile.depth, tile.sampleSize)
                activeBlockedColor = if ((tx + tz) % 2 == 0) BLOCKED_COLOR else BLOCKED_COLOR_ALTERNATE
                writeRegion(out, tile, region, agent, showClearance)
                writeTileOutline(out, tile)
            }
        }
        if (path != null) writePath(out, path)
    }

    /**
     * Writes blocked markers, optional clearance markers, and optional [path] for [surface] over
     * [region]. Supports both single-layer and layered ([NavSurface.isLayered]) surfaces.
     */
    @Suppress("LongParameterList")
    fun write(
        out: DebugLines,
        surface: NavSurface,
        region: NavRegion,
        path: NavPath? = null,
        agent: NavAgent? = null,
        showClearance: Boolean = false,
    ) {
        activeBlockedColor = BLOCKED_COLOR
        writeRegion(out, surface, region, agent, showClearance)
        if (path != null) writePath(out, path)
    }

    /**
     * Writes [path] as a connected polyline lifted above each waypoint's stored Y coordinate
     * (preserving bridge and upper-floor elevation), ending with a cross on the final waypoint.
     */
    fun writePath(out: DebugLines, path: NavPath, color: Color = SURFACE_PATH_COLOR) {
        if (path.isEmpty) return
        activeOut = out
        try {
            a.set(path.x(0), path.y(0) + ROUTE_LIFT, path.z(0))
            for (i in 1 until path.size) {
                b.set(path.x(i), path.y(i) + ROUTE_LIFT, path.z(i))
                out.line(a, b, color)
                a.set(b)
            }
            val last = path.size - 1
            crossAt(path.x(last), path.y(last) + ROUTE_LIFT, path.z(last), GOAL_ARM, color)
        } finally {
            activeOut = NOOP_DEBUG_LINES
        }
    }

    private fun writeRegion(
        out: DebugLines,
        surface: NavSurface,
        region: NavRegion,
        agent: NavAgent?,
        showClearance: Boolean,
    ) {
        activeOut = out
        activeRequired = agent?.requiredClearance(surface.sampleSize) ?: 1
        activeArm = min(MARKER_ARM, surface.sampleSize * ARM_SCALE)
        activeShowClearance = showClearance
        try {
            val xStart = surface.sampleOf(region.originX, surface.originX)
            val zStart = surface.sampleOf(region.originZ, surface.originZ)
            for (rz in 0 until region.depth) {
                val sz = zStart + rz
                val wz = surface.originZ + sz * surface.sampleSize
                for (rx in 0 until region.width) {
                    val sx = xStart + rx
                    val wx = surface.originX + sx * surface.sampleSize
                    if (surface.isLayered) {
                        writeLayeredSample(surface, sx, sz, wx, wz)
                    } else {
                        writeFlatSample(surface.clearance(sx, sz), wx, wz)
                    }
                }
            }
        } finally {
            activeOut = NOOP_DEBUG_LINES
        }
    }

    private fun writeFlatSample(clearance: Int, wx: Float, wz: Float) {
        val y = ground.heightAt(wx, wz)
        if (y.isNaN()) return
        when {
            clearance == 0 -> crossAt(wx, y + MARKER_LIFT, wz, activeArm, activeBlockedColor)
            clearance < activeRequired -> crossAt(wx, y + MARKER_LIFT, wz, activeArm * NARROW_ARM_SCALE, SURFACE_NARROW_COLOR)
            activeShowClearance -> clearanceTickAt(wx, y + MARKER_LIFT, wz, clearance, SURFACE_CLEAR_COLOR)
        }
    }

    private fun writeLayeredSample(surface: NavSurface, sx: Int, sz: Int, wx: Float, wz: Float) {
        val layers = surface.layerCount(sx, sz)
        val gy = ground.heightAt(wx, wz)
        if (layers == 0) {
            val y = if (gy.isNaN()) 0f else gy
            crossAt(wx, y + MARKER_LIFT, wz, activeArm, activeBlockedColor)
            return
        }
        for (layer in 0 until layers) {
            val y = surface.layerHeight(sx, sz, layer)
            if (y.isNaN()) continue
            val c = surface.layerClearance(sx, sz, layer)
            val elevated = layer > 0 || (!gy.isNaN() && kotlin.math.abs(y - gy) > ELEVATED_LAYER_EPS)
            val baseColor = if (elevated) SURFACE_ELEVATED_LAYER_COLOR else SURFACE_CLEAR_COLOR
            when {
                c == 0 -> crossAt(wx, y + MARKER_LIFT, wz, activeArm, activeBlockedColor)
                c < activeRequired -> crossAt(wx, y + MARKER_LIFT, wz, activeArm * NARROW_ARM_SCALE, SURFACE_NARROW_COLOR)
                activeShowClearance || elevated -> clearanceTickAt(wx, y + MARKER_LIFT, wz, c, baseColor)
            }
        }
    }

    private fun writeTileOutline(out: DebugLines, tile: NavSurfaceTile) {
        val minX = tile.originX
        val minZ = tile.originZ
        val maxX = minX + tile.width * tile.sampleSize
        val maxZ = minZ + tile.depth * tile.sampleSize
        edge(out, minX, minZ, maxX, minZ)
        edge(out, maxX, minZ, maxX, maxZ)
        edge(out, maxX, maxZ, minX, maxZ)
        edge(out, minX, maxZ, minX, minZ)
    }

    private fun edge(out: DebugLines, startX: Float, startZ: Float, endX: Float, endZ: Float) {
        a.set(startX, safeGroundY(startX, startZ) + OUTLINE_LIFT, startZ)
        for (step in 1..OUTLINE_SEGMENTS) {
            val fraction = step.toFloat() / OUTLINE_SEGMENTS
            val x = startX + (endX - startX) * fraction
            val z = startZ + (endZ - startZ) * fraction
            b.set(x, safeGroundY(x, z) + OUTLINE_LIFT, z)
            out.line(a, b, CELL_OUTLINE_COLOR)
            a.set(b)
        }
    }

    private fun safeGroundY(x: Float, z: Float): Float {
        val y = ground.heightAt(x, z)
        return if (y.isNaN()) 0f else y
    }

    private fun crossAt(x: Float, y: Float, z: Float, arm: Float, color: Color) {
        a.set(x - arm, y, z - arm)
        b.set(x + arm, y, z + arm)
        activeOut.line(a, b, color)
        a.set(x - arm, y, z + arm)
        b.set(x + arm, y, z - arm)
        activeOut.line(a, b, color)
    }

    private fun clearanceTickAt(x: Float, y: Float, z: Float, clearance: Int, color: Color) {
        val scale = (clearance.toFloat() / CLEARANCE_FULL_SCALE).coerceIn(MIN_TICK_SCALE, 1f)
        val half = activeArm * scale
        a.set(x - half, y, z)
        b.set(x + half, y, z)
        activeOut.line(a, b, color)
        a.set(x, y, z - half)
        b.set(x, y, z + half)
        activeOut.line(a, b, color)
    }
}

private val NOOP_DEBUG_LINES = DebugLines { _, _, _ -> }

private inline fun collectSurfaceLines(
    noinline surfaceAt: (Float, Float) -> Float,
    emit: (NavSurfaceDebugWriter, DebugLines) -> Unit,
): List<LineSegment> {
    val lines = ArrayList<LineSegment>()
    val writer = NavSurfaceDebugWriter { x, z -> surfaceAt(x, z) }
    val sink = DebugLines { start, end, color -> lines += LineSegment(start.copy(), end.copy(), color) }
    emit(writer, sink)
    return lines
}

/** Debug color for samples walkable by narrow agents but too narrow for the queried agent. */
val SURFACE_NARROW_COLOR: Color = Color(r = 0.95f, g = 0.65f, b = 0.15f)

/** Debug color for standable samples when clearance ticks are enabled. */
val SURFACE_CLEAR_COLOR: Color = Color(r = 0.2f, g = 0.85f, b = 0.45f)

/** Debug color for elevated layers (bridges, upper floors) on a layered [NavSurface]. */
val SURFACE_ELEVATED_LAYER_COLOR: Color = Color(r = 0.2f, g = 0.78f, b = 0.95f)

/** Debug color for [NavPath] polylines drawn by [navSurfaceDebugLines] and [NavSurfaceDebugWriter]. */
val SURFACE_PATH_COLOR: Color = Color(r = 1f, g = 0.85f, b = 0.1f)

private const val MARKER_ARM = 0.35f
private const val ARM_SCALE = 0.35f
private const val NARROW_ARM_SCALE = 0.7f
private const val GOAL_ARM = 0.6f
private const val MARKER_LIFT = 0.05f
private const val ROUTE_LIFT = 0.35f
private const val OUTLINE_LIFT = 0.15f
private const val OUTLINE_SEGMENTS = 8
private const val CLEARANCE_FULL_SCALE = 15f
private const val MIN_TICK_SCALE = 0.25f
private const val ELEVATED_LAYER_EPS = 0.1f
