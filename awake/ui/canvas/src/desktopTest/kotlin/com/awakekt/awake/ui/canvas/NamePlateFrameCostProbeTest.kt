/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.canvas

import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a crowd of name plates costs a frame: planning 100 of them, ranked under a limit, allocates
 * nothing once warm, and the whole canvas frame's time and bytes are printed and gated (#1062, #1512).
 *
 * Desktop-only: `currentThreadAllocatedBytes` has no wasm or Native equivalent.
 */
class NamePlateFrameCostProbeTest {
    private val plates = List(PLATES) { index ->
        CanvasItem(
            index + 1,
            CanvasElement().apply {
                kind = CanvasElementKind.Text
                text = "Player $index"
                fontSize = 12f
                width = 70f
                height = 16f
                anchor = CanvasAnchor.BottomCenter
                follow = "player-$index"
                followRules = CanvasFollowRules(
                    scale = CanvasCurve(listOf(CanvasCurvePoint(5f, 1.5f), CanvasCurvePoint(60f, 0.6f))),
                    fade = CanvasCurve(listOf(CanvasCurvePoint(40f, 1f), CanvasCurvePoint(70f, 0f))),
                )
            },
        )
    }

    /** Each player somewhere on a 1280 by 720 frame, drifting a little each frame; projections are made once. */
    private class Crowd(private val total: Int = PLATES, private val offscreenFrom: Int = total) : CanvasResolver {
        val points = HashMap<String, CanvasProjection>()
        var frame = 0

        fun move() {
            frame++
            for (i in 0 until total) {
                val x = if (i >= offscreenFrom) -500f else 40f + (i % 20) * 60f + (frame % 10) * 0.05f
                val y = 80f + (i / 20) * 120f
                points["player-$i"] = CanvasProjection(x, y, distance = 5f + i * 0.6f)
            }
        }

        override fun project(target: String, offset: Vec3f): CanvasProjection? = points[target]
    }

    @Test
    fun planningAHundredPlatesAllocatesNothingPerFrame() {
        val crowd = Crowd().apply { move() }
        val tree = CanvasTree(plates, showTouchControls = false, images = emptyMap(), resolver = crowd)
        val limits = listOf(CanvasFollowLimit(max = 60, rankBy = CanvasFollowRank.Distance))
        repeat(WARMUP_FRAMES) { tree.planFollowers(1280f, 720f, 1f, limits) }

        assertAllocatesNothing(readAllocation(MEASURED_FRAMES) { repeat(MEASURED_FRAMES) { tree.planFollowers(1280f, 720f, 1f, limits) } }, "a planned frame")
    }

    @Test
    fun printsTheWholeCanvasFrameForAHundredPlates() {
        val crowd = Crowd()
        val host = ComposeHost()
        fun frame() {
            crowd.move()
            host.frame(FrameInput(1280, 720)) { CanvasOverlay(plates, resolver = crowd) }
        }
        repeat(WARMUP_FRAMES) { frame() }

        // The resolver's projections are the host's, made here per frame; they are counted too.
        val start = allocated()
        val began = System.nanoTime()
        repeat(MEASURED_FRAMES) { frame() }
        val elapsedMs = (System.nanoTime() - began) / 1e6
        val bytesPerFrame = (allocated() - start) / MEASURED_FRAMES

        println(
            "NamePlateFrameCost: $PLATES plates, $bytesPerFrame bytes and " +
                "${"%.3f".format(elapsedMs / MEASURED_FRAMES)} ms per frame over $MEASURED_FRAMES frames (${"%.1f".format(elapsedMs)} ms in all)",
        )
        assertTrue(
            bytesPerFrame <= WHOLE_FRAME_CEILING_BYTES,
            "NamePlateFrameCost allocated $bytesPerFrame B/frame (ceiling $WHOLE_FRAME_CEILING_BYTES B/frame)",
        )
    }

    @Test
    fun movingAndOffscreenPlatesOnASkippingHostComposeAndMeasureNothing() {
        val total = PLATES + HIDDEN_PLATES
        val mixed = List(total) { index ->
            CanvasItem(
                index + 1,
                CanvasElement().apply {
                    kind = CanvasElementKind.Text
                    text = "Player $index"
                    fontSize = 12f
                    width = 70f
                    height = 16f
                    anchor = CanvasAnchor.BottomCenter
                    follow = "player-$index"
                    followRules = CanvasFollowRules(
                        scale = CanvasCurve(listOf(CanvasCurvePoint(5f, 1.5f), CanvasCurvePoint(60f, 0.6f))),
                        fade = CanvasCurve(listOf(CanvasCurvePoint(40f, 1f), CanvasCurvePoint(70f, 0f))),
                    )
                },
            )
        }
        val crowd = Crowd(total = total, offscreenFrom = PLATES)
        val host = ComposeHost().apply {
            skipUnchangedComposition = true
            skipUnchangedMeasure = true
            retainUnchangedDraw = true
        }
        fun frame() {
            crowd.move()
            host.frame(FrameInput(1280, 720)) { CanvasOverlay(mixed, resolver = crowd) }
        }
        repeat(WARMUP_FRAMES) { frame() }

        var composedOrMeasured = 0
        val start = allocated()
        val began = System.nanoTime()
        repeat(MEASURED_FRAMES) {
            frame()
            if (host.frameCounts.composed || host.frameCounts.measured) composedOrMeasured++
        }
        val elapsedMs = (System.nanoTime() - began) / 1e6
        val bytesPerFrame = (allocated() - start) / MEASURED_FRAMES

        println(
            "NamePlateFrameCost (skip+retain): $PLATES moving + $HIDDEN_PLATES offscreen plates, " +
                "$bytesPerFrame bytes and ${"%.3f".format(elapsedMs / MEASURED_FRAMES)} ms per frame, " +
                "composedOrMeasured=$composedOrMeasured/$MEASURED_FRAMES",
        )
        assertEquals(0, composedOrMeasured, "moving and offscreen plates must neither compose nor measure")
        assertTrue(
            bytesPerFrame <= SKIPPING_FRAME_CEILING_BYTES,
            "skip+retain moving plates allocated $bytesPerFrame B/frame (ceiling $SKIPPING_FRAME_CEILING_BYTES B/frame)",
        )
    }

    private val threadBean = ManagementFactory.getThreadMXBean() as ThreadMXBean
    private fun allocated(): Long = threadBean.currentThreadAllocatedBytes

    private companion object {
        const val PLATES = 100
        const val HIDDEN_PLATES = 40
        const val WARMUP_FRAMES = 200
        const val MEASURED_FRAMES = 300

        // Wave 1 baseline was 324,640 B/frame (3.322 ms/frame); post-Wave 2 steady-state is ~70.6 KB/frame
        // (dominated by ~900 non-retained glyph primitives + 100 harness CanvasProjections).
        const val WHOLE_FRAME_CEILING_BYTES = 90_000L

        // On a skipping + retaining host, composition and measure do not run at all (~5-12 KB/frame
        // including 140 harness CanvasProjections + moved semantics nodes).
        const val SKIPPING_FRAME_CEILING_BYTES = 24_000L
    }
}
