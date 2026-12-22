/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.sample.gameuishowcase.app

import com.awakekt.awake.engine.bootstrap.dsl.WindowDsl
import com.awakekt.awake.engine.bootstrap.dsl.appDefinition
import com.awakekt.awake.engine.bootstrap.dsl.appModule
import com.awakekt.awake.engine.platform.error.AppCoroutineScope
import com.awakekt.awake.sample.gameuishowcase.ui.GameUiShowcaseApp
import com.awakekt.awake.scene.authoring.scene

private val gameUiShowcaseDefinition = appDefinition(createState = { Unit }) {
    window {
        configureGameUiShowcaseWindow()
    }
    module {
        appModule {
            service(AppCoroutineScope::class, AppCoroutineScope(serviceLookup()))
            scene { content { GameUiShowcaseApp() } }
        }
    }
}

fun gameUiShowcase() = gameUiShowcaseDefinition.createApp()

private fun WindowDsl.configureGameUiShowcaseWindow() {
    title = "Awake Skinnable Game UI Showcase"
    size(960, 560)
}
