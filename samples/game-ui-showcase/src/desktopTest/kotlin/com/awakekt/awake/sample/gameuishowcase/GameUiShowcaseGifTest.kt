/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.sample.gameuishowcase

import com.awakekt.awake.compose.testing.ComposeComponentFrame
import com.awakekt.awake.compose.testing.ComposeTestSession
import com.awakekt.awake.compose.testing.captureImage
import com.awakekt.awake.compose.testing.composeTestSession
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.sample.gameuishowcase.ui.GameUiShowcaseApp
import com.awakekt.awake.sample.gameuishowcase.ui.GameUiShowcaseState
import com.awakekt.awake.sample.gameuishowcase.ui.ShowcaseSkinPreset
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Headless test verifying live reskinning and interactive behavior across all five
 * [ShowcaseSkinPreset]s in [GameUiShowcaseApp].
 *
 * Pass `-DAWAKE_CAPTURE_SKIN_SHOWCASE_DIR=<dir>` to rasterize the actual Compose frames into PNGs
 * for animated GIF evidence (zero files written on normal test runs).
 */
class GameUiShowcaseGifTest {

    private class Recorder(private val captureDir: File?) {
        private val framesDir = captureDir?.let { File(it, "frames").apply { mkdirs() } }
        private var frameIndex = 0

        fun record(frame: ComposeComponentFrame, repeat: Int = 1) {
            val dir = framesDir ?: return
            repeat(repeat) {
                val out = File(dir, "frame-${frameIndex.toString().padStart(4, '0')}.png")
                frame.captureImage(out, WIDTH, HEIGHT)
                frameIndex++
            }
        }

        fun still(name: String, frame: ComposeComponentFrame) {
            val dir = captureDir ?: return
            frame.captureImage(File(dir, "$name.png"), WIDTH, HEIGHT)
        }
    }

    @Test
    fun cyclesAllFiveSkinsAndInteractionsCleanly() {
        val captureDir = System.getProperty("AWAKE_CAPTURE_SKIN_SHOWCASE_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
        val recorder = Recorder(captureDir)
        val state = GameUiShowcaseState(ShowcaseSkinPreset.DefaultDark)
        val session = composeTestSession(WIDTH, HEIGHT) { GameUiShowcaseApp(state) }

        verifyDefaultSkins(session, state, recorder)
        verifyProceduralSkins(session, state, recorder)
        verifyRetroNineSliceAndDialog(session, state, recorder)
    }

    private fun verifyDefaultSkins(session: ComposeTestSession, state: GameUiShowcaseState, recorder: Recorder) {
        val fDark = session.frame()
        assertTrue(fDark.primitives.isNotEmpty())
        recorder.still("skin-0-default-dark", fDark)
        recorder.record(fDark, repeat = 10)

        session.click("hud.damage")
        repeat(6) { recorder.record(session.frame(FrameInput(WIDTH, HEIGHT, deltaSeconds = 1f / 12f))) }
        session.click("hud.slot.2")
        assertEquals(2, state.selectedSlot.value)
        repeat(9) { recorder.record(session.frame(FrameInput(WIDTH, HEIGHT, deltaSeconds = 0.1f))) }
        swapSlots(session, state, recorder)

        session.click("skin.DefaultLight")
        val fLight = session.frame()
        assertEquals(ShowcaseSkinPreset.DefaultLight, state.preset.value)
        recorder.still("skin-1-default-light", fLight)
        recorder.record(fLight, repeat = 10)

        val controlsTab = fLight.flatSemantics().first { it.label == "Controls" }
        session.clickAt(controlsTab.x + controlsTab.width / 2, controlsTab.y + controlsTab.height / 2)
        recorder.record(session.frame(), repeat = 8)
    }

    private fun verifyProceduralSkins(session: ComposeTestSession, state: GameUiShowcaseState, recorder: Recorder) {
        session.click("skin.FantasyGold")
        val fControls = session.frame()
        assertEquals(ShowcaseSkinPreset.FantasyGold, state.preset.value)
        recorder.still("skin-controls-tab", fControls)
        recorder.record(fControls, repeat = 7)

        val browseTab = fControls.flatSemantics().first { it.label == "Browse" }
        session.clickAt(browseTab.x + browseTab.width / 2, browseTab.y + browseTab.height / 2)
        session.click("hud.heal")
        val fBronze = session.frame()
        recorder.still("skin-2-fantasy-gold", fBronze)
        recorder.record(fBronze, repeat = 10)

        session.click("skin.SciFiNeon")
        val fSteel = session.frame()
        assertEquals(ShowcaseSkinPreset.SciFiNeon, state.preset.value)
        recorder.still("skin-3-scifi-neon", fSteel)
        recorder.record(fSteel, repeat = 8)

        val winNode = fSteel.onNodeWithTag("showcase.window").fetchSemanticsNode()
        val grabX = winNode.x + 120
        val grabY = winNode.y + 16
        session.frame(FrameInput(WIDTH, HEIGHT, pointerX = grabX, pointerY = grabY, pointerDown = true, pointerPressed = true))
        for (step in 1..6) {
            recorder.record(
                session.frame(FrameInput(WIDTH, HEIGHT, pointerX = grabX - step * 4, pointerY = grabY + step * 3, pointerDown = true)),
            )
        }
        session.frame(FrameInput(WIDTH, HEIGHT, pointerX = grabX - 24, pointerY = grabY + 18, pointerReleased = true))
        recorder.record(session.frame(), repeat = 5)
        assertNotNull(state.placeStore.load("party-finder"))
        state.partyOpen.value = false
        session.frame()
        session.click("party.open")
        val restored = session.frame().onNodeWithTag("showcase.window").fetchSemanticsNode()
        assertEquals(winNode.x - 24, restored.x)
        session.click("party.resize")
        val resized = session.frame().onNodeWithTag("showcase.window").fetchSemanticsNode()
        assertTrue(resized.width != winNode.width)
        recorder.record(session.frame(), repeat = 6)
        session.click("party.reset")
        assertEquals(winNode.x, session.frame().onNodeWithTag("showcase.window").fetchSemanticsNode().x)
        recorder.record(session.frame(), repeat = 5)
    }

    private fun verifyRetroNineSliceAndDialog(session: ComposeTestSession, state: GameUiShowcaseState, recorder: Recorder) {
        state.placeStore.clear("party-finder")
        session.click("skin.RetroNineSlice")
        val fRetro = session.frame()
        assertEquals(ShowcaseSkinPreset.RetroNineSlice, state.preset.value)
        recorder.still("skin-4-retro-9slice", fRetro)
        recorder.record(fRetro, repeat = 10)

        session.click("showcase.openDialog")
        val fDialog = session.frame()
        assertNotNull(fDialog.semanticNodeWithTagOrNull("showcase.dialog"))
        recorder.still("skin-4-retro-dialog", fDialog)
        recorder.record(fDialog, repeat = 10)
    }

    private fun swapSlots(session: ComposeTestSession, state: GameUiShowcaseState, recorder: Recorder) {
        val first = session.frame().onNodeWithTag("hud.slot.0").fetchSemanticsNode()
        val from = first.x + first.width / 2
        val y = first.y + first.height / 2
        val to = from + first.width + 4
        val original = state.order.value
        session.frame(FrameInput(WIDTH, HEIGHT, pointerX = from, pointerY = y, pointerDown = true, pointerPressed = true))
        for (step in 1..6) {
            recorder.record(session.frame(FrameInput(WIDTH, HEIGHT, pointerX = from + (to - from) * step / 6, pointerY = y, pointerDown = true)))
        }
        session.frame(FrameInput(WIDTH, HEIGHT, pointerX = to, pointerY = y, pointerReleased = true))
        assertEquals(original[0], state.order.value[1])
        assertEquals(original[1], state.order.value[0])
        recorder.record(session.frame(), repeat = 5)
    }

    @Test
    fun compactAndTabletLeaveHudAccessibleUntilPartyOpens() {
        for (width in listOf(320, 390, 768)) {
            val state = GameUiShowcaseState()
            val session = composeTestSession(width, 720) { GameUiShowcaseApp(state) }
            val hud = session.frame()
            assertEquals(null, hud.semanticNodeWithTagOrNull("showcase.window"))
            val last = hud.onNodeWithTag("hud.slot.4").fetchSemanticsNode()
            assertTrue(last.x + last.width <= width)
            val path = System.getProperty("AWAKE_CAPTURE_SKIN_SHOWCASE_DIR")?.takeIf { it.isNotBlank() }
            if (path != null) hud.captureImage(File(path, "hud-$width.png"), width, 720)
            session.click("party.open")
            val party = session.frame()
            val window = party.onNodeWithTag("showcase.window").fetchSemanticsNode()
            assertTrue(window.x + window.width <= width)
            if (path != null) party.captureImage(File(path, "party-$width.png"), width, 720)
            state.filterState.setText("FROST")
            val filtered = session.frame()
            assertNotNull(filtered.semanticNodeWithTagOrNull("party.Frost Peak"))
            assertEquals(null, filtered.semanticNodeWithTagOrNull("party.Sky Citadel"))
        }
    }

    @Test
    fun cooldownExpiresAndSecondPageOpensTheSelectedParty() {
        val state = GameUiShowcaseState()
        val session = composeTestSession(WIDTH, HEIGHT) { GameUiShowcaseApp(state) }
        session.frame()
        session.click("hud.slot.1")
        val end = state.cooldownEnds.getValue(state.order.value[1])
        assertTrue(end.value > 0f)
        repeat(22) { session.frame(FrameInput(WIDTH, HEIGHT, deltaSeconds = 0.1f)) }
        assertEquals(0f, end.value)
        val next = session.frame().flatSemantics().first { it.label == "Next" }
        session.clickAt(next.x + next.width / 2, next.y + next.height / 2)
        assertEquals(1, state.page.value)
        val join = session.frame().flatSemantics().first { it.label == "Join" }
        session.clickAt(join.x + join.width / 2, join.y + join.height / 2)
        assertEquals("Amber Vale", state.party.value)
        assertNotNull(session.frame().semanticNodeWithTagOrNull("showcase.dialog"))
    }

    @Test
    fun allSkinsStayWithinHudAndPartyGeometryBudget() {
        for (preset in ShowcaseSkinPreset.entries) {
            val state = GameUiShowcaseState(preset)
            val session = composeTestSession(WIDTH, HEIGHT) { GameUiShowcaseApp(state) }
            val count = session.frame().primitives.size
            println("$preset primitives=$count")
            assertTrue(count in 1..710, "$preset drew $count primitives")
        }
    }

    private companion object {
        const val WIDTH = 960
        const val HEIGHT = 560
    }
}
