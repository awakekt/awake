/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.rendering.terrain

import com.awakekt.awake.core.io.EXTRACTED_FLOAT_ARRAY_SENTINEL
import com.awakekt.awake.core.io.currentExtractedJsonFloatArrays
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.CompositeEncoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * A terrain's heights as a read-only `List<Float>` over one `FloatArray`.
 *
 * [SceneTerrain.samples] is a `List<Float>` in released API, and a list of boxed floats held every
 * height as its own object: a region's 707,000 heights were 10.5 MiB of `Float`s and 2.7 MiB of the
 * array that held them, live for as long as the scene document. This holds the same values in 4 bytes
 * each. It reads like any list, compares equal to a list of the same floats, and boxes only a value
 * that is read out of it one at a time.
 */
internal class TerrainSampleList(private val values: FloatArray) :
    AbstractList<Float>(),
    RandomAccess {
    override val size: Int get() = values.size

    override fun get(index: Int): Float = values[index]

    /** The heights, copied, without boxing them. */
    fun toFloats(): FloatArray = values.copyOf()

    /**
     * Direct read-only view of the backing array for callers (such as [com.awakekt.awake.asset.terrain.Heightmap])
     * that immediately make their own defensive copy without mutating the input.
     */
    fun rawFloatsForReadOnlyCopy(): FloatArray = values

    /** Writes every sample directly to [encoder] without copying or boxing. */
    fun encodeTo(encoder: CompositeEncoder, descriptor: SerialDescriptor) {
        for (index in values.indices) encoder.encodeFloatElement(descriptor, index, values[index])
    }

    /** Whether every height is finite, read without boxing. */
    fun allFinite(): Boolean = values.all(Float::isFinite)
}

/** [samples] as a `FloatArray`, without boxing when it is a [TerrainSampleList]. */
internal fun terrainFloats(samples: List<Float>): FloatArray = (samples as? TerrainSampleList)?.toFloats() ?: samples.toFloatArray()

/** [samples] wrapped as a [SceneTerrain.samples] list, owning the array. */
internal fun terrainSamples(samples: FloatArray): List<Float> = TerrainSampleList(samples)

/**
 * [SceneTerrain.samples] read straight into a `FloatArray` and written from one.
 *
 * The descriptor is the one a `List<Float>` has, so a scene's JSON and its exported schema are the
 * same as before; only the decoded value differs, a [TerrainSampleList] instead of boxed floats.
 * When decoding through `SceneLoader`, pre-extracted arrays from `withExtractedJsonFloatArrays`
 * bypass per-float JSON string allocations completely (#2011).
 */
// decodeSequentially: the fast path a binary format takes; JSON reads element by element.
@OptIn(ExperimentalSerializationApi::class)
internal object TerrainSamplesSerializer : KSerializer<List<Float>> {
    override val descriptor: SerialDescriptor = ListSerializer(Float.serializer()).descriptor

    override fun serialize(encoder: Encoder, value: List<Float>) {
        val composite = encoder.beginCollection(descriptor, value.size)
        if (value is TerrainSampleList) {
            value.encodeTo(composite, descriptor)
        } else {
            for (index in value.indices) composite.encodeFloatElement(descriptor, index, value[index])
        }
        composite.endStructure(descriptor)
    }

    override fun deserialize(decoder: Decoder): List<Float> {
        val composite = decoder.beginStructure(descriptor)
        val extracted = currentExtractedJsonFloatArrays()
        val result = if (extracted != null && !composite.decodeSequentially()) {
            decodeFromExtractedOrSlabs(composite, extracted)
        } else {
            decodeDirect(composite)
        }
        composite.endStructure(descriptor)
        return TerrainSampleList(result)
    }

    private fun decodeFromExtractedOrSlabs(composite: CompositeDecoder, extracted: List<FloatArray>): FloatArray {
        val firstIndex = composite.decodeElementIndex(descriptor)
        if (firstIndex == CompositeDecoder.DECODE_DONE) return FloatArray(0)
        val firstValue = composite.decodeFloatElement(descriptor, firstIndex)
        val secondIndex = composite.decodeElementIndex(descriptor)
        return if (secondIndex == CompositeDecoder.DECODE_DONE) {
            floatArrayOf(firstValue)
        } else {
            val secondValue = composite.decodeFloatElement(descriptor, secondIndex)
            val thirdIndex = composite.decodeElementIndex(descriptor)
            val slot = resolveExtractedSlot(firstValue, secondValue, thirdIndex, extracted.size)
            if (slot >= 0) {
                extracted[slot]
            } else {
                decodeRemainingIntoSlabs(composite, firstValue, secondValue, thirdIndex)
            }
        }
    }

    private fun resolveExtractedSlot(firstValue: Float, secondValue: Float, thirdIndex: Int, slotCount: Int): Int {
        val done = thirdIndex == CompositeDecoder.DECODE_DONE
        val markerMatches = firstValue == EXTRACTED_FLOAT_ARRAY_SENTINEL
        val slot = secondValue.toInt()
        val validSlot = secondValue == slot.toFloat() && slot in 0 until slotCount
        return if (done && markerMatches && validSlot) slot else -1
    }

    private fun decodeRemainingIntoSlabs(
        composite: CompositeDecoder,
        firstValue: Float,
        secondValue: Float,
        nextIndex: Int,
    ): FloatArray {
        val slabs = TerrainFloatSlabs()
        slabs.add(firstValue)
        slabs.add(secondValue)
        var index = nextIndex
        while (index != CompositeDecoder.DECODE_DONE) {
            slabs.add(composite.decodeFloatElement(descriptor, index))
            index = composite.decodeElementIndex(descriptor)
        }
        return slabs.toFloatArray()
    }

    private fun decodeDirect(composite: CompositeDecoder): FloatArray {
        val known = composite.decodeCollectionSize(descriptor)
        return when {
            composite.decodeSequentially() && known >= 0 ->
                FloatArray(known) { index -> composite.decodeFloatElement(descriptor, index) }
            known >= 0 -> decodeKnownSize(composite, known)
            else -> {
                val slabs = TerrainFloatSlabs()
                while (true) {
                    val index = composite.decodeElementIndex(descriptor)
                    if (index == CompositeDecoder.DECODE_DONE) break
                    slabs.add(composite.decodeFloatElement(descriptor, index))
                }
                slabs.toFloatArray()
            }
        }
    }

    private fun decodeKnownSize(composite: CompositeDecoder, known: Int): FloatArray {
        val values = FloatArray(known)
        var size = 0
        while (true) {
            val index = composite.decodeElementIndex(descriptor)
            if (index == CompositeDecoder.DECODE_DONE) break
            values[size++] = composite.decodeFloatElement(descriptor, index)
        }
        return if (size == values.size) values else values.copyOf(size)
    }

    private const val SLAB_SIZE = 16_384

    private class TerrainFloatSlabs {
        private var current = FloatArray(SLAB_SIZE)
        private var inCurrent = 0
        private var fullSlabs: ArrayList<FloatArray>? = null

        fun add(value: Float) {
            if (inCurrent == SLAB_SIZE) {
                val list = fullSlabs ?: ArrayList<FloatArray>().also { fullSlabs = it }
                list.add(current)
                current = FloatArray(SLAB_SIZE)
                inCurrent = 0
            }
            current[inCurrent++] = value
        }

        fun toFloatArray(): FloatArray {
            val full = fullSlabs ?: return if (inCurrent == SLAB_SIZE) current else current.copyOf(inCurrent)
            val out = FloatArray(full.size * SLAB_SIZE + inCurrent)
            var offset = 0
            for (i in full.indices) {
                full[i].copyInto(out, offset)
                offset += SLAB_SIZE
            }
            current.copyInto(out, offset, 0, inCurrent)
            return out
        }
    }
}
