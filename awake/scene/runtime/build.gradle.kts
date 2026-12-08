/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
plugins {
    id("com.awakekt.awake.plugin.kmp-library")
    alias(libs.plugins.kotlin.serialization)
    id("com.awakekt.awake.plugin.publish")
    id("com.awakekt.awake.plugin.dokka")
    id("com.awakekt.awake.plugin.detekt")
    id("com.awakekt.awake.plugin.spotless")
    id("com.awakekt.awake.plugin.test-resources")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(project(":awake:core:graphics2d"))
            implementation(project(":awake:core:math2d"))
            api(project(":awake:core:host"))
            api(project(":awake:core:di"))
            api(project(":awake:core:state"))
            api(project(":awake:core:diagnostics"))
            implementation(project(":awake:core:pool"))
            implementation(project(":awake:core:input"))
            api(project(":awake:core:logging"))
            // AssetSourceTextureResolver reads sprite and tilemap textures from a project's files.
            api(project(":awake:core:io"))
            implementation(project(":awake:core:image"))
            // SceneSession.coroutineScope and SceneAppSpec.sessionDispatcher are coroutine types.
            api(libs.kotlinx.coroutines.core)
            api(project(":awake:scene:document"))
            api(project(":awake:scene:binding"))
            api(project(":awake:scene:scene-core"))
            api(project(":awake:scene:world"))
            api(project(":awake:scene:scene3d"))
            api(project(":awake:core:math"))
            api(project(":awake:core:audio"))
            api(project(":awake:scene:audio"))
            api(project(":awake:scene:particles"))
            api(project(":awake:scene:worldtext"))
            api(project(":awake:scene:trail"))
            api(project(":awake:scene:scene2d"))
            api(project(":awake:scene:shader"))
            api(project(":awake:scene:canvas"))
            api(project(":awake:ecs"))
            api(project(":awake:engine:platform"))
            api(project(":awake:engine:compose"))
            api(project(":awake:core:text"))
            api(project(":awake:core:localization"))
            // The compose engine, which the overlay composes into.
            api(project(":awake:compose:ui"))
            api(project(":awake:engine:render:contract"))
            // The compose engine's locals, so the runtime can provide `World`/`Renderer`/stats to
            // an overlay instead of the overlay taking them as parameters.
            api(project(":awake:compose:runtime"))
            api(project(":awake:compose:di"))
            // LocalAssetSource and the per-scene AssetImages the runtime provides to the scene's UI.
            api(project(":awake:compose:assets"))
            implementation(libs.kotlinx.serialization.json)
        }

        // SceneWriter's wasmJs actual hands the exported document to a browser download;
        // there is no filesystem to write to. Desktop needs nothing beyond java.io.
        named("wasmJsMain") {
            dependencies {
                implementation(libs.kotlinx.browser)
            }
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            // SceneReadbackTest records what reaches a GPU-free renderer.
            implementation(project(":awake:engine:render:testing"))
            // SceneCanvasHostTest lays a host's game view out in part of the window.
            implementation(project(":awake:compose:foundation"))
        }
        // The kits that register scene components, so SceneComponentReferenceDocsTest sees them all.
        desktopTest.dependencies {
            implementation(project(":awake:scene:character"))
            implementation(project(":awake:scene:blueprint"))
            implementation(project(":awake:scene:ai"))
            // ComponentSchemaTest reads real components' descriptors into property schemas.
            implementation(project(":awake:core:schema"))
            implementation(project(":awake:editor:contract"))
        }
    }
}

// SceneComponentReferenceDocsTest reads this page, so an edit to it must rerun the test.
// Escape analysis is disabled so allocation probes count what Kotlin/Wasm and Android ART allocate (#1555).
tasks.named<Test>("desktopTest") {
    jvmArgs("-XX:-DoEscapeAnalysis")
    inputs.file(rootProject.file("website/docs/reference/scene-document-components.md"))
        .withPropertyName("sceneComponentReference")
        .withPathSensitivity(PathSensitivity.NONE)
}

awakeTestResources {
    roots.from(layout.projectDirectory.dir("src/commonTest/resources"))
}

mavenPublishing {
    pom {
        name.set("Awake Scene Runtime")
        description.set("Scene documents, asset library, scheduling and the app lifecycle a scene runs inside")
    }
}
