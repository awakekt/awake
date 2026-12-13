/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MagicNumber")

package com.awakekt.awake.asset.gltf

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Pure Kotlin Multiplatform little-endian binary chunk writer used internally by [GlbWriter].
 */
internal class GlbBinaryBuffer(initialCapacity: Int = 4096) {
    private var buf = ByteArray(initialCapacity.coerceAtLeast(64))
    var size: Int = 0
        private set

    fun writeByte(v: Int) {
        ensure(1)
        buf[size++] = v.toByte()
    }

    fun writeBytes(data: ByteArray) {
        ensure(data.size)
        data.copyInto(buf, size)
        size += data.size
    }

    fun writeU16Le(v: Int) {
        ensure(2)
        buf[size++] = (v and 0xFF).toByte()
        buf[size++] = ((v ushr 8) and 0xFF).toByte()
    }

    fun writeI32Le(v: Int) {
        ensure(4)
        buf[size++] = (v and 0xFF).toByte()
        buf[size++] = ((v ushr 8) and 0xFF).toByte()
        buf[size++] = ((v ushr 16) and 0xFF).toByte()
        buf[size++] = ((v ushr 24) and 0xFF).toByte()
    }

    fun writeFloatLe(v: Float) = writeI32Le(v.toRawBits())

    fun align4(padByte: Byte = 0) {
        val rem = size and 3
        if (rem != 0) {
            repeat(4 - rem) { writeByte(padByte.toInt()) }
        }
    }

    fun toByteArray(): ByteArray = buf.copyOf(size)

    private fun ensure(extra: Int) {
        val needed = size + extra
        if (needed <= buf.size) return
        var cap = buf.size
        while (cap < needed) cap *= 2
        buf = buf.copyOf(cap)
    }
}

/**
 * BufferView, Accessor, and embedded image accumulator for [GlbWriter].
 */
internal class GlbChunkCollector {
    val bin = GlbBinaryBuffer()
    val bufferViews = ArrayList<String>()
    val accessors = ArrayList<String>()
    val images = ArrayList<String>()
    val textures = ArrayList<String>()
    private val imageIndexByKey = HashMap<Long, Int>()

    fun addFloatVec(data: FloatArray, stride: Int, target: Int?, includeBounds: Boolean = false): Int {
        bin.align4()
        val offset = bin.size
        for (v in data) bin.writeFloatLe(v)
        val viewIdx = addView(offset, data.size * 4, target)
        val count = data.size / stride
        val type = when (stride) {
            1 -> "SCALAR"
            2 -> "VEC2"
            3 -> "VEC3"
            4 -> "VEC4"
            else -> "MAT4"
        }
        val bounds = if (includeBounds && count > 0) computeMinMaxJson(data, stride) else ""
        accessors += """{"bufferView":$viewIdx,"componentType":5126,"count":$count,"type":"$type"$bounds}"""
        return accessors.lastIndex
    }

    fun addU16Vec4(data: IntArray): Int {
        bin.align4()
        val offset = bin.size
        for (v in data) bin.writeU16Le(v.coerceIn(0, 65535))
        val viewIdx = addView(offset, data.size * 2, TARGET_ARRAY_BUFFER)
        accessors += """{"bufferView":$viewIdx,"componentType":5123,"count":${data.size / 4},"type":"VEC4"}"""
        return accessors.lastIndex
    }

    fun addIndices(indices: IntArray): Int {
        bin.align4()
        val offset = bin.size
        for (i in indices) bin.writeI32Le(i)
        val viewIdx = addView(offset, indices.size * 4, TARGET_ELEMENT_ARRAY)
        accessors += """{"bufferView":$viewIdx,"componentType":5125,"count":${indices.size},"type":"SCALAR"}"""
        return accessors.lastIndex
    }

    fun addTexture(encodedBytes: ByteArray?): Int? {
        if (encodedBytes == null || encodedBytes.isEmpty()) return null
        val key = contentKey(encodedBytes)
        return imageIndexByKey.getOrPut(key) {
            bin.align4()
            val offset = bin.size
            bin.writeBytes(encodedBytes)
            val viewIdx = addView(offset, encodedBytes.size, null)
            val mime = detectMimeType(encodedBytes)
            images += """{"bufferView":$viewIdx,"mimeType":"$mime"}"""
            val imgIdx = images.lastIndex
            textures += """{"sampler":0,"source":$imgIdx}"""
            textures.lastIndex
        }
    }

    private fun addView(byteOffset: Int, byteLength: Int, target: Int?): Int {
        val targetJson = if (target != null) ""","target":$target""" else ""
        bufferViews += """{"buffer":0,"byteOffset":$byteOffset,"byteLength":$byteLength$targetJson}"""
        return bufferViews.lastIndex
    }

    private fun computeMinMaxJson(data: FloatArray, stride: Int): String {
        val mins = FloatArray(stride) { Float.POSITIVE_INFINITY }
        val maxs = FloatArray(stride) { Float.NEGATIVE_INFINITY }
        var i = 0
        while (i + stride <= data.size) {
            for (k in 0 until stride) {
                val v = data[i + k]
                if (v < mins[k]) mins[k] = v
                if (v > maxs[k]) maxs[k] = v
            }
            i += stride
        }
        val minStr = mins.joinToString(",", "[", "]") { formatDecimal(it) }
        val maxStr = maxs.joinToString(",", "[", "]") { formatDecimal(it) }
        return ""","min":$minStr,"max":$maxStr"""
    }

    companion object {
        const val TARGET_ARRAY_BUFFER = 34962
        const val TARGET_ELEMENT_ARRAY = 34963
        private val JPEG_MAGIC = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())

        fun detectMimeType(bytes: ByteArray): String =
            if (bytes.size >= JPEG_MAGIC.size && JPEG_MAGIC.indices.all { bytes[it] == JPEG_MAGIC[it] }) {
                "image/jpeg"
            } else {
                "image/png"
            }

        fun contentKey(bytes: ByteArray): Long {
            var h = -3750763034362895579L
            val step = (bytes.size / 1024).coerceAtLeast(1)
            var i = 0
            while (i < bytes.size) {
                h = (h xor (bytes[i].toLong() and 0xFFL)) * 1099511628211L
                i += step
            }
            return h xor (bytes.size.toLong() shl 32)
        }

        fun formatDecimal(v: Float): String {
            if (!v.isFinite()) return "0.0"
            val scaled = (v.toDouble() * 100_000.0).roundToLong()
            val sign = if (scaled < 0L) "-" else ""
            val mag = abs(scaled)
            val whole = mag / 100_000L
            val frac = (mag % 100_000L).toString().padStart(5, '0')
            return "$sign$whole.$frac"
        }

        fun escapeJson(text: String): String =
            text.replace("\\", "\\\\").replace("\"", "\\\"")
    }
}
