/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.chrome

import com.awakekt.awake.compose.foundation.background
import com.awakekt.awake.compose.foundation.border
import com.awakekt.awake.compose.foundation.gestures.draggable
import com.awakekt.awake.compose.foundation.layout.Arrangement
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.Column
import com.awakekt.awake.compose.foundation.layout.ColumnScope
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.RowScope
import com.awakekt.awake.compose.foundation.layout.fillMaxSize
import com.awakekt.awake.compose.foundation.layout.fillMaxWidth
import com.awakekt.awake.compose.foundation.layout.height
import com.awakekt.awake.compose.foundation.layout.offset
import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.layout.width
import com.awakekt.awake.compose.foundation.skin.LocalSkin
import com.awakekt.awake.compose.foundation.skin.Skin
import com.awakekt.awake.compose.foundation.skin.skinPart
import com.awakekt.awake.compose.game.LocalOverlayWindowPlaceStore
import com.awakekt.awake.compose.game.LocalWindowSize
import com.awakekt.awake.compose.game.OverlayWindowPlace
import com.awakekt.awake.compose.game.OverlayWindowPlaceStore
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.graphics.RoundedCornerShape
import com.awakekt.awake.compose.ui.platform.LocalDensity
import com.awakekt.awake.compose.ui.semantics.SemanticsProperties
import com.awakekt.awake.compose.ui.semantics.semantics
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.IntOffset
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.text.font.FontWeight
import com.awakekt.awake.ui.game.components.Button
import com.awakekt.awake.ui.game.components.ButtonVariant
import com.awakekt.awake.ui.game.components.Divider
import com.awakekt.awake.ui.game.components.GameText
import com.awakekt.awake.ui.game.theme.GamePalette
import com.awakekt.awake.ui.game.theme.GameRadius
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.gameMetrics
import com.awakekt.awake.ui.game.theme.gamePalette

/**
 * Skinnable, draggable, viewport-clamped game window designed to sit inside
 * [com.awakekt.awake.compose.game.OverlayWindowHost] or any overlay container.
 *
 * - On desktop and tablet viewports, floats at [initialX]/[initialY] (or its saved
 *   [OverlayWindowPlace] from [placeStore] / [LocalOverlayWindowPlaceStore]), moves via placement-
 *   only `Modifier.offset { }` during title-bar drag with zero recomposition, clamps inside the
 *   measured [LocalWindowSize], and saves its offset on drag end.
 * - On compact viewports (when [fullScreenOnCompact] is `true`), expands cleanly to fill the
 *   viewport so windows never drift off-screen on phones.
 * - Honors [GameSkinKeys.WindowFrame] and [GameSkinKeys.WindowFrame] ink from [LocalSkin].
 */
@Suppress("LongParameterList")
context(_: Composer)
fun Window(
    id: String,
    title: String,
    modifier: Modifier = Modifier,
    width: Dp = DEFAULT_WINDOW_WIDTH,
    height: Dp? = null,
    initialX: Dp = DEFAULT_INITIAL_OFFSET,
    initialY: Dp = DEFAULT_INITIAL_OFFSET,
    draggable: Boolean = true,
    fullScreenOnCompact: Boolean = true,
    placeStore: OverlayWindowPlaceStore? = null,
    onClose: (() -> Unit)? = null,
    headerActions: (
        context(Composer)
        RowScope.() -> Unit
    )? = null,
    content: context(Composer) ColumnScope.() -> Unit,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val windowSize = LocalWindowSize.current
    val store = placeStore ?: LocalOverlayWindowPlaceStore.current
    val skin = LocalSkin.current
    val skinned = skin != null && GameSkinKeys.WindowFrame in skin
    val fullScreen = fullScreenOnCompact && windowSize.isCompact
    val clampedWidth = width.value.coerceAtMost(windowSize.width.value).dp
    val maxOffsetX = (windowSize.width.value - clampedWidth.value).coerceAtLeast(0f)
    val maxOffsetY = (windowSize.height.value - metrics.titleBarHeight.value).coerceAtLeast(0f)

    val dragState = remember(id) { WindowDragOffset(initialX.value, initialY.value) }
    syncWindowDragState(dragState, id, store, initialX.value, initialY.value)
    if (!fullScreen) {
        dragState.xDp = dragState.xDp.coerceIn(0f, maxOffsetX)
        dragState.yDp = dragState.yDp.coerceIn(0f, maxOffsetY)
    }

    val wrapperMod = if (fullScreen) {
        Modifier.fillMaxSize()
    } else {
        Modifier.offset { IntOffset(dragState.xDp.dp.roundToPx(), dragState.yDp.dp.roundToPx()) }
    }
    val surfaceMod = modifier
        .windowSizeModifier(fullScreen, clampedWidth, height)
        .semantics { this[SemanticsProperties.Label] = title }
        .windowSurface(skin, palette)

    Box(wrapperMod) {
        Column(surfaceMod) {
            WindowTitleBar(
                id = id,
                title = title,
                canDrag = draggable && !fullScreen,
                dragState = dragState,
                maxOffsetX = maxOffsetX,
                maxOffsetY = maxOffsetY,
                store = store,
                onClose = onClose,
                headerActions = headerActions,
            )
            if (!skinned) Divider()
            val bodyMod = Modifier
                .fillMaxWidth()
                .let { if (fullScreen || height != null) it.weight(1f) else it }
                .padding(metrics.windowPadding)
            Column(
                modifier = bodyMod,
                verticalArrangement = Arrangement.spacedBy(GameSpace.Sm),
                content = content,
            )
        }
    }
}

@Suppress("LongParameterList")
context(_: Composer)
private fun WindowTitleBar(
    id: String,
    title: String,
    canDrag: Boolean,
    dragState: WindowDragOffset,
    maxOffsetX: Float,
    maxOffsetY: Float,
    store: OverlayWindowPlaceStore?,
    onClose: (() -> Unit)?,
    headerActions: (
        context(Composer)
        RowScope.() -> Unit
    )?,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val density = LocalDensity.current.coerceAtLeast(MIN_DENSITY)
    val skin = LocalSkin.current
    val titleInk = skin?.ink(GameSkinKeys.WindowFrame) ?: palette.foreground

    val titleBarMod = Modifier
        .fillMaxWidth()
        .height(metrics.titleBarHeight)
        .let { base ->
            if (canDrag) {
                base.draggable(
                    onDrag = { dx, dy ->
                        dragState.xDp = (dragState.xDp + dx / density).coerceIn(0f, maxOffsetX)
                        dragState.yDp = (dragState.yDp + dy / density).coerceIn(0f, maxOffsetY)
                    },
                    onDragStopped = { store?.save(id, OverlayWindowPlace(dragState.xDp, dragState.yDp)) },
                )
            } else {
                base
            }
        }
        .padding(horizontal = metrics.windowPadding)

    Row(
        modifier = titleBarMod,
        horizontalArrangement = Arrangement.SpaceBetweenHorizontal,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GameText(
            text = title,
            color = titleInk,
            size = metrics.titleFontSize,
            weight = FontWeight.SemiBold,
            singleLine = true,
        )
        Row(
            horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (headerActions != null) headerActions()
            if (onClose != null) {
                Button(label = "X", onClick = onClose, variant = ButtonVariant.Ghost, compact = true)
            }
        }
    }
}

private fun Modifier.windowSizeModifier(fullScreen: Boolean, clampedWidth: Dp, height: Dp?): Modifier =
    if (fullScreen) {
        fillMaxSize()
    } else {
        width(clampedWidth).let { if (height != null) it.height(height) else it }
    }

context(_: Composer)
private fun Modifier.windowSurface(skin: Skin?, palette: GamePalette): Modifier {
    val shape = remember { RoundedCornerShape(GameRadius.Panel) }
    return if (skin != null && GameSkinKeys.WindowFrame in skin) {
        skinPart(GameSkinKeys.WindowFrame)
    } else {
        background(palette.surface.withAlpha(palette.windowOpacity), shape)
            .border(GameSpace.Hairline, palette.border, shape)
    }
}

private fun syncWindowDragState(
    dragState: WindowDragOffset,
    id: String,
    store: OverlayWindowPlaceStore?,
    initialX: Float,
    initialY: Float,
) {
    val version = store?.version ?: 0
    if (dragState.syncedVersion != version || dragState.syncedStore !== store) {
        val saved = store?.load(id)
        dragState.xDp = saved?.x ?: initialX
        dragState.yDp = saved?.y ?: initialY
        dragState.syncedVersion = version
        dragState.syncedStore = store
    }
}

private class WindowDragOffset(
    var xDp: Float,
    var yDp: Float,
) {
    var syncedVersion: Int = Int.MIN_VALUE
    var syncedStore: OverlayWindowPlaceStore? = null
}

private val DEFAULT_WINDOW_WIDTH: Dp = 420.dp
private val DEFAULT_INITIAL_OFFSET: Dp = 48.dp
private const val MIN_DENSITY = 0.01f
