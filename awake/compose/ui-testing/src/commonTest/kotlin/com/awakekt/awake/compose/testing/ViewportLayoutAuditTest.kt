/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.testing

import com.awakekt.awake.compose.foundation.ScrollState
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.Column
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.Spacer
import com.awakekt.awake.compose.foundation.layout.offset
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.foundation.verticalScroll
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.semantics.testTag
import com.awakekt.awake.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ViewportLayoutAuditTest {

    @Test
    fun cleanLayoutProducesNoFindingsAcrossStandardMatrix() {
        val findings = ViewportSizeMatrix.auditAll(
            rootTag = "screen",
            viewports = listOf(ViewportSizeMatrix.Phones.first(), ViewportSizeMatrix.Desktops.first()),
            rules = LayoutAuditRules(
                touchTargetPatterns = listOf("screen.action.*"),
                minTouchTargetPx = 40f,
                maxWideWidthFraction = 0.5f,
            ),
        ) { viewport ->
            val panelWidth = if (viewport.touch) 300.dp else 480.dp
            Column(Modifier.size(panelWidth, 240.dp).testTag("screen")) {
                Row(Modifier.size(panelWidth, 48.dp)) {
                    Spacer(Modifier.size(64.dp, 44.dp).testTag("screen.action.ok"))
                    Spacer(Modifier.size(64.dp, 44.dp).testTag("screen.action.cancel"))
                }
            }
        }
        assertTrue(findings.isEmpty(), "expected clean layout, found: $findings")
        val judgment = ViewportSizeMatrix.judge("demo", findings)
        assertTrue(judgment.isClean)
        judgment.assertClean()
    }

    @Test
    fun detectsOffScreenOverlapSmallTouchTargetAndWideCapViolations() {
        val phone = ViewportProfile(320, 200, touch = true)
        val phoneFrame = composeTestSession(phone.width, phone.height) {
            Box(Modifier.size(320.dp, 200.dp).testTag("screen")) {
                // Overlaps sibling and is too small for touch target rule.
                Spacer(Modifier.size(30.dp, 30.dp).testTag("screen.btn.a"))
                Spacer(Modifier.size(50.dp, 50.dp).testTag("screen.btn.b"))
                // Extends past right edge of the 320px viewport.
                Box(Modifier.offset(290.dp, 100.dp)) {
                    Spacer(Modifier.size(60.dp, 40.dp).testTag("screen.overflow"))
                }
            }
        }.frame()
        val phoneFindings = ViewportLayoutAudit.audit(
            frame = phoneFrame,
            viewport = phone,
            rootNode = phoneFrame.onNodeWithTag("screen").fetchSemanticsNode(),
            rules = LayoutAuditRules(touchTargetPatterns = listOf("screen.btn.*"), minTouchTargetPx = 40f),
        )
        val keys = phoneFindings.map { it.key }.toSet()
        assertTrue("off-screen screen.overflow" in keys, "missing off-screen finding: $keys")
        assertTrue("overlap screen.btn.a screen.btn.b" in keys, "missing overlap finding: $keys")
        assertTrue("touch-target screen.btn.a" in keys, "missing touch-target finding: $keys")

        val desktop = ViewportProfile(1280, 720, touch = false)
        val desktopFrame = composeTestSession(desktop.width, desktop.height) {
            Box(Modifier.size(900.dp, 400.dp).testTag("wide-panel"))
        }.frame()
        val wideFindings = ViewportLayoutAudit.audit(
            frame = desktopFrame,
            viewport = desktop,
            rootNode = desktopFrame.onNodeWithTag("wide-panel").fetchSemanticsNode(),
            rules = LayoutAuditRules(maxWideWidthFraction = 0.5f),
        )
        assertEquals(listOf("wide wide-panel"), wideFindings.map { it.key })
    }

    @Test
    fun scrolledOutRowsInsideClippedViewportAreNotFlaggedOffScreen() {
        val viewport = ViewportProfile(200, 120, touch = false)
        val scroll = ScrollState()
        val frame = composeTestSession(viewport.width, viewport.height) {
            Column(Modifier.size(200.dp, 100.dp).testTag("list").verticalScroll(scroll)) {
                repeat(6) { index ->
                    Spacer(Modifier.size(200.dp, 50.dp).testTag("list.row.$index"))
                }
            }
        }.frame()
        val findings = ViewportLayoutAudit.audit(
            frame = frame,
            viewport = viewport,
            rootNode = frame.onNodeWithTag("list").fetchSemanticsNode(),
        )
        assertTrue(findings.isEmpty(), "clipped scroll rows must not report off-screen: $findings")
    }

    @Test
    fun baselineJudgeEnforcesShrinkingOnlyBaselinesWithWildcards() {
        val phone = ViewportProfile(640, 360, touch = true)
        val desktop = ViewportProfile(1280, 720, touch = false)
        val baseline = LayoutAuditBaseline.parse(
            """
            # Known issues waiting for fixes
            shop * touch-target shop.tab.*
            shop 1280x720 wide shop
            other 640x360 off-screen other.footer
            """.trimIndent(),
        )
        val activeFindings = listOf(
            phone to LayoutAuditFinding("touch-target shop.tab.items", "30x30 under 40"),
            desktop to LayoutAuditFinding("wide shop", "900 over 640"),
        )
        val clean = ViewportSizeMatrix.judge("shop", activeFindings, baseline)
        assertTrue(clean.isClean)
        clean.assertClean()

        // A new unbaselined break fails.
        val withRegression = activeFindings + (phone to LayoutAuditFinding("overlap shop.a shop.b", "a covers b"))
        val regressed = ViewportSizeMatrix.judge("shop", withRegression, baseline)
        assertFalse(regressed.isClean)
        assertEquals(1, regressed.unexpected.size)
        assertFailsWith<AssertionError> { regressed.assertClean() }

        // A fixed baseline entry fails until removed from the baseline.
        val afterFix = listOf(phone to LayoutAuditFinding("touch-target shop.tab.items", "30x30 under 40"))
        val stale = ViewportSizeMatrix.judge("shop", afterFix, baseline)
        assertFalse(stale.isClean)
        assertEquals(listOf("shop 1280x720 wide shop"), stale.resolved)
        assertFailsWith<AssertionError> { stale.assertClean() }
    }

    @Test
    fun presetMatrixContainsExpectedSixteenProfiles() {
        assertEquals(5, ViewportSizeMatrix.Phones.size)
        assertEquals(8, ViewportSizeMatrix.Tablets.size)
        assertEquals(3, ViewportSizeMatrix.Desktops.size)
        assertEquals(16, ViewportSizeMatrix.All.size)
    }
}
