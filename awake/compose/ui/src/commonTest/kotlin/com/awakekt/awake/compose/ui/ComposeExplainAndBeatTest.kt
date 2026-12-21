/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.ui

import com.awakekt.awake.compose.runtime.CompositionTelemetry
import com.awakekt.awake.compose.runtime.PhaseReadCause
import com.awakekt.awake.compose.runtime.SnapshotMutableState
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.getValue
import com.awakekt.awake.compose.runtime.labeledStateOf
import com.awakekt.awake.compose.runtime.setValue
import com.awakekt.awake.compose.ui.platform.BeatAccumulator
import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.compose.ui.platform.LocalUiBeat
import com.awakekt.awake.compose.ui.platform.UiBeat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ComposeExplainAndBeatTest {
    private class SampleHud {
        var chrome by labeledStateOf(0f)
        var notices by labeledStateOf(0, owner = "Hud")
    }

    @Test
    fun explainCompositionAndTelemetryAttributeExactStateLabels() {
        val hud = SampleHud()
        val telemetry = CompositionTelemetry()
        val host = ComposeHost().apply {
            skipUnchangedComposition = true
            explainComposition = true
            this.telemetry = telemetry
        }
        val input = FrameInput(viewportWidth = 320, viewportHeight = 200, deltaSeconds = 0.016f)
        var seenBeat: UiBeat? = null
        val content: context(com.awakekt.awake.compose.runtime.Composer)
        () -> Unit = {
            seenBeat = LocalUiBeat.current
            val unused = hud.chrome + hud.notices
            check(unused >= 0f)
        }

        host.frame(input, content)
        assertSame(host.uiBeat, seenBeat, "ComposeHost provides its UiBeat via LocalUiBeat")
        assertTrue(host.frameCounts.composed)

        // Idle frame skips composition and leaves composeCause cleared.
        host.frame(input, content)
        assertFalse(host.frameCounts.composed)
        assertEquals(PhaseReadCause.None, host.frameCounts.composeCause)

        // Writing labeled properties attributes each recomposition to the exact state label.
        hud.chrome = 0.5f
        host.frame(input, content)
        assertEquals(PhaseReadCause.StateWritten, host.frameCounts.composeCause)
        assertEquals("SampleHud.chrome", (host.frameCounts.composeCauseSource as? SnapshotMutableState<*>)?.label)

        hud.chrome = 0.75f
        host.frame(input, content)
        hud.notices = 1
        host.frame(input, content)
        assertEquals("Hud.notices", (host.frameCounts.composeCauseSource as? SnapshotMutableState<*>)?.label)

        val top = telemetry.topInvalidators(limit = 5).filter { it.source != "NoPass" }
        assertEquals("SampleHud.chrome", top[0].source)
        assertEquals(2L, top[0].passes)
        assertEquals("Hud.notices", top[1].source)
        assertEquals(1L, top[1].passes)
    }

    @Test
    fun uiBeatAdaptsToSlowFramesAndBeatAccumulatorCoalescesOffBeat() {
        val beat = UiBeat()
        assertEquals(UiBeat.DEFAULT_INTERVAL_SECONDS, beat.intervalSeconds)
        repeat(20) { beat.advance(0.035f) }
        assertEquals(UiBeat.SLOW_INTERVAL_SECONDS, beat.intervalSeconds, "slow frames step down to 5 Hz")
        repeat(24) { beat.advance(0.060f) }
        assertEquals(UiBeat.VERY_SLOW_INTERVAL_SECONDS, beat.intervalSeconds, "very slow frames step down to 4 Hz")

        val fastBeat = UiBeat()
        val acc = BeatAccumulator()
        // First off-beat frame initializes tick sync without spuriously flushing.
        assertEquals(0f, acc.collect(fastBeat, 0.016f), "first off-beat frame holds")
        assertEquals(0f, acc.collect(fastBeat, 0.016f), "second off-beat frame holds")
        repeat(7) { fastBeat.advance(0.016f) }
        assertEquals(0.048f, acc.collect(fastBeat, 0.016f), 1e-5f, "beat flushes accumulated delta")
        assertEquals(0f, acc.collect(fastBeat, 0.020f), "next off-beat frame holds again")
        assertEquals(0.020f, acc.flushPending(), 1e-5f, "explicit pending flush drains buffered time")
        assertEquals(0.032f, acc.collect(fastBeat, 0.032f, flushNow = true), 1e-5f, "flushNow returns immediately")
        assertEquals(0.016f, acc.collect(null, 0.016f), 1e-5f, "null beat flushes every frame")
    }
}
