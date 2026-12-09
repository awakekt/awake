/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.rendering.terrain

import com.awakekt.awake.scene.binding.SceneComponentRegistry
import com.awakekt.awake.scene.document.DefaultSceneJson
import com.awakekt.awake.scene.document.SceneDocument
import com.awakekt.awake.scene.document.SceneLoader
import com.awakekt.awake.testing.allocation.assertAllocatesAtMost
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * End-to-end parity and allocation gate for #2011: decoding a `.scene.json` containing a 128 x 128
 * terrain heightmap through [SceneLoader.decode] extracts the float array without per-element
 * `String` allocations and produces bit-identical heights to standard `kotlinx.serialization`.
 */
class TerrainSceneLoadAllocationTest {

    init {
        SceneComponentRegistry.registerGlobal(TerrainBinding)
    }

    @Test
    fun sceneLoaderDecodeMatchesStandardJsonBitForBitAndAvoidsPerFloatStrings() {
        val json = DefaultSceneJson
        val sceneJson = buildTerrainSceneJson(SIDE)

        val baseline = json.decodeFromString<SceneDocument>(sceneJson)
        val fast = SceneLoader.decode(sceneJson, json)

        val baselineTerrain = assertIs<SceneTerrain>(baseline.nodes.single().components.single())
        val fastTerrain = assertIs<SceneTerrain>(fast.nodes.single().components.single())
        assertEquals(baselineTerrain.width, fastTerrain.width)
        assertEquals(baselineTerrain.depth, fastTerrain.depth)
        val fastList = assertIs<TerrainSampleList>(fastTerrain.samples)
        val baselineList = assertIs<TerrainSampleList>(baselineTerrain.samples)
        assertContentEquals(baselineList.toFloats(), fastList.toFloats())

        var decoded: SceneDocument? = null
        val reading = readAllocation(unitsPerWindow = 1) {
            decoded = SceneLoader.decode(sceneJson, json)
        }

        val decodedTerrain = assertIs<SceneTerrain>(decoded!!.nodes.single().components.single())
        assertEquals(SIDE * SIDE, decodedTerrain.samples.size)
        println("PERF SceneLoader.decode (${SIDE}x$SIDE terrain): $reading")
        // Output FloatArray is 65,536 B; prior kotlinx.serialization path allocated >1.3 MiB of per-float Strings
        // and doubling FloatArray copies for 16,384 heights.
        assertAllocatesAtMost(reading, MAX_SCENE_DECODE_BYTES, "SceneLoader.decode(${SIDE}x$SIDE terrain)")
    }

    private fun buildTerrainSceneJson(side: Int): String {
        val count = side * side
        return buildString(count * 8 + 256) {
            append("""{"version":1,"nodes":[{"name":"terrain","components":[{"component":"terrain","width":""")
            append(side)
            append(""","depth":""")
            append(side)
            append(""","samples":[""")
            for (i in 0 until count) {
                if (i > 0) append(',')
                val height = ((i % 257) - 128) * 0.125f
                append(height)
            }
            append("]}]}]}")
        }
    }

    private companion object {
        const val SIDE = 128
        const val MAX_SCENE_DECODE_BYTES = 256 * 1024L
    }
}
