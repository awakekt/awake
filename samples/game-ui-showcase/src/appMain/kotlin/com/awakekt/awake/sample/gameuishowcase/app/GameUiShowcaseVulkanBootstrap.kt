/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.sample.gameuishowcase.app

import com.awakekt.awake.engine.platform.lifecycle.AwakeAppLifecycle
import com.awakekt.awake.vulkan.application.VulkanEngine

fun createGameUiShowcaseVulkanApplication(
    game: AwakeAppLifecycle = gameUiShowcase(),
): VulkanEngine = VulkanEngine(appLifecycle = game, plan = GameUiShowcaseRenderPlan)
