/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("TooManyFunctions")

package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.inverse
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Checks this [Skeleton] (and optional [skin]) for structural, mathematical, skinning, and
 * Left/Right symmetry faults that silently deform or break skinned rendering, IK, or ragdolls.
 *
 * Asset-time utility: allocates freely and returns every finding rather than throwing on the first.
 *
 * @param skin Optional mesh skin binding to verify joint indices, joint count limits, and inverse bind matrices.
 * @param config Thresholds controlling scale, symmetry, length-outlier, and GPU joint checks.
 * @return Ordered list of all detected [RigProblem] entries, empty when the rig passes all checks.
 */
fun Skeleton.validate(
    skin: Skin? = null,
    config: RigValidationConfig = RigValidationConfig(),
): List<RigProblem> {
    if (bones.isEmpty() || roots.isEmpty()) {
        return listOf(
            RigProblem(
                kind = RigProblem.Kind.EmptySkeleton,
                severity = RigProblemSeverity.Error,
                detail = "Skeleton has ${bones.size} bones and ${roots.size} roots.",
            ),
        )
    }

    val problems = mutableListOf<RigProblem>()
    val hierarchy = validateHierarchy(problems)
    validateBoneTransforms(config, problems)

    val globals = computeBindGlobals()
    validateBoneLengths(hierarchy, globals, skin, config, problems)
    if (skin != null) {
        validateSkin(skin, globals, config, problems)
    }
    validateSymmetry(hierarchy, globals, config, problems)
    return problems
}

/**
 * Checks per-vertex 4-influence skinning arrays (`JOINTS_0` / `WEIGHTS_0`) for out-of-range joints,
 * negative or non-finite weights, zero-weight vertices, and unnormalized weight sums.
 *
 * @param jointIndices Flattened joint indices (`vertexCount * 4`).
 * @param jointWeights Flattened joint weights (`vertexCount * 4`).
 * @param jointCount Total number of joints in the owning [Skin].
 * @param weightTolerance Allowed deviation of each vertex's weight sum from `1.0`.
 * @return List of detected skin-weight [RigProblem] entries.
 */
fun validateSkinWeights(
    jointIndices: IntArray,
    jointWeights: FloatArray,
    jointCount: Int,
    weightTolerance: Float = RigValidationConfig.DEFAULT_WEIGHT_TOLERANCE,
): List<RigProblem> {
    if (jointIndices.size != jointWeights.size || jointIndices.size % JOINTS_PER_VERTEX != 0) {
        return listOf(
            RigProblem(
                kind = RigProblem.Kind.InvalidVertexWeight,
                severity = RigProblemSeverity.Error,
                detail = "Joint indices (${jointIndices.size}) and weights (${jointWeights.size}) must match and be multiples of $JOINTS_PER_VERTEX.",
            ),
        )
    }
    val vertexCount = jointIndices.size / JOINTS_PER_VERTEX
    var invalidCount = 0
    var zeroCount = 0
    var unnormalizedCount = 0
    for (v in 0 until vertexCount) {
        val status = classifyVertexWeight(jointIndices, jointWeights, v * JOINTS_PER_VERTEX, jointCount, weightTolerance)
        when (status) {
            VERTEX_WEIGHT_INVALID -> invalidCount++
            VERTEX_WEIGHT_ZERO -> zeroCount++
            VERTEX_WEIGHT_UNNORMALIZED -> unnormalizedCount++
        }
    }
    return buildSkinWeightProblems(vertexCount, invalidCount, zeroCount, unnormalizedCount, weightTolerance)
}

private fun classifyVertexWeight(
    jointIndices: IntArray,
    jointWeights: FloatArray,
    base: Int,
    jointCount: Int,
    weightTolerance: Float,
): Int {
    var sum = 0f
    for (slot in 0 until JOINTS_PER_VERTEX) {
        val j = jointIndices[base + slot]
        val w = jointWeights[base + slot]
        val badWeight = !w.isFinite() || w < 0f
        val badJoint = w > 0f && j !in 0 until jointCount
        if (badWeight || badJoint) {
            return VERTEX_WEIGHT_INVALID
        }
        sum += w
    }
    return when {
        sum <= WEIGHT_ZERO_EPS -> VERTEX_WEIGHT_ZERO
        abs(sum - 1f) > weightTolerance -> VERTEX_WEIGHT_UNNORMALIZED
        else -> VERTEX_WEIGHT_OK
    }
}

private fun buildSkinWeightProblems(
    vertexCount: Int,
    invalidCount: Int,
    zeroCount: Int,
    unnormalizedCount: Int,
    weightTolerance: Float,
): List<RigProblem> = buildList {
    if (invalidCount > 0) {
        add(
            RigProblem(
                kind = RigProblem.Kind.InvalidVertexWeight,
                severity = RigProblemSeverity.Error,
                detail = "$invalidCount of $vertexCount vertices have out-of-range joint indices or negative/non-finite weights.",
            ),
        )
    }
    if (zeroCount > 0) {
        add(
            RigProblem(
                kind = RigProblem.Kind.ZeroVertexWeight,
                severity = RigProblemSeverity.Error,
                detail = "$zeroCount of $vertexCount vertices have zero total skin weight and will collapse to the origin.",
            ),
        )
    }
    if (unnormalizedCount > 0) {
        add(
            RigProblem(
                kind = RigProblem.Kind.UnnormalizedVertexWeight,
                severity = RigProblemSeverity.Warning,
                detail = "$unnormalizedCount of $vertexCount vertices have skin weights whose sum differs from 1.0 by more than $weightTolerance.",
            ),
        )
    }
}

internal fun Skeleton.computeBindGlobals(): Array<Mat4> {
    val globals = Array(bones.size) { Mat4() }
    val seen = BooleanArray(bones.size)
    fun visit(bone: Int, parent: Mat4?) {
        if (bone !in bones.indices || seen[bone]) return
        seen[bone] = true
        val local = bones[bone].localTransform()
        globals[bone] = if (parent == null) local else Mat4.multiplyColumnMajor(parent, local)
        bones[bone].children.forEach { child -> visit(child, globals[bone]) }
    }
    roots.forEach { root -> visit(root, null) }
    return globals
}

private class HierarchyInfo(
    val parents: IntArray,
    val reachable: BooleanArray,
)

private fun Skeleton.validateHierarchy(problems: MutableList<RigProblem>): HierarchyInfo {
    val parents = collectParents(problems)
    val reachable = detectCyclesAndReachability(problems)
    return HierarchyInfo(parents, reachable)
}

private fun Skeleton.collectParents(problems: MutableList<RigProblem>): IntArray {
    val parents = IntArray(bones.size) { -1 }
    roots.filter { it !in bones.indices }.forEach { r ->
        problems += RigProblem(
            kind = RigProblem.Kind.InvalidRoot,
            severity = RigProblemSeverity.Error,
            detail = "Root index $r is outside 0 until ${bones.size}.",
        )
    }
    for (p in bones.indices) {
        for (child in bones[p].children) {
            when {
                child !in bones.indices -> problems += problem(
                    RigProblem.Kind.InvalidChild,
                    RigProblemSeverity.Error,
                    p,
                    "Bone $p references out-of-range child $child.",
                )
                parents[child] != -1 -> problems += problem(
                    RigProblem.Kind.DuplicateParent,
                    RigProblemSeverity.Error,
                    child,
                    "Bone $child is listed under both parent ${parents[child]} and parent $p.",
                )
                else -> parents[child] = p
            }
        }
    }
    return parents
}

private fun Skeleton.detectCyclesAndReachability(problems: MutableList<RigProblem>): BooleanArray {
    val state = IntArray(bones.size) // 0 = unvisited, 1 = visiting, 2 = done
    fun dfs(bone: Int) {
        state[bone] = 1
        for (child in bones[bone].children) {
            if (child in bones.indices) {
                when (state[child]) {
                    1 -> problems += problem(RigProblem.Kind.Cycle, RigProblemSeverity.Error, child, "Cycle detected through bone $bone -> $child.")
                    0 -> dfs(child)
                }
            }
        }
        state[bone] = 2
    }
    roots.filter { it in bones.indices }.forEach { root -> if (state[root] == 0) dfs(root) }
    val reachable = BooleanArray(bones.size) { state[it] != 0 }
    for (b in bones.indices) {
        if (!reachable[b]) {
            problems += problem(RigProblem.Kind.UnreachableBone, RigProblemSeverity.Warning, b, "Bone $b is not reachable from any skeleton root.")
        }
    }
    return reachable
}

private fun Skeleton.validateBoneTransforms(config: RigValidationConfig, problems: MutableList<RigProblem>) {
    for (i in bones.indices) {
        val bone = bones[i]
        val mat = bone.matrix
        if (mat != null) {
            validateBakedMatrixBone(i, mat, config, problems)
        } else {
            validateTrsBone(i, bone, config, problems)
        }
    }
}

private fun Skeleton.validateBakedMatrixBone(
    index: Int,
    mat: Mat4,
    config: RigValidationConfig,
    problems: MutableList<RigProblem>,
) {
    if (mat.data.any { !it.isFinite() }) {
        problems += problem(RigProblem.Kind.NotFinite, RigProblemSeverity.Error, index, "Bone $index baked matrix contains NaN or Infinity.")
        return
    }
    val det3 = determinant3x3(mat)
    if (det3 < 0f) {
        problems += problem(
            RigProblem.Kind.NegativeScale,
            RigProblemSeverity.Error,
            index,
            "Bone $index baked matrix has negative 3x3 determinant ($det3), indicating mirrored/inverted scale.",
        )
    }
    val sx = columnLength(mat, 0)
    val sy = columnLength(mat, 1)
    val sz = columnLength(mat, 2)
    checkScaleAxes(index, sx, sy, sz, config, problems)
}

private fun Skeleton.validateTrsBone(
    index: Int,
    bone: Bone,
    config: RigValidationConfig,
    problems: MutableList<RigProblem>,
) {
    val t = bone.translation
    val r = bone.rotation
    val s = bone.scale
    if (!isFiniteVec(t) || !isFiniteQuat(r) || !isFiniteVec(s)) {
        problems += problem(RigProblem.Kind.NotFinite, RigProblemSeverity.Error, index, "Bone $index TRS contains NaN or Infinity.")
        return
    }
    val qLen = sqrt(r.x * r.x + r.y * r.y + r.z * r.z + r.w * r.w)
    if (abs(qLen - 1f) > config.rotationTolerance) {
        problems += problem(RigProblem.Kind.InvalidRotation, RigProblemSeverity.Error, index, "Bone $index rotation quaternion length is $qLen (expected 1.0).")
    }
    if (s.x < 0f || s.y < 0f || s.z < 0f) {
        problems += problem(RigProblem.Kind.NegativeScale, RigProblemSeverity.Error, index, "Bone $index has negative scale (${s.x}, ${s.y}, ${s.z}).")
    }
    checkScaleAxes(index, abs(s.x), abs(s.y), abs(s.z), config, problems)
}

private fun isFiniteVec(v: Vec3f): Boolean = v.x.isFinite() && v.y.isFinite() && v.z.isFinite()

private fun isFiniteQuat(q: Quat): Boolean {
    val xyzFinite = q.x.isFinite() && q.y.isFinite() && q.z.isFinite()
    return xyzFinite && q.w.isFinite()
}

private fun Skeleton.checkScaleAxes(
    index: Int,
    sx: Float,
    sy: Float,
    sz: Float,
    config: RigValidationConfig,
    problems: MutableList<RigProblem>,
) {
    val minS = min(sx, min(sy, sz))
    val maxS = max(sx, max(sy, sz))
    if (minS < config.minBoneScale || maxS > config.maxBoneScale) {
        problems += problem(
            RigProblem.Kind.ExtremeScale,
            RigProblemSeverity.Warning,
            index,
            "Bone $index has extreme scale ($sx, $sy, $sz); expected within ${config.minBoneScale}..${config.maxBoneScale}.",
        )
    }
    if (maxS > WEIGHT_ZERO_EPS && (maxS - minS) / maxS > config.nonUniformScaleTolerance) {
        problems += problem(
            RigProblem.Kind.NonUniformScale,
            RigProblemSeverity.Warning,
            index,
            "Bone $index has non-uniform scale ($sx, $sy, $sz), which shears rotated child bones.",
        )
    }
}

private fun Skeleton.validateBoneLengths(
    hierarchy: HierarchyInfo,
    globals: Array<Mat4>,
    skin: Skin?,
    config: RigValidationConfig,
    problems: MutableList<RigProblem>,
) {
    val skinSet = skin?.joints?.toHashSet()
    val segmentLengths = FloatArray(bones.size) { -1f }
    val positiveLengths = mutableListOf<Float>()
    for (i in bones.indices) {
        val parent = hierarchy.parents[i]
        if (parent < 0 || !hierarchy.reachable[i] || !hierarchy.reachable[parent]) continue
        val dist = boneDistance(globals[parent], globals[i])
        segmentLengths[i] = dist
        if (dist < config.zeroLengthEpsilon) {
            if (shouldWarnZeroLength(i, parent, hierarchy, skinSet)) {
                problems += problem(
                    RigProblem.Kind.ZeroLengthBone,
                    RigProblemSeverity.Warning,
                    i,
                    "Bone $i sits at distance $dist from parent $parent (< ${config.zeroLengthEpsilon}).",
                )
            }
        } else {
            positiveLengths += dist
        }
    }
    if (positiveLengths.size < MIN_SEGMENTS_FOR_OUTLIER) return
    positiveLengths.sort()
    val median = positiveLengths[positiveLengths.size / 2]
    val ceiling = median * config.outlierLengthRatio
    for (i in bones.indices) {
        val dist = segmentLengths[i]
        if (dist > ceiling) {
            problems += problem(
                RigProblem.Kind.OutlierBoneLength,
                RigProblemSeverity.Warning,
                i,
                "Bone $i length ($dist) exceeds ${config.outlierLengthRatio}x median bone length ($median).",
            )
        }
    }
}

private fun Skeleton.shouldWarnZeroLength(
    boneIndex: Int,
    parent: Int,
    hierarchy: HierarchyInfo,
    skinSet: Set<Int>?,
): Boolean {
    val isUnskinnedRootContainer = hierarchy.parents[parent] < 0 && skinSet != null && parent !in skinSet
    val isActiveJoint = bones[boneIndex].children.isNotEmpty() || (skinSet != null && boneIndex in skinSet)
    return isActiveJoint && !isUnskinnedRootContainer
}

private fun Skeleton.validateSkin(
    skin: Skin,
    globals: Array<Mat4>,
    config: RigValidationConfig,
    problems: MutableList<RigProblem>,
) {
    if (skin.joints.size != skin.inverseBindMatrices.size) {
        problems += RigProblem(
            kind = RigProblem.Kind.InvalidSkinJoint,
            severity = RigProblemSeverity.Error,
            detail = "Skin declares ${skin.joints.size} joints but ${skin.inverseBindMatrices.size} inverse bind matrices.",
        )
    }
    if (skin.joints.size > config.maxJoints) {
        problems += RigProblem(
            kind = RigProblem.Kind.JointCountLimit,
            severity = RigProblemSeverity.Error,
            detail = "Skin has ${skin.joints.size} joints, exceeding the GPU limit of ${config.maxJoints}.",
        )
    }
    val count = min(skin.joints.size, skin.inverseBindMatrices.size)
    for (j in 0 until count) {
        validateSkinJoint(j, skin, globals, config, problems)
    }
}

private fun Skeleton.validateSkinJoint(
    jointIndex: Int,
    skin: Skin,
    globals: Array<Mat4>,
    config: RigValidationConfig,
    problems: MutableList<RigProblem>,
) {
    val bone = skin.joints[jointIndex]
    val ibm = skin.inverseBindMatrices[jointIndex]
    when {
        bone !in bones.indices -> problems += RigProblem(
            kind = RigProblem.Kind.InvalidSkinJoint,
            severity = RigProblemSeverity.Error,
            detail = "Skin joint $jointIndex points to bone $bone outside 0 until ${bones.size}.",
        )
        ibm.data.any { !it.isFinite() } -> problems += problem(
            RigProblem.Kind.NotFinite,
            RigProblemSeverity.Error,
            bone,
            "Skin joint $jointIndex (bone $bone) inverse bind matrix contains NaN/Inf.",
        )
        ibm.inverse() == null -> problems += problem(
            RigProblem.Kind.SingularInverseBind,
            RigProblemSeverity.Error,
            bone,
            "Skin joint $jointIndex (bone $bone) inverse bind matrix is singular.",
        )
        else -> {
            val err = identityDeviation(Mat4.multiplyColumnMajor(globals[bone], ibm))
            if (err > config.inverseBindTolerance) {
                problems += problem(
                    RigProblem.Kind.InverseBindMismatch,
                    RigProblemSeverity.Warning,
                    bone,
                    "Skin joint $jointIndex (bone $bone) bindGlobal * inverseBind deviates from identity by $err (> ${config.inverseBindTolerance}).",
                )
            }
        }
    }
}

private fun Skeleton.validateSymmetry(
    hierarchy: HierarchyInfo,
    globals: Array<Mat4>,
    config: RigValidationConfig,
    problems: MutableList<RigProblem>,
) {
    val byCanonical = groupSymmetricBones()
    for ((canonical, entries) in byCanonical) {
        val left = entries.firstOrNull { it.first }?.second
        val right = entries.firstOrNull { !it.first }?.second
        if (left != null && right != null) {
            validateSymmetryPair(canonical, left, right, hierarchy, globals, config, problems)
        }
    }
}

private fun Skeleton.groupSymmetricBones(): Map<String, List<Pair<Boolean, Int>>> {
    val grouped = HashMap<String, MutableList<Pair<Boolean, Int>>>()
    bones.forEachIndexed { index, bone ->
        val parsed = bone.name?.let(::parseSideName)
        if (parsed != null) {
            grouped.getOrPut(parsed.first) { mutableListOf() }.add(parsed.second to index)
        }
    }
    return grouped
}

private fun Skeleton.validateSymmetryPair(
    canonical: String,
    left: Int,
    right: Int,
    hierarchy: HierarchyInfo,
    globals: Array<Mat4>,
    config: RigValidationConfig,
    problems: MutableList<RigProblem>,
) {
    if (bones[left].children.size != bones[right].children.size) {
        problems += problem(
            RigProblem.Kind.SymmetryMismatch,
            RigProblemSeverity.Warning,
            left,
            "Symmetric pair '$canonical' differs in child count: left ($left) has ${bones[left].children.size}, right ($right) has ${bones[right].children.size}.",
        )
    }
    val pL = hierarchy.parents[left]
    val pR = hierarchy.parents[right]
    val hasParents = pL >= 0 && pR >= 0
    val bothReachable = hierarchy.reachable[left] && hierarchy.reachable[right]
    if (hasParents && bothReachable) {
        val lenL = boneDistance(globals[pL], globals[left])
        val lenR = boneDistance(globals[pR], globals[right])
        val maxLen = max(lenL, lenR)
        if (maxLen > config.zeroLengthEpsilon && abs(lenL - lenR) / maxLen > config.symmetryToleranceRatio) {
            problems += problem(
                RigProblem.Kind.SymmetryMismatch,
                RigProblemSeverity.Warning,
                left,
                "Symmetric pair '$canonical' differs in bone length: left=$lenL vs right=$lenR.",
            )
        }
    }
}

private fun Skeleton.problem(kind: RigProblem.Kind, severity: RigProblemSeverity, bone: Int, detail: String): RigProblem =
    RigProblem(kind = kind, severity = severity, detail = detail, boneIndex = bone, boneName = bones.getOrNull(bone)?.name)

private fun parseSideName(name: String): Pair<String, Boolean>? {
    val lower = name.lowercase()
    return when {
        lower.contains("left") -> lower.replace("left", "<side>") to true
        lower.contains("right") -> lower.replace("right", "<side>") to false
        LEFT_SUFFIXES.any { lower.endsWith(it) } -> lower.dropLast(2) + "_<side>" to true
        RIGHT_SUFFIXES.any { lower.endsWith(it) } -> lower.dropLast(2) + "_<side>" to false
        LEFT_PREFIXES.any { lower.startsWith(it) } -> "<side>_" + lower.drop(2) to true
        RIGHT_PREFIXES.any { lower.startsWith(it) } -> "<side>_" + lower.drop(2) to false
        else -> null
    }
}

private fun boneDistance(a: Mat4, b: Mat4): Float {
    val dx = b.m03 - a.m03
    val dy = b.m13 - a.m13
    val dz = b.m23 - a.m23
    return sqrt(dx * dx + dy * dy + dz * dz)
}

private fun columnLength(m: Mat4, col: Int): Float {
    val base = col * 4
    val x = m.data[base]
    val y = m.data[base + 1]
    val z = m.data[base + 2]
    return sqrt(x * x + y * y + z * z)
}

private fun determinant3x3(m: Mat4): Float =
    m.m00 * (m.m11 * m.m22 - m.m12 * m.m21) -
        m.m01 * (m.m10 * m.m22 - m.m12 * m.m20) +
        m.m02 * (m.m10 * m.m21 - m.m11 * m.m20)

private fun identityDeviation(m: Mat4): Float {
    var maxErr = 0f
    for (col in 0 until 4) {
        for (row in 0 until 4) {
            val expected = if (col == row) 1f else 0f
            val err = abs(m.data[col * 4 + row] - expected)
            if (err > maxErr) maxErr = err
        }
    }
    return maxErr
}

private val LEFT_SUFFIXES = listOf("_l", ".l", "-l")
private val RIGHT_SUFFIXES = listOf("_r", ".r", "-r")
private val LEFT_PREFIXES = listOf("l_", "l.", "l-")
private val RIGHT_PREFIXES = listOf("r_", "r.", "r-")
private const val JOINTS_PER_VERTEX = 4
private const val WEIGHT_ZERO_EPS = 1e-6f
private const val MIN_SEGMENTS_FOR_OUTLIER = 4
private const val VERTEX_WEIGHT_OK = 0
private const val VERTEX_WEIGHT_INVALID = 1
private const val VERTEX_WEIGHT_ZERO = 2
private const val VERTEX_WEIGHT_UNNORMALIZED = 3
