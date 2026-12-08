/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

/**
 * Immutable configuration for [SplineIkSolver].
 *
 * @property aimAxis Local bone axis aligned with the spline's forward tangent (default [BoneAxis.PosY]).
 * @property upAxis Local bone axis aligned with the transported/twisted ribbon up normal (default [BoneAxis.PosZ]).
 * @property stretchMode How bone positions and scales respond when spline length differs from rest length.
 * @property subdivisionsPerSegment Arc-length lookup samples per spline segment (at least 1).
 * @property alpha Catmull-Rom parameterization exponent (`0.5f` = centripetal, `0f` = uniform, `1f` = chordal).
 * @property minVolumeScale Lower clamp for lateral volume-preservation scale in [SplineStretchMode.StretchVolumePreserving].
 * @property maxVolumeScale Upper clamp for lateral volume-preservation scale in [SplineStretchMode.StretchVolumePreserving].
 */
data class SplineIkConfig(
    val aimAxis: BoneAxis = BoneAxis.PosY,
    val upAxis: BoneAxis = BoneAxis.PosZ,
    val stretchMode: SplineStretchMode = SplineStretchMode.StretchToFit,
    val subdivisionsPerSegment: Int = DEFAULT_SUBDIVISIONS,
    val alpha: Float = DEFAULT_ALPHA,
    val minVolumeScale: Float = DEFAULT_MIN_VOLUME_SCALE,
    val maxVolumeScale: Float = DEFAULT_MAX_VOLUME_SCALE,
) {
    init {
        require(!aimAxis.isParallelTo(upAxis)) {
            "SplineIkConfig aimAxis ($aimAxis) and upAxis ($upAxis) must be perpendicular."
        }
        require(subdivisionsPerSegment >= 1) {
            "SplineIkConfig subdivisionsPerSegment must be at least 1, got $subdivisionsPerSegment."
        }
        require(alpha.isFinite() && alpha in 0f..1f) {
            "SplineIkConfig alpha must be in 0..1, got $alpha."
        }
        require(minVolumeScale.isFinite() && minVolumeScale > 0f) {
            "SplineIkConfig minVolumeScale must be positive, got $minVolumeScale."
        }
        require(maxVolumeScale.isFinite() && maxVolumeScale >= minVolumeScale) {
            "SplineIkConfig maxVolumeScale ($maxVolumeScale) must be >= minVolumeScale ($minVolumeScale)."
        }
    }

    /** Default constants for [SplineIkConfig]. */
    companion object {
        /** Default arc-length samples per spline segment. */
        const val DEFAULT_SUBDIVISIONS: Int = 16

        /** Centripetal Catmull-Rom exponent eliminating cusps and self-intersections. */
        const val DEFAULT_ALPHA: Float = 0.5f

        /** Default minimum lateral scale factor when stretching under volume preservation. */
        const val DEFAULT_MIN_VOLUME_SCALE: Float = 0.5f

        /** Default maximum lateral scale factor when squashing under volume preservation. */
        const val DEFAULT_MAX_VOLUME_SCALE: Float = 2.0f
    }
}

/**
 * Signed local coordinate axis of a [Bone], used by [SplineIkConfig] to identify which local axis
 * points along the spline tangent and which carries the ribbon's reference up direction.
 */
enum class BoneAxis(
    internal val component: Int,
    internal val sign: Float,
) {
    /** Positive local X axis `(+1, 0, 0)`. */
    PosX(component = 0, sign = 1f),

    /** Negative local X axis `(-1, 0, 0)`. */
    NegX(component = 0, sign = -1f),

    /** Positive local Y axis `(0, +1, 0)`. */
    PosY(component = 1, sign = 1f),

    /** Negative local Y axis `(0, -1, 0)`. */
    NegY(component = 1, sign = -1f),

    /** Positive local Z axis `(0, 0, +1)`. */
    PosZ(component = 2, sign = 1f),

    /** Negative local Z axis `(0, 0, -1)`. */
    NegZ(component = 2, sign = -1f),
    ;

    internal fun isParallelTo(other: BoneAxis): Boolean = component == other.component
}

/**
 * How [SplineIkSolver] distributes bones when the target spline's arc length differs from the
 * chain's authored [SplineIkSolver.restLength].
 */
enum class SplineStretchMode {
    /**
     * Preserves each segment's authored rest length along the spline arc length. If the chain is
     * longer than the spline, trailing bones extrapolate smoothly along the end tangent.
     */
    PreserveLength,

    /**
     * Redistributes every bone proportionally across the full spline arc length (`0..totalLength`)
     * without changing cross-section thickness.
     */
    StretchToFit,

    /**
     * Stretches bones across the full spline arc length like [StretchToFit] and applies
     * inverse-square-root lateral squash/stretch (`1 / sqrt(stretch)`) clamped to
     * `[SplineIkConfig.minVolumeScale, SplineIkConfig.maxVolumeScale]` to preserve approximate
     * mesh volume.
     */
    StretchVolumePreserving,
}
