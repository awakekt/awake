/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.ui.canvas

import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.platform.LocalDensity
import com.awakekt.awake.compose.ui.unit.dp

/**
 * A follower where its [plan] puts it, at the plan's density, scale and opacity, by the rules in
 * [FollowerSizing]: laid out at its final size, never stretched, and faded by multiplying what it
 * draws rather than through a layer, which would cut whatever reaches past its box.
 */
context(_: Composer)
internal fun Follower(element: CanvasElement, plan: FollowerPlan, tag: Modifier, tree: CanvasTree) {
    val currentDensity = LocalDensity.current
    val baseDensity = if (plan.density > 0f) plan.density else currentDensity
    if (baseDensity != currentDensity) {
        CompositionLocalProvider(plan.baseDensityLocalsFor(baseDensity)) {
            PlacedFollower(element, plan, tag, tree, baseDensity)
        }
    } else {
        PlacedFollower(element, plan, tag, tree, baseDensity)
    }
}

context(_: Composer)
private fun PlacedFollower(element: CanvasElement, plan: FollowerPlan, tag: Modifier, tree: CanvasTree, baseDensity: Float) {
    // Overlapping parts of one faded follower each fade, so where they overlap they show through
    // a little more than a layer would let them; a name plate's parts barely overlap.
    plan.composed.record(plan)
    // Placed and faded as the plan says each frame, by reads while placing and drawing (#1512).
    Box(plan.placedModifier) {
        if (plan.scale == 1f) {
            CanvasElementView(element, plan.sizedTagModifier(plan.width, plan.height, tag), tree, tree.childrenOf(element))
        } else {
            // A denser dp scales its text, images and children with it; its box is already scaled.
            CompositionLocalProvider(plan.scaledDensityLocalsFor(baseDensity * plan.scale)) {
                CanvasElementView(element, plan.sizedTagModifier(element.width, element.height, tag), tree, tree.childrenOf(element))
            }
        }
    }
}

/**
 * A pinned [owner]'s [item], centred where the line from the owner's centre toward its target
 * leaves the owner's box, and turned to point that way. Both edge placement and rotation read
 * [CanvasElement.pinAngle] at layout/draw time so rotating while pinned composes nothing (#1512).
 */
context(_: Composer)
internal fun PinArrow(item: CanvasItem, owner: CanvasElement, tag: Modifier, tree: CanvasTree) {
    val arrow = item.element
    val parentDensity = LocalDensity.current
    val arrowScaler = item.scaler
    val arrowDensity = if (arrowScaler != null) tree.box.densityOf(arrowScaler) else parentDensity
    val ratio = if (parentDensity > 0f) arrowDensity / parentDensity else 1f
    Box(Modifier.pinArrowPlaced(owner, arrow, ratio)) {
        WithItemScaler(item, tree) {
            CanvasElementView(arrow, Modifier.size(arrow.width.dp, arrow.height.dp).then(tag), tree, tree.childrenOf(arrow))
        }
    }
}
