/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
import com.awakekt.awake.build.extension.*
plugins {
    id("com.awakekt.awake.plugin.library")
    id("com.awakekt.awake.plugin.dokka")
    id("com.awakekt.awake.plugin.detekt")
    id("com.awakekt.awake.plugin.spotless")
}

kotlin {
    // 25, not the repo-wide 17: this module links the WebGPU backend, whose wgpu4k-jvm dependency
    // ships bytecode built for JVM 25. Vulkan's own classes are older and load fine here --
    // forward, not backward.
    jvmToolchain(25)

    android {
        namespace = "com.awakekt.awake.render.parity"
    }

    // detekt's compiler frontend tops out at JVM target 22 and this module's toolchain is 25. The
    // target only affects detekt's own analysis, not the bytecode produced here.
    tasks.withType<dev.detekt.gradle.Detekt>().configureEach { jvmTarget.set("22") }
    tasks.withType<dev.detekt.gradle.DetektCreateBaselineTask>().configureEach { jvmTarget.set("22") }

    sourceSets {
        val desktopMain by getting {
            dependencies {
                api(project(":awake:engine:render:contract"))
                api(project(":awake:backend:vulkan"))
                api(project(":awake:backend:webgpu"))
                implementation(project(":awake:engine:render:passes"))
                implementation(project(":awake:engine:render:passes2d"))
                implementation(project(":awake:engine:render:effects"))
                implementation(project(":awake:engine:render:testing"))
                implementation(project(":awake:asset:shaders"))
                implementation(project(":awake:asset:shader-pack"))
                implementation(project(":awake:asset:shader-compiler"))
                // Shader documents a project ships, drawn as a played scene draws its shader_effects.
                implementation(project(":awake:asset:shader-document"))
                implementation(project(":awake:core:color"))
                implementation(project(":awake:core:geometry"))
                implementation(project(":awake:core:graphics2d"))
                implementation(project(":awake:core:host"))
                implementation(project(":awake:core:text"))
                // Text placed in a scene, drawn from the distance field on both backends.
                implementation(project(":awake:worldtext"))
                // Particle emitters stepped and drawn as a played scene does; a capability with no scene module.
                implementation(project(":awake:particles"))
                // Trails rewritten in place every frame; a capability with no scene module.
                implementation(project(":awake:trail"))
                implementation(libs.kotlinx.coroutines.core)
            }
        }
        val desktopTest by getting {
            dependencies {
                implementation(kotlin("test"))
                // Block-compressed textures, transcoded with libktx, against the RGBA8 path.
                implementation(project(":awake:asset:texture-ktx-loader"))
                // Run the actual sample app and its plan. Scene/sample dependencies stay in tests.
                implementation(project(":samples:engine-showcase"))
                implementation(project(":awake:scene:authoring"))
                implementation(project(":awake:scene:gltf"))
                implementation(project(":awake:scene:physics"))
                implementation(project(":awake:scene:scene2d"))
                implementation(project(":awake:project:runtime"))
                // Scene UI styles, drawn on both backends.
                implementation(project(":awake:scene:canvas"))
                // Text a screen draws, rendered on both backends at a given display scale.
                implementation(project(":awake:compose:foundation"))
                implementation(project(":awake:compose:ui"))
                implementation(project(":awake:compose:runtime"))
                implementation(project(":awake:engine:compose"))
                // The layered terrain surface, drawn with a bake.
                implementation(project(":awake:kit:terrain-layers"))
                // Shared image-pass effects rendered on both backends for parity verification.
                implementation(project(":awake:engine:render:effects"))
                implementation(project(":awake:core:animation"))
            }
        }
    }
}

// The same loader environment the Vulkan backend's own headless tests need: MoltenVK's ICD and
// validation layers live in the bindings module's native output, and without them
// `vkCreateInstance` fails with VK_ERROR_LAYER_NOT_PRESENT rather than with anything that reads
// like a missing setup step. The task dependency is the load-bearing half -- a path pointed at a
// directory nothing has built yet is silently a no-op.
val desktopVulkanEnv = VulkanDesktopEnv.environment()
val desktopNativeLibDir =
    project(":awake:backend:vulkan:bindings").layout.buildDirectory.dir("desktop-native-libs")

tasks.named<Test>("desktopTest") {
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    // The WebGPU side of each comparison reports validation errors through a callback (#1592).
    failOnUncapturedWebGpuErrors(this)
    if (HostOs.isMac) {
        // GLFW, which wgpu4k's desktop bootstrap uses to get an adapter, refuses to initialise off
        // the process's first thread. Vulkan runs windowless here and does not care, so one process
        // can hold both backends.
        jvmArgs(
            "-XstartOnFirstThread",
            // wgpu4k reaches the CAMetalLayer through Rococoa, whose cglib defines classes into
            // java.lang -- JPMS blocks that by default on a modern JDK.
            "--add-opens", "java.base/java.lang=ALL-UNNAMED",
        )
        val homebrewGlfw = file("/opt/homebrew/opt/glfw/lib/libglfw.dylib")
        if (homebrewGlfw.exists()) {
            systemProperty("org.lwjgl.glfw.libname", homebrewGlfw.absolutePath)
        }
    }
    // Both backends open a real device in one process; two of these running at once is how a GPU
    // test starts failing for reasons unrelated to the change under test.
    requireExclusiveGpu(this)
    dependsOn(":awake:backend:vulkan:bindings:buildDesktopNative")
    // The Vulkan fixture compiles the shipped WGSL to SPIR-V through the same naga binding the
    // runtime resolver uses.
    useNagaShaderCompiler(this)
    jvmArgs("-Djava.library.path=${desktopNativeLibDir.get().asFile.absolutePath}")
    environment(desktopVulkanEnv)
    // `-DAWAKE_RECORD_SNAPSHOTS=true` on the Gradle CLI only sets the property on Gradle's own
    // JVM; the test JVM needs it forwarded explicitly -- same wiring as the Vulkan backend's.
    System.getProperty("AWAKE_RECORD_SNAPSHOTS")
        ?.let { systemProperty("AWAKE_RECORD_SNAPSHOTS", it) }
    // Each parity test creates and destroys both Vulkan and WebGPU native contexts; fork per class
    // prevents wgpu-native/GLFW driver collisions on macOS.
    setForkEvery(1)
}

// Renders every parity scenario to PNGs on headless Vulkan, for the PR evidence workflow:
//   ./gradlew :awake:engine:render:parity:captureRenderEvidence -Pevidence.dir=<dir>
tasks.register<JavaExec>("captureRenderEvidence") {
    group = "awake reports"
    description = "Render the parity scenarios to PNGs (headless Vulkan)."
    val desktopMain = kotlin.targets.getByName("desktop").compilations.getByName("main")
    dependsOn(desktopMain.compileAllTaskName, ":awake:backend:vulkan:bindings:buildDesktopNative")
    classpath = files(desktopMain.output.allOutputs, desktopMain.runtimeDependencyFiles)
    mainClass.set("com.awakekt.awake.render.parity.RenderEvidenceKt")
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) })
    useNagaShaderCompiler(this)
    jvmArgs("-Djava.library.path=${desktopNativeLibDir.get().asFile.absolutePath}")
    environment(desktopVulkanEnv)
    requireExclusiveGpu(this)
    args(
        providers.gradleProperty("evidence.dir")
            .orElse(layout.buildDirectory.dir("reports/render-evidence").map { it.asFile.absolutePath })
            .get(),
    )
}

// Camera Views need the actual sample plan and scene runtime, kept in the test source set.
val captureCanvasViewEvidence = tasks.register<JavaExec>("captureCanvasViewEvidence") {
    group = "awake reports"
    description = "Render transparent and clipped runtime camera Views (headless Vulkan)."
    val desktop = kotlin.targets.getByName("desktop").compilations
    val main = desktop.getByName("main")
    val test = desktop.getByName("test")
    dependsOn(test.compileAllTaskName, ":awake:backend:vulkan:bindings:buildDesktopNative")
    classpath = files(test.output.allOutputs, main.output.allOutputs, test.runtimeDependencyFiles)
    mainClass.set("com.awakekt.awake.render.parity.CanvasViewCoverageScenarioKt")
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) })
    useNagaShaderCompiler(this)
    jvmArgs("-Djava.library.path=${desktopNativeLibDir.get().asFile.absolutePath}")
    environment(desktopVulkanEnv)
    requireExclusiveGpu(this)
    args(providers.gradleProperty("evidence.dir").orElse(layout.buildDirectory.dir("reports/render-evidence").map { it.asFile.absolutePath }).get())
}
tasks.named("captureRenderEvidence") { finalizedBy(captureCanvasViewEvidence) }

// >>> text-clip-evidence
// Renders the text-clipping cases (a field, a layer, a sidebar, a font scale, a canvas) with and
// without their clips on the CPU rasterizer, and counts the ink the clips take away:
//   ./gradlew :awake:engine:render:parity:captureTextClipEvidence -Pevidence.dir=<dir>
// tools/fonts-tooling/text-evidence turns a base and a head capture into before/after sheets. The
// markers let its run_local.sh lay this block, with src/desktopTest/.../textclip, over an older
// checkout that predates it. Everything here is desktopTest-scoped: nothing reaches a published
// module. It draws on the CPU, so it needs neither the Vulkan natives nor a display.
kotlin.sourceSets.getByName("desktopTest").dependencies {
    implementation(project(":awake:compose:ui-testing"))
    implementation(project(":awake:ui:canvas"))
    implementation(project(":awake:ui:shadcn"))
}

tasks.register<JavaExec>("captureTextClipEvidence") {
    group = "awake reports"
    description = "Render the text-clipping cases to PNGs with lost-ink counts (CPU raster, no GPU)."
    val desktop = kotlin.targets.getByName("desktop").compilations
    val desktopMain = desktop.getByName("main")
    val desktopTest = desktop.getByName("test")
    dependsOn(desktopTest.compileAllTaskName)
    classpath = files(desktopTest.output.allOutputs, desktopMain.output.allOutputs, desktopTest.runtimeDependencyFiles)
    mainClass.set("com.awakekt.awake.render.parity.textclip.TextClipEvidenceKt")
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) })
    val fonts = rootProject.layout.projectDirectory.dir("awake/ui/font-atlas-generator/fonts")
    inputs.dir(fonts).withPropertyName("fonts").withPathSensitivity(PathSensitivity.RELATIVE)
    args(
        providers.gradleProperty("evidence.dir")
            .orElse(layout.buildDirectory.dir("reports/text-clip-evidence").map { it.asFile.absolutePath })
            .get(),
        fonts.asFile.absolutePath,
    )
}
// <<< text-clip-evidence

// LodParityTest simplifies its model's levels with the cook-time simplifier, as a cooked asset's are.
kotlin.sourceSets.getByName("desktopTest").dependencies {
    implementation(project(":awake:asset:mesh-lod"))
}

// #1676: the scene with an offscreen camera View under Vulkan synchronization validation, failing on
// any SYNC-HAZARD. Its own task, because the layer and its synchronization validation are switched on
// through the environment, which a test cannot set for itself; desktopTest leaves the class out.
val desktopSyncValidationTest = tasks.register<Test>("desktopSyncValidationTest") {
    group = "verification"
    description = "Run the offscreen View scene under Vulkan synchronization validation (#1676)."
    val desktopTestTask = tasks.named<Test>("desktopTest").get()
    testClassesDirs = desktopTestTask.testClassesDirs
    classpath = desktopTestTask.classpath
    filter { includeTestsMatching("*OffscreenViewSyncHazardTest") }
    requireExclusiveGpu(this)
    dependsOn(":awake:backend:vulkan:bindings:buildDesktopNative")
    useNagaShaderCompiler(this)
    jvmArgs("-Djava.library.path=${desktopNativeLibDir.get().asFile.absolutePath}")
    environment(desktopVulkanEnv)
    environment("AWAKE_VULKAN_VALIDATION", "1")
    environment("VK_KHRONOS_VALIDATION_VALIDATE_SYNC", "true")
    testLogging {
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
tasks.named<Test>("desktopTest") { filter { excludeTestsMatching("*OffscreenViewSyncHazardTest") } }
