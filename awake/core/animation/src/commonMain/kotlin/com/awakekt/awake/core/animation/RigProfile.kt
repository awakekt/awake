/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Mat4
import kotlin.math.abs

/**
 * Opt-in anatomical rig template (such as [Humanoid], [Quadruped], [Avian], or [SplineChain]) that
 * maps named skeleton bones onto semantic [RigSlot]s and checks bind-pose completeness, vertical
 * ordering, and left/right placement.
 *
 * @property name Human-readable identifier of this profile (for example `"Humanoid"`).
 * @property slots Semantic bone slots and name-matching aliases this archetype expects.
 * @property verticalOrderRules Pairs of slots where [RigAnatomyOrderRule.higherSlot] is expected above [RigAnatomyOrderRule.lowerSlot] in bind pose.
 * @property symmetryPairs Pairs of left/right slots expected on opposite sides of the root symmetry plane.
 * @property minChainBones Minimum contiguous bone chain length required when validating chain/ribbon rigs.
 */
data class RigProfile(
    val name: String,
    val slots: List<RigSlotRule>,
    val verticalOrderRules: List<RigAnatomyOrderRule> = emptyList(),
    val symmetryPairs: List<RigSymmetrySideRule> = emptyList(),
    val minChainBones: Int = 0,
) {
    /** Built-in archetype presets covering bipeds, four-legged animals, winged creatures, and spline chains. */
    companion object {
        /** Standard biped / human rig (Mixamo, Blender Rigify, Unreal Mannequin, VRM, glTF naming aliases). */
        val Humanoid: RigProfile = RigProfile(
            name = "Humanoid",
            slots = listOf(
                slot(RigSlot.Hips, true, "hips", "pelvis", "root_hips", "mixamorig:hips"),
                slot(RigSlot.Spine, true, "spine", "spine1", "spine_01", "torso", "chest"),
                slot(RigSlot.Chest, false, "chest", "upperchest", "spine2", "spine_02", "spine_03"),
                slot(RigSlot.Neck, false, "neck", "neck_01"),
                slot(RigSlot.Head, true, "head"),
                slot(RigSlot.LeftUpperArm, true, "leftarm", "leftupperarm", "upperarm_l", "upper_arm.l", "arm_l", "l_upperarm"),
                slot(RigSlot.LeftLowerArm, true, "leftforearm", "leftlowerarm", "lowerarm_l", "forearm.l", "forearm_l", "l_forearm"),
                slot(RigSlot.LeftHand, false, "lefthand", "hand_l", "hand.l", "l_hand", "wrist_l"),
                slot(RigSlot.RightUpperArm, true, "rightarm", "rightupperarm", "upperarm_r", "upper_arm.r", "arm_r", "r_upperarm"),
                slot(RigSlot.RightLowerArm, true, "rightforearm", "rightlowerarm", "lowerarm_r", "forearm.r", "forearm_r", "r_forearm"),
                slot(RigSlot.RightHand, false, "righthand", "hand_r", "hand.r", "r_hand", "wrist_r"),
                slot(RigSlot.LeftUpperLeg, true, "leftupleg", "leftupperleg", "leftthigh", "thigh_l", "thigh.l", "upperleg_l", "leg_l", "l_thigh"),
                slot(RigSlot.LeftLowerLeg, true, "leftleg", "leftlowerleg", "leftshin", "leftcalf", "calf_l", "shin.l", "shin_l", "lowerleg_l", "l_calf"),
                slot(RigSlot.LeftFoot, true, "leftfoot", "foot_l", "foot.l", "ankle_l", "l_foot"),
                slot(RigSlot.RightUpperLeg, true, "rightupleg", "rightupperleg", "rightthigh", "thigh_r", "thigh.r", "upperleg_r", "leg_r", "r_thigh"),
                slot(RigSlot.RightLowerLeg, true, "rightleg", "rightlowerleg", "rightshin", "rightcalf", "calf_r", "shin.r", "shin_r", "lowerleg_r", "r_calf"),
                slot(RigSlot.RightFoot, true, "rightfoot", "foot_r", "foot.r", "ankle_r", "r_foot"),
            ),
            verticalOrderRules = listOf(
                RigAnatomyOrderRule(RigSlot.Head, RigSlot.Hips, "Head should sit above Hips in bind pose."),
                RigAnatomyOrderRule(RigSlot.Hips, RigSlot.LeftFoot, "Hips should sit above LeftFoot in bind pose."),
                RigAnatomyOrderRule(RigSlot.Hips, RigSlot.RightFoot, "Hips should sit above RightFoot in bind pose."),
                RigAnatomyOrderRule(RigSlot.LeftUpperLeg, RigSlot.LeftLowerLeg, "LeftUpperLeg should sit above LeftLowerLeg."),
                RigAnatomyOrderRule(RigSlot.RightUpperLeg, RigSlot.RightLowerLeg, "RightUpperLeg should sit above RightLowerLeg."),
            ),
            symmetryPairs = listOf(
                RigSymmetrySideRule(RigSlot.LeftUpperArm, RigSlot.RightUpperArm),
                RigSymmetrySideRule(RigSlot.LeftUpperLeg, RigSlot.RightUpperLeg),
                RigSymmetrySideRule(RigSlot.LeftFoot, RigSlot.RightFoot),
            ),
        )

        /** Four-legged animal / mount rig with front and back leg pairs plus optional tail. */
        val Quadruped: RigProfile = RigProfile(
            name = "Quadruped",
            slots = listOf(
                slot(RigSlot.Hips, true, "hips", "pelvis", "root_hips"),
                slot(RigSlot.Spine, true, "spine", "spine1", "spine_01", "torso"),
                slot(RigSlot.Head, true, "head"),
                slot(RigSlot.FrontLeftUpperLeg, true, "frontleftupperleg", "front_leg_l", "frontleg_l", "foreleg_l", "leg_front_l", "fl_upperleg"),
                slot(RigSlot.FrontLeftFoot, true, "frontleftfoot", "frontleftpaw", "front_paw_l", "front_foot_l", "paw_front_l", "fl_foot"),
                slot(RigSlot.FrontRightUpperLeg, true, "frontrightupperleg", "front_leg_r", "frontleg_r", "foreleg_r", "leg_front_r", "fr_upperleg"),
                slot(RigSlot.FrontRightFoot, true, "frontrightfoot", "frontrightpaw", "front_paw_r", "front_foot_r", "paw_front_r", "fr_foot"),
                slot(RigSlot.BackLeftUpperLeg, true, "backleftupperleg", "hindleftupperleg", "back_leg_l", "hind_leg_l", "backleg_l", "bl_upperleg"),
                slot(RigSlot.BackLeftFoot, true, "backleftfoot", "hindleftfoot", "back_paw_l", "back_foot_l", "hind_foot_l", "bl_foot"),
                slot(RigSlot.BackRightUpperLeg, true, "backrightupperleg", "hindrightupperleg", "back_leg_r", "hind_leg_r", "backleg_r", "br_upperleg"),
                slot(RigSlot.BackRightFoot, true, "backrightfoot", "hindrightfoot", "back_paw_r", "back_foot_r", "hind_foot_r", "br_foot"),
                slot(RigSlot.TailBase, false, "tail", "tail1", "tail_01", "tailbase"),
            ),
            verticalOrderRules = listOf(
                RigAnatomyOrderRule(RigSlot.Hips, RigSlot.BackLeftFoot, "Hips should sit above BackLeftFoot."),
                RigAnatomyOrderRule(RigSlot.Hips, RigSlot.BackRightFoot, "Hips should sit above BackRightFoot."),
                RigAnatomyOrderRule(RigSlot.Spine, RigSlot.FrontLeftFoot, "Spine should sit above FrontLeftFoot."),
                RigAnatomyOrderRule(RigSlot.Spine, RigSlot.FrontRightFoot, "Spine should sit above FrontRightFoot."),
            ),
            symmetryPairs = listOf(
                RigSymmetrySideRule(RigSlot.FrontLeftUpperLeg, RigSlot.FrontRightUpperLeg),
                RigSymmetrySideRule(RigSlot.BackLeftUpperLeg, RigSlot.BackRightUpperLeg),
            ),
        )

        /** Winged creature / bird / flying mount rig with paired wing chains and legs. */
        val Avian: RigProfile = RigProfile(
            name = "Avian",
            slots = listOf(
                slot(RigSlot.Hips, true, "hips", "pelvis", "body", "torso"),
                slot(RigSlot.Head, true, "head"),
                slot(RigSlot.LeftWingRoot, true, "leftwing", "wing_l", "wing_01_l", "wingroot_l", "l_wing"),
                slot(RigSlot.LeftWingTip, true, "leftwingtip", "wingtip_l", "wing_tip_l", "wing_end_l", "l_wingtip"),
                slot(RigSlot.RightWingRoot, true, "rightwing", "wing_r", "wing_01_r", "wingroot_r", "r_wing"),
                slot(RigSlot.RightWingTip, true, "rightwingtip", "wingtip_r", "wing_tip_r", "wing_end_r", "r_wingtip"),
                slot(RigSlot.LeftFoot, false, "leftfoot", "foot_l", "talon_l", "claw_l"),
                slot(RigSlot.RightFoot, false, "rightfoot", "foot_r", "talon_r", "claw_r"),
                slot(RigSlot.TailBase, false, "tail", "tail1", "tail_01"),
            ),
            verticalOrderRules = listOf(
                RigAnatomyOrderRule(RigSlot.Head, RigSlot.LeftFoot, "Head should sit above LeftFoot."),
                RigAnatomyOrderRule(RigSlot.Head, RigSlot.RightFoot, "Head should sit above RightFoot."),
            ),
            symmetryPairs = listOf(
                RigSymmetrySideRule(RigSlot.LeftWingRoot, RigSlot.RightWingRoot),
                RigSymmetrySideRule(RigSlot.LeftWingTip, RigSlot.RightWingTip),
            ),
        )

        /** Generic multi-segment chain / tail / tentacle / ribbon rig for [SplineIkSolver]. */
        val SplineChain: RigProfile = RigProfile(
            name = "SplineChain",
            slots = emptyList(),
            minChainBones = 3,
        )

        /** All built-in archetype presets ordered from most specific to most general. */
        val BuiltIn: List<RigProfile> = listOf(Humanoid, Quadruped, Avian, SplineChain)
    }
}

/** Semantic anatomical bone slot referenced by [RigProfile] and [RigProfileMatch]. */
enum class RigSlot {
    /** Central pelvis / root hip joint. */
    Hips,

    /** Lower or primary torso spine joint. */
    Spine,

    /** Upper torso / chest joint. */
    Chest,

    /** Neck joint below the head. */
    Neck,

    /** Head joint. */
    Head,

    /** Left upper arm / shoulder-to-elbow joint. */
    LeftUpperArm,

    /** Left forearm / elbow-to-wrist joint. */
    LeftLowerArm,

    /** Left wrist / hand joint. */
    LeftHand,

    /** Right upper arm / shoulder-to-elbow joint. */
    RightUpperArm,

    /** Right forearm / elbow-to-wrist joint. */
    RightLowerArm,

    /** Right wrist / hand joint. */
    RightHand,

    /** Left thigh / hip-to-knee joint. */
    LeftUpperLeg,

    /** Left shin / knee-to-ankle joint. */
    LeftLowerLeg,

    /** Left ankle / foot joint. */
    LeftFoot,

    /** Right thigh / hip-to-knee joint. */
    RightUpperLeg,

    /** Right shin / knee-to-ankle joint. */
    RightLowerLeg,

    /** Right ankle / foot joint. */
    RightFoot,

    /** Quadruped front-left upper leg joint. */
    FrontLeftUpperLeg,

    /** Quadruped front-left paw / foot joint. */
    FrontLeftFoot,

    /** Quadruped front-right upper leg joint. */
    FrontRightUpperLeg,

    /** Quadruped front-right paw / foot joint. */
    FrontRightFoot,

    /** Quadruped hind-left upper leg joint. */
    BackLeftUpperLeg,

    /** Quadruped hind-left paw / foot joint. */
    BackLeftFoot,

    /** Quadruped hind-right upper leg joint. */
    BackRightUpperLeg,

    /** Quadruped hind-right paw / foot joint. */
    BackRightFoot,

    /** Left wing root / shoulder joint. */
    LeftWingRoot,

    /** Left wing tip joint. */
    LeftWingTip,

    /** Right wing root / shoulder joint. */
    RightWingRoot,

    /** Right wing tip joint. */
    RightWingTip,

    /** Base joint of a tail chain. */
    TailBase,
}

/**
 * Matching rule binding one [RigSlot] to candidate bone-name aliases.
 *
 * @property slot Semantic slot to populate.
 * @property required Whether absence of this slot produces a [RigProblem.Kind.MissingProfileBone] warning.
 * @property aliases Normalized name substrings/tokens matched case-insensitively against [Bone.name].
 */
data class RigSlotRule(
    val slot: RigSlot,
    val required: Boolean,
    val aliases: List<String>,
)

/**
 * Expected vertical ordering between two slots in a Y-up bind pose.
 *
 * @property higherSlot Slot expected to have a strictly greater Y coordinate.
 * @property lowerSlot Slot expected to sit below [higherSlot].
 * @property description Human-readable message reported when violated.
 */
data class RigAnatomyOrderRule(
    val higherSlot: RigSlot,
    val lowerSlot: RigSlot,
    val description: String,
)

/**
 * Left/right slot pair expected to sit on opposite X sides of the skeleton's center plane.
 *
 * @property leftSlot Left-side anatomical slot.
 * @property rightSlot Right-side anatomical slot.
 */
data class RigSymmetrySideRule(
    val leftSlot: RigSlot,
    val rightSlot: RigSlot,
)

/**
 * Result of evaluating a [RigProfile] against a [Skeleton].
 *
 * @property profile The evaluated [RigProfile].
 * @property slotToBone Resolved map from matched [RigSlot] to zero-based index in [Skeleton.bones].
 * @property missingRequiredSlots Required slots that could not be matched to any bone.
 * @property problems Profile-specific [RigProblem] warnings (missing slots, vertical inversions, same-side symmetry).
 * @property coverage Fraction in `0..1` of required slots (or chain depth) satisfied by the skeleton.
 */
data class RigProfileMatch(
    val profile: RigProfile,
    val slotToBone: Map<RigSlot, Int>,
    val missingRequiredSlots: List<RigSlot>,
    val problems: List<RigProblem>,
    val coverage: Float,
) {
    /**
     * Extracts an ordered list of resolved bone indices for [slots], or `null` if any requested slot
     * was not matched. Useful for wiring matched chains directly into IK solvers or ragdolls.
     *
     * @param slots Ordered sequence of slots to look up.
     * @return Bone index list in the same order, or `null` when incomplete.
     */
    fun chainOf(vararg slots: RigSlot): List<Int>? {
        val out = ArrayList<Int>(slots.size)
        for (slot in slots) {
            val bone = slotToBone[slot] ?: return null
            out += bone
        }
        return out
    }
}

/**
 * Matches this [Skeleton] against [profile] and evaluates slot completeness, bind-pose vertical
 * ordering, and left/right symmetry placement.
 *
 * @param profile Archetype profile to test against.
 * @return A [RigProfileMatch] containing matched slots, coverage score, and any profile warnings.
 */
fun Skeleton.matchProfile(profile: RigProfile): RigProfileMatch {
    val normalizedNames = bones.map { it.name?.let(::normalizeBoneName) }
    val usedBones = HashSet<Int>()
    val matched = LinkedHashMap<RigSlot, Int>()
    val missingRequired = mutableListOf<RigSlot>()
    val problems = mutableListOf<RigProblem>()

    for (rule in profile.slots) {
        val bone = findBestBoneForRule(normalizedNames, rule.aliases, usedBones)
        if (bone != null) {
            matched[rule.slot] = bone
            usedBones += bone
        } else if (rule.required) {
            missingRequired += rule.slot
            problems += RigProblem(
                kind = RigProblem.Kind.MissingProfileBone,
                severity = RigProblemSeverity.Warning,
                detail = "Profile '${profile.name}' is missing required bone slot ${rule.slot}.",
            )
        }
    }

    val globals = computeBindGlobals()
    checkVerticalOrder(profile, matched, globals, problems)
    checkSymmetrySides(profile, matched, globals, problems)

    val coverage = computeCoverage(profile, matched, problems)
    return RigProfileMatch(
        profile = profile,
        slotToBone = matched,
        missingRequiredSlots = missingRequired,
        problems = problems,
        coverage = coverage,
    )
}

/**
 * Scores this [Skeleton] against every profile in [candidates] and returns the best-matching
 * [RigProfileMatch].
 *
 * Named anatomical profiles (such as [RigProfile.Humanoid], [RigProfile.Quadruped], and
 * [RigProfile.Avian]) take precedence over structural fallbacks (like [RigProfile.SplineChain])
 * whenever a named profile reaches at least 50% required-slot coverage, so a partially broken
 * humanoid rig still identifies as Humanoid rather than falling back to a generic chain.
 *
 * @param candidates Profiles to evaluate (defaults to [RigProfile.BuiltIn]).
 * @return Highest-scoring [RigProfileMatch].
 */
fun Skeleton.detectProfile(candidates: List<RigProfile> = RigProfile.BuiltIn): RigProfileMatch {
    require(candidates.isNotEmpty()) { "detectProfile requires at least one candidate RigProfile." }
    return candidates
        .map { matchProfile(it) }
        .maxWith(
            compareBy<RigProfileMatch>(
                { it.profile.slots.isNotEmpty() && it.coverage >= ANATOMY_DETECT_THRESHOLD },
                { it.coverage },
                { it.slotToBone.size },
                { -it.problems.size },
            ),
        )
}

private fun Skeleton.checkVerticalOrder(
    profile: RigProfile,
    matched: Map<RigSlot, Int>,
    globals: Array<Mat4>,
    problems: MutableList<RigProblem>,
) {
    for (rule in profile.verticalOrderRules) {
        val high = matched[rule.higherSlot]
        val low = matched[rule.lowerSlot]
        if (high != null && low != null) {
            val highY = globals[high].m13
            val lowY = globals[low].m13
            if (highY <= lowY + ANATOMY_EPSILON) {
                problems += RigProblem(
                    kind = RigProblem.Kind.AnatomyOrder,
                    severity = RigProblemSeverity.Warning,
                    detail = "${rule.description} (${rule.higherSlot} y=$highY <= ${rule.lowerSlot} y=$lowY).",
                    boneIndex = high,
                    boneName = bones[high].name,
                )
            }
        }
    }
}

private fun Skeleton.checkSymmetrySides(
    profile: RigProfile,
    matched: Map<RigSlot, Int>,
    globals: Array<Mat4>,
    problems: MutableList<RigProblem>,
) {
    val centerX = matched[RigSlot.Hips]?.let { globals[it].m03 } ?: 0f
    for (rule in profile.symmetryPairs) {
        val left = matched[rule.leftSlot]
        val right = matched[rule.rightSlot]
        if (left != null && right != null) {
            val lx = globals[left].m03 - centerX
            val rx = globals[right].m03 - centerX
            if (lx * rx >= 0f && (abs(lx) > ANATOMY_EPSILON || abs(rx) > ANATOMY_EPSILON)) {
                problems += RigProblem(
                    kind = RigProblem.Kind.AnatomySide,
                    severity = RigProblemSeverity.Warning,
                    detail = "${rule.leftSlot} (x=${globals[left].m03}) and ${rule.rightSlot} (x=${globals[right].m03}) lie on the same side of center x=$centerX.",
                    boneIndex = left,
                    boneName = bones[left].name,
                )
            }
        }
    }
}

private fun Skeleton.computeCoverage(
    profile: RigProfile,
    matched: Map<RigSlot, Int>,
    problems: MutableList<RigProblem>,
): Float {
    val requiredCount = profile.slots.count { it.required }
    if (requiredCount > 0) {
        val matchedReq = profile.slots.count { it.required && it.slot in matched }
        return matchedReq.toFloat() / requiredCount
    }
    val longest = maxChainLength()
    if (profile.minChainBones > 0 && longest < profile.minChainBones) {
        problems += RigProblem(
            kind = RigProblem.Kind.MissingProfileBone,
            severity = RigProblemSeverity.Warning,
            detail = "Profile '${profile.name}' requires at least ${profile.minChainBones} bones, found $longest.",
        )
    }
    return if (profile.minChainBones <= 0) {
        1f
    } else {
        (longest.toFloat() / profile.minChainBones).coerceIn(0f, 1f)
    }
}

private fun Skeleton.maxChainLength(): Int {
    val visited = BooleanArray(bones.size)
    fun depth(bone: Int): Int {
        if (bone !in bones.indices || visited[bone]) return 0
        visited[bone] = true
        val childDepth = bones[bone].children.maxOfOrNull { depth(it) } ?: 0
        visited[bone] = false
        return 1 + childDepth
    }
    val hierarchyMax = roots.maxOfOrNull { depth(it) } ?: 0
    // Flat sibling ribbon rigs have 1 root + N sibling deform children; count sibling chains too.
    val siblingMax = roots.maxOfOrNull { r -> bones.getOrNull(r)?.children?.size ?: 0 } ?: 0
    return maxOf(hierarchyMax, siblingMax)
}

private fun findBestBoneForRule(
    normalizedNames: List<String?>,
    aliases: List<String>,
    usedBones: Set<Int>,
): Int? {
    val normalizedAliases = aliases.map(::normalizeBoneName)
    val exact = normalizedAliases.firstNotNullOfOrNull { alias ->
        normalizedNames.indices.firstOrNull { i -> i !in usedBones && normalizedNames[i] == alias }
    }
    return exact ?: normalizedAliases.firstNotNullOfOrNull { alias ->
        normalizedNames.indices.firstOrNull { i ->
            val candidate = normalizedNames[i]
            i !in usedBones && candidate != null && candidate.endsWith(alias)
        }
    }
}

private fun normalizeBoneName(raw: String): String {
    val stripped = raw.substringAfterLast(':').lowercase()
    val sb = StringBuilder(stripped.length)
    for (ch in stripped) {
        if (ch.isLetterOrDigit()) sb.append(ch)
    }
    return sb.toString()
}

private fun slot(slot: RigSlot, required: Boolean, vararg aliases: String): RigSlotRule =
    RigSlotRule(slot = slot, required = required, aliases = aliases.toList())

private const val ANATOMY_EPSILON = 1e-4f
private const val ANATOMY_DETECT_THRESHOLD = 0.5f
