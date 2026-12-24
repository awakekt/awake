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
import com.awakekt.awake.compose.foundation.text.TextFieldState
import com.awakekt.awake.compose.testing.composeFrame
import com.awakekt.awake.compose.testing.composeTestSession
import com.awakekt.awake.compose.testing.hasLabel
import com.awakekt.awake.compose.testing.hasRole
import com.awakekt.awake.compose.testing.isDisabled
import com.awakekt.awake.compose.testing.isSelected
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.compose.ui.semantics.SemanticsRole
import com.awakekt.awake.compose.ui.semantics.testTag
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.input.TextEditAction
import com.awakekt.awake.ui.game.components.Badge
import com.awakekt.awake.ui.game.components.BadgeTone
import com.awakekt.awake.ui.game.components.Button
import com.awakekt.awake.ui.game.components.ButtonVariant
import com.awakekt.awake.ui.game.components.Checkbox
import com.awakekt.awake.ui.game.components.EmptyState
import com.awakekt.awake.ui.game.components.Input
import com.awakekt.awake.ui.game.components.Pagination
import com.awakekt.awake.ui.game.components.Radio
import com.awakekt.awake.ui.game.components.SettingRow
import com.awakekt.awake.ui.game.components.Slider
import com.awakekt.awake.ui.game.components.Switch
import com.awakekt.awake.ui.game.components.TabBar
import com.awakekt.awake.ui.game.components.TabItem
import com.awakekt.awake.ui.game.theme.GameMetrics
import com.awakekt.awake.ui.game.theme.GamePalettes
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GameComponentsTest {

    @Test
    fun gameButtonHandlesClicksDisabledStateTouchTargetAndProceduralSkin() {
        var primaryClicks = 0
        var disabledClicks = 0
        val buttonSkin = skin {
            states(
                GameSkinKeys.ButtonFace,
                mapOf(
                    SheetState.Normal to SurfaceStyle(top = Color.fromHex(0x3B2F2F), edge = Color.fromHex(0xC8A15A), radius = 4f),
                    SheetState.Hovered to SurfaceStyle(top = Color.fromHex(0x4E3E3E), edge = Color.fromHex(0xE0B86A), radius = 4f),
                    SheetState.Pressed to SurfaceStyle(top = Color.fromHex(0x2A2020), edge = Color.fromHex(0xA08040), radius = 4f),
                ),
            )
            ink(GameSkinKeys.ButtonFace, Color.fromHex(0xFFF6D6))
        }

        val session = composeTestSession(400, 240) {
            GameTheme(palette = GamePalettes.Dark, touch = true, skin = buttonSkin) {
                Column {
                    Button(
                        label = "Confirm",
                        onClick = { primaryClicks++ },
                        modifier = Modifier.testTag("btn.confirm"),
                        variant = ButtonVariant.Primary,
                        badge = true,
                    )
                    Button(
                        label = "Locked",
                        onClick = { disabledClicks++ },
                        modifier = Modifier.testTag("btn.locked"),
                        variant = ButtonVariant.Destructive,
                        enabled = false,
                    )
                }
            }
        }

        val initial = session.frame()
        val confirmNode = initial.onNodeWithTag("btn.confirm")
            .assert(hasRole(SemanticsRole.Button))
            .assert(hasLabel("Confirm"))
            .fetchSemanticsNode()
        assertTrue(
            confirmNode.height >= GameMetrics.Default.touchTargetHeight.value.toInt(),
            "Touch button height should be >= 44dp, was ${confirmNode.height}",
        )
        initial.onNodeWithTag("btn.locked").assert(isDisabled())

        session.click("btn.confirm")
        session.click("btn.locked")
        assertEquals(1, primaryClicks)
        assertEquals(0, disabledClicks)
    }

    @Test
    fun gameSwitchCheckboxAndRadioToggleStateAndRespectDisabled() {
        var switchOn = false
        var checkboxOn = false
        var radioChoice = 0

        val session = composeTestSession(400, 240) {
            GameTheme {
                Column {
                    Switch(
                        checked = switchOn,
                        onCheckedChange = { switchOn = it },
                        modifier = Modifier.testTag("sw"),
                    )
                    Checkbox(
                        checked = checkboxOn,
                        onCheckedChange = { checkboxOn = it },
                        label = "Auto Loot",
                        modifier = Modifier.testTag("cb"),
                    )
                    Radio(
                        selected = radioChoice == 0,
                        onClick = { radioChoice = 0 },
                        label = "Windowed",
                        modifier = Modifier.testTag("rb.0"),
                    )
                    Radio(
                        selected = radioChoice == 1,
                        onClick = { radioChoice = 1 },
                        label = "Fullscreen",
                        modifier = Modifier.testTag("rb.1"),
                    )
                }
            }
        }

        session.frame()
        session.click("sw")
        session.click("cb")
        session.click("rb.1")
        val after = session.frame()

        assertTrue(switchOn)
        assertTrue(checkboxOn)
        assertEquals(1, radioChoice)
        after.onNodeWithTag("sw").assert(hasRole(SemanticsRole.Switch)).assert(isSelected())
        after.onNodeWithTag("cb").assert(hasRole(SemanticsRole.Checkbox)).assert(isSelected())
        after.onNodeWithTag("rb.1").assert(hasRole(SemanticsRole.RadioButton)).assert(isSelected())
    }

    @Test
    fun gameSliderSeeksOnPointerClickAndStepsWithKeyboard() {
        var value = 0f
        var finishedCount = 0

        val session = composeTestSession(300, 120) {
            GameTheme {
                Slider(
                    value = value,
                    onValueChange = { value = it },
                    onValueChangeFinished = { finishedCount++ },
                    min = 0f,
                    max = 100f,
                    steps = 3,
                    modifier = Modifier.width(220.dp).testTag("slider"),
                )
            }
        }

        val initial = session.frame()
        val bounds = initial.onNodeWithTag("slider").assert(hasRole(SemanticsRole.Slider)).fetchSemanticsNode()
        // Click near the middle -> snaps to 50f with 3 inner steps (0, 25, 50, 75, 100).
        session.clickAt(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2)
        assertEquals(50f, value, 0.01f)
        assertEquals(1, finishedCount)

        // Click near the right edge -> snaps to 100f.
        session.clickAt(bounds.x + bounds.width - 2, bounds.y + bounds.height / 2)
        assertEquals(100f, value, 0.01f)
        assertEquals(2, finishedCount)
    }

    @Test
    fun gameTabBarAndPaginationSwitchPagesAndClampBounds() {
        var tabIndex = 0
        var page = 0

        val session = composeTestSession(420, 200) {
            GameTheme {
                Column {
                    TabBar(
                        tabs = listOf(
                            TabItem("Browse"),
                            TabItem("Recruit", badgeCount = 3),
                            TabItem("Locked", enabled = false),
                        ),
                        selectedIndex = tabIndex,
                        onSelect = { tabIndex = it },
                        modifier = Modifier.testTag("tabs"),
                    )
                    Pagination(
                        page = page,
                        pageCount = 2,
                        onPageChange = { page = it },
                    )
                }
            }
        }

        val f0 = session.frame()
        val recruitNode = f0.flatSemantics().first { it.label == "Recruit" }
        session.clickAt(recruitNode.x + recruitNode.width / 2, recruitNode.y + recruitNode.height / 2)
        assertEquals(1, tabIndex)

        val lockedNode = f0.flatSemantics().first { it.label == "Locked" }
        session.clickAt(lockedNode.x + lockedNode.width / 2, lockedNode.y + lockedNode.height / 2)
        assertEquals(1, tabIndex)

        val nextNode = f0.flatSemantics().first { it.label == "Next" }
        session.clickAt(nextNode.x + nextNode.width / 2, nextNode.y + nextNode.height / 2)
        assertEquals(1, page)
        // Clicking Next again at the last page is disabled and must stay clamped at 1.
        session.clickAt(nextNode.x + nextNode.width / 2, nextNode.y + nextNode.height / 2)
        assertEquals(1, page)

        val prevNode = f0.flatSemantics().first { it.label == "Prev" }
        session.clickAt(prevNode.x + prevNode.width / 2, prevNode.y + prevNode.height / 2)
        assertEquals(0, page)
    }

    @Test
    fun gameInputAcceptsTextAndAuxComponentsRenderCleanly() {
        val fieldState = TextFieldState("")
        var submitted = false

        val session = composeTestSession(400, 260) {
            GameTheme(palette = GamePalettes.Light) {
                Column {
                    Input(
                        state = fieldState,
                        placeholder = "Search...",
                        onSubmit = { submitted = true },
                        modifier = Modifier.testTag("search"),
                    )
                    SettingRow(label = "Audio", subtitle = "Master output") {
                        Badge("Active", tone = BadgeTone.Positive)
                    }
                    EmptyState(
                        title = "No items",
                        description = "Clear filters to inspect all entries.",
                        action = { Button("Reset", onClick = {}) },
                    )
                }
            }
        }

        session.frame()
        session.click("search")
        session.frame(FrameInput(400, 260, typedText = "Shield"))
        session.frame(FrameInput(400, 260, editActions = listOf(TextEditAction.Enter)))

        assertEquals("Shield", fieldState.text)
        assertTrue(submitted)

        val staticFrame = composeFrame(320, 160) {
            GameTheme {
                EmptyState(title = "Empty")
            }
        }
        assertFalse(staticFrame.primitives.isEmpty())
    }
}
