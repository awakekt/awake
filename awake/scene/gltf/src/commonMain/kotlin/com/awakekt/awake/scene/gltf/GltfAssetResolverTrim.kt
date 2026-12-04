/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.gltf

import com.awakekt.awake.render.texture.GpuImageSource
import com.awakekt.awake.render.texture.PbrImageSet

internal fun GltfAssetResolver.collectStaticModelPaths(
    staticMeshKeys: Set<String>,
    materialSlotPaths: Set<String>,
    materialKeys: Set<String>,
    untexturedMaterialKeys: Set<String>,
): LinkedHashSet<String> = LinkedHashSet<String>().apply {
    for (key in staticMeshKeys) add(modelPath(key))
    for (path in materialSlotPaths) add(path)
    for (key in materialKeys) add(materialModelPath(key))
    for (key in untexturedMaterialKeys) add(materialModelPath(key))
}

internal fun removeAndReleaseModelMaterials(
    loadedMaterials: MutableMap<String, LoadedGltfMaterial>,
    skinnedPartTextures: MutableMap<String, GpuImageSource>,
    skinnedPartPbr: MutableMap<String, PbrImageSet>,
    path: String,
) {
    val materialIterator = loadedMaterials.entries.iterator()
    while (materialIterator.hasNext()) {
        val (key, loaded) = materialIterator.next()
        if (key == path || key.startsWith("$path#")) {
            releaseMaterialImages(null, loaded.texture, null, loaded.pbrImages)
            materialIterator.remove()
        }
    }
    val skinnedTexIterator = skinnedPartTextures.entries.iterator()
    while (skinnedTexIterator.hasNext()) {
        val (key, tex) = skinnedTexIterator.next()
        if (key.startsWith("$path#")) {
            releaseMaterialImages(tex, null, skinnedPartPbr.remove(key), null)
            skinnedTexIterator.remove()
        }
    }
    val skinnedPbrIterator = skinnedPartPbr.entries.iterator()
    while (skinnedPbrIterator.hasNext()) {
        val (key, pbr) = skinnedPbrIterator.next()
        if (key.startsWith("$path#")) {
            releaseMaterialImages(null, null, pbr, null)
            skinnedPbrIterator.remove()
        }
    }
}
