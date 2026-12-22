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
        recorder.record(session.frame(), repeat = 6)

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

    private companion object {
        const val WIDTH = 960
        const val HEIGHT = 560
    }
}
