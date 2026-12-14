/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.geometry

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

internal class BishopFrames(
    val normals: FloatArray,
    val binormals: FloatArray,
)

internal object SplineRibbonMath {
    private const val VEC3 = 3
    private const val EPS = 1e-6f
    private const val TWO_PI = 6.283185307179586f
    private const val FLAT_RING_VERTS = 3
    private const val DIAMOND_RING_VERTS = 4
    private const val HEX_RING_VERTS = 6

    fun ringVertexCount(section: RibbonCrossSection): Int = when (section) {
        RibbonCrossSection.Flat -> FLAT_RING_VERTS
        RibbonCrossSection.Diamond -> DIAMOND_RING_VERTS
        RibbonCrossSection.Hexagonal -> HEX_RING_VERTS
    }

    fun sectionX(section: RibbonCrossSection, k: Int, halfW: Float): Float = when (section) {
        RibbonCrossSection.Flat -> when (k) {
            0 -> -halfW
            1 -> 0f
            else -> halfW
        }
        RibbonCrossSection.Diamond -> when (k) {
            0 -> -halfW
            2 -> halfW
            else -> 0f
        }
        RibbonCrossSection.Hexagonal -> cos(k.toFloat() / HEX_RING_VERTS * TWO_PI) * halfW
    }

    fun sectionY(section: RibbonCrossSection, k: Int, halfT: Float, arch: Float): Float = when (section) {
        RibbonCrossSection.Flat -> if (k == 1) halfT * arch else 0f
        RibbonCrossSection.Diamond -> when (k) {
            1 -> halfT
            3 -> -halfT
            else -> 0f
        }
        RibbonCrossSection.Hexagonal -> sin(k.toFloat() / HEX_RING_VERTS * TWO_PI) * halfT
    }

    fun sectionNormalX(section: RibbonCrossSection, k: Int): Float = when (section) {
        RibbonCrossSection.Flat -> when (k) {
            0 -> -0.35f
            1 -> 0f
            else -> 0.35f
        }
        RibbonCrossSection.Diamond -> when (k) {
            0 -> -1f
            2 -> 1f
            else -> 0f
        }
        RibbonCrossSection.Hexagonal -> cos(k.toFloat() / HEX_RING_VERTS * TWO_PI)
    }

    fun sectionNormalY(section: RibbonCrossSection, k: Int): Float = when (section) {
        RibbonCrossSection.Flat -> 1f
        RibbonCrossSection.Diamond -> when (k) {
            1 -> 1f
            3 -> -1f
            else -> 0f
        }
        RibbonCrossSection.Hexagonal -> sin(k.toFloat() / HEX_RING_VERTS * TWO_PI)
    }

    fun evaluateCatmullRom(pts: FloatArray, count: Int, samples: Int): FloatArray {
        val out = FloatArray(samples * VEC3)
        val segCount = count - 1
        for (s in 0 until samples) {
            val u = s.toFloat() / (samples - 1).toFloat()
            val scaled = u * segCount
            val seg = floor(scaled).toInt().coerceIn(0, segCount - 1)
            val t = (scaled - seg).coerceIn(0f, 1f)
            val i0 = (seg - 1).coerceAtLeast(0) * VEC3
            val i1 = seg * VEC3
            val i2 = (seg + 1).coerceAtMost(count - 1) * VEC3
            val i3 = (seg + 2).coerceAtMost(count - 1) * VEC3
            val t2 = t * t
            val t3 = t2 * t
            val dst = s * VEC3
            for (c in 0 until VEC3) {
                val p0 = pts[i0 + c]
                val p1 = pts[i1 + c]
                val p2 = pts[i2 + c]
                val p3 = pts[i3 + c]
                out[dst + c] = 0.5f * (
                    (2f * p1) +
                        (-p0 + p2) * t +
                        (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
                        (-p0 + 3f * p1 - 3f * p2 + p3) * t3
                    )
            }
        }
        return out
    }

    fun computeBishopFrames(samples: FloatArray, count: Int): BishopFrames {
        val tangents = computeTangents(samples, count)
        val normals = FloatArray(count * VEC3)
        val binormals = FloatArray(count * VEC3)
        seedInitialFrame(tangents, normals, binormals)
        transportFrames(tangents, count, normals, binormals)
        return BishopFrames(normals, binormals)
    }

    private fun computeTangents(samples: FloatArray, count: Int): FloatArray {
        val tangents = FloatArray(count * VEC3)
        for (i in 0 until count) {
            val prev = (i - 1).coerceAtLeast(0) * VEC3
            val next = (i + 1).coerceAtMost(count - 1) * VEC3
            val dx = samples[next] - samples[prev]
            val dy = samples[next + 1] - samples[prev + 1]
            val dz = samples[next + 2] - samples[prev + 2]
            val len = sqrt(dx * dx + dy * dy + dz * dz)
            val dst = i * VEC3
            if (len > EPS) {
                tangents[dst] = dx / len
                tangents[dst + 1] = dy / len
                tangents[dst + 2] = dz / len
            } else {
                tangents[dst + 1] = -1f
            }
        }
        return tangents
    }

    private fun seedInitialFrame(tangents: FloatArray, normals: FloatArray, binormals: FloatArray) {
        val t0x = tangents[0]
        val t0y = tangents[1]
        val t0z = tangents[2]
        val refX = if (abs(t0x) < 0.9f) 1f else 0f
        val refY = if (abs(t0x) < 0.9f) 0f else 1f
        val dot0 = t0x * refX + t0y * refY
        var nx = refX - t0x * dot0
        var ny = refY - t0y * dot0
        var nz = -t0z * dot0
        val n0Len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(EPS)
        nx /= n0Len
        ny /= n0Len
        nz /= n0Len
        writeFrame(0, t0x, t0y, t0z, nx, ny, nz, normals, binormals)
    }

    private fun transportFrames(tangents: FloatArray, count: Int, normals: FloatArray, binormals: FloatArray) {
        for (i in 1 until count) {
            val prev = (i - 1) * VEC3
            val cur = i * VEC3
            val tx = tangents[cur]
            val ty = tangents[cur + 1]
            val tz = tangents[cur + 2]
            val pnx = normals[prev]
            val pny = normals[prev + 1]
            val pnz = normals[prev + 2]
            val proj = pnx * tx + pny * ty + pnz * tz
            var cnx = pnx - tx * proj
            var cny = pny - ty * proj
            var cnz = pnz - tz * proj
            val len = sqrt(cnx * cnx + cny * cny + cnz * cnz)
            if (len > EPS) {
                cnx /= len
                cny /= len
                cnz /= len
            } else {
                cnx = pnx
                cny = pny
                cnz = pnz
            }
            writeFrame(i, tx, ty, tz, cnx, cny, cnz, normals, binormals)
        }
    }

    private fun writeFrame(
        index: Int,
        tx: Float,
        ty: Float,
        tz: Float,
        nx: Float,
        ny: Float,
        nz: Float,
        normals: FloatArray,
        binormals: FloatArray,
    ) {
        val dst = index * VEC3
        normals[dst] = nx
        normals[dst + 1] = ny
        normals[dst + 2] = nz
        binormals[dst] = ty * nz - tz * ny
        binormals[dst + 1] = tz * nx - tx * nz
        binormals[dst + 2] = tx * ny - ty * nx
    }
}
