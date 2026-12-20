/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.rendering

import com.awakekt.awake.core.math.ClipSpace
import com.awakekt.awake.ecs.World
import com.awakekt.awake.render.passes.RenderDrawCommand
import com.awakekt.awake.render.passes.uniforms.EnvironmentUniforms
import com.awakekt.awake.render.passes.uniforms.SceneLight
import com.awakekt.awake.render.renderer.ShadowBudget
import com.awakekt.awake.scene.rendering.debug.TransparentDrawSources

/** Collects built-in and authored feature output without knowing how a frame is submitted. */
internal class SceneFeatureCollector3D(
    clipSpace: ClipSpace,
    private val features: List<RenderFeature3D>,
    shadowBudget: () -> ShadowBudget = { ShadowBudget.Default },
) {
    private val lightingFeature = SceneLightingFeature3D(SceneLightingCompiler(clipSpace, shadowBudget))
    private val particleFeature = SceneParticleFeature3D(ParticleDrawAdapter())
    private val authoredDraws = ArrayList<RenderDrawCommand>()

    /** Each feature's name for [TransparentDrawSources], built once: its class's, or its place in the list. */
    val featureNames: List<String> = features.mapIndexed { index, feature -> feature::class.simpleName ?: "feature $index" }

    fun collect(
        world: World,
        camera: Camera,
        elapsedTimeSeconds: Float,
        viewportAspect: Float,
        sources: TransparentDrawSources? = null,
    ): Contributions {
        val context = RenderFeatureContext3D(camera, elapsedTimeSeconds, viewportAspect)
        val particle = particleFeature.collect(world, context)
        val lighting = lightingFeature.collect(world, context)
        authoredDraws.clear()
        var light: SceneLight? = null
        var environment: EnvironmentUniforms? = null
        for (index in features.indices) {
            val contribution = features[index].collect(world, context)
            val draws = contribution.draws
            for (drawIndex in draws.indices) {
                authoredDraws.add(draws[drawIndex])
            }
            sources?.addFeature(index, draws)
            if (light == null && contribution.light != null) light = contribution.light
            if (environment == null && contribution.environment != null) environment = contribution.environment
        }
        sources?.addParticles(particle.draws)
        return Contributions(
            particleDraws = particle.draws,
            authoredDraws = authoredDraws,
            light = light ?: lighting.light,
            environment = environment
                ?: lighting.environment
                ?: EnvironmentUniforms.Default,
        )
    }

    data class Contributions(
        val particleDraws: List<RenderDrawCommand>,
        val authoredDraws: List<RenderDrawCommand>,
        val light: SceneLight?,
        val environment: EnvironmentUniforms,
    )
}
