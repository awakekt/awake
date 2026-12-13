/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MagicNumber")

package com.awakekt.awake.asset.gltf

import com.awakekt.awake.core.geometry.MorphTarget
import com.awakekt.awake.core.io.BinaryReader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Pure Kotlin Multiplatform glTF 2.0 morph target (Shape Key) reader.
 *
 * Extracts `primitives[].targets` (`POSITION` and optional `NORMAL` deltas, supporting both dense
 * and sparse VEC3 accessors) together with `mesh.extras.targetNames` from binary `.glb` or JSON
 * `.gltf` assets.
 */
object GltfMorphTargetReader {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Parses glTF 2.0 morph targets keyed by `meshIndex -> primitiveIndex -> List<MorphTarget>`.
     *
     * Returns an empty map when the asset declares no morph targets or cannot be parsed.
     *
     * @param assetBytes Raw `.glb` binary or UTF-8 `.gltf` JSON bytes.
     * @param externalBuffers Optional map of external `.bin` buffer URIs to bytes.
     * @param limits Safety limits enforced when reading binary GLB containers.
     * @return Map of mesh indices to per-primitive lists of decoded [MorphTarget] deltas.
     */
    fun readMorphTargets(
        assetBytes: ByteArray,
        externalBuffers: Map<String, ByteArray> = emptyMap(),
        limits: GltfLimits = GltfLimits.Default,
    ): Map<Int, List<List<MorphTarget>>> {
        val ctx = buildParseContext(assetBytes, externalBuffers, limits) ?: return emptyMap()
        val result = HashMap<Int, List<List<MorphTarget>>>()
        for ((meshIdx, meshEl) in ctx.meshes.withIndex()) {
            val meshObj = meshEl.jsonObject
            val targetNames = extractTargetNames(meshObj)
            val prims = meshObj["primitives"]?.jsonArray
            if (prims != null) {
                val primTargets = prims.map { parsePrimitiveTargets(it.jsonObject, targetNames, ctx) }
                if (primTargets.any { it.isNotEmpty() }) result[meshIdx] = primTargets
            }
        }
        return result
    }

    private fun buildParseContext(
        assetBytes: ByteArray,
        externalBuffers: Map<String, ByteArray>,
        limits: GltfLimits,
    ): MorphParseCtx? {
        val pair = extractJsonAndBin(assetBytes, limits) ?: return null
        val rootObj = pair.first
        val meshes = rootObj["meshes"]?.jsonArray
        val accessors = rootObj["accessors"]?.jsonArray
        val bufferViews = rootObj["bufferViews"]?.jsonArray
        return if (meshes != null && accessors != null && bufferViews != null) {
            val buffers = resolveBuffers(rootObj["buffers"]?.jsonArray, pair.second, externalBuffers)
            MorphParseCtx(meshes, accessors, bufferViews, buffers, limits)
        } else {
            null
        }
    }

    private fun parsePrimitiveTargets(
        primObj: JsonObject,
        targetNames: List<String>,
        ctx: MorphParseCtx,
    ): List<MorphTarget> {
        val targets = primObj["targets"]?.jsonArray ?: return emptyList()
        return targets.mapIndexedNotNull { idx, targetEl ->
            parseSingleTarget(idx, targetEl.jsonObject, targetNames, ctx)
        }
    }

    private fun parseSingleTarget(
        idx: Int,
        targetObj: JsonObject,
        targetNames: List<String>,
        ctx: MorphParseCtx,
    ): MorphTarget? {
        val posDeltas = targetObj["POSITION"]?.jsonPrimitive?.intOrNull?.let { readVec3Accessor(it, ctx) }
        return posDeltas?.let { deltas ->
            val nrmDeltas = targetObj["NORMAL"]?.jsonPrimitive?.intOrNull?.let { readVec3Accessor(it, ctx) }
            val name = targetNames.getOrNull(idx)?.takeIf { it.isNotBlank() } ?: "morph_$idx"
            MorphTarget(id = name, positionDeltas = deltas, normalDeltas = nrmDeltas)
        }
    }

    private fun readVec3Accessor(accessorIdx: Int, ctx: MorphParseCtx): FloatArray? {
        val acc = ctx.accessors.getOrNull(accessorIdx)?.jsonObject
        val validCount = acc?.get("count")?.jsonPrimitive?.intOrNull?.takeIf { it in 0..ctx.limits.maxAccessorCount }
        val isFloat = acc?.get("componentType")?.jsonPrimitive?.intOrNull == COMP_FLOAT
        if (acc == null || validCount == null || !isFloat) return null
        val out = FloatArray(validCount * 3)
        acc["bufferView"]?.jsonPrimitive?.intOrNull?.let { fillDenseVec3(out, acc, it, ctx) }
        acc["sparse"]?.jsonObject?.let { applySparseVec3(out, it, ctx) }
        return out
    }

    private fun fillDenseVec3(out: FloatArray, acc: JsonObject, bvIdx: Int, ctx: MorphParseCtx) {
        val bv = ctx.bufferViews.getOrNull(bvIdx)?.jsonObject
        val buf = bv?.let { ctx.buffers.getOrNull(it["buffer"]?.jsonPrimitive?.intOrNull ?: 0) }
        if (bv == null || buf == null) return
        val baseOff = (bv["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0) +
            (acc["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0)
        val stride = bv["byteStride"]?.jsonPrimitive?.intOrNull ?: VEC3_BYTES
        val reader = BinaryReader(buf)
        val count = out.size / 3
        for (i in 0 until count) {
            val off = baseOff + i * stride
            if (off < 0 || off + VEC3_BYTES > buf.size) break
            out[i * 3] = reader.readFloatLeAt(off)
            out[i * 3 + 1] = reader.readFloatLeAt(off + 4)
            out[i * 3 + 2] = reader.readFloatLeAt(off + 8)
        }
    }

    private fun applySparseVec3(out: FloatArray, sparse: JsonObject, ctx: MorphParseCtx) {
        val sparseCount = sparse["count"]?.jsonPrimitive?.intOrNull ?: return
        val idxObj = sparse["indices"]?.jsonObject
        val idxSlice = resolveSlice(idxObj, ctx)
        val valSlice = resolveSlice(sparse["values"]?.jsonObject, ctx)
        if (idxObj == null || idxSlice == null || valSlice == null) return
        val idxComp = idxObj["componentType"]?.jsonPrimitive?.intOrNull ?: COMP_UNSIGNED_SHORT
        val idxWidth = sparseIndexWidth(idxComp)
        val idxReader = BinaryReader(idxSlice.bytes)
        val valReader = BinaryReader(valSlice.bytes)
        for (k in 0 until sparseCount) {
            val io = idxSlice.offset + k * idxWidth
            val vo = valSlice.offset + k * VEC3_BYTES
            if (io + idxWidth > idxSlice.bytes.size || vo + VEC3_BYTES > valSlice.bytes.size) break
            val targetIdx = readSparseIndex(idxReader, idxSlice.bytes, io, idxComp)
            if (targetIdx >= 0 && targetIdx * 3 + 2 < out.size) {
                out[targetIdx * 3] = valReader.readFloatLeAt(vo)
                out[targetIdx * 3 + 1] = valReader.readFloatLeAt(vo + 4)
                out[targetIdx * 3 + 2] = valReader.readFloatLeAt(vo + 8)
            }
        }
    }

    private fun resolveSlice(holder: JsonObject?, ctx: MorphParseCtx): BufferSlice? {
        val bv = holder?.get("bufferView")?.jsonPrimitive?.intOrNull
            ?.let { ctx.bufferViews.getOrNull(it)?.jsonObject }
        val buf = bv?.let { ctx.buffers.getOrNull(it["buffer"]?.jsonPrimitive?.intOrNull ?: 0) }
        return if (holder != null && bv != null && buf != null) {
            val off = (bv["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0) +
                (holder["byteOffset"]?.jsonPrimitive?.intOrNull ?: 0)
            BufferSlice(buf, off)
        } else {
            null
        }
    }

    private fun extractJsonAndBin(bytes: ByteArray, limits: GltfLimits): Pair<JsonObject, ByteArray?>? =
        if (isGlbHeader(bytes)) {
            runCatching {
                val container = readGlbContainer(bytes, GltfReadContext(limits))
                json.parseToJsonElement(container.json).jsonObject to container.bin
            }.getOrNull()
        } else {
            runCatching { json.parseToJsonElement(bytes.decodeToString()).jsonObject }.getOrNull()?.let { it to null }
        }

    private class MorphParseCtx(
        val meshes: JsonArray,
        val accessors: JsonArray,
        val bufferViews: JsonArray,
        val buffers: List<ByteArray>,
        val limits: GltfLimits,
    )

    private class BufferSlice(
        val bytes: ByteArray,
        val offset: Int,
    )
}

private const val COMP_UNSIGNED_BYTE = 5121
private const val COMP_UNSIGNED_SHORT = 5123
private const val COMP_UNSIGNED_INT = 5125
private const val COMP_FLOAT = 5126
private const val VEC3_BYTES = 12
private val GLB_MAGIC_BYTES = byteArrayOf('g'.code.toByte(), 'l'.code.toByte(), 'T'.code.toByte(), 'F'.code.toByte())

private fun sparseIndexWidth(compType: Int): Int = when (compType) {
    COMP_UNSIGNED_BYTE -> 1
    COMP_UNSIGNED_INT -> 4
    else -> 2
}

private fun readSparseIndex(reader: BinaryReader, bytes: ByteArray, offset: Int, compType: Int): Int = when (compType) {
    COMP_UNSIGNED_BYTE -> bytes[offset].toInt() and 0xFF
    COMP_UNSIGNED_INT -> reader.readUnsignedIntLeAt(offset).toInt()
    else -> reader.readUnsignedShortLeAt(offset)
}

private fun isGlbHeader(bytes: ByteArray): Boolean =
    bytes.size >= GLB_MAGIC_BYTES.size && GLB_MAGIC_BYTES.indices.all { bytes[it] == GLB_MAGIC_BYTES[it] }

private fun resolveBuffers(
    buffersArr: JsonArray?,
    binChunk: ByteArray?,
    externalBuffers: Map<String, ByteArray>,
): List<ByteArray> = buffersArr?.mapIndexed { idx, el ->
    val uri = el.jsonObject["uri"]?.jsonPrimitive?.contentOrNull
    when {
        uri == null && idx == 0 && binChunk != null -> binChunk
        uri != null -> externalBuffers[uri] ?: ByteArray(0)
        else -> ByteArray(0)
    }
}.orEmpty()

private fun extractTargetNames(meshObj: JsonObject): List<String> =
    meshObj["extras"]?.jsonObject?.get("targetNames")?.jsonArray
        ?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
