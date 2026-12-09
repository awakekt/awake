/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.foundation

import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.ColumnMeasurePolicy
import com.awakekt.awake.compose.foundation.layout.offset
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.foundation.style.Style
import com.awakekt.awake.compose.foundation.style.StyleState
import com.awakekt.awake.compose.foundation.style.styleable
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.layout.LayoutComposition
import com.awakekt.awake.compose.ui.node.LayoutNode
import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.compose.ui.semantics.SemanticsProperties
import com.awakekt.awake.compose.ui.semantics.testTag
import com.awakekt.awake.compose.ui.unit.IntOffset
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies the retained style-semantics and leaf-semantics optimizations (#1512):
 * - `Modifier.styleable` preserves exact `ContentPadding`, `BorderWidth`, and `CornerRadius`
 *   semantics across zero, non-zero, and dynamically updated values without rebuilding
 *   `SemanticsConfiguration` on steady-state recompositions.
 * - `SemanticsTreeBuilder` reuses `emptyList()` for moving leaf nodes with zero stale semantics.
 */
class StyleableAllocationTest {
    @Test
    fun styleSemanticsPreservesZeroAndDynamicMetricsWithoutChurn() {
        var paddingH = 0f
        var paddingV = 0f
        var border = 0f
        var radius = 0f
        val host = ComposeHost().apply {
            verifySkippedCompositions = true
        }

        fun runFrame() = host.frame(FrameInput(200, 100)) {
            val style = Style {
                background(Color(0.2f, 0.3f, 0.4f, 1f))
                if (paddingH > 0f || paddingV > 0f) contentPadding(paddingH.dp, paddingV.dp)
                if (border > 0f) border(border.dp, Color.White)
                if (radius > 0f) cornerRadius(radius.dp)
            }
            Box(Modifier.size(80.dp, 32.dp).styleable(StyleState.Default, style).testTag("styled"))
        }

        val zeroFirst = runFrame().semantics.single { it.testTag == "styled" }
        assertEquals(0f to 0f, zeroFirst.config[SemanticsProperties.ContentPadding])
        assertEquals(0f, zeroFirst.config[SemanticsProperties.BorderWidth])
        assertEquals(0f, zeroFirst.config[SemanticsProperties.CornerRadius])

        // Dynamic change from zero -> non-zero must publish updated semantics immediately.
        paddingH = 12f
        paddingV = 6f
        border = 2f
        radius = 8f
        val updated = runFrame().semantics.single { it.testTag == "styled" }
        assertEquals(12f to 6f, updated.config[SemanticsProperties.ContentPadding])
        assertEquals(2f, updated.config[SemanticsProperties.BorderWidth])
        assertEquals(8f, updated.config[SemanticsProperties.CornerRadius])

        // Steady-state recomposition with identical non-zero metrics must reuse the same SemanticsConfiguration.
        val repeated = runFrame().semantics.single { it.testTag == "styled" }
        assertEquals(12f to 6f, repeated.config[SemanticsProperties.ContentPadding])
        assertEquals(2f, repeated.config[SemanticsProperties.BorderWidth])
        assertEquals(8f, repeated.config[SemanticsProperties.CornerRadius])
        assertEquals(0, host.staleSemantics)
        host.dispose()
    }

    @Test
    fun movingLeafSemanticsNodesReuseEmptyChildrenListWithZeroStaleSemantics() {
        var shift = 0
        val host = ComposeHost().apply {
            skipUnchangedComposition = true
            skipUnchangedMeasure = true
            retainUnchangedDraw = true
            verifySkippedCompositions = true
        }

        fun frame() = host.frame(FrameInput(400, 200)) {
            Box(Modifier.size(400.dp, 200.dp)) {
                for (i in 0 until LEAVES) {
                    Box(Modifier.offset { IntOffset(shift + i * 12, i * 4) }) {
                        Box(Modifier.size(10.dp, 10.dp).testTag("leaf-$i"))
                    }
                }
            }
        }

        repeat(5) { frame() }
        for (step in 1..20) {
            shift = step * 3
            val out = frame()
            assertEquals(LEAVES, out.semantics.size)
            val first = assertNotNull(out.semantics.firstOrNull { it.testTag == "leaf-0" })
            assertEquals(shift, first.x)
            assertSame(emptyList(), first.children, "leaf semantics node should reuse emptyList()")
        }
        assertEquals(0, host.staleSemantics)
        assertEquals(0, host.staleSkips)
        host.dispose()
    }

    @Test
    fun plainStyleableRecompositionStaysWithinTightAllocationCeiling() {
        val style = Style {
            background(Color(0.2f, 0.25f, 0.3f, 1f))
        }
        val base = Modifier.size(64.dp, 24.dp)
        val root = LayoutNode(ColumnMeasurePolicy())
        val composition = LayoutComposition(root)
        repeat(WARMUP) {
            composition.compose {
                for (i in 0 until NODES) {
                    Box(base.styleable(StyleState.Default, style))
                }
            }
        }
        val perPass = readAllocation(MEASURED) {
            repeat(MEASURED) {
                composition.compose {
                    for (i in 0 until NODES) {
                        Box(base.styleable(StyleState.Default, style))
                    }
                }
            }
        }.perUnit
        println("StyleableAllocationTest ($NODES nodes): $perPass B/pass")
        // Previously ~550+ B/node (~8.8 KB for 16 nodes) due to RoundedCornerShape + SemanticsConfiguration + Pair + boxed Floats.
        assertTrue(perPass <= STYLEABLE_CEILING_BYTES, "styleable x$NODES allocated $perPass B/pass (ceiling $STYLEABLE_CEILING_BYTES)")
    }

    private companion object {
        const val LEAVES = 24
        const val NODES = 16
        const val WARMUP = 2_000
        const val MEASURED = 500
        const val STYLEABLE_CEILING_BYTES = 4_500L
    }
}
