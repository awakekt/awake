# Maven coordinates and publication dependency graph

This page is the current Maven publication inventory. **It is maintained by hand:** a pull request
that adds, removes or re-wires a published module updates its row and the family counts below. Rows
are sorted by Gradle module path.

`awakeVerify` does not write the table, but it fails when the table drifts, and it guards two other
things it depends on:

- **Inventory.** The table has a row for exactly the published Gradle modules, the family counts
  below match its rows, and `website/docs/reference/modules.md` lists the same coordinates and
  states the same totals.
- **Publication closure.** Every published module's main-source `api` and `implementation` project
  dependencies must also be published.
- **Known coordinates.** Every `com.awakekt.awake:*` coordinate mentioned in active Markdown must
  belong to a published module.

```bash
./gradlew awakeVerify --no-configuration-cache
```

The Gradle modules listed here are published KMP root coordinates or single-platform artifacts; KMP
root publications may also publish platform-specific companion coordinates.

## Dependency guidance for consumers

Declare the Awake artifacts your code directly uses. Gradle and Maven follow the published metadata
to bring in their internal dependencies; consumers should not copy the entire closure into their own
version catalog. `api` edges expose dependency types on the published compile API. `implementation`
edges remain required runtime dependencies but are not part of the consumer-facing compile API.

Published artifacts are plain libraries with a sources jar and an empty documentation jar: AwakeKt
does not minify or obfuscate them. A consumer's release build does, with the consumer keep rules some
modules ship. [Release builds and optimization](../../website/docs/guides/release-builds.md) lists
each artifact type and the checks.

A CI closure failure means a published POM or Gradle module file would name an Awake project that has
no published artifact. Test-source dependencies are intentionally excluded.

## Release families

| Family | Published modules | Version source |
|---|---:|---|
| Core | 117 | Existing root `v*` tags and the shared Core release train |
| Vulkan | 3 | `vulkan-v*` tags; renderer, raw bindings, and Android JNI bridge move together |
| WebGPU release pin | 1 | Each root `v*` tag publishes `:awake:backend:webgpu` as `<release>-SNAPSHOT`, Core held strictly at the release; `main` publishes it on the Core train |

Vulkan snapshots pin the exact Core snapshot used for integration. Vulkan releases depend on an
exact, published non-snapshot Core release. The family workflow assigns that Core version to
non-Vulkan dependencies, and before release upload `verifyPublishedArtifacts
-Pawake.verifyPinnedCoreVersion` checks that every Core edge of the family's Gradle module metadata,
platform modules included, names exactly that release. The published POM and Gradle module metadata
carry the same exact dependency versions. No published Core module has a main-source dependency on
the Vulkan family.

`com.awakekt.awake:bom` is the Core family's alignment platform. It constrains every published Core
coordinate, root and per-target, to its own version, and is published with each Core release. Every
Core module depends on it at its own version, and so does the Vulkan backend at the Core release it
pins, so a Gradle build that holds two Core versions resolves all Core modules to the newest. Maven
builds import it in `dependencyManagement`. The Vulkan family and the WebGPU release pin are not
listed. See [the Core alignment BOM](../release-process.md#core-alignment-bom).

WebGPU is held out of Central releases while it builds on wgpu4k snapshots. Its release pin is the
WebGPU build a Core release's consumers use: built from the tagged commit, it depends on Core at
exactly the release and holds every published Core coordinate `strictly` there, so it cannot pull a
newer Core into a web build. No published module depends on WebGPU, so the pin's version changes no
other coordinate. Its wgpu4k (`io.ygdrasil`) builds are hosted by Awake, because Sonatype no longer
serves them; see [the wgpu4k pins](../release-process.md#the-wgpu4k-pins-are-hosted).

For development, use `0.1.0-SNAPSHOT` for the Vulkan family until its first `vulkan-vX.Y.Z` tag.
Commits after a family release use the next patch `-SNAPSHOT`; a family tag publishes only the three
Vulkan modules. Core `v*` releases and main snapshots do not publish or change their Vulkan versions.

## Publication inventory

| Coordinate | Gradle module | Release family | Direct main-source project dependencies |
|---|---|---|---|
| `com.awakekt.awake:ai` | `:awake:ai` | `core` | `api` → `:awake:ecs`; `api` → `:awake:core:math`; `api` → `:awake:core:schema`; `api` → `:awake:node-graph` |
| `com.awakekt.awake.ai:behavior` | `:awake:ai:behavior` | `core` | `api` → `:awake:ai`; `api` → `:awake:core:math`; `api` → `:awake:ecs`; `api` → `:awake:navigation` |
| `com.awakekt.awake:blueprint` | `:awake:blueprint` | `core` | `api` → `:awake:node-graph`; `api` → `:awake:ecs` |
| `com.awakekt.awake:bom` | `:awake:bom` | `core` | — (constraints only) |
| `com.awakekt.awake.asset:gltf` | `:awake:asset:gltf` | `core` | `implementation` → `:awake:core:image`; `implementation` → `:awake:core:io`; `implementation` → `:awake:core:math`; `implementation` → `:awake:core:geometry`; `implementation` → `:awake:core:animation` |
| `com.awakekt.awake.asset:mesh-lod` | `:awake:asset:mesh-lod` | `core` | `implementation` → `:awake:asset:gltf` |
| `com.awakekt.awake.asset:shader-compiler` | `:awake:asset:shader-compiler` | `core` | — |
| `com.awakekt.awake.asset:shader-document` | `:awake:asset:shader-document` | `core` | `api` → `:awake:asset:shader-dsl`; `api` → `:awake:asset:shaders`; `api` → `:awake:engine:render:contract`; `api` → `:awake:engine:render:passes`; `api` → `:awake:core:geometry`; `api` → `:awake:core:math` |
| `com.awakekt.awake.asset:shader-dsl` | `:awake:asset:shader-dsl` | `core` | `api` → `:awake:core:geometry`; `api` → `:awake:engine:render:contract` |
| `com.awakekt.awake.asset:shader-pack` | `:awake:asset:shader-pack` | `core` | `api` → `:awake:engine:render:contract`; `api` → `:awake:asset:shaders`; `api` → `:awake:engine:render:passes`; `api` → `:awake:asset:shader-dsl`; `api` → `:awake:asset:terrain` |
| `com.awakekt.awake.asset:shaders` | `:awake:asset:shaders` | `core` | `implementation` → `:awake:core:host`; `api` → `:awake:engine:render:contract`; `api` → `:awake:engine:render:passes`; `api` → `:awake:asset:shader-dsl` |
| `com.awakekt.awake.asset:sprite` | `:awake:asset:sprite` | `core` | `api` → `:awake:core:animation` |
| `com.awakekt.awake.asset:terrain` | `:awake:asset:terrain` | `core` | `api` → `:awake:core:color`; `api` → `:awake:core:geometry`; `api` → `:awake:core:image`; `api` → `:awake:core:math` |
| `com.awakekt.awake.asset:texture-ktx` | `:awake:asset:texture-ktx` | `core` | — |
| `com.awakekt.awake.asset:texture-ktx-loader` | `:awake:asset:texture-ktx-loader` | `core` | — |
| `com.awakekt.awake.backend:jolt` | `:awake:backend:jolt` | `core` | `api` → `:awake:physics:api`; `implementation` → `:awake:core:math` |
| `com.awakekt.awake.backend:vulkan` | `:awake:backend:vulkan` | `vulkan` | `implementation` → `:awake:engine:render:passes2d`; `implementation` → `:awake:core:graphics2d`; `implementation` → `:awake:core:math2d`; `implementation` → `:awake:core:color`; `implementation` → `:awake:core:host`; `implementation` → `:awake:core:image`; `implementation` → `:awake:core:input`; `implementation` → `:awake:core:logging`; `implementation` → `:awake:core:math`; `implementation` → `:awake:core:text`; `api` → `:awake:engine:render:contract`; `implementation` → `:awake:engine:render:passes`; `api` → `:awake:backend:vulkan:bindings`; `api` → `:awake:engine:platform`; `api` → `:awake:asset:shaders`; `implementation` → `:awake:asset:shader-compiler`; `api` → `:awake:engine:render:testing`; `implementation` → `:awake:asset:shader-pack` |
| `com.awakekt.awake:vulkan-kmp` | `:awake:backend:vulkan:bindings` | `vulkan` | `api` → `:awake:backend:vulkan:bindings:android-native` |
| `com.awakekt.awake:vulkan-kmp-android-native` | `:awake:backend:vulkan:bindings:android-native` | `vulkan` | — |
| `com.awakekt.awake.backend:webgpu` | `:awake:backend:webgpu` | `core`, `webgpu` | `implementation` → `:awake:engine:render:passes2d`; `implementation` → `:awake:core:graphics2d`; `implementation` → `:awake:core:math2d`; `implementation` → `:awake:core:color`; `implementation` → `:awake:core:host`; `implementation` → `:awake:core:input`; `implementation` → `:awake:core:math`; `implementation` → `:awake:core:text`; `api` → `:awake:engine:render:contract`; `implementation` → `:awake:engine:render:passes`; `api` → `:awake:asset:shaders`; `implementation` → `:awake:asset:shader-pack`; `api` → `:awake:engine:render:testing`; `api` → `:awake:engine:platform`; `api` → `:awake:engine:window` |
| `com.awakekt.awake.compose:assets` | `:awake:compose:assets` | `core` | `api` → `:awake:compose:runtime`; `api` → `:awake:compose:ui`; `api` → `:awake:core:io`; `implementation` → `:awake:core:logging` |
| `com.awakekt.awake.compose:di` | `:awake:compose:di` | `core` | `api` → `:awake:compose:runtime`; `api` → `:awake:core:di` |
| `com.awakekt.awake.compose:localization` | `:awake:compose:localization` | `core` | `api` → `:awake:compose:runtime`; `api` → `:awake:core:localization`; `implementation` → `:awake:core:logging` |
| `com.awakekt.awake.compose:foundation` | `:awake:compose:foundation` | `core` | `api` → `:awake:compose:ui` |
| `com.awakekt.awake.compose:runtime` | `:awake:compose:runtime` | `core` | — |
| `com.awakekt.awake.compose:game` | `:awake:compose:game` | `core` | `api` → `:awake:compose:foundation` |
| `com.awakekt.awake.compose:state` | `:awake:compose:state` | `core` | `api` → `:awake:compose:runtime`; `api` → `:awake:core:state` |
| `com.awakekt.awake.compose:ui` | `:awake:compose:ui` | `core` | `api` → `:awake:core:graphics2d`; `api` → `:awake:core:math2d`; `implementation` → `:awake:core:math`; `api` → `:awake:core:color`; `api` → `:awake:core:input`; `api` → `:awake:compose:runtime`; `api` → `:awake:core:text` |
| `com.awakekt.awake.compose:ui-testing` | `:awake:compose:ui-testing` | `core` | `api` → `:awake:compose:foundation`; `implementation` → `:awake:core:color`; `implementation` → `:awake:core:graphics2d`; `implementation` → `:awake:engine:render:testing`; `implementation` → `:awake:core:text` |
| `com.awakekt.awake.core:animation` | `:awake:core:animation` | `core` | `implementation` → `:awake:core:math` |
| `com.awakekt.awake.core:audio` | `:awake:core:audio` | `core` | `api` → `:awake:core:math`; `implementation` → `:awake:core:io` |
| `com.awakekt.awake.core:camera` | `:awake:core:camera` | `core` | `api` → `:awake:core:math` |
| `com.awakekt.awake.core:color` | `:awake:core:color` | `core` | — |
| `com.awakekt.awake.core:config` | `:awake:core:config` | `core` | — |
| `com.awakekt.awake.core:diagnostics` | `:awake:core:diagnostics` | `core` | `api` → `:awake:core:math`; `api` → `:awake:core:color` |
| `com.awakekt.awake.core:di` | `:awake:core:di` | `core` | — |
| `com.awakekt.awake.core:expression` | `:awake:core:expression` | `core` | — |
| `com.awakekt.awake.core:geometry` | `:awake:core:geometry` | `core` | `api` → `:awake:core:math` |
| `com.awakekt.awake.core:graphics2d` | `:awake:core:graphics2d` | `core` | `api` → `:awake:core:math2d`; `api` → `:awake:core:color`; `api` → `:awake:core:geometry` |
| `com.awakekt.awake.core:host` | `:awake:core:host` | `core` | — |
| `com.awakekt.awake.core:image` | `:awake:core:image` | `core` | — |
| `com.awakekt.awake.core:input` | `:awake:core:input` | `core` | — |
| `com.awakekt.awake.core:io` | `:awake:core:io` | `core` | — |
| `com.awakekt.awake.core:localization` | `:awake:core:localization` | `core` | `api` → `:awake:core:io`; `api` → `:awake:core:input`; `api` → `:awake:core:text`; `implementation` → `:awake:core:logging` |
| `com.awakekt.awake.core:lod` | `:awake:core:lod` | `core` | — |
| `com.awakekt.awake.core:logging` | `:awake:core:logging` | `core` | — |
| `com.awakekt.awake.core:math` | `:awake:core:math` | `core` | `api` → `:awake:core:math2d` |
| `com.awakekt.awake.core:math2d` | `:awake:core:math2d` | `core` | — |
| `com.awakekt.awake.core:particles` | `:awake:core:particles` | `core` | `api` → `:awake:core:math` |
| `com.awakekt.awake.core:pool` | `:awake:core:pool` | `core` | — |
| `com.awakekt.awake.core:schema` | `:awake:core:schema` | `core` | — |
| `com.awakekt.awake.core:spatial` | `:awake:core:spatial` | `core` | `api` → `:awake:core:math` |
| `com.awakekt.awake.core:settings` | `:awake:core:settings` | `core` | `api` → `:awake:core:config`; `api` → `:awake:core:io` |
| `com.awakekt.awake.core:state` | `:awake:core:state` | `core` | — |
| `com.awakekt.awake.core:text` | `:awake:core:text` | `core` | `implementation` → `:awake:core:math2d`; `implementation` → `:awake:core:color`; `implementation` → `:awake:core:logging` |
| `com.awakekt.awake:director` | `:awake:director` | `core` | `api` → `:awake:core:math`; `api` → `:awake:core:camera`; `api` → `:awake:core:color`; `api` → `:awake:core:input` |
| `com.awakekt.awake:ecs` | `:awake:ecs` | `core` | — |
| `com.awakekt.awake.editor:contract` | `:awake:editor:contract` | `core` | `api` → `:awake:core:math`; `api` → `:awake:core:input`; `api` → `:awake:core:state`; `api` → `:awake:core:di`; `api` → `:awake:plugin-archive` |
| `com.awakekt.awake.engine:bootstrap` | `:awake:engine:bootstrap` | `core` | `implementation` → `:awake:core:di`; `implementation` → `:awake:core:graphics2d`; `implementation` → `:awake:core:math2d`; `implementation` → `:awake:core:color`; `implementation` → `:awake:core:input`; `api` → `:awake:engine:platform` |
| `com.awakekt.awake.engine:compose` | `:awake:engine:compose` | `core` | `api` → `:awake:engine:platform`; `api` → `:awake:compose:ui`; `api` → `:awake:core:text` |
| `com.awakekt.awake.engine:platform` | `:awake:engine:platform` | `core` | `implementation` → `:awake:core:math2d`; `implementation` → `:awake:core:math`; `api` → `:awake:core:host`; `implementation` → `:awake:core:image`; `implementation` → `:awake:core:input`; `implementation` → `:awake:core:logging`; `api` → `:awake:engine:render:contract` |
| `com.awakekt.awake.engine.render:contract` | `:awake:engine:render:contract` | `core` | `api` → `:awake:core:graphics2d`; `api` → `:awake:core:text`; `implementation` → `:awake:core:color`; `implementation` → `:awake:core:math`; `api` → `:awake:core:geometry` |
| `com.awakekt.awake.engine.render:effects` | `:awake:engine:render:effects` | `core` | `api` → `:awake:engine:render:contract`; `api` → `:awake:core:color`; `api` → `:awake:core:geometry`; `api` → `:awake:core:graphics2d`; `api` → `:awake:core:math`; `implementation` → `:awake:asset:shader-dsl` |
| `com.awakekt.awake.engine.render:passes` | `:awake:engine:render:passes` | `core` | `implementation` → `:awake:core:graphics2d`; `implementation` → `:awake:core:math2d`; `implementation` → `:awake:core:color`; `api` → `:awake:core:math`; `api` → `:awake:engine:render:contract`; `implementation` → `:awake:engine:render:effects` |
| `com.awakekt.awake.engine.render:passes2d` | `:awake:engine:render:passes2d` | `core` | `api` → `:awake:engine:render:passes`; `api` → `:awake:engine:render:contract`; `api` → `:awake:core:math`; `api` → `:awake:core:graphics2d`; `implementation` → `:awake:engine:render:effects`; `implementation` → `:awake:core:color`; `implementation` → `:awake:core:geometry` |
| `com.awakekt.awake.engine.render:testing` | `:awake:engine:render:testing` | `core` | `implementation` → `:awake:core:color`; `api` → `:awake:engine:render:contract` |
| `com.awakekt.awake.engine:window` | `:awake:engine:window` | `core` | `api` → `:awake:engine:platform`; `api` → `:awake:core:input`; `implementation` → `:awake:core:logging`; `implementation` → `:awake:core:host` |
| `com.awakekt.awake.kit:terrain-layers` | `:awake:kit:terrain-layers` | `core` | `api` → `:awake:terrain`; `api` → `:awake:asset:shader-pack`; `api` → `:awake:core:io`; `implementation` → `:awake:core:image` |
| `com.awakekt.awake:navigation` | `:awake:navigation` | `core` | `implementation` → `:awake:core:math`; `implementation` → `:awake:core:color`; `api` → `:awake:ecs`; `api` → `:awake:world`; `api` → `:awake:asset:terrain`; `api` → `:awake:engine:render:contract` |
| `com.awakekt.awake:node-graph` | `:awake:node-graph` | `core` | — |
| `com.awakekt.awake:particles` | `:awake:particles` | `core` | `api` → `:awake:core:math`; `api` → `:awake:core:particles`; `api` → `:awake:ecs`; `api` → `:awake:engine:render:contract`; `api` → `:awake:engine:render:passes` |
| `com.awakekt.awake.net:api` | `:awake:net:api` | `core` | — |
| `com.awakekt.awake.net:client-browser` | `:awake:net:client-browser` | `core` | `api` → `:awake:net:api`; `implementation` → `:awake:core:logging` |
| `com.awakekt.awake.net:client-ktor` | `:awake:net:client-ktor` | `core` | `api` → `:awake:net:api` |
| `com.awakekt.awake.net:prediction` | `:awake:net:prediction` | `core` | `api` → `:awake:core:math` |
| `com.awakekt.awake.net:server-ktor` | `:awake:net:server-ktor` | `core` | `api` → `:awake:net:api`; `api` → `:awake:ecs` |
| `com.awakekt.awake.physics:api` | `:awake:physics:api` | `core` | `implementation` → `:awake:core:math`; `implementation` → `:awake:core:geometry` |
| `com.awakekt.awake.physics:ragdoll` | `:awake:physics:ragdoll` | `core` | `api` → `:awake:physics:api`; `api` → `:awake:core:animation`; `api` → `:awake:core:math` |
| `com.awakekt.awake:player` | `:awake:player` | `core` | `api` → `:awake:project:runtime`; `api` → `:awake:engine:bootstrap`; `api` → `:awake:engine:platform`; `api` → `:awake:core:io`; `api` → `:awake:core:input`; `api` → `:awake:core:localization`; `api` → `:awake:physics:api`; `api` → `:awake:scene:authoring`; `api` → `:awake:scene:runtime`; `implementation` → `:awake:backend:jolt`; `implementation` → `:awake:core:host`; `implementation` → `:awake:ecs`; `implementation` → `:awake:scene:binding`; `implementation` → `:awake:scene:controls`; `implementation` → `:awake:compose:ui` |
| `com.awakekt.awake:plugin-archive` | `:awake:plugin-archive` | `core` | — |
| `com.awakekt.awake:project` | `:awake:project` | `core` | — |
| `com.awakekt.awake.project:blueprint` | `:awake:project:blueprint` | `core` | `api` → `:awake:project:runtime`; `api` → `:awake:scene:blueprint` |
| `com.awakekt.awake.project:runtime` | `:awake:project:runtime` | `core` | `api` → `:awake:project`; `api` → `:awake:scene:authoring`; `api` → `:awake:scene:gltf`; `api` → `:awake:scene:character`; `api` → `:awake:scene:director`; `implementation` → `:awake:ai:behavior`; `implementation` → `:awake:scene:ai`; `api` → `:awake:core:geometry`; `api` → `:awake:core:io`; `api` → `:awake:core:localization`; `api` → `:awake:asset:shaders`; `implementation` → `:awake:asset:shader-pack`; `implementation` → `:awake:core:animation`; `implementation` → `:awake:core:math`; `implementation` → `:awake:particles`; `implementation` → `:awake:scene:particles`; `api` → `:awake:scene:audio`; `implementation` → `:awake:scene:shader`; `api` → `:awake:scene:binding` |
| `com.awakekt.awake.project:transport-browser` | `:awake:project:transport-browser` | `core` | `api` → `:awake:project` |
| `com.awakekt.awake.project:transport-ktor` | `:awake:project:transport-ktor` | `core` | `api` → `:awake:project` |
| `com.awakekt.awake.scene:ai` | `:awake:scene:ai` | `core` | `api` → `:awake:ai:behavior`; `api` → `:awake:scene:navigation`; `api` → `:awake:scene:scene-core`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding` |
| `com.awakekt.awake.scene:audio` | `:awake:scene:audio` | `core` | `api` → `:awake:core:audio`; `api` → `:awake:core:math`; `api` → `:awake:ecs`; `api` → `:awake:scene:scene-core`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding`; `api` → `:awake:core:io`; `implementation` → `:awake:core:logging` |
| `com.awakekt.awake.scene:canvas` | `:awake:scene:canvas` | `core` | `api` → `:awake:ui:canvas`; `api` → `:awake:ecs`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding`; `implementation` → `:awake:scene:scene-core`; `api` → `:awake:compose:runtime`; `api` → `:awake:compose:ui`; `api` → `:awake:core:io`; `implementation` → `:awake:core:logging`; `api` → `:awake:core:math`; `implementation` → `:awake:core:math2d`; `api` → `:awake:core:diagnostics`; `api` → `:awake:core:text`; `api` → `:awake:core:localization` |
| `com.awakekt.awake.scene:authoring` | `:awake:scene:authoring` | `core` | `implementation` → `:awake:core:graphics2d`; `implementation` → `:awake:core:math2d`; `implementation` → `:awake:core:color`; `implementation` → `:awake:core:input`; `api` → `:awake:scene:scene-core`; `api` → `:awake:scene:scene3d`; `api` → `:awake:scene:controls`; `api` → `:awake:scene:runtime`; `api` → `:awake:scene:audio`; `api` → `:awake:engine:bootstrap` |
| `com.awakekt.awake.scene:binding` | `:awake:scene:binding` | `core` | `api` → `:awake:ecs`; `api` → `:awake:core:logging`; `api` → `:awake:scene:document` |
| `com.awakekt.awake.scene.binding:processor` | `:awake:scene:binding:processor` | `core` | JVM build tool; KSP and KotlinPoet, no Core runtime dependency |
| `com.awakekt.awake.scene:blueprint` | `:awake:scene:blueprint` | `core` | `api` → `:awake:blueprint`; `api` → `:awake:scene:scene-core`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding`; `api` → `:awake:scene:physics`; `implementation` → `:awake:scene:scene3d`; `implementation` → `:awake:core:animation`; `implementation` → `:awake:scene:canvas` |
| `com.awakekt.awake.scene:character` | `:awake:scene:character` | `core` | `api` → `:awake:scene:physics`; `api` → `:awake:scene:controls`; `implementation` → `:awake:core:math` |
| `com.awakekt.awake.scene:controls` | `:awake:scene:controls` | `core` | `api` → `:awake:core:input`; `api` → `:awake:scene:scene-core`; `implementation` → `:awake:core:math`; `api` → `:awake:core:camera`; `api` → `:awake:scene:scene3d`; `api` → `:awake:compose:ui` |
| `com.awakekt.awake.scene:director` | `:awake:scene:director` | `core` | `api` → `:awake:director`; `api` → `:awake:core:math`; `api` → `:awake:core:camera`; `api` → `:awake:core:audio`; `api` → `:awake:core:input`; `api` → `:awake:core:io`; `implementation` → `:awake:core:animation`; `api` → `:awake:ecs`; `api` → `:awake:scene:scene-core`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding`; `api` → `:awake:scene:scene3d`; `api` → `:awake:scene:controls`; `api` → `:awake:scene:audio`; `api` → `:awake:particles`; `api` → `:awake:scene:particles`; `api` → `:awake:engine:render:effects` |
| `com.awakekt.awake.scene:document` | `:awake:scene:document` | `core` | `api` → `:awake:core:math`; `api` → `:awake:core:color`; `api` → `:awake:core:logging`; `api` → `:awake:core:host`; `api` → `:awake:core:io` |
| `com.awakekt.awake.scene:gltf` | `:awake:scene:gltf` | `core` | `api` → `:awake:scene:runtime`; `api` → `:awake:asset:gltf`; `api` → `:awake:core:color`; `api` → `:awake:core:geometry`; `api` → `:awake:core:io`; `implementation` → `:awake:asset:mesh-lod`; `implementation` → `:awake:asset:shader-pack`; `implementation` → `:awake:core:host`; `implementation` → `:awake:core:image`; `implementation` → `:awake:core:math` |
| `com.awakekt.awake.scene:navigation` | `:awake:scene:navigation` | `core` | `api` → `:awake:navigation`; `api` → `:awake:ecs`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding` |
| `com.awakekt.awake.scene:net` | `:awake:scene:net` | `core` | `api` → `:awake:net:prediction`; `api` → `:awake:scene:scene-core` |
| `com.awakekt.awake.scene:particles` | `:awake:scene:particles` | `core` | `api` → `:awake:particles`; `api` → `:awake:core:math`; `api` → `:awake:core:io`; `api` → `:awake:ecs`; `api` → `:awake:scene:scene-core`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding`; `api` → `:awake:engine:render:contract`; `implementation` → `:awake:engine:render:passes`; `implementation` → `:awake:core:geometry`; `implementation` → `:awake:core:image`; `implementation` → `:awake:core:logging` |
| `com.awakekt.awake.scene:physics` | `:awake:scene:physics` | `core` | `implementation` → `:awake:core:math`; `api` → `:awake:scene:scene-core`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding`; `api` → `:awake:scene:world`; `api` → `:awake:physics:api`; `api` → `:awake:core:animation`; `api` → `:awake:engine:render:contract` |
| `com.awakekt.awake.scene:runtime` | `:awake:scene:runtime` | `core` | `implementation` → `:awake:core:graphics2d`; `implementation` → `:awake:core:math2d`; `implementation` → `:awake:core:host`; `implementation` → `:awake:core:input`; `api` → `:awake:core:logging`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding`; `api` → `:awake:scene:scene-core`; `api` → `:awake:scene:world`; `api` → `:awake:scene:scene3d`; `api` → `:awake:core:math`; `api` → `:awake:core:audio`; `api` → `:awake:scene:audio`; `api` → `:awake:scene:particles`; `api` → `:awake:scene:worldtext`; `api` → `:awake:scene:trail`; `api` → `:awake:scene:scene2d`; `api` → `:awake:scene:shader`; `api` → `:awake:scene:canvas`; `api` → `:awake:ecs`; `api` → `:awake:engine:platform`; `api` → `:awake:engine:compose`; `api` → `:awake:core:text`; `api` → `:awake:core:localization`; `api` → `:awake:compose:ui`; `api` → `:awake:engine:render:contract`; `api` → `:awake:compose:runtime`; `api` → `:awake:compose:assets` |
| `com.awakekt.awake.scene:scene-core` | `:awake:scene:scene-core` | `core` | `api` → `:awake:core:math`; `api` → `:awake:ecs`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding` |
| `com.awakekt.awake.scene:scene2d` | `:awake:scene:scene2d` | `core` | `api` → `:awake:asset:sprite`; `implementation` → `:awake:core:animation`; `api` → `:awake:engine:render:passes`; `api` → `:awake:ecs`; `api` → `:awake:scene:scene-core`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding` |
| `com.awakekt.awake.scene:scene3d` | `:awake:scene:scene3d` | `core` | `implementation` → `:awake:core:graphics2d`; `implementation` → `:awake:core:math`; `implementation` → `:awake:core:pool`; `implementation` → `:awake:particles`; `api` → `:awake:core:color`; `api` → `:awake:core:diagnostics`; `api` → `:awake:core:spatial`; `api` → `:awake:core:lod`; `implementation` → `:awake:core:animation`; `api` → `:awake:scene:scene-core`; `api` → `:awake:scene:world`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding`; `api` → `:awake:engine:render:contract`; `api` → `:awake:engine:render:passes`; `api` → `:awake:asset:terrain`; `api` → `:awake:terrain`; `api` → `:awake:asset:shader-pack` |
| `com.awakekt.awake.scene:shader` | `:awake:scene:shader` | `core` | `api` → `:awake:asset:shader-document`; `api` → `:awake:asset:shaders`; `api` → `:awake:engine:render:contract`; `api` → `:awake:core:io`; `api` → `:awake:ecs`; `api` → `:awake:scene:scene-core`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding`; `implementation` → `:awake:core:math`; `implementation` → `:awake:core:image`; `implementation` → `:awake:core:logging` |
| `com.awakekt.awake.scene:world` | `:awake:scene:world` | `core` | `api` → `:awake:scene:scene-core`; `api` → `:awake:world` |
| `com.awakekt.awake.scene:worldstream` | `:awake:scene:worldstream` | `core` | `api` → `:awake:scene:world`; `api` → `:awake:scene:physics`; `api` → `:awake:scene:scene3d`; `api` → `:awake:scene:runtime`; `api` → `:awake:physics:api`; `api` → `:awake:asset:terrain`; `api` → `:awake:engine:render:contract`; `api` → `:awake:core:geometry`; `api` → `:awake:core:math`; `api` → `:awake:ecs` |
| `com.awakekt.awake.scene:trail` | `:awake:scene:trail` | `core` | `api` → `:awake:trail`; `api` → `:awake:core:math`; `api` → `:awake:ecs`; `api` → `:awake:scene:scene-core`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding`; `api` → `:awake:scene:scene3d`; `api` → `:awake:engine:render:contract`; `implementation` → `:awake:engine:render:passes`; `implementation` → `:awake:core:schema` |
| `com.awakekt.awake.scene:worldtext` | `:awake:scene:worldtext` | `core` | `api` → `:awake:worldtext`; `api` → `:awake:core:math`; `api` → `:awake:ecs`; `api` → `:awake:scene:scene-core`; `api` → `:awake:scene:document`; `api` → `:awake:scene:binding`; `api` → `:awake:scene:scene3d`; `api` → `:awake:engine:render:contract`; `implementation` → `:awake:engine:render:passes`; `implementation` → `:awake:core:schema` |
| `com.awakekt.awake:tailwind` | `:awake:tailwind` | `core` | `implementation` → `:awake:core:math2d`; `implementation` → `:awake:core:math`; `implementation` → `:awake:core:color`; `api` → `:awake:compose:foundation` |
| `com.awakekt.awake:terrain` | `:awake:terrain` | `core` | `api` → `:awake:asset:shaders`; `api` → `:awake:engine:render:contract` |
| `com.awakekt.awake:tilemap` | `:awake:tilemap` | `core` | `api` → `:awake:core:geometry`; `api` → `:awake:core:math` |
| `com.awakekt.awake.ui:canvas` | `:awake:ui:canvas` | `core` | `api` → `:awake:compose:runtime`; `api` → `:awake:compose:ui`; `api` → `:awake:core:math2d`; `api` → `:awake:core:math`; `api` → `:awake:core:text`; `api` → `:awake:core:schema`; `api` → `:awake:core:localization`; `implementation` → `:awake:compose:foundation`; `implementation` → `:awake:core:color`; `implementation` → `:awake:core:graphics2d`; `implementation` → `:awake:core:input`; `implementation` → `:awake:core:logging` |
| `com.awakekt.awake.ui:game` | `:awake:ui:game` | `core` | `api` → `:awake:compose:foundation`; `api` → `:awake:compose:game`; `api` → `:awake:core:color`; `implementation` → `:awake:core:graphics2d`; `implementation` → `:awake:core:input`; `implementation` → `:awake:core:math2d` |
| `com.awakekt.awake.ui:node-graph-canvas` | `:awake:ui:node-graph-canvas` | `core` | `api` → `:awake:node-graph`; `api` → `:awake:compose:foundation`; `implementation` → `:awake:core:color` |
| `com.awakekt.awake.ui:shadcn` | `:awake:ui:shadcn` | `core` | `implementation` → `:awake:core:graphics2d`; `implementation` → `:awake:core:math2d`; `implementation` → `:awake:core:math`; `implementation` → `:awake:core:color`; `implementation` → `:awake:core:input`; `api` → `:awake:tailwind`; `api` → `:awake:compose:foundation` |
| `com.awakekt.awake:trail` | `:awake:trail` | `core` | `api` → `:awake:core:math`; `api` → `:awake:core:color`; `api` → `:awake:core:geometry`; `api` → `:awake:engine:render:contract`; `api` → `:awake:engine:render:passes` |
| `com.awakekt.awake:world` | `:awake:world` | `core` | `api` → `:awake:ecs`; `api` → `:awake:core:diagnostics` |
| `com.awakekt.awake:worldtext` | `:awake:worldtext` | `core` | `api` → `:awake:core:math`; `api` → `:awake:core:color`; `api` → `:awake:core:text`; `api` → `:awake:core:geometry`; `api` → `:awake:engine:render:contract`; `api` → `:awake:engine:render:passes` |
