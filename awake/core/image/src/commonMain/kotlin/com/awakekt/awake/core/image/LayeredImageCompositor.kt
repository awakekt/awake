/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.image

import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

private const val RGBA_CHANNELS = 4

/** Pixel blend modes supported by [LayeredImageCompositor]. */
enum class BlendMode {
    /** Standard Porter-Duff source-over alpha compositing. */
    Normal,

    /** Multiplies source and destination RGB channels (darkens; ideal for shading, blush, dirt). */
    Multiply,

    /** Inverse multiply (brightens; ideal for eye highlights and specular makeup). */
    Screen,

    /** Combines Multiply on darks and Screen on lights for rich contrast. */
    Overlay,

    /** Gentle contrast-preserving blend useful for freckles, pores, and painted gradients. */
    SoftLight,

    /** Linear additive light accumulation clamped to `[0, 1]`. */
    Additive,
}

/** One layer inside a procedural texture compositing stack. */
sealed interface ImageLayer {
    /** Layer opacity multiplier in `[0, 1]`. */
    val opacity: Float

    /** Blend mode used against the accumulated canvas below this layer. */
    val blendMode: BlendMode

    /** Uniform color fill covering the whole canvas. */
    data class SolidFill(
        /** Red channel in `[0, 1]`. */
        val r: Float,
        /** Green channel in `[0, 1]`. */
        val g: Float,
        /** Blue channel in `[0, 1]`. */
        val b: Float,
        /** Alpha coverage in `[0, 1]`. */
        val a: Float = 1f,
        override val opacity: Float = 1f,
        override val blendMode: BlendMode = BlendMode.Normal,
    ) : ImageLayer

    /**
     * Full-frame RGBA8 raster layer (bottom-row-first, matching [DecodedImage.toRgba8Bytes]),
     * optionally tinted by `(tintR, tintG, tintB)` and bilinearly resampled if dimensions differ.
     */
    class BitmapLayer(
        /** Source image width in pixels. */
        val width: Int,
        /** Source image height in pixels. */
        val height: Int,
        /** Tightly packed bottom-row-first straight-alpha RGBA8 bytes. */
        val rgba8: ByteArray,
        override val opacity: Float = 1f,
        override val blendMode: BlendMode = BlendMode.Normal,
        /** Red tint multiplier. */
        val tintR: Float = 1f,
        /** Green tint multiplier. */
        val tintG: Float = 1f,
        /** Blue tint multiplier. */
        val tintB: Float = 1f,
    ) : ImageLayer {
        init {
            require(width > 0 && height > 0) { "BitmapLayer dimensions must be positive: ${width}x$height" }
            require(rgba8.size == width * height * RGBA_CHANNELS) {
                "BitmapLayer rgba8 size ${rgba8.size} does not match ${width}x$height"
            }
        }

        /** Factory helpers for constructing [BitmapLayer] instances. */
        companion object {
            /** Wraps [image] as a [BitmapLayer] using its tightly packed RGBA8 buffer. */
            fun fromDecoded(
                image: DecodedImage,
                opacity: Float = 1f,
                blendMode: BlendMode = BlendMode.Normal,
                tintR: Float = 1f,
                tintG: Float = 1f,
                tintB: Float = 1f,
            ): BitmapLayer = BitmapLayer(
                width = image.width,
                height = image.height,
                rgba8 = image.toRgba8Bytes(),
                opacity = opacity,
                blendMode = blendMode,
                tintR = tintR,
                tintG = tintG,
                tintB = tintB,
            )
        }
    }

    /**
     * Recolors a grayscale or white-on-alpha mask with `(tintR, tintG, tintB)`. Useful for iris
     * coloration, blush, eyebrows, cloth dye masks, and armor trim zones.
     */
    class MaskTintLayer(
        /** Mask width in pixels. */
        val width: Int,
        /** Mask height in pixels. */
        val height: Int,
        /** Tightly packed bottom-row-first RGBA8 mask bytes. */
        val rgba8: ByteArray,
        /** Red tint color in `[0, 1]`. */
        val tintR: Float,
        /** Green tint color in `[0, 1]`. */
        val tintG: Float,
        /** Blue tint color in `[0, 1]`. */
        val tintB: Float,
        override val opacity: Float = 1f,
        override val blendMode: BlendMode = BlendMode.Normal,
    ) : ImageLayer {
        init {
            require(width > 0 && height > 0) { "MaskTintLayer dimensions must be positive: ${width}x$height" }
            require(rgba8.size == width * height * RGBA_CHANNELS) {
                "MaskTintLayer rgba8 size ${rgba8.size} does not match ${width}x$height"
            }
        }
    }

    /**
     * Rotated and scaled UV-space decal (for example scars, tattoos, freckles, or emblems).
     * Coordinates use normalized UV `[0, 1]` with `v = 0` at the bottom row.
     */
    class UvDecalLayer(
        /** Decal source width in pixels. */
        val width: Int,
        /** Decal source height in pixels. */
        val height: Int,
        /** Tightly packed bottom-row-first straight-alpha RGBA8 decal bytes. */
        val rgba8: ByteArray,
        /** Normalized UV center, scale, rotation, and tint for this decal. */
        val placement: DecalPlacement,
        override val opacity: Float = 1f,
        override val blendMode: BlendMode = BlendMode.Normal,
    ) : ImageLayer {
        init {
            require(width > 0 && height > 0) { "UvDecalLayer dimensions must be positive: ${width}x$height" }
            require(rgba8.size == width * height * RGBA_CHANNELS) {
                "UvDecalLayer rgba8 size ${rgba8.size} does not match ${width}x$height"
            }
        }
    }
}

/** Normalized UV placement and color tint for a [ImageLayer.UvDecalLayer]. */
data class DecalPlacement(
    /** Decal center horizontal UV coordinate in `[0, 1]`. */
    val centerU: Float,
    /** Decal center vertical UV coordinate in `[0, 1]`. */
    val centerV: Float,
    /** Decal width in normalized UV units. */
    val scaleU: Float = 0.2f,
    /** Decal height in normalized UV units. */
    val scaleV: Float = 0.2f,
    /** Counter-clockwise rotation angle in radians around `(centerU, centerV)`. */
    val rotationRad: Float = 0f,
    /** Red tint multiplier. */
    val tintR: Float = 1f,
    /** Green tint multiplier. */
    val tintG: Float = 1f,
    /** Blue tint multiplier. */
    val tintB: Float = 1f,
) {
    init {
        require(scaleU > 0f && scaleV > 0f) { "Decal scale must be positive: ($scaleU, $scaleV)" }
    }
}

/**
 * Pure multiplatform CPU compositor that flattens an ordered [ImageLayer] stack into a tightly
 * packed straight-alpha RGBA8 buffer (bottom-row-first) or [DecodedImage].
 */
object LayeredImageCompositor {

    /** Composites [layers] onto a transparent `[width] x [height]` canvas and returns a [DecodedImage]. */
    fun composite(width: Int, height: Int, layers: List<ImageLayer>): DecodedImage =
        Rgba8DecodedImage(width, height, compositeRgba8(width, height, layers))

    /** Composites [layers] onto a transparent `[width] x [height]` canvas and returns RGBA8 bytes. */
    fun compositeRgba8(width: Int, height: Int, layers: List<ImageLayer>): ByteArray {
        require(width > 0 && height > 0) { "Target dimensions must be positive: ${width}x$height" }
        val pixelCount = width * height
        val dst = FloatArray(pixelCount * RGBA_CHANNELS)
        val sample = FloatArray(RGBA_CHANNELS)
        for (layer in layers) {
            val opacity = layer.opacity.coerceIn(0f, 1f)
            if (opacity <= 0f) continue
            when (layer) {
                is ImageLayer.SolidFill -> applySolidFill(dst, pixelCount, layer, opacity)
                is ImageLayer.BitmapLayer -> applyBitmapLayer(dst, width, height, layer, opacity, sample)
                is ImageLayer.MaskTintLayer -> applyMaskTintLayer(dst, width, height, layer, opacity, sample)
                is ImageLayer.UvDecalLayer -> applyDecalLayer(dst, width, height, layer, opacity, sample)
            }
        }
        return packFloatBufferToRgba8(dst, pixelCount)
    }

    private fun applySolidFill(dst: FloatArray, pixelCount: Int, layer: ImageLayer.SolidFill, opacity: Float) {
        val sr = layer.r.coerceIn(0f, 1f)
        val sg = layer.g.coerceIn(0f, 1f)
        val sb = layer.b.coerceIn(0f, 1f)
        val sa = (layer.a.coerceIn(0f, 1f) * opacity).coerceIn(0f, 1f)
        if (sa <= 0f) return
        for (i in 0 until pixelCount) {
            blendPixel(dst, i * RGBA_CHANNELS, sr, sg, sb, sa, layer.blendMode)
        }
    }

    private fun applyBitmapLayer(
        dst: FloatArray,
        width: Int,
        height: Int,
        layer: ImageLayer.BitmapLayer,
        opacity: Float,
        sample: FloatArray,
    ) {
        val sameSize = layer.width == width && layer.height == height
        for (y in 0 until height) {
            val v = (y + HALF_PIXEL) / height.toFloat()
            for (x in 0 until width) {
                val idx = (y * width + x) * RGBA_CHANNELS
                if (sameSize) {
                    readPixel(layer.rgba8, idx, sample)
                } else {
                    sampleBilinear(layer.rgba8, layer.width, layer.height, (x + HALF_PIXEL) / width.toFloat(), v, sample)
                }
                val sa = sample[ALPHA_OFFSET] * opacity
                if (sa > 0f) {
                    val sr = (sample[0] * layer.tintR).coerceIn(0f, 1f)
                    val sg = (sample[1] * layer.tintG).coerceIn(0f, 1f)
                    val sb = (sample[2] * layer.tintB).coerceIn(0f, 1f)
                    blendPixel(dst, idx, sr, sg, sb, sa, layer.blendMode)
                }
            }
        }
    }

    private fun applyMaskTintLayer(
        dst: FloatArray,
        width: Int,
        height: Int,
        layer: ImageLayer.MaskTintLayer,
        opacity: Float,
        sample: FloatArray,
    ) {
        val sameSize = layer.width == width && layer.height == height
        val tr = layer.tintR.coerceIn(0f, 1f)
        val tg = layer.tintG.coerceIn(0f, 1f)
        val tb = layer.tintB.coerceIn(0f, 1f)
        for (y in 0 until height) {
            val v = (y + HALF_PIXEL) / height.toFloat()
            for (x in 0 until width) {
                val idx = (y * width + x) * RGBA_CHANNELS
                if (sameSize) {
                    readPixel(layer.rgba8, idx, sample)
                } else {
                    sampleBilinear(layer.rgba8, layer.width, layer.height, (x + HALF_PIXEL) / width.toFloat(), v, sample)
                }
                val lum = LUMA_R * sample[0] + LUMA_G * sample[1] + LUMA_B * sample[2]
                val sa = (sample[ALPHA_OFFSET] * lum * opacity).coerceIn(0f, 1f)
                if (sa > 0f) {
                    blendPixel(dst, idx, tr, tg, tb, sa, layer.blendMode)
                }
            }
        }
    }

    private fun applyDecalLayer(
        dst: FloatArray,
        width: Int,
        height: Int,
        layer: ImageLayer.UvDecalLayer,
        opacity: Float,
        sample: FloatArray,
    ) {
        val p = layer.placement
        val cosR = cos(-p.rotationRad)
        val sinR = sin(-p.rotationRad)
        for (y in 0 until height) {
            val v = (y + HALF_PIXEL) / height.toFloat()
            val dv = v - p.centerV
            for (x in 0 until width) {
                val u = (x + HALF_PIXEL) / width.toFloat()
                val du = u - p.centerU
                val localU = (du * cosR - dv * sinR) / p.scaleU + HALF_PIXEL
                val localV = (du * sinR + dv * cosR) / p.scaleV + HALF_PIXEL
                if (localU in 0f..1f && localV in 0f..1f) {
                    sampleBilinear(layer.rgba8, layer.width, layer.height, localU, localV, sample)
                    val sa = sample[ALPHA_OFFSET] * opacity
                    if (sa > 0f) {
                        val sr = (sample[0] * p.tintR).coerceIn(0f, 1f)
                        val sg = (sample[1] * p.tintG).coerceIn(0f, 1f)
                        val sb = (sample[2] * p.tintB).coerceIn(0f, 1f)
                        blendPixel(dst, (y * width + x) * RGBA_CHANNELS, sr, sg, sb, sa, layer.blendMode)
                    }
                }
            }
        }
    }

    private fun blendPixel(
        dst: FloatArray,
        offset: Int,
        sr: Float,
        sg: Float,
        sb: Float,
        sa: Float,
        mode: BlendMode,
    ) {
        val da = dst[offset + ALPHA_OFFSET]
        val dr = dst[offset]
        val dg = dst[offset + 1]
        val db = dst[offset + 2]
        val br = if (da > 0f) blendChannel(dr, sr, mode) else sr
        val bg = if (da > 0f) blendChannel(dg, sg, mode) else sg
        val bb = if (da > 0f) blendChannel(db, sb, mode) else sb
        val invSa = 1f - sa
        val outA = sa + da * invSa
        if (outA <= ALPHA_EPSILON) {
            dst[offset] = 0f
            dst[offset + 1] = 0f
            dst[offset + 2] = 0f
            dst[offset + ALPHA_OFFSET] = 0f
            return
        }
        // Porter-Duff source-over using blended RGB over existing destination coverage.
        val mixR = da * br + (1f - da) * sr
        val mixG = da * bg + (1f - da) * sg
        val mixB = da * bb + (1f - da) * sb
        dst[offset] = ((sa * mixR + da * invSa * dr) / outA).coerceIn(0f, 1f)
        dst[offset + 1] = ((sa * mixG + da * invSa * dg) / outA).coerceIn(0f, 1f)
        dst[offset + 2] = ((sa * mixB + da * invSa * db) / outA).coerceIn(0f, 1f)
        dst[offset + ALPHA_OFFSET] = outA.coerceIn(0f, 1f)
    }

    private fun blendChannel(d: Float, s: Float, mode: BlendMode): Float = when (mode) {
        BlendMode.Normal -> s
        BlendMode.Multiply -> d * s
        BlendMode.Screen -> 1f - (1f - d) * (1f - s)
        BlendMode.Overlay -> if (d < HALF_PIXEL) 2f * d * s else 1f - 2f * (1f - d) * (1f - s)
        BlendMode.SoftLight -> (1f - 2f * s) * d * d + 2f * s * d
        BlendMode.Additive -> (d + s).coerceAtMost(1f)
    }

    private fun readPixel(rgba: ByteArray, offset: Int, out: FloatArray) {
        out[0] = (rgba[offset].toInt() and BYTE_MASK) * INV_255
        out[1] = (rgba[offset + 1].toInt() and BYTE_MASK) * INV_255
        out[2] = (rgba[offset + 2].toInt() and BYTE_MASK) * INV_255
        out[ALPHA_OFFSET] = (rgba[offset + ALPHA_OFFSET].toInt() and BYTE_MASK) * INV_255
    }

    private fun sampleBilinear(rgba: ByteArray, w: Int, h: Int, u: Float, v: Float, out: FloatArray) {
        val fx = (u.coerceIn(0f, 1f) * (w - 1).coerceAtLeast(0))
        val fy = (v.coerceIn(0f, 1f) * (h - 1).coerceAtLeast(0))
        val x0 = floor(fx).toInt().coerceIn(0, w - 1)
        val y0 = floor(fy).toInt().coerceIn(0, h - 1)
        val x1 = (x0 + 1).coerceAtMost(w - 1)
        val y1 = (y0 + 1).coerceAtMost(h - 1)
        val tx = fx - x0
        val ty = fy - y0
        val o00 = (y0 * w + x0) * RGBA_CHANNELS
        val o10 = (y0 * w + x1) * RGBA_CHANNELS
        val o01 = (y1 * w + x0) * RGBA_CHANNELS
        val o11 = (y1 * w + x1) * RGBA_CHANNELS
        for (c in 0 until RGBA_CHANNELS) {
            val c00 = (rgba[o00 + c].toInt() and BYTE_MASK) * INV_255
            val c10 = (rgba[o10 + c].toInt() and BYTE_MASK) * INV_255
            val c01 = (rgba[o01 + c].toInt() and BYTE_MASK) * INV_255
            val c11 = (rgba[o11 + c].toInt() and BYTE_MASK) * INV_255
            val top = c00 + (c10 - c00) * tx
            val bot = c01 + (c11 - c01) * tx
            out[c] = top + (bot - top) * ty
        }
    }

    private fun packFloatBufferToRgba8(src: FloatArray, pixelCount: Int): ByteArray {
        val out = ByteArray(pixelCount * RGBA_CHANNELS)
        for (i in out.indices) {
            out[i] = (src[i].coerceIn(0f, 1f) * MAX_BYTE).roundToInt().coerceIn(0, BYTE_MASK).toByte()
        }
        return out
    }

    private const val ALPHA_OFFSET = 3
    private const val BYTE_MASK = 0xFF
    private const val MAX_BYTE = 255f
    private const val INV_255 = 1f / 255f
    private const val HALF_PIXEL = 0.5f
    private const val ALPHA_EPSILON = 1e-6f
    private const val LUMA_R = 0.2126f
    private const val LUMA_G = 0.7152f
    private const val LUMA_B = 0.0722f
}
