/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes.uniforms

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.render.renderer.SkinnedDrawLayout
import com.awakekt.awake.render.renderer.SkinnedUniformLayout
import com.awakekt.awake.render.renderer.UniformFields
import com.awakekt.awake.render.renderer.UniformWriter

/**
 * The writers a renderer packs draw uniform blocks with, kept from frame to frame.
 *
 * `drawBlockFloats`, `uniformFloats`, and `instancedUniformFloats` without these build a
 * [UniformWriter], and so a new array, for every draw they pack, and textured or lit-shadow draws
 * allocate material payload arrays and scratch matrices besides: per draw, per frame, garbage a
 * populated scene paid for on every frame the draw moved. Passing one of these instead refills
 * arrays it already holds.
 *
 * Whole-block writers are created lazily on first use so renderers whose pipelines all use split
 * draw blocks pay no extra memory.
 *
 * The array a pack returns belongs to these writers: it is overwritten by the next pack of a draw
 * with the same layout, so the caller copies or uploads it before packing another draw, as both
 * backends' uniform stages do. Keep one per renderer and use it from the thread that renders.
 */
class DrawBlockWriters {
    internal val particle = UniformWriter(ParticleDrawLayout)
    internal val pbrTextured = UniformWriter(MaterialUniformLayouts.PbrTexturedDraw)
    internal val lit = UniformWriter(MaterialUniformLayouts.LitDraw)
    internal val litShadow = UniformWriter(MaterialUniformLayouts.LitShadowDraw)
    internal val skinned = UniformWriter(SkinnedDrawLayout)
    internal val sprite = UniformWriter(SpriteDrawLayout)
    internal val worldText = UniformWriter(WorldTextDrawLayout)
    internal val trail = UniformWriter(TrailDrawLayout)

    /** A textured draw's material payload, refilled per draw instead of copied out of its floats. */
    internal val texturedPayload = FloatArray(MaterialUniformLayouts.PbrTexturedMaterial.total)

    /** A lit-shadow draw's material payload, likewise. */
    internal val pbrPayload = FloatArray(MaterialUniformLayouts.PbrMaterial.total)

    /** Scratch matrix for `model * viewProjection` on the whole-block path. */
    internal val mvpScratch = Mat4()

    private var litShadowWholeStorage: FloatArray? = null
    private var pbrTexturedWholeStorage: UniformWriter? = null
    private var skinnedWholeStorage: UniformWriter? = null
    private var litWholeStorage: UniformWriter? = null
    private var primaryWholeStorage: UniformWriter? = null
    private var spriteWholeStorage: UniformWriter? = null
    private var worldTextWholeStorage: UniformWriter? = null
    private var trailWholeStorage: UniformWriter? = null
    private var particleWholeStorage: UniformWriter? = null
    private var instancedWholeStorage: UniformWriter? = null
    private var cascadeMatricesStorage: FloatArray? = null
    private var cascadeDepthScalesStorage: FloatArray? = null

    internal val litShadowWhole: FloatArray
        get() = litShadowWholeStorage ?: FloatArray(MaterialUniformLayouts.LitShadow.total).also { litShadowWholeStorage = it }

    internal val pbrTexturedWhole: UniformWriter
        get() = pbrTexturedWholeStorage ?: UniformWriter(MaterialUniformLayouts.PbrTextured).also { pbrTexturedWholeStorage = it }

    internal val skinnedWhole: UniformWriter
        get() = skinnedWholeStorage ?: UniformWriter(SkinnedUniformLayout).also { skinnedWholeStorage = it }

    internal val litWhole: UniformWriter
        get() = litWholeStorage ?: UniformWriter(MaterialUniformLayouts.Lit).also { litWholeStorage = it }

    internal val primaryWhole: UniformWriter
        get() = primaryWholeStorage ?: UniformWriter(MaterialUniformLayouts.Primary).also { primaryWholeStorage = it }

    internal val spriteWhole: UniformWriter
        get() = spriteWholeStorage ?: UniformWriter(SpriteUniformLayout).also { spriteWholeStorage = it }

    internal val worldTextWhole: UniformWriter
        get() = worldTextWholeStorage ?: UniformWriter(WorldTextUniformLayout).also { worldTextWholeStorage = it }

    internal val trailWhole: UniformWriter
        get() = trailWholeStorage ?: UniformWriter(TrailUniformLayout).also { trailWholeStorage = it }

    internal val particleWhole: UniformWriter
        get() = particleWholeStorage ?: UniformWriter(ParticleUniformLayout).also { particleWholeStorage = it }

    internal val instancedWhole: UniformWriter
        get() = instancedWholeStorage ?: UniformWriter(InstancedUniformLayout).also { instancedWholeStorage = it }

    internal val cascadeMatrices: FloatArray
        get() = cascadeMatricesStorage ?: FloatArray(UniformFields.CascadeViewProjections.floats).also { cascadeMatricesStorage = it }

    internal val cascadeDepthScales: FloatArray
        get() = cascadeDepthScalesStorage ?: FloatArray(UniformFields.CascadeDepthScales.floats).also { cascadeDepthScalesStorage = it }
}
