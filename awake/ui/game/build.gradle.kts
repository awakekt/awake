/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */

plugins {
    id("com.awakekt.awake.plugin.kmp-library")
    id("com.awakekt.awake.plugin.publish")
    id("com.awakekt.awake.plugin.dokka")
    id("com.awakekt.awake.plugin.detekt")
    id("com.awakekt.awake.plugin.spotless")
    id("com.awakekt.awake.plugin.ui-ownership")
    id("com.awakekt.awake.plugin.ui-authored-units")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":awake:compose:foundation"))
            api(project(":awake:compose:game"))
            api(project(":awake:core:color"))
            implementation(project(":awake:core:graphics2d"))
            implementation(project(":awake:core:input"))
            implementation(project(":awake:core:math2d"))
        }
        commonTest.dependencies {
            implementation(project(":awake:compose:ui-testing"))
            // The coalescer, so GameUiFrameCostRatchetTest counts the real GPU draw runs a frame produces.
            implementation(project(":awake:engine:render:passes2d"))
            implementation(kotlin("test"))
        }
    }
}

mavenPublishing {
    pom {
        name.set("Awake UI Game")
        description.set("Skinnable, themeable game UI design system built on Awake Compose")
    }
}

tasks.named<Test>("desktopTest") {
    jvmArgs("-XX:-DoEscapeAnalysis")
}
