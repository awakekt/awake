/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("TooManyFunctions")

package com.awakekt.awake.asset.shaderpack

import com.awakekt.awake.asset.shaderdsl.AslBlockBuilder
import com.awakekt.awake.asset.shaderdsl.AslExpr
import com.awakekt.awake.asset.shaderdsl.AslShaderDefinition
import com.awakekt.awake.asset.shaderdsl.AslType
import com.awakekt.awake.asset.shaderdsl.F32
import com.awakekt.awake.asset.shaderdsl.a
import com.awakekt.awake.asset.shaderdsl.and
import com.awakekt.awake.asset.shaderdsl.b
import com.awakekt.awake.asset.shaderdsl.clamp
import com.awakekt.awake.asset.shaderdsl.cross
import com.awakekt.awake.asset.shaderdsl.div
import com.awakekt.awake.asset.shaderdsl.dot
import com.awakekt.awake.asset.shaderdsl.dpdx
import com.awakekt.awake.asset.shaderdsl.dpdy
import com.awakekt.awake.asset.shaderdsl.eq
import com.awakekt.awake.asset.shaderdsl.fieldsFrom
import com.awakekt.awake.asset.shaderdsl.floor
import com.awakekt.awake.asset.shaderdsl.fract
import com.awakekt.awake.asset.shaderdsl.g
import com.awakekt.awake.asset.shaderdsl.ge
import com.awakekt.awake.asset.shaderdsl.gt
import com.awakekt.awake.asset.shaderdsl.inputsFrom
import com.awakekt.awake.asset.shaderdsl.inverseSqrt
import com.awakekt.awake.asset.shaderdsl.le
import com.awakekt.awake.asset.shaderdsl.length
import com.awakekt.awake.asset.shaderdsl.lit
import com.awakekt.awake.asset.shaderdsl.lt
import com.awakekt.awake.asset.shaderdsl.max
import com.awakekt.awake.asset.shaderdsl.minus
import com.awakekt.awake.asset.shaderdsl.mix
import com.awakekt.awake.asset.shaderdsl.namedInput
import com.awakekt.awake.asset.shaderdsl.namedVarying
import com.awakekt.awake.asset.shaderdsl.normalize
import com.awakekt.awake.asset.shaderdsl.or
import com.awakekt.awake.asset.shaderdsl.plus
import com.awakekt.awake.asset.shaderdsl.pow
import com.awakekt.awake.asset.shaderdsl.r
import com.awakekt.awake.asset.shaderdsl.rgb
import com.awakekt.awake.asset.shaderdsl.sampler
import com.awakekt.awake.asset.shaderdsl.samplerComparison
import com.awakekt.awake.asset.shaderdsl.saturate
import com.awakekt.awake.asset.shaderdsl.select
import com.awakekt.awake.asset.shaderdsl.shader
import com.awakekt.awake.asset.shaderdsl.texture2d
import com.awakekt.awake.asset.shaderdsl.textureDepth2dArray
import com.awakekt.awake.asset.shaderdsl.textureSampleGrad
import com.awakekt.awake.asset.shaderdsl.times
import com.awakekt.awake.asset.shaderdsl.toU32
import com.awakekt.awake.asset.shaderdsl.unaryMinus
import com.awakekt.awake.asset.shaderdsl.vec2
import com.awakekt.awake.asset.shaderdsl.vec3
import com.awakekt.awake.asset.shaderdsl.vec4
import com.awakekt.awake.asset.shaderdsl.w
import com.awakekt.awake.asset.shaderdsl.x
import com.awakekt.awake.asset.shaderdsl.xy
import com.awakekt.awake.asset.shaderdsl.xyz
import com.awakekt.awake.asset.shaderdsl.y
import com.awakekt.awake.asset.shaderdsl.z
import com.awakekt.awake.core.geometry.GpuDataShape
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.geometry.VertexSemantic
import com.awakekt.awake.core.math.ClipSpace
import com.awakekt.awake.render.material.PbrChannelMask
import com.awakekt.awake.render.passes.uniforms.MAX_POINT_LIGHTS
import com.awakekt.awake.render.passes.uniforms.MaterialUniformLayouts
import com.awakekt.awake.render.passes.uniforms.TexturedBlend
import com.awakekt.awake.render.pipeline.BindingLayout
import com.awakekt.awake.render.pipeline.BindingSemantic

/**
 * glTF metallic-roughness PBR for `PositionNormalColorUv` -- same Cook-Torrance BRDF and cascaded
 * sun shadow as lit_shadow, reading metallic/roughness/normal/occlusion/emissive from textures.
 * A material with no map binds a 1x1 neutral placeholder, so all five sample
 * unconditionally. The draw's struct derives from [MaterialUniformLayouts.PbrTexturedDraw] and
 * the frame's from [MaterialUniformLayouts.Frame] --
 * whose field is named `pbrFactors`; the hand-written file drifted to `material`, and the
 * derivation is what ends that class of mismatch. Material bindings 3/4 stay unused so numbering
 * matches the other shaders; the shadow map is the engine's `ShadowDepth` group.
 *
 * The TBN basis is reconstructed per-pixel from screen-space derivatives (no TANGENT
 * attribute exists on this path); the `mat3 * v` of the hand-written file is expanded to its
 * column sum, which is the same arithmetic without needing a mat3 type in ASL. Ceiling and
 * upgrade path unchanged: MikkTSpace tangents at load time plus a tangent vertex slot.
 */
private fun texturedShaderName(
    instanced: Boolean,
    tinted: Boolean,
    allowDiscard: Boolean,
    includeSurfaceDeposit: Boolean,
): String {
    val base = when {
        tinted -> "instanced_textured_tinted"
        instanced -> "instanced_textured"
        else -> "textured"
    }
    return base + (if (includeSurfaceDeposit) "" else "_nodeposit") + if (allowDiscard) "" else "_solid"
}

@Suppress("LongMethod")
private fun textured(
    clipSpace: ClipSpace,
    instanced: Boolean = false,
    tinted: Boolean = false,
    allowDiscard: Boolean = true,
    includeSurfaceDeposit: Boolean = true,
): AslShaderDefinition =
    shader(texturedShaderName(instanced, tinted, allowDiscard, includeSurfaceDeposit)) {
        val u = uniformBlock(
            "Uniforms",
            group = BindingLayout.Standard.slot(BindingSemantic.Material),
            binding = 0,
        )
        val handles = u.fieldsFrom(MaterialUniformLayouts.PbrTexturedDraw)
        val frame = frameUniforms()
        val viewProjection = frame.value("viewProjection")
        val lightDirection = frame.value("lightDirection")
        val lightColor = frame.value("lightColor")
        val pointLightPositions = frame.array("pointLightPositions")
        val pointLightColors = frame.array("pointLightColors")
        val model = handles.value("model")
        val cameraPosition = frame.value("cameraPosition")
        val pbrFactors = handles.value("pbrFactors")
        val baseColorFactor = handles.value("baseColorFactor")
        val emissiveFactor = handles.value("emissiveFactor")
        val textureFrames = handles.value("textureFrames")
        val textureScroll = handles.value("textureScroll")
        val fogColor = frame.value("fogColor")
        val fogRange = frame.value("fogRange")
        val surfaceDeposit = surfaceDepositUniforms(frame)
        val drawFade = handles.value("drawFade")
        val debugView = frame.value("debugView")
        val exposure = exposureAndFade(frame, handles)
        val cascadeInputs = CascadeShadowInputs(
            frame.array("cascadeViewProjections"),
            frame.array("cascadeDepthScales"),
            cameraPosition,
            frame.value("cameraForward"),
        )
        val shadowMap by textureDepth2dArray(group = BindingLayout.Standard.slot(BindingSemantic.ShadowDepth), binding = 0)
        val shadowMapSampler by samplerComparison(group = BindingLayout.Standard.slot(BindingSemantic.ShadowDepth), binding = 1)

        val baseColorTexture by texture2d(
            group = BindingLayout.Standard.slot(BindingSemantic.Material),
            binding = 1,
        )
        // One sampler for every material texture -- all five sample the same uv with the same
        // filtering, so per-map samplers would only double the binding count.
        val baseColorSampler by sampler(group = BindingLayout.Standard.slot(BindingSemantic.Material), binding = 2)
        val metallicRoughnessTexture by texture2d(group = BindingLayout.Standard.slot(BindingSemantic.Material), binding = 5)
        val normalTexture by texture2d(group = BindingLayout.Standard.slot(BindingSemantic.Material), binding = 6)
        val occlusionTexture by texture2d(group = BindingLayout.Standard.slot(BindingSemantic.Material), binding = 7)
        val emissiveTexture by texture2d(group = BindingLayout.Standard.slot(BindingSemantic.Material), binding = 8)

        val out = varyings("VertexOutput")
        val color by out.varying(GpuDataShape.Vec3, location = 0)
        val normal by out.varying(GpuDataShape.Vec3, location = 1)
        val uv by out.varying(GpuDataShape.Vec2, location = 2)
        val worldPos by out.varying(GpuDataShape.Vec3, location = 3)
        val instanceFade = if (tinted && allowDiscard) out.namedVarying("instanceFade", GpuDataShape.Float, location = 4) else null

        vertex {
            val ins = inputsFrom(VertexFormat.PositionNormalColorUv)
            val inPosition = ins.input(VertexSemantic.Position)
            // Instanced, each copy's model comes from the instance buffer and the block's is identity.
            val drawModel = if (instanced) instanceModelMatrixAfter(VertexFormat.PositionNormalColorUv) else model
            out.position set (viewProjection * (drawModel * vec4(inPosition, 1f.lit)))
            if (tinted) {
                // One vec4 per copy after its matrix (`PipelineVariant.InstancedTinted`): rgb tints it, a fades it.
                val tint = let("instanceTint", namedInput("inTint", GpuDataShape.Vec4, INSTANCE_TINT_LOCATION))
                color set ins.input(VertexSemantic.Color) * tint.xyz
                instanceFade?.let { it set tint.w }
            } else {
                color set ins.input(VertexSemantic.Color)
            }
            // World-space normal (model matrix directly -- correct for the rigid/uniform scales
            // Transform can express), so shading stays put while the mesh spins.
            normal set (drawModel * vec4(ins.input(VertexSemantic.Normal), 0f.lit)).xyz
            worldPos set (drawModel * vec4(inPosition, 1f.lit)).xyz
            // Undo createBitmap's OpenGL bottom-up Y flip here rather than forking the decoder.
            val inUv = ins.input(VertexSemantic.Uv)
            uv set vec2(inUv.x, 1f.lit - inUv.y)
        }

        val ambientStrength = const("AMBIENT_STRENGTH", 0.08f)
        val pi = const("PI", 3.14159265359f)
        val epsilon = const("EPSILON", 0.0001f)
        val dielectricF0 = const("DIELECTRIC_F0", 0.04f)
        val minRoughness = const("MIN_ROUGHNESS", 0.05f)
        val gamma = const("GAMMA", 2.2f)
        val displayTransform = sceneDisplayTransform()
        val depositNoise = if (includeSurfaceDeposit) declareSurfaceDepositNoise() else null

        // glTF stores base colour and emissive as sRGB; lighting needs them linear.
        val srgbToLinear = fn("srgbToLinear", returns = AslType.Data(GpuDataShape.Vec3)) {
            val encoded by param(GpuDataShape.Vec3)
            returnValue(pow(max(encoded, vec3(0f.lit)), vec3(gamma)))
        }

        val cascades = cascadeShadowSampling(cascadeInputs, shadowMap, shadowMapSampler, clipSpace, epsilon)

        val distributionGgx = fn("distributionGgx") {
            val nDotH by param(F32)
            val roughness by param(F32)
            val a = let("a", roughness * roughness)
            val a2 = let("a2", a * a)
            val d = let("d", nDotH * nDotH * (a2 - 1f.lit) + 1f.lit)
            returnValue(a2 / max(pi * d * d, epsilon))
        }

        val geometrySmith = fn("geometrySmith") {
            val nDotV by param(F32)
            val nDotL by param(F32)
            val roughness by param(F32)
            val r = let("r", roughness + 1f.lit)
            val k = let("k", (r * r) / 8f.lit)
            val ggxV = let("ggxV", nDotV / (nDotV * (1f.lit - k) + k))
            val ggxL = let("ggxL", nDotL / (nDotL * (1f.lit - k) + k))
            returnValue(ggxV * ggxL)
        }

        val fresnelSchlick = fn("fresnelSchlick", returns = AslType.Data(GpuDataShape.Vec3)) {
            val cosTheta by param(F32)
            val f0 by param(GpuDataShape.Vec3)
            returnValue(f0 + (vec3(1f.lit) - f0) * pow(clamp(1f.lit - cosTheta, 0f.lit, 1f.lit), 5f.lit))
        }

        // Screen-space TBN from precomputed uniform-flow derivatives; degenerate uv (collapsed
        // island, flat placeholder) falls back to the geometric normal.
        val perturbNormal = fn("perturbNormal", returns = AslType.Data(GpuDataShape.Vec3)) {
            val n by param(GpuDataShape.Vec3)
            val dPosDx by param(GpuDataShape.Vec3)
            val dPosDy by param(GpuDataShape.Vec3)
            val dUvDx by param(GpuDataShape.Vec2)
            val dUvDy by param(GpuDataShape.Vec2)
            val tangentNormal by param(GpuDataShape.Vec3)
            val perpDy = let("perpDy", cross(dPosDy, n))
            val perpDx = let("perpDx", cross(n, dPosDx))
            val tangent = let("tangent", perpDy * dUvDx.x + perpDx * dUvDy.x)
            val bitangent = let("bitangent", perpDy * dUvDx.y + perpDx * dUvDy.y)
            val scale = let("scale", max(dot(tangent, tangent), dot(bitangent, bitangent)))
            iff(scale lt epsilon) { returnValue(n) }
            val invMax = let("invMax", inverseSqrt(scale))
            returnValue(
                normalize(
                    (tangent * invMax) * tangentNormal.x + (bitangent * invMax) * tangentNormal.y +
                        n * tangentNormal.z,
                ),
            )
        }

        val applyFog = fn("applyFog", returns = AslType.Data(GpuDataShape.Vec3)) {
            val baseColor by param(GpuDataShape.Vec3)
            val pos by param(GpuDataShape.Vec3)
            val fogTarget by param(GpuDataShape.Vec3)
            val dist = let("dist", length(cameraPosition.xyz - pos))
            val fogAmount = let("fogAmount", fogAmount(dist, fogColor, fogRange))
            returnValue(mix(baseColor, fogTarget, saturate(fogAmount)))
        }

        fragment {
            val (sampleUv, uvDx, uvDy) = animatedTextureUv(uv, textureFrames, textureScroll)
            // Compute screen-space derivatives in uniform control flow; normalTexture fetch and
            // TBN perturbNormal still skip completely when pbrFlags.hasNormal is false.
            val dPosDx = let("dPosDx", dpdx(worldPos))
            val dPosDy = let("dPosDy", dpdy(worldPos))
            val dSurfaceUvDx = let("dSurfaceUvDx", dpdx(uv))
            val dSurfaceUvDy = let("dSurfaceUvDy", dpdy(uv))
            val baseColorSample = let("baseColorSample", textureSampleGrad(baseColorTexture, baseColorSampler, sampleUv, uvDx, uvDy))
            val sourceAlpha = let("sourceAlpha", baseColorSample.a * baseColorFactor.a)
            // pbrFactors.w packs the draw's TexturedBlend (bits 0..1) and optional bound PbrChannelMask
            // (bits 2..5 when bit 6 is set). All checks are draw-uniform, letting unlit and albedo-only
            // materials skip neutral texture fetches, screen-space TBN, and emissive pow() ALU.
            val pbrFlags = decodePbrFactorFlags(pbrFactors)
            val blendCode = pbrFlags.blendCode
            val materialUnlit = blendCode eq TexturedBlend.Unlit.code.toUInt().lit
            val addsUnlit = blendCode eq TexturedBlend.AddsUnlit.code.toUInt().lit
            val noDebugView = toU32(debugView.w + 0.5f.lit) eq 0u.lit
            val skipLit = (materialUnlit or addsUnlit) and noDebugView
            val needsLit = select(1u.lit, 0u.lit, skipLit) eq 1u.lit
            val finalColor = variable("finalColor", vec4(0f.lit))
            iff(skipLit) {
                val fastRgb = variable("fastRgb", vec3(0f.lit))
                iff(materialUnlit) {
                    val stored = let("unlitStored", baseColorFactor.rgb * baseColorSample.rgb * color)
                    val unlitRgb = variable("unlitRgb", stored)
                    val unlitN = let("unlitN", normalize(normal))
                    iff(emissiveFactor.w gt 0.001f.lit) {
                        val unlitV = let("unlitV", normalize(cameraPosition.xyz - worldPos))
                        assign(unlitRgb, unlitSignedChrome(stored, unlitN, unlitV, emissiveFactor.w))
                    }
                    if (includeSurfaceDeposit) {
                        applyUnlitSurfaceDeposit(unlitRgb, unlitN, worldPos, cameraPosition, surfaceDeposit, drawFade, simplexFn = depositNoise)
                    }
                    assign(fastRgb, displayTransform.unlit(unlitRgb))
                }
                iff(addsUnlit) {
                    val unlitAlbedo = let("unlitAlbedo", srgbToLinear(baseColorSample.rgb) * color * baseColorFactor.rgb)
                    val unlitEmissive = variable("unlitEmissive", emissiveFactor.rgb)
                    iff(pbrFlags.hasEmissive) {
                        assign(
                            unlitEmissive,
                            srgbToLinear(textureSampleGrad(emissiveTexture, baseColorSampler, sampleUv, uvDx, uvDy).rgb) * emissiveFactor.rgb,
                        )
                    }
                    assign(fastRgb, applyFog(displayTransform.display(unlitAlbedo + unlitEmissive, exposure.x), worldPos, vec3(0f.lit)))
                }
                assign(finalColor, vec4(fastRgb, sourceAlpha))
            }
            iff(needsLit) {
                val albedo = variable("albedo", srgbToLinear(baseColorSample.rgb) * color * baseColorFactor.rgb)
                // glTF convention: G = roughness, B = metalness; factor * texture channel (neutral = 1.0).
                val metallic = variable("metallic", clamp(pbrFactors.x, 0f.lit, 1f.lit))
                val roughness = variable("roughness", clamp(pbrFactors.y, minRoughness, 1f.lit))
                iff(pbrFlags.hasMetallicRoughness) {
                    val metallicRoughness =
                        let("metallicRoughness", textureSampleGrad(metallicRoughnessTexture, baseColorSampler, sampleUv, uvDx, uvDy))
                    assign(metallic, clamp(metallicRoughness.b * pbrFactors.x, 0f.lit, 1f.lit))
                    assign(roughness, clamp(metallicRoughness.g * pbrFactors.y, minRoughness, 1f.lit))
                }
                val occlusion = variable("occlusion", 1f.lit)
                iff(pbrFlags.hasOcclusion) {
                    assign(occlusion, textureSampleGrad(occlusionTexture, baseColorSampler, sampleUv, uvDx, uvDy).r)
                }
                val emissive = variable("emissive", emissiveFactor.rgb)
                iff(pbrFlags.hasEmissive) {
                    assign(
                        emissive,
                        srgbToLinear(textureSampleGrad(emissiveTexture, baseColorSampler, sampleUv, uvDx, uvDy).rgb) * emissiveFactor.rgb,
                    )
                }
                val n = variable("n", normalize(normal))
                iff(pbrFlags.hasNormal) {
                    val tangentNormal =
                        let("tangentNormal", textureSampleGrad(normalTexture, baseColorSampler, sampleUv, uvDx, uvDy).xyz * 2f.lit - vec3(1f.lit))
                    assign(n, perturbNormal(n, dPosDx, dPosDy, dSurfaceUvDx, dSurfaceUvDy, tangentNormal))
                }
                if (includeSurfaceDeposit) {
                    applyLitSurfaceDeposit(albedo, metallic, roughness, n, worldPos, cameraPosition, surfaceDeposit, drawFade, simplexFn = depositNoise)
                }
                val l = let("l", normalize(lightDirection.xyz))
                val v = let("v", normalize(cameraPosition.xyz - worldPos))
                val h = let("h", normalize(v + l))
                val nDotL = let("nDotL", max(dot(n, l), 0f.lit))
                val nDotV = let("nDotV", max(dot(n, v), epsilon))
                val nDotH = let("nDotH", max(dot(n, h), 0f.lit))
                val f0 = let("f0", mix(vec3(dielectricF0), albedo, metallic))
                val fresnel = let("fresnel", fresnelSchlick(max(dot(h, v), 0f.lit), f0))
                val specular = let(
                    "specular",
                    (distributionGgx(nDotH, roughness) * geometrySmith(nDotV, nDotL, roughness) * fresnel) /
                        max(4f.lit * nDotV * nDotL, epsilon),
                )
                val diffuse = let("diffuse", (vec3(1f.lit) - fresnel) * (1f.lit - metallic) * albedo / pi)
                val shadowFactor = let("shadowFactor", cascades.sampleShadow(worldPos, n, nDotL))
                // lightColor is authored as reflectance, not radiance -- pay back the BRDF's 1/PI.
                val radiance = let("radiance", lightColor.xyz * pi * nDotL * shadowFactor)
                // The scene's ambient when it sets one (lightColor.w above 0), this shader's otherwise.
                val ambientShare = let("ambientShare", select(ambientStrength, lightColor.w, lightColor.w gt 0f.lit))
                val ambient = let("ambient", albedo * ambientShare * occlusion)
                val envRefl = let(
                    "envReflection",
                    environmentReflection(n, v, l, lightColor, albedo, f0, metallic, roughness, emissiveFactor.w, occlusion),
                )
                val litColor = variable("lit", ambient + (diffuse + specular) * radiance + envRefl + emissive)
                // Point lights: unrolled over fixed slots; a disabled slot is one compare.
                loopU32("i", 0u.lit, MAX_POINT_LIGHTS.toUInt().lit) { i ->
                    val slot = let("slot", pointLightPositions[i])
                    iff(slot.w le 0f.lit) { continueLoop() }
                    val toLight = let("toLight", slot.xyz - worldPos)
                    val dist = let("dist", length(toLight))
                    iff(dist ge slot.w) { continueLoop() }
                    val pl = let("pl", toLight / max(dist, epsilon))
                    val pNdotL = let("pNdotL", max(dot(n, pl), 0f.lit))
                    iff(pNdotL le 0f.lit) { continueLoop() }
                    val falloff = let("falloff", clamp(1f.lit - (dist * dist) / (slot.w * slot.w), 0f.lit, 1f.lit))
                    val attenuation = let("attenuation", falloff * falloff / max(dist * dist, epsilon))
                    val ph = let("ph", normalize(v + pl))
                    val pNdotH = let("pNdotH", max(dot(n, ph), 0f.lit))
                    val pFresnel = let("pFresnel", fresnelSchlick(max(dot(ph, v), 0f.lit), f0))
                    val pSpecular = let(
                        "pSpecular",
                        (distributionGgx(pNdotH, roughness) * geometrySmith(nDotV, pNdotL, roughness) * pFresnel) /
                            max(4f.lit * nDotV * pNdotL, epsilon),
                    )
                    val pDiffuse = let("pDiffuse", (vec3(1f.lit) - pFresnel) * (1f.lit - metallic) * albedo / pi)
                    val pRadiance = let("pRadiance", pointLightColors[i].xyz * pi * pNdotL * attenuation)
                    assign(litColor, litColor + (pDiffuse + pSpecular) * pRadiance)
                }
                // An additive draw is light added to what is behind it, so it fades out in fog, the fog being
                // behind it already: fogged toward the fog colour, it would add that colour over its whole quad.
                val additive = addsUnlit or (blendCode eq TexturedBlend.AddsLit.code.toUInt().lit)
                val emitted = select(litColor, albedo + emissive, addsUnlit)
                val fogTarget = select(fogColor.rgb, vec3(0f.lit), additive)
                val litShaded = applyFog(displayTransform.display(emitted, exposure.x), worldPos, fogTarget)
                val shadedRgb = variable("shadedRgb", litShaded)
                iff(materialUnlit) {
                    val stored = let("debugUnlitStored", baseColorFactor.rgb * baseColorSample.rgb * color)
                    val unlitReflected = variable("debugUnlitRgb", unlitSignedChrome(stored, n, v, emissiveFactor.w))
                    if (includeSurfaceDeposit) {
                        applyUnlitSurfaceDeposit(unlitReflected, n, worldPos, cameraPosition, surfaceDeposit, drawFade, simplexFn = depositNoise)
                    }
                    assign(shadedRgb, displayTransform.unlit(unlitReflected))
                }
                val shaded = vec4(shadedRgb, sourceAlpha)
                // Clay lights the geometric normal: the normal map is a texture too.
                val clayNDotL = let("clayNDotL", max(dot(normalize(normal), l), 0f.lit))
                val surface = DebugSurface(
                    n,
                    worldPos,
                    displayTransform.encoded(albedo),
                    shadow = shadowFactor,
                    shadowCascade = cascades.shadowCascade(worldPos),
                    clay = displayTransform.display(clayRadiance(clayNDotL, shadowFactor, lightColor.xyz, clayAmbient(lightColor)), exposure.x),
                )
                assign(finalColor, debugViewColor(debugView, cameraPosition, surface, shaded))
            }
            if (allowDiscard) {
                // Coverage is applied after every derivative, including those used by debug views.
                val coverage = materialCoverage(sourceAlpha, pbrFactors.z, finalColor.a)
                // exposure.y is the share of the draw's pixels to discard (1 - its fade); a copy's own fade thins what is left.
                ditherFade(if (instanceFade != null) 1f.lit - (1f.lit - exposure.y) * instanceFade else exposure.y)
                colorOutput(vec4(finalColor.rgb, coverage))
            } else {
                // Discard-free opaque path: preserves hardware Early-Z / FPK and skips fwidth + Bayer ALU.
                colorOutput(finalColor)
            }
        }
    }

/** `textured` for [clipSpace]: the shadow lookup's V axis follows the backend, as in lit_shadow. */
fun texturedShader(clipSpace: ClipSpace): AslShaderDefinition = textured(clipSpace)

/** [texturedShader] with optional dynamic surface-deposit math (`includeSurfaceDeposit = false` omits 3-octave Simplex noise). */
fun texturedShader(clipSpace: ClipSpace, includeSurfaceDeposit: Boolean): AslShaderDefinition =
    textured(clipSpace, includeSurfaceDeposit = includeSurfaceDeposit)

/** Discard-free opaque companion of [texturedShader] for hardware Early-Z / Forward Pixel Kill. */
fun texturedSolidShader(clipSpace: ClipSpace): AslShaderDefinition = textured(clipSpace, allowDiscard = false)

/** [texturedSolidShader] with optional dynamic surface-deposit math. */
fun texturedSolidShader(clipSpace: ClipSpace, includeSurfaceDeposit: Boolean): AslShaderDefinition =
    textured(clipSpace, allowDiscard = false, includeSurfaceDeposit = includeSurfaceDeposit)

/** `textured` drawing many copies of one mesh, each placed by its own instance matrix. */
fun instancedTexturedShader(clipSpace: ClipSpace): AslShaderDefinition = textured(clipSpace, instanced = true)

/** [instancedTexturedShader] with optional dynamic surface-deposit math. */
fun instancedTexturedShader(clipSpace: ClipSpace, includeSurfaceDeposit: Boolean): AslShaderDefinition =
    textured(clipSpace, instanced = true, includeSurfaceDeposit = includeSurfaceDeposit)

/** Discard-free opaque companion of [instancedTexturedShader]. */
fun instancedTexturedSolidShader(clipSpace: ClipSpace): AslShaderDefinition =
    textured(clipSpace, instanced = true, allowDiscard = false)

/** [instancedTexturedSolidShader] with optional dynamic surface-deposit math. */
fun instancedTexturedSolidShader(clipSpace: ClipSpace, includeSurfaceDeposit: Boolean): AslShaderDefinition =
    textured(clipSpace, instanced = true, allowDiscard = false, includeSurfaceDeposit = includeSurfaceDeposit)

/**
 * [instancedTexturedShader] reading a tint and fade per copy after its matrix, for a pipeline built
 * with `PipelineVariant.InstancedTinted`: copies that differ only in base colour or dither fade
 * draw as one, each as it would alone.
 */
fun instancedTexturedTintedShader(clipSpace: ClipSpace): AslShaderDefinition = textured(clipSpace, instanced = true, tinted = true)

/** [instancedTexturedTintedShader] with optional dynamic surface-deposit math. */
fun instancedTexturedTintedShader(clipSpace: ClipSpace, includeSurfaceDeposit: Boolean): AslShaderDefinition =
    textured(clipSpace, instanced = true, tinted = true, includeSurfaceDeposit = includeSurfaceDeposit)

/** Discard-free opaque companion of [instancedTexturedTintedShader] when no instance fades below 1.0. */
fun instancedTexturedTintedSolidShader(clipSpace: ClipSpace): AslShaderDefinition =
    textured(clipSpace, instanced = true, tinted = true, allowDiscard = false)

/** [instancedTexturedTintedSolidShader] with optional dynamic surface-deposit math. */
fun instancedTexturedTintedSolidShader(clipSpace: ClipSpace, includeSurfaceDeposit: Boolean): AslShaderDefinition =
    textured(clipSpace, instanced = true, tinted = true, allowDiscard = false, includeSurfaceDeposit = includeSurfaceDeposit)

/** The instance tint's location: after PositionNormalColorUv's four attributes and the matrix's four columns. */
private const val INSTANCE_TINT_LOCATION = 8

/**
 * The UV to sample a textured material at, and its screen derivatives, after the material's
 * texture animation (`textureFrames`, `textureScroll`; see `TextureAnimation`).
 *
 * The scroll and the frame sheet work in the image's own UV space, where V runs down the image:
 * the vertex stage flipped V for the bitmap decoder, so it is flipped back here and again at the
 * end. Frames run in reading order, a run of `frames.w` of them starting at the cell `scroll.w`
 * and looping inside it. A frame wraps the UV into its cell with `fract`, which jumps inside a
 * primitive, so the derivatives come from the unwrapped UV scaled to the cell; a 1 x 1 sheet skips
 * the wrap entirely and samples exactly as a still texture.
 */
internal fun AslBlockBuilder.animatedTextureUv(uv: AslExpr, frames: AslExpr, scroll: AslExpr): Triple<AslExpr, AslExpr, AslExpr> {
    val time = scroll.z
    val imageUv = let("imageUv", vec2(uv.x, 1f.lit - uv.y) + scroll.xy * time)
    val sheet = let("sheet", frames.xy)
    val played = let("played", floor(time * frames.z))
    val frame = let("frame", scroll.w + (played - frames.w * floor(played / frames.w)))
    val cell = let("cell", vec2(frame - sheet.x * floor(frame / sheet.x), floor(frame / sheet.x)))
    val inCell = let("inCell", (fract(imageUv) + cell) / sheet)
    val animated = let("animated", select(imageUv, inCell, (sheet.x * sheet.y) gt 1.5f.lit))
    return Triple(
        let("sampleUv", vec2(animated.x, 1f.lit - animated.y)),
        let("uvDx", dpdx(uv) / sheet),
        let("uvDy", dpdy(uv) / sheet),
    )
}

/** Draw-uniform blend code and bound PBR texture channel flags unpacked from `pbrFactors.w`. */
internal class PbrFactorFlags(
    val blendCode: AslExpr,
    val hasMetallicRoughness: AslExpr,
    val hasNormal: AslExpr,
    val hasOcclusion: AslExpr,
    val hasEmissive: AslExpr,
)

/** Unpacks the low 2-bit `TexturedBlend` (or single-draw skinned unlit) code from `pbrFactors.w`. */
internal fun AslBlockBuilder.decodeBlendCode(pbrFactors: AslExpr): AslExpr {
    val rawCode = let("pbrRawCode", toU32(pbrFactors.w + 0.5f.lit))
    return let("blendCode", rawCode - (rawCode / 4u.lit) * 4u.lit)
}

/**
 * Unpacks both the low 2-bit blend/unlit code and the optional 4-bit [PbrChannelMask] from
 * `pbrFactors.w`. Legacy unencoded values (`< 64`) decode with every channel enabled (`15u`).
 */
internal fun AslBlockBuilder.decodePbrFactorFlags(pbrFactors: AslExpr): PbrFactorFlags {
    val rawCode = let("pbrRawCode", toU32(pbrFactors.w + 0.5f.lit))
    val blendCode = let("blendCode", rawCode - (rawCode / 4u.lit) * 4u.lit)
    val flagBit = PbrChannelMask.ENCODED_FLAG.toUInt().lit
    val encoded = rawCode ge flagBit
    val mask = let(
        "pbrChannelMask",
        select(
            PbrChannelMask.ALL.toUInt().lit,
            (select(flagBit, rawCode, encoded) - flagBit) / 4u.lit,
            encoded,
        ),
    )
    val m1 = let("pbrMaskShift1", mask / 2u.lit)
    val m2 = let("pbrMaskShift2", mask / 4u.lit)
    return PbrFactorFlags(
        blendCode = blendCode,
        hasMetallicRoughness = (mask - m1 * 2u.lit) eq 1u.lit,
        hasNormal = (m1 - m2 * 2u.lit) eq 1u.lit,
        hasOcclusion = (m2 - (m2 / 2u.lit) * 2u.lit) eq 1u.lit,
        hasEmissive = mask ge PbrChannelMask.EMISSIVE.toUInt().lit,
    )
}
