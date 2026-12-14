/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.image

private const val RGBA_CHANNELS = 4
private const val PNG_SIG_LEN = 8
private const val IHDR_DATA_LEN = 13
private const val CHUNK_OVERHEAD = 12
private const val BIT_DEPTH_8 = 8
private const val COLOR_TYPE_RGBA = 6
private const val ZLIB_CM_CINFO = 0x78
private const val ZLIB_FLG = 0x01
private const val MAX_STORED_BLOCK = 65535
private const val STORED_BLOCK_HEADER = 5
private const val ZLIB_HEADER_LEN = 2
private const val ZLIB_ADLER_LEN = 4
private const val ADLER_MOD = 65521
private const val CRC_POLY = 0xEDB88320L
private const val CRC_BITS = 8
private const val CRC_TABLE_SIZE = 256
private const val SHIFT_24 = 24
private const val SHIFT_16 = 16
private const val SHIFT_8 = 8
private const val BYTE_MASK = 0xFF

/**
 * Pure multiplatform RFC 2083 lossless RGBA8 PNG encoder (zero native dependencies; runs
 * identically on JVM, Android, iOS, and Browser WasmJs). Suitable for saving painted textures
 * from [RgbaCanvas] or [LayeredImageCompositor] and embedding textures in exported `.glb` files.
 */
object PngEncoder {

    private val pngSignature: ByteArray = byteArrayOf(
        0x89.toByte(),
        0x50,
        0x4E,
        0x47,
        0x0D,
        0x0A,
        0x1A,
        0x0A,
    )

    private val crcTable: IntArray = buildCrcTable()

    /** Encodes [image] (bottom-row-first RGBA8) into valid top-down PNG file bytes. */
    fun encode(image: DecodedImage): ByteArray = encodeRgba8(
        width = image.width,
        height = image.height,
        rgba8 = image.toRgba8Bytes(),
        flipVertical = true,
    )

    /**
     * Encodes tightly packed straight-alpha RGBA8 [rgba8] pixels into valid PNG bytes.
     *
     * Set [flipVertical] to `true` (default) when [rgba8] is bottom-row-first (matching
     * [DecodedImage.toRgba8Bytes], [LayeredImageCompositor], and [RgbaCanvas]) so the resulting
     * PNG is top-row-first per the PNG specification.
     */
    fun encodeRgba8(
        width: Int,
        height: Int,
        rgba8: ByteArray,
        flipVertical: Boolean = true,
    ): ByteArray {
        require(width > 0 && height > 0) { "PNG dimensions must be positive: ${width}x$height" }
        require(rgba8.size == width * height * RGBA_CHANNELS) {
            "PNG rgba8 size ${rgba8.size} does not match ${width}x$height"
        }
        val scanlines = buildScanlines(width, height, rgba8, flipVertical)
        val ihdr = buildIhdr(width, height)
        val idat = wrapZlibStored(scanlines)
        val totalLen = PNG_SIG_LEN + (ihdr.size + CHUNK_OVERHEAD) + (idat.size + CHUNK_OVERHEAD) + CHUNK_OVERHEAD
        val out = ByteArray(totalLen)
        pngSignature.copyInto(out, 0)
        var pos = PNG_SIG_LEN
        pos = writeChunk(out, pos, "IHDR", ihdr)
        pos = writeChunk(out, pos, "IDAT", idat)
        writeChunk(out, pos, "IEND", ByteArray(0))
        return out
    }

    private fun buildScanlines(width: Int, height: Int, rgba8: ByteArray, flipVertical: Boolean): ByteArray {
        val rowPixels = width * RGBA_CHANNELS
        val rowBytes = 1 + rowPixels
        val raw = ByteArray(rowBytes * height)
        for (dstY in 0 until height) {
            val srcY = if (flipVertical) height - 1 - dstY else dstY
            val dstOff = dstY * rowBytes
            raw[dstOff] = 0 // Filter type 0: None.
            rgba8.copyInto(raw, destinationOffset = dstOff + 1, startIndex = srcY * rowPixels, endIndex = (srcY + 1) * rowPixels)
        }
        return raw
    }

    private fun buildIhdr(width: Int, height: Int): ByteArray {
        val ihdr = ByteArray(IHDR_DATA_LEN)
        writeIntBE(ihdr, 0, width)
        writeIntBE(ihdr, RGBA_CHANNELS, height)
        ihdr[SHIFT_8] = BIT_DEPTH_8.toByte()
        ihdr[SHIFT_8 + 1] = COLOR_TYPE_RGBA.toByte()
        return ihdr
    }

    private fun wrapZlibStored(raw: ByteArray): ByteArray {
        val blockCount = ((raw.size + MAX_STORED_BLOCK - 1) / MAX_STORED_BLOCK).coerceAtLeast(1)
        val out = ByteArray(ZLIB_HEADER_LEN + blockCount * STORED_BLOCK_HEADER + raw.size + ZLIB_ADLER_LEN)
        out[0] = ZLIB_CM_CINFO.toByte()
        out[1] = ZLIB_FLG.toByte()
        var srcPos = 0
        var dstPos = ZLIB_HEADER_LEN
        for (b in 0 until blockCount) {
            val len = (raw.size - srcPos).coerceAtMost(MAX_STORED_BLOCK)
            val isLast = b == blockCount - 1
            out[dstPos++] = if (isLast) 1 else 0
            out[dstPos++] = (len and BYTE_MASK).toByte()
            out[dstPos++] = ((len ushr SHIFT_8) and BYTE_MASK).toByte()
            val nlen = len xor 0xFFFF
            out[dstPos++] = (nlen and BYTE_MASK).toByte()
            out[dstPos++] = ((nlen ushr SHIFT_8) and BYTE_MASK).toByte()
            raw.copyInto(out, dstPos, srcPos, srcPos + len)
            srcPos += len
            dstPos += len
        }
        writeIntBE(out, dstPos, computeAdler32(raw))
        return out
    }

    private fun writeChunk(out: ByteArray, offset: Int, type: String, data: ByteArray): Int {
        writeIntBE(out, offset, data.size)
        val typeStart = offset + RGBA_CHANNELS
        for (i in 0 until RGBA_CHANNELS) out[typeStart + i] = type[i].code.toByte()
        data.copyInto(out, typeStart + RGBA_CHANNELS)
        val crc = computeCrc32(out, typeStart, RGBA_CHANNELS + data.size)
        writeIntBE(out, typeStart + RGBA_CHANNELS + data.size, crc)
        return offset + CHUNK_OVERHEAD + data.size
    }

    private fun computeCrc32(bytes: ByteArray, offset: Int, length: Int): Int {
        var crc = -1
        for (i in offset until offset + length) {
            val idx = (crc xor (bytes[i].toInt() and BYTE_MASK)) and BYTE_MASK
            crc = (crc ushr CRC_BITS) xor crcTable[idx]
        }
        return crc.inv()
    }

    private fun computeAdler32(data: ByteArray): Int {
        var s1 = 1
        var s2 = 0
        for (b in data) {
            s1 = (s1 + (b.toInt() and BYTE_MASK)) % ADLER_MOD
            s2 = (s2 + s1) % ADLER_MOD
        }
        return (s2 shl SHIFT_16) or s1
    }

    private fun writeIntBE(out: ByteArray, offset: Int, value: Int) {
        out[offset] = ((value ushr SHIFT_24) and BYTE_MASK).toByte()
        out[offset + 1] = ((value ushr SHIFT_16) and BYTE_MASK).toByte()
        out[offset + 2] = ((value ushr SHIFT_8) and BYTE_MASK).toByte()
        out[offset + 3] = (value and BYTE_MASK).toByte()
    }

    private fun buildCrcTable(): IntArray = IntArray(CRC_TABLE_SIZE) { n ->
        var c = n.toLong()
        repeat(CRC_BITS) {
            c = if ((c and 1L) != 0L) (c ushr 1) xor CRC_POLY else c ushr 1
        }
        c.toInt()
    }
}
