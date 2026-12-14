/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MagicNumber")

package com.awakekt.awake.asset.gltf

import com.awakekt.awake.core.animation.AnimationClip
import com.awakekt.awake.core.animation.AnimationProperty
import com.awakekt.awake.core.animation.Skeleton
import com.awakekt.awake.core.animation.Skin
import com.awakekt.awake.core.geometry.MorphTarget

/**
 * Optional encoded PNG/JPEG PBR texture payloads embedded into a `.glb` exported by [GlbWriter].
 *
 * @property baseColor Encoded base-color (albedo) image bytes, or `null`.
 * @property metallicRoughness Encoded metallic-roughness image bytes, or `null`.
 * @property normal Encoded tangent-space normal map bytes, or `null`.
 * @property occlusion Encoded ambient occlusion map bytes, or `null`.
 * @property emissive Encoded emissive map bytes, or `null`.
 */
class GlbExportTextureSet(
    val baseColor: ByteArray? = null,
    val metallicRoughness: ByteArray? = null,
    val normal: ByteArray? = null,
    val occlusion: ByteArray? = null,
    val emissive: ByteArray? = null,
) {
    /** Common empty texture set. */
    companion object {
        /** Empty texture set with no embedded images. */
        val Empty: GlbExportTextureSet = GlbExportTextureSet()
    }
}

/**
 * Surface transparency and culling flags written to a glTF 2.0 material by [GlbWriter].
 *
 * @property alphaMode glTF alpha mode ([GltfAlphaMode.OPAQUE], [GltfAlphaMode.MASK], or [GltfAlphaMode.BLEND]).
 * @property alphaCutoff Cutoff threshold written when [alphaMode] is [GltfAlphaMode.MASK].
 * @property doubleSided Whether back-face culling is disabled.
 */
data class GlbExportSurface(
    val alphaMode: GltfAlphaMode = GltfAlphaMode.OPAQUE,
    val alphaCutoff: Float = 0.5f,
    val doubleSided: Boolean = false,
) {
    /** Common surface presets. */
    companion object {
        /** Default opaque single-sided surface preset. */
        val Opaque: GlbExportSurface = GlbExportSurface()
    }
}

/**
 * PBR material parameters written to a glTF 2.0 material entry by [GlbWriter].
 *
 * @property name Material name written to JSON.
 * @property baseColorFactor Linear RGBA factor (4 floats).
 * @property metallicFactor Metallic scalar in `[0, 1]`.
 * @property roughnessFactor Roughness scalar in `[0, 1]`.
 * @property emissiveFactor Linear RGB emissive factor (3 floats).
 * @property surface Alpha mode, cutoff, and culling flags.
 * @property textures Optional encoded PNG/JPEG PBR textures embedded in the GLB BIN chunk.
 */
class GlbExportMaterial(
    val name: String,
    val baseColorFactor: FloatArray = floatArrayOf(1f, 1f, 1f, 1f),
    val metallicFactor: Float = 0f,
    val roughnessFactor: Float = 0.65f,
    val emissiveFactor: FloatArray = floatArrayOf(0f, 0f, 0f),
    val surface: GlbExportSurface = GlbExportSurface.Opaque,
    val textures: GlbExportTextureSet = GlbExportTextureSet.Empty,
)

/**
 * Optional skinning and morph-target deformation payloads attached to a [GlbExportMesh].
 *
 * @property jointIndices Optional skinning joint indices (`vertexCount * 4` ints).
 * @property jointWeights Optional skinning joint weights (`vertexCount * 4` floats).
 * @property morphTargets Optional glTF morph targets written to `primitives[0].targets` and `extras.targetNames`.
 */
class GlbExportDeformation(
    val jointIndices: IntArray? = null,
    val jointWeights: FloatArray? = null,
    val morphTargets: List<MorphTarget> = emptyList(),
) {
    /** Common deformation presets. */
    companion object {
        /** Empty deformation payload for static rigid meshes. */
        val None: GlbExportDeformation = GlbExportDeformation()
    }
}

/**
 * Format-neutral mesh payload exported as one glTF mesh primitive by [GlbWriter].
 *
 * @property name Mesh name written into the glTF JSON.
 * @property positions Vertex positions (`vertexCount * 3` floats).
 * @property normals Vertex normals (`vertexCount * 3` floats).
 * @property uvs Vertex UVs (`vertexCount * 2` floats).
 * @property indices Triangle index list (`IntArray`).
 * @property material PBR material specification for this primitive.
 * @property deformation Optional skeletal skinning weights and glTF morph targets.
 */
class GlbExportMesh(
    val name: String,
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val indices: IntArray,
    val material: GlbExportMaterial = GlbExportMaterial(name),
    val deformation: GlbExportDeformation = GlbExportDeformation.None,
)

/**
 * Pure Kotlin Multiplatform binary glTF 2.0 (`.glb`) writer.
 *
 * Produces self-contained, 4-byte-aligned GLB v2 binaries carrying PBR materials, embedded PNG/JPEG
 * textures, skinned meshes, skeletal hierarchies, inverse bind matrices, animation clips, and glTF
 * morph targets that round-trip cleanly through [GltfParser] and [GltfMorphTargetReader].
 */
object GlbWriter {
    private const val GLB_MAGIC = 0x46546C67
    private const val GLB_VERSION = 2
    private const val CHUNK_JSON = 0x4E4F534A
    private const val CHUNK_BIN = 0x004E4942
    private const val JSON_PAD_SPACE: Byte = 0x20

    /**
     * Encodes [meshes] with optional [skeleton], [skin], and [animations] into a binary `.glb` payload.
     *
     * @param meshes Non-empty list of meshes to write.
     * @param skeleton Optional skeletal bone hierarchy.
     * @param skin Optional skin binding [meshes] to [skeleton].
     * @param animations Optional named animation clips targeting [skeleton].
     * @return Complete binary glTF 2.0 `.glb` byte array.
     */
    fun write(
        meshes: List<GlbExportMesh>,
        skeleton: Skeleton? = null,
        skin: Skin? = null,
        animations: Map<String, AnimationClip> = emptyMap(),
    ): ByteArray {
        require(meshes.isNotEmpty()) { "GlbWriter.write requires at least one mesh." }
        val col = GlbChunkCollector()
        val nodes = ArrayList<String>()
        val rootNodes = ArrayList<Int>()
        val hasRig = skeleton != null && skin != null

        if (skeleton != null && skin != null) {
            appendSkeletonNodes(skeleton, nodes)
            rootNodes.addAll(skeleton.roots)
        }
        val materials = ArrayList<String>(meshes.size)
        val meshDefs = ArrayList<String>(meshes.size)
        for ((idx, mesh) in meshes.withIndex()) {
            materials += buildMaterialJson(mesh.material, col)
            meshDefs += buildMeshJson(mesh, idx, col)
            val skinPart = if (hasRig && mesh.deformation.jointIndices != null) ""","skin":0""" else ""
            val safeName = GlbChunkCollector.escapeJson(mesh.name)
            nodes += """{"name":"$safeName","mesh":$idx$skinPart}"""
            rootNodes += nodes.lastIndex
        }
        val skinsSection = if (skeleton != null && skin != null) buildSkinsSection(skin, col) else ""
        val animSection = if (hasRig && animations.isNotEmpty()) buildAnimationsSection(animations, col) else ""
        val sections = GlbRootSections(rootNodes, nodes, materials, meshDefs, skinsSection, animSection)
        return packGlbContainer(assembleRootJson(col, sections), col.bin.toByteArray())
    }

    private fun appendSkeletonNodes(skeleton: Skeleton, nodes: MutableList<String>) {
        for ((idx, bone) in skeleton.bones.withIndex()) {
            val parts = ArrayList<String>()
            val safeName = GlbChunkCollector.escapeJson(bone.name ?: "bone_$idx")
            parts += """"name":"$safeName""""
            parts += """"translation":[${fmt(bone.translation.x)},${fmt(bone.translation.y)},${fmt(bone.translation.z)}]"""
            parts += """"rotation":[${fmt(bone.rotation.x)},${fmt(bone.rotation.y)},${fmt(bone.rotation.z)},${fmt(bone.rotation.w)}]"""
            parts += """"scale":[${fmt(bone.scale.x)},${fmt(bone.scale.y)},${fmt(bone.scale.z)}]"""
            if (bone.children.isNotEmpty()) parts += """"children":[${bone.children.joinToString(",")}]"""
            nodes += "{${parts.joinToString(",")}}"
        }
    }

    private fun buildMaterialJson(spec: GlbExportMaterial, col: GlbChunkCollector): String {
        val baseTex = col.addTexture(spec.textures.baseColor)
        val mrTex = col.addTexture(spec.textures.metallicRoughness)
        val normalTex = col.addTexture(spec.textures.normal)
        val occTex = col.addTexture(spec.textures.occlusion)
        val emTex = col.addTexture(spec.textures.emissive)
        val bc = spec.baseColorFactor
        val r = fmt(bc.getOrElse(0) { 1f })
        val g = fmt(bc.getOrElse(1) { 1f })
        val b = fmt(bc.getOrElse(2) { 1f })
        val a = fmt(bc.getOrElse(3) { 1f })
        val pbrParts = ArrayList<String>()
        pbrParts += """"baseColorFactor":[$r,$g,$b,$a]"""
        if (baseTex != null) pbrParts += """"baseColorTexture":{"index":$baseTex}"""
        pbrParts += """"metallicFactor":${fmt(spec.metallicFactor)}"""
        pbrParts += """"roughnessFactor":${fmt(spec.roughnessFactor)}"""
        if (mrTex != null) pbrParts += """"metallicRoughnessTexture":{"index":$mrTex}"""

        val matParts = ArrayList<String>()
        matParts += """"name":"${GlbChunkCollector.escapeJson(spec.name)}""""
        matParts += """"pbrMetallicRoughness":{${pbrParts.joinToString(",")}}"""
        if (normalTex != null) matParts += """"normalTexture":{"index":$normalTex}"""
        if (occTex != null) matParts += """"occlusionTexture":{"index":$occTex}"""
        if (emTex != null) matParts += """"emissiveTexture":{"index":$emTex}"""
        appendMaterialTail(spec, matParts)
        return "{${matParts.joinToString(",")}}"
    }

    private fun appendMaterialTail(spec: GlbExportMaterial, matParts: MutableList<String>) {
        val ef = spec.emissiveFactor
        if (ef.size >= 3 && ef.any { it > 0f }) {
            matParts += """"emissiveFactor":[${fmt(ef[0])},${fmt(ef[1])},${fmt(ef[2])}]"""
        }
        val surface = spec.surface
        if (surface.alphaMode != GltfAlphaMode.OPAQUE) {
            matParts += """"alphaMode":"${surface.alphaMode.name}""""
            if (surface.alphaMode == GltfAlphaMode.MASK) matParts += """"alphaCutoff":${fmt(surface.alphaCutoff)}"""
        }
        if (surface.doubleSided) matParts += """"doubleSided":true"""
    }

    private fun buildMeshJson(mesh: GlbExportMesh, materialIdx: Int, col: GlbChunkCollector): String {
        val posAcc = col.addFloatVec(mesh.positions, 3, GlbChunkCollector.TARGET_ARRAY_BUFFER, includeBounds = true)
        val nrmAcc = col.addFloatVec(mesh.normals, 3, GlbChunkCollector.TARGET_ARRAY_BUFFER)
        val uvAcc = col.addFloatVec(mesh.uvs, 2, GlbChunkCollector.TARGET_ARRAY_BUFFER)
        val idxAcc = col.addIndices(mesh.indices)
        val attrs = ArrayList<String>()
        attrs += """"POSITION":$posAcc"""
        attrs += """"NORMAL":$nrmAcc"""
        attrs += """"TEXCOORD_0":$uvAcc"""
        val joints = mesh.deformation.jointIndices
        val weights = mesh.deformation.jointWeights
        if (joints != null && weights != null) {
            attrs += """"JOINTS_0":${col.addU16Vec4(joints)}"""
            attrs += """"WEIGHTS_0":${col.addFloatVec(weights, 4, GlbChunkCollector.TARGET_ARRAY_BUFFER)}"""
        }
        val (targetsJson, extrasJson) = buildMorphTargetsJson(mesh.deformation.morphTargets, col)
        val safeName = GlbChunkCollector.escapeJson(mesh.name)
        val prim = """{"attributes":{${attrs.joinToString(",")}},"indices":$idxAcc,"material":$materialIdx$targetsJson}"""
        return """{"name":"$safeName","primitives":[$prim]$extrasJson}"""
    }

    private fun buildMorphTargetsJson(targets: List<MorphTarget>, col: GlbChunkCollector): Pair<String, String> {
        if (targets.isEmpty()) return "" to ""
        val entries = ArrayList<String>(targets.size)
        val names = ArrayList<String>(targets.size)
        for (target in targets) {
            val posAcc = col.addFloatVec(target.positionDeltas, 3, GlbChunkCollector.TARGET_ARRAY_BUFFER, includeBounds = true)
            val nrmPart = target.normalDeltas?.let {
                ""","NORMAL":${col.addFloatVec(it, 3, GlbChunkCollector.TARGET_ARRAY_BUFFER)}"""
            }.orEmpty()
            entries += """{"POSITION":$posAcc$nrmPart}"""
            names += """"${GlbChunkCollector.escapeJson(target.id)}""""
        }
        val weights = List(targets.size) { "0.0" }.joinToString(",")
        val targetsPart = ""","targets":[${entries.joinToString(",")}]"""
        val extrasPart = ""","weights":[$weights],"extras":{"targetNames":[${names.joinToString(",")}]}"""
        return targetsPart to extrasPart
    }

    private fun buildSkinsSection(skin: Skin, col: GlbChunkCollector): String {
        val ibmFloats = FloatArray(skin.inverseBindMatrices.size * 16)
        for ((j, mat) in skin.inverseBindMatrices.withIndex()) {
            mat.data.copyInto(ibmFloats, j * 16)
        }
        val ibmAcc = col.addFloatVec(ibmFloats, 16, null)
        return ""","skins":[{"inverseBindMatrices":$ibmAcc,"joints":[${skin.joints.joinToString(",")}]}]"""
    }

    private fun buildAnimationsSection(animations: Map<String, AnimationClip>, col: GlbChunkCollector): String {
        val animJsons = ArrayList<String>(animations.size)
        for ((name, clip) in animations) {
            val channels = ArrayList<String>()
            val samplers = ArrayList<String>()
            for (ch in clip.channels) {
                val timeAcc = col.addFloatVec(ch.sampler.times, 1, null, includeBounds = true)
                val valAcc = col.addFloatVec(ch.sampler.values, ch.sampler.componentsPerKeyframe, null)
                val path = when (ch.property) {
                    AnimationProperty.Translation -> "translation"
                    AnimationProperty.Rotation -> "rotation"
                    AnimationProperty.Scale -> "scale"
                }
                val sIdx = samplers.size
                samplers += """{"input":$timeAcc,"output":$valAcc,"interpolation":"LINEAR"}"""
                channels += """{"sampler":$sIdx,"target":{"node":${ch.targetBone},"path":"$path"}}"""
            }
            val safeName = GlbChunkCollector.escapeJson(name)
            animJsons += """{"name":"$safeName","channels":[${channels.joinToString(",")}],"samplers":[${samplers.joinToString(",")}]}"""
        }
        return ""","animations":[${animJsons.joinToString(",")}]"""
    }

    private fun assembleRootJson(col: GlbChunkCollector, s: GlbRootSections): String {
        col.bin.align4()
        val texSection = if (col.images.isEmpty()) {
            ""
        } else {
            val samplers = """[{"magFilter":9729,"minFilter":9987,"wrapS":10497,"wrapT":10497}]"""
            ""","samplers":$samplers,"images":[${col.images.joinToString(",")}],"textures":[${col.textures.joinToString(",")}]"""
        }
        return buildString {
            append("""{"asset":{"version":"2.0","generator":"Awake GlbWriter"},""")
            append(""""scene":0,"scenes":[{"nodes":[${s.rootNodes.joinToString(",")}]}],""")
            append(""""nodes":[${s.nodes.joinToString(",")}],""")
            append(""""materials":[${s.materials.joinToString(",")}],""")
            append(""""meshes":[${s.meshDefs.joinToString(",")}]""")
            append(s.skinsSection)
            append(s.animSection)
            append(texSection)
            append(""","buffers":[{"byteLength":${col.bin.size}}],""")
            append(""""bufferViews":[${col.bufferViews.joinToString(",")}],""")
            append(""""accessors":[${col.accessors.joinToString(",")}]}""")
        }
    }

    private fun packGlbContainer(jsonText: String, binData: ByteArray): ByteArray {
        val jsonBuf = GlbBinaryBuffer(jsonText.length + 16)
        jsonBuf.writeBytes(jsonText.encodeToByteArray())
        jsonBuf.align4(JSON_PAD_SPACE)
        val jsonBytes = jsonBuf.toByteArray()
        val totalLen = 12 + 8 + jsonBytes.size + 8 + binData.size
        val out = GlbBinaryBuffer(totalLen)
        out.writeI32Le(GLB_MAGIC)
        out.writeI32Le(GLB_VERSION)
        out.writeI32Le(totalLen)
        out.writeI32Le(jsonBytes.size)
        out.writeI32Le(CHUNK_JSON)
        out.writeBytes(jsonBytes)
        out.writeI32Le(binData.size)
        out.writeI32Le(CHUNK_BIN)
        out.writeBytes(binData)
        return out.toByteArray()
    }

    private fun fmt(v: Float): String = GlbChunkCollector.formatDecimal(v)

    private class GlbRootSections(
        val rootNodes: List<Int>,
        val nodes: List<String>,
        val materials: List<String>,
        val meshDefs: List<String>,
        val skinsSection: String,
        val animSection: String,
    )
}
