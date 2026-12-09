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
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            // Vec3f and Mat4 are part of the public navigation API (NavMesh, PathRequest, NavFootprint.Mesh).
            api(project(":awake:core:math"))
            implementation(project(":awake:core:color"))
            // BinaryReader, for NavSurfaceCodec: a baked surface is cached as bytes.
            implementation(project(":awake:core:io"))
            // The ECS types PathRequest and PathRequestSystem use.
            api(project(":awake:ecs"))
            // WorldCellCoord and AsyncWorldCellStreamListener: a streamed grid is keyed by cell,
            // and NavGridCellStreamer is a cell stream listener.
            api(project(":awake:world"))
            // Heightmap: a nav grid is baked from terrain, so the dependency runs this way and
            // :awake:asset:terrain stays unaware of navigation.
            api(project(":awake:asset:terrain"))
            // LineSegment, for navGridDebugLines. The contract module only, never a backend.
            api(project(":awake:engine:render:contract"))
            // NavDebugSource is a DebugSource.
            api(project(":awake:core:diagnostics"))
            // PathRequestSystem runs its queries off the frame thread; it moved here
            // with the rest of the navigation contract.
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            // NavGridCellStreamer is driven through the real WorldPartitionSystem, which needs a
            // scope; TestScope is what makes an off-thread bake assertable without a frame loop.
            implementation(libs.kotlinx.coroutines.test)
            implementation(project(":awake:scene:world"))
        }
    }
}

mavenPublishing {
    pom {
        name.set("Awake Navigation")
        description.set("Heightmap-derived navigation grids, streamed navigation and path requests for agents")
    }
}
