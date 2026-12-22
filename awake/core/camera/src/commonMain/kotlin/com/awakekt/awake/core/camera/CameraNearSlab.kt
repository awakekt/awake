/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.camera

import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Reusable zero-allocation geometric representation of a camera's near-clip frustum slab
 * (`[0 .. near]` in front of [Lens.eye]), used to compute signed clearance from vertical character
 * capsules so meshes can fade out before the near plane slices through them.
 *
 * Call [prepare] once per frame from the active camera [Lens], then query [mayBeNear],
 * [capsuleClearance], or [capsuleOpacity] for each candidate character with zero allocations.
 *
 * @property fadeStart Clearance distance in world units where fading begins (`opacity == 1f`).
 * @property fadeEnd Clearance distance in world units where fading reaches full transparency (`0f`).
 * @property assumedAspect Horizontal-to-vertical aspect ratio assumed for the near-plane half-width.
 * @property minCapsuleRadius Floor applied to capsule horizontal radius before scaling.
 * @property headPadding Extra upward padding above the capsule top (for heads, helmets, or hair).
 */
class CameraNearSlab(
    val fadeStart: Float = DEFAULT_FADE_START,
    val fadeEnd: Float = DEFAULT_FADE_END,
    val assumedAspect: Float = DEFAULT_ASSUMED_ASPECT,
    val minCapsuleRadius: Float = DEFAULT_MIN_CAPSULE_RADIUS,
    val headPadding: Float = DEFAULT_HEAD_PADDING,
) {
    init {
        require(fadeStart.isFinite() && fadeEnd.isFinite() && fadeStart > fadeEnd) {
            "fadeStart ($fadeStart) must be finite and greater than fadeEnd ($fadeEnd)"
        }
        require(assumedAspect.isFinite() && assumedAspect > 0f) {
            "assumedAspect must be finite and positive: $assumedAspect"
        }
        require(minCapsuleRadius.isFinite() && minCapsuleRadius >= 0f) {
            "minCapsuleRadius must be finite and non-negative: $minCapsuleRadius"
        }
        require(headPadding.isFinite() && headPadding >= 0f) {
            "headPadding must be finite and non-negative: $headPadding"
        }
    }

    private val fadeRange: Float = fadeStart - fadeEnd

    /** Camera eye X coordinate from the last [prepare] call. */
    var eyeX: Float = 0f
        private set

    /** Camera eye Y coordinate from the last [prepare] call. */
    var eyeY: Float = 0f
        private set

    /** Camera eye Z coordinate from the last [prepare] call. */
    var eyeZ: Float = 0f
        private set

    /** Camera near-plane distance from the last [prepare] call. */
    var near: Float = 0f
        private set

    private var fwdX: Float = 0f
    private var fwdY: Float = 0f
    private var fwdZ: Float = 0f
    private var rightX: Float = 1f
    private var rightY: Float = 0f
    private var rightZ: Float = 0f
    private var upX: Float = 0f
    private var upY: Float = 1f
    private var upZ: Float = 0f
    private var fovSlope: Float = 0f
    private var nearRadius: Float = 0f

    /** Builds the orthonormal camera basis from [lens]; returns `false` when eye and center coincide. */
    fun prepare(lens: Lens): Boolean {
        eyeX = lens.eye.x
        eyeY = lens.eye.y
        eyeZ = lens.eye.z
        val dx = lens.center.x - eyeX
        val dy = lens.center.y - eyeY
        val dz = lens.center.z - eyeZ
        val lenSq = dx * dx + dy * dy + dz * dz
        if (lenSq <= MIN_LEN_SQ) return false
        val invLen = 1f / sqrt(lenSq)
        fwdX = dx * invLen
        fwdY = dy * invLen
        fwdZ = dz * invLen
        buildRightAndUp(lens.up.x, lens.up.y, lens.up.z)
        near = lens.near.coerceAtLeast(0f)
        fovSlope = tan(lens.fovYRadians * HALF).coerceAtLeast(0f)
        val halfH = near * fovSlope
        val halfW = halfH * assumedAspect
        nearRadius = sqrt(near * near + halfW * halfW + halfH * halfH)
        return true
    }

    /** Fast squared-distance cull before running exact frustum-slab clearance on a capsule. */
    fun mayBeNear(cx: Float, cy: Float, cz: Float, reach: Float): Boolean {
        val dx = cx - eyeX
        val dy = cy - eyeY
        val dz = cz - eyeZ
        val limit = nearRadius + reach + fadeStart
        return dx * dx + dy * dy + dz * dz <= limit * limit
    }

    /**
     * Signed clearance from a vertical capsule spanning `bottomY..topY` at `(cx, cz)` with
     * horizontal [radius] to the camera's near-clip frustum slab. Values `<= 0` mean the near-clip
     * frustum intersects the capsule surface.
     */
    fun capsuleClearance(cx: Float, bottomY: Float, topY: Float, cz: Float, radius: Float): Float {
        val rx = eyeX - cx
        val rz = eyeZ - cz
        val horizSq = fwdX * fwdX + fwdZ * fwdZ
        val tFree = if (horizSq > MIN_LEN_SQ) (-(rx * fwdX + rz * fwdZ) / horizSq).coerceIn(0f, near) else 0f
        val yFree = (eyeY + fwdY * tFree).coerceIn(bottomY, topY)
        val yNear = (eyeY + fwdY * near).coerceIn(bottomY, topY)
        val cFree = pointClearance(cx, yFree, cz, radius)
        val cNear = pointClearance(cx, yNear, cz, radius)
        val cBottom = pointClearance(cx, bottomY, cz, radius)
        val cTop = pointClearance(cx, topY, cz, radius)
        return minOf(minOf(cFree, cNear), minOf(cBottom, cTop))
    }

    /**
     * Evaluates near-slab target opacity (`1f` when clear, down to `0f` before the near plane
     * clips) for an upright capsule centered at [position].
     */
    fun capsuleOpacity(
        position: Vec3f,
        scale: Float = 1f,
        shapeRadius: Float = minCapsuleRadius,
        shapeHalfHeight: Float = DEFAULT_HALF_HEIGHT,
    ): Float {
        val s = scale.coerceAtLeast(MIN_SCALE)
        val radius = maxOf(shapeRadius, minCapsuleRadius) * s
        val halfSpan = (shapeHalfHeight + shapeRadius) * s
        val reach = halfSpan + radius + headPadding * s
        val clearance = if (mayBeNear(position.x, position.y, position.z, reach)) {
            capsuleClearance(position.x, position.y - halfSpan, position.y + halfSpan + headPadding * s, position.z, radius)
        } else {
            fadeStart
        }
        return if (clearance >= fadeStart) 1f else opacityForClearance(clearance)
    }

    /** Maps signed near-slab [clearance] to target opacity (`1f` clear, `0f` at or inside [fadeEnd]). */
    fun opacityForClearance(clearance: Float): Float = ((clearance - fadeEnd) / fadeRange).coerceIn(0f, 1f)

    private fun pointClearance(px: Float, py: Float, pz: Float, radius: Float): Float {
        val dx = px - eyeX
        val dy = py - eyeY
        val dz = pz - eyeZ
        val depth = dx * fwdX + dy * fwdY + dz * fwdZ
        val side = abs(dx * rightX + dy * rightY + dz * rightZ)
        val vert = abs(dx * upX + dy * upY + dz * upZ)
        val outsideDepth = when {
            depth < 0f -> -depth
            depth > near -> depth - near
            else -> 0f
        }
        val clampedDepth = depth.coerceIn(0f, near)
        val halfH = clampedDepth * fovSlope
        val halfW = halfH * assumedAspect
        val outsideX = (side - halfW).coerceAtLeast(0f)
        val outsideY = (vert - halfH).coerceAtLeast(0f)
        val dist = sqrt(outsideDepth * outsideDepth + outsideX * outsideX + outsideY * outsideY)
        return dist - radius
    }

    private fun buildRightAndUp(refUpX: Float, refUpY: Float, refUpZ: Float) {
        var rx = fwdY * refUpZ - fwdZ * refUpY
        var ry = fwdZ * refUpX - fwdX * refUpZ
        var rz = fwdX * refUpY - fwdY * refUpX
        var rLenSq = rx * rx + ry * ry + rz * rz
        if (rLenSq <= MIN_LEN_SQ) {
            rx = -fwdZ
            ry = 0f
            rz = fwdX
            rLenSq = rx * rx + rz * rz
        }
        if (rLenSq > MIN_LEN_SQ) {
            val invR = 1f / sqrt(rLenSq)
            rightX = rx * invR
            rightY = ry * invR
            rightZ = rz * invR
        } else {
            rightX = 1f
            rightY = 0f
            rightZ = 0f
        }
        upX = rightY * fwdZ - rightZ * fwdY
        upY = rightZ * fwdX - rightX * fwdZ
        upZ = rightX * fwdY - rightY * fwdX
    }

    /** Neutral starting defaults for [CameraNearSlab]. */
    companion object {
        /** Default clearance distance in world units where near-plane fading starts. */
        const val DEFAULT_FADE_START: Float = 0.45f

        /** Default clearance distance in world units where opacity reaches zero. */
        const val DEFAULT_FADE_END: Float = 0.08f

        /** Default aspect ratio assumed when sizing the near-plane slab width. */
        const val DEFAULT_ASSUMED_ASPECT: Float = 1.8f

        /** Default minimum capsule radius before scaling. */
        const val DEFAULT_MIN_CAPSULE_RADIUS: Float = 0.40f

        /** Default upward head padding in world units. */
        const val DEFAULT_HEAD_PADDING: Float = 0.12f

        /** Default capsule cylinder half-height in world units. */
        const val DEFAULT_HALF_HEIGHT: Float = 0.50f

        private const val HALF = 0.5f
        private const val MIN_LEN_SQ = 1e-8f
        private const val MIN_SCALE = 0.25f
    }
}
