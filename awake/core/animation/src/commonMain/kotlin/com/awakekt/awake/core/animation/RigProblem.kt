/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

/**
 * Describes a structural, mathematical, skinning, symmetry, or anatomical problem found in a
 * [Skeleton] or its [Skin].
 *
 * Asset-time diagnostic mirroring `MeshProblem` in `:awake:core:geometry`: reports every fault
 * rather than throwing on the first, because rig export issues typically occur in families.
 *
 * @property kind Category of rig problem detected.
 * @property severity Whether the issue breaks runtime/GPU evaluation ([RigProblemSeverity.Error]) or signals an authoring smell ([RigProblemSeverity.Warning]).
 * @property detail Human-readable explanation with the measured values that triggered this finding.
 * @property boneIndex Zero-based index into [Skeleton.bones] for the offending bone, or `null` for whole-rig findings.
 * @property boneName Optional authored name of the offending bone, when available.
 */
data class RigProblem(
    val kind: Kind,
    val severity: RigProblemSeverity,
    val detail: String,
    val boneIndex: Int? = null,
    val boneName: String? = null,
) {
    /** Categories of issues detected by [validate] and [matchProfile]. */
    enum class Kind {
        /** Skeleton has no bones or no root bones. */
        EmptySkeleton,

        /** A root index points outside [Skeleton.bones]. */
        InvalidRoot,

        /** A bone's child list references an index outside [Skeleton.bones]. */
        InvalidChild,

        /** Hierarchy contains a parent-child cycle. */
        Cycle,

        /** One bone is listed as a child of more than one parent bone. */
        DuplicateParent,

        /** A bone cannot be reached from any entry in [Skeleton.roots]. */
        UnreachableBone,

        /** A bone transform or inverse bind matrix contains NaN or infinite values. */
        NotFinite,

        /** A bone rotation quaternion is zero or noticeably non-unit. */
        InvalidRotation,

        /** A bone scale has a negative component (mirrored transform that flips normals and breaks IK/ragdoll frames). */
        NegativeScale,

        /** A bone carries noticeably non-uniform scale, which introduces shear into rotated children. */
        NonUniformScale,

        /** A bone scale sits far outside unit scale (for example, unapplied 0.01 or 100 cm-to-m export scale). */
        ExtremeScale,

        /** A non-terminal or skinned child bone sits at effectively zero distance from its parent. */
        ZeroLengthBone,

        /** A bone segment is dramatically longer than the skeleton's typical segment length. */
        OutlierBoneLength,

        /** A skin joint index is out of bounds or mismatched with inverse bind matrix count. */
        InvalidSkinJoint,

        /** Skin joint count exceeds the configured GPU joint-palette limit. */
        JointCountLimit,

        /** A skin's inverse bind matrix is singular and cannot be inverted back to bind space. */
        SingularInverseBind,

        /** `bindGlobal * inverseBind` deviates materially from identity. */
        InverseBindMismatch,

        /** A vertex references a joint index outside the skin's joint list or carries negative/non-finite weight. */
        InvalidVertexWeight,

        /** A vertex has zero total skin weight and will collapse or stay pinned at the origin. */
        ZeroVertexWeight,

        /** A vertex's skin weights do not sum to 1.0 within tolerance. */
        UnnormalizedVertexWeight,

        /** Paired Left/Right bones disagree significantly in length or child topology. */
        SymmetryMismatch,

        /** A required bone slot in a [RigProfile] was not found in the skeleton. */
        MissingProfileBone,

        /** Two mapped profile bones violate expected vertical ordering (for example, head below hips). */
        AnatomyOrder,

        /** A mapped left/right profile pair sits on the same side of the skeleton's symmetry plane. */
        AnatomySide,
    }
}

/** Severity level of a [RigProblem]. */
enum class RigProblemSeverity {
    /** Breaks skinning, math invariants, or GPU limits and should be fixed before shipping. */
    Error,

    /** Authoring or exporter anomaly that may deform unexpectedly (such as symmetry or anatomy drift). */
    Warning,
}

/**
 * Thresholds governing [Skeleton.validate] and [validateSkinWeights].
 *
 * @property maxJoints Maximum GPU skinning joint count before flagging [RigProblem.Kind.JointCountLimit] (matches Awake's 64-joint shader palette).
 * @property minBoneScale Minimum expected positive bone scale component before warning of extreme scaling.
 * @property maxBoneScale Maximum expected bone scale component before warning of extreme scaling.
 * @property nonUniformScaleTolerance Relative tolerance `(max - min) / max` before flagging non-uniform bone scale.
 * @property zeroLengthEpsilon Bind-pose distance below which a parent-to-child segment counts as collapsed.
 * @property outlierLengthRatio Multiplier over the median positive segment length above which a bone is flagged as an outlier.
 * @property symmetryToleranceRatio Maximum allowed relative length difference `|L - R| / max(L, R)` for paired Left/Right bones.
 * @property inverseBindTolerance Maximum elementwise deviation from identity for `bindGlobal * inverseBind`.
 * @property rotationTolerance Allowed deviation of a bone quaternion's norm from 1.0.
 * @property weightTolerance Allowed deviation of a vertex's total skin weight from 1.0.
 */
data class RigValidationConfig(
    val maxJoints: Int = DEFAULT_MAX_JOINTS,
    val minBoneScale: Float = DEFAULT_MIN_BONE_SCALE,
    val maxBoneScale: Float = DEFAULT_MAX_BONE_SCALE,
    val nonUniformScaleTolerance: Float = DEFAULT_NON_UNIFORM_TOLERANCE,
    val zeroLengthEpsilon: Float = DEFAULT_ZERO_LENGTH_EPSILON,
    val outlierLengthRatio: Float = DEFAULT_OUTLIER_LENGTH_RATIO,
    val symmetryToleranceRatio: Float = DEFAULT_SYMMETRY_TOLERANCE_RATIO,
    val inverseBindTolerance: Float = DEFAULT_INVERSE_BIND_TOLERANCE,
    val rotationTolerance: Float = DEFAULT_ROTATION_TOLERANCE,
    val weightTolerance: Float = DEFAULT_WEIGHT_TOLERANCE,
) {
    init {
        require(maxJoints > 0) { "maxJoints must be positive, got $maxJoints." }
        require(minBoneScale.isFinite() && minBoneScale > 0f) { "minBoneScale must be positive, got $minBoneScale." }
        require(maxBoneScale.isFinite() && maxBoneScale >= minBoneScale) { "maxBoneScale must be >= minBoneScale." }
        require(outlierLengthRatio.isFinite() && outlierLengthRatio > 1f) { "outlierLengthRatio must be > 1, got $outlierLengthRatio." }
        require(symmetryToleranceRatio.isFinite() && symmetryToleranceRatio in 0f..1f) {
            "symmetryToleranceRatio must be in 0..1, got $symmetryToleranceRatio."
        }
    }

    /** Default validation thresholds matching Awake Core's skinning pipeline. */
    companion object {
        /** Default GPU joint palette cap (`MAX_JOINTS = 64`). */
        const val DEFAULT_MAX_JOINTS: Int = 64

        /** Default lower bound on expected bone scale. */
        const val DEFAULT_MIN_BONE_SCALE: Float = 0.05f

        /** Default upper bound on expected bone scale. */
        const val DEFAULT_MAX_BONE_SCALE: Float = 20f

        /** Default relative non-uniform scale warning threshold. */
        const val DEFAULT_NON_UNIFORM_TOLERANCE: Float = 0.05f

        /** Default collapsed bone segment threshold in skeleton units. */
        const val DEFAULT_ZERO_LENGTH_EPSILON: Float = 1e-4f

        /** Default multiplier over median bone length to flag extreme outlier segments. */
        const val DEFAULT_OUTLIER_LENGTH_RATIO: Float = 8f

        /** Default allowed Left/Right length difference fraction (15%). */
        const val DEFAULT_SYMMETRY_TOLERANCE_RATIO: Float = 0.15f

        /** Default elementwise tolerance for `bindGlobal * inverseBind` vs. identity. */
        const val DEFAULT_INVERSE_BIND_TOLERANCE: Float = 1e-2f

        /** Default allowed quaternion unit-length tolerance. */
        const val DEFAULT_ROTATION_TOLERANCE: Float = 1e-2f

        /** Default allowed vertex skin-weight sum deviation from 1.0. */
        const val DEFAULT_WEIGHT_TOLERANCE: Float = 1e-2f
    }
}

/** Returns `true` when any finding in this list has [RigProblemSeverity.Error]. */
fun List<RigProblem>.hasErrors(): Boolean = any { it.severity == RigProblemSeverity.Error }

/** Returns only the [RigProblemSeverity.Error] findings from this list. */
fun List<RigProblem>.errors(): List<RigProblem> = filter { it.severity == RigProblemSeverity.Error }

/** Returns only the [RigProblemSeverity.Warning] findings from this list. */
fun List<RigProblem>.warnings(): List<RigProblem> = filter { it.severity == RigProblemSeverity.Warning }
