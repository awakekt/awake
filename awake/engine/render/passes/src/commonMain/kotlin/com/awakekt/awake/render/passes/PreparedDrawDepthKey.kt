/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes

import com.awakekt.awake.render.command.PreparedDraw
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.pipeline.DepthCasterKind
import com.awakekt.awake.render.pipeline.DepthRenderKey

/**
 * Resolves the [DepthRenderKey] for [this] prepared draw, preferring its pre-computed
 * [PreparedDraw.depthRenderKey] and falling back to an opaque key inferred from its GPU bindings
 * and vertex format (for hand-built test draws or camera-depth/mask passes).
 */
fun PreparedDraw.resolvedDepthRenderKey(): DepthRenderKey {
    val explicit = depthRenderKey
    if (explicit != null) return explicit
    // An instance buffer, not a count above one, makes a draw instanced: a lone copy still
    // takes its model from the buffer.
    val instanced = instanceVertexBuffer != null
    val kind = when {
        instanced && jointPaletteBinding != null -> DepthCasterKind.SkinnedInstanced
        // Particles alone carry frames; a tinted prop carries colours too.
        instanced && instanceFrameBuffer != null -> DepthCasterKind.Particle
        instanced -> DepthCasterKind.Instanced
        vertexFormat?.isSkinned == true -> DepthCasterKind.Skinned
        else -> DepthCasterKind.Ordinary
    }
    return DepthRenderKey.of(kind, AlphaMode.Opaque)
}
