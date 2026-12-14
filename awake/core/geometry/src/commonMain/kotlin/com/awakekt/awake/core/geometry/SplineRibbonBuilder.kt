/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.geometry

import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** Cross-section profile extruded along a procedural spline ribbon. */
enum class RibbonCrossSection {
    /** Arched quad ribbon suited for cel-shaded strands, cloth ribbons, or alpha hair cards. */
    Flat,

    /** Four-sided tapered diamond prism suited for volumetric stylized locks and spikes. */
    Diamond,

    /** Six-sided tapered tube suited for sculpted painted locks, braids, cords, or tails. */
    Hexagonal,
}

/** Taper, cross-section, and color profile for a [RibbonStrandSpec]. */
data class RibbonProfile(
    /** Ribbon width at the root (`t = 0`) in meters. */
    val rootWidth: Float = 0.04f,
    /** Ribbon width at the tip (`t = 1`) in meters. */
    val tipWidth: Float = 0.004f,
    /** Ribbon depth thickness at the root (`t = 0`) in meters. */
    val rootThickness: Float = 0.015f,
    /** Ribbon depth thickness at the tip (`t = 1`) in meters. */
    val tipThickness: Float = 0.002f,
    /** Cross-section geometry extruded along each spline ring. */
    val crossSection: RibbonCrossSection = RibbonCrossSection.Diamond,
    /** Subtle convex arch factor applied to [RibbonCrossSection.Flat] ribbons. */
    val archCurve: Float = 0.25f,
) {
    init {
        require(rootWidth > 0f && tipWidth >= 0f) { "Ribbon widths must be valid: root=$rootWidth, tip=$tipWidth" }
        require(rootThickness >= 0f && tipThickness >= 0f) {
            "Ribbon thicknesses must be non-negative: root=$rootThickness, tip=$tipThickness"
        }
    }
}

/** Root-to-tip linear RGB vertex color gradient (useful for scalp/root AO darkening). */
data class RibbonColorGradient(
    /** Root red channel in `[0, 1]`. */
    val rootR: Float = 0.85f,
    /** Root green channel in `[0, 1]`. */
    val rootG: Float = 0.85f,
    /** Root blue channel in `[0, 1]`. */
    val rootB: Float = 0.85f,
    /** Tip red channel in `[0, 1]`. */
    val tipR: Float = 1f,
    /** Tip green channel in `[0, 1]`. */
    val tipG: Float = 1f,
    /** Tip blue channel in `[0, 1]`. */
    val tipB: Float = 1f,
)

/**
 * Declarative specification of one extruded spline strand.
 *
 * @property controlPoints Flattened 3D control points (`count * 3` floats, at least 2 points).
 * @property segments Lengthwise subdivisions along the spline (`>= 2`).
 * @property profile Cross-section shape and width/thickness taper.
 * @property rollRad Initial cross-section roll angle in radians.
 * @property twistRad Additional twist accumulated linearly from root (`t = 0`) to tip (`t = 1`).
 * @property colorGradient Root-to-tip vertex color gradient.
 * @property boneChain Optional ordered joint indices from root to tip for smooth automatic skinning.
 */
class RibbonStrandSpec(
    val controlPoints: FloatArray,
    val segments: Int = 12,
    val profile: RibbonProfile = RibbonProfile(),
    val rollRad: Float = 0f,
    val twistRad: Float = 0f,
    val colorGradient: RibbonColorGradient = RibbonColorGradient(),
    val boneChain: IntArray = IntArray(0),
) {
    /** Number of 3D control points encoded in [controlPoints]. */
    val pointCount: Int get() = controlPoints.size / VEC3_STRIDE

    init {
        require(controlPoints.size >= MIN_POINTS * VEC3_STRIDE && controlPoints.size % VEC3_STRIDE == 0) {
            "controlPoints must hold at least $MIN_POINTS 3D points (got ${controlPoints.size} floats)"
        }
        require(segments >= MIN_SEGMENTS) { "segments must be >= $MIN_SEGMENTS (got $segments)" }
    }

    private companion object {
        const val VEC3_STRIDE = 3
        const val MIN_POINTS = 2
        const val MIN_SEGMENTS = 2
    }
}

/**
 * Generated triangulated ribbon mesh carrying positions, unit normals, UVs, vertex colors,
 * triangle indices, and 4-bone skeletal skin weights.
 */
class GeneratedRibbonMesh(
    /** Interleaved 3D vertex positions (`vertexCount * 3` floats). */
    val positions: FloatArray,
    /** Interleaved unit vertex normals (`vertexCount * 3` floats). */
    val normals: FloatArray,
    /** Interleaved 2D texture coordinates (`vertexCount * 2` floats). */
    val uvs: FloatArray,
    /** Interleaved linear RGB vertex colors (`vertexCount * 3` floats). */
    val colors: FloatArray,
    /** Triangle index list (`triangleCount * 3` indices). */
    val indices: IntArray,
    /** Four skeletal joint indices per vertex (`vertexCount * 4` ints). */
    val jointIndices: IntArray,
    /** Four normalized skeletal skin weights per vertex (`vertexCount * 4` floats). */
    val jointWeights: FloatArray,
) {
    /** Total vertex count. */
    val vertexCount: Int get() = positions.size / VEC3_STRIDE

    /** Total triangle count. */
    val triangleCount: Int get() = indices.size / VEC3_STRIDE

    private companion object {
        const val VEC3_STRIDE = 3
    }
}

/**
 * Engine-neutral procedural 3D spline ribbon builder using parallel-transport (Bishop) frames to
 * prevent Frenet flipping artifacts. Supports flat arched cards, diamond prisms, and hexagonal
 * locks across any art direction, with automatic UVs and smooth bone-chain skinning.
 */
object SplineRibbonBuilder {
    private const val VEC3 = 3
    private const val VEC2 = 2
    private const val VEC4 = 4
    private const val EPS = 1e-6f
    private const val INDICES_PER_QUAD = 6

    /** Generates a single ribbon strand from [spec]. */
    fun buildStrand(spec: RibbonStrandSpec): GeneratedRibbonMesh = buildCluster(listOf(spec))

    /** Generates and merges all [strands] into one batched [GeneratedRibbonMesh]. */
    fun buildCluster(strands: List<RibbonStrandSpec>): GeneratedRibbonMesh {
        require(strands.isNotEmpty()) { "At least one RibbonStrandSpec is required" }
        var totalVerts = 0
        var totalIndices = 0
        for (s in strands) {
            val ringVerts = SplineRibbonMath.ringVertexCount(s.profile.crossSection)
            val strips = if (s.profile.crossSection == RibbonCrossSection.Flat) ringVerts - 1 else ringVerts
            totalVerts += (s.segments + 1) * ringVerts
            totalIndices += s.segments * strips * INDICES_PER_QUAD
        }
        val out = MutableMeshBuffers(totalVerts, totalIndices)
        for (s in strands) {
            appendStrand(s, out)
        }
        return GeneratedRibbonMesh(
            positions = out.positions,
            normals = out.normals,
            uvs = out.uvs,
            colors = out.colors,
            indices = out.indices,
            jointIndices = out.jointIndices,
            jointWeights = out.jointWeights,
        )
    }

    private fun appendStrand(spec: RibbonStrandSpec, out: MutableMeshBuffers) {
        val rings = spec.segments + 1
        val samples = SplineRibbonMath.evaluateCatmullRom(spec.controlPoints, spec.pointCount, rings)
        val frames = SplineRibbonMath.computeBishopFrames(samples, rings)
        val ringVerts = SplineRibbonMath.ringVertexCount(spec.profile.crossSection)
        val closed = spec.profile.crossSection != RibbonCrossSection.Flat
        val baseVertex = out.vCursor
        for (r in 0 until rings) {
            val t = r.toFloat() / spec.segments.toFloat()
            writeRing(spec, samples, frames, r, t, ringVerts, out)
        }
        emitIndices(baseVertex, spec.segments, ringVerts, closed, out)
    }

    @Suppress("LongParameterList")
    private fun writeRing(
        spec: RibbonStrandSpec,
        samples: FloatArray,
        frames: BishopFrames,
        ring: Int,
        t: Float,
        ringVerts: Int,
        out: MutableMeshBuffers,
    ) {
        val pOff = ring * VEC3
        val px = samples[pOff]
        val py = samples[pOff + 1]
        val pz = samples[pOff + 2]

        val angle = spec.rollRad + spec.twistRad * t
        val cA = cos(angle)
        val sA = sin(angle)
        val rx = frames.normals[pOff] * cA + frames.binormals[pOff] * sA
        val ry = frames.normals[pOff + 1] * cA + frames.binormals[pOff + 1] * sA
        val rz = frames.normals[pOff + 2] * cA + frames.binormals[pOff + 2] * sA
        val ux = -frames.normals[pOff] * sA + frames.binormals[pOff] * cA
        val uy = -frames.normals[pOff + 1] * sA + frames.binormals[pOff + 1] * cA
        val uz = -frames.normals[pOff + 2] * sA + frames.binormals[pOff + 2] * cA

        val halfW = lerp(spec.profile.rootWidth, spec.profile.tipWidth, t) * 0.5f
        val halfT = lerp(spec.profile.rootThickness, spec.profile.tipThickness, t) * 0.5f
        val cr = lerp(spec.colorGradient.rootR, spec.colorGradient.tipR, t)
        val cg = lerp(spec.colorGradient.rootG, spec.colorGradient.tipG, t)
        val cb = lerp(spec.colorGradient.rootB, spec.colorGradient.tipB, t)

        for (k in 0 until ringVerts) {
            val uCoord = if (ringVerts > 1) k.toFloat() / (ringVerts - 1).toFloat() else 0.5f
            val localX = SplineRibbonMath.sectionX(spec.profile.crossSection, k, halfW)
            val localY = SplineRibbonMath.sectionY(spec.profile.crossSection, k, halfT, spec.profile.archCurve)
            val nLocalX = SplineRibbonMath.sectionNormalX(spec.profile.crossSection, k)
            val nLocalY = SplineRibbonMath.sectionNormalY(spec.profile.crossSection, k)
            var vnx = rx * nLocalX + ux * nLocalY
            var vny = ry * nLocalX + uy * nLocalY
            var vnz = rz * nLocalX + uz * nLocalY
            val nLen = sqrt(vnx * vnx + vny * vny + vnz * vnz)
            if (nLen > EPS) {
                vnx /= nLen
                vny /= nLen
                vnz /= nLen
            } else {
                vny = 1f
            }
            val vi = out.vCursor++
            val v3 = vi * VEC3
            out.positions[v3] = px + rx * localX + ux * localY
            out.positions[v3 + 1] = py + ry * localX + uy * localY
            out.positions[v3 + 2] = pz + rz * localX + uz * localY
            out.normals[v3] = vnx
            out.normals[v3 + 1] = vny
            out.normals[v3 + 2] = vnz
            out.colors[v3] = cr
            out.colors[v3 + 1] = cg
            out.colors[v3 + 2] = cb
            out.uvs[vi * VEC2] = uCoord
            out.uvs[vi * VEC2 + 1] = t
            writeBoneWeights(spec.boneChain, t, vi * VEC4, out.jointIndices, out.jointWeights)
        }
    }

    private fun writeBoneWeights(
        chain: IntArray,
        t: Float,
        offset: Int,
        outJoints: IntArray,
        outWeights: FloatArray,
    ) {
        if (chain.isEmpty()) {
            outJoints[offset] = 0
            outWeights[offset] = 1f
            return
        }
        if (chain.size == 1) {
            outJoints[offset] = chain[0]
            outWeights[offset] = 1f
            return
        }
        val scaled = t.coerceIn(0f, 1f) * (chain.size - 1)
        val idx0 = floor(scaled).toInt().coerceIn(0, chain.size - 2)
        val w1 = (scaled - idx0).coerceIn(0f, 1f)
        outJoints[offset] = chain[idx0]
        outJoints[offset + 1] = chain[idx0 + 1]
        outWeights[offset] = 1f - w1
        outWeights[offset + 1] = w1
    }

    private fun emitIndices(
        baseVertex: Int,
        segments: Int,
        ringVerts: Int,
        closed: Boolean,
        out: MutableMeshBuffers,
    ) {
        val strips = if (closed) ringVerts else ringVerts - 1
        for (s in 0 until segments) {
            val row0 = baseVertex + s * ringVerts
            val row1 = baseVertex + (s + 1) * ringVerts
            for (k in 0 until strips) {
                val nextK = (k + 1) % ringVerts
                val i0 = row0 + k
                val i1 = row0 + nextK
                val i2 = row1 + k
                val i3 = row1 + nextK
                out.indices[out.iCursor++] = i0
                out.indices[out.iCursor++] = i2
                out.indices[out.iCursor++] = i1
                out.indices[out.iCursor++] = i1
                out.indices[out.iCursor++] = i2
                out.indices[out.iCursor++] = i3
            }
        }
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private class MutableMeshBuffers(totalVerts: Int, totalIndices: Int) {
        val positions = FloatArray(totalVerts * VEC3)
        val normals = FloatArray(totalVerts * VEC3)
        val uvs = FloatArray(totalVerts * VEC2)
        val colors = FloatArray(totalVerts * VEC3)
        val indices = IntArray(totalIndices)
        val jointIndices = IntArray(totalVerts * VEC4)
        val jointWeights = FloatArray(totalVerts * VEC4)
        var vCursor = 0
        var iCursor = 0
    }
}
