/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.game.chrome

import com.awakekt.awake.compose.foundation.background
import com.awakekt.awake.compose.foundation.border
import com.awakekt.awake.compose.foundation.clickable
import com.awakekt.awake.compose.foundation.layout.Arrangement
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.BoxMeasurePolicy
import com.awakekt.awake.compose.foundation.layout.Column
import com.awakekt.awake.compose.foundation.layout.ColumnScope
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.RowScope
import com.awakekt.awake.compose.foundation.layout.fillMaxSize
import com.awakekt.awake.compose.foundation.layout.fillMaxWidth
import com.awakekt.awake.compose.foundation.layout.height
import com.awakekt.awake.compose.foundation.layout.imePadding
import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.layout.width
import com.awakekt.awake.compose.foundation.rememberScrollState
import com.awakekt.awake.compose.foundation.skin.FrameKey
import com.awakekt.awake.compose.foundation.skin.LocalSkin
import com.awakekt.awake.compose.foundation.skin.Skin
import com.awakekt.awake.compose.foundation.skin.skinPart
import com.awakekt.awake.compose.foundation.verticalScroll
import com.awakekt.awake.compose.game.LocalWindowSize
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.graphics.RoundedCornerShape
import com.awakekt.awake.compose.ui.layout.Layer
import com.awakekt.awake.compose.ui.layout.LayerKind
import com.awakekt.awake.compose.ui.semantics.SemanticsProperties
import com.awakekt.awake.compose.ui.semantics.SemanticsRole
import com.awakekt.awake.compose.ui.semantics.semantics
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.text.font.FontWeight
import com.awakekt.awake.ui.game.components.Button
import com.awakekt.awake.ui.game.components.ButtonVariant
import com.awakekt.awake.ui.game.components.Divider
import com.awakekt.awake.ui.game.components.GameText
import com.awakekt.awake.ui.game.theme.GameRadius
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.gameMetrics
import com.awakekt.awake.ui.game.theme.gamePalette

/**
 * Skinnable modal game dialog presented inside a `LayerKind.Dialog` modal layer.
 *
 * Features a dimmed backdrop scrim, optional [title] + close action, an IME-aware vertically
 * scrollable [body] so fields remain reachable when a soft keyboard opens, and a pinned [actions]
 * footer row. Dismisses on `Escape` and scrim tap when [onDismiss] is supplied and
 * [dismissOnOutsideClick] is `true`.
 *
 * Honors [GameSkinKeys.MessageFrame] (when [title] is `null`) and [GameSkinKeys.DialogFrame] from
 * [LocalSkin].
 */
@Suppress("LongParameterList")
context(_: Composer)
fun Dialog(
    title: String?,
    onDismiss: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    width: Dp? = null,
    dismissOnOutsideClick: Boolean = true,
    showCloseButton: Boolean = onDismiss != null,
    scrimAlpha: Float = DEFAULT_SCRIM_ALPHA,
    actions: (
        context(Composer)
        RowScope.() -> Unit
    )? = null,
    body: context(Composer) ColumnScope.() -> Unit,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val windowSize = LocalWindowSize.current
    val skin = LocalSkin.current
    val skinKey = resolveDialogSkinKey(title, skin)
    val maxAllowed = (windowSize.width.value - DIALOG_EDGE_MARGIN.value * 2f).coerceAtLeast(MIN_DIALOG_WIDTH.value)
    val resolvedWidth = (width ?: metrics.dialogWidth).value.coerceAtMost(maxAllowed).dp

    // Anchor Box ensures Layer attaches to a placed LayoutNode even inside SubcomposeLayout / WindowSizeBox.
    Box(Modifier) {
        Layer(
            kind = LayerKind.Dialog,
            modifier = Modifier.fillMaxSize(),
            modal = true,
            dismissOnOutsideClick = false,
            dismissOnEscape = onDismiss != null,
            onDismissRequest = onDismiss,
            measurePolicy = BoxMeasurePolicy(),
        ) {
            Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
                val canTapScrim = dismissOnOutsideClick && onDismiss != null
                val scrimMod = Modifier
                    .fillMaxSize()
                    .background(palette.shade.withAlpha(scrimAlpha))
                    .let { if (canTapScrim) it.clickable(onClick = onDismiss) else it }
                Box(scrimMod)
                GameDialogCard(
                    title = title,
                    resolvedWidth = resolvedWidth,
                    skinKey = skinKey,
                    showCloseButton = showCloseButton,
                    onDismiss = onDismiss,
                    modifier = modifier,
                    actions = actions,
                    body = body,
                )
            }
        }
    }
}

@Suppress("LongParameterList")
context(_: Composer)
private fun GameDialogCard(
    title: String?,
    resolvedWidth: Dp,
    skinKey: FrameKey,
    showCloseButton: Boolean,
    onDismiss: (() -> Unit)?,
    modifier: Modifier,
    actions: (
        context(Composer)
        RowScope.() -> Unit
    )?,
    body: context(Composer) ColumnScope.() -> Unit,
) {
    val palette = gamePalette
    val skin = LocalSkin.current
    val skinned = skin != null && skinKey in skin
    val shape = remember { RoundedCornerShape(GameRadius.Panel) }
    val cardMod = modifier
        .width(resolvedWidth)
        .semantics {
            this[SemanticsProperties.Role] = SemanticsRole.Dialog
            if (title != null) this[SemanticsProperties.Label] = title
        }
        .let { base ->
            if (skinned) {
                base.skinPart(skinKey)
            } else {
                base
                    .background(palette.surface, shape)
                    .border(GameSpace.Hairline, palette.border, shape)
            }
        }

    Column(cardMod) {
        if (title != null) {
            GameDialogHeader(title, showCloseButton && onDismiss != null, skinned, onDismiss)
        }
        val scrollState = rememberScrollState()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(GameSpace.Lg),
            verticalArrangement = Arrangement.spacedBy(GameSpace.Sm),
            content = body,
        )
        if (actions != null) {
            GameDialogFooter(skinned, actions)
        }
    }
}

context(_: Composer)
private fun GameDialogHeader(
    title: String,
    showClose: Boolean,
    skinned: Boolean,
    onClose: (() -> Unit)?,
) {
    val palette = gamePalette
    val metrics = gameMetrics
    val skin = LocalSkin.current
    val titleColor = skin?.ink(GameSkinKeys.DialogFrame) ?: palette.foreground

    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(metrics.titleBarHeight)
                .padding(horizontal = GameSpace.Lg),
            horizontalArrangement = Arrangement.SpaceBetweenHorizontal,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GameText(
                text = title,
                color = titleColor,
                size = metrics.titleFontSize,
                weight = FontWeight.SemiBold,
                singleLine = true,
            )
            if (showClose && onClose != null) {
                Button(label = "X", onClick = onClose, variant = ButtonVariant.Ghost, compact = true)
            }
        }
        if (!skinned) Divider()
    }
}

context(_: Composer)
private fun GameDialogFooter(
    skinned: Boolean,
    actions: context(Composer) RowScope.() -> Unit,
) {
    val metrics = gameMetrics
    if (!skinned) Divider()
    Box(Modifier.fillMaxWidth().padding(horizontal = GameSpace.Lg, vertical = GameSpace.Md)) {
        Row(
            modifier = Modifier.align(if (metrics.actionsCentered) Alignment.Center else Alignment.CenterEnd),
            horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Sm),
            verticalAlignment = Alignment.CenterVertically,
            content = actions,
        )
    }
}

private fun resolveDialogSkinKey(title: String?, skin: Skin?): FrameKey =
    if (title == null && skin != null && GameSkinKeys.MessageFrame in skin) {
        GameSkinKeys.MessageFrame
    } else {
        GameSkinKeys.DialogFrame
    }

private val DIALOG_EDGE_MARGIN: Dp = 16.dp
private val MIN_DIALOG_WIDTH: Dp = 240.dp
private const val DEFAULT_SCRIM_ALPHA = 0.55f
