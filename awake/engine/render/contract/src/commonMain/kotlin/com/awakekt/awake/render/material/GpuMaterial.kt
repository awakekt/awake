/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.material

import com.awakekt.awake.render.texture.PbrTextureSet

/**
 * Bitmask describing which optional glTF PBR maps a [GpuMaterial] binds beyond `baseColorTexture`.
 *
 * Shaders unpack these per-draw uniform bits from `pbrFactors.w` to skip redundant neutral texture
 * fetches, screen-space TBN `perturbNormal` math, and emissive `srgbToLinear` `pow()` calls on
 * albedo-only materials.
 *
 * Encoding in `pbrFactors.w` (exact integer in IEEE-754 float32):
 * - Legacy raw values `0..3` (bit 6 clear) decode as [ALL] channels present so hand-packed
 *   uniforms and mock materials stay backward-compatible.
 * - Values `64..127` ([ENCODED_FLAG] set) store the 2-bit blend/unlit code in bits `0..1` and the
 *   4-bit channel mask in bits `2..5`.
 */
object PbrChannelMask {
    /** No optional PBR maps bound (albedo-only material). */
    const val NONE: Int = 0

    /** Material binds a metallic-roughness map (binding 5). */
    const val METALLIC_ROUGHNESS: Int = 1 shl 0

    /** Material binds a tangent-space normal map (binding 6). */
    const val NORMAL: Int = 1 shl 1

    /** Material binds an ambient-occlusion map (binding 7). */
    const val OCCLUSION: Int = 1 shl 2

    /** Material binds an emissive map (binding 8). */
    const val EMISSIVE: Int = 1 shl 3

    /** All four optional PBR maps bound (also the fallback for unencoded legacy uniforms). */
    const val ALL: Int = METALLIC_ROUGHNESS or NORMAL or OCCLUSION or EMISSIVE

    /** Bitmask isolating the low 2-bit blend/unlit code in an encoded `pbrFactors.w`. */
    const val BLEND_MASK: Int = 0x3

    /** Bit shift placing the 4-bit channel mask above the 2-bit blend/unlit code. */
    const val CHANNEL_SHIFT: Int = 2

    /** Sentinel bit distinguishing encoded `pbrFactors.w` (`64..127`) from raw `0..3` codes. */
    const val ENCODED_FLAG: Int = 1 shl 6

    /** Builds a channel mask from individual optional PBR map presence flags. */
    fun of(
        hasMetallicRoughness: Boolean = false,
        hasNormal: Boolean = false,
        hasOcclusion: Boolean = false,
        hasEmissive: Boolean = false,
    ): Int {
        var mask = NONE
        if (hasMetallicRoughness) mask = mask or METALLIC_ROUGHNESS
        if (hasNormal) mask = mask or NORMAL
        if (hasOcclusion) mask = mask or OCCLUSION
        if (hasEmissive) mask = mask or EMISSIVE
        return mask
    }

    /** Derives the bound channel mask from an authored [PbrTextureSet], or [NONE] when `null`. */
    fun from(pbrTextures: PbrTextureSet?): Int = if (pbrTextures == null) {
        NONE
    } else {
        of(
            hasMetallicRoughness = pbrTextures.metallicRoughness != null,
            hasNormal = pbrTextures.normal != null,
            hasOcclusion = pbrTextures.occlusion != null,
            hasEmissive = pbrTextures.emissive != null,
        )
    }

    /**
     * Packs a `0..3` [blendCode] and 4-bit [channelMask] for `pbrFactors.w`. When every channel
     * is bound ([ALL]), emits the raw [blendCode] directly so full-PBR and mock uniform blocks keep
     * the historical `0..3` representation.
     */
    fun encode(blendCode: Int, channelMask: Int): Float {
        val clampedBlend = blendCode and BLEND_MASK
        val clampedMask = channelMask and ALL
        return if (clampedMask == ALL) {
            clampedBlend.toFloat()
        } else {
            (ENCODED_FLAG or clampedBlend or (clampedMask shl CHANNEL_SHIFT)).toFloat()
        }
    }
}

/**
 * An allocated GPU Uniform Buffer Object (UBO) and descriptor set / bind group handle.
 *
 * This represents the pure hardware resource handle used by GPU command recording.
 * Holds zero scene or shader-specific material authoring properties.
 */
interface GpuMaterial {
    /**
     * Bitmask of optional PBR maps ([PbrChannelMask]) bound on this material. Defaults to
     * [PbrChannelMask.ALL] so custom/test materials sample all maps unless a backend records the
     * exact bound channels.
     */
    val pbrChannelMask: Int get() = PbrChannelMask.ALL

    /** Writes this material's uniform block buffer bytes. */
    fun updateUniformBuffer(uniformFloats: FloatArray)

    /** Destroys the underlying GPU resources. */
    fun destroy()
}
