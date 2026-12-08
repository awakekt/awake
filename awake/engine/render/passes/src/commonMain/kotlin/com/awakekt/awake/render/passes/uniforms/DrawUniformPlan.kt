/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes.uniforms

import com.awakekt.awake.core.geometry.VertexFormat

/**
 * Selects the shared per-draw ABI from packet metadata.
 *
 * Backends still own buffer allocation and native binding creation, but they must not each repeat
 * this format/material policy. Keeping the decision here makes a new backend use the same shader
 * ABI and keeps the order of the special cases explicit: shadowed lit, skinned, textured PBR,
 * then the ordinary lit fallback.
 */
enum class DrawUniformPlan {
    /** Lit shading receiving directional shadow cascades. */
    LitShadow,

    /** Unlit atlas quad with tint and UV transform. */
    Sprite,

    /** Skeletally animated / vertex-blended joint uniform plan. */
    Skinned,

    /** Full physically-based rendering with material texture maps. */
    TexturedPbr,

    /** Baseline unshadowed lit shading. */
    Lit,

    /** Unlit distance-field glyph quads of text placed in a scene, with a tint and the field's spread. */
    WorldText,

    /** An unlit strip of point pairs in its vertices' own colours, with a tint: a trail. */
    Trail,
}

/**
 * Resolves the [DrawUniformPlan] given the mesh vertex [format], the size of the material uniform buffer
 * in floats ([materialUniformFloatCount]), and whether shadow cascades are available ([hasShadowCascades]).
 */
fun drawUniformPlan(
    format: VertexFormat,
    materialUniformFloatCount: Int,
    hasShadowCascades: Boolean,
): DrawUniformPlan = when {
    format == VertexFormat.PositionUv && materialUniformFloatCount == SpriteUniformLayout.total -> DrawUniformPlan.Sprite

    format == VertexFormat.PositionUvColor && materialUniformFloatCount == WorldTextUniformLayout.total -> DrawUniformPlan.WorldText

    format == VertexFormat.PositionRgbaUv && materialUniformFloatCount == TrailUniformLayout.total -> DrawUniformPlan.Trail

    // Exact, and first: the textured block is larger than lit_shadow's, so "at least" cannot tell them apart.
    format == VertexFormat.PositionNormalColorUv && isTexturedPbrTotal(materialUniformFloatCount) ->
        DrawUniformPlan.TexturedPbr

    materialUniformFloatCount >= MaterialUniformLayouts.LitShadow.total && isLitShadowFormat(format) ->
        DrawUniformPlan.LitShadow

    format.isSkinned ->
        DrawUniformPlan.Skinned

    else -> DrawUniformPlan.Lit
}

private fun isTexturedPbrTotal(floats: Int): Boolean =
    floats == MaterialUniformLayouts.PbrTextured.total || floats == MaterialUniformLayouts.PbrTexturedDraw.total

private fun isLitShadowFormat(format: VertexFormat): Boolean =
    format == VertexFormat.PositionNormalColor || format == VertexFormat.PositionNormalColorUv
