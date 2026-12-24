/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
import com.awakekt.awake.build.tasks.AwakeRepositoryVerificationTask
import com.awakekt.awake.build.tasks.VerifyFeatureLayeringTask
import com.awakekt.awake.build.tasks.VerifyAllocationGatesTask
import com.awakekt.awake.build.tasks.VerifyCiTestCoverageTask
import com.awakekt.awake.build.tasks.VerifyCoroutineScopesTask
import com.awakekt.awake.build.tasks.VerifyHeadlessRuntimeTask
import com.awakekt.awake.build.tasks.VerifyInlinedQueriesTask
import com.awakekt.awake.build.tasks.VerifyKeepRulesTask
import com.awakekt.awake.build.tasks.VerifyMutableMapKeysTask
import com.awakekt.awake.build.tasks.VerifyPublishedArtifactsTask
import com.awakekt.awake.build.tasks.WaitForCoreCentralTask
import com.awakekt.awake.build.tasks.WaitForVulkanCentralTask
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication

plugins {
    id("com.awakekt.awake.plugin.release-cut")
}

val verifyFeatureLayering = tasks.register<VerifyFeatureLayeringTask>("verifyFeatureLayering") {
    group = "awake verification"
    description = "Reject a feature module whose main code depends on an awake:scene module."
    rootPath.set(layout.projectDirectory.asFile.absolutePath)
    mainSources.from(
        fileTree(layout.projectDirectory.dir("awake")) {
            include("**/src/*Main/**/*.kt", "**/src/main/**/*.kt")
            exclude("**/build/**")
        },
    )
    // The scene wrappers, the modules that compose and run whole projects or scenes, and a benchmark harness that
    // measures the scene by design.
    exemptModulePrefixes.set(listOf(":awake:scene", ":awake:project", ":awake:player", ":awake:ecs:benchmark"))
}

// The task's name before capabilities became features: CI, docs and agent guides may still call it.
tasks.register("verifyCapabilityLayering") {
    group = "awake verification"
    description = "Alias of verifyFeatureLayering, kept for one release."
    dependsOn(verifyFeatureLayering)
}

val verifyHeadlessRuntime = tasks.register<VerifyHeadlessRuntimeTask>("verifyHeadlessRuntime") {
    group = "awake verification"
    description = "Reject a GPU backend, window or content transport module on the path of a project played with no renderer."
    // What a game server or CI runner loads to play a project; the host passes backends in.
    modules.set(listOf(":awake:project", ":awake:project:runtime"))
    forbiddenModulePrefixes.set(listOf(":awake:backend", ":awake:engine:window", ":awake:project:transport"))
    // The ready-made content transports (transport-ktor, transport-browser) and any later sibling: the host
    // builds its own HTTP client and hands the transport to TokenAuthorizedFetch.
    forbiddenModuleNamePrefixes.set(listOf(":awake:project:transport-"))
}

// An ECS query handed a function object boxes every entity on Android and on nothing a warm JVM
// test can measure, so this holds the rule at the source (#1742).
val verifyInlinedQueries = tasks.register<VerifyInlinedQueriesTask>("verifyInlinedQueries") {
    group = "awake verification"
    description = "Reject an ECS query handed a function object, which boxes every Entity it visits."
    rootPath.set(layout.projectDirectory.asFile.absolutePath)
    mainSources.from(
        fileTree(layout.projectDirectory) {
            include("awake/**/src/*Main/**/*.kt", "samples/**/src/*Main/**/*.kt")
            exclude("**/build/**")
        },
    )
}

// An allocation gate reads the median of several windows through readAllocation: one that read a
// single window failed whenever the test thread allocated once inside it (#1592).
val verifyAllocationGates = tasks.register<VerifyAllocationGatesTask>("verifyAllocationGates") {
    group = "awake verification"
    description = "Reject a test that reads the thread's allocated bytes itself instead of through readAllocation."
    rootPath.set(layout.projectDirectory.asFile.absolutePath)
    testSources.from(
        fileTree(layout.projectDirectory) {
            include("awake/**/src/*Test/**/*.kt", "samples/**/src/*Test/**/*.kt")
            exclude("**/build/**")
        },
    )
    recordedReaders.set(layout.projectDirectory.file("test-support/allocation/direct-readers.txt"))
}

// A test class CI never runs only compiles, so a red test stays unseen on main (#1592).
val verifyCiTestCoverage = tasks.register<VerifyCiTestCoverageTask>("verifyCiTestCoverage") {
    group = "awake verification"
    description = "Reject a test class of a gated module that no CI step runs."
    rootPath.set(layout.projectDirectory.asFile.absolutePath)
    workflows.from(fileTree(layout.projectDirectory.dir(".github/workflows")) { include("*.yml") })
    // Each gated module's test task; its sources are at the task's project path (#1592).
    gatedModules.set(
        listOf(
            ":awake:compose:ui:desktopTest",
            ":awake:compose:foundation:desktopTest",
            ":awake:compose:ui-testing:desktopTest",
            ":awake:engine:window:desktopTest",
            ":awake:ai:desktopTest",
            ":awake:navigation:desktopTest",
            ":awake:net:api:desktopTest",
            ":awake:scene:authoring:desktopTest",
            ":awake:core:input:desktopTest",
            ":awake:net:server-ktor:desktopTest",
            ":awake:engine:render:passes2d:desktopTest",
            ":awake:asset:terrain:desktopTest",
            ":awake:core:geometry:desktopTest",
            ":awake:compose:runtime:desktopTest",
            ":awake:scene:document:desktopTest",
            ":awake:scene:world:desktopTest",
            ":awake:asset:shader-dsl:desktopTest",
            ":awake:asset:shaders:desktopTest",
            ":awake:ai:behavior:desktopTest",
            ":awake:net:prediction:desktopTest",
            ":awake:core:graphics2d:desktopTest",
            ":awake:core:expression:desktopTest",
            ":awake:core:diagnostics:desktopTest",
            ":awake:kit:terrain-layers:desktopTest",
            ":awake:compose:state:desktopTest",
            ":awake:physics:api:desktopTest",
            ":awake:scene:net:desktopTest",
            ":awake:engine:render:effects:desktopTest",
            ":awake:compose:game:desktopTest",
            ":awake:project:transport-ktor:desktopTest",
            ":awake:core:pool:desktopTest",
            ":awake:trail:desktopTest",
            ":awake:net:client-browser:desktopTest",
            ":awake:scene:trail:desktopTest",
            ":awake:engine:render:testing:desktopTest",
            ":awake:physics:ragdoll:desktopTest",
            ":awake:core:schema:desktopTest",
            ":awake:asset:texture-ktx:desktopTest",
            ":awake:world:desktopTest",
            ":awake:node-graph:desktopTest",
            ":awake:blueprint:desktopTest",
            ":awake:core:config:desktopTest",
            ":awake:core:logging:desktopTest",
            ":awake:core:state:desktopTest",
            ":awake:net:client-ktor:desktopTest",
            ":awake:ui:material3:desktopTest",
            ":awake:ui:game:desktopTest",
            ":awake:compose:di:desktopTest",
            ":awake:tailwind:desktopTest",
            ":awake:terrain:desktopTest",
            ":awake:core:settings:desktopTest",
            ":awake:core:math2d:desktopTest",
            ":awake:core:di:desktopTest",
            ":awake:core:color:desktopTest",
        ).associateWith { task -> task.removePrefix(":").substringBeforeLast(":").replace(':', '/') },
    )
}

val verifyCoroutineScopes = tasks.register<VerifyCoroutineScopesTask>("verifyCoroutineScopes") {
    group = "awake verification"
    description = "Reject a coroutine scope constructed outside an approved owner, and any GlobalScope use."
    rootPath.set(layout.projectDirectory.asFile.absolutePath)
    mainSources.from(
        fileTree(layout.projectDirectory.dir("awake")) {
            include("**/src/*Main/**/*.kt", "**/src/main/**/*.kt")
            exclude("**/build/**")
        },
    )
    // The lifetimes everything else runs under: the app, one scene session, one store, the game server host.
    approvedOwners.set(
        listOf(
            "awake/engine/platform/src/commonMain/kotlin/com/awakekt/awake/engine/platform/error/AppCoroutineScope.kt",
            "awake/scene/runtime/src/commonMain/kotlin/com/awakekt/awake/scene/runtime/session/SceneSession.kt",
            "awake/core/state/src/commonMain/kotlin/com/awakekt/awake/core/state/StoreScope.kt",
            "awake/core/state/src/commonMain/kotlin/com/awakekt/awake/core/state/Store.kt",
            "awake/core/state/src/commonMain/kotlin/com/awakekt/awake/core/state/ReducerStore.kt",
            "awake/net/server-ktor/src/commonMain/kotlin/com/awakekt/awake/net/server/host/ServerHost.kt",
            "awake/net/server-ktor/src/commonMain/kotlin/com/awakekt/awake/net/server/save/SaveScheduler.kt",
            "awake/net/server-ktor/src/desktopMain/kotlin/com/awakekt/awake/net/server/ktor/GameTransport.kt",
            "awake/net/server-ktor/src/desktopMain/kotlin/com/awakekt/awake/net/server/ktor/GameServerHostPlugin.kt",
        ),
    )
    baseline.set(layout.projectDirectory.file("config/coroutine-scopes-baseline.txt"))
}

val verifyMutableMapKeys = tasks.register<VerifyMutableMapKeysTask>("verifyMutableMapKeys") {
    group = "awake verification"
    description = "Reject Map/Set keys typed as a data class with mutable (var) primary-constructor properties (#1709)."
    rootPath.set(rootProject.projectDir.absolutePath)
    mainSources.from(
        layout.projectDirectory.dir("awake").asFileTree.matching {
            include("**/src/*Main/kotlin/**/*.kt")
            exclude("**/build/**")
        },
    )
    baseline.set(layout.projectDirectory.file("config/mutable-map-keys-baseline.txt"))
}

val verifyKeepRules = tasks.register<VerifyKeepRulesTask>("verifyKeepRules") {
    group = "awake verification"
    description = "Reject a class Awake's native code finds by name that no consumer keep rule keeps."
    moduleDirectories.set(
        rootProject.allprojects.filter { it.path.startsWith(":awake:") }.associate { it.path to it.projectDir.absolutePath },
    )
}

// Read once every module has been configured, so a dependency a convention plugin or an afterEvaluate block
// adds is seen as well as one in the build file. Plain values rather than a provider over the projects, so
// the task keeps working with the configuration cache.
gradle.projectsEvaluated {
    val declared = rootProject.allprojects
        .filter { it.path.startsWith(":awake:") }
        .associate { module ->
            module.path to module.configurations
                .associate { configuration ->
                    configuration.name to configuration.dependencies.withType(ProjectDependency::class.java).map { it.path }
                }
                .filterValues { it.isNotEmpty() }
        }
    verifyFeatureLayering.configure { projectDependencies.set(declared) }
    verifyHeadlessRuntime.configure { projectDependencies.set(declared) }
}

/**
 * Source checks that hang off `check`, the root's and each module's. No workflow runs `check`, so
 * until [awakeVerify] ran them they ran nowhere: `:awake:backend:webgpu:verifyBackendLayering` failed
 * on main from v0.54.0 with CI green (#1709).
 */
val rootSourceChecks = listOf(
    ":verifyRenderUniforms",
    ":verifyRenderContractBoundary",
    ":verifyClipSpaceUsage",
    ":verifyCapabilityBoundaries",
)
val moduleSourceChecks = setOf(
    "verifyBackendLayering",
    "verifyUiOwnership",
    "verifyRenderExtensibility",
    "verifyUiAuthoredUnits",
    "verifyUiTestLifecycle",
)

tasks.register<AwakeRepositoryVerificationTask>("awakeVerify") {
    group = "awake verification"
    description = "Run Awake's repository, documentation, publication, ownership and source-layering gates."
    dependsOn(verifyFeatureLayering, verifyHeadlessRuntime, verifyKeepRules, verifyCoroutineScopes, verifyInlinedQueries, verifyMutableMapKeys)
    dependsOn(verifyCiTestCoverage, verifyAllocationGates)
    dependsOn(gradle.includedBuild("build-logic").task(":verifyAwakePluginPublications"))
    dependsOn(rootSourceChecks)
    dependsOn(subprojects.map { module -> module.tasks.matching { it.name in moduleSourceChecks } })
}

val verifyPublishedArtifacts = tasks.register<VerifyPublishedArtifactsTask>("verifyPublishedArtifacts") {
    group = "awake release"
    description = "Verify Maven-local POM metadata and published native JAR contents."
}

// The coordinates a pinned family's metadata may name: what each publication is actually published as,
// so a constraint built from a project name where an artifact id was overridden is caught.
gradle.projectsEvaluated {
    val published = rootProject.allprojects.flatMap { module ->
        module.extensions.findByType(PublishingExtension::class.java)?.publications
            ?.withType(MavenPublication::class.java)
            ?.map { "${it.groupId}:${it.artifactId}" }
            .orEmpty()
    }.toSet()
    verifyPublishedArtifacts.configure { publishedModules.set(published) }
}

tasks.register<WaitForVulkanCentralTask>("waitForVulkanCentral") {
    group = "awake release"
    description = "Wait for a Vulkan release's metadata and platform files to be served by Maven Central."
}

tasks.register<WaitForCoreCentralTask>("waitForCoreCentral") {
    group = "awake release"
    description = "Wait for the Core release the WebGPU release pin depends on to be served by Maven Central."
}
