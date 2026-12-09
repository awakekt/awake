/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.shaderpack

import com.awakekt.awake.asset.shaderdsl.AslArrayHandle
import com.awakekt.awake.asset.shaderdsl.AslBlockBuilder
import com.awakekt.awake.asset.shaderdsl.AslExpr
import com.awakekt.awake.asset.shaderdsl.AslLayoutHandles
import com.awakekt.awake.asset.shaderdsl.AslShaderBuilder
import com.awakekt.awake.asset.shaderdsl.AslStorageArrays
import com.awakekt.awake.asset.shaderdsl.AslVaryings
import com.awakekt.awake.asset.shaderdsl.AslVertexBuilder
import com.awakekt.awake.asset.shaderdsl.AslVertexInputHandles
import com.awakekt.awake.asset.shaderdsl.column
import com.awakekt.awake.asset.shaderdsl.cross
import com.awakekt.awake.asset.shaderdsl.dot
import com.awakekt.awake.asset.shaderdsl.eq
import com.awakekt.awake.asset.shaderdsl.ge
import com.awakekt.awake.asset.shaderdsl.gt
import com.awakekt.awake.asset.shaderdsl.inputsFrom
import com.awakekt.awake.asset.shaderdsl.inverseSqrt
import com.awakekt.awake.asset.shaderdsl.lit
import com.awakekt.awake.asset.shaderdsl.lt
import com.awakekt.awake.asset.shaderdsl.max
import com.awakekt.awake.asset.shaderdsl.minus
import com.awakekt.awake.asset.shaderdsl.namedVarying
import com.awakekt.awake.asset.shaderdsl.plus
import com.awakekt.awake.asset.shaderdsl.select
import com.awakekt.awake.asset.shaderdsl.storageArrayOfArrays
import com.awakekt.awake.asset.shaderdsl.times
import com.awakekt.awake.asset.shaderdsl.toU32
import com.awakekt.awake.asset.shaderdsl.vec2
import com.awakekt.awake.asset.shaderdsl.vec4
import com.awakekt.awake.asset.shaderdsl.w
import com.awakekt.awake.asset.shaderdsl.x
import com.awakekt.awake.asset.shaderdsl.xyz
import com.awakekt.awake.asset.shaderdsl.y
import com.awakekt.awake.asset.shaderdsl.z
import com.awakekt.awake.core.geometry.GpuDataShape
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.geometry.VertexSemantic
import com.awakekt.awake.render.passes.uniforms.MaterialUniformLayouts
import com.awakekt.awake.render.passes.uniforms.TexturedBlend
import com.awakekt.awake.render.pipeline.BindingLayout
import com.awakekt.awake.render.pipeline.BindingSemantic
import com.awakekt.awake.render.renderer.MAX_JOINTS
import com.awakekt.awake.render.renderer.SkinnedDrawLayout
import com.awakekt.awake.render.renderer.UniformLayout

/** Shared ASL skeletal skinning helpers (Linear Blend Skinning and Dual-Quaternion Skinning). */
internal object AslSkinning {
    /** Local-space vertex position (`vec4`, `w = 1`) and normal (`vec4`, `w = 0`) after skinning. */
    data class Vertex(
        val position: AslExpr,
        val normal: AslExpr,
    )
}

/**
 * Applies up to four weighted skeletal joint transforms to [inPosition] (and optional [inNormal]).
 *
 * Supports both Linear Blend Skinning (LBS, `column(j0, 3).w >= 0.0`) and Dual-Quaternion Skinning
 * (DQS, `column(j0, 3).w < 0.0`, where `column 0 = qReal` and `column 1 = qDual`). Because every
 * joint of a posed character shares the same encoding, the mode check is wave-uniform across the
 * draw call so standard LBS draws pay zero DQS math.
 */
@Suppress("LongMethod")
internal fun AslBlockBuilder.skinVertex(
    inPosition: AslExpr,
    inNormal: AslExpr?,
    joints: AslExpr,
    weights: AslExpr,
    palette: (AslExpr) -> AslExpr,
): AslSkinning.Vertex {
    val j0 = let("skinJ0", palette(joints.x))
    val j1 = let("skinJ1", palette(joints.y))
    val j2 = let("skinJ2", palette(joints.z))
    val j3 = let("skinJ3", palette(joints.w))
    val modeFlag = let("skinModeFlag", column(j0, 3).w)

    val skinnedPosition = variable("skinnedPosition", vec4(inPosition, 1f.lit))
    val skinnedNormal = if (inNormal != null) variable("skinnedNormal", vec4(inNormal, 0f.lit)) else null

    iff(modeFlag lt 0f.lit) {
        val r0 = let("dqR0", column(j0, 0))
        val d0 = let("dqD0", column(j0, 1))
        val r1 = let("dqR1", column(j1, 0))
        val d1 = let("dqD1", column(j1, 1))
        val r2 = let("dqR2", column(j2, 0))
        val d2 = let("dqD2", column(j2, 1))
        val r3 = let("dqR3", column(j3, 0))
        val d3 = let("dqD3", column(j3, 1))

        val s1 = let("dqS1", select(1f.lit, (-1f).lit, dot(r0, r1) lt 0f.lit))
        val s2 = let("dqS2", select(1f.lit, (-1f).lit, dot(r0, r2) lt 0f.lit))
        val s3 = let("dqS3", select(1f.lit, (-1f).lit, dot(r0, r3) lt 0f.lit))

        val w1 = let("dqW1", weights.y * s1)
        val w2 = let("dqW2", weights.z * s2)
        val w3 = let("dqW3", weights.w * s3)

        val bReal = let("dqReal", r0 * weights.x + r1 * w1 + r2 * w2 + r3 * w3)
        val bDual = let("dqDual", d0 * weights.x + d1 * w1 + d2 * w2 + d3 * w3)

        val invLen = let("dqInvLen", inverseSqrt(max(dot(bReal, bReal), DQ_LEN_EPSILON.lit)))
        val qR = let("dqQR", bReal * invLen)
        val qDRaw = let("dqQDRaw", bDual * invLen)
        val qD = let("dqQD", qDRaw - qR * dot(qR, qDRaw))

        val tPos = let("dqTPos", cross(qR.xyz, inPosition) * 2f.lit)
        val pRot = let("dqPRot", inPosition + tPos * qR.w + cross(qR.xyz, tPos))
        val trans = let(
            "dqTrans",
            (qD.xyz * qR.w - qR.xyz * qD.w + cross(qR.xyz, qD.xyz)) * 2f.lit,
        )
        assign(skinnedPosition, vec4(pRot + trans, 1f.lit))

        if (inNormal != null && skinnedNormal != null) {
            val tNorm = let("dqTNorm", cross(qR.xyz, inNormal) * 2f.lit)
            val nRot = let("dqNRot", inNormal + tNorm * qR.w + cross(qR.xyz, tNorm))
            assign(skinnedNormal, vec4(nRot, 0f.lit))
        }
    }

    iff(modeFlag ge 0f.lit) {
        val skinMatrix = let(
            "skinMatrix",
            weights.x * j0 + weights.y * j1 + weights.z * j2 + weights.w * j3,
        )
        assign(skinnedPosition, skinMatrix * vec4(inPosition, 1f.lit))
        if (inNormal != null && skinnedNormal != null) {
            assign(skinnedNormal, skinMatrix * vec4(inNormal, 0f.lit))
        }
    }

    return AslSkinning.Vertex(skinnedPosition, skinnedNormal ?: vec4(0f.lit, 1f.lit, 0f.lit, 0f.lit))
}

/** Storage array of per-instance joint palettes in the shared joint-palette binding group. */
internal fun AslShaderBuilder.skinnedJointPalettes(): AslStorageArrays = storageArrayOfArrays(
    structName = "JointPalette",
    varName = "palettes",
    group = BindingLayout.Standard.slot(BindingSemantic.JointPalette),
    binding = 0,
    fieldName = "joints",
    elementShape = GpuDataShape.Mat4,
    elementCount = MAX_JOINTS,
)

/** Per-draw uniform layout shared by skinned textured PBR and simple-lit shaders. */
internal fun skinnedTexturedUniformLayout(instanced: Boolean): UniformLayout =
    if (instanced) MaterialUniformLayouts.PbrTexturedDraw else SkinnedDrawLayout

/** Canonical shader name for the PBR skinned textured variants. */
internal fun skinnedTexturedShaderName(
    instanced: Boolean,
    allowDiscard: Boolean,
    includeSurfaceDeposit: Boolean,
): String {
    val base = if (instanced) "skinned_instanced_textured" else "skinned_textured"
    return base + (if (includeSurfaceDeposit) "" else "_nodeposit") + if (allowDiscard) "" else "_solid"
}

/** Unlit flag check shared by single-draw (`pbrFactors.w > 0.5`) and instanced (`TexturedBlend.Unlit`) skinned shaders. */
internal fun skinnedMaterialUnlit(pbrFactors: AslExpr, instanced: Boolean): AslExpr = if (instanced) {
    toU32(pbrFactors.w + 0.5f.lit) eq TexturedBlend.Unlit.code.toUInt().lit
} else {
    pbrFactors.w gt SKINNED_UNLIT_THRESHOLD.lit
}

/**
 * Joint-palette and optional per-instance tint bindings for a skinned shader that serves both
 * single-draw (`SkinnedDrawLayout`) and skinned-instanced (`JointPalette` storage group) draws.
 */
internal class SkinnedPaletteSource(
    val instanced: Boolean,
    private val uniformPalette: AslArrayHandle?,
    private val storagePalettes: AslStorageArrays?,
    val instanceTints: AslStorageArrays?,
) {
    /** Applies skeletal skinning to [ins] using either per-instance storage palettes or the uniform palette. */
    fun deform(
        stage: AslVertexBuilder,
        ins: AslVertexInputHandles,
        instance: AslExpr?,
    ): AslSkinning.Vertex = with(stage) {
        val inPosition = ins.input(VertexSemantic.Position)
        val inNormal = ins.input(VertexSemantic.Normal)
        val joints = ins.input(VertexSemantic.JointIndices)
        val weights = ins.input(VertexSemantic.JointWeights)
        val storage = storagePalettes
        if (storage != null) {
            val index = requireNotNull(instance)
            skinVertex(inPosition, inNormal, joints, weights) { slot -> storage.element(index, slot) }
        } else {
            val uniform = requireNotNull(uniformPalette)
            skinVertex(inPosition, inNormal, joints, weights) { slot -> uniform[slot] }
        }
    }
}

/** Declares the joint-palette and optional per-instance tint bindings for a skinned textured shader. */
internal fun AslShaderBuilder.skinnedPaletteSource(
    handles: AslLayoutHandles,
    instanced: Boolean,
): SkinnedPaletteSource = if (instanced) {
    SkinnedPaletteSource(
        instanced = true,
        uniformPalette = null,
        storagePalettes = skinnedJointPalettes(),
        instanceTints = skinnedInstanceTints(),
    )
} else {
    SkinnedPaletteSource(
        instanced = false,
        uniformPalette = handles.array("jointPalette"),
        storagePalettes = null,
        instanceTints = null,
    )
}

/** Varyings and shared vertex/fragment wiring for textured skinned (and skinned-instanced) shaders. */
internal class SkinnedTexturedVaryings(
    private val out: AslVaryings,
    private val instanced: Boolean,
    includeSurfaceDeposit: Boolean,
) {
    val color by out.varying(if (instanced) GpuDataShape.Vec4 else GpuDataShape.Vec3, location = 0)
    val normal by out.varying(GpuDataShape.Vec3, location = 1)
    val uv by out.varying(GpuDataShape.Vec2, location = 2)
    val debug = SkinnedDebugVaryings(out, firstLocation = 3)
    val depositLocalPos = if (instanced && includeSurfaceDeposit) {
        out.namedVarying("localDepositPos", GpuDataShape.Vec3, location = 6)
    } else {
        null
    }

    val vertexRgb: AslExpr get() = if (instanced) color.xyz else color

    /** Combines sampled texture alpha with material tint alpha and optional per-instance tint alpha. */
    fun tintedAlpha(texAlpha: AslExpr, tintAlpha: AslExpr): AslExpr =
        texAlpha * (if (instanced) tintAlpha * color.w else tintAlpha)

    /** Character-local position for surface-deposit noise evaluation. */
    fun localDepositPos(model: AslExpr, includeSurfaceDeposit: Boolean): AslExpr = when {
        !includeSurfaceDeposit -> debug.worldPosition
        depositLocalPos != null -> depositLocalPos
        else -> debug.worldPosition - (model * vec4(0f.lit, 0f.lit, 0f.lit, 1f.lit)).xyz
    }

    /** Emits the shared textured skinned (or skinned-instanced) vertex stage. */
    fun writeVertex(
        stage: AslVertexBuilder,
        palette: SkinnedPaletteSource,
        viewProjection: AslExpr,
        model: AslExpr,
        debugJoint: AslExpr,
    ) = with(stage) {
        val instance = if (palette.instanced) instanceIndex() else null
        val ins = inputsFrom(VertexFormat.PositionNormalColorUvSkin)
        val joints = ins.input(VertexSemantic.JointIndices)
        val weights = ins.input(VertexSemantic.JointWeights)
        val deformed = palette.deform(this, ins, instance)
        val drawModel = if (palette.instanced) {
            let("model", instanceModelMatrixAfter(VertexFormat.PositionNormalColorUvSkin))
        } else {
            model
        }
        val world = let("worldPosition", drawModel * deformed.position)
        out.position set (viewProjection * world)
        normal set (drawModel * deformed.normal).xyz
        debug.write(this, world, joints, weights, debugJoint)
        color set instanceTintedColor(ins.input(VertexSemantic.Color), palette.instanceTints, instance)
        if (depositLocalPos != null) {
            depositLocalPos set (world.xyz - (drawModel * vec4(0f.lit, 0f.lit, 0f.lit, 1f.lit)).xyz)
        }
        // Undo createBitmap's OpenGL bottom-up Y flip, as the textured shader does.
        val inUv = ins.input(VertexSemantic.Uv)
        uv set vec2(inUv.x, 1f.lit - inUv.y)
    }
}

private const val DQ_LEN_EPSILON = 1e-8f
private const val SKINNED_UNLIT_THRESHOLD = 0.5f
