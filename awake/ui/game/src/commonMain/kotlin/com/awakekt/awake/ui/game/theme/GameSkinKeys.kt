/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.game.theme

import com.awakekt.awake.compose.foundation.skin.BarKey
import com.awakekt.awake.compose.foundation.skin.FrameKey
import com.awakekt.awake.compose.foundation.skin.PartKey
import com.awakekt.awake.compose.foundation.skin.StatesKey

/**
 * Standard [com.awakekt.awake.compose.foundation.skin.Skin] part keys honored by `:awake:ui:game`
 * components.
 *
 * Any game can supply either a nine-slice bitmap atlas skin, a procedural
 * [com.awakekt.awake.compose.foundation.skin.SurfaceStyle] skin, or a layered combination via
 * `baseSkin + overrideSkin` through [GameTheme] / [com.awakekt.awake.compose.foundation.skin.LocalSkin].
 * Any key omitted from the active skin falls back cleanly to the active [GamePalette] rendering.
 */
object GameSkinKeys {
    /** Floating window outer frame (title bar + body chrome). */
    val WindowFrame: FrameKey = FrameKey("game.window.frame")

    /** Modal dialog outer frame. */
    val DialogFrame: FrameKey = FrameKey("game.dialog.frame")

    /** Titleless message-box dialog frame; falls back to [DialogFrame] when absent. */
    val MessageFrame: FrameKey = FrameKey("game.message.frame")

    /** Card or panel container surface. */
    val PanelFrame: FrameKey = FrameKey("game.panel.frame")

    /** Recessed interior well (lists, grids, preview boxes). */
    val WellFrame: FrameKey = FrameKey("game.well.frame")

    /** Floating tooltip card frame. */
    val TooltipFrame: FrameKey = FrameKey("game.tooltip.frame")

    /** Framed minimap or radar container chrome. */
    val MinimapFrame: FrameKey = FrameKey("game.minimap.frame")

    /** Tab bar container strip frame. */
    val TabStripFrame: FrameKey = FrameKey("game.tab.strip")

    /** Stateful button face (normal, hovered, pressed, disabled, focused). */
    val ButtonFace: StatesKey = StatesKey("game.button.face")

    /** Stateful window/dialog close button face. */
    val CloseButtonFace: StatesKey = StatesKey("game.close.face")

    /** Stateful tab item face (selected, hovered, normal, disabled). */
    val TabFace: StatesKey = StatesKey("game.tab.face")

    /** Stateful text input field background and border. */
    val InputFace: StatesKey = StatesKey("game.input.face")

    /** Stateful checkbox indicator box (selected = checked). */
    val CheckboxBox: StatesKey = StatesKey("game.checkbox.box")

    /** Stateful radio button indicator ring (selected = checked). */
    val RadioFace: StatesKey = StatesKey("game.radio.face")

    /** Stateful toggle switch track (selected = checked). */
    val SwitchTrack: StatesKey = StatesKey("game.switch.track")

    /** Stateful toggle switch thumb knob (selected = checked). */
    val SwitchThumb: StatesKey = StatesKey("game.switch.thumb")

    /** Horizontal slider background track frame. */
    val SliderTrack: FrameKey = FrameKey("game.slider.track")

    /** Stateful slider thumb handle. */
    val SliderThumb: StatesKey = StatesKey("game.slider.thumb")

    /** Stateful item, skill, or hotbar slot frame. */
    val SlotFrame: StatesKey = StatesKey("game.slot.frame")

    /** Stateful selectable list/navigation row face. */
    val ListRowFace: StatesKey = StatesKey("game.list.row")

    /** Gauge / resource bar background track frame. */
    val GaugeTrack: FrameKey = FrameKey("game.gauge.track")

    /** Gauge / resource bar filled progress strip. */
    val GaugeFill: BarKey = BarKey("game.gauge.fill")

    /** Minimal core part keys commonly declared by a full window-and-controls skin. */
    val CoreParts: List<PartKey<*>> = listOf(
        WindowFrame,
        DialogFrame,
        PanelFrame,
        WellFrame,
        ButtonFace,
        TabFace,
        InputFace,
        SlotFrame,
    )

    /** Every standard part key recognized by `:awake:ui:game`. */
    val AllParts: List<PartKey<*>> = listOf(
        WindowFrame,
        DialogFrame,
        MessageFrame,
        PanelFrame,
        WellFrame,
        TooltipFrame,
        MinimapFrame,
        TabStripFrame,
        ButtonFace,
        CloseButtonFace,
        TabFace,
        InputFace,
        CheckboxBox,
        RadioFace,
        SwitchTrack,
        SwitchThumb,
        SliderTrack,
        SliderThumb,
        SlotFrame,
        ListRowFace,
        GaugeTrack,
        GaugeFill,
    )
}
