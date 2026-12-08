/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.awakekt.awake.core.io

import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int32Array
import org.khronos.webgl.Int8Array
import org.khronos.webgl.get
import org.khronos.webgl.set

/**
 * Copies the bytes of this JS [ArrayBuffer] into a Kotlin [ByteArray] using 32-bit little-endian
 * [Int32Array] word reads with an [Int8Array] tail loop for lengths not divisible by 4.
 *
 * Indexing a typed array crosses the JS/Wasm boundary once per element, so transferring 4 bytes per
 * call cuts boundary crossings by 4x on multi-megabyte bundles and decoded audio buffers while
 * preserving exact signed byte values (`-128..127`).
 *
 * @return A new [ByteArray] holding the exact byte contents of this [ArrayBuffer].
 */
fun ArrayBuffer.copyToByteArray(): ByteArray {
    val length = byteLength
    if (length == 0) return ByteArray(0)
    val wordCount = length / WORD_BYTES
    val bytes = ByteArray(length)
    if (wordCount > 0) {
        val words = Int32Array(this, 0, wordCount)
        for (i in 0 until wordCount) {
            val word = words[i]
            val offset = i * WORD_BYTES
            bytes[offset] = word.toByte()
            bytes[offset + 1] = (word ushr BYTE_1_SHIFT).toByte()
            bytes[offset + 2] = (word ushr BYTE_2_SHIFT).toByte()
            bytes[offset + 3] = (word ushr BYTE_3_SHIFT).toByte()
        }
    }
    val tailStart = wordCount * WORD_BYTES
    if (tailStart < length) {
        val tail = Int8Array(this, tailStart, length - tailStart)
        for (i in 0 until tail.length) {
            bytes[tailStart + i] = tail[i]
        }
    }
    return bytes
}

/**
 * Copies this Kotlin [ByteArray] into a new JS [ArrayBuffer] using 32-bit little-endian
 * [Int32Array] word writes with an [Int8Array] tail loop for lengths not divisible by 4.
 *
 * Pairs with [copyToByteArray] to avoid slow byte-by-byte JS/Wasm boundary crossings on
 * multi-megabyte buffers while preserving exact signed byte values (`-128..127`).
 *
 * @return A new [ArrayBuffer] holding the exact byte contents of this [ByteArray].
 */
fun ByteArray.toArrayBuffer(): ArrayBuffer {
    if (isEmpty()) return ArrayBuffer(0)
    val buffer = ArrayBuffer(size)
    val wordCount = size / WORD_BYTES
    if (wordCount > 0) {
        val words = Int32Array(buffer, 0, wordCount)
        for (i in 0 until wordCount) {
            val offset = i * WORD_BYTES
            words[i] = (this[offset].toInt() and BYTE_MASK) or
                ((this[offset + 1].toInt() and BYTE_MASK) shl BYTE_1_SHIFT) or
                ((this[offset + 2].toInt() and BYTE_MASK) shl BYTE_2_SHIFT) or
                ((this[offset + 3].toInt() and BYTE_MASK) shl BYTE_3_SHIFT)
        }
    }
    val tailStart = wordCount * WORD_BYTES
    if (tailStart < size) {
        val tail = Int8Array(buffer, tailStart, size - tailStart)
        for (i in 0 until size - tailStart) {
            tail[i] = this[tailStart + i]
        }
    }
    return buffer
}

private const val WORD_BYTES = 4
private const val BYTE_MASK = 0xFF
private const val BYTE_1_SHIFT = 8
private const val BYTE_2_SHIFT = 16
private const val BYTE_3_SHIFT = 24
