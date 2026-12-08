/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */

plugins {
    id("com.awakekt.awake.plugin.library")
    alias(libs.plugins.kotlin.serialization)
    id("com.awakekt.awake.plugin.publish")
    id("com.awakekt.awake.plugin.dokka")
    id("com.awakekt.awake.plugin.detekt")
    id("com.awakekt.awake.plugin.spotless")
}

kotlin {
    android {
        namespace = "com.awakekt.awake.core.io"
    }

    sourceSets {
        commonMain.dependencies {
            // api: AssetLoads takes the CoroutineScope a load runs in, and suspendRunCatching is a public
            // inline function whose body calls into kotlinx.coroutines.
            api(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        named("wasmJsMain") {
            dependencies {
                // ArrayBuffer and typed arrays are part of the public wasmJs word-copy API.
                api(libs.kotlinx.browser)
            }
        }
    }
}

mavenPublishing {
    pom {
        name.set("Awake Core IO")
        description.set("Portable asynchronous file, resource, and byte-stream capabilities")
    }
}
