/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.gltf

import com.awakekt.awake.render.texture.GpuImageSource
import com.awakekt.awake.render.texture.PbrImageSet
import com.awakekt.awake.render.texture.needsDecode
import com.awakekt.awake.render.texture.releaseImageData
import com.awakekt.awake.scene.runtime.SceneMeshLoad
import kotlinx.coroutines.CoroutineScope

/**
 * Starts an off-frame decode for any image belonging to a glTF material whose pixels still need
 * decoding, allocating nothing when every image is already decoded or absent.
 */
internal fun decodePendingMaterialImages(
    skinnedTexture: GpuImageSource?,
    loadedTexture: GpuImageSource?,
    skinnedPbr: PbrImageSet?,
    loadedPbr: PbrImageSet?,
    scope: CoroutineScope,
): SceneMeshLoad? {
    val needsDecode = skinnedTexture?.needsDecode == true ||
        loadedTexture?.needsDecode == true ||
        pbrNeedsDecode(skinnedPbr) ||
        pbrNeedsDecode(loadedPbr)
    if (!needsDecode) return null
    val pending = ArrayList<GpuImageSource>(MAX_MATERIAL_DECODE_IMAGES)
    if (skinnedTexture?.needsDecode == true) pending.add(skinnedTexture)
    if (loadedTexture?.needsDecode == true) pending.add(loadedTexture)
    appendPendingPbr(skinnedPbr, pending)
    appendPendingPbr(loadedPbr, pending)
    return GltfImageDecodeLoad(pending, scope)
}

/**
 * Drops CPU image bytes for every image belonging to a releasable glTF material without allocating
 * temporary collections, returning true when at least one image released data.
 */
internal fun releaseMaterialImages(
    skinnedTexture: GpuImageSource?,
    loadedTexture: GpuImageSource?,
    skinnedPbr: PbrImageSet?,
    loadedPbr: PbrImageSet?,
): Boolean {
    // Every image, not only the first: short-circuit `||` would stop at the first one released.
    var released = false
    if (skinnedTexture?.releaseImageData() == true) released = true
    if (loadedTexture?.releaseImageData() == true) released = true
    if (releasePbr(skinnedPbr)) released = true
    if (releasePbr(loadedPbr)) released = true
    return released
}

private fun pbrNeedsDecode(pbr: PbrImageSet?): Boolean = pbr != null && (
    pbr.metallicRoughness?.needsDecode == true ||
        pbr.normal?.needsDecode == true ||
        pbr.occlusion?.needsDecode == true ||
        pbr.emissive?.needsDecode == true
    )

private fun appendPendingPbr(pbr: PbrImageSet?, out: MutableList<GpuImageSource>) {
    if (pbr == null) return
    pbr.metallicRoughness?.takeIf { it.needsDecode }?.let(out::add)
    pbr.normal?.takeIf { it.needsDecode }?.let(out::add)
    pbr.occlusion?.takeIf { it.needsDecode }?.let(out::add)
    pbr.emissive?.takeIf { it.needsDecode }?.let(out::add)
}

private fun releasePbr(pbr: PbrImageSet?): Boolean {
    if (pbr == null) return false
    var released = false
    if (pbr.metallicRoughness?.releaseImageData() == true) released = true
    if (pbr.normal?.releaseImageData() == true) released = true
    if (pbr.occlusion?.releaseImageData() == true) released = true
    if (pbr.emissive?.releaseImageData() == true) released = true
    return released
}

private const val MAX_MATERIAL_DECODE_IMAGES = 5
