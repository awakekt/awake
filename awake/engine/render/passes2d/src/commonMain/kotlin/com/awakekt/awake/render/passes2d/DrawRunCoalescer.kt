/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes2d

import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.geometry.VertexFormats2D
import com.awakekt.awake.core.graphics2d.BlendMode
import com.awakekt.awake.core.graphics2d.ColoredTriangleMesh
import com.awakekt.awake.core.graphics2d.ColoredVertex
import com.awakekt.awake.core.graphics2d.DrawCommand
import com.awakekt.awake.core.graphics2d.DrawPath
import com.awakekt.awake.core.graphics2d.DrawPoint
import com.awakekt.awake.core.graphics2d.DrawShape
import com.awakekt.awake.core.graphics2d.DrawStroke
import com.awakekt.awake.core.graphics2d.DrawTransform
import com.awakekt.awake.core.graphics2d.EdgeFade
import com.awakekt.awake.core.graphics2d.StrokeJoin
import com.awakekt.awake.core.graphics2d.TextureRegion
import com.awakekt.awake.core.graphics2d.TexturedTriangleMesh
import com.awakekt.awake.core.graphics2d.TexturedVertex
import com.awakekt.awake.core.graphics2d.TranslateOffsets
import com.awakekt.awake.core.graphics2d.TranslatePop
import com.awakekt.awake.core.graphics2d.TranslatePush
import com.awakekt.awake.core.graphics2d.TriangleMesh
import com.awakekt.awake.core.graphics2d.bounds
import com.awakekt.awake.core.graphics2d.clipToConvexPaths
import com.awakekt.awake.core.graphics2d.convexClipContour
import com.awakekt.awake.core.graphics2d.strokeToFillPath
import com.awakekt.awake.core.graphics2d.tessellateFillAa
import com.awakekt.awake.core.graphics2d.tessellateStrokeAa
import com.awakekt.awake.core.graphics2d.toPath
import com.awakekt.awake.core.graphics2d.transform
import com.awakekt.awake.core.graphics2d.writeGlyphVertex
import com.awakekt.awake.core.graphics2d.writeRoundedQuadVertex
import com.awakekt.awake.core.graphics2d.writeTextureVertex
import com.awakekt.awake.core.graphics2d.writeVertex
import com.awakekt.awake.core.math2d.Dp
import com.awakekt.awake.core.math2d.Rectangle
import com.awakekt.awake.core.math2d.contains
import com.awakekt.awake.core.math2d.intersect
import com.awakekt.awake.core.text.font.UiFont
import com.awakekt.awake.render.effects.BackdropBlurEffect
import com.awakekt.awake.render.effects.BlurChain
import com.awakekt.awake.render.imagepass.ImagePassChain
import com.awakekt.awake.render.imagepass.ImagePassPlacement
import com.awakekt.awake.render.imagepass.ImagePassRect
import com.awakekt.awake.render.imagepass.ImagePassSource
import com.awakekt.awake.render.imagepass.ImagePassTargetContext
import com.awakekt.awake.render.imagepass.ImagePassTargetFormat
import com.awakekt.awake.render.imagepass.ImagePassTargetSpec
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Splits a raw [DrawCommand] list into typed [StagedDrawRun]s -- maximal *contiguous* spans of
 * primitives sharing one pipeline, in original emission order. A glyph span also ends where the
 * glyphs' font changes, so each glyph run samples one atlas; nothing is reordered to merge them.
 */
object DrawRunCoalescer {

    private enum class ClipKind {
        Rect,
        Path,
    }

    private val UNBOUNDED_SAFE_INTERIOR_RECT = Rectangle(-1e9f, -1e9f, 2e9f, 2e9f)
    private val WHITE_COLOR = Color(1f, 1f, 1f, 1f)

    /** Everything a rounded rectangle's local (0,0-origin) tessellation depends on -- radius is
     * clamped against width/height by `toPath`, so raw (unclamped) values are still a valid key:
     * two quads with the same radius/w/h clamp to the same shape regardless of position. */
    private data class RoundedRectShapeKey(val radius: Float, val width: Float, val height: Float, val strokeWidth: Float)

    /** Corner-arc trig and AA-fringe geometry (`offsetPolygon`'s hypot/miter math) for a rounded
     * rectangle only depend on radius and size, not position -- see `DrawShape.RoundedRectangle`.
     * Baked at the origin with [WHITE_COLOR] so [placedAt] can recolor without re-tessellating.
     * Eldest-evicted past [ROUNDED_RECT_CACHE_CAPACITY]; `linkedMapOf` iteration order is
     * insertion order, and re-inserting on hit makes it least-recently-used (see
     * `SceneAssetLibrary.retainedMeshes` for the same pattern). */
    private val roundedRectMeshCache = linkedMapOf<RoundedRectShapeKey, ColoredTriangleMesh>()
    private const val ROUNDED_RECT_CACHE_CAPACITY = 256

    private fun localRoundedRectMesh(radius: Float, width: Float, height: Float, strokeWidth: Float): ColoredTriangleMesh {
        val key = RoundedRectShapeKey(radius, width, height, strokeWidth)
        roundedRectMeshCache.remove(key)?.let { cached ->
            roundedRectMeshCache[key] = cached
            return cached
        }
        // Under a path clip there is no SDF pass, so a border (strokeWidth > 0) becomes the ring
        // `Modifier.border` tessellated before it was drawn analytically: its centreline inset by
        // half the stroke.
        val mesh = if (strokeWidth > 0f) {
            val inset = strokeWidth / 2f
            DrawShape.RoundedRectangle(Dp((radius - inset).coerceAtLeast(0f)))
                .toPath(Rectangle(inset, inset, width - strokeWidth, height - strokeWidth))
                .tessellateStrokeAa(DrawStroke(Dp(strokeWidth), join = StrokeJoin.Round), WHITE_COLOR)
        } else {
            DrawShape.RoundedRectangle(Dp(radius))
                .toPath(Rectangle(0f, 0f, width, height))
                .tessellateFillAa(WHITE_COLOR)
        }
        roundedRectMeshCache[key] = mesh
        if (roundedRectMeshCache.size > ROUNDED_RECT_CACHE_CAPACITY) {
            roundedRectMeshCache.remove(roundedRectMeshCache.keys.first())
        }
        return mesh
    }

    /** Translates a [localRoundedRectMesh] into place and bakes [color] in, reproducing exactly
     * what `tessellateFillAa(color)` would have produced: fill vertices get [color], and the AA
     * fringe's outer ring -- baked transparent (alpha 0) at [WHITE_COLOR] -- gets [color] with
     * alpha forced back to 0, since `tessellateFillAa` only ever zeroes alpha, never touches RGB
     * on the transparent ring. */
    private fun ColoredTriangleMesh.placedAt(dx: Float, dy: Float, color: Color): ColoredTriangleMesh =
        ColoredTriangleMesh(
            vertices = vertices.map { v ->
                val placedColor = if (v.color.a == 0f) color.withAlpha(0f) else color
                ColoredVertex(DrawPoint(v.position.x + dx, v.position.y + dy), placedColor)
            },
            indices = indices,
        )

    /** Coalesces [primitives] without retaining staged spans between frames. */
    fun coalesce(
        primitives: List<DrawCommand>,
        maxQuadsPerRun: Int = 1024,
    ): List<StagedDrawRun> = coalesce(primitives, maxQuadsPerRun, null)

    /** Coalesces [primitives] using [backdrop] target context for backdrop blur staging. */
    fun coalesce(
        primitives: List<DrawCommand>,
        maxQuadsPerRun: Int = 1024,
        retained: RetainedDrawRunCache? = null,
        backdrop: ImagePassTargetContext?,
    ): List<StagedDrawRun> = coalesce(
        primitives = primitives,
        maxQuadsPerRun = maxQuadsPerRun,
        retained = retained,
        imagePasses = emptyList(),
        snapshotSupported = backdrop?.snapshotSupported ?: true,
        targetContext = backdrop,
    )

    /**
     * Walks [primitives] in paint order and coalesces them into [StagedDrawRun] instances without target context.
     */
    fun coalesce(
        primitives: List<DrawCommand>,
        maxQuadsPerRun: Int = 1024,
        retained: RetainedDrawRunCache? = null,
        imagePasses: List<ImagePassPlacement> = emptyList(),
        snapshotSupported: Boolean = true,
    ): List<StagedDrawRun> = coalesce(
        primitives = primitives,
        maxQuadsPerRun = maxQuadsPerRun,
        retained = retained,
        imagePasses = imagePasses,
        snapshotSupported = snapshotSupported,
        targetContext = null,
    )

    /**
     * Walks [primitives] in paint order and coalesces them into [StagedDrawRun] instances.
     *
     * @param primitives The raw 2D draw commands emitted by the UI framework.
     * @param maxQuadsPerRun Mesh capacity, in quads. A span longer than this splits into
     * several runs -- still contiguous and still in order, just backed by more than one mesh.
     * @param retained Optional renderer-owned cache for unchanged spans outside path clips.
     * @param imagePasses Optional ordered GPU image-pass chains interleaved at their primitive indices.
     * @param snapshotSupported Whether the destination surface supports mid-pass snapshot sampling.
     * @param targetContext Target dimensions and quality context used to lower backdrop blurs.
     */
    fun coalesce(
        primitives: List<DrawCommand>,
        maxQuadsPerRun: Int = 1024,
        retained: RetainedDrawRunCache? = null,
        imagePasses: List<ImagePassPlacement> = emptyList(),
        snapshotSupported: Boolean = true,
        targetContext: ImagePassTargetContext? = null,
    ): List<StagedDrawRun> = coalesce(primitives, maxQuadsPerRun, retained, imagePasses, snapshotSupported, targetContext, null)

    /**
     * [coalesce] with a trailing `pool` that reuses staging arrays for dynamic (cache-missing) runs,
     * so a run whose contents change every frame does not allocate per frame. The pool is renderer
     * owned, or null to allocate fresh; pass one only for a staging sequence that feeds one mesh-slot
     * set once per frame (the UI overlay), since the identity-skip tolerates fresh allocation for
     * one-off staging. Kept as a separate overload so the parameterless-pool signature stays
     * binary-compatible.
     */
    @Suppress("LongMethod", "CyclomaticComplexMethod", "NestedBlockDepth", "LoopWithTooManyJumpStatements", "LongParameterList")
    fun coalesce(
        primitives: List<DrawCommand>,
        maxQuadsPerRun: Int = 1024,
        retained: RetainedDrawRunCache? = null,
        imagePasses: List<ImagePassPlacement> = emptyList(),
        snapshotSupported: Boolean = true,
        targetContext: ImagePassTargetContext? = null,
        pool: DynamicRunArrayPool?,
    ): List<StagedDrawRun> {
        if (pool != null) {
            pool.beginFrame()
            retained?.beginFrame()
        }
        val runs = mutableListOf<StagedDrawRun>()
        val activePathClips = ArrayList<DrawPath>()
        val clipKindStack = ArrayDeque<ClipKind>()
        val safeInteriorRectStack = ArrayDeque<Rectangle?>()
        // Per call, so a list that ends with a range open cannot move the next frame's.
        val translation = TranslateOffsets()
        val effectiveContext = if (snapshotSupported) {
            targetContext
        } else {
            targetContext?.copy(snapshotSupported = false)
        }
        val blurWorks = if (effectiveContext != null && hasBackdropBlur(primitives)) {
            BackdropGrouping.analyze(primitives, effectiveContext)
        } else {
            null
        }
        val sortedPlacements = if (imagePasses.size <= 1) {
            imagePasses
        } else {
            imagePasses.sortedBy { it.primitiveIndex.coerceIn(0, primitives.size) }
        }
        var placementCursor = 0

        fun emitPlacementsAt(targetIndex: Int) {
            while (placementCursor < sortedPlacements.size) {
                val placement = sortedPlacements[placementCursor]
                val clampedIndex = placement.primitiveIndex.coerceIn(0, primitives.size)
                if (clampedIndex != targetIndex) break
                placementCursor += 1
                val canExecuteChain = !placement.chain.isEmpty &&
                    (!placement.chain.requiresDestinationSnapshot || snapshotSupported)
                if (canExecuteChain) {
                    runs += StagedDrawRun.ImagePassRun(placement.chain)
                } else if (placement.fallbackPrimitives.isNotEmpty()) {
                    runs += coalesce(placement.fallbackPrimitives, maxQuadsPerRun, null)
                }
            }
        }

        var index = 0
        while (index < primitives.size) {
            emitPlacementsAt(index)
            val nextBoundary = if (placementCursor < sortedPlacements.size) {
                sortedPlacements[placementCursor].primitiveIndex.coerceIn(0, primitives.size)
            } else {
                primitives.size
            }
            val runStart = index
            val first = primitives[runStart]
            index += 1
            while (index < nextBoundary && continuesSpan(first, primitives[index])) index += 1
            val safeInteriorRect = safeInteriorRectStack.lastOrNull()
            if (first is TranslatePush || first === TranslatePop) {
                for (at in runStart until index) {
                    val marker = primitives[at]
                    if (marker is TranslatePush) {
                        translation.push(marker)
                    } else if (translation.active) {
                        translation.pop()
                    }
                }
                continue
            }
            // A translated span is staged where it was recorded, then moved: never from or into the
            // retained cache, whose runs are keyed by the primitives and not by where they are drawn.
            val translated = translation.active
            if (translated) checkTranslatable(first, activePathClips)
            val moveX = translation.dx
            val moveY = translation.dy

            if (first is DrawCommand.BackdropBlur) {
                @Suppress("UNCHECKED_CAST")
                stageBackdrops(
                    panels = primitives.subList(runStart, index) as List<DrawCommand.BackdropBlur>,
                    startIndex = runStart,
                    blurWorks = blurWorks,
                    targetContext = effectiveContext,
                    runs = runs,
                    activePathClips = activePathClips,
                    safeInteriorRect = safeInteriorRect,
                    maxQuadsPerRun = maxQuadsPerRun,
                )
                continue
            }

            // Rect clips only affect the scissor command. Path clips change generated geometry,
            // so include their active context in the retained-span key. Clip commands themselves
            // update state and must always be replayed in emission order.
            val cacheable = retained != null &&
                !translated &&
                first !is DrawCommand.ClipPathPush &&
                first !is DrawCommand.ClipPush &&
                first !is DrawCommand.ClipPop &&
                first !is DrawCommand.BackdropBlur
            if (cacheable) {
                retained.find(primitives, runStart, index, maxQuadsPerRun, activePathClips, safeInteriorRect)?.let { cached ->
                    // Not addAll: it copies [cached] into an array first, on every hit of every frame.
                    for (cachedIndex in cached.indices) runs += cached[cachedIndex]
                    continue
                }
            }
            // Only a miss needs the span as a list; a hit above allocated none.
            val slice = primitives.subList(runStart, index)
            val stagedRunStart = runs.size
            // A cacheable span that just missed is routed through the pool only on its later
            // misses: its first sight is built fresh and stored, so a static span can hit and skip
            // from the next frame. A pooled span is never stored -- its buffers are overwritten
            // next frame, which would corrupt a cache entry holding them. A pooled span whose
            // content repeats from last frame has settled and is built fresh and stored again
            // (#1408), so a span that changed once does not miss forever.
            val spanPool = when {
                translated -> pool
                cacheable && pool != null && pooledMiss(pool, retained) -> pool
                else -> null
            }

            // Each branch below casts `slice` (a List<DrawCommand>) to the concrete subtype
            // confirmed by the `is` check that opens the branch.  The inner while-loop above
            // already ensured every element in `slice` shares the same ::class as `first`, so
            // each cast is guaranteed by construction.  @Suppress("UNCHECKED_CAST") inside the
            // branches is therefore a false positive from the compiler's perspective.
            when (first) {
                is DrawCommand.Quad -> {
                    @Suppress("UNCHECKED_CAST")
                    val quadSlice = slice as List<DrawCommand.Quad>
                    if (canExactClip(activePathClips)) {
                        val tessellated = quadSlice.map { quad ->
                            val raw = TriangleMesh(
                                points = listOf(
                                    DrawPoint(quad.x, quad.y),
                                    DrawPoint(quad.x + quad.w, quad.y),
                                    DrawPoint(quad.x + quad.w, quad.y + quad.h),
                                    DrawPoint(quad.x, quad.y + quad.h),
                                ),
                                indices = intArrayOf(0, 1, 2, 2, 3, 0),
                            )
                            val clipped = if (canSkipExactClip(safeInteriorRect, quad.x, quad.y, quad.w, quad.h)) {
                                raw
                            } else {
                                exactClip(raw, activePathClips)
                            }
                            clipped to quad.color
                        }
                        chunkColoredTriangleMeshes(runs, tessellated, maxQuadsPerRun, spanPool)
                    } else {
                        var chunkStart = 0
                        while (chunkStart < quadSlice.size) {
                            val chunkEnd = minOf(chunkStart + maxQuadsPerRun, quadSlice.size)
                            runs += buildQuadRun(quadSlice.subList(chunkStart, chunkEnd), spanPool, moveX, moveY)
                            chunkStart = chunkEnd
                        }
                    }
                }
                is DrawCommand.GradientQuad -> {
                    @Suppress("UNCHECKED_CAST")
                    val gradientSlice = slice as List<DrawCommand.GradientQuad>
                    if (canExactClip(activePathClips)) {
                        val tessellated = gradientSlice.map { quad ->
                            val raw = ColoredTriangleMesh(
                                vertices = listOf(
                                    ColoredVertex(DrawPoint(quad.x, quad.y), quad.gradient.topLeft),
                                    ColoredVertex(DrawPoint(quad.x + quad.w, quad.y), quad.gradient.topRight),
                                    ColoredVertex(DrawPoint(quad.x + quad.w, quad.y + quad.h), quad.gradient.bottomRight),
                                    ColoredVertex(DrawPoint(quad.x, quad.y + quad.h), quad.gradient.bottomLeft),
                                ),
                                indices = intArrayOf(0, 1, 2, 2, 3, 0),
                            )
                            if (canSkipExactClip(safeInteriorRect, quad.x, quad.y, quad.w, quad.h)) {
                                raw
                            } else {
                                exactClipColored(raw, activePathClips)
                            }
                        }
                        chunkColoredVertexTriangleMeshes(runs, tessellated, maxQuadsPerRun, spanPool)
                    } else {
                        var chunkStart = 0
                        while (chunkStart < gradientSlice.size) {
                            val chunkEnd = minOf(chunkStart + maxQuadsPerRun, gradientSlice.size)
                            runs += buildGradientQuadRun(gradientSlice.subList(chunkStart, chunkEnd), spanPool, moveX, moveY)
                            chunkStart = chunkEnd
                        }
                    }
                }
                is DrawCommand.RoundedQuad -> {
                    @Suppress("UNCHECKED_CAST")
                    val roundedSlice = slice as List<DrawCommand.RoundedQuad>
                    if (canExactClip(activePathClips)) {
                        val tessellated = roundedSlice.map { quad ->
                            val triangleMesh = localRoundedRectMesh(quad.radius, quad.w, quad.h, quad.strokeWidth)
                                .placedAt(quad.x, quad.y, quad.color)
                            if (canSkipExactClip(safeInteriorRect, quad.x, quad.y, quad.w, quad.h)) {
                                triangleMesh
                            } else {
                                exactClipColored(triangleMesh, activePathClips)
                            }
                        }
                        chunkColoredVertexTriangleMeshes(runs, tessellated, maxQuadsPerRun, spanPool)
                    } else {
                        var chunkStart = 0
                        while (chunkStart < roundedSlice.size) {
                            val chunkEnd = minOf(chunkStart + maxQuadsPerRun, roundedSlice.size)
                            runs += buildRoundedQuadRun(roundedSlice.subList(chunkStart, chunkEnd), spanPool, moveX, moveY)
                            chunkStart = chunkEnd
                        }
                    }
                }
                is DrawCommand.FilledPath -> {
                    @Suppress("UNCHECKED_CAST")
                    val pathSlice = slice as List<DrawCommand.FilledPath>
                    val needsExactClip = canExactClip(activePathClips)
                    val tessellated = ArrayList<ColoredTriangleMesh>(pathSlice.size)
                    for (i in 0 until pathSlice.size) {
                        val primitive = pathSlice[i]
                        val triangleMesh = primitive.path.tessellateFillAa(primitive.color)
                        val staged = if (!needsExactClip) {
                            triangleMesh
                        } else if (safeInteriorRect != null && canSkipExactClip(safeInteriorRect, primitive.path.bounds())) {
                            triangleMesh
                        } else {
                            triangleMesh.clipToConvexPaths(activePathClips)
                        }
                        tessellated.add(staged)
                    }
                    chunkColoredVertexTriangleMeshes(runs, tessellated, maxQuadsPerRun, spanPool)
                }
                is DrawCommand.StrokedPath -> {
                    @Suppress("UNCHECKED_CAST")
                    val strokedSlice = slice as List<DrawCommand.StrokedPath>
                    val needsExactClip = canExactClip(activePathClips)
                    val tessellated = ArrayList<ColoredTriangleMesh>(strokedSlice.size)
                    for (i in 0 until strokedSlice.size) {
                        val primitive = strokedSlice[i]
                        val triangleMesh = StrokedPathMeshCache.mesh(primitive.path, primitive.stroke, primitive.color)
                        val staged = if (!needsExactClip) {
                            triangleMesh
                        } else if (
                            safeInteriorRect != null &&
                            canSkipExactClip(safeInteriorRect, primitive.path.strokeToFillPath(primitive.stroke).bounds())
                        ) {
                            triangleMesh
                        } else {
                            triangleMesh.clipToConvexPaths(activePathClips)
                        }
                        tessellated.add(staged)
                    }
                    chunkColoredVertexTriangleMeshes(runs, tessellated, maxQuadsPerRun, spanPool)
                }
                is DrawCommand.Mesh -> {
                    @Suppress("UNCHECKED_CAST")
                    val meshSlice = slice as List<DrawCommand.Mesh>
                    if (canExactClip(activePathClips)) {
                        // Clipping needs real coordinates, so this path materialises. Rare: it
                        // takes a path-shaped clip to be open, and a rect clip is a scissor.
                        val clipped = meshSlice.map { primitive ->
                            val placed = primitive.placedMesh()
                            if (canSkipExactClip(safeInteriorRect, placed.bounds())) {
                                placed
                            } else {
                                exactClipColored(placed, activePathClips)
                            }
                        }
                        chunkColoredVertexTriangleMeshes(runs, clipped, maxQuadsPerRun, spanPool)
                    } else {
                        // Placement folded into the copy the staging pass already makes: a
                        // multiply-add per vertex, and the caller's cached triangles stay untouched.
                        chunkPlacedMeshes(runs, meshSlice, maxQuadsPerRun, spanPool)
                    }
                }
                is DrawCommand.Glyph -> {
                    @Suppress("UNCHECKED_CAST")
                    val glyphSlice = slice as List<DrawCommand.Glyph>
                    val font = first.font
                    if (first.decoration != null) {
                        stageDecoratedGlyphs(runs, glyphSlice, font, activePathClips, safeInteriorRect, maxQuadsPerRun, spanPool)
                    } else if (canExactClip(activePathClips)) {
                        val clipped = glyphSlice.map { glyph ->
                            val raw = texturedQuadMesh(glyph.x, glyph.y, glyph.w, glyph.h, glyph.u0, glyph.v0, glyph.u1, glyph.v1)
                            val mesh = if (canSkipExactClip(safeInteriorRect, glyph.x, glyph.y, glyph.w, glyph.h)) {
                                raw
                            } else {
                                exactClip(raw, activePathClips)
                            }
                            mesh to glyph.color
                        }
                        chunkTexturedTriangleMeshes(runs, clipped, maxQuadsPerRun, font, spanPool)
                    } else {
                        var chunkStart = 0
                        while (chunkStart < glyphSlice.size) {
                            val chunkEnd = minOf(chunkStart + maxQuadsPerRun, glyphSlice.size)
                            runs += buildGlyphRun(glyphSlice.subList(chunkStart, chunkEnd), font, spanPool, moveX, moveY)
                            chunkStart = chunkEnd
                        }
                    }
                }
                is DrawCommand.Texture -> {
                    @Suppress("UNCHECKED_CAST")
                    val textureSlice = slice as List<DrawCommand.Texture>
                    runs += buildTextureRun(textureSlice, activePathClips, safeInteriorRect, maxQuadsPerRun, spanPool)
                }
                is DrawCommand.ClipPathPush -> {
                    @Suppress("UNCHECKED_CAST")
                    (slice as List<DrawCommand.ClipPathPush>).forEach {
                        clipKindStack.addLast(ClipKind.Path)
                        activePathClips += it.path
                        val parentSafeInteriorRect = safeInteriorRectStack.lastOrNull() ?: UNBOUNDED_SAFE_INTERIOR_RECT
                        safeInteriorRectStack.addLast(
                            it.safeInteriorRect?.let { own -> parentSafeInteriorRect.intersect(own) },
                        )
                        runs += StagedDrawRun.ClipRun(it.boundsRect)
                    }
                }
                is DrawCommand.ClipPush -> {
                    @Suppress("UNCHECKED_CAST")
                    (slice as List<DrawCommand.ClipPush>).forEach {
                        clipKindStack.addLast(ClipKind.Rect)
                        runs += StagedDrawRun.ClipRun(it.rect)
                    }
                }
                is DrawCommand.ClipPop -> {
                    @Suppress("UNCHECKED_CAST")
                    (slice as List<DrawCommand.ClipPop>).forEach {
                        when (clipKindStack.removeLastOrNull()) {
                            ClipKind.Path -> {
                                if (activePathClips.isNotEmpty()) activePathClips.removeAt(activePathClips.lastIndex)
                                safeInteriorRectStack.removeLastOrNull()
                            }
                            ClipKind.Rect, null -> Unit
                        }
                        runs += StagedDrawRun.ClipRun(it.restoreRect)
                    }
                }
                is DrawCommand.ShadowQuad -> {
                    @Suppress("UNCHECKED_CAST")
                    val shadowSlice = slice as List<DrawCommand.ShadowQuad>
                    var chunkStart = 0
                    while (chunkStart < shadowSlice.size) {
                        val chunkEnd = minOf(chunkStart + maxQuadsPerRun, shadowSlice.size)
                        runs += buildShadowQuadRun(shadowSlice.subList(chunkStart, chunkEnd), spanPool, moveX, moveY)
                        chunkStart = chunkEnd
                    }
                }
                is DrawCommand.BackdropBlur -> Unit
                // Handled above, before the span is staged.
                is TranslatePush, TranslatePop -> Unit
            }
            if (translated) moveStagedClips(runs, stagedRunStart, moveX, moveY)
            if (spanPool != null) {
                for (runIndex in stagedRunStart until runs.size) {
                    val run = runs[runIndex]
                    run.requiresUpload = true
                    if (run is StagedDrawRun.TextureRun) {
                        for (p in run.primitives) p.requiresUpload = true
                    }
                }
            }
            if (cacheable && spanPool == null) {
                retained.store(
                    primitives = slice,
                    maxQuadsPerRun = maxQuadsPerRun,
                    pathClips = activePathClips,
                    safeInteriorRect = safeInteriorRect,
                    runs = runs.subList(stagedRunStart, runs.size),
                )
            }
        }
        emitPlacementsAt(primitives.size)
        return runs
    }

    /**
     * Stages each panel of [panels] as an [ImagePassChain] sampling the blur [blurWorks] placed it in,
     * or as its fallback colour where blur is unavailable or exceeded.
     */
    @Suppress("LongParameterList", "LongMethod")
    private fun stageBackdrops(
        panels: List<DrawCommand.BackdropBlur>,
        startIndex: Int,
        blurWorks: Array<BackdropBlurWork?>?,
        targetContext: ImagePassTargetContext?,
        runs: MutableList<StagedDrawRun>,
        activePathClips: List<DrawPath>,
        safeInteriorRect: Rectangle?,
        maxQuadsPerRun: Int,
    ) {
        for (panelIndex in panels.indices) {
            val panel = panels[panelIndex]
            val left = panel.placedLeft()
            val top = panel.placedTop()
            val right = panel.placedRight()
            val bottom = panel.placedBottom()
            if (right <= left || bottom <= top || panel.alpha <= 0f) continue
            val work = blurWorks?.getOrNull(startIndex + panelIndex)
            if (work == null || targetContext == null) {
                val fallback = panel.fallback.withAlpha(panel.fallback.a * panel.alpha.coerceAtMost(1f))
                if (fallback.a > 0f) {
                    stageBackdropShape(panel, left, top, right, bottom, activePathClips, safeInteriorRect, fallback, runs, maxQuadsPerRun)
                }
            } else {
                val leads = !work.led
                work.led = true
                val glass = BackdropGlass(panel.alpha.coerceAtMost(1f), panel.saturation, panel.noise, work, leads = leads)
                val (vertices, indices) = if (panel.path == null && activePathClips.isEmpty()) {
                    backdropQuadVertices(left, top, right, bottom, panel.placedCornerRadius(), panel.smoothing, panel.tint, glass)
                } else {
                    val shapeMesh = backdropShapeMesh(panel, left, top, right, bottom, activePathClips, safeInteriorRect, WHITE_COLOR)
                    backdropMeshVertices(shapeMesh, panel.tint, glass)
                }
                val compositeStep = BackdropBlurEffect.buildCompositeStep(
                    blurredSource = ImagePassSource.TransientTarget(BackdropBlurEffect.levelTargetId(work.blur.outputLevel)),
                    vertices = vertices,
                    indices = indices,
                    width = targetContext.width,
                    height = targetContext.height,
                    clipSpace = targetContext.clipSpace,
                )
                val chain = if (leads) {
                    val blurChain = BackdropBlurEffect.buildBlurChain(work.blur, work.region, targetContext)
                    ImagePassChain(
                        sourceBounds = blurChain.sourceBounds,
                        transientTargets = blurChain.transientTargets,
                        steps = blurChain.steps + compositeStep,
                    )
                } else {
                    val outputLevelW = BlurChain.levelSize(targetContext.width, work.blur.outputLevel)
                    val outputLevelH = BlurChain.levelSize(targetContext.height, work.blur.outputLevel)
                    ImagePassChain(
                        sourceBounds = ImagePassRect(
                            work.region.left.toFloat(),
                            work.region.top.toFloat(),
                            work.region.width.toFloat(),
                            work.region.height.toFloat(),
                        ),
                        transientTargets = listOf(
                            ImagePassTargetSpec(
                                id = BackdropBlurEffect.levelTargetId(work.blur.outputLevel),
                                width = outputLevelW,
                                height = outputLevelH,
                                format = ImagePassTargetFormat.Rgba8Unorm,
                            ),
                        ),
                        steps = listOf(compositeStep),
                    )
                }
                runs += StagedDrawRun.ImagePassRun(chain)
            }
        }
    }

    /** The fallback: [color] filling the panel's shape, through the rounded quad when it is one. */
    @Suppress("LongParameterList")
    private fun stageBackdropShape(
        panel: DrawCommand.BackdropBlur,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        activePathClips: List<DrawPath>,
        safeInteriorRect: Rectangle?,
        color: Color,
        runs: MutableList<StagedDrawRun>,
        maxQuadsPerRun: Int,
    ) {
        if (panel.path == null && activePathClips.isEmpty()) {
            runs += buildRoundedQuadRun(
                listOf(
                    DrawCommand.RoundedQuad(
                        left,
                        top,
                        right - left,
                        bottom - top,
                        color,
                        panel.placedCornerRadius(),
                        panel.smoothing,
                    ),
                ),
            )
        } else {
            val mesh = backdropShapeMesh(panel, left, top, right, bottom, activePathClips, safeInteriorRect, color)
            chunkColoredVertexTriangleMeshes(runs, listOf(mesh), maxQuadsPerRun)
        }
    }

    /** The panel's shape tessellated with an antialiased fringe in [color], clipped like any other fill. */
    @Suppress("LongParameterList")
    private fun backdropShapeMesh(
        panel: DrawCommand.BackdropBlur,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        activePathClips: List<DrawPath>,
        safeInteriorRect: Rectangle?,
        color: Color,
    ): ColoredTriangleMesh {
        val path = panel.path
        val transform = panel.transform
        val mesh = if (path == null) {
            localRoundedRectMesh(panel.placedCornerRadius(), right - left, bottom - top, 0f).placedAt(left, top, color)
        } else if (transform == null) {
            path.tessellateFillAa(color)
        } else {
            path.transform(
                scaleX = transform.scaleX,
                scaleY = transform.scaleY,
                translateX = transform.pivotX - transform.pivotX * transform.scaleX,
                translateY = transform.pivotY - transform.pivotY * transform.scaleY,
            ).tessellateFillAa(color)
        }
        val inside = canSkipExactClip(safeInteriorRect, left, top, right - left, bottom - top)
        return if (inside || activePathClips.isEmpty()) mesh else exactClipColored(mesh, activePathClips)
    }

    private fun DrawCommand.BackdropBlur.placedCornerRadius(): Float {
        val scale = transform?.let { minOf(abs(it.scaleX), abs(it.scaleY)) } ?: 1f
        return cornerRadius * scale
    }

    /**
     * Decorated glyphs (#1061) in chunks of [maxQuadsPerRun], each quad grown to its decoration's reach and, under a
     * path clip, cut to it like any glyph.
     */
    @Suppress("LongParameterList")
    private fun stageDecoratedGlyphs(
        runs: MutableList<StagedDrawRun>,
        glyphs: List<DrawCommand.Glyph>,
        font: UiFont?,
        activePathClips: List<DrawPath>,
        safeInteriorRect: Rectangle?,
        maxQuadsPerRun: Int,
        pool: DynamicRunArrayPool? = null,
    ) {
        var chunkStart = 0
        while (chunkStart < glyphs.size) {
            val chunk = glyphs.subList(chunkStart, minOf(chunkStart + maxQuadsPerRun, glyphs.size))
            runs += if (canExactClip(activePathClips)) {
                DecoratedGlyphStaging.clippedRun(
                    chunk.map { glyph ->
                        val quad = DecoratedGlyphStaging.quad(glyph)
                        val bounds = quad.vertices
                        val inside = canSkipExactClip(
                            safeInteriorRect,
                            bounds[0].position.x,
                            bounds[0].position.y,
                            bounds[2].position.x - bounds[0].position.x,
                            bounds[2].position.y - bounds[0].position.y,
                        )
                        (if (inside) quad else exactClip(quad, activePathClips)) to glyph
                    },
                    font,
                    pool,
                )
            } else {
                DecoratedGlyphStaging.run(chunk, font, pool)
            }
            chunkStart += chunk.size
        }
    }

    /** Whether a cacheable miss goes through [pool]: not on first sight, nor once it has settled. */
    private fun pooledMiss(pool: DynamicRunArrayPool, retained: RetainedDrawRunCache): Boolean =
        !pool.firstSightSpan() && !pool.stableSpans.shouldPromote(retained.lastMissHash, retained.canStore())

    /** Whether [next] joins [first]'s span: the same primitive type, and for glyphs the same font and pipeline. */
    private fun continuesSpan(first: DrawCommand, next: DrawCommand): Boolean =
        next::class == first::class && (
            first !is DrawCommand.Glyph ||
                (first.font === (next as DrawCommand.Glyph).font && (first.decoration == null) == (next.decoration == null))
            )

    private fun hasBackdropBlur(primitives: List<DrawCommand>): Boolean {
        for (i in 0 until primitives.size) {
            if (primitives[i] is DrawCommand.BackdropBlur) return true
        }
        return false
    }

    /** Returns whether a rectangle at ([x], [y], [w], [h]) is fully within [safeInteriorRect], avoiding clipping. */
    fun canSkipExactClip(safeInteriorRect: Rectangle?, x: Float, y: Float, w: Float, h: Float): Boolean =
        safeInteriorRect != null &&
            x >= safeInteriorRect.x &&
            y >= safeInteriorRect.y &&
            x + w <= safeInteriorRect.x + safeInteriorRect.width &&
            y + h <= safeInteriorRect.y + safeInteriorRect.height

    /** Returns whether [bounds] is fully contained within [safeInteriorRect], avoiding exact path clipping. */
    fun canSkipExactClip(safeInteriorRect: Rectangle?, bounds: Rectangle): Boolean =
        safeInteriorRect != null && safeInteriorRect.contains(bounds)

    /** Returns whether all [paths] can be converted into convex clip contours. */
    fun canExactClip(paths: List<DrawPath>): Boolean {
        var allConvex = paths.isNotEmpty()
        var i = 0
        while (allConvex && i < paths.size) {
            allConvex = paths[i].convexClipContour() != null
            i++
        }
        return allConvex
    }

    /** Clips [mesh] against convex contours extracted from [activePathClips]. */
    fun exactClip(mesh: TriangleMesh, activePathClips: List<DrawPath>): TriangleMesh =
        if (canExactClip(activePathClips)) mesh.clipToConvexPaths(activePathClips) else mesh

    /** Clips textured [mesh] against convex contours extracted from [activePathClips]. */
    fun exactClip(mesh: TexturedTriangleMesh, activePathClips: List<DrawPath>): TexturedTriangleMesh =
        if (canExactClip(activePathClips)) mesh.clipToConvexPaths(activePathClips) else mesh

    /** Clips vertex-colored [mesh] against convex contours extracted from [activePathClips]. */
    fun exactClipColored(mesh: ColoredTriangleMesh, activePathClips: List<DrawPath>): ColoredTriangleMesh =
        if (canExactClip(activePathClips)) mesh.clipToConvexPaths(activePathClips) else mesh

    /** Builds staged quad vertex and index buffers from a list of solid color [quads]. */
    fun buildQuadRun(quads: List<DrawCommand.Quad>): StagedDrawRun.QuadRun = buildQuadRun(quads, null)

    /** [buildQuadRun] with a [pool] that supplies reused buffers for a dynamic run instead of
     * allocating per frame; internal so the public signature stays binary-compatible. */
    internal fun buildQuadRun(quads: List<DrawCommand.Quad>, pool: DynamicRunArrayPool?, dx: Float = 0f, dy: Float = 0f): StagedDrawRun.QuadRun {
        val buffers = pool?.take(
            quads.size * VertexFormats2D.VERTICES_PER_QUAD * VertexFormats2D.FLOATS_PER_VERTEX,
            quads.size * VertexFormats2D.INDICES_PER_QUAD,
        )
        val vertices = buffers?.vertices ?: FloatArray(quads.size * VertexFormats2D.VERTICES_PER_QUAD * VertexFormats2D.FLOATS_PER_VERTEX)
        val indices = buffers?.indices ?: IntArray(quads.size * VertexFormats2D.INDICES_PER_QUAD)
        var quadIndex = 0
        while (quadIndex < quads.size) {
            val quad = quads[quadIndex]
            // Moved before anything is added to it, as a moved copy of the primitive would be.
            val x = if (dx == 0f) quad.x else quad.x + dx
            val y = if (dy == 0f) quad.y else quad.y + dy
            val vertexBase = quadIndex * VertexFormats2D.VERTICES_PER_QUAD * VertexFormats2D.FLOATS_PER_VERTEX
            writeVertex(vertices, vertexBase + 0 * VertexFormats2D.FLOATS_PER_VERTEX, x, y, quad.color, quad.transform)
            writeVertex(vertices, vertexBase + 1 * VertexFormats2D.FLOATS_PER_VERTEX, x + quad.w, y, quad.color, quad.transform)
            writeVertex(vertices, vertexBase + 2 * VertexFormats2D.FLOATS_PER_VERTEX, x + quad.w, y + quad.h, quad.color, quad.transform)
            writeVertex(vertices, vertexBase + 3 * VertexFormats2D.FLOATS_PER_VERTEX, x, y + quad.h, quad.color, quad.transform)

            val vertexOffset = quadIndex * VertexFormats2D.VERTICES_PER_QUAD
            val indexBase = quadIndex * VertexFormats2D.INDICES_PER_QUAD
            indices[indexBase] = vertexOffset
            indices[indexBase + 1] = vertexOffset + 1
            indices[indexBase + 2] = vertexOffset + 2
            indices[indexBase + 3] = vertexOffset + 2
            indices[indexBase + 4] = vertexOffset + 3
            indices[indexBase + 5] = vertexOffset
            quadIndex += 1
        }
        return StagedDrawRun.QuadRun(vertices, indices)
    }

    /** Builds staged quad vertex and index buffers from a list of gradient-filled [quads]. */
    fun buildGradientQuadRun(quads: List<DrawCommand.GradientQuad>): StagedDrawRun.QuadRun = buildGradientQuadRun(quads, null)

    /** [buildGradientQuadRun] with a reuse [pool]; internal to keep the public signature binary-compatible. */
    internal fun buildGradientQuadRun(quads: List<DrawCommand.GradientQuad>, pool: DynamicRunArrayPool?, dx: Float = 0f, dy: Float = 0f): StagedDrawRun.QuadRun {
        val buffers = pool?.take(
            quads.size * VertexFormats2D.VERTICES_PER_QUAD * VertexFormats2D.FLOATS_PER_VERTEX,
            quads.size * VertexFormats2D.INDICES_PER_QUAD,
        )
        val vertices = buffers?.vertices ?: FloatArray(quads.size * VertexFormats2D.VERTICES_PER_QUAD * VertexFormats2D.FLOATS_PER_VERTEX)
        val indices = buffers?.indices ?: IntArray(quads.size * VertexFormats2D.INDICES_PER_QUAD)
        var quadIndex = 0
        while (quadIndex < quads.size) {
            val quad = quads[quadIndex]
            // Moved before anything is added to it, as a moved copy of the primitive would be.
            val x = if (dx == 0f) quad.x else quad.x + dx
            val y = if (dy == 0f) quad.y else quad.y + dy
            val vertexBase = quadIndex * VertexFormats2D.VERTICES_PER_QUAD * VertexFormats2D.FLOATS_PER_VERTEX
            writeVertex(vertices, vertexBase + 0 * VertexFormats2D.FLOATS_PER_VERTEX, x, y, quad.gradient.topLeft)
            writeVertex(vertices, vertexBase + 1 * VertexFormats2D.FLOATS_PER_VERTEX, x + quad.w, y, quad.gradient.topRight)
            writeVertex(vertices, vertexBase + 2 * VertexFormats2D.FLOATS_PER_VERTEX, x + quad.w, y + quad.h, quad.gradient.bottomRight)
            writeVertex(vertices, vertexBase + 3 * VertexFormats2D.FLOATS_PER_VERTEX, x, y + quad.h, quad.gradient.bottomLeft)

            val vertexOffset = quadIndex * VertexFormats2D.VERTICES_PER_QUAD
            val indexBase = quadIndex * VertexFormats2D.INDICES_PER_QUAD
            indices[indexBase] = vertexOffset
            indices[indexBase + 1] = vertexOffset + 1
            indices[indexBase + 2] = vertexOffset + 2
            indices[indexBase + 3] = vertexOffset + 2
            indices[indexBase + 4] = vertexOffset + 3
            indices[indexBase + 5] = vertexOffset
            quadIndex += 1
        }
        return StagedDrawRun.QuadRun(vertices, indices)
    }

    /** Builds staged rounded quad vertex and index buffers from a list of [quads]. */
    fun buildRoundedQuadRun(quads: List<DrawCommand.RoundedQuad>): StagedDrawRun.RoundedQuadRun = buildRoundedQuadRun(quads, null)

    /** [buildRoundedQuadRun] with a reuse [pool]; internal to keep the public signature binary-compatible. */
    internal fun buildRoundedQuadRun(quads: List<DrawCommand.RoundedQuad>, pool: DynamicRunArrayPool?, dx: Float = 0f, dy: Float = 0f): StagedDrawRun.RoundedQuadRun {
        val floatsPerVertex = VertexFormats2D.ROUNDED_QUAD_FLOATS_PER_VERTEX
        val buffers = pool?.take(quads.size * VertexFormats2D.VERTICES_PER_QUAD * floatsPerVertex, quads.size * VertexFormats2D.INDICES_PER_QUAD)
        val vertices = buffers?.vertices ?: FloatArray(quads.size * VertexFormats2D.VERTICES_PER_QUAD * floatsPerVertex)
        val indices = buffers?.indices ?: IntArray(quads.size * VertexFormats2D.INDICES_PER_QUAD)
        var quadIndex = 0
        while (quadIndex < quads.size) {
            val quad = quads[quadIndex]
            // Moved before anything is added to it, as a moved copy of the primitive would be.
            val x = if (dx == 0f) quad.x else quad.x + dx
            val y = if (dy == 0f) quad.y else quad.y + dy
            val halfW = quad.w / 2f
            val halfH = quad.h / 2f
            val radius = quad.radius.coerceAtMost(minOf(halfW, halfH))
            val vertexBase = quadIndex * VertexFormats2D.VERTICES_PER_QUAD * floatsPerVertex
            writeRoundedQuadVertex(vertices, vertexBase + 0 * floatsPerVertex, x, y, -halfW, -halfH, halfW, halfH, radius, quad.smoothing, quad.color, quad.transform, quad.strokeWidth)
            writeRoundedQuadVertex(vertices, vertexBase + 1 * floatsPerVertex, x + quad.w, y, halfW, -halfH, halfW, halfH, radius, quad.smoothing, quad.color, quad.transform, quad.strokeWidth)
            writeRoundedQuadVertex(vertices, vertexBase + 2 * floatsPerVertex, x + quad.w, y + quad.h, halfW, halfH, halfW, halfH, radius, quad.smoothing, quad.color, quad.transform, quad.strokeWidth)
            writeRoundedQuadVertex(vertices, vertexBase + 3 * floatsPerVertex, x, y + quad.h, -halfW, halfH, halfW, halfH, radius, quad.smoothing, quad.color, quad.transform, quad.strokeWidth)

            val vertexOffset = quadIndex * VertexFormats2D.VERTICES_PER_QUAD
            val indexBase = quadIndex * VertexFormats2D.INDICES_PER_QUAD
            indices[indexBase] = vertexOffset
            indices[indexBase + 1] = vertexOffset + 1
            indices[indexBase + 2] = vertexOffset + 2
            indices[indexBase + 3] = vertexOffset + 2
            indices[indexBase + 4] = vertexOffset + 3
            indices[indexBase + 5] = vertexOffset
            quadIndex += 1
        }
        return StagedDrawRun.RoundedQuadRun(vertices, indices)
    }

    /** Builds staged rounded quad vertex and index buffers for blurred box [shadows]. */
    fun buildShadowQuadRun(shadows: List<DrawCommand.ShadowQuad>): StagedDrawRun.RoundedQuadRun = buildShadowQuadRun(shadows, null)

    /** [buildShadowQuadRun] with a reuse [pool]; internal to keep the public signature binary-compatible. */
    internal fun buildShadowQuadRun(shadows: List<DrawCommand.ShadowQuad>, pool: DynamicRunArrayPool?, dx: Float = 0f, dy: Float = 0f): StagedDrawRun.RoundedQuadRun {
        val floatsPerVertex = VertexFormats2D.ROUNDED_QUAD_FLOATS_PER_VERTEX
        val buffers = pool?.take(shadows.size * VertexFormats2D.VERTICES_PER_QUAD * floatsPerVertex, shadows.size * VertexFormats2D.INDICES_PER_QUAD)
        val vertices = buffers?.vertices ?: FloatArray(shadows.size * VertexFormats2D.VERTICES_PER_QUAD * floatsPerVertex)
        val indices = buffers?.indices ?: IntArray(shadows.size * VertexFormats2D.INDICES_PER_QUAD)
        var quadIndex = 0
        while (quadIndex < shadows.size) {
            val shadow = shadows[quadIndex]
            // Moved before anything is added to it, as a moved copy of the primitive would be.
            val x = if (dx == 0f) shadow.x else shadow.x + dx
            val y = if (dy == 0f) shadow.y else shadow.y + dy
            val centerX = x + shadow.offsetX + shadow.w / 2f
            val centerY = y + shadow.offsetY + shadow.h / 2f
            val halfW = (shadow.w / 2f + shadow.spread).coerceAtLeast(0f)
            val halfH = (shadow.h / 2f + shadow.spread).coerceAtLeast(0f)
            val radius = (shadow.radius + shadow.spread).coerceIn(0f, minOf(halfW, halfH))
            val blur = shadow.blurRadius.coerceAtLeast(1f)
            val pad = blur + 1f
            val quadHalfW = halfW + pad
            val quadHalfH = halfH + pad
            val localW = quadHalfW / blur
            val localH = quadHalfH / blur
            val sdfHalfW = halfW / blur
            val sdfHalfH = halfH / blur
            val sdfRadius = radius / blur
            val left = centerX - quadHalfW
            val top = centerY - quadHalfH
            val right = centerX + quadHalfW
            val bottom = centerY + quadHalfH
            val gradient = shadow.gradient
            val topLeft = gradient?.topLeft ?: shadow.color
            val topRight = gradient?.topRight ?: shadow.color
            val bottomRight = gradient?.bottomRight ?: shadow.color
            val bottomLeft = gradient?.bottomLeft ?: shadow.color
            val vertexBase = quadIndex * VertexFormats2D.VERTICES_PER_QUAD * floatsPerVertex
            writeRoundedQuadVertex(vertices, vertexBase + 0 * floatsPerVertex, left, top, -localW, -localH, sdfHalfW, sdfHalfH, sdfRadius, 0f, topLeft)
            writeRoundedQuadVertex(vertices, vertexBase + 1 * floatsPerVertex, right, top, localW, -localH, sdfHalfW, sdfHalfH, sdfRadius, 0f, topRight)
            writeRoundedQuadVertex(vertices, vertexBase + 2 * floatsPerVertex, right, bottom, localW, localH, sdfHalfW, sdfHalfH, sdfRadius, 0f, bottomRight)
            writeRoundedQuadVertex(vertices, vertexBase + 3 * floatsPerVertex, left, bottom, -localW, localH, sdfHalfW, sdfHalfH, sdfRadius, 0f, bottomLeft)

            val vertexOffset = quadIndex * VertexFormats2D.VERTICES_PER_QUAD
            val indexBase = quadIndex * VertexFormats2D.INDICES_PER_QUAD
            indices[indexBase] = vertexOffset
            indices[indexBase + 1] = vertexOffset + 1
            indices[indexBase + 2] = vertexOffset + 2
            indices[indexBase + 3] = vertexOffset + 2
            indices[indexBase + 4] = vertexOffset + 3
            indices[indexBase + 5] = vertexOffset
            quadIndex += 1
        }
        return StagedDrawRun.RoundedQuadRun(vertices, indices)
    }

    /** Builds staged glyph vertex and index buffers from [glyphs], all sampling [font]'s atlas. */
    fun buildGlyphRun(
        glyphs: List<DrawCommand.Glyph>,
        font: UiFont? = glyphs.firstOrNull()?.font,
    ): StagedDrawRun.GlyphRun = buildGlyphRun(glyphs, font, null)

    /** [buildGlyphRun] with a reuse [pool]; internal to keep the public signature binary-compatible. */
    internal fun buildGlyphRun(
        glyphs: List<DrawCommand.Glyph>,
        font: UiFont?,
        pool: DynamicRunArrayPool?,
        dx: Float = 0f,
        dy: Float = 0f,
    ): StagedDrawRun.GlyphRun {
        val buffers = pool?.take(
            glyphs.size * VertexFormats2D.VERTICES_PER_QUAD * VertexFormats2D.GLYPH_FLOATS_PER_VERTEX,
            glyphs.size * VertexFormats2D.INDICES_PER_QUAD,
        )
        val glyphVertices = buffers?.vertices
            ?: FloatArray(glyphs.size * VertexFormats2D.VERTICES_PER_QUAD * VertexFormats2D.GLYPH_FLOATS_PER_VERTEX)
        val glyphIndices = buffers?.indices ?: IntArray(glyphs.size * VertexFormats2D.INDICES_PER_QUAD)
        var glyphIndex = 0
        while (glyphIndex < glyphs.size) {
            val glyph = glyphs[glyphIndex]
            // Moved before anything is added to it, as a moved copy of the primitive would be.
            val x = if (dx == 0f) glyph.x else glyph.x + dx
            val y = if (dy == 0f) glyph.y else glyph.y + dy
            val vertexBase = glyphIndex * VertexFormats2D.VERTICES_PER_QUAD * VertexFormats2D.GLYPH_FLOATS_PER_VERTEX
            writeGlyphVertex(glyphVertices, vertexBase + 0 * VertexFormats2D.GLYPH_FLOATS_PER_VERTEX, x, y, glyph.u0, glyph.v0, glyph.color, glyph.transform)
            writeGlyphVertex(glyphVertices, vertexBase + 1 * VertexFormats2D.GLYPH_FLOATS_PER_VERTEX, x + glyph.w, y, glyph.u1, glyph.v0, glyph.color, glyph.transform)
            writeGlyphVertex(glyphVertices, vertexBase + 2 * VertexFormats2D.GLYPH_FLOATS_PER_VERTEX, x + glyph.w, y + glyph.h, glyph.u1, glyph.v1, glyph.color, glyph.transform)
            writeGlyphVertex(glyphVertices, vertexBase + 3 * VertexFormats2D.GLYPH_FLOATS_PER_VERTEX, x, y + glyph.h, glyph.u0, glyph.v1, glyph.color, glyph.transform)

            val vertexOffset = glyphIndex * VertexFormats2D.VERTICES_PER_QUAD
            val indexBase = glyphIndex * VertexFormats2D.INDICES_PER_QUAD
            glyphIndices[indexBase] = vertexOffset
            glyphIndices[indexBase + 1] = vertexOffset + 1
            glyphIndices[indexBase + 2] = vertexOffset + 2
            glyphIndices[indexBase + 3] = vertexOffset + 2
            glyphIndices[indexBase + 4] = vertexOffset + 3
            glyphIndices[indexBase + 5] = vertexOffset
            glyphIndex += 1
        }
        return StagedDrawRun.GlyphRun(glyphVertices, glyphIndices, font)
    }

    /** Builds a staged texture run from [textures] clipped against [activePathClips]. */
    fun buildTextureRun(
        textures: List<DrawCommand.Texture>,
        activePathClips: List<DrawPath>,
        safeInteriorRect: Rectangle? = null,
    ): StagedDrawRun.TextureRun = buildTextureRun(
        textures = textures,
        activePathClips = activePathClips,
        safeInteriorRect = safeInteriorRect,
        maxQuadsPerRun = DEFAULT_MAX_TEXTURE_QUADS_PER_RUN,
    )

    private fun buildTextureRun(
        textures: List<DrawCommand.Texture>,
        activePathClips: List<DrawPath>,
        safeInteriorRect: Rectangle?,
        maxQuadsPerRun: Int,
        pool: DynamicRunArrayPool? = null,
    ): StagedDrawRun.TextureRun {
        val maxVertices = maxQuadsPerRun * VertexFormats2D.VERTICES_PER_QUAD
        val maxIndices = maxQuadsPerRun * VertexFormats2D.INDICES_PER_QUAD
        val stagedRuns = ArrayList<TexturedDrawRun>()
        val chunk = ArrayList<StagedTextureSlice>()
        var chunkVertices = 0
        var chunkIndices = 0

        fun flushChunk() {
            if (chunk.isEmpty()) return
            stagedRuns += stageCoalescedTextureRun(chunk, pool)
            chunk.clear()
            chunkVertices = 0
            chunkIndices = 0
        }

        for (primitive in textures) {
            val slice = stageTextureSlice(primitive, activePathClips, safeInteriorRect) ?: continue
            val vertexCount = slice.vertexCount
            val indexCount = slice.indexCount
            val head = chunk.firstOrNull()
            val breaksBatch = head != null && (
                !slice.matchesBatchState(head) ||
                    chunkVertices + vertexCount > maxVertices ||
                    chunkIndices + indexCount > maxIndices
                )
            if (breaksBatch) flushChunk()
            chunk += slice
            chunkVertices += vertexCount
            chunkIndices += indexCount
        }
        flushChunk()
        return StagedDrawRun.TextureRun(stagedRuns)
    }

    private fun stageTextureSlice(
        primitive: DrawCommand.Texture,
        activePathClips: List<DrawPath>,
        safeInteriorRect: Rectangle?,
    ): StagedTextureSlice? {
        val fade = primitive.edgeFade?.takeUnless { it.isNone }
        val unclipped = activePathClips.isEmpty() || canSkipRotatedExactClip(safeInteriorRect, primitive)
        val fadeGrid = if (fade != null && unclipped) EdgeFadeGrid.forFade(fade) else null
        val fastQuad = fade == null && canUseFastTextureQuad(primitive, activePathClips, safeInteriorRect)
        val clipped = if (fastQuad || fadeGrid != null) null else clipTextureQuad(primitive, activePathClips, safeInteriorRect)
        if (clipped != null && (clipped.vertices.isEmpty() || clipped.indices.isEmpty())) return null
        return StagedTextureSlice(
            material = primitive.material,
            blendMode = primitive.blendMode,
            premultiplied = primitive.premultiplied,
            mesh = clipped,
            quad = if (fastQuad || fade != null) primitive else null,
            color = primitive.tint.withAlpha(primitive.tint.a * primitive.alpha),
            transform = primitive.transform,
            region = primitive.region,
            repeatX = primitive.repeatX != 1f,
            repeatY = primitive.repeatY != 1f,
            edgeFade = fade,
            edgeFadeGrid = fadeGrid,
        )
    }

    private fun canUseFastTextureQuad(
        primitive: DrawCommand.Texture,
        activePathClips: List<DrawPath>,
        safeInteriorRect: Rectangle?,
    ): Boolean = primitive.rotationDegrees == 0f &&
        (activePathClips.isEmpty() || canSkipExactClip(safeInteriorRect, primitive.x, primitive.y, primitive.w, primitive.h))

    private fun clipTextureQuad(
        primitive: DrawCommand.Texture,
        activePathClips: List<DrawPath>,
        safeInteriorRect: Rectangle?,
    ): TexturedTriangleMesh {
        val region = primitive.region
        // A repeating axis counts repeats of the region, 0 to repeatX, and the shader wraps it into the region (#1795).
        val repeatsX = primitive.repeatX != 1f
        val repeatsY = primitive.repeatY != 1f
        val raw = texturedQuadMesh(
            primitive.x,
            primitive.y,
            primitive.w,
            primitive.h,
            if (repeatsX) 0f else region.u0,
            if (repeatsY) 0f else region.v0,
            if (repeatsX) primitive.repeatX else region.u1,
            if (repeatsY) primitive.repeatY else region.v1,
        ).rotatedAboutCenter(primitive.rotationDegrees)
        if (activePathClips.isEmpty() || canSkipRotatedExactClip(safeInteriorRect, primitive)) {
            return raw
        }
        return exactClip(raw, activePathClips)
    }

    private fun canSkipRotatedExactClip(
        safeInteriorRect: Rectangle?,
        primitive: DrawCommand.Texture,
    ): Boolean {
        if (primitive.rotationDegrees == 0f) {
            return canSkipExactClip(safeInteriorRect, primitive.x, primitive.y, primitive.w, primitive.h)
        }
        val radians = primitive.rotationDegrees * (PI / 180.0).toFloat()
        val cosA = abs(cos(radians))
        val sinA = abs(sin(radians))
        val aabbW = primitive.w * cosA + primitive.h * sinA
        val aabbH = primitive.w * sinA + primitive.h * cosA
        val cx = primitive.x + primitive.w * 0.5f
        val cy = primitive.y + primitive.h * 0.5f
        return canSkipExactClip(safeInteriorRect, cx - aabbW * 0.5f, cy - aabbH * 0.5f, aabbW, aabbH)
    }

    private fun stageCoalescedTextureRun(
        chunk: List<StagedTextureSlice>,
        pool: DynamicRunArrayPool? = null,
    ): TexturedDrawRun {
        val head = chunk.first()
        var totalVertices = 0
        var totalIndices = 0
        for (i in chunk.indices) {
            val slice = chunk[i]
            totalVertices += slice.vertexCount
            totalIndices += slice.indexCount
        }
        val buffers = pool?.take(totalVertices * VertexFormats2D.TEXTURE_FLOATS_PER_VERTEX, totalIndices)
        val vertices = buffers?.vertices ?: FloatArray(totalVertices * VertexFormats2D.TEXTURE_FLOATS_PER_VERTEX)
        val indices = buffers?.indices ?: IntArray(totalIndices)
        var vertexCursor = 0
        var indexCursor = 0
        var vertexOffset = 0
        for (i in chunk.indices) {
            val slice = chunk[i]
            writeTextureSlice(slice, vertices, indices, vertexCursor, indexCursor, vertexOffset)
            vertexCursor += slice.vertexCount * VertexFormats2D.TEXTURE_FLOATS_PER_VERTEX
            indexCursor += slice.indexCount
            vertexOffset += slice.vertexCount
        }
        return TexturedDrawRun(head.material, vertices, indices, head.blendMode, head.premultiplied)
    }

    @Suppress("LongParameterList")
    private fun writeTextureSlice(
        slice: StagedTextureSlice,
        vertices: FloatArray,
        indices: IntArray,
        vertexStart: Int,
        indexStart: Int,
        vertexOffset: Int,
    ) {
        val region = slice.region
        val spanU = if (slice.repeatX) region.u1 - region.u0 else 0f
        val spanV = if (slice.repeatY) region.v1 - region.v0 else 0f
        val fadeGrid = slice.edgeFadeGrid
        val mesh = slice.mesh
        when {
            fadeGrid != null -> fadeGrid.writeTo(
                primitive = requireNotNull(slice.quad),
                region = region,
                repeatX = slice.repeatX,
                repeatY = slice.repeatY,
                baseColor = slice.color,
                transform = slice.transform,
                vertices = vertices,
                indices = indices,
                vertexStart = vertexStart,
                indexStart = indexStart,
                vertexOffset = vertexOffset,
                spanU = spanU,
                spanV = spanV,
            )
            mesh == null -> writeFastQuadSlice(slice, vertices, indices, vertexStart, indexStart, vertexOffset, spanU, spanV)
            else -> writeClippedTextureSlice(slice, mesh, vertices, indices, vertexStart, indexStart, vertexOffset, spanU, spanV)
        }
    }

    @Suppress("LongParameterList")
    private fun writeClippedTextureSlice(
        slice: StagedTextureSlice,
        mesh: TexturedTriangleMesh,
        vertices: FloatArray,
        indices: IntArray,
        vertexStart: Int,
        indexStart: Int,
        vertexOffset: Int,
        spanU: Float,
        spanV: Float,
    ) {
        val region = slice.region
        var vCursor = vertexStart
        for (vertex in mesh.vertices) {
            val vColor = fadedClippedVertexColor(slice, vertex.position.x, vertex.position.y)
            writeTextureVertex(
                vertices, vCursor, vertex.position.x, vertex.position.y, vertex.u, vertex.v,
                region.u0, region.v0, spanU, spanV, vColor, slice.transform,
            )
            vCursor += VertexFormats2D.TEXTURE_FLOATS_PER_VERTEX
        }
        var iCursor = indexStart
        for (index in mesh.indices) {
            indices[iCursor] = vertexOffset + index
            iCursor += 1
        }
    }

    private fun fadedClippedVertexColor(slice: StagedTextureSlice, vx: Float, vy: Float): Color {
        val fade = slice.edgeFade
        val quad = slice.quad
        val canFade = fade != null && quad != null && quad.w > 0f && quad.h > 0f
        val factor = if (canFade) {
            fade.alphaAt(((vx - quad.x) / quad.w).coerceIn(0f, 1f), ((vy - quad.y) / quad.h).coerceIn(0f, 1f))
        } else {
            1f
        }
        return if (factor >= 1f) slice.color else slice.color.withAlpha(slice.color.a * factor)
    }

    @Suppress("LongParameterList")
    private fun writeFastQuadSlice(
        slice: StagedTextureSlice,
        vertices: FloatArray,
        indices: IntArray,
        vertexStart: Int,
        indexStart: Int,
        vertexOffset: Int,
        spanU: Float,
        spanV: Float,
    ) {
        val p = requireNotNull(slice.quad)
        val region = slice.region
        val u0 = if (slice.repeatX) 0f else region.u0
        val v0 = if (slice.repeatY) 0f else region.v0
        val u1 = if (slice.repeatX) p.repeatX else region.u1
        val v1 = if (slice.repeatY) p.repeatY else region.v1
        val x0 = p.x
        val y0 = p.y
        val x1 = x0 + p.w
        val y1 = y0 + p.h
        val stride = VertexFormats2D.TEXTURE_FLOATS_PER_VERTEX
        writeTextureVertex(vertices, vertexStart, x0, y0, u0, v0, region.u0, region.v0, spanU, spanV, slice.color, slice.transform)
        writeTextureVertex(vertices, vertexStart + stride, x1, y0, u1, v0, region.u0, region.v0, spanU, spanV, slice.color, slice.transform)
        writeTextureVertex(vertices, vertexStart + stride * 2, x1, y1, u1, v1, region.u0, region.v0, spanU, spanV, slice.color, slice.transform)
        writeTextureVertex(vertices, vertexStart + stride * 3, x0, y1, u0, v1, region.u0, region.v0, spanU, spanV, slice.color, slice.transform)
        indices[indexStart] = vertexOffset
        indices[indexStart + 1] = vertexOffset + 1
        indices[indexStart + 2] = vertexOffset + 2
        indices[indexStart + 3] = vertexOffset + 2
        indices[indexStart + 4] = vertexOffset + 3
        indices[indexStart + 5] = vertexOffset
    }

    /** Generates a textured quad mesh for a rectangle at ([x], [y], [w], [h]) with UV bounds. */
    fun texturedQuadMesh(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        u0: Float = 0f,
        v0: Float = 0f,
        u1: Float = 1f,
        v1: Float = 1f,
    ): TexturedTriangleMesh = TexturedTriangleMesh(
        vertices = listOf(
            TexturedVertex(DrawPoint(x, y), u0, v0),
            TexturedVertex(DrawPoint(x + w, y), u1, v0),
            TexturedVertex(DrawPoint(x + w, y + h), u1, v1),
            TexturedVertex(DrawPoint(x, y + h), u0, v1),
        ),
        indices = intArrayOf(0, 1, 2, 2, 3, 0),
    )

    private fun TexturedTriangleMesh.rotatedAboutCenter(degrees: Float): TexturedTriangleMesh {
        if (degrees == 0f) return this
        val centerX = vertices.sumOf { it.position.x.toDouble() }.toFloat() / vertices.size
        val centerY = vertices.sumOf { it.position.y.toDouble() }.toFloat() / vertices.size
        val radians = degrees * (PI / 180.0).toFloat()
        val cosine = cos(radians)
        val sine = sin(radians)
        return copy(
            vertices = vertices.map { vertex ->
                val x = vertex.position.x - centerX
                val y = vertex.position.y - centerY
                vertex.copy(
                    position = DrawPoint(
                        x = centerX + x * cosine - y * sine,
                        y = centerY + x * sine + y * cosine,
                    ),
                )
            },
        )
    }

    /** Lowers a textured triangle [mesh] into vertex and index buffers. */
    fun texturedGeometryBuffers(
        mesh: TexturedTriangleMesh,
        color: Color,
        transform: DrawTransform? = null,
    ): Pair<FloatArray, IntArray> {
        val vertices = FloatArray(mesh.vertices.size * VertexFormats2D.GLYPH_FLOATS_PER_VERTEX)
        var offset = 0
        mesh.vertices.forEach { vertex ->
            writeGlyphVertex(vertices, offset, vertex.position.x, vertex.position.y, vertex.u, vertex.v, color, transform)
            offset += VertexFormats2D.GLYPH_FLOATS_PER_VERTEX
        }
        return vertices to mesh.indices
    }

    private fun chunkColoredTriangleMeshes(
        runs: MutableList<StagedDrawRun>,
        geometries: List<Pair<TriangleMesh, Color>>,
        maxQuads: Int,
        pool: DynamicRunArrayPool? = null,
    ) {
        val maxVertices = maxQuads * VertexFormats2D.VERTICES_PER_QUAD
        val maxIndices = maxQuads * VertexFormats2D.INDICES_PER_QUAD
        var chunk = mutableListOf<Pair<TriangleMesh, Color>>()
        var chunkVertices = 0
        var chunkIndices = 0

        fun flushChunk() {
            if (chunk.isEmpty()) return
            runs += stageColoredTriangleMeshesToRun(chunk, pool)
            chunk = mutableListOf()
            chunkVertices = 0
            chunkIndices = 0
        }

        for (pair in geometries) {
            val vertexCount = pair.first.points.size
            val indexCount = pair.first.indices.size
            if (chunk.isNotEmpty() && (chunkVertices + vertexCount > maxVertices || chunkIndices + indexCount > maxIndices)) {
                flushChunk()
            }
            chunk += pair
            chunkVertices += vertexCount
            chunkIndices += indexCount
        }
        flushChunk()
    }

    private fun chunkColoredVertexTriangleMeshes(
        runs: MutableList<StagedDrawRun>,
        meshes: List<ColoredTriangleMesh>,
        maxQuads: Int,
        pool: DynamicRunArrayPool? = null,
    ) {
        val maxVertices = maxQuads * VertexFormats2D.VERTICES_PER_QUAD
        val maxIndices = maxQuads * VertexFormats2D.INDICES_PER_QUAD
        var chunk = mutableListOf<ColoredTriangleMesh>()
        var chunkVertices = 0
        var chunkIndices = 0

        fun flushChunk() {
            if (chunk.isEmpty()) return
            runs += stageColoredVertexTriangleMeshesToRun(chunk, pool)
            chunk = mutableListOf()
            chunkVertices = 0
            chunkIndices = 0
        }

        // Not split: a single tessellated shape becomes its own run, for the reason
        // chunkPlacedMeshes gives -- the buffer grows to fit it.
        for (m in meshes) {
            val vertexCount = m.vertices.size
            val indexCount = m.indices.size
            if (chunk.isNotEmpty() && (chunkVertices + vertexCount > maxVertices || chunkIndices + indexCount > maxIndices)) {
                flushChunk()
            }
            chunk += m
            chunkVertices += vertexCount
            chunkIndices += indexCount
        }
        flushChunk()
    }

    private fun chunkTexturedTriangleMeshes(
        runs: MutableList<StagedDrawRun>,
        geometries: List<Pair<TexturedTriangleMesh, Color>>,
        maxQuads: Int,
        font: UiFont?,
        pool: DynamicRunArrayPool? = null,
    ) {
        val maxVertices = maxQuads * VertexFormats2D.VERTICES_PER_QUAD
        val maxIndices = maxQuads * VertexFormats2D.INDICES_PER_QUAD
        var chunk = mutableListOf<Pair<TexturedTriangleMesh, Color>>()
        var chunkVertices = 0
        var chunkIndices = 0

        fun flushChunk() {
            if (chunk.isEmpty()) return
            runs += stageTexturedTriangleMeshesToRun(chunk, font, pool)
            chunk = mutableListOf()
            chunkVertices = 0
            chunkIndices = 0
        }

        for (pair in geometries) {
            val vertexCount = pair.first.vertices.size
            val indexCount = pair.first.indices.size
            if (chunk.isNotEmpty() && (chunkVertices + vertexCount > maxVertices || chunkIndices + indexCount > maxIndices)) {
                flushChunk()
            }
            chunk += pair
            chunkVertices += vertexCount
            chunkIndices += indexCount
        }
        flushChunk()
    }

    private fun stageColoredTriangleMeshesToRun(
        geometries: List<Pair<TriangleMesh, Color>>,
        pool: DynamicRunArrayPool? = null,
    ): StagedDrawRun.QuadRun {
        val totalVertices = geometries.sumOf { it.first.points.size }
        val totalIndices = geometries.sumOf { it.first.indices.size }
        val buffers = pool?.take(totalVertices * VertexFormats2D.FLOATS_PER_VERTEX, totalIndices)
        val vertices = buffers?.vertices ?: FloatArray(totalVertices * VertexFormats2D.FLOATS_PER_VERTEX)
        val indices = buffers?.indices ?: IntArray(totalIndices)
        var vertexCursor = 0
        var indexCursor = 0
        var vertexOffset = 0

        geometries.forEach { (triangleMesh, color) ->
            triangleMesh.points.forEach { point ->
                writeVertex(vertices, vertexCursor, point.x, point.y, color)
                vertexCursor += VertexFormats2D.FLOATS_PER_VERTEX
            }
            triangleMesh.indices.forEach { index ->
                indices[indexCursor] = vertexOffset + index
                indexCursor += 1
            }
            vertexOffset += triangleMesh.points.size
        }
        return StagedDrawRun.QuadRun(vertices, indices)
    }

    private fun stageColoredVertexTriangleMeshesToRun(
        meshes: List<ColoredTriangleMesh>,
        pool: DynamicRunArrayPool? = null,
    ): StagedDrawRun.QuadRun {
        val totalVertices = meshes.sumOf { it.vertices.size }
        val totalIndices = meshes.sumOf { it.indices.size }
        val buffers = pool?.take(totalVertices * VertexFormats2D.FLOATS_PER_VERTEX, totalIndices)
        val vertices = buffers?.vertices ?: FloatArray(totalVertices * VertexFormats2D.FLOATS_PER_VERTEX)
        val indices = buffers?.indices ?: IntArray(totalIndices)
        var vertexCursor = 0
        var indexCursor = 0
        var vertexOffset = 0

        meshes.forEach { triangleMesh ->
            triangleMesh.vertices.forEach { vertex ->
                writeVertex(vertices, vertexCursor, vertex.position.x, vertex.position.y, vertex.color)
                vertexCursor += VertexFormats2D.FLOATS_PER_VERTEX
            }
            triangleMesh.indices.forEach { index ->
                indices[indexCursor] = vertexOffset + index
                indexCursor += 1
            }
            vertexOffset += triangleMesh.vertices.size
        }
        return StagedDrawRun.QuadRun(vertices, indices)
    }

    private fun stageTexturedTriangleMeshesToRun(
        geometries: List<Pair<TexturedTriangleMesh, Color>>,
        font: UiFont?,
        pool: DynamicRunArrayPool? = null,
    ): StagedDrawRun.GlyphRun {
        val totalVertices = geometries.sumOf { it.first.vertices.size }
        val totalIndices = geometries.sumOf { it.first.indices.size }
        val buffers = pool?.take(totalVertices * VertexFormats2D.GLYPH_FLOATS_PER_VERTEX, totalIndices)
        val vertices = buffers?.vertices ?: FloatArray(totalVertices * VertexFormats2D.GLYPH_FLOATS_PER_VERTEX)
        val indices = buffers?.indices ?: IntArray(totalIndices)
        var vertexCursor = 0
        var indexCursor = 0
        var vertexOffset = 0

        geometries.forEach { (triangleMesh, color) ->
            triangleMesh.vertices.forEach { vertex ->
                writeGlyphVertex(vertices, vertexCursor, vertex.position.x, vertex.position.y, vertex.u, vertex.v, color)
                vertexCursor += VertexFormats2D.GLYPH_FLOATS_PER_VERTEX
            }
            triangleMesh.indices.forEach { index ->
                indices[indexCursor] = vertexOffset + index
                indexCursor += 1
            }
            vertexOffset += triangleMesh.vertices.size
        }
        return StagedDrawRun.GlyphRun(vertices, indices, font)
    }
}

private class StagedTextureSlice(
    val material: Any,
    val blendMode: BlendMode,
    val premultiplied: Boolean,
    val mesh: TexturedTriangleMesh?,
    val quad: DrawCommand.Texture?,
    val color: Color,
    val transform: DrawTransform?,
    val region: TextureRegion,
    val repeatX: Boolean,
    val repeatY: Boolean,
    val edgeFade: EdgeFade? = null,
    val edgeFadeGrid: EdgeFadeGrid? = null,
) {
    val vertexCount: Int get() = edgeFadeGrid?.vertexCount ?: mesh?.vertices?.size ?: VertexFormats2D.VERTICES_PER_QUAD
    val indexCount: Int get() = edgeFadeGrid?.indexCount ?: mesh?.indices?.size ?: VertexFormats2D.INDICES_PER_QUAD

    fun matchesBatchState(other: StagedTextureSlice): Boolean =
        material === other.material &&
            blendMode == other.blendMode &&
            premultiplied == other.premultiplied
}

private const val DEFAULT_MAX_TEXTURE_QUADS_PER_RUN = 1024

typealias UiRunCoalescer = DrawRunCoalescer
