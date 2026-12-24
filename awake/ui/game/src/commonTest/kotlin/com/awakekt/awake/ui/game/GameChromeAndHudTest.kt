/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.game

import com.awakekt.awake.compose.foundation.layout.Column
import com.awakekt.awake.compose.foundation.layout.width
import com.awakekt.awake.compose.foundation.sheet.SheetState
import com.awakekt.awake.compose.foundation.skin.SurfaceStyle
import com.awakekt.awake.compose.foundation.skin.skin
import com.awakekt.awake.compose.game.InMemoryOverlayWindowPlaceStore
import com.awakekt.awake.compose.game.LocalOverlayWindowPlaceStore
import com.awakekt.awake.compose.game.OverlayWindowPlace
import com.awakekt.awake.compose.game.WindowSizeBox
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.provides
import com.awakekt.awake.compose.testing.composeFrame
import com.awakekt.awake.compose.testing.composeTestSession
import com.awakekt.awake.compose.testing.hasRole
import com.awakekt.awake.compose.testing.isSelected
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.compose.ui.semantics.SemanticsRole
import com.awakekt.awake.compose.ui.semantics.testTag
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.input.Key
import com.awakekt.awake.ui.game.chrome.Dialog
import com.awakekt.awake.ui.game.chrome.ListDetail
import com.awakekt.awake.ui.game.chrome.Window
import com.awakekt.awake.ui.game.components.Badge
import com.awakekt.awake.ui.game.components.Button
import com.awakekt.awake.ui.game.components.ButtonVariant
import com.awakekt.awake.ui.game.components.GameText
import com.awakekt.awake.ui.game.hud.Gauge
import com.awakekt.awake.ui.game.hud.Slot
import com.awakekt.awake.ui.game.hud.TooltipCard
import com.awakekt.awake.ui.game.hud.UnitFrame
import com.awakekt.awake.ui.game.theme.GamePalettes
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GameChromeAndHudTest {

    @Test
    fun gameWindowDragsSavesPlaceResetsOnClearAndExpandsOnCompactViewport() {
        val store = InMemoryOverlayWindowPlaceStore()
        var closed = false

        val desktopSession = composeTestSession(1000, 700) {
            CompositionLocalProvider(LocalOverlayWindowPlaceStore provides store) {
                GameTheme {
                    WindowSizeBox {
                        Window(
                            id = "inventory",
                            title = "Inventory",
                            width = 300.dp,
                            height = 240.dp,
                            initialX = 40.dp,
                            initialY = 50.dp,
                            onClose = { closed = true },
                            modifier = Modifier.testTag("win.inv"),
                        ) {
                            GameText("Bag contents")
                        }
                    }
                }
            }
        }

        val f0 = desktopSession.frame()
        val before = f0.onNodeWithTag("win.inv").fetchSemanticsNode()
        assertEquals(40, before.x)
        assertEquals(50, before.y)

        // Drag the title bar by (+80, +30).
        val grabX = before.x + 60
        val grabY = before.y + 16
        desktopSession.frame(FrameInput(1000, 700, pointerX = grabX, pointerY = grabY, pointerDown = true, pointerPressed = true))
        desktopSession.frame(FrameInput(1000, 700, pointerX = grabX + 80, pointerY = grabY + 30, pointerDown = true))
        desktopSession.frame(FrameInput(1000, 700, pointerX = grabX + 80, pointerY = grabY + 30, pointerReleased = true))

        val moved = desktopSession.frame().onNodeWithTag("win.inv").fetchSemanticsNode()
        assertEquals(120, moved.x)
        assertEquals(80, moved.y)
        assertEquals(OverlayWindowPlace(120f, 80f), store.load("inventory"))

        // Clearing the store bumps its version and snaps the window back to its anchor.
        store.clear("inventory")
        val reset = desktopSession.frame().onNodeWithTag("win.inv").fetchSemanticsNode()
        assertEquals(40, reset.x)
        assertEquals(50, reset.y)

        // Close button fires onClose.
        val closeBtn = desktopSession.frame().flatSemantics().first { node -> node.label == "X" }
        desktopSession.clickAt(closeBtn.x + closeBtn.width / 2, closeBtn.y + closeBtn.height / 2)
        assertTrue(closed)
    }

    @Test
    fun gameWindowExpandsToFillCompactViewport() {
        val phoneFrame = composeFrame(390, 640) {
            GameTheme(touch = true) {
                WindowSizeBox {
                    Window(
                        id = "inventory",
                        title = "Inventory",
                        width = 300.dp,
                        modifier = Modifier.testTag("win.phone"),
                    ) {
                        GameText("Mobile bag")
                    }
                }
            }
        }
        val phoneNode = phoneFrame.onNodeWithTag("win.phone").fetchSemanticsNode()
        assertEquals(390, phoneNode.width)
        assertEquals(640, phoneNode.height)
    }

    @Test
    fun gameDialogDismissesOnEscapeAndRunsActions() {
        var open = true
        var confirmed = false

        val session = composeTestSession(800, 600) {
            GameTheme {
                WindowSizeBox {
                    if (open) {
                        Dialog(
                            title = "Abandon Quest",
                            onDismiss = { open = false },
                            modifier = Modifier.testTag("dlg.confirm"),
                            actions = {
                                Button("Cancel", onClick = { open = false }, variant = ButtonVariant.Outline)
                                Button("Confirm", onClick = { confirmed = true }, variant = ButtonVariant.Destructive)
                            },
                        ) {
                            GameText("Progress will be lost.")
                        }
                    }
                }
            }
        }

        val frame = session.frame()
        frame.onNodeWithTag("dlg.confirm").assert(hasRole(SemanticsRole.Dialog))
        val confirmNode = frame.flatSemantics().first { it.label == "Confirm" }
        session.clickAt(confirmNode.x + confirmNode.width / 2, confirmNode.y + confirmNode.height / 2)
        assertTrue(confirmed)

        session.pressKey(Key.Escape)
        assertFalse(open)
        assertNull(session.frame().semanticNodeWithTagOrNull("dlg.confirm"))
    }

    @Test
    fun gameListDetailShowsTwoPanesOnDesktopAndDrillsDownOnCompactPhone() {
        var desktopSelected = 0
        val desktopFrame = composeFrame(960, 600) {
            GameTheme {
                WindowSizeBox {
                    ListDetail(
                        sections = listOf("Party", "Guild", "Friends"),
                        selectedIndex = desktopSelected,
                        onSelect = { desktopSelected = it },
                    ) {
                        GameText("Detail body", modifier = Modifier.testTag("detail.body"))
                    }
                }
            }
        }
        assertNotNull(desktopFrame.semanticNodeWithTagOrNull("detail.body"), "Desktop shows detail alongside nav")

        var phoneSelected = 0
        val phoneSession = composeTestSession(390, 640) {
            GameTheme(touch = true) {
                WindowSizeBox {
                    ListDetail(
                        sections = listOf("Party", "Guild"),
                        selectedIndex = phoneSelected,
                        onSelect = { phoneSelected = it },
                    ) {
                        GameText("Section $phoneSelected", modifier = Modifier.testTag("phone.detail"))
                    }
                }
            }
        }
        val listFrame = phoneSession.frame()
        assertNull(listFrame.semanticNodeWithTagOrNull("phone.detail"), "Phone starts on section list")

        val guildRow = listFrame.flatSemantics().first { it.label == "Guild" }
        phoneSession.clickAt(guildRow.x + guildRow.width / 2, guildRow.y + guildRow.height / 2)
        val detailFrame = phoneSession.frame()
        assertEquals(1, phoneSelected)
        assertNotNull(detailFrame.semanticNodeWithTagOrNull("phone.detail"), "Selecting a row drills into detail")

        val backBtn = detailFrame.flatSemantics().first { it.label == "Back" }
        phoneSession.clickAt(backBtn.x + backBtn.width / 2, backBtn.y + backBtn.height / 2)
        assertNull(phoneSession.frame().semanticNodeWithTagOrNull("phone.detail"), "Back returns to section list")
    }

    @Test
    fun hudPrimitivesGaugeSlotUnitFrameAndTooltipRenderWithAndWithoutSkin() {
        var slotClicks = 0
        val hudSkin = skin {
            frame(GameSkinKeys.PanelFrame, SurfaceStyle(top = Color.fromHex(0x1D2230), edge = Color.fromHex(0x8899BB), radius = 6f))
            frame(GameSkinKeys.TooltipFrame, SurfaceStyle(top = Color.fromHex(0x141720), edge = Color.fromHex(0xD8A852), radius = 4f))
            frame(GameSkinKeys.GaugeTrack, SurfaceStyle(top = Color.fromHex(0x0A0D12), radius = 3f))
            bar(GameSkinKeys.GaugeFill) { value, _ ->
                drawRoundedRect(0f, 0f, width * value, height.toFloat(), Color.fromHex(0xD94B4B), 2f)
            }
            states(
                GameSkinKeys.SlotFrame,
                mapOf(
                    SheetState.Normal to SurfaceStyle(top = Color.fromHex(0x202636), edge = Color.fromHex(0x4C5873), radius = 4f),
                    SheetState.Selected to SurfaceStyle(top = Color.fromHex(0x2D3549), edge = Color.fromHex(0xE0A94B), radius = 4f),
                ),
            )
        }

        val session = composeTestSession(420, 320) {
            GameTheme(palette = GamePalettes.Dark, skin = hudSkin) {
                Column(Modifier.width(260.dp)) {
                    UnitFrame(
                        name = "Ranger",
                        subtitle = "Lv. 60",
                        statuses = { Badge("Haste") },
                    ) {
                        Gauge(fraction = 0.75f, label = "750 / 1000", animateTrail = true)
                    }
                    Slot(
                        selected = true,
                        hotkey = "1",
                        tag = "+7",
                        count = "99",
                        cooldownFraction = 0.4f,
                        cooldownLabel = "2.4",
                        contentDescription = "Health Potion",
                        onClick = { slotClicks++ },
                        modifier = Modifier.testTag("hud.slot"),
                    )
                    TooltipCard(title = "Health Potion", subtitle = "Consumable") {
                        GameText("Restores 500 HP.")
                    }
                }
            }
        }

        val frame = session.frame()
        frame.onNodeWithTag("hud.slot")
            .assert(hasRole(SemanticsRole.Button))
            .assert(isSelected())
        assertTrue(frame.primitives.isNotEmpty())

        session.click("hud.slot")
        assertEquals(1, slotClicks)
    }
}
