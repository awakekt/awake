/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.sample.gameuishowcase.app

import com.awakekt.awake.engine.bootstrap.dsl.WindowDsl
import com.awakekt.awake.engine.bootstrap.dsl.app
import com.awakekt.awake.engine.bootstrap.dsl.module
import com.awakekt.awake.engine.platform.error.AppCoroutineScope
import com.awakekt.awake.sample.gameuishowcase.ui.GameUiShowcaseApp
import com.awakekt.awake.scene.authoring.scene

fun gameUiShowcase() = app {
    window {
        configureGameUiShowcaseWindow()
    }
    module {
        service(AppCoroutineScope::class, AppCoroutineScope(serviceLookup()))
        scene { ui { GameUiShowcaseApp() } }
    }
}

private fun WindowDsl.configureGameUiShowcaseWindow() {
    title = "Awake Skinnable Game UI Showcase"
    size(960, 560)
}
