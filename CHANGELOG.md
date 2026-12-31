# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.108.0] - 2026-12-31

### Added

- **Simulate pinned cloth panels in `:awake:core:animation`.** `ClothGridSolver` advances a rectangular grid with moving anchors, gravity, wind, stretch and fold resistance, and sphere or capsule contacts. Spring bones and cloth share the same capsule projection, including particles exactly on the capsule axis.

### Fixed

- Configure the Jolt capacity regression explicitly so Android device tests cover 10,501 bodies without increasing production mobile limits.

## [0.107.1] - 2026-12-26

### Fixed

- Accept zero scene movement speeds so stationary actors can retain a controller, matching runtime movement behavior. Keep negative speeds invalid and expose the same range to editors.

## [0.107.0] - 2026-12-24

### Added

- Added `:samples:game-ui-showcase`, a runnable desktop and WasmJs starter sample demonstrating live theme and `Skin` switching across `:awake:ui:game` widgets (`Default Dark`, `Default Light`, `Bronze & Stone`, `Tactical Steel`, and bitmap `Retro 9-Slice` layered with `Skin + Skin`).
Added `ColorContrast` WCAG luminance/contrast helpers in `:awake:core:color`, plus `SurfaceStyle` (zero-allocation procedural surfaces), per-part `Skin.ink(...)` foreground overrides, and `Skin + Skin` layering in `:awake:compose:foundation`.
- Added `:awake:ui:game` (`com.awakekt.awake.ui:game`), a skinnable, themeable game UI design system built on `:awake:compose:foundation`, `:awake:compose:game`, and `:awake:core:color`, providing WCAG AA-verified `GamePalettes`, `GameMetrics`, `GameSkinKeys`, `GameTheme`, touch-aware controls (`Button`, `Input`, `Switch`, `Checkbox`, `Radio`, `Slider`, `TabBar`, `Pagination`, `Badge`, `EmptyState`, `SettingRow`), responsive chrome (`Window`, `Dialog`, `ListDetail`), and HUD primitives (`Gauge`, `Slot`, `UnitFrame`, `TooltipCard`).

## [0.106.0] - 2026-12-22

### Added

- **BringIntoView relocation, automatic `BasicTextField` IME auto-scroll, and procedural `Skin` parts.** Added `BringIntoViewModifierNode` and allocation-free `LayoutNode.bringIntoView` / `bringIntoViewViewportHash` to `:awake:compose:ui`, `BringIntoViewRequester` and `Modifier.bringIntoViewRequester` to `:awake:compose:foundation`, same-frame relocation re-placement in `LayoutTree`, `ScrollNode` responder support, and automatic bring-into-view for focused `BasicTextField`s when focus arrives or an enclosing scroll viewport shrinks (such as under `imePadding`). Extended `Skin` / `SkinBuilder` with sheet-free procedural `frame`, `states`, and `bar` drawing callbacks and `drawFrame` / `drawStates` / `drawBar` helpers, and wired `ShadcnProgressBar` so `ShadcnButton`, `ShadcnCard`, and `ShadcnProgressBar` support bitmap, procedural, and mixed `LocalSkin` definitions.
- **Audio voice throttling, Compose drag-and-drop, overlay window position persistence, and multi-viewport layout auditing.** Added zero-allocation `AudioVoiceThrottle` to `:awake:core:audio` to cap per-source cooldowns, per-clip bursts, and per-frame one-shot voices; added `DragDropState`, `Modifier.dragSource`, `Modifier.dropTarget`, `TouchDragScrollArbitrator`, `Modifier.emptyTouchDragScroll`, `OverlayWindowPlace`, `OverlayWindowPlaceStore`, `InMemoryOverlayWindowPlaceStore`, `OverlayWindowPlaceStore.scopedBy`, and `LocalOverlayWindowPlaceStore` to `:awake:compose:game`; and added clip-aware `ViewportLayoutAudit`, `ViewportSizeMatrix`, and shrinking-only `LayoutAuditBaseline` verification to `:awake:compose:ui-testing`.
- **Frame-thread coroutine queue (`:awake:core:host`)**: added `FrameQueue`, a `CoroutineDispatcher` whose queued work executes in FIFO order on the frame thread when `runQueued()` is called while deferring re-entrant dispatches to the next frame.
- **3D water swimming and shore climb assist (`:awake:scene:character`)**: added `SwimPhase`, `SwimProfile`, `SwimState`, `SwimMotion`, and `SwimShore` for zero-allocation surface buoyancy, head-submersion hysteresis, camera-pitch diving/climbing, deterministic world-space intent parity, and riverbank/dock shore-climb assist that rejects tall vertical walls.
- **Responsive window size classes and keyboard-stable HUD height (`:awake:compose:game`)**: added `WindowSizeClass`, `WindowSize`, `LocalWindowSize`, `WindowSizeBox`, `StableHudScaleHeight`, and `WindowInsets.scaledBy`.
- **Camera near-plane proximity fade, enclosed static-mesh escape, and spatial zone music controller.** Added zero-allocation `CameraNearSlab` to `:awake:core:camera` and composable `DitherFadeTracker` to `:awake:scene:controls` so characters and attached meshes fade cleanly before the camera near plane clips them without clobbering external occluder fades; added backface-confirmed `EnclosedMeshProbe`, deterministic `EnclosedMeshEscape`, and `MovementControl.hasMovementIntent` to `:awake:scene:character` to rescue characters trapped inside closed static mesh colliders; and added `ZoneMusicController`, `MusicZone`, and `RectMusicZone` to `:awake:scene:audio` for lazy-loaded, memory-evictable spatial BGM playback over both `AudioClip` and `MusicStreamSource`.

## [0.105.0] - 2026-12-21

### Changed

- **Spatial water/cloud tile chunking, terrain shadow/depth clipmap culling, per-instance mesh culling, IK/socket cull skips, and zero-allocation Core hot paths.** `StylizedWaterRenderFeature` and `CloudLayerRenderFeature` now partition large meshes into spatial `(X, Z)` index chunks (`64 m` water, `128 m` cloud) at load time so standing inside a region-wide sheet culls off-screen and out-of-range tiles and splits near `Standard` vs far `Fast` water tiles per cell; `TerrainRenderFeature` implements `ContentDepthSource.depthDrawRanges` so both Vulkan and WebGPU cull off-frustum clipmap blocks per shadow cascade and standalone `SceneDepth` pass; `SceneDrawCollector` and `SceneCullingCompiler` add per-instance frustum, occlusion, and shadow-caster culling for `InstancedMeshRenderer` and `InstancedSkinnedMeshRenderer` using flat `FloatArray` frustum planes; `IkSystem` and `SocketAttachmentSystem` skip characters culled from camera view; `ParticleDrawBuilder` pools draw commands, adds optional `maxDrawDistance` culling, and eliminates per-frame frustum/vector allocations alongside dormant leaf skips in `ParticleSystem`; `CelestialRenderFeature` skips full-screen draws when both bodies are hidden or outside the frustum, `SunFlareRenderFeature` adds camera-aware `needsSceneDepth(GpuPassInput)`, and `DepthFogRenderFeature`, `SkyboxCubemapRenderFeature`, `SkyboxRenderFeature`, `SunFlareRenderFeature`, `CelestialRenderFeature`, and `WorldTextRenderFeature` eliminate per-frame matrix/frustum/lambda allocations via `Mat4.invertInto` and `Frustum.writePlanes`.
- **Water and cloud frustum culling, distance LOD, and camera-aware `SceneDepth` demand.** `StylizedWaterRenderFeature` and `CloudLayerRenderFeature` now cull off-screen and beyond-range surfaces against camera frustum bounds with zero per-frame allocations, automatically switch distant water past `StylizedWaterLook.fastLodDistance` (default `120 m`) to the zero-texture `Fast` pipeline, cap/fade water smoothly at `StylizedWaterLook.maxDrawDistance` (auto-following linear `fogEnd` when `0f`), guard distant wave octaves (`> 140 m`) and `SceneDepth` fetches (`> 110 m`) in `AslStylizedWaterShader`, and skip the entire `SceneDepth` split/pre-pass via `RenderFeature.needsSceneDepth(GpuPassInput)` whenever water is off-screen or on `Fast` LOD.

### Fixed

- **Vulkan split main-depth pass preserves read-only depth on NVIDIA GPUs.** `createScenePostOpaqueRenderPass` now uses `VK_ATTACHMENT_STORE_OP_STORE` instead of `DONT_CARE` on its `DEPTH_STENCIL_READ_ONLY_OPTIMAL` depth attachment so drivers do not discard or skip Z-plane depth decompression during post-opaque `SceneDepth` sampling (eliminating blocky depth tiles on NVIDIA RTX hardware).

## [0.104.0] - 2026-12-18

### Changed

- **Bulk PCM upload, bounded zero-hash buffer cache, and stationary occluder caching.** Replaced `WebAudioPlayer`'s per-sample JS-to-Wasm PCM callback with a single bulk `wasmMemory` `Int16Array`/`DataView` transfer reusing `WebMusicStream`'s linear-memory writer, replaced its unbounded `HashMap<AudioClip, JsAny>` (which called `pcmBytes.contentHashCode()` on every `playSound`) with a 128-entry LRU cache keyed by `clip.id` with an `O(1)` reference-identity fast path, short-circuited unchanged volume setters, and lazily attached `StereoPannerNode` for center-panned stereo voices. Cached single-camera raycast hits and faded descendant meshes in `PhysicsOccluderFading` (with periodic refresh and immediate invalidation on camera/target movement or occluder changes) and added empty-map fast paths in `OccluderFader.step`/`clear`.

## [0.103.1] - 2026-12-17

### Fixed

- **Clear stale Compose UI focus on outside presses and stop idle arrow keys from grabbing focus.** `PointerInputDispatcher` now clears focus on primary and secondary presses outside the hit root (such as outside viewport or modal bounds), on secondary presses outside the currently focused node (while preserving focus when right-clicking inside it), and on primary presses that dismiss a `dismissOnOutsideClick` layer. `KeyInputDispatcher.handleFocusTraversal` now moves focus on arrow keys only when a node is already focused or a modal layer is open, leaving `Tab` / `Shift+Tab` and explicit `FocusOwner.moveFocus` entry unchanged.

## [0.103.0] - 2026-12-14

### Added

- **Performance, memory lifecycle, and frame-budget utilities across Core and render backends.** Added `FrameWorkBudget`, `ManagedLruCache`, and `SceneResourceScope` to `:awake:core:host`, `GpuUploadBudget` and `DynamicResolution.Integrated` / `HandheldsAndIntegrated` presets to `:awake:engine:render:contract`, opt-in `CompositionTelemetry` (`Composition.telemetry` and `traceCompositionScope`) to `:awake:compose:runtime`, backing atlas and effect-field CPU pixel release to `OpenTypeUiFontData`, and UI font-slot/cache eviction in both Vulkan and WebGPU `Renderer.trimMemory()`.

### Fixed

- **Clipped scroll overflow no longer intercepts sibling clicks.** `PointerInputDispatcher` now gates hit-testing on every `ScrollableNode` viewport rectangle, preventing invisible scrolled-off rows above or below a `verticalScroll` / `horizontalScroll` container from stealing clicks aimed at tab bars, headers, or footers.

## [0.102.0] - 2026-12-14

### Added

- Add multiplatform CPU layered RGBA8 texture compositor (`LayeredImageCompositor`, `ImageLayer`, `BlendMode`) in `:awake:core:image`, parallel-transport procedural 3D spline ribbon builder (`SplineRibbonBuilder`, `RibbonCrossSection`, `RibbonStrandSpec`) in `:awake:core:geometry`, and zero-allocation Verlet spring-bone secondary motion solver with sphere/capsule colliders (`SpringBoneSolver`, `SpringChainConfig`, `SpringCollider`) in `:awake:core:animation`.
- Add format-agnostic CPU morph-target baker (`MorphTarget`, `MorphTargetBaker`) in `:awake:core:geometry`, dynamic skeleton refitter and GPU skin compactor (`SkeletonRefitter`, `SkinCompactor`) in `:awake:core:animation`, and glTF 2.0 morph target reader + binary `.glb` writer (`GltfMorphTargetReader`, `GlbWriter`) in `:awake:asset:gltf`.
- Added `StrokeBrushRasterizer`, `RgbaCanvas`, `BrushSpec`, `DirtyRect`, and pure-KMP `PngEncoder` to `:awake:core:image` for interactive 2D/3D brush rasterization, mirror symmetry, flood fill, eyedropper sampling, and lossless PNG export.
- Added `MeshUvRaycaster` and `MeshUvHit` to `:awake:core:geometry` for zero-allocation ray-to-UV triangle intersection on raw buffers and `MeshGeometry`.
- Added `CpuMeshSkinner` to `:awake:core:animation` for zero-allocation 4-bone LBS vertex evaluation matching `AnimationPose.jointPalette`.

### Fixed

- Fixed `ShadcnSlider` in `:awake:ui:shadcn` to seek immediately on track press and track absolute pointer position while dragging instead of drifting with relative deltas.
- **Shader source text takes a tenth of the memory it did in the browser.** `shader-dsl`: WGSL emitted on wasm was kept as the tree of every piece `buildString` appended, about ten times the size of its characters, for as long as its pipeline lived; the emitter now hands back one flat copy. `shaders`: `aslShaderSet { clipSpace -> ... }` gives both backends the same `ShaderStages` when the two emitted sources match, instead of holding two copies of one text.

## [0.101.0] - 2026-12-13

### Added

- **A host that runs a scene's systems itself can reach its physics world.** `SceneSystemSet.physics` is the world the set's systems were built with (`SceneHostServices.physics`), the same one `runProject` steps, or null when the scene runs without physics. A game server ticking `LoadedProject.sceneSystems` can now raycast or shape-cast against the scene's static colliders, to place what it spawns clear of walls, without keeping a world of its own.

### Fixed

- `scene-runtime`, `project-runtime`: reload released glTF CPU images instead of drawing solid white when a `DetailPin` (`mipSkip = 0`) renderable shares an async load with a prewarm or an unpinned (`textureMipSkip > 0`) waiter.

## [0.100.0] - 2026-12-10

### Added

- **A character can be put back where an earlier step left it.** `CharacterController.rewind(transform, position, verticalVelocity)` places it at once, as `teleport` does, but standing if there is ground under it and rising or falling at the speed it had, so a server or rollback code replaying inputs from that step gets the same steps again: a jump pressed on the first one jumps, and a rise mid-jump carries on. `KinematicCharacterController.teleport(to, findGround)` does the ground half, with one sweep down, and `CharacterController.verticalVelocity` is now readable so replay code can record it.

## [0.99.0] - 2026-12-10

### Added

- **A held jump can hop again after each landing.** `SceneCharacterController.repeatJumpWhileHeld` (and `CharacterController.repeatJumpWhileHeld`, default `false`) lets a character whose jump action is held jump again once it has stood on the ground for a whole step, so a pack that wants hold-to-keep-hopping gets it without the touchdown pogo-hop the release rule fixed. `CharacterController.wasStanding` records whether it was standing when its last step began, for snapshot and restore.

## [0.98.0] - 2026-12-09

### Added

- Batch `unlit = true` and `AlphaMode.Masked` cutout skinned draws on `VertexFormat.PositionNormalColorUvSkin` into skinned-instanced color and masked shadow depth passes, separating lit/unlit, opaque/masked, and distinct `alphaCutoff` batches while preserving discard-free `solidOpaque` Early-Z routing for opaque draws.

## [0.97.0] - 2026-12-09

### Changed

- **Main-pass depth reuse for `SceneDepth` in `:awake:engine:render:passes`, `:awake:asset:shaders`, `:awake:backend:vulkan`, and `:awake:backend:webgpu`.** Single-sample full-viewport frames whose `SceneDepth` consumers run after opaque geometry (such as depth fog, stylized water, and sun flare) now split the main scene pass into an opaque store-depth phase followed by a read-only-depth post-opaque phase sampling the main depth attachment directly, eliminating the duplicate opaque geometry depth pre-pass and keeping the standalone `sceneDepthTarget` dormant.
- **Skinned crowd palette bandwidth, mobile `gpu:upscale`, and default PBR fragment optimizations across `:awake:engine:render:contract`, `:awake:scene:scene3d`, `:awake:engine:render:passes`, `:awake:engine:render:effects`, `:awake:asset:shader-pack`, `:awake:backend:vulkan`, and `:awake:backend:webgpu`.** Added monotonic `SkinnedPose.poseRevision` tracking, zero-copy `sourceJointPalette` forwarding in `SkinnedInstanceBatching`, unboxed float-bit comparison in `InstanceBatching`, and per-slot revision-tracked active-length GPU writes in Vulkan and WebGPU `SkinnedInstanceBuffer`; switched CAS upscale/sharpen and copy shaders to explicit LOD 0 (`textureSampleLevel`), adopted `VkAttachmentLoadOp.DONT_CARE` for full-target opaque swapchain upscale passes, and cached sampler bindings plus dirty-checked step uniforms in `VulkanImagePassExecutor`; and added `PbrChannelMask` encoding on `GpuMaterial` so textured and skinned PBR shaders skip neutral metallic-roughness, normal (+ screen-space TBN `perturbNormal`), occlusion, and emissive (+ `srgbToLinear` `pow`) work on albedo-only materials.

### Fixed

- **Android R8 binary-compatibility bridge for `JsonFloatArrayScope_desktopKt` in `:awake:core:io`.** Added `JsonFloatArrayScopeDesktopCompat.android.kt` mirroring `IoDispatcherDesktopCompat.android.kt` and `PlatformFileSystemDesktopCompat.android.kt`, resolving the `:awake:player:player-android:minifyReleaseWithR8` missing-class error when pure-JVM modules (`:awake:scene:document` `SceneLoader.decode`) inline `withExtractedJsonFloatArrays` against `io-desktop` and are consumed with `io-android`.

## [0.96.0] - 2026-12-09

### Added

- **Placement-only moving and hidden follower optimization in `:awake:ui:canvas`, `:awake:compose:foundation`, and `:awake:compose:ui` (#1512).** Replaced lambda-based follower layout/draw modifiers with dedicated `PlanningFollowersNode`, `FollowerPlacedNode` (using `DrawScope.withTranslationAndAlpha`), and draw-time-rotated `PinArrowPlacedNode` modifier nodes with `onDetach()` cleanup, retained `CanvasOverlayState` / `CanvasElementViewState` (decomposed into four modifier sub-caches) and `CanvasStyleTransition` state across frames with full `onForgotten()` cleanup, eliminated per-call `Styleable` semantics and leaf `SemanticsTree` list allocations, and added zero-allocation hex color parsing and plain-text fast paths.
- **Unboxed `PolledIntState` in `:awake:compose:runtime` and `:awake:compose:ui`.** Added `PolledIntState` (`readInt()` / `intValue` / primitive `getValue` delegate) with primitive `IntArray` tracking in `ReadObserver` so tracked reads and `isInvalid` checks never box `Integer` above JVM's `-128..127` cache, and switched `FrameClock`'s revision tracking from `PolledState<Int>` to `PolledIntState`.
- **Textured skinned instancing (`VertexFormat.PositionNormalColorUvSkin`) across `:awake:asset:shader-pack`, `:awake:asset:shaders`, `:awake:engine:render:passes`, `:awake:backend:vulkan`, and `:awake:backend:webgpu`.** Added PBR, `SimpleLit`, discard-free Early-Z solid companion, opaque shadow/scene-depth, and alpha-tested masked depth shader variants (`SkinnedInstancedTextured`, `SkinnedInstancedTexturedNoDeposit`, `SkinnedInstancedTexturedSimpleLit`, `SkinnedInstancedTexturedShadowDepth`, `SkinnedInstancedMaskedTexturedShadowDepth`) with shared `AslSkinning` helpers, `@group(3)` joint-palette and per-instance RGBA tint storage buffers, unified `DepthRenderKey.keyedCasterLayout()`, zero-allocation `skinnedInstancedTexturedPayload` uniform packing, and per-format Vulkan/WebGPU color and caster-depth pipeline routing.

### Changed

- **Inline offscreen UI layer recording without `vkWaitForFence` in `:awake:backend:vulkan`.** `Renderer.drawUiToTexture` and `Renderer.compositeUiTargets` (used by `GraphicsLayerCompositor` for blur, composite alpha, and destination-sampled blends) now enqueue offscreen UI passes to record inline at the start of the frame command buffer with proper image barriers, per-size/per-mode UBO caches, and deferred transient-target retirement, eliminating synchronous `vkWaitForFence(Long.MAX_VALUE)` CPU-GPU pipeline stalls during frames while preserving synchronous flushes for direct `readPixels` readback.
- **Merged unscaled 1.0x Scene + UI render pass in `:awake:backend:vulkan`.** Unscaled single-sample frames without swapchain post-passes or UI image passes now record Scene and UI inside a single `createScenePresentRenderPass` render pass using lazily built scene-pass-compatible `VkPipeline` handles in `UiRenderPipeline`, eliminating the full-resolution color DRAM store + `VkAttachmentLoadOp.LOAD` round-trip on mobile TBDR GPUs.

### Fixed

- **Vulkan, WebGPU, and `engine:compose` depth, bind-group, and UI staging hot-path fixes.** Switched WebGPU scene depth and MSAA color `storeOp` (when resolving) to `GPUStoreOp.Discard`, cached `WebGpuBindGroupHandle` in `Material.drawBindGroups` with full eviction, elided redundant UI pipeline binds in `WebGpuUiRunRecorder`, shared pass-scoped lazy `CascadeUniformSlots` / `CascadeUniformBuffers` with `try/finally` partial-construction cleanup, bound pre-resolved `GpuResolvedDraw.depthPipeline` directly with shared `PreparedDraw.resolvedDepthRenderKey()` fallback, replaced per-frame UI staging scans with zero-allocation `uiRuns` loops, and short-circuited empty-layer `GraphicsLayerCompositor` passes.
- **Compose UI/foundation, `passes2d`, and `scene:runtime` per-frame allocation fixes.** Deduplicated `ShapeOutlineCache` into `:awake:compose:ui` (removing the `:awake:compose:foundation` duplicate), cached `ShapeOutline` and rounded clip paths with `onDetach()` cleanup across `DropShadowNode`, `ShapeClipNode`, `GraphicsLayerBlockNode`, `BackdropEffectNode`, and background nodes, deferred `PaintScope.drawLayer` outline creation until `elevation > 0`, tracked structural `LayoutNode.subtreeLayerCount` across `NodeChildren` for an O(1) overlay-free fast-exit in `Painter.paintLayers`, skipped `strokeToFillPath` and `bounds()` in `DrawRunCoalescer` when no path clips are active, and reused `ProvidedLocals` (`SceneLocalsBinder`) and steady-state `SceneAppLifecycleRuntime.frameStats()`.
- **Scene3D and render-pass per-frame hot-path fixes.** Forwarded `canInstanceSkinned` through `RejectionCountingPreparer` in `SceneRenderPlanner3D`, excluded `ModularCharacterComponent` from `AnimationSystem` via a hoisted `FamilySpec` so modular rigs tick once and keep cull skipping and update-rate throttling, folded multi-material opaque depth casters in `DepthCasterFold` while keeping masked/cutout casters split with stable `InstanceGroupOrder` slot ordering, and replaced `SpatialIndexSystem`'s boxed `HashSet<Int>` with a stamp-backed `IntIdSet` gated on `Transform.worldVersion` plus `AutoCloseable` cleanup.

## [0.95.0] - 2026-12-09

### Added

- Added `WorldBonePoseSolver` for top-down model-space rotation delta solving and procedural clip baking, plus `measureContactLocomotionSpeed`, `findPeakForwardPhase`, and `rephaseBoneGroups` for contact-derived locomotion speed measurement and gait phase re-synthesis in `:awake:core:animation`.
- **Exposed `CharacterController.jumpWasHeld` as public run-time state.** Authoritative servers and rollback/replay code can now snapshot, restore, and preserve held-jump state across missing-input ticks and bunched input edges without client/server vertical desync.

## [0.94.0] - 2026-12-09

### Added

- Added `NavFootprint.Mesh` static triangle-mesh footprints, buffer-backed zero-allocation inline `PathRequest` / `PathRequestSystem` routing into `NavPath`, `navSurfaceDebugLines` / `NavSurfaceDebugWriter` visualisers, and multi-layer heightfield surfaces (`NavWalkableSurface`, `NavLayeredSurfaceTile`, `bakeLayeredNavSurface`) supporting bridges and stacked floors in `:awake:navigation` (#1810).

### Changed

- Cut Android and JVM scene load-time allocations across binary/glTF readers, resource byte loading, and terrain JSON decoding: direct little-endian reads in `BinaryReader.read*LeAt` and `GltfAccessorReader`, pre-sized geometry assembly in `GltfGeometry`, exact-length reads in `readResourceBytes` and `player-android`, and zero-string-allocation terrain height scanning via `JsonFloatArrayScanner` (`SceneLoader` + `TerrainSamplesSerializer`) (#2011).
- Unified Vulkan and WebGPU `ResolvedDrawCache` into `:awake:engine:render:passes`, eliminated per-draw allocations on the whole-block uniform packing path (`DrawBlockWriters`, `DrawUniformPlan`, `PbrUniforms`, `GpuShadowUniforms`), removed unused legacy Vulkan `prepareGpuDraws` / `recordCommandBuffer` paths, and hardened `TickCodecAllocationProbe` under `-XX:-DoEscapeAnalysis` (#1742).

### Fixed

- **Held jump input no longer pogo-hops or freezes airborne locomotion clips.** `CharacterControllerSystem` now requires `MovementControl.jump` to be released before launching another jump (and tracks held jump across `CharacterMotionMode.Free`), so holding Jump through touchdown restores `GroundContact.grounded` and resumes ground locomotion cleanly instead of re-launching on the landing tick with a frozen mid-air pose.
- Enabled `-XX:-DoEscapeAnalysis` centrally for every KMP library's `desktopTest` suite and enforced it inside `readAllocation`, fixed `SkinPartResolveAllocationTest` and companion `compose:foundation` / `project:runtime` / `net:server-ktor` allocation tests under escape-analysis-off execution, and removed `Entity` boxing on spent one-shot particle emitters in `ParticleSystem` (#1560).
- Fixed same-frame UI wheel ownership so `GameplayInput` and `CameraSystem` see this frame's UI pointer and scroll claims (including scrollers at their end and interactive non-scrolling panels via `InputOwnership.isPointerOverUi`) before simulation advances (#1851), and fixed Android frame-thread rebinding and exception-safe teardown in `SceneSession.ready()` and `AndroidSurfaceRenderLoop` (#1853).

## [0.93.0] - 2026-12-09

### Added

- **Character animation post-processing, zero-allocation twist-bone solving, mocap foot-lock cleanup, skin-weight mirroring, and UV transfer in `:awake:core:animation` and `:awake:core:geometry`.** Added `MeshGeometry.auditSkinWeightSymmetry` / `MeshGeometry.mirrorSkinWeights` for left/right skin-weight diagnostics and spatial-grid repair, `MeshGeometry.transferUvs` for normal-weighted seam-preserving UV and smooth-normal projection onto remeshed or Catmull-Clark subdivided geometry, `AnimationClip` post-processing utilities (`trim`, `makeLoopable`, `mirror`, and `extractRootMotion`), zero-allocation `swingTwistDecompose` + `TwistBoneSolver` for axial roll distribution, and `AnimationClip.pinPlantedFeet` for Two-Bone IK mocap foot-skate cleanup.
- Added volume-preserving Dual-Quaternion Skinning (`SkinningMode`, `DualQuaternionSkinning`, zero-allocation `AnimationPose.dualQuaternionPalette` / `jointPalette(skin, mode)`, wave-uniform GPU ASL vertex skinning across all skinned/instanced/shadow-depth shaders on Vulkan and WebGPU, and `SkinnedPose.skinningMode` scene integration) plus topology-detected clavicle follow-through and smoothstep-clamped upper-limb twist in `PoseLandmarkSolver`.
- **Cross-skeleton animation retargeting, 3D pose-landmark clip reconstruction, and skin-weight transfer in `:awake:core:animation` and `:awake:core:geometry`.** Added zero-allocation `AnimationRetargeter` (bind-pose-invariant slot retargeting with automatic T-pose/A-pose limb alignment, axis rotation, scaled hips translation, and clip baking), `PoseLandmarkSolver` + `HumanoidLandmarkFrame` (including a 33-point MediaPipe world-landmark adapter for converting 3D video pose tracks directly into smooth, floor-grounded `AnimationClip`s on any humanoid skeleton), and `MeshGeometry.transferSkinWeights` / `MeshGeometry.smoothSkinWeights` (spatial-grid barycentric surface weight transfer with automatic skinned `VertexFormat` upgrade and UV-seam-safe Laplacian weight smoothing).
- **Shared `wasmJs` `ArrayBuffer <-> ByteArray` 32-bit word-copy helpers in `:awake:core:io`.** Exposed public `ArrayBuffer.copyToByteArray()` and `ByteArray.toArrayBuffer()` using 32-bit `Int32Array` bulk transfers with `Int8Array` tail handling, deduplicated internal copies in `:awake:project` and `:awake:project:transport-browser`, and added `wasmJsTest` round-trip coverage across empty, unaligned, aligned, signed-byte, and multi-megabyte buffers.

### Fixed

- Fixed `AnimationClip.mirror` to reflect translations and rotations through each bone's bind-pose world basis so rigs with non-identity bind rotations stay upright and mirror anatomically across the target plane.

## [0.92.0] - 2026-12-08

### Added

- **Zero-allocation `BitFlags` and `EnumBitFlags` utilities in `:awake:core:state`.** Added `@JvmInline value class BitFlags` and `EnumBitFlags` extensions for allocation-free 32-bit state bitmasks (`has`, `with`, `without`, `toggle`, `hasAll`, `hasAny`, `or`, `and`, `xor`) across KMP targets.
- Extended `DetailPin` to inherit through `Transform.parent` hierarchies (in addition to `SocketAttachmentComponent`) and exposed `World.isDetailPinned(entity)`.
- Extended `SceneAssetLibrary` with per-`mipSkip` material caching and automatic `DetailPin` exemption (`mipSkip = 0`), including asynchronous live upgrade/downgrade when `DetailPin` is added or removed at runtime and `SpawnedModels` reload awareness for `releaseAfterUpload` glTF assets.
- **Zero-allocation IK solvers, pose layering, rig validation/healing, and ECS `IkSystem`.** Added `SplineIkSolver` (with Bishop parallel transport and volume-preserving stretch), `TwoBoneIkSolver`, `FabrikIkSolver`, constrained `CcdIkSolver`, `LookAtIkSolver`, and bipedal `FootPlacementSolver` (backed by ancestor-only topological FK in `IkPoseWorkspace`), plus `BoneMask`, `AnimationPose.blendMasked` / `blendAdditive`, `AnimationPlayer.latestPose`, `Skeleton.validate` / `detectProfile`, `RigHealer`, and `:awake:scene:scene3d`'s `IkRig` / `IkSystem`.
- **Quad retopology, quad simplification, isotropic remeshing, and skin-preserving mesh repair in `:awake:core:geometry`.** Added `MeshQuadrangulator` (`quadrangulate`, diagonal-free `quadWireframeEdges`, `toTriangles`, `subdivideCatmullClark`), `QuadSimplifier` (2x2 checkerboard `unsubdivide`, QEM quad-chord `simplify`, and `MeshGeometry.simplifyQuads`), unboxed `MeshRemesher`, `MeshTopologyReport` (`auditTopology`), and attribute-/skin-preserving `MeshRepair` (`recomputeNormals`, `computeTangents`, `fixWinding`, `weld`, `simplify`), plus the interactive `fk-vs-ik` showcase in `:samples:engine-showcase`.

## [0.91.0] - 2026-12-07

### Added

- **Mobile Web and Android audio reliability hardening in `:awake:core:audio`.** `WebAudioPlayer` now sets `navigator.audioSession.type = 'playback'` when supported, keeps persistent trusted unlock listeners (`touchend`, `pointerup`, `click`, `keydown`, and non-touch `pointerdown`) with 1-sample silent `AudioBufferSourceNode` + `AudioContext.resume()` and `visibilitychange` / `pageshow` / `focus` recovery, and reuses a single page-wide `HTMLAudioElement` primed with a 46-byte silent WAV data URI with atomic `src` swaps, in-flight `play()` token guarding, `muted` mirroring for read-only `volume`, and `pendingPlay` retry. `AndroidAudioPlayer` now enforces an aggregate `MODE_STATIC` PCM byte budget (512 KiB default) and per-clip threshold (256 KiB default) with automatic `AudioTrack.MODE_STREAM` SFX fallback (32 KiB ring buffer, dual-owner `release()` ref-counting, sample-rate-aware tail drain wait, and live volume/pan sync), supports optional disk-backed content-addressed music streaming via `musicCacheDir` (`<cacheDir>/audio-streams/<sha256>.<ext>` with LRU pruning), and serializes `playMusic`, `playMusicStream`, `stopMusic`, and `dispose` through a single music executor and generation counter.

## [0.90.0] - 2026-12-07

### Added

- Added `EmbeddedScene`, `EmbeddedSceneSpec`, `EmbeddedSceneHost`, `SceneViewport`, and `rememberEmbeddedScene` in `:awake:scene:runtime` for embedding isolated 3D scenes inside Compose UI:
  - `EmbeddedScene` (`AutoCloseable`) owns an isolated `World`, `SceneSchedule` (with reverse `AutoCloseable` system disposal on `close()`), `SceneComponentRegistry`, optional default camera/lens, and built-in async `ScenePrewarm` settlement, dead-node pruning, and reverse cleanup, plus `EmbeddedScene.headless(...)` for GPU-free JVM tests.
  - `EmbeddedSceneHost` is exposed on `SceneAppLifecycleRuntime.embeddedScenes` (`createEmbeddedScene { ... }`) and automatically registered in `SceneSession.container` for `SceneBridge`s, DI singletons, and Compose screens.
  - `SceneViewport` renders offscreen `CanvasViews` / `EmbeddedScene` textures at draw-time pixel size without `BoxWithConstraints` (preserving `skipUnchangedComposition`, `skipUnchangedMeasure`, target caching, transparent coverage, and `OnRequest`/`Always` refresh modes), paired with `rememberEmbeddedScene` (`DisposableEffect` auto-disposal).

## [0.89.0] - 2026-12-06

### Added

- Added declarative UI and reactive scene-state primitives across `:awake:core:state`, `:awake:compose:runtime`, `:awake:compose:di`, `:awake:compose:game`, `:awake:scene:runtime`, and `:awake:scene:authoring`:
  - `FrameEventQueue`, `FrameEventRouter`, `StateFingerprint`, `RevisionGate`, `ProjectedStore`, and `ContextualEffectDrainer` helpers (`bindWhenChanged`, `bindProjected`, `onRevision`, `drainEvents`).
  - Synchronous, frame-driven `DisposableEffect` (1–3 fixed keys) and `SideEffect` in `:awake:compose:runtime`.
  - Auto-closing `ProvideChildContainer`, `rememberContainer`, and `rememberScoped` in `:awake:compose:di`.
  - Reactive, unstyled `OverlayWindowStack` and `OverlayWindowHost` (Z-order, click-to-front, docking, Escape dismissal) in `:awake:compose:game`.
  - Scene-scoped `SceneSession.container` (`di { ... }` DSL, automatic `ProvideContainer`, deterministic disposal) and `WorldEventBus` (`world.emitEvent(...)` + `drainWorldEvents`).
- Added `derivedStateOf` in `:awake:compose:runtime` for lazily cached, read-tracked derived state that skips outer recomposition when derived outputs are unchanged.
- Added `DrainEffects` in `:awake:compose:state` and `EffectSource.hasPendingEffects` in `:awake:core:state` for synchronous pure-UI effect draining that stays compatible with `skipUnchangedComposition`.
- Added `ContextualEffectDrainer.collect(scope, flow)` for thread-safe bounded Flow-to-frame-thread delivery and optional `fingerprint` revision gating on `ContextualEffectDrainer.bindProjected`.
- Added modal dialog layers (`modal`, `dismissOnOutsideClick`, `dismissOnEscape`, `modalScrim`) and automatic `Escape` front-window dismissal (`closeOnEscape`) to `OverlayWindowHost` in `:awake:compose:game`.
- Fixed `ComposeHost` keeping `InputOwnership.isModalOpen` sticky after a modal closes via keyboard (`Escape`) without subsequent pointer motion.

## [0.88.0] - 2026-12-04

### Fixed

- **Bound UI/audio/particle/glTF caches under memory pressure and fix mobile SimpleLit emissive washout, WebGPU error surfacing, and Vulkan `VK_ERROR_TOO_MANY_OBJECTS` exhaustion.**
  - Added LRU bounds (`maxCachedImages`, `maxCachedEntries`) and `trimMemory()` hooks to `AssetImages`, `AssetLoads`, `SceneUiAssets`, `SceneAssetLibrary`, `GltfAssetResolver`, `CollisionMeshSource` / `MeshColliderSystem`, and Vulkan's `uiRunCache`, with `SceneAppLifecycleRuntime` draining `uiAssets.trimMemory()` on `MemoryPressure` and `ProjectScene` holding preloaded models across instantiation so low-RAM devices do not evict models mid-preload.
  - Modulated `SimpleLit` `emissiveFactor` by decoded `baseColorTexture` (keeping zero extra texture fetches or bindings) so transparent/black borders on emissive effects do not render as solid white squares on mobile GPUs.
  - Added binary-compatible `launchWebGpuGame` / `runBrowserCanvas` `onError` overloads and wired browser startup, frame, uncaptured WebGPU error, and unexpected device-loss failures to `Logger`, `AppErrorHandler`, and `onError`.
  - Added `Scene.attachRenderableComponents(onFailure, factory)` for per-entity error isolation while preserving the existing fail-fast overload.
  - Treated `VK_ERROR_TOO_MANY_OBJECTS` as allocation exhaustion in Vulkan `allocateMemoryWithFallback` (reclaiming empty slabs once and falling back across remaining allowed memory types) and pooled `DynamicMesh`, `InstanceBuffer`, `AlphaInstanceBuffer`, `FrameInstanceBuffer`, `SkinnedInstanceBuffer`, and `HostBuffer` through `HostUniformMemoryPool`.

## [0.87.6] - 2026-12-02

### Fixed

- Fixed `StylizedWater` depth-foam sampling clamping negative vertical/ray depth to zero (which caused foam to flood water surfaces in front of taller geometry, around foreground MSAA silhouettes, and when viewed from underwater), added contact-foam distance fade, extended shallow-to-deep water clarity absorption, and softened foam feathering and Fresnel reflection opacity.

## [0.87.5] - 2026-12-01

### Fixed

- **Building a texture's mip chain no longer allocates per texel.** `TextureAsset.mipChain` built two ranges for every output texel of every level and walked an iterator over each to count it. A 256 x 256 RGBA texture's chain allocated 3,058,840 bytes for 87,380 bytes of levels; it now allocates 87,912. In a private consumer pack's traced phone run this was the largest single source of garbage while a scene's textures loaded, about a fifth of everything the run allocated. The levels' bytes are unchanged.

## [0.87.4] - 2026-11-30

### Fixed

- **Vulkan startup no longer crashes when the driver omits `VK_EXT_debug_utils`.** `GraphicsDevice` now catches `VK_ERROR_EXTENSION_NOT_PRESENT` when creating the optional debug utils messenger, logs a warning, and continues with `debugUtilsMessenger = 0L` instead of aborting device initialization on Android 14/15 devices.
- Removed JVM-only `Throwable.initCause` call from common Vulkan `enrichAllocationError` so iOS Kotlin/Native targets (`iosArm64`, `iosSimulatorArm64`) compile cleanly.

## [0.87.3] - 2026-11-30

### Fixed

- **Thread-safe `Input` accumulator across UI and render threads.** Guarded `Input`'s mutable touch, pointer, key, text, IME, clipboard, pinch, and gamepad state behind a re-entrant `InputLock` (with `@Volatile` focus/snapshot visibility and zero-cost inlining on Wasm), batched Android multi-pointer `MotionEvent` and gamepad axis updates atomically against `updateSnapshot()`, and cleared `Finger.released` when a lifted pointer id touches down again in the same frame.
- Fixed Vulkan `vkAllocateMemory` startup and runtime out-of-memory crashes on small-VRAM integrated GPUs by falling back across remaining allowed `memoryTypeBits` (including shared system memory) without retrying already-exhausted heaps, preferring non-`DEVICE_LOCAL` memory for CPU staging buffers, and attaching `VkResult` and allocation size metadata to thrown `VkResultException` messages.

## [0.87.2] - 2026-11-28

### Changed

- Point the `Plugins consumer` CI job and `tools/check_plugins_consumer.sh` at `awakekt/game-kits` (`kits/*/*`, `docs/scorecards/hud*.md`, `-Pgame.kits.android=false`, and `kitScorecard` / `kitScorecardReport`).
- **Live GitHub star count and YouTube link on `awakekt.com`.** Added a live GitHub Star button (desktop and mobile) to the `awakekt.com` header, hero, and `/brand/` page via `site-stars.js`, set `repo_name: awakekt/awake` in MkDocs so docs display live star counts, and linked the official `@awakekt` YouTube channel across footers, `llms.txt`, and Organization structured data.

### Fixed

- **Reload unpreloaded `gltf-material:` models during scene prewarm and eliminate per-frame prewarm queue allocations (#2001).** `GltfAssetResolver.loadMaterial()` now reloads the backing `.glb`/`.gltf` model when it is not yet preloaded in the active resolver (such as after an in-place scene switch in `ProjectSceneRunner.switchTo()` or `GltfSceneRetention` LRU eviction while the GPU mesh remains built or retained in `SceneAssetLibrary`), preventing spurious `No scene material named 'gltf-material:...'` prewarm errors and first-draw hitches. Eliminated intermediate collection allocations in `GltfAssetResolver.loadMaterial()` / `releaseUploadedImages()` and per-frame snapshot, closure, iterator, and label allocations in `ScenePrewarmQueue` and `SceneAssetLibrary`.

## [0.87.1] - 2026-11-28

### Fixed

- **Fix upside-down 3D particle sprite UVs in `ParticleContentSystem`.** Updated `ParticleContentSystem`'s shared unit quad UVs (`y = -0.5 -> v = 0`, `y = +0.5 -> v = 1`, matching `SpriteRenderBatch`) so decoded PNG/JPEG sprites loaded via `loadParticleImages` / `loadParticleSprites` (which decode bottom-up across Desktop, Android, and Web) render right-side up on both Vulkan and WebGPU.
- **Exclude transparent draws from `SceneDepth` pre-pass.** Vulkan (`GpuPassExecutor.prepareDepthDraws`) and WebGPU (`RendererMaskTarget.recordSceneDepthPass`) now render only opaque draws (`input.resolvedOpaqueDraws`) into the camera-space `SceneDepth` target so transparent/additive billboards (such as weapon glow and skill VFX quads) no longer punch false depth squares into depth-reading effects like `StylizedWater`, `DepthFog`, and `SunFlare`.

## [0.87.0] - 2026-11-28

## [0.86.0] - 2026-11-28

### Added

- **2D sprite locomotion & Blueprint sprite animation.** Added `SceneSpriteLocomotion` (`"component": "sprite_locomotion"`), `SpriteLocomotion`, and zero-allocation `SpriteLocomotionSystem` in `:awake:scene:scene2d` to switch `idle`/`walk`/`run`/`jump`/`fall` sprite clips and flip horizontal facing from entity motion and ancestor `GroundContact`, extended Blueprint `animation.play` to also drive 2D `SpriteClips`, and added R8 shrinking and obfuscation (`:awake:player:player-shell:desktopObfuscate`) for the prebuilt macOS desktop player (`scripts/package-macos-player.sh`).

## [0.85.0] - 2026-11-28

### Added

- Added `CoreSceneContent.TerrainClipmapConfig`, an additive `TerrainContentSystem` / `terrainContentFeature` clipmap override, and `PagedTerrainLayers.contentFor(quality, clipmapConfig, includeSurfaceDeposit)` so projects can opt into lighter mobile clipmap presets (`TerrainClipmapConfig.Mobile` / `Compact`) while preserving authored level-0 `baseSpacing` for heightfield collider parity.
- **Zero-allocation client prediction & ECS networking boilerplate.** `:awake:net:prediction` adds `CorrectionKind`, reusable `MutableCorrection` with `reconcileInto(...)`, `PredictedEntity.apply(MutableCorrection, ...)`, primitive-returning `PredictionClock`, `InputCadence` (fixed-step windowing, debt-balanced rest realignment, and dropped-step rounding), configurable `AdaptiveSnapshotTimeline.headroomSeconds`, and primitive-ring `RemotePoseBuffer` (with derived `velocityX`/`velocityY`/`velocityZ`/`speed`/`planarSpeed` and configurable blend/warp thresholds). `:awake:scene:net` makes `PredictedTransform` `Poolable` and 0 B/frame via `reconcileInto` + `PredictionClock`, adds `PredictionPaused` / `RemotePosePaused` `EcsTag` markers, `PredictedBody` + `PredictedBodySystem` (`Family1System`) for physics-controller entities, and `RemotePose` + `RemotePoseSystem` (`Family2System`) for remote entity interpolation, verified with zero-allocation gates.

## [0.84.0] - 2026-11-27

### Added

- **GLB external textures and skeletal skinning.** `GltfParser` now exposes `ByteArray` overloads of `externalUris`, `loadExternalResources`, and `parseSkinned`, and `GltfAssetResolver` loads sidecar textures (such as Kenney `Textures/colormap.png`) and rigged/skinned meshes from binary `.glb` files just like `.gltf` files.
- **Minimalist game loading screen with liquid-slide progress and manifest contract.** `AwakeProjectManifest` now accepts an optional neutral `loadingScreen` (`AwakeLoadingScreen`: title, logo path, background/accent hex colors, and `showEngineAttribution`), and `awake-loader.js` renders a minimalist dark/light canvas with a flowing ember-gold liquid-slide bottom hairline and a full-colour bottom-right `Powered by AwakeKt` stamp (customizable via `data-logo`, `data-bg`, `data-accent`, and `data-attribution="none"`).

### Fixed

- **Parented colliders and kinematic platforms honor world transforms.** `PhysicsSystem` and `PhysicsDebugWriter` now resolve full parent hierarchy transforms without per-step allocations, and `PhysicsSystem` drives `KINEMATIC` bodies via `moveKinematic` whenever their ECS world pose changes (for example under `KeyframeAnimationSystem`) while preserving parented local transforms.

## [0.83.0] - 2026-11-27

### Added

- Added `CoreSceneContent.TerrainQuality`, `TerrainLayersSurfaceProvider.withQuality(...)`, `PagedTerrainLayers.contentFor(...)`, and `PackShaderSets.TerrainFast` / `PagedTerrainFast` so games can opt into `TerrainQuality.Fast` from a `SceneFeature.load` without colliding with `CoreSceneContent.TerrainSurfaces`, and preserved `TerrainSurface.textureKeys` in `TerrainSurface.withTerrainQuality(...)`.

## [0.82.0] - 2026-11-27

### Added

- Add `ComposeHost.buildSemantics` to skip per-frame accessibility tree construction when unused, `ComposeHost.retainUnchangedSubtrees` to replay unchanged subtrees across composed frames, allocation-free `CanvasElement.alpha` fades, disjoint multi-cluster `OutlineScissor` rects, and a 24-tap 3-ring Gaussian soft outline kernel at `EffectQuality.Medium`.
- **Core asset cache eviction & Jolt mobile physics budgets**: Added refcount + LRU eviction and `trimMemory()` to `GltfAssetResolver` (`acquireModel`/`releaseModel`, `maxRetainedScenes`) and `AssetSourceTextureResolver` (`BoundedLruCache` releasing decoded and compressed bytes on eviction/trim), added `SceneAssetLibrary.trimRetainedMeshes()`, `SceneAssetLibrary.trimMemory()`, and `DeviceProfile`-scaled default budgets wired to `MemoryPressureWatcher` in `SceneAppLifecycleRuntime`, added `BoundedCollisionMeshCache` in `awake:project:runtime`, and introduced `PhysicsWorldConfig` (`Mobile` preset: 8K bodies / 8K pairs / 2K contacts, 1-2 workers, 2 MiB fixed `TempAllocatorImpl`), content-based `MeshShape` `equals`/`hashCode`, and refcounted + LRU native `MeshShape` BVH eviction (`PhysicsWorld.trimMemory()`, wired to `PhysicsSystem`).
- Extend block-compressed `.ktx2` (ASTC/ETC2/BC) coverage across all PBR material channels (`GpuCompressedTextures`, `createImageMaterial`, Vulkan, WebGPU), glTF `KHR_texture_basisu` textures, mobile model loading without a Basis transcoder (`CookedTextureLoader.withCookedImages(formats)` and `ProjectRuntime`), CPU-byte release (`ReleasableGpuImageSource`), multi-layer `CompressedTextureImage` 2D arrays, and recursive/incremental/mobile-only/array cooking in `awake:asset:texture-cook`.
- Added lean mobile `SimpleLit` / `SkinnedSimpleLit` mesh shaders (single albedo fetch, no screen-space TBN or unused PBR fetches, fast polynomial/sqrt sRGB transforms, and opt-in surface deposits), shared `simplexNoise2dGrad` WGSL helper deduplication, deposit-free `*NoDeposit` shader sets, `RenderPlan.forMobileSimpleLit()` / `withoutSurfaceDeposit()`, and `MobileProjectRenderPlan`.
- Add `RuntimePerfGuard` and `RuntimePerfGuardConfig` to `:awake:core:diagnostics` providing a zero-allocation rolling-quantile (`Normal` / `Slow` / `Severe`) frame-time degradation state machine with hysteresis, post-transition cooldown, exponential recovery backoff, and `forTargetFps(...)` presets.
- Automatically fold matching single posed skinned draws into skinned-instanced batches (up to 256 per draw, zero steady-state heap allocation) across Vulkan and WebGPU, and pool Vulkan `Material` and `PerFrameUniformSlots` host-visible UBO memory into shared slabs with ref-counted descriptor pool chunks and deduplicated descriptor set layouts.
- Add streaming compressed music playback (`MusicStreamSource` and `AudioPlayer.playMusicStream`) across Android (`MediaPlayer` + `MediaDataSource` plus `AudioTrack.MODE_STREAM` fallback for large PCM music), Desktop (`SourceDataLine`), Web (`HTMLAudioElement` Blob/URL streaming), `FocusAudioPlayer`, `NoOpAudioPlayer`, and `OfflineAudioMixer` so background music no longer expands full PCM tracks onto the heap or static AudioFlinger buffers.
- Added 4x4 spatial sub-block clipmap partitioning (`ClipmapBlockRange`, `TerrainClipmapGeometry.mergedClipmapBlocks`), mobile clipmap presets (`TerrainClipmapConfig.Default`/`Mobile`/`Compact`), zero-allocation frustum and out-of-footprint culling with contiguous draw-run coalescing in `TerrainRenderFeature`, `exp2` inverse tiling in ASL and terrain shaders, and `TerrainQuality.Fast` lean mobile terrain shaders (`TerrainLayersFastShaders`, `PagedTerrainLayersFastShaders`, `TerrainSurface.withTerrainQuality`, `terrainFastShader`).

### Changed

- **Dynamic `sceneDepthPass` gating & lazy `D16` depth/mask targets**: Added `RenderFeature.needsSceneDepth(environment)` (implemented by `DepthFogRenderFeature`, `StylizedWaterRenderFeature`, and `SunFlareRenderFeature`, and forwarded through `OpaqueRenderFeature`, `ContentFeaturePassGate`, and `AttachedContentSlot`) so Vulkan and WebGPU skip the camera-space depth pre-pass and depth-draw preparation whenever no active feature or scene pipeline reads scene depth; gave `sceneDepthTarget` and `maskTarget` independent lazy `1x1` dormant residency (with `ShadowArrayResidency` idle release and Vulkan `trimMemory()` reclamation), `Renderer.sceneDepthTargetBytes`, and mobile `D16_UNORM` depth format support matching `shadowDepthFormat`.
- Share immutable terrain layer `Texture2DArray` GPU uploads across chunks via refcounted `ContentFeature.textureKeys` (partitioned by active `textureMipSkip` across Vulkan and WebGPU), stream layer-array packing one layer at a time in `TerrainLayersSurfaceProvider` and `PagedTerrainLayers` to eliminate the 2x CPU decode peak, drop redundant `Heightmap.copySamples()` allocations during terrain height encoding, and upload terrain heightmaps as compact 2-byte `TexturePixelFormat.Rg8Unorm` (`VK_FORMAT_R8G8_UNORM` / `rg8unorm`) with 16-byte aligned layer staging copies.
- **Vulkan pool growth, mobile staging caps, and `trimMemory()` completion**: Converted `SkinnedInstanceBuffer` to grow-on-demand allocation (starting at 4 instances / 16 KiB per active slot instead of 256 instances / 1 MiB, retiring outgrown storage buffers and descriptor pools through `DeferredResourceReaper`), lowered mobile idle staging caps with automatic quiet-frame reclamation across `UploadBatcher`, `ReusableStagingBuffer`, and `TextureUploads`, and extended `Renderer.trimMemory()` to release cached `imagePassTextures` and clear `VulkanShaderResolver` / `CachingShaderCompiler` CPU shader caches.

### Fixed

- **Compose UI images upload at full resolution regardless of `Renderer.textureMipSkip`.** `ImageTextures` now clears `textureMipSkip` around UI bitmap uploads and restores it afterward, honoring the `#1660` contract so low-quality texture settings never quarter-size UI icons or sprites on Vulkan or WebGPU.
- **Android fullscreen checks status and navigation bar visibility individually.** `ActivitySystemBars` now checks `WindowInsets.Type.statusBars()` and `navigationBars()` instead of `systemBars()` (and hides/shows those two masks), avoiding the `captionBar()` false-negative that locked Android fullscreen active on phones.

## [0.81.0] - 2026-11-26

### Added

- **Lower Android image decode peak memory, pre-skipped mip chains, streaming Vulkan mip staging, and bounded `decodeDispatcher`.** Eliminated the leaked intermediate `Bitmap`, software Y-flip `Bitmap` copy, and full `IntArray` copy in Android image decoding (reading bottom-up straight-alpha rows directly into `RGBA8`), added `decodeImage(bytes, mipSkip)` / `decodeImageBlocking(bytes, mipSkip)` subsampled decode APIs and `DecodedImage.toRgba8Bytes()`, added `TextureAsset.mipChain(mipSkip)` to skip building discarded top mip levels, streamed mip levels directly into mapped Vulkan staging memory without an intermediate flattened `ByteArray`, and added `decodeDispatcher` (`awake:core:io`, capped at 2 concurrent decodes on mobile and 4 on desktop) wired into `AssetSourceTextureResolver`, `GltfModelLoads`, and `ProjectRuntime`.
- Harden `:awake:core:di` with thread-safe singleton/cycle resolution, deterministic `AutoCloseable` disposal of child containers and singletons in reverse creation order (including automatic teardown via `appSpec { di(...) }`), isolated per-container module caches, and fail-fast `Container.verify()`, and key `:awake:compose:di`'s `rememberResolve` on the ambient `Container` so scope switches re-resolve cleanly.
- **Host low-RAM/SoC `DeviceProfile` signals and frame-synced `MemoryPressure` / `HeapGuard` handoff.** Extended `DeviceProfile` (`awake:core:host`) with `isLowRamDevice`, `availableMemoryBytes`, `isLowMemory`, and `socModel` (preserving binary compatibility with existing constructors and `copy`), added `MemoryPressure.drainedVersion`, `markFrameDrained()`, `hasFrameDrained()`, and suspending `trimAndAwaitDrain()` (automatically acknowledged each frame by `SceneAppLifecycleRuntime`), and added `HeapGuard.checkSuspending()` plus `HeapGuard.isDeviceMemoryLow()` (`awake:core:diagnostics`) so background memory watchers wait for frame-thread cache eviction before GC and react to native/device RAM pressure.

### Fixed

- **Vulkan JNI C++ RAII & Android validation packaging**: Reclaimed every native `new T[]` and `strdup()` allocation across the 23 `vulkan-kotlin` CreateInfo JNI accessors via a thread-local `VulkanAccessArena` scoped to each `VulkanUtils` creation entrypoint, removed double-copying of SPIR-V bytecode in `VkShaderModuleCreateInfoAccessor`, fixed missing JNI local reference releases on string and class lookups, removed dead 32-bit (`armeabi-v7a`/`x86`) validation layer binaries from `android-native`, and excluded `libVkLayer_khronos_validation.so` from release APKs in `player-android` and the Android app templates.

## [0.80.0] - 2026-11-26

### Added

- **Memory lifecycle, cancellation, and reactive network bus primitives.** Added `MemoryPressureWatcher` / `MemoryPressure.watch(...)` in `:awake:core:host`, Kotlin/Wasm-safe `BoundedLruCache` in `:awake:core:pool`, structured-concurrency-safe `runCancellableCatching` in `:awake:core:state`, and typed coroutine/`Flow` `NetMessageBus` (+ `asClientNetFeature`) in `:awake:net:api` so games can implement Clean Architecture repositories and remote data sources without tunneling RPCs through ECS components.
- **Zero-copy WebGPU texture uploads, primitive spatial culling sets, pooled 2D texture runs, and smooth `EdgeFade` texture feathering.** Eliminated intermediate JS `ArrayBuffer` `.slice()` copies in WebGPU texture uploads (`writeTextureBytes` from Wasm linear memory), replaced boxed `HashSet<Int>` culling sets in `SceneCullingCompiler` with a zero-boxing stamp-based `IntIdSet` in `SpatialGrid`, pooled dynamic `TextureRun` vertex/index staging arrays through `DynamicRunArrayPool` (honoring `requiresUpload` on Vulkan and WebGPU), and added smooth per-vertex `EdgeFade` support to `DrawCommand.Texture`, `DrawScope.drawTexture`/`drawImage`, `DrawRunCoalescer`, and `UiRasterizer`.

### Changed

- **EffectQuality-aware outlines and low-ALU mobile `CloudLayerFastShader`.** `RenderFrameContext` now exposes `effectQuality` (default `EffectQuality.High`), allowing `OutlineRenderFeature` to skip overlay draws at `EffectQuality.Off` and downgrade 64-tap soft Gaussian glows (`softness > 0`) to crisp 16-tap 2 px silhouettes at `EffectQuality.Low` while both Vulkan and WebGPU skip outline mask sub-passes at `EffectQuality.Off`; `OutlineRenderFeature` and `CloudLayerRenderFeature` also eliminate per-frame allocations (`0 B/frame` under `-XX:-DoEscapeAnalysis`). `CloudLayerFastShader` (and the `Fast` branch of `CloudLayerShader`) replaces two-octave `mod289`/`permute`/`hash2d` quintic `valueNoise` (~190 scalar ALU, 34 `floor`/div ops) with a scale-matched 3-layer domain-warped analytic trig cloud field (~26 ALU, 0 `floor`/div/hash ops) for mobile tile-based GPUs.

## [0.79.0] - 2026-11-26

### Added

Added `:awake:player` (`com.awakekt.awake:player`), a standalone Kotlin Multiplatform runtime for playing full Awake projects or single declarative `.scene.json` scenes without Awake Studio, along with Core-owned prebuilt player shells (`:awake:player:player-shell`, `:awake:player:player-android`), macOS packaging script, and the `Prebuilt players` release workflow.

## [0.78.1] - 2026-11-26

### Fixed

- **glTF texture-decode fallback and spawned-model error isolation.** `GltfAssetResolver` now falls back to a plain untextured material matching the preloaded mesh's vertex format when `preloadMaterials` fails after geometry preloads (instead of returning `null` and throwing on spawn), `SpawnedModels` isolates per-path `poll()` and skinned-animation failures, and `ProjectSceneRunner.attachSpawnedModels` reports an error once per scene without permanently disabling model attachment for subsequent frames.
Raised Karma `browserNoActivityTimeout` (180 s) and `browserDisconnectTimeout` (60 s) in `com.awakekt.awake.plugin.browser-tests` above Mocha's 120 s timeout so heavy `wasmJsBrowserTest` suites no longer disconnect at Karma's 30 s default on busy CI runners.

## [0.78.0] - 2026-11-25

### Changed

- **Applied `TextureSettings` before `AppLifecycle.ready()` and deduplicated byte-identical glTF/GLB textures (`:awake:engine:platform`, `:awake:scene:runtime`, `:awake:scene:gltf`, `:awake:project:runtime`).** `GraphicsEngine` now applies configured `TextureQuality` (`textureMipSkip`) and `TextureAnisotropy` (`maxAnisotropy`) immediately before `appLifecycle.ready(renderer)` and before `appLifecycle.resume()` on surface restore so startup and post-restore texture uploads honor mobile mip-skip settings from frame 0. `GltfAssetResolver` now computes SHA-256 content keys across encoded image channels, filtering, and uniform layouts (while also deduplicating repeated CPU decodes within a model preload), and `SceneAssetLibrary` shares and reference-counts matching GPU materials across primitives and models via `SceneAssetResolver.sharedMaterialKey` / `onMaterialReused` so byte-identical glTF/GLB textures upload once and release cleanly only when the last referencing material is released or disposed.
- **Deferred GPU terrain uploads for invisible terrains and deduplicated shared clipmap meshes (`:awake:scene:scene3d`, `:awake:asset:shader-pack`, `:awake:asset:shaders`, `:awake:engine:render:passes`, `:awake:backend:vulkan`, `:awake:backend:webgpu`).** `TerrainContentSystem` now skips surface resolution and GPU feature attachment while `TerrainComponent.isVisible == false`, lazily attaching on the first frame visibility flips to `true` and detaching GPU resources when hidden again. Added reference-counted immutable geometry sharing (`ContentFeature.geometryKey` and `ContentFeatureGpu.uploadGeometry`) in `ContentFeatureAttacher` so multiple visible terrains sharing a `TerrainClipmapConfig` reuse a single uploaded GPU clipmap mesh per renderer until the last terrain detaches.
- **Reduced Vulkan GPU/host-visible buffer pool, uniform block, and swapchain depth memory and added `GpuDevice.trimMemory()` (`:awake:engine:render:contract`, `:awake:backend:vulkan`).** Made `AlphaInstanceBuffer` and `FrameInstanceBuffer` allocate lazily from 16-instance capacities, routed untinted instanced draws to a single shared immutable white colour buffer, gave skinned/colour/frame instance streams dedicated dense `StableDrawSlots` indices to eliminate cross-pool gap-filling, and retired outgrown instance buffers mid-session via `DeferredResourceReaper`. Reduced `Material` initial `SlotBlock` size from 32 slots to 4 (2 for large >= 2 KiB skinned UBOs) with progressive power-of-two block growth up to 32. Deferred native-resolution swapchain depth and scene framebuffer allocation until an unscaled (`renderScale == 1`) direct swapchain 3D pass runs, retiring them when switching into scaled offscreen rendering. Added `GpuDevice.trimMemory()` (implemented on Vulkan `Renderer`) to reclaim idle `UploadBatcher`, `ReusableStagingBuffer`, and `TextureUploads` staging pools, transient image-pass targets, pooled dynamic/instance buffers, and empty `DEVICE_LOCAL` slabs, alongside `Small`/`Large` size-tier slab separation in `DeviceMemorySlabAllocator` so tiny resident textures do not pin large streaming slabs.

## [0.77.0] - 2026-11-25

### Added

- **Android `MODE_STATIC` `AudioTrack` reaping, `AudioClip.durationMillis()`, and `FocusAudioPlayer` handle cleanup.** `AndroidAudioPlayer` now reaps expired one-shot `AudioTrack` instances automatically, bounds simultaneous one-shot tracks (default 16) while preserving its no-arg constructor, and removes stopped handles from its live list; `FocusAudioPlayer` stops finished handles before pruning or disposing.
- **Resilient browser content transport and hardened WebGPU device-lost guards.** Added `BrowserTransportOptions` (connect, stall, and total timeouts, bounded exponential backoff retries honoring `Retry-After`, and streaming `ReadableStream` chunk progress with early chunk release) to `:awake:project:transport-browser`, and exposed `isDeviceLost` with zero-allocation submission guards across `WebGpuEngine`, `GraphicsDevice`, `Renderer`, and `WebGpuCanvasHost` in `:awake:backend:webgpu`.
- **Cross-platform memory pressure, device profile, weak references, heap guards, and crash storage.** Added `MemoryPressure`, `MemoryPressureLevel`, `DeviceProfile`, `ThermalState`, `readDeviceProfile()`, and `WeakRef<T>` to `:awake:core:host` (with Android `onTrimMemory`, iOS memory warning, JVM runtime heap, and browser memory probes), plus `HeapGuard`, `PageMemoryBudget`, `PageMemoryGuard`, and atomic `FileCrashStorage` to `:awake:core:diagnostics`.
- **Automatic `SceneDocument` AST release and opt-in `StaticColliderStreamSystem`.** `ProjectSceneRunner` now drops heavy `SceneDocument` node trees and `SceneTerrain.samples` right after scene instantiation (unless `retainSceneDocument = true` is passed to `runProject`, with `LoadedProject.releaseSceneDocument()` for manual hosts), and `:awake:project:runtime` adds `StaticColliderStreamSystem` + `ColliderStreamConfig` for zero-allocation, hysteresis-driven static terrain and mesh collider streaming around an observer.
- **Soft screen-space silhouette outlines (`OutlineStyle.softness`).** `OutlineStyle` adds a `softness` parameter (`0f` keeps the crisp 16-tap border; `0..1f` evaluates a single-pass, scissored 2D Gaussian blur of the existing mask depth layer in `AslOutlineShader` with interior early-out and straight-alpha Porter-Duff compositing across Vulkan and WebGPU, requiring zero extra render passes or targets).
- **Dynamic world-normal surface deposits (`SurfaceDeposit` and `SurfaceDepositMask`).** Scenes can now apply procedural upward-facing surface coatings (such as snow, frost, volcanic ash, desert dust, or moss) across textured PBR, skinned, lit, and terrain shaders with zero extra draw calls and zero idle fragment ALU (`amount == 0` early-out). Supports multi-scale non-repeating hash-fBm breakup, analytical micro-bump normal relief, dual-tone crevice contrast, optional crystalline glint, per-storm `seed` randomization, and per-entity `SurfaceDepositMask(scale, seed)` scaling or exemption.
- **Disk persistence for Vulkan's `VkPipelineCache`.** Added `VulkanPipelineCacheStore` and an atomic, CRC-32-validated `FileVulkanPipelineCacheStore` (with hardware header pre-validation and unchanged-payload deduplication) wired into `VulkanEngine` (`pipelineCacheStore` and `flushPipelineCache()`). Android sessions now automatically persist compiled Vulkan shader pipelines under the application `cacheDir` after startup warmup, after the first submitted frame, on surface loss/backgrounding, and before device teardown so subsequent cold launches reuse cached pipelines instead of recompiling every shader from scratch.

### Changed

- **Eliminated steady-state native wrapper and `Cleaner` allocations in `JoltPhysicsWorld` queries (`:awake:backend:jolt`).** Replaced per-call `RShapeCast` / `RRayCast` `JoltPhysicsObject` + `Cleaner` registrations and collector hit wrappers with deterministic `MethodHandle` native query bindings (`JoltNativeQueryOps`) and a reusable `JoltQueryRunner` using native `IgnoreMultipleBodiesFilter` for `ignore` and live sensor exclusion across desktop and Android (`shapeCast` with `ignore`: 500 -> 104 B, plain hit 80 B, miss 0 B; `raycast`: 282 -> 56 B, miss 0 B; `overlapShape`: 91 -> 24 B; 0 `Cleaner` registrations/call), while also switching `setAngularVelocity`, `addImpulse`, `moveKinematic`, and `shiftOrigin` to allocation-free overloads/scratch vectors.
- **Losslessly PNG-compressed built-in Roboto MTSDF font atlases.** Encoded the seven pre-baked `Roboto*UiFontData` RGBA8 atlases in `:awake:core:text` as lossless PNG payloads decoded through the module's pure-Kotlin `PngDecoder` (with fast Huffman lookup and zero-boxing deflate output), and emitted base64 payloads as whitespace-free chunked getters rather than static fields. This reduces the seven generated font data files from 10.29 MB to 2.80 MB (~72.8% smaller, 100% bit-exact RGBA) and eliminates permanent `<clinit>` heap retention of the embedded base64 strings after `releaseAtlasPixels()`.

### Fixed

- **No Android UI-thread ANR during cold Vulkan shader compilation.** `AwakeSurfaceView` now runs `WindowLifecycle.create`, `restoreSurface`, display-metric/inset updates, `resize`, `releaseSurface`, and `dispose` exclusively on its dedicated `AwakeSurfaceView-Render` thread instead of synchronously inside `surfaceCreated` on Android's UI thread.

## [0.76.0] - 2026-11-25

### Added

- **Size-threshold ranged bundle fetches for lower mobile peak heap (`BundleMemoryLimits.rangedMemberAboveBytes`).** Added optional `rangedMemberAboveBytes` (off by default, `null`) to `BundleMemoryLimits` (#1619): when set alongside a host `rangeFetch`, bundles larger than the threshold are fetched member by member on both `read` and `prefetch` instead of holding multi-megabyte bundle bodies whole on the heap, while smaller bundles continue to fetch whole in a single request.

### Changed

- **Compose steady-state layout, modifier, semantics, and paint allocations cut.** Added a node-owned `PlacementBuffer` and `MeasureScope.placementBuffer` / `layoutSingle` fast paths so `Box`, `Row`, and `Column` (plus `wrapContent*`, `offset`, `absoluteOffset`, `aspectRatio`, `sizeIn`, `requiredSize`, and `defaultMinSize`) perform steady-state measure and placement with 0 B allocations (`ComposeFrameProbe` layout 0 B, total 9,863 -> 7,933 B/frame); unboxed `Dp`/`Float` fields in `SizeElement`, `RequiredSizeElement`, and `FillElement`; stored the first three `SemanticsConfiguration` entries inline without allocating a backing array; eliminated `Rectangle` allocation in `DrawScope.drawImage`; and added a frame-evicting `DimmedColorCache` and 4-way probed 512-slot `DecoratedGlyphCache` in `PaintScope`.

### Fixed

- Clamp terrain lightmap and paged coarse fallback linear UVs to outer texel centres (`[0.5/size, 1 - 0.5/size]`) so repeating shared layer samplers no longer wrap far-edge baked lighting across adjoining terrain borders.

## [0.75.0] - 2026-11-25

### Changed

- **Compose steady-state composition allocations eliminated across runtime, layout containers, modifiers, and leaf widgets.** Made 0/1/2-key `remember`, new 3-key `remember(key1, key2, key3)`, `key`, all `CompositionLocalProvider` overloads (plus a single-value `ProvidedValue` overload and reusable `ProvidedLocals()` / `set`), `Modifier.semantics` / `clearAndSetSemantics`, and layout containers (`Box`, `Row`, `Column`, `FlowRow`, `FlowColumn`, `FlexBox`, plus an empty `Box(modifier)` overload) `inline` with retained `MeasurePolicy` reuse and pre-allocated policy/spacing tables (`Arrangement.spacedBy*` 0..32.dp); added a `LayoutNode.modifier` identity fast path, reused `ComposeHost` locals/viewport/wrapper, primitive `VectorPainter.draw(x, y, width, height, tint)`, lambda-free `ImageFill`/skin modifier elements, and `rememberGroup`-scoped state/chain reuse in `Image`, `BasicTextField`, and `ShadcnIcon`, cutting `ComposeFrameProbe` reconcile allocations by 75.7% (3,592 -> 873 B) and locking 0 B/pass steady-state composition with desktop allocation tests.

### Fixed

- **Fixed Vulkan UI sampler resampling, staged UI material invalidation, and mid-frame offscreen render-target retirement.** `Material.samplerHandle` now reads the live `Texture.sampler` handle so `Renderer.maxAnisotropy` resampling no longer leaves UI texture descriptors bound to retired samplers (`VUID-vkDestroySampler-sampler-01082`); `OffscreenRenderTarget.destroy()` now defers framebuffer, image, view, memory, and sampler teardown through `DeferredResourceReaper` (`VUID-vkDestroyFramebuffer-framebuffer-00892` / `VUID-vkDestroyImage-image-01000`); and `Material.destroy()` drops staged UI runs and invalidates cached UI descriptor slots before releasing owned textures.
- **Keep more Core and Vulkan releases on the Maven fallback and mirror additively to Cloudflare R2.** Raised GitHub Pages fallback retention from 3 Core / 3 Vulkan (which only used 501 MB of the 950 MB budget and evicted Core `0.72.0` after three rapid releases) to 6 Core / 4 Vulkan, and added an additive Cloudflare R2 mirror step (`https://maven.awakekt.com/`, bucket `awake-maven`) that never deletes older published versions when `CLOUDFLARE_R2_ID` and `CLOUDFLARE_R2_KEY` are configured.
- Fixed WebGPU release pin snapshot read-back verification (`tools/publish_webgpu_pin.sh` and `.github/workflows/webgpu-pin.yml`) to inspect the root `com.awakekt.awake.backend:webgpu` module (supporting inline `KOTLIN_ARCHIVE` `wasmJs` variants as well as legacy `available-at` redirects to `webgpu-wasm-js`), preventing false HTTP 404 failures after publishing `0.74.0-SNAPSHOT` and newer release pins.

## [0.74.0] - 2026-11-25

### Added

- Added `GpuResourceStats` and `GpuDevice.gpuResourceStats` across the Vulkan and WebGPU backends (tracking live meshes, materials, textures, render targets, pooled buffers, mesh bytes, and estimated texture bytes), made `Mesh.destroy()` and dynamic-mesh `destroy()` idempotent, added `GpuResourcePool.clear()`, and added cross-backend GPU resource leak parity tests.

### Changed

- **Compose paint and text glyph lookup allocations cut.** Reused `Painter` draw-modifier chain frames, `TextMotionState` steady/scaled/whole-pixel paint plans, per-face/per-weight cached `GlyphRect` slices in `WeightedUiFont` and `FallbackUiFont`, primitive code-point lookup tables in `PackedUiFont` and `OutlinePixelGlyphs`, flat ASCII decoration caches in `GlyphEffects`, and a frame-evicting `DecoratedGlyphCache` with pre-allocation clip culling in `PaintScope.drawDecoratedGlyph`, reducing unretained 200-nameplate frame allocation by 24,000 B/frame (-9.2% to -14.8%) with zero binary API changes.
- **Render uniform packing and `copyInto` allocation cuts.** Eliminated remaining per-draw allocations when packing textured (176 → 0 B), particle (64 → 0 B), and skinned (32 → 0 B) draw blocks through `DrawBlockWriters`; reused `UniformWriter` inside Vulkan and WebGPU `ContentGroup`/`UniformBlock` writers; removed a temporary `Vec3f` allocation in `FloatArray.putVec4(offset, Vec4)`; and replaced hot `FloatArray.copyInto` calls across `UniformWriter`, `UniformLayout`, `DrawUniformInputs`, `GpuShadowUniforms`, `PassInputSignature`, `InstanceTints`, `PbrUniforms`, and WebGPU staging/buffers/bundles with allocation-free loops.
- **Vulkan hot-path JNI recording, real Vulkan 1.2/1.3 `pNext` feature enabling, direct-present passes, staging reuse, and deferred resource teardown.** Added zero-reflection primitive JNI command/sync/present entry points (`VulkanCommands`, preserving the Android Swappy present hook via `awake::presentWithHook`) and scalar vertex-buffer/int-array writes (`VulkanBuffers.vkCmdBindVertexBuffer`, `writeMappedMemoryInts`); enabled selective Vulkan 1.0 device features (disabling `robustBufferAccess` and unused features), real Vulkan 1.2/1.3 `pNext` feature negotiation via `vkGetInstanceProcAddr`, and persistable `VkPipelineCache` import/export (`GraphicsDevice.initialPipelineCacheData` / `exportPipelineCacheData`); added Vulkan 1.1 dedicated image memory allocation (`vkAllocateDedicatedImageMemory`), ReBAR/UMA `DEVICE_LOCAL | HOST_VISIBLE` placement for UBOs and dynamic buffers with `OUT_OF_DEVICE_MEMORY` fallback, and `HOST_CACHED` pixel readback staging; eliminated `presentTransitionRenderPass` and empty UI render passes with a render-pass-compatible direct-present scene pass and `COLOR_ATTACHMENT_OPTIMAL -> PRESENT_SRC_KHR` barrier, hoisted shadow-cascade barriers out of the cascade loop, omitted fragment stages on opaque depth-only pipelines, pooled UI texture descriptors and cached image-pass descriptors, added a reusable persistently mapped staging buffer with single-submit `Mesh` vertex+index uploads, and retired `Mesh`/`Material`/`VulkanDynamicMesh` resources via `DeferredResourceReaper` to eliminate mid-frame `vkDeviceWaitIdle` stalls.
- **Vulkan `DEVICE_LOCAL` slab suballocation, batched/frame-deferred transfer uploads, and state-eliding single-JNI draw submission.** Added `DeviceMemorySlabAllocator` (separate buffer and image `DEVICE_LOCAL` slabs growing 4 -> 8 -> 16 MB with exact-alignment free-list coalescing) backing static `Mesh` buffers and sampled `Texture` images to cut `vkAllocateMemory` ioctls by 50x–100x; added `UploadBatcher` with `TransferContext.withUploadBatch` / `flushUploads` and automatic inline frame-start flushing on presentable `Renderer`s (`VulkanCommands.vkCmdTransferToGraphicsBarrier`) to eliminate per-asset `vkWaitForFence` streaming stalls; and upgraded `VulkanCommandRecorder` and `DepthPrePassFeature` with pipeline/descriptor/VBO/IBO bind elision and single-JNI `VulkanCommands.vkCmdDrawIndexedWithState` / `vkCmdDrawWithState`.

### Fixed

- Fixed non-modal, non-dismissable Compose overlay layers (`LayerKind.Toast` and `LayerKind.Tooltip`) swallowing pointer clicks and hover over controls beneath their non-interactive padding or body, while keeping interactive controls inside overlays and dismissable popup/modal surfaces occluding as before.
- **Non-paged terrain heightmaps, control maps, layer tables, and lightmaps now bypass `textureMipSkip`.** Marked split 16-bit heightmaps and baked lightmaps `BaseLevelLinear`, marked terrain control indices, weights, and layer tables `Nearest`, and wired explicit `samplerTextures` on `TerrainSurface` / `terrainContentFeature` so layered terrain albedo keeps mipmaps and anisotropy while Medium/Low texture quality no longer downsamples elevation or control-map data.
- **Sealed adjoining clipmap terrain borders against T-junction slits and grazing pinholes.** Kept `TerrainClipmapTracker` focus unclamped near terrain edges when the outermost ring still covers all four corners so adjoining terrains snap to matching ring levels across their shared boundary, added an outward perimeter skirt to non-paged terrain vertices, and added a 0.01-cell inward margin on `terrainClipmapDiscardUnderFinerRing`.
- **iOS Vulkan bindings compile fix.** Disambiguated `allocArray<NativeVkClearValue>(2) { index: Int -> ... }` in `iosMain` `VulkanCommands.vkCmdBeginRenderPassColorDepth` so `:awake:backend:vulkan:bindings:compileKotlinIosArm64` compiles cleanly.

## [0.73.1] - 2026-11-24

### Fixed

- Evict unused Compose `ImageBitmap` GPU textures from `GraphicsLayerCompositor` / `ImageTextures` after an idle frame/byte budget instead of pinning every drawn bitmap for the lifetime of the host, and release material-owned uploaded textures in Vulkan and WebGPU `Material.destroy()` so evicted UI and scene materials reclaim both managed heap and GPU memory.

## [0.73.0] - 2026-11-24

### Changed

- **Modular skeletal culling/throttling, stall-free `WorldTextBatch` deferred mesh retirement, and Compose layout/paint overhead cuts.** Updated `ModularSkeletalSystem` to match `AnimationSystem` by skipping bone posing for culled/unseen characters while advancing their animation clock, adding opt-in distance-based `AnimationUpdateRate` (with `DetailPin` full-rate overrides), and skipping held poses via `AnimationPlayer.updateIfChanged`; replaced synchronous mid-frame `renderer.waitIdle()` stalls in `WorldTextBatch` (`release`, `releaseUnseen`, `reupload`) with 3-frame deferred GPU mesh retirement drained allocation-free in `releaseUnseen` and flushed on `close`, and skipped `Frustum.planes` construction in `WorldTextRenderFeature.collect` when no `WorldText` entities exist; eliminated the redundant second full-tree `resolveAbsolutePositions()` pass in `LayoutTree.layoutTree` (resolving each overlay layer subtree directly upon placement so `onPlaced` fires once per frame), replaced per-frame boxed `zIndex` child sort allocations in `Painter` with a zero-allocation re-entrant `IntArray` insertion sort, and avoided per-frame `LinkedHashSet` allocations in `ComposeHost.currentInputOwnership` when no text input is focused.

## [0.72.0] - 2026-11-24

### Changed

- **Mobile GPU Early-Z / Forward Pixel Kill, paged terrain fetch cuts, and dedicated Fast cloud/water pipelines.**
  - Split solid opaque scene shaders and terrain Level-0 core rings into discard-free pipelines (with `alphaToCoverageEnabled = false` on solid MSAA pipelines) so opaque geometry keeps hardware Early-Z / FPK active while masked and dither-fading draws still route to their discard-capable siblings.
  - Ordered scene recording so opaque meshes write depth before terrain (`OpaqueGeometry`), and moved `Skybox`, `SkyboxCubemap`, and `Celestial` to `ContentPaint.AfterOpaque` with `PipelineVariant.Sky*` (`depthTestEnabled = true`, `depthWriteEnabled = false`, `LESS_EQUAL`), eliminating sky shading behind opaque geometry and terrain.
  - Cut `pagedTerrain` vertex fetches from 40 to 6 (unmorphed single-cell stencil) / 13 (morphed interior stencil), added a 2-fetch hardware-bilinear single-cell fast path for `samplePagedLight`, and added single-cell page-table sharing plus a uniform single-layer patch fast path in 4-slot `mergeControlTaps`.
  - Split `CloudLayer` and `StylizedWater` into dedicated lean `Fast` shaders (`CloudLayerFastShader`, `StylizedWaterFastShader`) bound automatically when `Fast` quality is selected, shedding unused `Standard` branches, `cumulusMacro`/`valueNoiseGrad` helpers, and `SceneDepth` bindings to lower mobile GPU register pressure.
- **Vulkan mobile TBDR transient attachments, gated per-part GPU timestamps, persistent host-visible buffer mapping, zero-alloc vertex binds, and UI texture descriptor caching.**
  - Added `VK_IMAGE_USAGE_TRANSIENT_ATTACHMENT_BIT` and `VK_MEMORY_PROPERTY_LAZILY_ALLOCATED_BIT` (with `DEVICE_LOCAL` fallback) to swapchain and offscreen scene depth and MSAA color attachments so mobile tile-based GPUs keep them in on-chip tile SRAM.
  - Updated `GpuFrameTimer` to skip emitting `BOTTOM_OF_PIPE` timestamps for inactive frame parts and default mobile GPUs to 2 coarse frame-boundary timestamps (auto-arming full per-part timing while `Renderer.frameGpuTiming` is read), eliminating mid-frame tile-pipeline drains.
  - Added persistent buffer mapping (`vkMapMemory`, `vkUnmapMemory`, `writeMappedMemoryFloats`, `writeMappedMemoryBytes`, `readMappedMemoryBytes`) to `:awake:backend:vulkan:bindings` and wired it across `Material`/`SlotBlock`, `PerFrameUniformSlots`, `FrameUniformBuffers`, `DynamicMesh`, `InstanceBuffer`, `AlphaInstanceBuffer`, `FrameInstanceBuffer`, `SkinnedInstanceBuffer`, `VulkanDynamicMesh`, and `VulkanImagePassExecutor`.
  - Replaced per-bind `std::vector` heap allocations in `VulkanBuffers.vkCmdBindVertexBuffers` with a stack fast path for up to 8 bindings, and added monotonic version-guarded texture descriptor caching to `UiRenderPipeline.bindMaterial`.

## [0.71.0] - 2026-11-24

### Changed

- Guarded unlit skinned PBR fetches, matte environment/chrome reflections, deep-water shoreline cellular noise, and steady cubemap sky secondary lookups behind uniform/depth branches, skipped covering-exempt and clean inactive mask/depth passes when no consumer requires them, removed empty `LOAD`+`STORE` post-pass wrappers, honored pre-sorted scene draws on Vulkan, and added an allocation-free unclipped quad fast path to 2D texture run coalescing.

### Fixed

- Fixed per-frame native C++ heap (`new[]`) and JNI local-reference leaks in the Vulkan render-pass, submit, present, and command-buffer JNI accessors, replaced exact-size instance-packing reallocations with grow-only `InstancePacker.packSlice` / `InstanceTintPacker.packSlice` across Vulkan and WebGPU, skipped unchanged `SkinnedInstanceBuffer` palette/tint uploads, eliminated WebAssembly WebGPU `ArrayBuffer.slice` copies via direct linear-memory `writeBufferFloats`/`writeBufferInts`, and skipped the redundant pre-frame `TransformSystem` pass when `frameSystems` is empty.

## [0.70.0] - 2026-11-23

### Added

- **Vibe Camera Director and Gameplay Trailer Capture.** Added `:awake:director` (beat-synced multi-track director timelines, intent-driven auto-framing, arc-length splines, photographic optics, handheld/trauma feel rig, live lighting/atmosphere/color-grade orchestration, and quantitative framing/occlusion analyzer), `:awake:scene:director` (`camera_director`, `virtual_camera`, `camera_rail`, `stage_marker`, `DirectorSystem` on `UnscaledSystem`, and deterministic `InputTake` replay), `OfflineAudioMixer` WAV mixing, and `awake stage` / `awake director validate` / `awake storyboard` / `awake capture` CLI commands with matching MCP tools (`inspect_stage`, `validate_director`, `preview_storyboard`, `preview_shot`, `capture_trailer`).

### Changed

- **Organic noise-warped water ripples, 3-shell volumetric `CloudLayerShader`, `ContentPaint.BeforeTransparent`, and dynamic `SceneDepth` content features.** Replaced repeating sine-grid waves in `StylizedWaterShader` (`Standard` tier) with domain-warped quintic `mod289` value noise and exact analytic gradients; upgraded `CloudLayerShader` (`Standard` tier) to single-pass 3-shell parallax cumulus volume with sun-offset self-shadowing and noise-warped perimeter fade; added `ContentPaint.BeforeTransparent` so world-space water and cloud features paint after opaque geometry and before transparent scene particles/effects; exposed `ContentFeatureHost.supportsSceneDepth` so dynamically attached `samplesSceneDepth = true` features work whenever `RenderPlan.sceneDepthShaderSet` is configured; and registered content-feature depth casters (such as clipmap terrain) into `SceneDepth` on both Vulkan and WebGPU (`Fast` mobile tiers remain zero-texture and untouched).

## [0.69.0] - 2026-11-23

### Changed

- **Kotlin `2.5.0-RC` and `KOTLIN_ARCHIVE` (`.kar.xz`) publications.** Upgraded Kotlin across the build, templates, and standalone tools from `2.4.20` to `2.5.0-RC` and enabled `kotlin.publicationFormat=KOTLIN_ARCHIVE`, packing KMP metadata and KLIB targets (`iosArm64`, `iosSimulatorArm64`, `wasmJs`) into a single XZ-compressed archive per module (falling back to legacy multi-publication on non-macOS local builds for iOS-cinterop modules). Updated WebGPU WasmJs linear-memory uploads (`UniformUploads.wasm.kt`, `MeshUploads.wasm.kt`) to pass `kotlin.wasm.unsafe.wasmMemory` instead of relying on the removed `wasmExports` glue variable. Combined with #1869, this cuts Maven Central release file counts by ~58% (~14,620 → ~6,120 files per Core release). Consuming builds must use Kotlin 2.5+.

### Fixed

- Added `ScaledShape` to `:awake:physics:api` and world-scoped base `MeshShape` BVH caching across all four Jolt backends (`desktopMain`, `androidMain`, `iosMain`, `wasmJsMain`), updated `MeshColliderSystem` to share base collision meshes instead of cloning vertices per scaled placement, streamed `loadCollisionMeshes` per model, released retained scene/model/content references on `ProjectScene.close()` and `ProjectSceneRunner.stop()`, and switched `LoadedProject.sceneLoads` and `AssetSourceTextureResolver` defaults to `ioDispatcher`.

## [0.68.0] - 2026-11-23

### Added

- Add `ContextualEffectDrainer<C>` and split `sync()`/`drainEffects()`/`onSync()` phases on `EffectDrainer`, plus UI-free `SceneBridge` / `SceneBridgeHandle<T>` (`SceneSession.addBridge`, `SceneAppDsl.bridge`, declarative `ui(handle)` / `ui(bridge = { ... })`) and public `LoadedProject.content` so presentation state and store coordination run at the session frame boundary instead of inside ECS systems.
- Extended `FamilySpec` with composable helpers (`None`, `all`, `one`, `exclude`, `+`, `familySpec {}`), added `FamilySpec`-filtered packed `World.family` overloads with zero-allocation lookup, added `shouldProcess(world, delta)` and monomorphic inline `runTick` to `IteratingSystem`/`Family1System`/`Family2System`, and adopted `Family1System`/`Family2System`, packed filtered families, and `DefaultReducerStore` across engine systems and samples.

### Changed

- **Frothy cellular water foam, shallow absorption, and underwater caustics in `StylizedWaterShader` (`Standard` tier).** Replaced smooth contact-foam bands with zero-trig `mod289` multi-octave cellular foam erosion, bubble specks, shallow-to-deep optical color absorption, and animated underwater caustics when `samplesDepth` is enabled, plus clean translucent wave-crest shading on open water; `Fast` mobile tier remains zero-texture and untouched.

### Fixed

- Budgeted streamed glTF model uploads in `SpawnedModels.attachLoaded` with an O(1) path-indexed waiter table, exposed `retainedMeshBudgetBytes` and `minShadowCasterRatio` on the scene DSL and runtime, made `SpawnedNode.attachRenderers` single-pass O(N), and added shared-budget `stepSpawns`/`stepDespawns` entrypoints on `BudgetedCellNodeSpawner`.

## [0.67.3] - 2026-11-23

### Added

- Support stylized signed-2x liquid-chrome sphere-map reflection on unlit textured and skinned materials (`unlit = true` with `reflectance > 0`), deepening color saturation in dark lobes while flashing bright trim and ridges in sRGB without ACES desaturation (zero overhead when `reflectance == 0`).

## [0.67.2] - 2026-11-23

### Added

- Added procedural, zero-texture `stylizedWaterContentFeature` (`StylizedWaterShader`, `StylizedWaterLook`, `StylizedWaterQuality.Fast` / `Standard`) and single-pass `cloudLayerContentFeature` (`CloudLayerShader`, `CloudLayerLook`, `CloudLayerQuality.Fast` / `Standard`) in `:awake:asset:shader-pack` with uniform tier switching, analytic Fresnel sky reflection, sun sparkle, dual-layer parallax clouds, smooth horizon fade, and automatic day/night lighting on both Vulkan and WebGPU.

### Fixed

- Preserve authored glTF `NORMAL` attributes in `LoadedPrimitive` and `toStaticGeometry` (transforming them by the inverse-transpose of the node transform instead of discarding them and recomputing flat per-triangle face normals on unshared vertices).

## [0.67.1] - 2026-11-23

### Changed

- Enhance analytic environment reflection (`PbrMaterial.reflectance`) on static and skinned PBR shaders with albedo-tinted chrome reflection bands and a grazing rim gleam, removing the flat grey reflection floor on dark regions.

## [0.67.0] - 2026-11-23

### Added

- Add `World.familyExcluding` overloads so packed `Family1` and `Family2` SoA caches can incrementally exclude component types without falling back to per-entity `World.get` lookups.
- Add `IteratingSystem`, `Family1System`, and `Family2System` base classes in `:awake:ecs` that cache maintained families per world generation and iterate dense entity/component bags with zero per-frame allocations.
- Add `EffectSource`, zero-allocation callback `drainEffects(action)`, and `EffectDrainer` in `:awake:core:state` to coordinate per-frame store syncing and effect draining without per-system loops.
- Fix unbounded effect retention in `DefaultReducerStore` and `MutableEffectStore` by backing `drainEffects` and `effects` with a single `Channel` closed on `Store.close()`.

### Changed

- Forward `effectQuality` from `SceneRenderPlanner3D` into `PostProcessingStack.buildChain` so `EffectQuality.Off` skips camera post-processing and `EffectQuality.Low` runs quarter-resolution bloom.
- Guard `texturedShader` unlit and unlit-additive draws behind a uniform branch so they skip PBR texture fetches, normal perturbation, GGX BRDF, cascaded shadow sampling, and point lights.
- Guard paged terrain page-table lookups (`TerrainPageSampling.sampleIn`, `samplePairIn`, and `pageHeightKnot`) with `iff` branches and shared paired control-map lookups instead of eager `select()`, eliminating wasted fallback/resident texture fetches on mobile GPUs.

### Fixed

- Avoid per-step `O(N)` scans over settled static `PhysicsBody` entities in `PhysicsSystem.update` and `PhysicsSystem.interpolate`, eliminate per-frame `O(N^2)` lookups and `KClass` map probes in `TerrainContentSystem`, and replace `KClass` lookups and allocating lambdas in `SceneTerrainColliders` and `CharacterControllerSystem`.
- **Vulkan:** Allocated the dedicated offscreen frame slot (`maxFramesInFlight + 1`) on `VulkanDynamicMesh` so offscreen captures containing dynamic meshes (such as trails) no longer fail with `Frame index 2 is outside 0..1`.

## [0.66.0] - 2026-11-23

### Added

- Added optical sun flare (`sunFlareContentFeature`, `SunFlareLook`, `SkyboxSunFlareSystem`, `PipelineVariant.OverlayAdditive`) with 5-tap scene-depth occlusion across Vulkan and WebGPU (#1537).
- Added full Cook-Torrance PBR (`metallic`, `roughness`, `normal`, `occlusion`, `emissive`) on skinned meshes (`skinned_textured` / `skinned`, glTF skinned PBR maps) and analytic Fresnel/sky environment reflection (`PbrMaterial.reflectance` / `ScenePbrMaterial.reflectance`) across static and skinned pipelines on Vulkan and WebGPU.

### Changed

- Render / Effects: lowered `EffectQuality.Low` bloom to a quarter-resolution bright pass (`width / 4 × height / 4`) with halved bright-pass blur radius and a 2-level downsample cap, cutting RGBA16F bloom memory and bandwidth 4× and eliminating upsample passes on mobile GPUs while keeping `Medium` and `High` unchanged (#1709).
- WebGPU & Vulkan: replaced per-batch `SharedDepthBindings` group borrowing with stable per-key uniform buffers and bind groups on WebGPU (preventing cascade render-bundle re-encodes when the first instanced caster is culled or animated) and pooled zero-allocation lookup on both backends (#1621, #1742).
- Render / Vulkan / Scene3D: added `GpuDrawPreparationSource.offscreenDrawPreparer` backed by Vulkan's dedicated offscreen uniform slot (`commandBuffers.size`), updated `RenderSystem3D.planCapture` to prepare offscreen Views against it, and switched `SlotBlock` dirty tracking to a per-slot bitmask so presented frames no longer block on `vkWaitForFences` for submitted offscreen Views (#1687, #1709).

### Fixed

- Applied scene distance fog (exponential and linear) across terrain (`terrain`, `paged_terrain`, `terrain_layers`), skinned (`skinned`, `skinned_textured`, `skinned_instanced`), instanced, lit, and particle shaders on both Vulkan and WebGPU.
- **Android `core:io` binary compatibility with pure-JVM modules.** `com.awakekt.awake.core:io-android` now exposes `IoDispatcher_desktopKt` and `PlatformFileSystem_desktopKt` compatibility facades delegating to the Android `ioDispatcher` and `createPlatformFileSystem` implementations, fixing Android R8 missing-class failures when pure-JVM (`kmp-library`) modules such as `com.awakekt.awake.scene:runtime` resolve against `io-android`.

## [0.65.0] - 2026-11-22

### Added

- **Contrast-adaptive sharpening in the scaled-scene upscale pass (`SceneUpscaling`).** Adds single-pass AMD FidelityFX CAS shaders (`Sharpen` 5-tap and `UpscaleAndSharpen` 12-tap edge-thinning upscale + sharpen, MIT) to `SceneUpscale`, exposed via `Renderer.sceneUpscaling`, `RenderQualitySettings.sceneUpscaling`, and `renderQuality { sceneUpscaling = ... }` with configurable `strength` (`0f..1f`). Defaults to `SceneUpscaling.Off` so plain bilinear output is unchanged until opted into; runs after anti-aliasing and post-processing, before full-resolution UI, with zero extra render passes. (#1830)

### Changed

- **Rectangular (non-square) scene-depth and mask targets on Vulkan and WebGPU.** `MaskTargetSizing` now tracks width and height independently (`presentedExtent`/`offscreenExtent`) and both backends' `DepthTarget` allocate rectangular `(width, height)` textures, views, framebuffers, viewports, and scissors for `sceneDepthTarget` and `maskTarget` (shadow arrays remain square). On a 1093x480 widescreen mobile scene, both targets drop from 1152x1152 (1.33M texels) to 1152x512 (0.59M texels) -- 2.25x fewer texels and 55.6% less VRAM and clear/store bandwidth -- while keeping scene-depth and mask silhouettes aligned on the same rectangular grid; also fixes Vulkan's `VulkanFrameContext` reporting the swapchain extent instead of the active offscreen/scaled scene extent during `RenderPassSlot.Scene`. (#1709)
- **Pure-Kotlin KMP modules no longer publish redundant `-android` AARs.** Added an internal `com.awakekt.awake.plugin.kmp-library` convention plugin and moved 89 published pure-common modules onto it; Android consumers resolve their JVM (`desktop`) variants directly via Gradle KMP variant matching, cutting 1,780 files per Maven Central release and removing redundant AGP configuration. Modules with `androidMain` sources, `consumer-rules.pro`, Android tests, or desktop-AWT helpers remain on `com.awakekt.awake.plugin.library`.

### Fixed

- **WebGPU release pins and availability waits support the Maven fallback repository.** `WaitForCoreCentralTask` and `WaitForVulkanCentralTask` now accept releases served from `https://awakekt.github.io/awake/` alongside Maven Central, and `webgpu-pin.yml` automatically triggers after `Maven fallback` succeeds so `<release>-SNAPSHOT` WebGPU pins publish even while Maven Central's release quota refuses uploads.

## [0.64.0] - 2026-11-22

### Changed

- **Added `ShadowBudget.Minimal` (1 cascade x 512, 0.5 MiB in D16) and adaptive shadow PCF scaling by shadow map size.** `cascadeShadowSampling` now selects 1-tap hardware-filtered comparison at `<= 512` (25x fewer shadow texture fetches), 3x3 PCF (9 taps, 2.8x fewer fetches) at `<= 1024` (`ShadowBudget.Reduced`), and keeps 5x5 PCF (25 taps, unchanged) at `2048` (`ShadowBudget.Default`) across `LitShadow`, `Textured`, `SkinnedTextured`, and `Terrain` on both Vulkan and WebGPU. (#1709)
- **Camera scene-depth and mask targets now scale to the rendered scene size together, and zero-reach shadow lights skip shadow work.** Both Vulkan and WebGPU now initialize `sceneDepthTarget` at `MASK_TARGET_MIN_SIZE` and resize `sceneDepthTarget` and `maskTarget` in lockstep via `MaskTargetSizing` instead of holding fixed 2048² D32 targets (66.3 MiB combined; at 1093x480 they drop to 1152², ~21 MiB combined) while preserving exact mask-vs-scene-depth silhouette alignment for depth fog. `SceneLightingCompiler.environmentUniforms` and `ScenePassCompiler` also treat zero-reach casting lights (`shadowDistance <= 0` or point `range <= near`) as inactive so no shadow passes or caster folds run. (#1709)

## [0.63.0] - 2026-11-22

### Added

- **Added `verifyMutableMapKeys` verification gate and multi-cycle streaming soak test.** `./gradlew verifyMutableMapKeys` (wired into `awakeVerify`) rejects new `Map`/`Set` keys typed as a `data class` with mutable (`var`) primary-constructor properties against a shrinking baseline (`config/mutable-map-keys-baseline.txt`), preventing hash-mutation entry leaks. Added `SceneAssetStreamingSoakTest` to verify repeated load/upload/release cycles through `SceneAssetLibrary` and `GltfAssetResolver` destroy all GPU handles and drop CPU copies. (#1709)

### Changed

- **Terrain layer blending and shadow sampling skip inactive work on GPU.** `AslTextureBuiltins` adds `textureSampleArrayGrad`, letting `terrainLayersShader` compute surface derivatives once in uniform control flow and skip `layerParams` fetches, tiling `pow()`, and `albedoLayers` fetches for empty blend slots, as well as the height-blend pass on linear palettes (`sharpness = 0`). `cascadeShadowSampling` now returns early before `sqrt`, `textureDimensions`, and the cascade loop when shadows are disabled (`cascadeCount < 1`) or the pixel lies past the last cascade's reach, and skips unused cascade slots. (#1709)
- **Eliminated per-frame heap bookkeeping allocations in `GpuFrameTimeCounter`, `FrameCostReport`, and Vulkan `GpuFrameTimer`.** Pooled `Frame` records, replaced `HashMap<Long, Frame>` and boxed `arrayOfNulls<Long>` tickets with primitive `LongArray` tables, and added zero-boxing primitive overloads (`completeSubmission(Long, Double)`, `latestMsOrNaN`, `FrameCostReport.submitted(Long, Long)`). (#1709)
- **A scaled Vulkan frame writes the screen image once.** With a render scale below 1, the upscale and the UI now draw in one render pass on the swapchain image. Before, they took three native-size passes: a clear that ended at once, the upscale on a reload, and the UI on another reload. On a phone's tile-based GPU that wrote the whole screen image three times and read it back twice a frame. On lavapipe a scaled frame takes 2 render passes instead of 4, and the presented frame is byte-for-byte the same. `FrameGpuTiming.upscaleAndUiMs` reads the two parts together, since on a tile-based GPU the timestamp between them, written inside one pass, splits them unreliably. (#1709)
- **Outlines cost what they outline.** The outline overlay drew a full-screen pass reading 34 mask depth samples per pixel on every frame that had any mask pass, including frames where only an unlit mesh, which joins the covering-exempt mask layer, was drawn and nothing was outlined. It now draws nothing unless a mask layer has an `OutlineStyle` that `draws` (at least `OUTLINE_MIN_WIDTH_PIXELS` wide and not transparent), takes no samples for a layer with no such style, and is scissored to the masked draws' screen bounds (`GpuSubPass.screenBounds`), padded by the outline width. On a plan with no scene-depth pass, the mask target follows the scene's size after the render scale (`MaskTargetSizing`, at most the old 2048 edge) instead of a fixed 2048 square of three D32 layers: 15.9 MB instead of 50.3 MB at 1093x480. With a scene-depth pass it keeps that target's size, because fog compares the two. `Renderer.maskTargetBytes` reports it. (#1709)

### Fixed

- **A paused app no longer reads as running.** `SceneAppLifecycleRuntime.fps` averaged the last frames' times with no clock, so while an Android app sat in the background (its render thread stopped, as it should) the value stayed at the last foreground rate. A consumer build reported 66 fps for five minutes. The runtime now forgets its recorded frames on `pause()`: `fps`, `averageFrameTimeMs` and the scene's frame stats read 0 until frames arrive again, and the new `isPaused` says which. `FrameStats.reset()` is the new call that does it. `docs/architecture/architecture.md` now describes what stops when an Android app goes to the background, and that the host calls nothing. (#1709)
- **Streamed scenes let go of uploaded LOD meshes, skinned CPU data, sprite textures, and removed terrain clipmaps.** `GltfAssetResolver` now drops CPU vertex/index copies for releasable models with `MSFT_lod` levels (and clears `levelBases` once all levels upload), stops parsing an unused static mesh fallback for skinned `.gltf` models, strips raw image bytes and uploaded vertex/index arrays from releasable skinned scenes while keeping their skeleton, skins, and animation clips intact for `getLoadedScene`, and reloads dropped LOD levels through `loadMesh` / `SpawnedModels.mustLoad`. `AssetSourceTextureResolver` now wraps decoded images with `asReleasingGpuImageSource` so uncompressed RGBA8 pixels drop after GPU upload and clears its maps on `close()`. `TerrainClipmapSystem` now prunes trackers for removed `TerrainComponent` entities and falls back to reference-identity lookup + re-bucketing when mutable `TerrainComponent` fields (`isVisible`/`revision`) shift its hash code, instead of pinning or duplicating trackers. (#1709)
- **Offload platform filesystem, resource reads, and deferred scene loading onto `ioDispatcher` and bound default WebSocket connect waits.** Added `com.awakekt.awake.core.io.ioDispatcher` (`Dispatchers.IO` on Desktop/Android/iOS, `Dispatchers.Default` on WasmJs), wrapped blocking `AndroidFileSystem`, `NioFileSystem`, `IosFileSystem`, and `readResourceBytes` calls in `withContext(Dispatchers.IO)`, moved `SceneRouterRuntime`'s default deferred-route load scope from `Dispatchers.Default` to `ioDispatcher`, and installed a 10 s `HttpTimeout.connectTimeoutMillis` on `KtorWebSocketTransport`'s default client. (#1860)

## [0.62.0] - 2026-11-21

### Added

- **A steady frame rate on Android phones.** Set `AndroidFrameLoop.steadyRate` to `SteadyRate.Auto` and, while the frame-rate mode is `FrameRateMode.Auto`, frames run at the fastest rate the panel holds evenly that their cost fits. On a 120 Hz panel that is 120, or 60 for frames costing 12 to 16 ms, instead of an unpaced mix of one-refresh and two-refresh frames that reads as 60 to 83 and keeps changing. With Swappy pacing, 40 and 30 are candidates too. The window is asked for the rate (`Surface.setFrameRate`, fixed source), so the panel can switch to it. The rate steps down once the p90 frame cost passes 95% of its budget, steps up once the last 2 s fit under 75% of the faster one's, and never changes twice within 2 s. A frame's cost is its own work: the renderer reports its fence, acquire and present waits and its GPU time through `FrameCostReport`. `SteadyRate.Fixed(fps)` holds one rate. `AndroidFrameLoop.steadyRateStatus` gives a HUD the rate, why it was chosen, the p90 cost, the candidates, the panel's refresh rate and what holds it. `SteadyRate.Off` stays the default, so nothing changes until an app opts in; desktop and web are untouched. (#1699)
- **Keep chosen entities at full detail.** Tag an entity `DetailPin`, or give its scene node a `detail_pin` component, and it draws its `LodGroup`'s level 0 whatever its distance, and so does every group that follows it. `AnimationSystem` poses its skinned model every frame, whatever the `AnimationUpdateRate` would hold it for. An entity whose enabled `SocketAttachmentComponent` follows a pinned one (a weapon, a rider) is pinned too, up to four attachments deep. A game can then tighten the detail and animation bands for a crowd without the player's own character, its target or its mount dropping detail with it. Selection stays allocation-free with pins present. (#1805)
- **Linear distance fog.** `Fog` and `SceneFog` gain `mode` (`FogMode.Exponential`, the default, or `FogMode.Linear`) and `start` and `end` in metres from the eye. A linear fog leaves everything nearer than `start` clear and reaches the fog colour at `end`, in the `textured` and `lit_shadow` shaders on Vulkan and WebGPU. All three fields may be written at runtime and take effect on the next frame. A range the shaders cannot ramp across (a negative or non-finite start, or an end at or before it) is refused. A document without the fields fogs exponentially, exactly as before. The frame uniform block gains a last `fogRange` field (16 bytes), and `GpuEnvironmentState`, `EnvironmentUniforms` and `FrameUniformBlock.pack` gain `fogStart` and `fogEnd` (linear while `fogEnd` is beyond `fogStart`, both 0 by default), all additive. (#1807)
- **A scene sets its terrain's geometry clipmap.** `SceneTerrain` gains `clipmapRings` (2 to 8), `clipmapRingResolution` (an even 16 to 256 cells a side) and `clipmapBaseSpacing` (metres, above 0), which reach `TerrainComponent.clipmapConfig`. They default to the clipmap every terrain drew with, 6 rings of 64 cells starting at 2 m, so a terrain without them draws as before; a terrain saved now writes them. A finer grid halves the vertex spacing at every distance: 1 km from the camera it is 32 m at 64 cells, 16 m at 128 and 8 m at 256. The terrain guide lists the vertex and triangle counts per setting. (#1809)

### Changed

- **FXAA turns on and off from the next frame.** A settings screen that changes `RenderQualitySettings.antiAliasing` between `Off` and `Fxaa` no longer waits for a restart: the engine applies it before the next frame through the new `Renderer.switchAntiAliasing`, on a single-sampled scene pass, on Vulkan and WebGPU. A change to or from an MSAA mode still rebuilds the scene's attachments and pipelines, so it applies on the next start. `awakeVerify` also gains a provenance gate: a shader that carries a name listed in `docs/reference/third-party-names.json` (FXAA, SMAA, Kawase, the dual-filter blur, PBR Neutral) fails without a `source-provenance.json` entry that names it, or a pending review owned by a tracker. (#1791)

### Fixed

- **Projects from the game, plugin and project templates list Google's mirror of Maven Central first, Central right after it.** A Central edge that throttles a build (429) or answers 404 for a third-party module it serves no longer fails resolution: Gradle asks the mirror first, and only a 404 from the mirror moves on to Central. The mirror is never asked for `com.awakekt` modules, which it doesn't carry; those still come from Central. Core's own builds list it the same way. (#1592)
- **`IndexedAssetSource` takes its key provider as a trailing lambda again.** 0.61.0 added `limits` after `keys` in the constructor and both `open` functions, so a 0.60.0 call that passed `keys` as a trailing lambda stopped compiling: the lambda met a `BundleMemoryLimits`. Each now has an overload that ends with `keys`, required and nullable, with the same JVM signature as 0.60.0's; every 0.61.0 call still resolves as before. (#1832)

## [0.61.0] - 2026-11-20

### Changed

- A glTF `emissiveTexture` now masks the emissive factor on skinned meshes, as it already did on static ones, so a creature with one painted emblem glows on the emblem instead of all over. With no emissive texture the factor stands alone, as glTF specifies: **a textured mesh with an emissive factor and no emissive texture now glows by the factor**, where before it didn't glow at all (skinned meshes already did). A mesh whose emissive factor is 0, the default, renders as before (#1829).

### Fixed

- `IndexedAssetSource` no longer fills the heap as a world loads its content bundles. Reads that each needed a different bundle used to fetch them all at once, with no limit, and a fetch held its bundle twice (an encrypted one four times). Now at most two bundles are fetched at once, by reads and `prefetch` alike (`prefetch` ran up to six), and each is held once, its members copied out as they are cached or read. 200 small bundles read at once with no cache peak at 18 MiB of retained heap, down from 139 MiB, and an 80 MiB bundle written to a cache at 83 MiB, down from 209 MiB (336 MiB sealed). `BundleMemoryLimits`, a new parameter of the constructor and of `open`, sets how many bundles are fetched at once (a host with heap to spare and a slow link can raise it; a phone can set 1) and how many bytes of members are kept without a cache (#1619).
- `Modifier.testTag` builds its semantics configuration only when the node's tag changes, not at every composition, so a recomposed frame of tagged nodes allocates 39 B a node for their tags, down from 111 B (#1742).

## [0.60.0] - 2026-11-20

### Added

- `Renderer.frameGpuTiming` splits a presented frame's GPU time by part (`GpuFramePart`: shadow depth, scene depth, mask, scene, post, upscale, UI) and reports how long the CPU waited on the GPU's fences and on the swapchain acquire. Vulkan fills it from timestamps written between the parts; `FrameBreakdownSample.gpu` and nine new `FrameBreakdown` summary keys (`gpuShadowDepthMs` … `gpuUiMs`, `frameResourceWaitMs`, `acquireWaitMs`) carry it to a frame report (#1709).
- `FrameSpans` takes the `TimeSource` its spans read, the monotonic clock by default, so a test can time spans on a clock it drives (#1592).

### Changed

- **Outlined and shadowed text is as crisp as plain text at small sizes.** A text run with an outline or a shadow drew its fill from the distance field at every size, so at or under the pixel-glyph limit it came out softer than plain text of the same size: on Vulkan and WebGPU, 16% to 27% of plain text's solid pixels at 11 to 14 px. Its fill now comes from the same exact-size pixel glyphs a plain run draws, over its outline and shadow from the effect field, unchanged (#1061): one text node draws what took a fill-less decorated node with plain text over it, pixel for pixel, at one more glyph batch a run. Above the limit, and under a scale or size animation, a decorated run draws as before (#1808).

### Fixed

- `Row`, `Column`, `FlowRow`, `FlowColumn` and the `align` modifiers no longer box their sizes on Kotlin/Wasm: each child they placed went through a SAM-converted reference that boxed every `Int`, about 100 B a child each frame. A still 162-node HUD's layout stage allocates 8.7 KB a frame in a browser instead of 28.5 KB, and 0.1 KB instead of 16.6 KB when it only places (#1621).
- `Modifier.background` keeps its resolved outline while its shape, size, density and direction stay the same, and `RoundedCornerShape` no longer builds a vararg array to fit its corners: a rounded background painted every frame allocates 88 B a frame instead of 225 B (JVM with escape analysis off, as Android allocates). Shapes other than `RectangleShape` and `RoundedCornerShape` resolve every paint, as before (#1742).
- A border, a corner gradient background and a list gradient background keep their resolved outline and check their cached mesh field by field, so painting one no longer builds an outline or a key every frame, and a gradient drawn at full alpha is no longer copied. Each further one adds 88 B to a drawn frame (96 B for a corner gradient), down from 128 to 232 B (#1742).
- A canvas element builds its `canvas-element-<id>` test tag once, not each time it is composed: on a host that composes every frame, the tag's string and semantics configuration cost about 310 B per element per frame (4,359 → 4,047 B for each further element of a composed canvas frame, on the JVM with escape analysis off, as Android allocates) (#1742).
- A frame that composes its semantics again with the same values hands back the semantics tree it built before, instead of rebuilding and re-merging every node's configuration; a semantics configuration also stores its few properties in one small array rather than a hash map. A composed frame of 100 tagged nodes allocates 111 B a node for its semantics, down from 605 B (#1742).
- Vulkan hands back the `GpuResolvedDraw` a draw resolved to last frame while it would resolve to the same one, as WebGPU does, and an opaque draw's sort key is 0, as on WebGPU: a moving, shadowed draw allocates 118 B a frame instead of 222 B (JVM with escape analysis off). No public API changes (#1742).
- **Composing an unchanged `Text` allocates nothing.** Each composition of `Text` built a merged `TextStyle`, a measure policy, a paint element and a modifier chain, even when its text, style and parameters equalled the last composition's, and every `Layout` built a lambda to update its node: 128 B a plain `Text` and 216 B one with a merged style and a modifier from its caller, every frame a host composes. `Text` now hands back the last composition's style, policy, element and chain while their inputs are equal, and `Layout` sets its node between `Composer.startNode` and `Composer.endNode`, the halves `Composer.node` is now built from, rather than through a lambda: 0 B a `Text` on the JVM, with escape analysis on or off. Every other `Layout` node stops allocating its update lambda too (#1813).
- A `SubcomposeLayout` that stops subcomposing a slot no longer throws a `ConcurrentModificationException` in a browser: it read the slot's entry after removing it, which the JVM allows and Kotlin/Wasm does not. CI now runs the Compose UI runtime's common tests in a browser.

## [0.59.0] - 2026-11-20

### Added

- Vulkan and WebGPU build the scene pass for `renderQuality { antiAliasing }` when the app sets it, resolving a mode the device lacks to the nearest cheaper one, and their renderers report `supportedAntiAliasing` and the `antiAliasing` in effect (#1791).
- `AntiAliasing` (Off, FXAA, MSAA 2x, 4x, 8x), the scene's anti-aliasing as a graphics setting: `renderQuality { antiAliasing }` picks it, `Renderer.supportedAntiAliasing` lists what the device offers and `Renderer.antiAliasing` names the mode in effect, and `AntiAliasing.resolve` falls a missing mode back to the nearest cheaper one the device has (#1791).
- `renderQuality { antiAliasing = AntiAliasing.Fxaa }` turns on FXAA for every scene camera: each camera whose post-processing has no FXAA stage that runs gets one, last in its chain, at the renderer's `effectQuality` (`effectsForAntiAliasing`). `FxaaEffect.quality` is now a real tier, the contrast a pixel needs before it is filtered (Low 0.25, Medium 0.166, High 0.125, unchanged), where before every tier but Off filtered the same pixels. The stage is documented as what it is, FXAA-style edge anti-aliasing with no end-of-edge search rather than FXAA 3.11, with an "origin unrecorded" provenance entry (#1791).
- A manual `Cache maintenance` workflow lists the GitHub Actions cache entries whose key contains a substring and deletes them unless it is a dry run, so a cache entry that breaks the jobs restoring it can be removed without the web interface; see "Gradle User Home cache" in `docs/release-process.md` (#1592).

### Changed

- Asking a scene's image map for its size allocates nothing (#1742). A scene canvas with an asset source reads it on every poll, which a skip-enabled host makes every frame, and each read built a map of every loaded image: 344 B a read with two images loaded, 0 now. `AssetImages` counts its loaded images by walking the entries it was asked for.
- A tiled `ImageFill` draws each repeating slice as one quad instead of one quad per tile (#1795). The UI texture shader wraps a repeating region inside its atlas sub-rect with `fract` and samples with the unwrapped derivatives, so mips and filtering do not seam at the wrap, on Vulkan and WebGPU alike; the pixels are the same. A tiled frame's allocation no longer grows with its tile count. New: `DrawScope.drawTextureRepeated`, `UiDrawPrimitive.Texture.repeatX`/`repeatY`, and the 16-float `VertexFormats2D.Texture` layout the texture pipeline now draws through.

### Fixed

- A scene canvas with followers skips its still frames again after a follower is hidden or leaves the canvas (#1512). The hidden follower's plan still said "drawn" while no composition drew it, so every placement bumped the followers' composition revision and the host composed and laid out twice on every frame, never skipping one. Plans a frame did not make are dropped. `mutableStateOf(value, label)` names a state in diagnostics, and the canvas's own states carry labels, so `ComposeHost.explainPlacement` reports `MutableState(FollowerPlans.composeRevision, value=…)` rather than a bare value.
- CI runs the whole test suite of 51 more modules (about 2,050 tests) that it never ran, and `verifyCiTestCoverage` now fails a test class of any of them that no step runs (#1592).
- CI runs every `compose:ui` and `compose:foundation` test, and `verifyCiTestCoverage` (in `awakeVerify`) fails when a test class of those modules runs in no CI step (#1592). CI named their tests one class at a time, so 116 of 123 test classes only ever compiled: #1765's gates ran nowhere, and `ComposeHostTest` stayed red on `main` after #1781 stopped a pointer capture from taking the keyboard. That test now holds #1781's contract: a capture claims its pointer, and a non-modal panel leaves the keys to gameplay.
- Core's build resolves its dependencies from Google (its own groups), Maven Central and the `io.ygdrasil` mirror only: Maven Local and three snapshot repositories, two of them retired hosts, served it nothing and added a lookup, and a host that could fail one, to every missing module. The templates and `tools/` consumer builds ask Maven Local for Core's own group only (#1592).
- Gradle plugin resolution lists the Plugin Portal last, after Google and Maven Central, in the root and `build-logic` settings, so a Portal outage no longer fails builds whose plugins Central or Google serve: a repository that errors stops the search instead of falling through (#1592).
- Plugin and dependency resolution no longer fails on another repository's error for what that repository doesn't serve: Google is asked only for its own groups (`androidx`, `com.android`, `com.google`) in every build, and Google and Maven Central exclude the plugins only the Gradle Plugin Portal serves (`kotlin-dsl`, foojay's resolver, kotlinx-benchmark, and the templates' ktor and jib), an exposure listing the Portal last opened (#1592).
- CI caches the Gradle User Home with `setup-gradle`'s basic provider again. The enhanced provider kept restoring a Gradle User Home that failed every WebGPU release pin job on jars Central serves; why, and when to try it again, is in "Gradle User Home cache" in `docs/release-process.md` (#1592).

## [0.58.0] - 2026-11-19

### Fixed

- Draw opaque terrain after backdrop features so a cubemap loaded during play cannot cover the ground.

## [0.57.2] - 2026-11-19

### Added

- **Faster `World.get<T>` / store lookup and unboxed `EntityList` / `EntitySet` collections in `awake:ecs`.** Bound `ComponentStore` references directly in `TypeKeyTable` (with interleaved key/store slots and collision-avoiding multiplicative seeds) and per-index store arrays, added `World.componentStore<T>()`, `World.componentStore(KClass)`, and `World.componentStore(ComponentType)` overloads, and introduced zero-boxing `LongArray`-backed `EntityList` and `EntitySet` primitives for per-tick scratch buffers and membership sets (#1780).

### Fixed

- **UI pointer capture no longer blocks keyboard gameplay keys, touch controls share the screen with world orbit/pinch, and Vulkan queue submissions are serialized across threads.** `InputOwnership.blocksGameplayKeys` / `blocksGameplayKey` now block only on text focus or an open modal, `InputOwnership.capturedPointerIds` lets `GameplayInput` and `CameraSystem` isolate UI-captured touches from world orbit and two-finger pinch, and `GraphicsDevice.queueLock` / `TransferContext` plus frame-thread `SkyboxCubemapSystem` attachment protect `vkQueueSubmit` against concurrent uploads.

## [0.57.1] - 2026-11-18

### Fixed

- A subcomposition reads its parent's composition locals as they are now (#1774). `SubcomposeLayout`, and so `BoxWithConstraints`, gave each slot its parent's locals once, when the slot was made, so a provided value that changed later never reached what the slot composed: the soft keyboard's `LocalWindowInsets.ime` stayed 0 inside a `BoxWithConstraints` after the keyboard opened, as did a theme or palette that changes at run time. `Composition.updateParentLocals` lets a subcomposition take them before each pass, and copies nothing when they are unchanged.
﻿- A model spawned again after its mesh left the asset library is read again and draws, instead of failing (#1753). A model let go of once uploaded (`releaseAfterUpload`, or read through `loadModel`) that a spawn named again, once its last renderer had despawned and the library had no retained budget to keep its mesh, threw `glTF mesh '...' let go of its CPU copy once uploaded` on the spawn's frame, because `SpawnedModels.mustLoad` only asked whether the model was loaded. It now also asks whether the mesh or material was let go of and the library no longer holds it, and then the spawn waits for a read of the model, as for a model not yet loaded. `GltfAssetResolver.isMeshLetGo` and `isMaterialLetGo`, and `SceneAssetLibrary.isMeshBuilt` and `isMaterialBuilt`, are new.
- Retry the pinned Android NDK install before Linux Vulkan CI and release builds so a corrupt download can recover without restarting the job.

## [0.57.0] - 2026-11-17

### Added

- `ComposeHost.explainPlacement` names what placement changed that composition read, on a frame that therefore composed and laid out twice (#1512): `ComposeFrameCounts.placementCause`, `placementCauseSource` (the state written or polled source that moved) and `placementCauseOwner`. `Composition` and `LayoutComposition` gain `explains`, `cause`, `causeSource` and `causeOwner` for the same. A debug aid, off by default, recording and allocating nothing while off.
- `RenderQualitySettings.effectQualityOverride` pins the effect quality the preset would choose (#1709).
  - With `shadowBudgetOverride`, an app can keep `RenderQuality.Auto` and its dynamic resolution while its own effects and shadows hold.
  - On a phone, Auto otherwise draws Low effects and two 1024 shadow cascades.

### Changed

- Android text input keeps the app visible in landscape (#1770). The keyboard used to open its full-screen extract editor while a text field had focus, which hid the game entirely; `createAwakeInputConnection` now sets `IME_FLAG_NO_EXTRACT_UI` beside `IME_ACTION_DONE`, so the app stays drawn above the keyboard and can lay itself out from the IME inset. A host that wants the extract editor sets the new `Input.textInputExtractEditor`.
- A skipped frame that moves nothing allocates almost nothing per element (#1512). On the JVM, a 200-plate follower HUD's skipped frame fell from 358 KB to 12 KB still, and from 378 KB to 102 KB moving.
  - The semantics tree is handed back when nothing it was built from changed, and rebuilt around its kept configurations when only bounds moved. `ComposeHost.verifySkippedCompositions` checks the reused tree against a fresh build, and counts differences in `ComposeHost.staleSemantics`.
  - `Modifier.onPlaced(OnPlacedListener)` reports bounds without boxing them. The canvas uses it, and keeps an unmoved element's bounds object.
- `Box` places its children without allocating on Kotlin/Wasm (#1512). The standard `Alignment`s, and the alignment `Box` builds from a horizontal and a vertical one, are objects rather than lambdas through the SAM constructor, whose Wasm wrapper boxed both `IntSize`s and the `IntOffset` result on every child placed. The canvas's `OnPlacedListener`s are objects too, for the same reason, and `Constraints` reads its maximums without boxing.
- The Vulkan shadow depth pass binds each caster's vertex buffers without allocating (#1742). It built a new offsets array for every draw in every cascade; every vertex buffer binds at offset 0, so the pass now shares one. Each further moving, shadowed draw adds 303 B to a frame's garbage on the JVM instead of 375 B, and a 500-draw frame 230 KB instead of 266 KB.
- A lit draw of a material that declares no factors packs its uniforms without allocating (#1742). Its default metallic and roughness were packed by a new writer for every draw, every frame; they are packed once and copied. Each further moving, shadowed draw on Vulkan adds 222 B to a frame's garbage on the JVM instead of 254 B.
- Vulkan prepares each draw without allocating an object for it (#1742). `prepareGpuDraw` built a `PreparedDrawCall` for every draw on every frame, which the draw preparer copied into the draw's `GpuResolvedDraw` and dropped; it now fills one the preparer keeps. Each further moving, shadowed draw adds 375 B to a frame's garbage on the JVM instead of 463 B, and a 500-draw frame 266 KB instead of 310 KB.
- ECS systems no longer box every entity they visit to find new ones (#1742). `ShaderEffectSystem`, `TerrainContentSystem`, the project's audio listener and its character sensor bodies handed `World.queryEach` a function kept in a field, which is called through its generic `invoke` and boxes each `Entity`; they now write the lambda at the call, which the inline query inlines. A desktop JVM's escape analysis hid the cost, which Android pays, so `verifyInlinedQueries`, part of `awakeVerify`, now rejects an ECS query handed a function object.
- `UniformWriter.put` writes one or two fields without allocating (#1742). Its `vararg` built an array of fields on every call, several times a draw on every frame; one- and two-field writes now have overloads of their own, which Kotlin picks with no change at the call site. Each further moving, shadowed draw on Vulkan adds 254 B to a frame's garbage on the JVM instead of 303 B.
- **ECS sparse indexes hold only the pages their entities fall in.** Every component set and query family kept one `int` array sized to the highest entity id it had held, mostly empty: 13 MiB of live heap in a populated scene a consumer measured on its way to Android's heap limit (#1753). The index now makes pages of 64 ids the first time one of their ids is set, so a set of 160 entities in a 16,384-entity world holds 2.7 KiB rather than 64 KiB, or about 34 KiB when its entities are scattered across the world. Looking an entity up reads one more array and still allocates nothing.
- **A played project's glTF models let go of their CPU copies once uploaded.** The glTF resolver kept every static mesh's geometry and every material's image file bytes for its whole life, so that a mesh or material released and needed again could be made again: 27 MiB of live heap in a populated scene a consumer measured on its way to Android's heap limit (#1753). `GltfAssetResolver.releaseAfterUpload(path)` lets a model's static geometry go once its mesh is made and its images go once its material is made (`GpuImageSource.releaseImageData`), and a mesh or material made again reads the model again first, through `loadMesh` and `loadMaterial`, the async path a scene makes its meshes through. The project runtime marks the models its scene preloads, and models read through `loadModel` are released the same way; `keepAfterUpload(path)` keeps them for a host that reads them itself, such as for picking or collision. A model with levels of detail keeps its geometry, which the levels share. Making a released mesh again synchronously, with no load first, such as through `runtime.requireMesh` or a synchronous `spawn` after its GPU mesh was destroyed, fails with a message saying to load it, and a released material made that way draws untextured.
- **A decoded terrain holds its heights in one `FloatArray`.** `SceneTerrain.samples` decoded into a `List<Float>` of boxed floats, kept for as long as the scene document stayed loaded: 20.4 bytes a height, about 14 MiB for a 707,000-height region in a populated scene a consumer measured on its way to Android's heap limit (#1753). The samples now decode, and export, into one `FloatArray` behind the same `List<Float>` type, 4 bytes a height. A scene's JSON, its exported schema and `SceneTerrain`'s signatures are unchanged, and the decoded terrain equals one built from a plain list of the same heights.

### Fixed

- A dependency or plugin download that Maven Central or the Plugin Portal answers with a 429, a 5xx or a timeout is retried for about a minute, not three seconds (#1592). Gradle's default of three attempts gave up inside Maven Central's rate limiting, which failed five CI runs on 16-17 Nov before they built anything. `gradle.properties` and `build-logic/gradle.properties` raise the attempts to six and the first wait to 2 s.
- The engine showcase's Android device tests compile again (#1709). Two docs sample tests read `LaunchParameters` from `awake:engine:window`, which their common test source set never declared: desktop and browser tests reached it through the WebGPU backend, and Android only through Vulkan, which does not expose it. Every pull request now compiles each module's Android device tests, so a scheduled run on a device is no longer the first to find such a break.
- Animations advance once a frame, however many times the frame composes them (#1764). `rememberLoopingPhase`, `animateFloat`, `animateTrailing`, `ShadcnToaster`, `ShadcnNumberStepper`, the canvas stepper's repeat and the canvas state transition added the frame's delta on every composition pass. A frame that composes twice, because placement wrote state composition read, ran them twice as fast; and a host verifying its skipped compositions reported a stale skip for one inside `BoxWithConstraints`, whose content its own check composed a second time. They now advance through the new `FrameStep`, which hands each frame's delta out once.
- A text run's settle after a size change, a scale or a sub-pixel move counts frames, not measure and paint passes (#1764). `verifySkippedCompositions` measures a skipped frame twice, so on the frame the hold ran out it reported a stale skip that was not there: distance-field glyphs at a fractional y against pixel glyphs on a whole pixel. A frame that lays out twice because placement wrote state, as a centring layout does, settled a run in 4 frames instead of 8.
- A terrain collider lies on the ground the clipmap draws (#1768). `TerrainColliderSystem` built the Jolt heightfield from the raw heightmap samples, which splits each quad once along its diagonal, while level 0 of the clipmap draws it as finer cells displaced by the bilinear height. On a twisted quad the two differ by up to `|a+d-b-c|/4`, and a character stood up to 1.5 m above or under the drawn slope. The collider is now built at level 0's spacing from bilinearly upsampled samples, with the same diagonal as the drawn mesh, on every host, a game server included. New in `awake:asset:terrain`: `Heightmap.clipmapColliderFactor` and `Heightmap.upsampledSamples`. A 513x513 map at 4 m spacing builds a 1025x1025 collider.

## [0.56.0] - 2026-11-17

### Added

- A canvas whose elements read game state through `bind` no longer composes every frame under `skipUnchangedComposition` (#1512).
  - Each field a shown bound element reads is polled for its value, and the canvas composes only when one changed.
  - Bound fields are read through each component's scene binding without building JSON. A poll costs 2.4 KB and about 40 µs a frame on the JVM for 100 bound elements, where the JSON export cost 126 KB and 186 µs.
  - `CanvasBinding.fieldPaths()` lists the fields a binding reads.
- Canvas parts count their own changes: every canvas component and widget is a `CanvasRevised` whose `revision` moves when a property is set to a different value and stays put on a write of the value already there, and `CanvasElementBase.contentRevision` combines an element's own fields, its parts and which parts it has, so a host that skips unchanged frames can see writes made straight to a component (#1512). An element given a `CanvasChanges` through `CanvasElementBase.changes` reports every such change to it, so a host checks one counter for a whole canvas. Counting allocates nothing on the JVM or in the browser. A `layout`, `cluster`, `bind` or `particles` write of the instance an element already holds no longer bumps `componentsVersion`.
- `SceneCanvas` can be drawn by a host that skips unchanged frames (`ComposeHost.skipUnchangedComposition` and `skipUnchangedMeasure`): it composes again when an element's content changes, through the element or straight to a component, when an element or canvas component is added, replaced, removed or swapped, when a node is reparented, and when the locale, images or fonts change, and every frame while an element follows a node, reads a binding, shows a camera's picture or is being held, dragged, moved or typed into (#1512). A still check costs 4 µs at 300 elements and 31 µs at 3,000 on desktop, and allocates nothing.
- `StateFlow.collectAsState { … }` and `Store.collectAsState { … }` read one part of a flow's state (#1512).
  - A composition that read the part is invalidated only when that part changes.
  - A frame whose flow did not change costs one identity check, and allocates nothing.
- `StaleSkip.owner` names the layout node that draws the first primitive a stale skipped frame got wrong, as `measureCauseOwner` does for a measure (#1512).
- The Android Vulkan JNI library links Swappy, the frame pacer from `games-frame-pacing` 2.1.3, and `com.awakekt.awake.vulkan.swappy.SwappyVk` exposes its Vulkan entry points (#1699). Nothing calls them yet. The setting that switches Android frame pacing between sleeping and Swappy follows, with sleeping the default. Swappy is linked from its static library with the bindings' own `c++_static`, and its symbols are hidden. The published Android artifact gains no dependency and needs no `libc++_shared.so`. `scripts/swappy-symbols.sh` checks both ABIs in CI.
- An Android app can pace a frame-rate cap with Swappy instead of sleeping: `AndroidFrameLoop.framePacing = AndroidFramePacing.Swappy` (#1699). `AndroidFramePacing.Sleep` stays the default, and with it no Swappy call is made.
  - With Swappy chosen, the Vulkan backend wires each step into it:
    - Swappy's device extensions;
    - its queue, the activity, the window, and each swapchain;
    - the swap interval for the frame-rate mode;
    - presents through `SwappyVk_queuePresent`;
    - the window's fixed frame rate for a cap.
  - It sets `AndroidFrameLoop.presentPacing`, so the loop never sleeps a frame Swappy already paces.
  - The choice can change while the app runs, without a new swapchain.
  - Whether frames are evenly paced is still to be measured on a device.
- A scene picks which pointer button orbits its camera: `camera_rig.orbitButtons` (`CameraRig.orbitButtons`, `CameraOrbitButtons` in `awake:core:camera`) is `PrimaryOrSecondary`, the default and today's behaviour, or `SecondaryOnly`, which leaves a primary drag to the game, for a client whose primary button walks and steers. One finger on a touch screen still orbits under either. A played project reads it from the scene, so no host needs its own `CameraSystem`.
- An app picks its shadow maps' depth format in `renderQuality { shadowDepthFormat = ShadowDepthFormat.Depth16Unorm }` (`RenderQualitySettings.shadowDepthFormat`), read once as the engine builds its GPU resources; it wins over `VulkanEngine.shadowDepthFormat`, which a host had to set before the engine started (#1709).
- `CameraPose` in `awake:core:camera`: the allocation-free pose math a yaw-and-pitch camera runs every frame (view direction, orbit eye, look turn, scroll and pinch zoom, view-plane pan, free-fly direction), usable without a scene. `CameraSystem` in `awake:scene:controls` now runs it, with the same results as before.

### Changed

- Canvas followers are planned and placed while placing, not while composing: with `ComposeHost.skipUnchangedComposition` and `skipUnchangedMeasure` on, a frame whose followed nodes only move places and draws its followers without composing or measuring, and composes again, in the same frame, only when which followers are drawn, or one's size, scale, density or pin, changes (#1512). A world canvas of 200 name plates and a minimap draws a moving frame in 1.3 ms and 378 KB on desktop, against 4.7 ms and 2,874 KB when it composed every frame. A camera view repaints itself each frame. `FrameClock.frame` counts the host's frames.
- A release tag's **Publish** run reuses its release-cut rehearsal's Consumer result, skipping its longest job (67 to 76 minutes), when the tagged tree is exactly the tree a green rehearsal verified and Central's latest Vulkan release is the one the rehearsal built the templates against; anything else, or `AWAKE_FULL_CONSUMER=true`, runs Consumer in full, and the run summary says which and why (#1592). Consumer also logs the size of its local publication.
- CI's `Physics (iOS)` job takes its runner label from the repository variable `CORE_IOS_RUNNER`, and runs on `macos-15` when it is unset (#1362). A larger or self-hosted macOS arm64 runner can take the job without a workflow change, when hosted `macos-15` runners are held by Publish.
- The iOS native action caches the JoltC and JoltPhysics static libraries, as it already caches MoltenVK (#1592). The cache key is the JoltC submodule commit, the build script and CMake helper that configure it, and the runner's Xcode version, so an image with a new SDK rebuilds. The device and simulator slices are cached apart, each under a key and path naming only its own slice, so a restore cannot put one where the other's link reads it. On a hit the CMake build is skipped for that slice, and only the slices that missed are built. Hit or miss, every library is checked: present, non-empty and arm64. Where its objects name a Mach-O platform, it must be its slice's. Only a verified build is saved. On v0.54.0 the build took 1 min 46 s in Consumer and ran again in Release. `scripts/ios-native-cache.test.sh` holds the order, and the separation of the slices, in CI's Release scripts job.
- Publish's Consumer job hands the versions it already resolved to every template check, instead of each `tools/check_template_consumer.sh` call configuring the root build again to read them (#1592). On v0.54.0 those reads took 27, 62 and 66 s, about 2.6 min of each Consumer run, a release rehearsal and a tag run alike. `tools/template_versions.sh` makes the choice, the same one the check makes on its own, and `scripts/template-versions.test.sh` holds it in CI's Release scripts job.
- **A scene canvas whose elements hold still allocates nothing to order them.** `SceneCanvas` asked its kept order for the frame's items every frame, and the order built a new list and a new `CanvasItem` per element each time, even when the sort was reused: 4,576 B a frame for 126 elements, and about 77 KB a frame in a populated scene a consumer measured, the largest Core share of its canvas garbage. A frame whose items are the last frame's, the same element, parent and scaler at each position, now gets the last frame's list back; a frame that changes gets a new list that reuses the items that held. A list handed out is never changed afterwards.
- **A moving draw's own uniform block is packed without new arrays.** `drawBlockFloats` built a `UniformWriter`, and so a new float array, for every draw it packed, and a textured or lit-shadow draw a material payload copy besides: per draw, on every frame the draw moved, on both backends. A consumer measured the writer's arrays at about 116 KB a frame in a populated 3D scene. `DrawBlockWriters` keeps one writer per draw-block layout and the payload arrays, and the new `drawBlockFloats(drawBlockFloats, alphaToCoverageEnabled, instancedKind, writers)` packs into them; Vulkan and WebGPU each keep one. The block's floats are unchanged, and the array it returns is the writers' until the next pack of that layout.
- **Vulkan builds each resolved draw once.** Its draw preparer built a draw's `GpuResolvedDraw` and then copied it to set the depth-pass fields, two or three 23-field packets per draw per frame, and `prepareGpuDraw` built a slot-counting map on every call it was given an explicit slot. A consumer measured the copies at about 6% of a populated 3D scene's frame garbage. `PreparedDraw.toGpuResolvedDraw(depthRenderKey, alphaCutoff, depthPipeline, depthMaterialBinding, depthJointPaletteBinding)` takes those fields at construction, and the preparer uses it; the packets it resolves are unchanged.
- **Vulkan writes a frame's changed uniform slots without copying them first.** A slot block's flush copied its dirty range out of the staged array into a new one before handing it to the driver, which allocated that range every frame: in a populated 3D scene a consumer measured about 160 KB a frame on the frame thread, the largest Vulkan share of its garbage. `VulkanBuffers.writeBufferMemoryFloats(device, memory, offset, data, dataOffset, count)` writes part of an array in place, and the flush now writes the staged range through it. Desktop and Android go through the same one-copy JNI path as the whole-array write; iOS copies from the offset.

### Fixed

- `ComposeHost.verifySkippedCompositions` no longer reports a stale skip for a subtree a retained draw moved inside a translate range, which it compared by its spelling rather than where it lands, nor for a frame whose placement invalidates its composition, which the host composes again in that frame (#1512).
- The Core build no longer lists the Compose dev repository on `maven.pkg.jetbrains.space`, from which nothing resolved, and looks up plugins on Google right after the plugin portal (#1592). With that repository listed before Google and no longer answering, Gradle stopped its search there and reported AGP's plugin as "not found", which failed every CI job that started with an empty Gradle home on 16 Nov 2026. `scripts/plugin-repositories.test.sh` holds both in CI's Release scripts job.
- The heap breakdown browser tests in scene3d and render:passes run under Mocha's 120 s timeout, as the other modules' browser tests do. They finished and printed their figures, then failed with "Timeout of 2000ms exceeded", since Mocha's 2 s default applies to synchronous tests too. A failed wasmJs browser test in those modules and webgpu now prints its exception, and CI uploads scene3d's results when its step fails.
- A glTF material made again, once a scene released the first and its uploaded image's pixels were let go, no longer decodes that image on the frame thread when a prewarm makes it: `SceneAssetResolver.loadMaterial` is the material's load seam, as `loadMesh` is a mesh's, and the glTF resolver decodes the image in the scene's scope first, through `GpuImageSource.decodeAhead` (#1619).
- A scene's compile no longer allocates for each renderer's vertex animation (#1621). Instance folding compared draws' animation vectors with `==`, and on Kotlin/Wasm `Vec3f`'s data-class `equals` boxes each `Float` it compares. A scene gives each renderer its own vector, so the compile of 3,000 renderers cost 172 B a renderer in the browser (130 with transforms built), against 15 (17) for copies sharing one vector. The vectors are now compared component by component, and a browser test in the Web CI job holds the scene's compile at 48 B a renderer.
- A directional shadow under a reduced shadow budget no longer shimmers as the camera moves: each cascade is snapped to whole texels of the budget's own map size (a 1024 map under `ShadowBudget.Reduced`), not of the default 2048, where a static point moved by half texels (#1709). `shadowCascadeUniforms` takes the map size as `mapSize`.
- A casting point light's six shadow faces now follow the layers the directional light draws, not a block reserved for four cascades: three cascades and a lamp hold nine layers instead of ten, a reduced budget's two cascades and a lamp eight, and a scene with no casting sun starts its lamps at layer 0 (#1709). A frame's cascades are read from what the planner says it drew, never inferred from a pass's layer.
- WebGPU builds its shadow maps in the format an app picks with `renderQuality { shadowDepthFormat }`, as Vulkan does, over `WebGpuEngine.shadowDepthFormat` (#1709). Until now the app's choice reached only Vulkan.
- WebGPU builds its shadow maps in `depth16unorm` when `WebGpuEngine.shadowDepthFormat` asks for `ShadowDepthFormat.Depth16Unorm`, as Vulkan does since #1703, and its renderer reports the format through `Renderer.shadowDepthFormat` (#1709). Every caster pipeline and retained render bundle drawing into the shadow array now declares the array's own depth format. Built with 32-bit pipelines over a 16-bit array, as before, wgpu aborts at the first cascade. At a 1024 map the 16-bit array takes 6 MiB against 12 MiB, and draws the same picture as 32-bit on lavapipe: 0 of 65,536 pixels differ. With the rasterizer bias taken off the 16-bit pipelines, 52 pixels of acne show up.
- An anchored canvas element that eases onto whole pixels after a subpixel move steps its ease once per frame, however many times the frame draws, and repaints while it eases on a host that replays unchanged drawings, so a skipped frame no longer shows it a step behind or frozen mid-settle (#1721).
- Two fingers on an Android touch screen now pinch: the Android bridge turns the distance between the first two fingers into `Input.addPinch` steps about their midpoint, so `InputSnapshot.pinch` is set and the built-in cameras zoom. The math is `TouchPinch` in `awake:core:input`, for any touch bridge whose platform reports no pinch. While two or more fingers are down, `CameraSystem` and `CameraInputProcessor` take no orbit or pan drag, so the first finger moving with the pinch no longer turns the camera; `InputSnapshot.isMultiTouch` and `GameplayInput.isMultiTouch` say when that is.
- Two fingers on a touch screen in a browser now pinch: the browser's touch bridge feeds the fingers still down after each touch event to `TouchPinch`, so `InputSnapshot.pinch` is set and the built-in cameras zoom, as on Android and iOS. Safari on a touch screen also sends its own gesture events for those fingers; a gesture with two fingers down is left to the touches, so the pinch is counted once. A trackpad pinch in Safari, which has no touches, still pinches through its gesture events.
- Two fingers on an iOS touch screen now pinch: `AwakeMetalView` reads the first two fingers down after each touch event through the new `TouchPinch.update(Input)`, which takes them from the fingers `Input` already holds, since UIKit reports only the fingers that changed. `InputSnapshot.pinch` is set and the built-in cameras zoom, as on Android.
- CI's Web job has 45 minutes, like the other test jobs, where it had 20 (#1592). With the browser heap tests in it, a run that starts from a cold Gradle home was cut off at 20 minutes with every step so far passing, which showed as a cancelled check.

## [0.55.0] - 2026-11-16

### Added

- Frame pacing groundwork (#1699): `FramePacing` and `FramePacer` decide, per frame-rate mode, whether
  a frame is slept out, paced at present, or left to vsync, and give the swap interval and display period
  a cap needs. A cap is never paced twice. `AndroidFrameLoop.frameRateOverride` changes the mode while the
  app runs, as `DesktopFrameLoop`'s does, and the Android surface reads its mode every frame.
  `RenderFrameStats` gains `presentIntervalP50Ns`, `presentIntervalP95Ns` and `presentTiming`: the
  time between presented frames, which Vulkan measures at each present (`PresentTiming.CpuPresent`).
- `Renderer.deviceName`, `Renderer.vendorId` and `Renderer.driverVersion` (on `GpuDevice`) name the GPU a game is running on, for a quality tier that `deviceClass` is too coarse to pick and for a performance report (#1700). On Vulkan they come from `VkPhysicalDeviceProperties`, and lavapipe reports `llvmpipe (LLVM …)`. On WebGPU the name comes from the adapter's info, `device` else `description`. A browser may hide both, leaving it null, and WebGPU reports no vendor id or driver version. All three are null by default for other renderers.

### Changed

- On phones, `RenderQuality.Auto` now moves the scene's resolution to hold 60 fps (#1688). Desktops are
  unchanged.
  - `RenderQualitySettings.dynamicResolution` defaults to `DynamicResolution.Handhelds`, which runs only
    on `GpuDeviceClass.Mobile` devices. There it moves the scene's short edge between 540 pixels and
    Auto's device-class budget, so a phone never draws more than before, only less while frames run long.
  - Discrete, integrated and software devices keep Auto's fixed budget. A desktop app opts in with its
    own `DynamicResolution(targetFps, floorShortEdge, ceilingShortEdge)`, set on the settings or in
    `app { renderQuality { dynamicResolution = ... } }`. Setting `null` turns it off everywhere.
  - How it decides: it reads GPU time where the renderer measures it. Elsewhere it counts missed frames,
    probes up with back-off, and gives its steps back when a lower resolution does not shorten frames,
    as on a display capped below the target.
  - `SceneFrameStats.resolution` (`DynamicResolutionStats`: `shortEdge`, and `signal`, `GpuTime` or
    `MissedFrames`) reports where it stood after each frame. It is null while it does not run.
  - On simulated frames from a 1080-pixel panel at a 60 fps target, with the ceiling at the full panel:
    - A GPU taking 30 ms at full resolution settles at 717 pixels within 12 frames and holds.
    - Without GPU timing, 28 ms frames settle at 868 pixels and 18.1 ms, with 9 probes up in 320
      windows rather than 80.
    - A 30 Hz display dips two steps, to 875 pixels, for about a second, then returns to the full panel.
- **WebGPU holds no shadow array while no light casts, as Vulkan does since #1703 (#1698).** WebGPU's shadow depth array now follows the same `ShadowArrayResidency` policy as Vulkan:
  - A 1x1 stand-in until the first presented frame a light casts.
  - Then the layers that frame draws, at `ShadowBudget.mapSize`. `ShadowBudget.Reduced`'s 1024 texels now take effect on WebGPU: 12 MiB for three cascades instead of 48 MiB.
  - Released after a 120-frame window with no casting light.
  - An offscreen render grows the array but never frees it.

  Before, WebGPU held the three 2048-texel cascades (48 MiB) from start, whether or not anything cast. The default map size is unchanged, so a consumer that never sets a budget draws the same shadows. `Renderer.shadowMapBytes` reports the bytes held: 4 B unlit, 48 MiB lit, 12 MiB at 1024, 4 B released.

### Fixed

- A moving camera's scene compile allocates 26 B a draw in the browser, down from 284 B (#1621). Its draws were sorted through a `Comparator`, and on Kotlin/Wasm each `compare` call allocated 28 B, about 36,000 calls a frame for 3,000 draws. `StableListSort.sortWith` now takes the comparison inline, and the sort allocates nothing. The WebGPU draw path also stops leaving `DrawUniformInputs`' `kind` to its default on every draw, which cost 28 B a call on Kotlin/Wasm. Browser gates in the Web CI job hold the compile at 48 B a draw, and `docs/reference/kotlin-wasm-allocation.md` lists the call shapes that allocate on Kotlin/Wasm but not on the JVM:
  - a defaulted call to a function of four or more parameters;
  - a `Comparator`;
  - a lambda converted to a `fun interface`.
- A 3D frame's collect stage no longer allocates per renderer on Kotlin/Wasm (#1621). Collect over 3,000 renderers fell from 669 KB a frame to 13 KB in the browser, with a still camera and with a moving one. `SceneDrawCollector` filled each renderer's draw command through two calls that left parameters to their defaults. On Kotlin/Wasm such a call goes through the default-argument bridge, which allocated 140 B a call; the same call with every argument passed allocates nothing. The JVM never showed it, because the cost is wasm-only. A consumer replans every frame by default: `isRealtimeProvider` defaults to true, so reusing a still frame's plan, as earlier changelogs describe it, applies only to a host that passes false. That is why this cost was paid on every frame, still or not.
- The Maven fallback site at `https://awakekt.github.io/awake/` keeps every release its served POMs name (#1694). It used to serve only the newest two Core and newest two Vulkan releases, and each deploy replaces the whole site. So Vulkan 0.1.58, still the version consumers pinned, imported `bom-0.51.0` and depended on Core 0.51.0 artifacts the site no longer had, and a build resolving through it failed. The site now serves the newest 2 Core and newest 3 Vulkan releases, plus the Core release each served Vulkan release names, which brings Core 0.51.0 back. A deploy now fails rather than publish a POM whose BOM or dependencies are missing. It checks after deploying that every one resolves from the live site, and refuses a site over 950 MB (Pages allows 1 GB). Retention is set in one place, at the top of `.github/workflows/maven-fallback.yml`. List Maven Central first; this site only covers recent releases.
- The Maven fallback site fits again (#1694). Its first deploy under the keep-by-reference rule stopped
  at 970 MB, over its 950 MB limit, because the Core releases its Vulkan releases name (0.50.0 and 0.51.0)
  were served whole. Now only the artifacts a served POM or Gradle module names are served from such a
  release: 163 artifacts, 76 MB, instead of the 141 MB bundle. On the v0.54.0 releases the site is
  716 MB rather than 950 MB, before the wgpu4k mirror. The size is checked when the site is assembled,
  printing what each release adds, as well as before deploying. A BOM's managed versions no longer count
  as artifacts the site must hold; only its import does.
- **Vulkan holds no shadow array while no light casts.** The shadow depth array is now allocated the first frame a light casts, sized to the layers that frame draws at `ShadowBudget.mapSize`, and released again after a 120-frame window with no casting light, so a "no shadows" tier no longer keeps tens to hundreds of MiB resident. `VulkanEngine.shadowDepthFormat` offers `ShadowDepthFormat.Depth16Unorm` for mobile tiers (32-bit float stays the default), and `Renderer.shadowDepthFormat` and `Renderer.shadowMapBytes` report what is resident (#1698).
- The source-layering checks run in CI again (#1709). `verifyBackendLayering`, `verifyUiOwnership`, `verifyRenderExtensibility`, `verifyUiAuthoredUnits` and `verifyUiTestLifecycle` in each module, and the root's `verifyRenderUniforms`, `verifyRenderContractBoundary`, `verifyClipSpaceUsage` and `verifyCapabilityBoundaries`, hung off `check`, which no workflow runs. So `:awake:backend:webgpu:verifyBackendLayering` failed on main from v0.54.0 with CI green. `awakeVerify`, which the Verify workflow runs on every PR, now runs them all. The WebGPU UI's `UploadShadow`, the CPU copy of what a mesh buffer holds, is renamed `UploadMirror`, so the backend declares no content vocabulary.

## [0.54.0] - 2026-11-16

### Added

- WebGPU in a browser: `Renderer.textureMipSkip` now also shrinks PNG and JPEG images copied on the GPU (`copyExternalImageToTexture`), the path most browser images take: the chain is drawn whole, then the levels it keeps are copied into a half- or quarter-size texture and the full-size one is released, so the saving holds once uploads finish while each upload still peaks at full size. `TextureUpload` reports the uploaded size on this path too (#1660).
- WebGPU: `Renderer.textureMipSkip` leaves the top one or two mip levels out of material textures, PBR maps, compressed material images and content-feature textures (terrain layers) as they upload, for half- or quarter-size GPU images; a compressed chain skips only to a level of whole blocks, and one level skips nothing. `Texture.width` and `height` stay the source size, so pixel rects map to the same UVs, and the new `uploadedWidth`, `uploadedHeight` and `uploadedMipLevels` report the GPU image. UI images, glyph atlases, written textures, render targets, `Nearest` textures and browser images copied on the GPU upload whole. `TextureUpload` gains `uploadedWidth`, `uploadedHeight` and `uploadedMipLevels`, so an observer totalling GPU texture memory sees what mip skip saved; its released constructor stays, deprecated. Applies to later uploads; it saves GPU memory, not decode memory (#1660).
- Vulkan: `Renderer.textureMipSkip` leaves the top one or two mip levels out of material textures, PBR maps, compressed material images and content-feature textures (terrain layers) as they upload, as on WebGPU; `Texture.width` and `height` stay the source size, and `uploadedWidth`, `uploadedHeight` and `uploadedMipLevels` report the GPU image. UI images, glyph atlases, written textures, render targets and `Nearest` textures upload whole (#1660).

### Changed

- Render quality on phones: on Android and iOS, Vulkan now classes a GPU its driver reports as integrated (or virtual, or other) as `GpuDeviceClass.Mobile`, and `RenderQuality.Auto`'s Mobile budget is a 720-pixel short edge (was 900). A 2400 by 1080 phone that drew the full 1080 lines as `Integrated` now draws 720 under Auto, about 2.25 times fewer pixels; browsers already classed as Mobile go from 900 to 720 too. Mobile also brings the Mobile defaults elsewhere: `EffectQuality.Low` under Auto, and `TextureSettings`' Medium quality and 4x anisotropy. Desktop classing is unchanged. To get the previous budgets back, pass your own: `RenderQualityBudgets(autoShortEdge = RenderQualityBudgets.Default.autoShortEdge + (GpuDeviceClass.Mobile to 1080))` keeps a phone at its full 1080 lines, and `... to 900` keeps the old Mobile budget (#1688).
- Shadow cost per quality preset: `Renderer.shadowBudget` (`ShadowBudget(cascades, mapSize)`, default 3 cascades of 2048 texels) sets how many cascades a frame plans for a directional light's shadow, each one a depth pass over its casters. `RenderQualitySettings` applies `RenderQualityPolicy.shadowBudget`: `ShadowBudget.Reduced` (2 cascades of 1024) for `RenderQuality.Performance`, and under `RenderQuality.Auto` on a Mobile or Software device; High, Balanced and a desktop under Auto keep 3 cascades. So a phone under Auto, and any app on Performance, now plans 2 cascades instead of 3. Set `RenderQualitySettings.shadowBudgetOverride = ShadowBudget.Default` to keep 3. The map size is carried but not yet applied: both backends still allocate 2048-texel maps (#1688).

### Fixed

- WebGPU on wasm: packing instance matrices and skinned joint palettes no longer allocates on every instance. `FloatArray.copyInto` allocates on each call in Kotlin/Wasm (84 bytes in a browser), so the instance writers copy with the new `FloatArray.putFloats`, a plain loop; a same-count pack of 15 matrices drops from 1680 to about 420 bytes (#1621).
- WebGPU desktop and render parity tests now fail on uncaptured WebGPU validation errors. wgpu reports these through a device callback, so a test that only printed one, or threw it on the callback's thread, still passed. Sessions from `webGpuHeadlessScene`, `webGpuHeadlessUi` and `webGpuHeadlessPlan` now fail the test that opened them when they close. The test tasks also fail the run when any test printed an uncaptured error, and name those tests. Two tests had been passing with errors. `WebGpuShadowBindingTest` sampled a non-arrayed depth view and built a skinned-instanced pipeline without its instance layout. `WebGpuHeadlessShaderReplacementTest`'s fixture built its placeholder pipeline with no vertex layout or bindings. Both were test fixture bugs; the engine builds these pipelines correctly (#1592).
- Vulkan: an offscreen `CanvasView` no longer loses its camera on a frame whose main camera draws nothing. That frame rewrote the frame slot's camera, light and shadow block while the GPU still drew the View submitted earlier in it, so the View came out through the main camera's matrices (on lavapipe, every sampled frame; about a quarter on a mobile GPU). The frame now waits for that submission first, as a frame with draws already did (#1687).
- Vulkan on phones: a swapchain that presents suboptimally on every frame, as a landscape app on a portrait-native Android panel does, no longer throws an exception and re-queries the surface each frame. `Vulkan.vkQueuePresentKHRStatus` answers `VK_SUBOPTIMAL_KHR` and `VK_ERROR_OUT_OF_DATE_KHR` as results, and the renderer asks the surface once per swapchain whether it changed. `PresentMode.Auto`'s documentation now says what it does: FIFO (vsync), not mailbox (#1688).
- The shadow depth array holds only the layers a scene draws. Both backends used to allocate all 28 layers (4 cascades plus 4 point lights' 6 faces) of 2048-texel 32-bit depth, 448 MiB committed on Vulkan, whatever the scene drew. The array now starts at the 3 default cascades, 48 MiB. It grows once when a shadowed point light first appears: 160 MiB for one point light, and 448 MiB only when all four cast. It never shrinks mid-scene. On Vulkan the old image is freed after the device goes idle. On WebGPU it is closed at once and the cached shadow bind groups are rebuilt over the new texture. The pictures are unchanged. `Renderer.shadowMapBytes` reports the bytes allocated now (#1688).

## [0.53.0] - 2026-11-16

### Added

- `ComposeHost.frameCounts` reports what the last frame did: whether it composed and measured, and how many nodes it composed, measured and drew afresh, and how many subtrees it replayed. A host can read what `skipUnchangedComposition`, `skipUnchangedMeasure` and `retainUnchangedDraw` save on its own UI without a profiler, and see that one changed label composes and measures the whole tree. Reading it allocates nothing. `Composer.emittedNodes` counts the nodes its passes declared (#1512).
- `ComposeHost.explainMeasure` (off by default) records in `frameCounts` why a frame whose composition was skipped measured anyway: the first state written, polled value changed, subcomposition out of date or `invalidate()` since the last measure (`PhaseReadCause`), its source, and the layout node whose measure read it. `PhaseReads.explains` and `ReadOwner` are the general form. The `skipUnchangedMeasure` KDoc now says plainly that it does nothing unless `skipUnchangedComposition` is on.
- `Renderer.frameDrawReuse` reports, for the last submitted frame, the draw packets built and reused and the render bundles encoded (`DrawReuseStats`); WebGPU counts them. Built only when read, so a host that never reads it pays nothing.
- `RenderSystem3D.drawStages` reports the planning that runs before the renderer draws, as `RenderDrawStage.Collect` (features, extraction and culling) and `RenderDrawStage.Compile` (folding, sorting and each draw's GPU preparation), and a scene's `SceneSystemObserver` hears them as `render:collect` and `render:compile`, split out of `infrastructure:RenderSystem3D` like the renderer's own stages.
- `Renderer.observeDrawStages` reports a draw's prepare, upload, record and submit stages, and the scene runtime's `SceneSystemObserver` hears them as `render:prepare`, `render:upload`, `render:record` and `render:submit`, split out of the system that draws. The WebGPU backend reports them; a backend that does not keeps reporting the draw whole.
- Texture settings for a host's graphics options (#1660): `TextureSettings` (`TextureQuality` High/Medium/Low, `TextureAnisotropy` Off to X16, with `TextureSettingsPersistence`), registered with `app { textureSettings { } }` and applied before every frame like `renderQuality { }`, and `Renderer.maxAnisotropy`, `Renderer.maxSupportedAnisotropy` and `Renderer.textureMipSkip`, with `TextureSampling` deciding which textures they reach. The renderer defaults are no anisotropic filtering and full-size textures, so an app that registers no settings renders as before; the backends implement them in the following changes.
- Vulkan: anisotropic filtering from `Renderer.maxAnisotropy`, clamped to the device's `maxSamplerAnisotropy` (reported as `maxSupportedAnisotropy`). A change remakes the sampler of every linear, mipmapped texture, each material and content-feature set takes the new one before its frame binds it, and the replaced samplers are destroyed once the frames in flight have drained; `Nearest`, `BaseLevelLinear`, font-atlas and single-level textures keep sampling at 1 (#1660).
- WebGPU: anisotropic filtering from `Renderer.maxAnisotropy`, up to WebGPU's 16 (`maxSupportedAnisotropy`, which 0.53.0 reported as 1, so the setting changed nothing there). The device keeps every texture it samples, content features' included, so a change remakes each linear, mipmapped texture's sampler, and every material, UI and content bind group built with the old one is built again before it is next bound; `Nearest`, `BaseLevelLinear` and single-level textures keep `maxAnisotropy` 1, as WebGPU requires. Vulkan applies the setting since 0.53.0; `textureMipSkip` is still read by no backend (#1660).

### Fixed

- `InstancePacker` no longer boxes each instance's offset on wasm: its writer is now the `InstanceWriter` fun interface, and its indexed source `InstanceSource`, with primitive `Int` parameters, where a generic function type boxed an `Int` per instance per frame (#1621). Lambdas still convert; code compiled against the function-type constructor must be rebuilt.
- A still `CanvasOverlay` no longer defeats `skipUnchangedComposition` and `skipUnchangedMeasure`: it composes in composition rather than inside measure, and reads the frame clock only while a trail, held stepper, tooltip delay, state transition or particle is running. A draining Bar trail now advances in draw, so it repaints its bar alone. `ComposeHost` composes and lays out once more in a frame whose placement wrote state its composition read (counted in `placementRecompositions`), so a canvas sized from its placement draws its first frame and the frame of a resize at its own size (#1512).
- A hung `awake` command-line or `awake render` test in CI now dumps its JVMs' threads into the build log after 6 minutes and fails at 8, and its step stops at 20, instead of holding the Vulkan job until its 45-minute timeout with no log.
- WebGPU no longer rewrites every shadow cascade matrix to every depth pipeline each frame when the buffer already holds it: a still frame drawn again (600 shadowed draws) allocates 13.4 KB instead of 25.1 KB on the JVM, and a wasm build skips a typed array and a queue write per cascade per pipeline.
- WebGPU preparing a frame's draws allocates nothing per draw: it filled a new prepared draw for every draw of every planned frame (96 B each on the JVM, 1,000 draws a frame in the gate), though only the packet copied from it is kept. One prepared draw per renderer is now filled again for each draw.
- Measuring an unchanged UI allocates far less: 77.7 → 21.6 B a node on a HUD-shaped tree. Padding, size and fill modifiers keep one placement block per node instead of a new one per measure; Row, Column and Flow alignment and spacing no longer box their sizes; and a Box with no children allocates nothing.
- Staging a UI frame no longer copies its primitive list twice. The graphics-layer compositor hands back a frame with nothing to resolve as it is, instead of wrapping each primitive in a list of its own: about 39 B per primitive per frame, 195,400 B at 5,000 primitives, now 160 B whatever the count. The frame's primitives and those systems staged are joined once a frame, and not at all when systems staged none (#1621).
- Vulkan: `Renderer.maxAnisotropy` now reaches a content feature's own textures, terrain layers among them, which are created outside the renderer's texture registry; every mipmapped texture registers with the device and is created at the current setting (#1660).
- Vulkan: the scene render pass orders its depth attachment against an earlier pass's depth writes, so a target drawn from two frames in flight -- the scaled scene target below full render scale, or an offscreen View -- no longer reports `SYNC-HAZARD-WRITE-AFTER-WRITE` under synchronization validation, and a GPU that overlaps frames can no longer clear or transition the depth while the previous frame still writes it (#1676).

## [0.52.0] - 2026-11-15

### Added

- A Compose child that its parent's layout does not place is now skipped by drawing, hit-testing, semantics, focus and layer collection, and `LayoutNode.isPlaced` reports it. `WorldAnchorLayout` no longer measures or places a hidden anchored child, so 200 nameplates with three in four hidden cost 335 KB a frame instead of 550 KB on the JVM (#1512).
- `TranslatePush` and `TranslatePop` in `:awake:core:graphics2d` open and close a range of UI primitives drawn moved by an offset, so a subtree that moved as a whole can hand on its last frame's primitives instead of a moved copy of each. Both backends' UI staging applies them as it stages, bit-identical to staging moved copies. `rasterize()` applies them too, so screenshot and pixel tests need no change; code that reads primitive positions itself (for example `filterIsInstance<DrawCommand.Glyph>()` then `x`/`y`) reads `primitives.flattened()` instead. An exhaustive `when` over `UiDrawPrimitive` without `else` needs a branch for the two new types (#1512).
- `CanvasView.refresh` (`CanvasViewRefresh.Always` or `OnRequest`) and `SceneAppLifecycleRuntime.invalidateCanvasViews(camera)`: a View element can keep its last camera picture and draw again only when first shown, resized, its coverage changes, or the host asks, so a HUD portrait whose subject changes rarely costs no planning and no draws between requests (#1621).
- **GPU buffers created per frame show in the frame stats.** `Renderer.frameBufferCreations` (a new `BufferCreationStats`: `argumentBuffers`, `instanceBuffers`, `uniformBuffers`) reports the buffers the draw path created during the last frame, by site, on WebGPU and Vulkan; a warm frame reads zero, so a figure that stays up names the pool that is not holding. `SceneFrameStats.bufferCreations` carries it (null when headless or uncounted), `FrameBreakdownSample.bufferCreations` (a new `FrameBufferCreationSample`) feeds the `argumentBuffersCreated`, `instanceBuffersCreated` and `uniformBuffersCreated` keys of `FrameBreakdown`, and the engine showcase's stats card shows them. WebGPU's count of per-draw uniform buffers now includes the ones `uniformSlotForDraw` makes, which it left out (#1621).
- `SceneSystemObserver`, installed with `SceneAppLifecycleRuntime.systemObserver`: told before and after every run of every scheduled system (under its plan name), the infrastructure systems, the app's update block and the UI host's build, wait and stage phases, so a profile can read the heap or the clock at those marks. Not installed by default; a frame allocates the same with or without one (#1621).
- `TextureUploads.observer`: when set, told about each image texture `createImageMaterial` uploads, with the name its caller gave it (scene sprites, tilemaps, trails, particles and glTF materials pass their texture's path) and how it went up: block-compressed in which format, copied on the GPU, or as RGBA8 from the CPU. For finding which texture draws wrong on a device. Null by default, which reports nothing (#1621).
- `RenderDiagnostics.transparentSources` and `captureTransparentSources`: while draw stats are on (F2), each view's blended draws by source (mesh renderers after culling, particles, and each render feature by name), the main view apart from each offscreen capture such as a canvas view's portrait (#1621).
- `SceneSystemObserver` now reports the UI host's stages in marks of their own: `ui:compose`, `ui:measure` and `ui:draw`. `ui:build` is ended before each stage and begun again after it, so it holds only what runs between them (input dispatch, focus, semantics, the scene canvas), and no mark encloses another. `ComposeHost.frameStages` (`ComposeFrameStages`) is the hook a host installs for the same split. With no observer installed, nothing is called (#1621).
- A canvas View that keeps its picture (`CanvasViewRefresh.OnRequest`) now draws again by itself, once, when what it shows settles: a renderable attaching inside its view, such as a spawned model that loaded late, or a texture the scene waited for loading or being forgotten for a hot reload. Models attaching outside its view leave it alone. A host no longer needs to redraw on a timer to catch late assets, though a material changed on a renderer that is already attached still needs `invalidateCanvasViews` (#1621).
- `SceneNode.derived(key, build)` and `SceneNodeView<T>`: a value a module derives from a node, built once and kept with the node (it is not saved, compared or copied). A node is immutable, so the value never goes stale (#1621).
- Scene canvas nodes are marked `StaticTransform` by `CanvasNodeStaticSystem`, part of the scene runtime's infrastructure systems, since nothing reads their world matrix: a HUD of 1,000 canvas nodes no longer costs `TransformSystem` a compare each per frame. A node another element follows by name stays unmarked, and is unmarked or marked again when a follow changes. `TransformSystem.onMovedStatic`, off by default, reports a `StaticTransform` entity written after it was built, checking one in `staticCheckSlices` (16) of them each frame (#1621).

### Changed

- With `ComposeHost.retainUnchangedDraw` on, a subtree that moved as a whole now replays its last primitives unchanged inside a `TranslatePush` and `TranslatePop`, which the UI staging applies as it builds vertices, instead of copying each primitive translated. 200 moving nameplates allocate 6,138 B a frame instead of 138,402 B, and still stage bit-identically to a fresh paint. A frame's primitive list may therefore hold translate ranges: code that reads positions from `FrameOutput.primitives` or `SceneAppLifecycleRuntime.uiPrimitives`, rather than drawing them, reads `flattened()` (#1512).

### Fixed

- Re-setting a Compose node's modifier with one of the same shape, as a mark that moves does every frame, no longer rebuilds the node's modifier chain: the retained nodes take the new values in place. A HUD of 300 moving marks costs 236 KB and about 0.35 ms a frame on wasm instead of 304 KB and about 0.53 ms, and 98 KB instead of 137 KB on the JVM (#1512).
- On WebGPU, a draw whose packet would come out the same hands back its last one instead of building another, and an opaque draw's packet no longer carries its distance to the camera, which only transparent draws are ordered by. A moving camera now allocates about half as much per prepared draw (224 → 120 B at 1,000 shadowed draws, measured as Kotlin/Wasm runs) (#1555).
- On Kotlin/Wasm a reified `World.get<T>`, `has<T>`, `add<T>` or `remove<T>` no longer allocates: it allocated 56 bytes a call, a new class wrapper for `T::class` plus an allocating name hash, and `World.typeId(KClass)` allocated 180 bytes a call. Each per-entity call now allocates nothing once warm (#1619).
- A billboard `MeshRenderer` with `MeshBounds` is now culled, in every view, by the sphere it turns in: its bounds' farthest corner from its origin, scaled as it is drawn. Before, a billboard was never culled, so a canvas view's portrait camera 19,900 units above a town drew every one of the town's billboard glows, 207 transparent draws a frame in a consumer's build. A billboard that casts shadows is still never culled (#1621).
- `SceneNode.canvasElementView()` builds a component-form node's view once and keeps it on the node, instead of folding a copy of the 49-field element per canvas component on every read: 10,000 reads of an unchanged node allocated 13 MB, and now nothing past the first, for any number of nodes (#1621).
- A canvas no longer builds its element hierarchy, move-handle windows and subtree densities again every frame: `CanvasOverlay` keeps them until the items' structure changes, and finds an element's children and density by its index instead of a map. A 180-item canvas's tree costs 432 B and about 9 µs a frame instead of 25 KB and 36 µs on the JVM (#1621).
- A camera looking exactly along its up vector, such as straight up or down with the default +Y up, now has a real view and frustum. `Mat4.setLookAt` and `Frustum` take +Z for its up, as the shadow cascades do for a near-vertical light. Before, its view matrix collapsed the scene onto a line and its frustum had no planes, so culling admitted every mesh with bounds (#1621).
- A view draws only the world texts in its frustum. Every label in the world was drawn again for each view, so a canvas portrait far above a town drew every name plate in the transparent pass; a label out of one view now keeps its quads for the next, rather than being freed and uploaded again. The world text suites now run in CI (#1621).
- Fitting shadow cascades to their casters on a backend that cannot clamp shadow depth no longer tests every caster against every cascade's casting planes each frame: a caster's lowest depth is measured first, and only one below the cascade's near plane meets the planes, in one pass over the casters for all cascades. A moving frame over 3,000 shadowed props plans in about 281 µs instead of 347 µs on the JVM (#1621).
- Folding a frame's draws into instances asks the backend whether a vertex format can be instanced and tinted once per run of draws that share a format and cull mode, not once per draw: on WebGPU each tint question resolved an instanced pipeline. Folding 3,000 props takes about 161 µs instead of 183–208 µs on the JVM (#1621).
- `CookedTextureLoader` remembers a cooked `.ktx2` that is missing, so an image that was not cooked no longer asks for its `.ktx2` before every read: 9 reads of one image asked for the missing file 9 times, a failed fetch each on the web, and now ask once (#1621).
- One load of a `.gltf` model reads its `.bin` and image files once, not two or three times, and preloading a model already loaded reads nothing: a model with a `.bin` and an image read each 3 times a load, and again on every later preload (#1621).
- A particle emitter whose image fails to load is logged once, naming the image, instead of going undrawn with nothing in the log (#1621).
- A view now plans the shadow faces of only the point lights whose range reaches what it sees. A canvas view far from the world (a HUD portrait framing one subject) drew every shadowed lamp's six faces over the casters around it, 78 draws for one lamp in the reproduction; a lamp whose range misses the view's frustum lights none of its pixels, since a point light's falloff reaches zero at its range. The main view also leaves out lamps outside its frustum (#1621).
- A played project's systems now reach the app's `SceneSystemObserver` under their plan names, in plan order, instead of all being counted as `project-fixed`, `project-pre-animation` and `project-frame`. Those three marks now cover only the runner's own steps around the systems, so no mark encloses another and a profile that adds up its marks counts each system once. With no observer installed nothing changes: nothing is called and nothing is allocated.
- `TransformSystem` no longer visits every `StaticTransform` entity each frame: a frame in which no static joined, left, swapped or reset its transform skips them, and the moving entities' family is kept instead of built anew. A still town of 10,000 marked props with 10 movers costs about 0.7 µs and 0 B a frame on the JVM instead of 16 µs and 688 B, and 2 µs instead of 48 µs on wasm. `Family1.changes` and `Family2.changes` count a family's joins, leaves and component swaps A built `StaticTransform` entity now stays as built until it is unmarked, whatever its children do: an unmarked child no longer rebuilds a written static parent when it propagates (#1621).
- A `MeshRenderer` added without `MeshBounds` (by `MeshCellStreamer`, the authoring DSL or a game's own code) is now culled by its mesh's bounds, in every view, instead of being drawn by every view: a portrait looking away from 40 such cells drew all 40, and now draws none (#1621).

## [0.51.0] - 2026-11-15

### Added

- **Per-pass draw counts show in the frame stats.** `SceneFrameStats.passes` and `SceneFrameStats.renderPasses` carry the renderer's `framePassStats` and `frameRenderPasses` (null when headless or uncounted), `FrameBreakdownSample.passes` (a new `FramePassSample`) and `renderPasses` feed the `sceneOpaqueDraws`, `sceneTransparentDraws`, `shadowDraws`, `shadowPasses`, `uiDraws`, `otherDraws` and `renderPasses` keys of `FrameBreakdown`, and the engine showcase's stats card shows them, so a profile tells where a frame's draws went: scene, shadow cascades, or UI (#1545).

### Changed

- **Compose: replay a subtree's last draw output instead of drawing it** (#1512). `ComposeHost.retainUnchangedDraw` (opt-in, with `skipUnchangedComposition` and `skipUnchangedMeasure`) replays, on a frame that composed and measured nothing, each subtree whose draw reads, sizes, draw rects, offsets from its parent and enclosing alpha, transform and clip did not change. A subtree that moved as a whole is copied translated where that copy is bit-identical to a fresh paint, and drawn afresh where it would not be; one that draws an offscreen layer or escapes its clip is never retained. `verifySkippedCompositions` compares a retained frame with a fresh paint, and `retainedDraws` counts the replays. With all three switches on, a frame of 200 moving nameplates allocates 138,402 B, down from 190,906 B (-27.5%), and a still one 426 B; the gate's new ceilings are 142,500 B and 1,000 B. Text that is still settling after a scale or a size change now keeps painting and measuring until it rests, which also fixes text staying on the distance field after a size change when `skipUnchangedMeasure` is on. Off by default: a host that leaves it off draws every node every frame as before.

### Fixed

- On the web, a moving camera no longer creates GPU buffers every frame. Each re-recorded render bundle cell created a fresh indirect-arguments buffer, and every buffer is a new wgpu4k `Buffer`, whose web wrapper builds a logger by capturing and parsing a JavaScript stack trace: thousands a second, at kilobytes of garbage each, on a moving camera over a large scene. Released cells' argument buffers are now pooled by size and reused, so a warm moving camera creates none: 1,884 buffers over 200 frames before, 0 now, at 3,000 shadowed draws (#1555).
- On WebGPU, a prepared draw's packet is built once with its depth-pass fields instead of built and then copied, so a moving camera allocates a third less per draw (328 → 224 B at 1,000 shadowed draws, measured as Kotlin/Wasm runs) (#1555).
- On WebGPU, each view keeps its own shadow cascades' render bundles. Every view's cascades draw into the one shadow map, and kept by its layer alone, a second view in the frame (a canvas view's portrait beside the main view) replaced the first's cells, so every cascade cell was encoded again every frame in a still world: 150 bundles over 10 still frames with two views, 0 now (#1621).
- On WebGPU, a textured draw keeps its uniform slot while it leaves and re-enters the view, or while a second scene (a canvas view's) is drawn in the same frame, instead of taking whichever slot was free; each slot change made its material build a bind group for a buffer it had never had. A camera sweep over 34 textured props with a second scene now builds 34 groups, once, instead of 344 and still counting; a slot given back closes the groups built for it (#1621).
- **An attached content feature's pixels no longer stay on the heap after they are uploaded.** The Vulkan and WebGPU backends kept each uploaded `ContentFeature` alive through the upload's per-frame step, and with it every `TextureAsset` the feature was built from. For a paged terrain that is a zero-filled array for each page image at the terrain's full capacity, about 25 MB in a streamed world, which only shapes the texture when it is created. The upload now keeps the feature's texture updates and nothing else of it (#1619).
- **A content fetch through Ktor no longer holds its body twice.** `KtorContentTransport` read each response with `client.get` and `bodyAsBytes`, so Ktor saved the whole body and the transport copied it out again: two copies of a content bundle on the heap for every fetch in flight. It now reads the body from the connection into the one array it returns, sized by `Content-Length` when the server sends it (#1619).
- **A glTF model's images no longer stay decoded on the heap after they are uploaded.** `GltfAssetResolver` kept every model image as decoded pixels, four bytes a pixel, for as long as it kept the model, so a streamed world's textures filled an Android heap. Outside a browser it now keeps the image file's bytes: the decoded pixels go once the first material is made, and a material made again for the same name decodes its images again on the calling thread. `asReleasingGpuImageSource` is the image source that does it, and `decodeImageBlocking` with `canDecodeImageBlocking` the decode it uses. A browser keeps its `ImageBitmap` as before, and an image a custom `setImageDecoder` supplies is untouched (#1619).
- **A UI font's atlas pixels no longer stay on the heap after the atlas is uploaded.** `UiFonts.weightedSans()` kept its combined atlas and the seven face atlases it is stacked from, about 31 MB, for as long as the font lived, beside the texture a renderer had made from them. `UiFont.releaseAtlasPixels()` lets a font that can build its pixels again drop them, and the Vulkan and WebGPU renderers and `WorldTextBatch` call it once the atlas is in a texture. The packed, weighted, numeric and fallback fonts release theirs and build the same pixels again on the next read of `atlasPixelsRgba`; a font whose pixels are its only copy keeps them (#1619).

## [0.50.0] - 2026-11-15

### Added

- **UI mesh uploads show in the frame stats.** `SceneFrameStats.uiUploads` carries the renderer's `frameUiUploads` (bytes, runs and triangles written into UI meshes, null when headless or uncounted), `FrameBreakdownSample.uiUploads` and the `uiUploadBytes`, `uiUploadRuns` and `uiUploadTriangles` keys of `FrameBreakdown` summarize it per frame, and the engine showcase's stats card shows it, so a UI that re-uploads while standing still is visible in a profile (#1545).

### Changed

- **Remaining scene shaders and clipmap terrain read the shared frame uniform block.** Skinned meshes, unshadowed lit and instanced meshes, sprites, world text, trails, particles, and clipmap terrain now read camera, lighting, shadow cascades, fog, exposure, and debug views from binding 16 instead of carrying `viewProjection` inside their own uniform blocks, so a moving camera re-uploads only the frame block while static draws and in-cell terrain rings keep their GPU buffers untouched (#1452).
- **Compose: move a node without composing or measuring it** (#1512). `Modifier.offset { }` reads its offset while placing, and `ComposeHost.skipUnchangedMeasure` (opt-in, with `skipUnchangedComposition`) skips measuring a frame whose composition was skipped and in which nothing the last measure read changed, so a node moved by an offset lambda, a `graphicsLayer { }` transform or a world anchor is placed again and nothing else runs for it. A world anchor measures again only on the frame its child hides or shows; the shadcn drawer and the gestures sample's draggable card move through `offset { }`. With both switches on, a frame of 200 moving nameplates allocates 190,906 B, down from 221,483 B (-14%), and the gate's new ceiling is 196,000 B. Off by default: a host that leaves it off composes and measures every frame as before.
- **WebGPU render bundles are held across camera moves, with a test that counts it.** A moving camera over a static scene encodes no bundle after the first frame, and a moved draw only rewrites its own uniform block. A draw whose mesh changed re-encodes only its own cell in the scene pass and in each cascade it casts into. `WebGpuRenderBundleReuseTest` checks these exact counts against `RetainedBundleStore.counts`, and compares every frame's pixels with direct recording (#1555).

### Fixed

- Pooled `Caster` wrappers, per-pipeline sort buckets, opaque and transparent draw lists, and per-cascade `seenBy` lists in `ScenePassScratch` so compiling a moving-camera frame allocates no per-draw or per-cascade collections (#1555).

## [0.49.0] - 2026-11-15

### Added

- Vulkan `Renderer.renderScale` parity with WebGPU, a device-shared `VkPipelineCache` across all 3D, depth, line, UI and post-pass pipelines, and batched `SlotBlock` uniform uploads with per-slot bit-exact deduplication (#1181).
- Vulkan `Renderer.redrawsStillFrames`, off by default: when on, a still scene's last prepared frame is drawn again without folding, preparing or sorting anything, as on WebGPU since #1581. A reused frame still reads the frame slot it was prepared in, so the first batch prepared after one waits for every frame in flight before it writes. Opt-in until a run on a real GPU with the Vulkan validation layers on reports nothing; with it off, every frame is planned as before (#1555).
- WebGPU keeps the scene pass's opaque draws and each shadow cascade's casters as render bundles. Each pass replays its bundles with one `executeBundles`. A 3,000-renderer static scene goes from 4,038 encoder calls a frame (each a crossing into JS on the web) to 41. Draws read their counts from indirect arguments, so a frame whose culling changes only instance counts rewrites those (one `writeBuffer` per changed cell) and records nothing. A draw entering or leaving re-records only the cell it is in. `CommandRecorder` gains `beginRetained`/`endRetained`, defaulting to no-ops, so other backends record as before (#1555). `Renderer.keepsRenderBundles` (on by default) turns this off and records every draw directly, as before. It draws the same pixels either way, so if a frame draws differently on some browser or GPU, turn it off first and report the difference.

### Changed

- On WebGPU, opaque instanced shadow and depth casters that animate their vertices alike share one depth bind group, so a depth pass binds about one group rather than one per mesh: three instanced meshes went from three groups to one in every cascade, with the same pixels. Masked and non-instanced casters keep a group each, and Vulkan is unchanged (#1555).
- Folded instance groups keep their place in the scene's draw list from frame to frame. Before, a group followed its first copy this frame, so culling that copy moved the group and every draw after it, and a backend that keys per-draw buffers by position re-uploaded them all. Groups are now ordered by a batch key kept across frames (mesh, material, per-instance tinting, cull mode, alpha mode). A group that disappears frees its place, and a returning or new one comes after the rest Folded groups now come before the draws that never fold (skinned characters, blended draws), so culling one of those moves no group either (#1555).
- On Vulkan, as on WebGPU since #1591, opaque instanced shadow and depth casters that animate their vertices alike share one depth descriptor set, and a depth pass no longer binds a set it already has bound: three instanced meshes went from three sets to one in every cascade, with the same pixels (#1555).
- Vulkan gives each draw its material uniform slot and instance buffers by what the draw is (its mesh and material, partitioned by single, instanced, and wireframe-edge draws) instead of by its position in the frame's draw list, and `InstanceBuffer` skips rewriting a frame slot's buffer when its resident model matrices match. Culling or reordering a draw earlier in the list no longer makes every later draw rewrite its uniform slot or re-upload its instances (#1555).
- WebGPU gives each draw its uniform slot and instance buffers by what the draw is (its mesh and material, and among draws sharing both, its order) instead of by its position in the frame's draw list. Culling or reordering a draw earlier in the list no longer makes every later draw re-pack its uniform block and re-upload its instances. In a 3,000-renderer scene that culls copies every frame, instance uploads fall from about 124 KB to under 1 KB a frame. A key the previous batch did not draw gives its slots back when the next begins, so slots in use never exceed two consecutive batches' draws (#1555).

### Fixed

- A frame's draws no longer allocate garbage asking their vertex format whether it is skinned, comparing or hashing it, or sorting by batch key or transparent order. `VertexFormat` keeps its hash and `isSkinned` from construction and compares attributes by index; the sorts compare primitive keys instead of boxing them. Measured with escape analysis off, as the web build runs: a 3,000-draw moving frame drops from about 5.0 MB to 3.2 MB (#1555).
- Locomotion no longer allocates for every animated mover each frame: looking for ground contact up a mover's parents boxed its entity id at every step. Measured with escape analysis off, as the web build runs: 24 B a mover a frame, 33.6 KB a frame for 1,400 movers, now none (#1555).
- The WebGPU preparer allocates less for every draw of a planned frame: one copy of the resolved draw instead of two before it is finished, the primary pipeline binding and depth keys reused rather than made per draw, no lambda per instanced caster, and no key pair per depth bind group lookup. Measured with escape analysis off, as the web build runs: 766 B to 558 B a prepared draw (#1555).
- A compiled frame's draws are no longer sorted a second time by the backend that records them: `GpuPassInput.drawsInRecordingOrder`, set by the scene compiler, lets the WebGPU and Vulkan executors record the lists as they are, a pass input built by hand still being sorted. Depth passes reuse shared keys (`DepthRenderKey.of`) instead of making one per draw per cascade, and WebGPU's stable draw slots no longer make an iterator per mesh each batch. Measured with escape analysis off, as the web build runs (#1555).
- Checking whether a draw's uniforms are unchanged, which the WebGPU preparer does for every draw of every planned frame, no longer allocates a range and its iterator for each of its three comparisons. Measured with escape analysis off, as the web build runs: a 3,000-draw moving frame's compile drops from about 4.1 MB to 3.6 MB (#1555).
- **Rounded UI borders compile on WebGPU (`UiRoundedQuadShader`, `FxaaShader`, `AslValidation`).** `UiRoundedQuadShader` now takes `fwidth(distance)` once in uniform control flow ahead of `if (strokeWidth > 0.0)`, `FxaaShader` samples its edge branch with `textureSampleLevel(..., 0.0)`, and `AslValidation` rejects `dpdx`, `dpdy`, `fwidth`, and `textureSample` inside any branch or loop at shader-definition time so WebGPU's uniformity check cannot be broken silently (#1559).
- On WebGPU, an untextured material on a `PositionNormalColorUv` mesh now fails with a message naming the material and the mesh, and saying how to fix it (give the material a texture, or use a mesh format without UVs). This applies whether it is drawn once or folded with its copies into the textured instanced pipeline. Before, it crashed in the command recorder with a `ClassCastException` (#1555).

## [0.48.0] - 2026-11-14

### Added

- A Compose host that skips unchanged composition (`ComposeHost.skipUnchangedComposition`, still off by default) can now show state the snapshot system does not observe, such as fields an ECS system writes. `invalidate()` makes the next frame compose. `externalChanges` is asked once a frame whether that state changed, and asking costs an idle frame no allocation. `verifySkippedCompositions` composes the frames that would be skipped anyway and reports through `onStaleSkip` and `staleSkips` any whose output would have differed, with the first differing primitive, so a consumer can find the reads it must invalidate for (#1544).
- **A draw distance per mesh renderer.** `mesh_renderer.maxDrawDistance` (and `MeshRenderer.maxDrawDistance`) stops drawing a mesh, and its shadow, past that distance from the camera; `0`, the default, draws it at any distance. Small clutter and large landmarks streamed in one cell can now end at different distances (#1555).
- **Tinted and fading copies of a textured mesh draw as one instanced draw.** Copies that differ only in their `PbrMaterial` base colour or `DitherFade` opacity fold on the new `PipelineVariant.InstancedTinted`, each carrying its tint and fade in one `vec4` after its model matrix, and draw exactly as they do one by one; a played project's textured instanced pipeline uses it. Seven tints over 190 meshes drew 1,330 scene-pass draws and now draw 190. A custom instanced shader built for `PipelineVariant.Instanced` is unchanged and keeps such copies apart; to fold them, build its pipeline with `PipelineVariant.InstancedTinted` and read the `vec4` at the location after the matrix (`docs/reference/scene-instancing.md`). A backend says which pipelines tint through `GpuDrawPreparer.canTintInstances` (#1555).
- **Per-pass draw counts in the frame stats.** `Renderer.framePassStats` splits `frameStats` into the scene's opaque and transparent draws, each shadow pass, the UI and everything else, with draws, instances and triangles for each, on Vulkan and WebGPU. A frame of 1,500 draws now tells its main pass from its shadow cascades (#1555).
- **Tinted and fading copies of a mesh cast as one shadow draw.** The shadow passes fold the scene's opaque casters again by what a depth pass reads (mesh, material, cull mode, vertex animation), so copies the scene pass keeps apart for their tint or dither fade cast as one instanced draw. Under a shadowing sun, 3,000 renderers on 190 meshes with seven tints drew 1,330 draws into every cascade and now draw 190. `docs/reference/scene-instancing.md` says what folds, the caps per backend and how to see why a draw did not fold (#1555).
- **A still 3D scene is planned once on WebGPU.** When the camera, light and environment held and nothing a frame's draws read changed (meshes, materials, placement, the clocks their shaders read), the scene compiler hands back the last frame's pass input without folding, preparing or sorting anything; the second still frame after the camera stops is the first handed back. A backend opts in with `GpuDrawPreparer.redrawsPreparedFrames`; WebGPU does. Vulkan, whose prepared frames bind per-frame-in-flight storage, keeps planning every frame, and `RenderSystem3D`'s non-realtime path no longer redraws its last plan there, which let a later frame's preparation rewrite storage a reused frame still in flight was reading. The planner now also forwards `clampsShadowDepth`, so a device that clamps shadow depth keeps its cascades' fitted near planes rather than pulling them back to tall casters: finer shadow depth on those frames, nothing else visible (#1555, #1452).
- Launch options, declared once: a `LaunchOptions` schema in `awake:core:config` names each option a game reads at launch, with its type, default, range or choices, description, aliases, and whether it is for development builds only or secret. It reads the parameters any host already parsed (`LaunchParameters.toMap()`). Names match ignoring case and `-`/`_`. Unknown names, refused values, development options in a release build and `--name value` written with a space are returned as `problems` and never thrown. Reads allocate nothing, `describe()` writes the help text, and a feature reads the values through `FeatureHost` (#1556).
- Player settings, declared once: `awake:core:settings` adds a `SettingsSchema` of typed keys, each with a default, a range or choices, a label and the launch option that overrides it. `Settings` resolves each key as default, then saved, then launch option, and reads allocate nothing. Each key is observable as a `StateFlow` for `collectAsState()`. A change is written after a short delay and never on the frame, and only values that differ from their default are saved. Renamed keys (`formerly`) keep the player's value, and unreadable saved text is kept aside. Values are stored through a three-method `SettingsStorage`, by default a file in `awake:core:io` (IndexedDB on the web) (#1556).
- **glTF `material.doubleSided` drives back-face culling.** `GltfMaterial`, `GltfMesh`, and `LoadedPrimitive` now parse glTF `material.doubleSided` (default `false` per the glTF 2.0 spec). `SceneMeshRenderer.CullMode` adds `FromMaterial` alongside a `SceneAssetResolver.defaultCullMode` hook implemented by `GltfAssetResolver`, so `FromMaterial` renders one-sided glTF primitives back-face culled (`CullMode.Back`) and two-sided ones unculled (`CullMode.None`) — including untextured and `alphaMode: MASK` materials — while omitted or explicit scene `cullMode` values keep their previous behaviour (#1587).
- **Crash recording for web apps, and a seam for sending reports.** On wasmJs, `LocalStorageCrashStorage` keeps a `CrashRecorder` session in the page's `localStorage` (guarded, so blocked or full storage never stops the app), and `installPageCrashHooks(recorder, sampler)` ends the session on `pagehide`, records a breadcrumb when the tab is hidden, and records `error` and `unhandledrejection` events. In common code, `CrashReportSender` is the interface an app implements over its own client (Core adds no HTTP dependency), `CrashRecorder.sendPending(sender)` sends the pending crash and marks it sent only once the send succeeds, and `ErrorSampler` rate-limits and deduplicates errors by key.
- **Content stages, a content load state and a loading view model.** `ContentStages` stages named groups of files ahead of play, declared as data (`ContentStage`: path-list files, missing paths skipped, an optional fallback list), through any `PrefetchableAssetSource`, with no display, so a server stages the same content as a client. Its `ContentLoad` state (idle, loading with bytes done and total, waiting for content, ready, too new, failed) is separate from `SceneSwitchState`, and `ContentLoad.loadingView()` gives a loading screen its phase, fraction, error and whether to offer a retry. `isTooNew(Throwable)` in `awake:core:io` tells content newer than this build from other failures: `SceneSchemaVersionException` and the new `ContentFormatTooNewException`, thrown for a newer content index, content bundle or project manifest format, implement `ContentTooNew`. `ReadActivitySource` counts reads in flight, and its `awaitQuiet` tells a scene that streams after its first frame when its reads have gone quiet.
- **`SortedLongSet` in `awake:core:pool`.** A sorted set of 64-bit ids refilled every tick without allocating: fill it in any order with `addUnsorted`, `sort()` it once (dropping duplicates), search it with `contains`, and compare two ticks' sets with `SortedLongSet.diff(previous, current, onEnter, onLeave)`, which walks both once and allocates nothing. It is built on `androidx.collection`'s `MutableLongList`. For maps keyed by `Long` without boxing, the pool's README points to `androidx.collection`'s `MutableLongObjectMap`, which Core already uses, rather than a map of Awake's own.
- **A project can start with its entry scene gated.** `loadProject(files, EntryGate(placeholderScene))` loads a placeholder scene, or an empty one when `placeholderScene` is null, when the files gate the entry scene (a `LayeredAssetSource` with no protected source attached yet, say), and `runProject` asks for the entry scene as it starts: the switch reports `SceneSwitchState.WaitingForContent` and plays the entry scene once the app attaches the protected source after sign-in. An app no longer needs its own placeholder scene, switch and source wrapper for a world that only loads after sign-in. A host without `runProject` reads `LoadedProject.pendingEntryScene` and switches to it itself. When the entry scene is not gated, it loads as usual.
- **A headless snapshot helper.** `VulkanEngine.snapshotPng(file, width, height, frames)` plays an app with no window, as `playHeadless` does, and writes the last frame as a PNG, for CI screenshots and pictures in the docs; a project is snapshotted by composing it as usual, `app { scene(...) { runProject(project) } }` with `VulkanEngine(game, ProjectRenderPlan)`. `TextureAsset.writePng(file)` is now public for a frame `playHeadless` returned. It needs a Vulkan driver, or Mesa's lavapipe without a GPU.
- **A default loading bar.** `ShadcnLoadingBar(label, fraction, error, retryLabel, onRetry)` in `awake:ui:shadcn` draws a loading screen's label over `ShadcnProgress`, a spinner beside the label while the progress can't be measured (`fraction = null`, as while waiting for sign-in), and on failure the error in the destructive colour with an optional retry button. It takes plain values, so an app maps `awake:project`'s `LoadingView` onto it and supplies every text in its own language.
- **Deterministic teardown for protected and encrypted asset sources.** `IndexedAssetSource`, `LayeredAssetSource`, `TokenAuthorizedFetch`, and `BundleKeyProvider.wrapped` now implement `AutoCloseable` so applications and runtime security services can drop cached read tokens, close held bundle key handles and ephemeral RSA-OAEP session keys, and zero uncached staged bundle plaintext without clobbering caller-owned key arrays.
- **`AdaptiveSnapshotTimeline` keeps its learned snapshot interval across a pause and can clamp bad inputs.** A pause rebase (a backgrounded tab, say) used to reset `intervalSeconds` to `initialIntervalSeconds`, so playback delay restarted from the default and had to learn the server's tick rate again; it now keeps the learned interval, and only `reset()` forgets it. `inputMode = TimelineInputMode.Clamp` makes `advance`, `observe` and `hold` absorb a negative or non-finite time or delta instead of throwing, counting each in `clampedInputs`; the default, `TimelineInputMode.Reject`, still throws. Existing signatures are unchanged.

### Changed

- `Modifier.border` on a uniformly rounded shape draws one analytic `RoundedQuad` with a new `strokeWidth`: two triangles where the tessellated ring was about a thousand. Its coverage is a pixel-wide box filter of each edge, solid on a pixel-aligned 1 px edge. Against 8 x 8 supersampled coverage it is closer than the ring, from 0.53 to 0.12 mean channel steps for a 1 px border at radius 8. A vector HUD fixture's first frame drops from 109,136 to 12,108 triangles and from 7.95 MB to 0.90 MB uploaded. Square borders keep the tessellated ring, which is exact on their corners. The rounded-quad vertex format gains a stroke width, at 17 floats, and `DrawScope.drawRoundedRectBorder` draws such a border directly. Rounded-border pixels in the CPU baselines moved by up to a few channel steps at their corners (#1545).
- **`PipelineVariant` has a new preset, `InstancedTinted`.** It is a sealed interface, so Kotlin code outside the engine that matches every `PipelineVariant` in an exhaustive `when` without an `else` no longer compiles until it handles the new preset; compiled code still links (the binary-compatibility check reports nothing removed) and fails only if the new preset reaches such a `when`. Depth passes now tell a particle caster by its per-instance frame buffer rather than its colour buffer, since a tinted instanced prop carries colours too (#1555).
- A skinned model whose pose is held is neither sampled nor has its joint palette rebuilt: playback speed 0, a finished one-shot clip resting on its last frame, nothing crossfading. `AnimationPlayer.updateIfChanged` returns the new pose, or null when it would equal the last one, and `AnimationSystem` keeps the palette it already has. A model whose clip is playing, an idle loop included, is posed every frame as before.
- **Behaviour change:** an analytic rounded border (`Modifier.border` on a rounded shape, or `DrawScope.drawRoundedRectBorder`) now snaps a band of 1 device pixel or more to the nearest whole pixel, half up: 1.157 draws 1, 1.5 draws 2, 2.4 draws 2. Layout already snaps the box, so a 1 dp border under a fractional canvas scale stays one solid pixel. Before, it tinted the row inside it along the whole edge, by about 16% on a thin bar at a 1.157 scale. A band under 1 device pixel, a deliberate hairline, keeps its width and partial coverage, and the corner radius stays fractional. The node-graph canvas baseline at zoom 1.5 moves: its 1 dp borders, 1.5 px there, now draw 2 px (#1545).
- The WebGPU backend no longer sends a bind group, vertex buffer or index buffer that a render pass already has bound. A static scene of 1,500 draws with a depth pre-pass and three shadow cascades sends 12,328 encoder calls a frame where it sent 22,587, each a crossing into JS on the web. Its uniform upload check no longer allocates a range per draw (#1545).

### Deprecated

- `DebugFlags.fromPage` and `DebugFlags.fromArgs` are deprecated in favour of an `ids("debug")` launch option. Both keep working as released, `--debug ids` included (#1556).

### Fixed

- **A Vulkan release whose publish failed can be recovered from the Vulkan tag workflow.** When a `vulkan-v*` tag never reached Maven Central, the release's commit kept carrying it and the tag scripts stopped at "already carries", so the next version had to be tagged by hand. The workflow's new `replace_unpublished` input pushes the next version on the same commit; the scripts refuse when the carried tag is on Central or Central cannot say.
- On WebGPU, a still UI that draws an offscreen layer every frame no longer re-uploads its UI meshes every frame. Each render target now stages its UI runs into its own meshes, freed when the target is destroyed, instead of sharing the overlay's, where each pass overwrote the other's. In the test, a layer and an overlay went from 1,120 bytes uploaded on every frame to 0 after the first (#1545).
- On Vulkan, a still UI that draws an offscreen layer every frame no longer re-uploads its UI meshes every frame. Each render target now stages its UI runs into its own meshes. A destroyed target's meshes are freed only once the fence of every frame in flight has been waited on since. In the test, a layer and an overlay went from 1,184 bytes uploaded on every frame to 0 once both frames in flight held their meshes (#1545).
- **Planning a still 3D scene no longer makes garbage per renderer.** Instance folding keeps its groups, model lists and instanced requests from frame to frame instead of building a key, a map entry, a list and a copied request for each one, and the planner no longer copies its draw lists into temporary arrays. On the JVM a still frame of 3,000 renderers on 190 meshes went from 280 KB to 29.5 KB of garbage, the same at 1,000 renderers, and the same while the camera moves. An instanced group of fading copies also keeps its fade, which copying the request used to reset (#1555).
- **Stabilized `Particle3DAllocationTest` against JIT warm-up noise.** Increased `WARMUP_FRAMES` from 2,000 to 10,000 (matching `Particle2DAllocationTest`) and disabled escape analysis (`-XX:-DoEscapeAnalysis`) on `:awake:particles:desktopTest` while keeping the 0-byte median allocation gate (#1560).
- **The documentation site builds again.** Since 0.47.0 the scene features guide included its samples from a test that was renamed when scene capabilities became `SceneFeature`, so `mkdocs build --strict` failed and the Docs workflow published nothing. The guide now includes them from the renamed test, and says "feature" where the API does.
- On Kotlin/Wasm, a reified `World.get`, `has` or family lookup no longer allocates a type key or goes through a generic hash map per call. The world keeps component type IDs in an open-addressing table keyed by the class itself and hashed by its simple name; two classes with the same simple name are told apart by comparing the classes. Code inlined from earlier releases, which passed a wrapper key, still resolves. On the JVM a reified get allocates nothing (measured 0 bytes). `ComponentType` handles remain the cheapest form for per-entity hot paths on every platform.
- A `GpuDrawRequest` built without a vertex animation no longer allocates a zero vector. Its default read `Vec3f.ZERO`, which returns a new vector on every read. Requests now share one zero vector, as `SceneDrawCollector` already did, and a request costs 96 bytes instead of 120. `Vec3f.ZERO` and its sibling constants still return fresh vectors, because `Vec3f` is mutable.

## [0.47.0] - 2026-11-13

### Added

- A feature reads the services its host owns once, when it registers: `FeatureHost` (the same type as `SceneHostServices`) gains `provide<T>(value)`, `require<T>()` and `optional<T>()`. A missing required service fails at load naming the feature, the system and the type, and a system never looks a service up in `update`. `SceneAppDsl.features` takes a `provided` hook for the same on the code-first path (#1527).
- `SceneAppDsl.features(scene, features, ...)` registers in a code-first scene app the systems the project runtime plans for the same scene and features, in the same order, with the same names, phases and roles. `CoreFeatures` has Core's by typed handle (`CoreFeatures.all` is what a project runs with). Systems the app registers itself run in call order relative to them (#1527).
- A system has a role, `SceneSystemRole.Simulation` (the default, run by every host) or `Presentation` (local input, drawing, effects, sound), and a host has a `SceneHostRole`, `Full` or `SimulationOnly`. A `SimulationOnly` host, a dedicated server or a headless simulation, plans none of the presentation systems without the game listing them: Core marks player input, the canvas actions and occlusion, terrain drawing, texture and sprite clips, particle sprites and 3D particles, the day cycle, shader effects and audio. `plan.frame(name, role)`, the scene app's `system(name, phase, role)` and `hostRole(...)`, `runProject(project, hostRole)` and `SceneHostServices.withHostRole` set them; a host is `Full` unless set, a `headless` one too, so nothing changes until a server opts in. The camera and keyframe systems stay a simulation system, because movement reads the basis it places (#1527).
- `awake:scene:scene3d`, `awake:asset:shader-pack`: a cubemap sky follows the `day_cycle`. A stop sets `skyTint` and `skyExposure`, and `skybox.panoramas` lists more strips by time of day that the cycle blends between; the cubemap shader blends two cubemaps and tints them. With none set the sky is pixel-identical to before (#1537).
- `awake:scene:scene3d`, `awake:engine:render`, `awake:asset:shader-pack`: a directional light's shadows fade out over the last share of `shadowDistance` (`light.shadowFade`, default `0.2`) instead of ending on a hard line. **This changes pixels at the far edge of every shadowed scene by design**; set `shadowFade` to `0` to keep the hard end. The fade rides in the fractional part of the cascade count in `cameraForward.w`, so no uniform layout changes (#1537).
- `awake:scene:scene3d`, `awake:asset:shader-pack`, `awake:engine:render`: the sun and moon draw over any sky. `skybox.sunAndMoon`, `sunTexture`, `moonTexture` and `moonPhase` draw them through a new celestial pass (`celestialContentFeature`, `SkyboxCelestialSystem`, `PipelineVariant.BackgroundBlended`) over cubemap and flat-colour skies; a procedural sky with none of them keeps its own discs, unchanged. With a `day_cycle` the bodies follow its sun path (`DayCycle.sunDirection`), not the light's direction, so a rotated light node can hold the ground light still; a stop's `sunVisibility` and `moonVisibility` give each body its hours, and `additiveBodies` adds them to the sky. Content features read the pass's sun direction with `RenderFrameContext.writeSunDirection`, since `RenderFrameContext.light` is only a default on both backends (#1537).
- `Renderer.frameUiUploads` reports what the last frame wrote into UI meshes, as `UiUploadStats`: bytes uploaded, draw runs re-uploaded and the triangles in them, counted by the Vulkan and WebGPU backends. A still UI reads zero, so a non-zero figure on a frame where nothing moved shows what is dirty (#1545).

### Deprecated

- `SceneCapability` is now `SceneFeature`, `BlueprintCapability` is `BlueprintFeature`, `loadCapabilityContent` is `loadFeatureContent`, and the `verifyCapabilityLayering` Gradle task is `verifyFeatureLayering`, to match `GameFeature` and `ClientNetFeature`. The old names stay for one release as deprecated aliases with a replacement, so a game built against an earlier release still links and recompiling offers the new name. Parameter names such as `capabilities`, and the `capabilityClass` key of a manifest's `plugins` entry, are unchanged (#1527).

### Fixed

- A still UI with more than 256 draw spans, such as a vector-drawn HUD, no longer re-stages and re-uploads the spans past 256 on every frame. The retained UI run cache keeps every span the frame being drawn uses and drops unused spans, down to its capacity, once per frame. Past its hard bound it keeps the spans it holds and does not store the excess, so only the excess re-stages. Spans are found by hash, collisions included, and a lookup allocates nothing. In a vector HUD fixture of 632 spans, each still frame went from 374 runs, 54,340 triangles and 4,031,624 bytes re-uploaded to none (#1545).
- On WebGPU, a UI run that changed now writes only the span that differs from what its buffer already holds, with one copy and one `writeBuffer` per buffer, rather than the whole run. A pooled run whose contents did not change writes nothing, and `Renderer.frameUiUploads` counts the bytes actually written (#1545).
- The frame's GPU time on the web reads the measured time rather than 0.0. The browser binding's pass-descriptor mapping dropped `timestampWrites`, so no pass wrote a timestamp and every query resolved to 0. The writes are now added back to the render and compute passes the frame timer opens. A readback in which no pass wrote a timestamp now reads as unmeasured (null), never 0 ms (#1545).
- **The Linux shader compiler loads on current LTS distributions again.** Since 0.45.0, `libawake_naga.so` was built on `ubuntu-latest`, whose glibc 2.43 it then required (`acosf`, `asinf`, `acoshf`, `sinhf`, `coshf`), so on Ubuntu 24.04 (glibc 2.39), Debian 12 and the like `NagaShaderCompiler` failed to load and nothing drew. The Linux native libraries (naga, Vulkan bindings, window) are now built on `ubuntu-22.04`, and `tools/check_linux_glibc.sh` fails the release when one needs a glibc newer than 2.35.

## [0.46.0] - 2026-11-13

### Added

- `awake:net`: `BatchedSession` collects a client's messages for one tick and writes them as one frame (`BatchFrame`), with a latest-only lane that drops a stale snapshot, a per-batch size cap, `GameTransportConfig.batching` and a `?awake-batch=1` opt-in so older clients keep unbatched frames, and `UnbatchingTransport` to read batches back as the same packet stream (#1469).
- A Compose `TouchStick` and `TouchAim` now drive the same input actions the canvas joystick and aim button do: attach `TouchStickInput(state)` / `TouchAimInput(state, aimAction, fireAction)` (`:awake:project:runtime`) to an entity with the state the composable draws, and the game's movement and action code needs no change. The canvas controls are unchanged; where both are deflected the Compose stick wins. `TouchAimState.consumeRelease()` reports a release between two frames. `steerPlayers` no longer allocates a class reference each frame.
- `ShadcnButton`, `ShadcnCard` and `ShadcnProgressBar` draw from `LocalSkin` when it declares the parts named in `ShadcnSkinKeys` (`ButtonFace`, `CardFrame`, `ProgressTrack`, `ProgressFill`), and look exactly as before without a skin or a part. Check a skin with `skin.requireParts(ShadcnSkinKeys.All)`. `Skin.sliceInsets` and `Skin.pixelsPerDp` let a layout pad by the art. (#1501)
- Every system a scene plans has a stable name: `CoreSystems` lists Core's, and `SceneCapability.systemNames` lists a game's. A host or consumer leaves systems out by name with `sceneSystemsFor(..., disabled)`, `LoadedProject.sceneSystems(..., disabled)`, `runProject(project, disabledSystems)` or the scene app's `disableSystems(...)`; an unknown name is refused at start with the names that exist. `SceneSystemSet.planned`, `ProjectSystemPlan` and `SceneAppLifecycleRuntime.plannedSystems` list a run's systems in order (#1527).
- `ComposeHost.skipUnchangedComposition` (off by default) skips a frame's composition pass when no state it read changed, and the density, viewport, insets, pointer modifiers and layout direction are the same. Reading `FrameClock` and the `InteractionSource` hover, press and focus counts is now tracked, so a pass that read them is invalidated when they change. A frame of 200 world-anchored nameplates drops from 423,578 B to 221,482 B with it on.

### Fixed

- **Compose UI hosted by the scene runtime now reads the window's insets.** `SceneAppLifecycleRuntime` handed its UI host no `AppFrame.safeArea` or `AppFrame.ime`, so `Modifier.imePadding()` and `safeDrawingPadding()` did nothing there and a keyboard could cover a focused text field. Both hosts now take them from one shared `ComposeHost.applyInsets(frame)` (#1495).
- **Interpolating physics bodies no longer allocates, and three flaky tests are deterministic.** `Quat.nlerp(a, b, t, target)` blends into a quaternion you own, and `PhysicsSystem.interpolate` uses it, so a frame allocates no `Quat` per body (it was 32 bytes per body, hidden only while the JIT's escape analysis removed it). The physics and read-tracking allocation probes now run with escape analysis off and assert on the minimum of several windows, and the wasm bundle-verification benchmark reports its time and asserts only on the bytes verified (#1521).
- **A box or sphere shape with a zero, negative or non-finite size is now refused when it is built.** `BoxShape` and `SphereShape` validate their size the way `CapsuleShape` already does. Before, a zero-extent box swept through `shapeCast` reached the native backend and tripped its own assertion on the first query, which a character controller sweeping that shape would hit on its first move (#989).
- Input-driven state in the shadcn slider, range slider, dropdown menu, select, combobox and context menu (the drag and key deltas, chosen row, keyboard-highlighted row and open flag) now invalidates a composition that skips unchanged passes (`ComposeHost.skipUnchangedComposition`). With the skip forced on for the whole default, the Compose and shadcn suites pass.
- Shipped components whose drawn result depended on a plain field now report to a composition that skips unchanged passes (`ComposeHost.skipUnchangedComposition`): the tooltip finger hold, the calendar month, year and popover, the sidebar open flag and collapsible group, and the toggle and radio group click handoff. With the skip off nothing is tracked.
- The workflow that removes generated attribution lines now also covers pull request reviews and review comments, removes a bare session link, and retries a GitHub call that answers with an error page instead of failing.
- `TextFieldState` text, caret, selection and IME composition are now read-tracked, so a composition that reads them (a counter, a clear button) is repainted by typing, selection and IME input when `ComposeHost.skipUnchangedComposition` is on. A host that composes every frame allocates and records nothing for it, and a state is 8 B smaller.
- **Blurred panels that cannot see each other now share one blur chain.** A panel's own drop shadow, painted just under its glass, no longer counts as paint its own backdrop must see, and the paint a blur has to watch for is tracked as separate rectangles instead of one bounding box. At 1280×720 one `backdropEffect` panel costs 8 render passes, two panels apart 9 (were 14) and four apart 11 (were 26); a panel over another blurred panel still blurs its own copy of what it sees (#1512).

## [0.45.0] - 2026-11-13

### Added

- Trails can write depth while blending and cull back faces on Vulkan and WebGPU. Scene documents can name a texture for a trail.
- Compose: `WorldAnchorLayout` and `Modifier.worldAnchor` (new `:awake:compose:game` types) place each child at a screen point read from an `AnchorProvider` as the frame is laid out, for nameplates, bars over entities and damage text, and hide a child while its provider says it is not visible. `World.entityAnchor` in `awake:scene:canvas` projects an entity through the same `CanvasProjector` canvas followers use, hiding it behind the camera and off the surface. It is not allocation-free: the engine recomposes every node each frame. The canvas follow path is unchanged. (#1499)
- Scene nodes can keep a world-space rotation while following their parent. 3D particle sprites can shrink through zero and grow mirrored using a negative end scale.
- **Particles can stand upright in their emitter's own frame.** `ParticleFacing.Upright` (`facing: "Upright"` on `particle_emitter`) stands each quad in the plane of the emitter entity's X and Y axes, its texture's top toward the entity's +Y, so its sprites stand perpendicular to a spawn ring in the entity's XZ plane and tilt with the ring, and the motion, when the entity is pitched or rolled. Velocity stretch and spin stay in that plane.
- `Renderer.frameRenderPasses` counts the render passes a frame began (Vulkan), offscreen blur and layer passes included, and a headless test measures draws and passes for a skinned, plain, styled and blurred UI panel.

### Fixed

- **Walking the Compose tree no longer allocates for every node.** Painting, position resolution, focus revalidation, semantics and overlay layout read `NodeChildren.indices`, which built a new `IntRange` on each read: about 190 B per node per frame in paint alone, with or without an overlay. They now loop over `0 until size`. A frame of 200 nameplates allocates about 150 KB less on a runtime without escape analysis (#1512).

## [0.44.0] - 2026-11-12

### Added

- Scene systems can prewarm a node or a batch of prefab assets through `SceneHostServices` before spawning.
- The browser host reports the on-screen keyboard's inset from `visualViewport` and the iOS host from its keyboard frame notifications, so `imePadding()` and `safeDrawingPadding()` follow the keyboard there too. (#1495)
- Compose: `Skin` supplies named image parts from one sheet, declared in Kotlin with typed `FrameKey`, `StatesKey` and `BarKey` keys and provided through `LocalSkin`. `Modifier.skinPart` draws a frame or the state frame for the current interaction, `Modifier.skinBar` draws a gauge fill, and `Skin.requireParts` names any missing part. Nothing draws until the sheet has decoded. (#1501)
- Compose: `TouchStick` (fixed, floating and dynamic pad) and `TouchAim` (drag to aim) are on-screen thumb controls with the same outputs as the canvas Joystick and Aim, skinnable with `TouchLook` and `ImageFill`; `TouchStickState` and `TouchAimState` hold the live values. The dead zone, response, direction snap and aim maths is now shared in `TouchStickMath` (`awake:core:input`), which the canvas controls call too. (#1499)
- Compose: `Modifier.imePadding()`, `safeDrawingPadding()` and `systemBarsPadding()` keep content clear of the on-screen keyboard and the system bars. `AppFrame.ime` carries the keyboard's inset, and the Android host reports it. (#1495)
- **Net features gain the hooks a game otherwise writes for itself.** On the server, `GameFeature.beforeSnapshot()` runs each tick after every feature's `onTick` and before snapshots are built (`ServerHost` dispatches it through `Features.beforeSnapshot()`), `Features.featureOf(type)` returns an installed feature by its class, and the `gameFeature` builder now keeps every `onJoin` and `onLeave` handler, run in registration order, where a second call used to replace the first. On the client, `ClientNetFeature` adds `onEntityDisappear(context, entity)` and `onReset(context)`, with matching `clientNetFeature` builder hooks and `ClientNetFeatures` dispatch. Every new hook defaults to a no-op.
- **A sprite sheet skins a widget in a few calls.** `gridCellFill`, `SpriteSheet.cellFill` and `SpriteSheet.clipFill` (`awake:compose:foundation`) turn a grid cell, or a named clip's frame, into an `ImageFill`, with `SliceInsets` for a nine-slice and `tiled` for repeating edges. `StateSheet` holds one frame per `SheetState` (Normal, Hovered, Pressed, Disabled, Selected, Focused) read from equal cells in a row or column with `StateSheet.fromGrid`, falling back to the nearest frame it has, and `buttonState(source, enabled, selected)` turns an `InteractionSource` into that state.

### Changed

- **Vulkan reads the frame block beside each draw's own (#1452).** A frame in flight has its own frame block, which a batch writes once; every material descriptor set binds it at `FRAME_UNIFORM_BINDING`, and a lit-shadow or textured PBR draw writes only its own small block (model, vertex animation, material, fade) where it wrote 180 or 196 floats. A batch's wireframe-overlay edges read a frame block of their own, and a draw whose single block starts with its MVP binds an identity one, so the shared camera-depth shader draws it as before.
- **A moving camera re-uploads one uniform block, not one per static draw (#1452).** The lit-shadow and textured PBR shaders, with their instanced and skinned-instanced variants, read what the camera, the light and the shadow cascades decide from a frame block (`MaterialUniformLayouts.Frame`, at `FRAME_UNIFORM_BINDING` of the material group) that a pass writes once, and keep a small block of their own (`LitShadowDraw`, `PbrTexturedDraw`: model, vertex animation, material, fade). Clip position is `viewProjection * model * position` in the shader. On WebGPU a moving camera over 1,300 static draws no longer packs or uploads any draw's block. `MaterialUniformLayouts.LitShadow` and `PbrTextured` still size a material and name its draw plan. **Shader ABI:** a shader that replaces the engine's lit-shadow or textured shader, or casts through the shared depth shaders, declares the two blocks (`shadowUniforms()` does); see "Uniform blocks: the frame's and the draw's" in `docs/reference/render-hardware-interface.md`.
- **Vulkan writes a static draw's uniform block once, not every frame (#1452).** A lit-shadow or textured PBR draw whose own block (model, vertex animation, material, fade) is packed from the same inputs as the last time its slot was written is neither packed nor copied again, per frame in flight, whatever the camera, the light and the cascades do. On lavapipe this cut planning 1,300 static draws from about 1.2 ms to about 0.75 ms a frame.

### Fixed

- Route Android hardware keyboard text to the focused field and show on-screen keyboard composition while typing.
- **Release cuts never step back to an older pre-release channel.** `releaseCut` now ignores pre-release tags from older base versions (such as `v0.1.0-dev.12` or `v0.38.0-rc.4` once `v0.42.0` exists), orders a stable `vX.Y.Z` tag ahead of its own `-rc` tags, refuses a cut without `-Prelease.bump` when the resulting version would not advance past the newest release, and defaults Core's manual `Release` workflow channel to `stable`.

## [0.43.0] - 2026-11-09

### Added

- **Trails: a strip of point pairs whose vertices and colours change every frame (#1465).** New `awake:trail` capability, with no scene dependency: `TrailRenderer` holds a `TrailStrip` of up to `capacity` pairs, each two points with their own straight-alpha colours, a visible count, `TrailBlend.Additive` or `Alpha`, a tint and an optional texture (`u` along, `v` across). `TrailBatch` draws each trail unlit in the transparent pass through its world matrix, culled by the box around its visible pairs, from one GPU buffer sized once at `capacity`: a frame uploads only the pairs that changed, changing `visible` alone uploads nothing, and once warm nothing is allocated per frame, with 64 trails of 300 pairs. `setSmoothed` and `catmullRom` turn key pairs into a smooth ribbon. The render contract gains `DynamicMesh` and the optional `GpuDynamicMeshes` capability, implemented on Vulkan with one host-visible vertex buffer per frame in flight; `VertexFormat.PositionRgbaUv`, `trailScenePipeline()` (in `ProjectRenderPlan`) and `DrawUniformPlan.Trail` draw it.
- **A scene's `trail_renderer` draws a trail at its node (#1465).** New `awake:scene:trail`: the `trail_renderer` component (`capacity`, `blend`, `tint`) attaches a `TrailRenderer`, and `TrailRenderFeature` draws every entity's trail through its transform, which a played scene runs with nothing wired by the host. A game's systems write its pairs, visible count and colours every frame. A host with no renderer builds no trail buffers.
- **Trails draw on WebGPU (#1465).** `GpuDynamicMeshes` on WebGPU writes a trail's changed range on the queue, through kept host memory, so a trail draws alike on Vulkan and WebGPU; a cross-backend pixel test checks additive and alpha blending, the visible count growing and colours fading.
- Add `AdaptiveSnapshotTimeline` to `:awake:net:prediction` for zero-allocation rolling-minimum clock-skew tracking, median snapshot interval learning, 95th-percentile jitter measurement, adaptive interpolation delay, stall holding, and pause rebasing.
- **Two build plugins generate typed string keys and a version stamp for any project.** `com.awakekt.awake.plugin.string-keys` turns a flat or nested `en.json` into a Kotlin `object` of typed keys (`Strings.menu.start`) with KotlinPoet, failing the build on invalid, duplicate or colliding keys; `com.awakekt.awake.plugin.version-stamp` writes `VERSION` and `COMMIT` constants from a `X.Y.Z`, `-beta.N` or `-rc.N` version and the short git sha, `unknown` outside git. Both add their output to `commonMain` and need no runtime dependency on Awake.
- **A `DensityStep` canvas scale mode.** A `CanvasScaler` (and a scene's `canvas_scaler`) in `CanvasScaleMode.DensityStep` draws a unit as the largest whole number of `pixelsPerUnit`-pixel steps that still leaves the box's short side at least `referenceHeight` units, and never less than one step: 1080 pixels against `720` is one pixel per unit, 2160 three, and a phone held either way gets the same scale. A desktop HUD keeps `720`; a touch one usually sets `360`. `snap` does not apply, since the scale is already a step; `minScale`, `maxScale` and `playerScale` do.
- Add `CrashRecorder`, `CrashStorage`, `InMemoryCrashStorage`, `CrashSession`, `CrashSessionMeta`, `CrashBreadcrumb`, and `RecordedError` in `awake:core:diagnostics` for fault-tolerant black-box crash detection across abrupt client exits.
- Add `StatsSummary`, `StatsSeries`, and `FrameBreakdown` in `awake:core:diagnostics` plus `FrameBreakdown.forScene` in `awake:scene:runtime` for rolling `p50`/`p95` metric windows and per-phase frame attribution.
- **Double click in `awake:compose:foundation`: `Modifier.doubleClickable` and `DoubleClickTracker`.** `doubleClickable(onClick) { onDoubleClick() }` fires on two clicks within 0.4 s and 8 px of each other, timed on the composition's frame clock, and runs a single click at once instead of holding it back. `DoubleClickTracker` is the same rule as plain state, for a canvas, list or 3D hit test that already turns presses into clicks. Until now only `BasicTextField` knew a double click.
- Added `AbortableTransport` and `DirectOutbox` to `awake:net:api`, and added module `awake:net:client-ktor` (`connectWebSocket`, `WebSockets.Config.boundOutgoingFrames`) for bounded-outbox client WebSocket transports with close-safe pre-kick delivery.
- Added `InboundQueue`, `ReadEnd` (`ReceiveChannel.readEach` / `TransportSession.readEach`), `InputBudget`, `TickLag`, and `PingLimit` to `awake:net:api` for dual packet/byte inbound flood accounting and stall-aware server-time input and ping rate limiting.
- Added `PingStats` (thread-safe fine/coarse RTT histogram and RFC 3550 jitter estimator) and `PingMeter` (zero-allocation client ping/pong nonce ring with stall-aware latency reading) to `awake:net:api`.
- **`PointGrid2D` in `awake:core:spatial`: an allocation-free point grid for per-tick neighbourhood queries.** Rebuild it each tick with `clear()` and `add(id, x, z)`, then ask `forEachNear(x, z, radius)` or `anyNear(x, z, radius)`; cells live in an open-addressed table with Fibonacci hashing and the queries are `inline`, so a warm grid allocates nothing. `SpatialGrid` stays the index for boxes and for content kept across ticks; `PointGridBenchmarks` measures the two on the same tick.
- Add `TickSchedule`, `TickClock` (`Machine` and `ManualTickClock`), and `TickHealth` in `awake:net:server-ktor` and wire bounded catch-up scheduling and consecutive-failure health diagnostics into `ServerHost`.

### Fixed

- **Camera collision samples offset terrains at their world placement and never collapses look-at onto world up.** `SceneCameraCollisionProbes` and `TerrainClipmapSystem` read each `TerrainComponent` entity's heightmap as though it sat at the world origin even when its `Transform` placed it elsewhere in a multi-terrain scene, so hills on an adjoining terrain pulled a follow camera onto its pivot and lifted it straight above it. That made `center - eye` parallel to world up `(0, 1, 0)` and left `Lens`'s look-at matrix singular, blacking out the 3D view while piling followed canvas elements onto the screen centre. Both now offset terrain lookups by the entity's world translation (including parented prefab hierarchies before `TransformSystem` runs), `CameraCollisionSolver` keeps a minimum offset from the pivot and off the vertical axis when lifting above ground so `viewProjection` stays invertible, and `SceneCanvasProjector` returns `null` when a camera's look-at basis is degenerate.
- **A canvas window moved partly off the canvas keeps its size.** An anchored canvas element was placed by applying its offset as padding, so a movable window, one whose move handle keeps only its title bar on the canvas, was measured in the space left before the edge once dragged past it, and squashed (a 240×464 window in a private consumer pack became 170×20 in a bottom corner). `CanvasPlacement.AnchoredElement` now measures the element at its own size, aligned to its anchor, so a change of position never changes its size; the part past the edge is only clipped.
- **A reused Compose node declared without content clears its previous children, layers, and slots.** `Composer.node` only truncated stale children, layers, and `remember` slots when `content != null`, so an unkeyed childless container such as `Box(Modifier.fillMaxSize())` inserted ahead of a populated `Box { ... }` reused slot `0` and kept painting the previous frame's children at the new bounds alongside the freshly created second `Box`. Reusing a node with `content == null` now drops all children and layers and forgets its remembered slots in descendant-first order.
- **Multi-part skinned models spawned over async streams merge clips across sibling parts regardless of arrival order.** `startSkinnedAnimations` skipped any parent entity that already held a `SkinnedPose`, so when a small 1-clip accessory or 0-clip armour file finished downloading before the larger multi-clip body glTF under the same parent, the body's animation library was discarded and the character could never play locomotion or action clips. Later-resolving parts now start an `Animator` if the earlier part had no clips, or retarget and merge missing clips into the parent's `AnimationPlayer` via `addClips`.

## [0.42.0] - 2026-11-07

### Added

- **Game code can pitch a character per step: `CharacterController.steppedPitch` (#1417).** Beside `steppedYaw`, it sets `Transform.rotation.x` on the character's next fixed step, records it and blends it between frames the short way, so a flyer climbing and diving is interpolated like its turns. The controller writes no pitch until game code sets it, so walking characters keep their own. `CharacterController.freeFacesIntent` turns a `Free` character toward its intent's horizontal direction by `MovementControl.turnSpeed`, for free movers that should face where they go without game code; it is off by default.
- **WebGPU tells the host when its GPU device is lost (#1425).** The browser host watches `GPUDevice.lost` and, once, stops drawing, hands the loss to the app's `AppErrorHandler` as the new `AppErrorSource.GraphicsDevice` with a `WebGpuDeviceLostException` cause, and calls `WebGpuEngine.onDeviceLost` with the `WebGpuDeviceLost` reason and message. `GraphicsEngine.deviceLoss` and the protected `reportDeviceLost` hold the loss for every backend: a lost engine plays no frame, so nothing more is submitted. The device is not recreated; reload the page, or dispose the engine and launch a new one. A device the engine destroys on dispose is not reported. An exhaustive `when` over `AppErrorSource` needs a `GraphicsDevice` branch.
- **A scene's `navigation_agent` walks to a destination around what its `navigation` blocks (#1426).** `awake:scene:navigation` adds the `navigation_agent` component and `NavigationAgentSystem`, which `runProject` runs with nothing wired by the host. The agent re-plans when it is pushed off its route or stops making progress, walks through an `Agent` `movement_control` so a `character_controller` carries it (or by its transform without one), and allocates nothing per frame. Code sends it elsewhere with `NavigationAgent.moveTo`, for click-to-move. A scene with a `navigation_agent` and no `navigation` does not load.
- **Agents find a walkable path around buildings, props, water and steep ground on every platform (#1426).** `bakeNavSurface` in `awake:navigation` bakes where an agent can stand from terrain heights with a slope limit, static colliders tested against the agent's height and step height, water deeper than it wades, and no-walk areas, storing a clearance per sample so one bake serves agents of every radius. `NavPathQuery.findPath(from, to, agent, out)` returns smoothed waypoints in a reusable `NavPath`, or the route to the nearest reachable point when the target is walled in or past the node budget; a warm query allocates nothing, and the same query gives the same route on wasm, the JVM and Native. `NavTiledSurface` searches a large region baked tile by tile without seams, and `NavSurfaceCodec` caches a bake as bytes. `NavPathFollower` walks an agent along those routes, re-planning on an interval and when it stops making progress, without allocating per frame.
- **Independent instances of one loaded project's scene (#1435).** `LoadedProject.newSceneInstance()` makes a `SceneInstance` with its own `World` (the scene's entities already in it), its own planned systems (`instance.sceneSystems(...)`, shaped like `LoadedProject.sceneSystems`) and, when the scene has bodies or characters, its own physics world from the project's `physicsWorld` factory. It shares, read-only, what the project loaded once: the scene document, component registry, capabilities, glTF models and scene content such as collision meshes and AI definitions. A server running many short-lived copies of one map loads the project once instead of once per copy. Making an instance reads no file and is headless-safe. `close()` ends it (systems, entities, then its physics world) and leaves the project, its other instances and the shared data untouched, and an instance keeps playing across the project's `switchTo` and `close()`.
- **A canvas image can load the first time an element drawing it shows: `CanvasImage.lazy` (#1448).** `loadCanvasImages` leaves out a path every element names lazily, so an item-icon atlas or a portrait sheet only a closed window uses no longer adds to a scene's first load. A played project's runtime now gives `SceneCanvas` its image cache, so the image is read when an element using it first shows; until it has decoded, the element draws without it. `AssetImages.asMap()` gives a host that draws `SceneCanvas` itself the same map. A host with no renderer still checks every image.
- **Clips join a running animation player without a pop (#1449).** `AnimationPlayer.addClips(clips)` adds clips to a player while it plays, keeping the playhead, the crossfade in progress and the playback mode, so a clip loaded after the model started (a streamed skill clip, say) plays or fades in next from the pose on screen instead of a rebuilt player snapping for a frame. `AnimationPlayer.playback` reports whether the active clip loops or plays once, and `AnimationClip.retarget(from, to)` rebinds a clip authored on another skeleton by joint name, dropping channels whose joint the target lacks.
- **A streamed terrain's control map and lightmap page on the same cells as its heights (#1451).** `TerrainLayerPaging.page(index, control, lightmap)` in `awake:kit:terrain-layers` cuts a whole-footprint `.terrainctl` and `.terrainlight` onto the cells of a `paged_terrain` index, one file per indexed cell, plus small centre-sampled coarse maps that draw cells not yet resident, and returns the index naming them. Entering the terrain through `ScenePagedTerrain` and `PagedTerrainSystem` then reads the coarse maps plus the layer and light data of the cells in reach, not the whole maps.
- **Desktop UI follows the OS display scale (#955).** On desktop the UI density is now the window's content scale: 1.25 and 1.5 at Windows' 125% and 150%, `Xft.dpi` over 96 on X11, 2 on a Retina panel, as a browser's `devicePixelRatio` is on the web. It follows a window moving to a monitor with another scale, and text stays sharp at the fractional densities. A host that wants one framebuffer pixel per dp passes `desktopWindowOptions { displayScale = DesktopDisplayScale.Unscaled }` as `runVulkanDesktopGame`'s new `windowOptions`; `runDesktopWindow`'s options overload reports the density through its new `onDensity`.

### Changed

- **`ModularSkeletalSystem` poses nothing on a headless host and writes its palette in place (#1428).** `ModularSkeletalSystem(hasRenderer = false)` advances every visible modular character's clip, clip switch and crossfade as a host that draws does, but leaves its `SkinnedPose` joint palette as it was, as `AnimationSystem` does. A socket attachment's target, a character tagged `PosedWithoutRenderer`, and a character with no `SkinnedPose` yet are still posed. On a host that draws, a palette that fits the character's skin is now written in place instead of a new one per character per frame, so a posed crowd allocates nothing.
- **A played scene's navigation grid is baked once, as the project loads (#1435).** `loadProject` and a scene switch bake the `navigation` component's grid into the scene's content, and every `PathRequestSystem` and perception check planned from that content routes over the same immutable grid, instead of each `sceneSystems` call baking its own from the document. A host that plans a scene with `sceneSystemsFor` and no loaded content still gets a grid baked from the document, and a malformed grid still fails when the scene is planned.
- **A static draw's uniform block is packed once, not every frame (#1452).** While the camera, lights, shadow cascades and fog hold, a draw packed from the same inputs as the frame before keeps the block its uniform slot already holds, on WebGPU, instead of being packed again only to find nothing to upload. `FrameUniformInputs` and `DrawUniformInputs` in `render:passes` tell a backend when that is so. On a still static scene of 1,300 draws this cut the frame's draw preparation by about a third.
- **A static draw's uniforms are uploaded once, not every frame (#1452).** A draw nothing animates no longer carries the frame's clock in its uniform block, so its block is the same frame after frame while the camera and light hold, and on WebGPU a draw's block, and an instanced draw's copies, are only written to the GPU when they changed. On a static scene of 1,300 draws this took the per-frame uniform upload from 666 blocks (480 KB) to none.
- A headless host, such as a game server, no longer plans `RuntimeCanvasActionsSystem`: it draws no canvas and takes no touches, and walking its canvas elements every frame cost a server about 5% of its tick (#1428).
- **A component type's id is found without hashing its class (#1428).** Each component class now has a process-wide index, and each world keeps its type ids in an array at that index. On the JVM a reified `world.get<T>`, `has`, `remove` and `family` read the index from a `ClassValue` instead of hashing the class into a map, with no change to their compiled signatures. The new `ComponentType<T>` handle (`componentType<T>()`), with `world.get(entity, handle)`, `has`, `add`, `remove` and `family`, carries its index on every platform, so hot paths on Android, Kotlin/Native and Kotlin/Wasm skip the lookup too. One handle serves every world and survives `World.clear`.
- **`MeshColliderSystem` visits only colliders still waiting for a body (#1428).** It walked every `MeshCollider` and `ConvexHullCollider` entity on every fixed step and looked up its `PhysicsBody` by class, even when every body was long built. Each collider kind is now a maintained family of `Transform` and the collider that excludes `PhysicsBody`. An entity joins it when it gains a collider, or loses its body, and leaves it when its body is added. A step with nothing to build reads two sizes.
- **`PhysicsSystem` no longer looks each body up in hash maps every fixed step (#1428).** It kept a body's entity, built motion type and poses in three `LinkedHashMap`s keyed by the boxed `BodyHandle`, and read them per body per step, and it found each body's `Transform` by hashing the class. A body is now one record, found during the scan by its entity's slot (an array read) and during the pose readback by its handle id in a primitive `androidx.collection` map. The `Transform` type id is resolved once per world generation, and the readback visitor is built once, not per step.
- **A headless host advances animation without posing bones (#1442).** `AnimationSystem(updateRate, hasRenderer = false)`, which a headless project plan now builds, advances every clip, clip switch, crossfade and finished clip exactly as a host that draws, so `AnimationPlayer.isFinished` and `activeClipId` read the same frame for frame, but writes no `SkinnedPose` joint palette. A socket attachment's target and a model tagged `PosedWithoutRenderer` are still posed, for a game that reads a bone on its server. `KeyframeAnimationSystem(hasRenderer = false)` still moves the node, which colliders and sockets follow, and skips only its alpha track. `LocomotionAnimationSystem` resolves its component types once as `ComponentType` handles instead of per entity per frame.
- **A physics step reads every body back without boxing its handle (#1428).** `PhysicsWorld.forEachBodyTransform` takes a Kotlin function of `BodyHandle`, a value class, so each call boxed the handle: 24 bytes per awake body per fixed step, 28.8 KB a step and about 860 KB a second at 1,200 bodies. The new `PhysicsWorld.visitBodyTransforms(BodyTransformVisitor)` hands each body's handle over as its raw `Long` id with the same scratch pose. Every Jolt backend implements it directly, and `PhysicsSystem` reads poses through it, so a step allocates nothing. `forEachBodyTransform` is unchanged, and the new member has a default that delegates to it, so a backend written against the old interface keeps working.
- **`KeyframeAnimationSystem` starts each track's key search where the last frame ended (#1428).** It scanned every position, rotation, scale and alpha track from key 0 on every frame, which a headless host still runs because colliders, sockets and the network read the moved node. Each `KeyframeAnimation` now keeps each track's last key, so a frame costs a key or two per track however many keys it has; a loop that starts over searches from key 0. The sampled values are unchanged. The system also walks its family with `ComponentType` handles instead of `queryEach`, whose capturing lambda was its only per-frame allocation.
- **`World.get` checks liveness through the store it reads (#1428).** Every `get`, by reified type, class or `ComponentType` handle, checked `EntityArena.isAlive` and then looked the entity's id up in the component store. A store now matches the whole handle, id and generation, so a hit already proves the entity alive and the separate check is gone; `PhysicsSystem`'s per-body read-back and interpolation pay one array read less per body. A stale handle whose id was recycled finds nothing, including an entry left in a raw `World.store` for a destroyed entity, which used to answer for the entity that reused its id.

### Fixed

- **The scene-switch image cache test no longer fails at random on a busy CI machine (#1411).** `SceneAssetImagesTest.anImageTheUiAskedForIsFreedOnASceneSwitch` gave the icon's background decode and the level's background load a fixed 2 s (200 waits of 10 ms) between them. It now loads the level as it is asked for, so the switch waits only on the next frame, and waits on the decode against a 20 s deadline instead of a count of short waits. The cache itself is unchanged.
- **A scene draws every terrain, not only the first (#1461).** Attached content features with one pipeline spec share one pipeline and one depth pipeline; each keeps its own uniforms, textures, geometry and draw, and the pipeline is released when the last one detaches. A terrain lies at its entity's `Transform` translation, so adjoining terrains draw side by side, and each casts into the shadow pass.
- **The scene instance cost test no longer fails at random with a negative reload heap (#1462).** `SceneInstanceCostTest` measured the heap its live copies retain against a reading taken before making them, straight after the timing phase, so memory the timing phase's closed copies hadn't released yet could count in the baseline and push the reload delta below zero. It now takes the live reading, closes the copies and drops them, and measures against the heap after they are gone. The runtime itself is unchanged.
- The two-font Vulkan pixel test allows a four-level channel difference, so a newer Mesa software renderer (Ubuntu 26.04 CI images) no longer fails it on one glyph-edge pixel.

## [0.41.0] - 2026-11-07

### Added

- **A 3D particle emitter can keep its particles with it (#1390).** `ParticleMotion.space` and a scene file's `particle_emitter` `space` take `ParticleSpace.World`, the default and the behaviour so far, or `ParticleSpace.Local`, which keeps particles relative to the emitter's entity and draws them through its current frame each frame, so they move, turn and scale with it: an aura on a moving bone instead of a trail. Gravity still pulls in world space and camera-facing sprites still face the camera; a local emitter takes no `ground`. `forEachLiveParticle` and `onParticleDeath` still report world positions.
- **Declarative canvas content: `canvasContent` and its element functions (#1391).** `canvasContent(world, root, state) { s -> … }` declares canvas elements as a function of a `StateFlow` or a `Store`, with `panel`, `text`, `image`, `bar`, `button` and `element`, each a thin wrapper over the prefab builder's `CanvasElementScope` settings. `if`, `forEach` and `key` add, remove and reorder elements as the state changes, and a keyed item keeps its entity. The new `CanvasContentSystem`, part of the scene runtime's infrastructure systems, recomposes a block only on a frame where its state holds a new value, and a pass writes only the settings that changed. `canvasContent(world, root) { … }` with `CanvasContent.recompose()` serves other state sources.
- **`CanvasEntityApplier` builds a composition's nodes as canvas entities (#1391).** `:awake:compose:runtime` can now reconcile canvas content: an insert makes an entity with a `Transform` under its parent's, a keyed move keeps the entity and changes where it draws, and a remove destroys it and everything the content made under it. A pass writes only the canvas components that changed, so an unchanged pass writes nothing; `writes`, `created` and `destroyed` count what each pass did. Siblings the content declared draw in the order it declared them, through a runtime-only `CanvasSiblingIndex` that canvas ordering, cached or not, reads before storage order.
- **Canvas content places prefabs and binds their parts (#1391).** `prefab(prefab)` in a `canvasContent` block places a canvas prefab, the format an editor saves, where the state says: its root element on the declaration's entity and its tree below, made once per place or `key` and destroyed with it. `prefab(prefab, parts = { MyParts() }) { … }` resolves the prefab's `CanvasParts` declaration once per placed copy and writes the block's overrides through those typed handles on each pass.
- **`compose { }` draws Compose UI inside a canvas element (#1391).** Declared in a canvas element's content, it lays ordinary Compose UI out in the element's box and draws it where the canvas draws the element: in its place in canvas order, under the element's own children, with its alpha and follow position. The pointer reaches it through the canvas's hit testing, so an element drawn over it takes a tap first. The block's state reaches it as a closure, and the composition locals open where it is declared are provided over the canvas's, through the new `CompositionLocalProvider(ProvidedLocals)`. `CanvasElement.composeContent` holds it at runtime and is never saved.
- **Read-tracked recomposition in the Compose runtime (#1395).** A `Composition` pass records the `State` objects it reads. Writing a different value to a `mutableStateOf` it read invalidates it, and `Composition.isInvalid` lets a host compose only then; `Composition.invalidate()` covers changes no state carries. A `PolledState` covers sources the runtime cannot see written: the composition re-reads it to decide. `:awake:compose:state` adds `StateFlow.collectAsState()` and `Store.collectAsState()` on top, with no coroutine collecting the flow. Invalidation covers the whole composition, and `ComposeHost` still composes every frame. Recording a read allocates nothing in steady state.
- **Render Evidence draws a particle emitter (#1400).** The PR evidence workflow now renders a real `awake:particles` emitter, stepped by `ParticleSystem` and drawn by `ParticleDrawBuilder`, in world space (`scene-particles-world-space`, a trail left behind a moving emitter) and in local space (`scene-particles-local-space`, sprites riding with it), so a change to how emitters are simulated or drawn arrives with before and after pictures. `ParticleEmitterParityTest` checks both on Vulkan and WebGPU.
- **A world-space emitter's spawn ring can tilt with its entity (#1400).** `ParticleMotion.orientSpawnRing` and a scene file's `particle_emitter` `orientSpawnRing` turn the spawn ring alone by the entity's rotation, so it lies in the plane its `Flat` sprites lie in, while `velocity`, `acceleration` and `radialSpeed` stay in world space: a circle laid on a sloped surface whose sparks still rise straight up. `inheritOrientation` still turns the ring and the velocity together, and a `Local` emitter's ring already lies in its entity's axes. Off by default.
- **Compose UI loads an image by asset path, for UI that isn't a canvas node (#1411).** The new `compose:assets` module has `rememberAssetImage(path)`, which returns the decoded `ImageBitmap`, or null until it has loaded, read and decoded once off the frame through `LocalAssetImages`, an `AssetImages` cache; `LocalAssetSource` gives the project's files, and `ProvideAssets` provides both for a host of its own. A played project's UI host provides them with no setup: `SceneAppLifecycleRuntime.assetSource` and `assetImages`, a cache per scene that starts from the scene's canvas images, so a path both name is decoded once, and is freed on a scene switch. A missing path stays null, is logged once and kept as `AssetImages.failure(path)`, and never throws in the frame. Once loaded, an ask allocates nothing.
- **A tilted spawn ring's `radialSpeed` can push outward in the ring's own plane (#1416).** `ParticleMotion.radialInRingPlane` and a scene file's `particle_emitter` `radialInRingPlane` push `radialSpeed` away from the origin across the spawn ring that `orientSpawnRing` or `inheritOrientation` turns, instead of horizontally: an outward ripple across a sloped surface. Off by default, so `radialSpeed` still pushes horizontally.
- **A capability's fixed system can run before the character controller: `SceneSystemPlan.fixed(name, before, create)` (#1417).** `plan.fixed("flight", before = SceneSystemPlan.CHARACTER_CONTROLLER) { … }` runs the system in the same fixed step, just before Core's `CharacterControllerSystem`, so the velocity it writes on a `Free` character's `MovementControl` moves it that step rather than the next. When the named system isn't planned it runs last, as `fixed(name)` does; `fixed(name)` is unchanged. The `MovementDriver.Agent`, `steerPlayers` and `CharacterMotionMode.Free` docs say how a game takes a player's character over without player input overwriting its velocity.
- **Game code can face a character per step: `CharacterController.steppedYaw` (#1417).** Reading it gives the yaw the character's last fixed step left it facing, not the blended `Transform.rotation.y` a frame shows; setting it faces the character that way on its next step, recorded and blended between frames like a walking turn. A `Free` character, which nothing else turns, is faced this way, so a flight model can turn it by a rate each step. Walking characters are unchanged unless it is set.

### Changed

- **Declarative canvas content follows the state it reads (#1395).** `CanvasContentSystem` now recomposes a `canvasContent` block on a frame where tracked state its last pass read has changed: the `StateFlow` or `Store` it was made from, a `mutableStateOf` it read, or a flow it read through `collectAsState()`. `canvasContent(world, root) { … }` follows what its block reads instead of waiting for `recompose()`, which stays for changes it cannot see, such as a plain `var`. The `StateFlow` and `Store` overloads keep their signatures, and a frame with nothing changed still writes nothing.
- **A scene canvas checks each node above its elements once a frame, not once for each element below it (#1386).** `CanvasItemOrder` keeps its last sort while nothing that decides the order changed. To know that, it walked the whole path above every element each frame, so a window's root was checked once for every element in the window. It now records each node on those paths once, with where its `Transform` is stored and its parent, and checks each once: about 4,000 checks a frame instead of 16,000 for a canvas of 4,000 elements at an average depth of 4. A reparent, a despawn or a new node is still seen on the frame it happens.
- **A scene canvas no longer hashes a component type for every path node of every element each frame (#1386).** `CanvasItemOrder` checks, every frame, that each element's path is as its last sort left it, and it looked each node's `Transform`, `CanvasElement` and `CanvasScaler` up through `world.get`, which hashes the type's key on every call. With about 4,000 elements that was 3–4% of a web frame. It now resolves the type ids once per world generation and takes the three stores once per frame.

### Deprecated

- **A 2D particle emitter takes the `ParticleSpace` a 3D one takes (#1400).** `ParticleEmitter2D.space` and a scene file's `particle_emitter_2d` `space` take `ParticleSpace.World`, the default, or `ParticleSpace.Local`, the names `particle_emitter` uses. `ParticleEmitter2D.localSpace` and the `localSpace` field are deprecated: the property reads and writes `space`, and a scene file's `localSpace: true` still plays in local space and is written back as `space`. Binary compatibility is kept with hidden overloads of `SceneParticleEmitter2D`'s constructor and `copy`.

### Fixed

- **Particle emitters spawned at runtime simulate and draw when the scene document has none of its own (#1389).** `ParticlesCapability` planned `ParticleContentSystem` and `ParticleSystem` only for a document that had a `particle_emitter`, so emitters in prefabs spawned later through `SceneHostServices.spawn` were bound but never emitted, moved or drew. The systems are now planned whenever the scene has a renderer; with nothing to emit, each frame is an empty query. A document no longer needs a placeholder emitter with `spawnRate: 0` to make spawned ones work.
- **UI meshes that stop changing stop being restaged and re-uploaded every frame (#1408).** A cacheable span that missed the retained draw-run cache after its first sight went through the staging-array pool, and a pooled span was never stored, so a name plate or HUD mesh that moved once and then stood still was restaged and force-uploaded every frame from then on. A pooled span whose content repeats from the previous frame is now staged into immutable arrays once and stored, so it hits the cache and skips its upload; a span that changes every frame stays pooled, and nothing is promoted when a frame has more spans than the cache holds. On WebGPU a UI mesh upload no longer slices a new `ArrayBuffer` out of wasm linear memory per array: the web writes from a view of linear memory, and the JVM through a kept native buffer.
- **A glTF material with no base colour image resolves as `gltf-material:`, so its mesh spawns (#1409).** `GltfAssetResolver` registered a static primitive's material only when it had a base colour image, so a `mesh_renderer` naming the material of a `.glb` with only `pbrMetallicRoughness` factors failed with "No scene material named 'gltf-material:…'". Such a material now resolves to the plain lit material its untextured geometry draws with, and keeps its factors: the base colour in the geometry's vertex colours, and metallic, roughness, emissive and alpha mode as the entity's material defaults. Textured materials resolve as before, and the editor still places an untextured model with `lit-shadow`.
- **A spawn that fails leaves the world as it found it (#1410).** `spawn` (and `SceneHostServices.spawn` through it) made the node's entities before resolving their renderers, so a material or mesh that couldn't resolve left the root, its `Name` and its children in the world with no `SpawnedNode` to despawn them. A failed spawn now destroys every entity it made and releases what its renderers already held before the exception reaches the caller, which still gets it. The same holds for a node that fails as it is instantiated, such as a component binding that throws or a node link that names no node.
- **A held animation pose waits its interval, not a frame longer (#1423).** `AnimationSystem` tested a far model's hold before counting the frame's delta toward it and dropped the overshoot, so every hold ran one frame long: an interval shorter than a frame still posed only every other frame, and just past `near` the pose rate fell to about half. The hold now counts the delta first and carries the remainder, so an interval below a frame poses every frame and the pose rate averages `1 / interval`. The clip's clock is unchanged while a pose is held.

## [0.40.0] - 2026-11-06

### Added

- **A project game can pose far skinned models less often (#1372).** `runProject` builds the scene's `AnimationSystem` itself, so a game had no way to pass the distance update rate (`AnimationUpdateRate`) it takes. A game's own scene capability now puts one under `CoreSceneContent.AnimationUpdateRate` from its `load`, for example `AnimationUpdateRate.byDistance(near, far, farInterval)`, and the animation system uses it. With none, every model is posed every frame, as before.
- **A third-person camera can keep out of the ground and the terrain (#1374).** A `camera_rig` that sets `collision` (`CameraRig.collision` in code) keeps its eye `groundMargin` above the terrain, sampled around the eye the size of the near plane, and pulls the eye in front of the ground where it rises between the pivot and the eye. Bodies on the physics layers listed in `obstacleLayers` pull it in too, through a swept sphere of `radius`; none do by default. The eye pulls in at once and eases back out over `easeOutSeconds`. A played project answers the ground from its `terrain` and `paged_terrain` heights and the obstacle layers from its physics world. The maths is `CameraCollisionSolver` in the new `awake:core:camera` module, usable without a scene. Off by default: a rig without `collision` moves exactly as before.
- **What stands between a third-person camera and its target can fade out of the way (#1377).** A `camera_rig` that sets `occluderFade` (`CameraRig.occluderFade` in code) has a played project with a physics world cast rays each frame from the eye to the target's feet, chest and head; every static body hit, other than terrain, eases down to `opacity` over `fadeSeconds` and back once it stops blocking. The fade is drawn by a new per-entity `DitherFade`: on an opaque mesh the shader discards a share of its pixels in a fixed screen-space pattern, on Vulkan and WebGPU alike, so the mesh needs no depth sorting and keeps its shadow; opacity 1 draws exactly as before. The easing is `OccluderFader` in `awake:core:camera`, and `GpuDrawRequest.fadeOpacity` carries a draw's fade. Off by default.

### Fixed

- **Two spawned models that finish loading on the same frame no longer stop the web frame loop (#1382).** `SpawnedModels.attachLoaded` removed each finished load from its map while it walked a copied list of that map's entries, and an entry reads through to its map: on Kotlin/Wasm and Native, reading one after the map changed throws `ConcurrentModificationException` ("The backing map has been modified after this entry was obtained"). The second load to finish on a frame threw, and the browser frame loop stopped. It walks a snapshot of path and load pairs now. The JVM's map doesn't check, so desktop never showed it.
- **A hidden skinned model is no longer posed every frame (#1384).** `AnimationSystem` skips posing a model the renderer culled and drew nowhere, but `SceneDrawCollector` returned early for a `MeshRenderer` with `visible = false` (and a `ModularCharacter` that isn't visible) before marking its `SkinnedPose`, so a hidden model counted as one no renderer had looked at and was posed every frame. A hidden mesh now marks its pose culled, as an off-screen one does: its clip keeps time, and it is posed again once it is drawn. A model drawn as parts shares one pose, so a part another view draws still poses it. With 1,244 hidden models out of 1,375 animated ones, on the web (Chromium, software WebGPU), `AnimationSystem.update` fell from 23% of the frame's samples to under 2%, and the frame from 88–93 ms to 52–58 ms.

## [0.39.0] - 2026-11-06

### Added

- **Fullscreen on iOS (#1359).** The new `AwakeViewController` hosts the game's `AwakeMetalView` and answers UIKit's `prefersStatusBarHidden`. Its `fullscreen` hides the status bar, and the safe area still reports the notch and the rounded corners. The home indicator stays, because UIKit declares `prefersHomeIndicatorAutoHidden` in a `UIViewController` category that Kotlin/Native doesn't let a subclass override. `makeVulkanGameViewController` now returns one, with its `UIViewController` signature unchanged, and `iosHostActions(controller)` fills `HostActions.fullscreen` with it. Given a host app's own controller, or through `iosHostActions()` with no controller, `fullscreen` stays null. The fullscreen bookkeeping is now shared with Android in common code, so its tests run on every target. CI's iOS job now also runs `:awake:engine:window:iosSimulatorArm64Test`. This changes the Vulkan backend, so it ships with the next Vulkan tag.

### Fixed

- **WebGPU classifies its device, so a phone browser gets the mobile render and effect budgets (#1365).** `GraphicsDevice.deviceClass` was never set on WebGPU, so `Renderer.deviceClass` stayed `Unknown`: a phone with a device pixel ratio of 3 drew `RenderQuality.Auto` about 1080 pixels tall instead of the mobile budget's 900, and `effectQuality` defaulted to `Unknown`'s `Medium`. `GraphicsDevice.create` now classifies the adapter before a renderer reads it, from `GPUAdapter.info` (vendor, architecture, and `isFallbackAdapter`) and the page's mobile hint (a coarse pointer, or `navigator.userAgentData.mobile`): a phone or tablet is `Mobile`, NVIDIA and AMD are `Discrete`, Intel and Apple are `Integrated`, a fallback adapter or a CPU rasterizer is `Software` as on Vulkan, and a browser that reports nothing stays `Unknown`. An app that passed its own touch `RenderQualityBudgets` to work around this can drop them.
- **The web page keeps receiving a worker's messages while a key is held on a slow frame (#1367).** `runBrowserCanvas` used to do each frame's work inside the `requestAnimationFrame` callback. Once a frame took longer than the gap between two key repeats (about 33 ms), a held key starved the socket worker's messages to the page, so a ping reading climbed about a second per second and no server messages arrived. Each animation frame now asks for the next one first and runs the frame as a `MessageChannel` task (`PostedFrameLoop`), which takes its turn with the worker's messages. A frame still waiting when the next animation frame comes isn't posted twice, and the frame rate still follows the display. A wheel's modifiers (a pinch's Ctrl) are now released once the frame that read the wheel has run, since animation-frame callbacks run before the frame.
- **A browser that refuses an external image copy no longer stops the web app (#1369).** `copyExternalImageToTexture` can throw when the browser can't read the source bitmap, and the exception used to escape into the frame, ending the browser frame loop. The copy now answers false when refused, logging once a page, and the texture loads through the CPU upload instead, as it does in a browser without the API.

## [0.38.0] - 2026-11-06

### Added

- **Prewarm a scene tree's audio clips and 3D particle images before it spawns.** A `ScenePrewarm` now decodes the `audio_source` clips a tree names, off the frame in `SceneSession.coroutineScope` and without playing them, and reads the images its `particle_emitter`s show, which `assetReferences()` lists apart in `particleTextures`. Both go into loads the host shares with the scene's systems through `SceneAssetLibrary.audioClips` and `SceneAssetLibrary.particleImages`: `audioClipLoads(files)` for `AudioSystem(player, loads)`, and `particleImageLoads(files)` for `ParticleContentSystem(renderer, loads)`. Each clip and image decodes once, whoever asks first, and the prewarm holds it until it is closed, so the first play and the first emitter draw after the spawn need no decode. Closing the prewarm or tearing the scene down cancels a decode nothing else waits for, and a clip or image that fails is listed in `failed`. The shared, cancellable load by path is `AssetLoads` in `awake:core:io`, and `loadAudioClip` and `loadParticleImage` load one file (#1316).
- **Prewarm glTF and GLB models a scene hasn't loaded.** A prewarm of a tree whose renderables name a glTF model the resolver hasn't preloaded now reads and decodes it off the frame thread in `SceneSession.coroutineScope`, adopts it into the scene's resolver on the frame thread, then builds and holds its meshes and materials like any other prewarmed asset. Prewarms and a project `spawn` of the same model share one in-flight load, which closing every one of them, or tearing the scene down, cancels; a model that fails to load is listed in `ScenePrewarm.failed`. In a played project, a node whose models were prewarmed attaches them on the frame it spawns. The new opt-in `SceneAssetResolver.loadMesh(name, scope)` hook returns a `SceneMeshLoad` for a mesh a resolver has to load first, and `GltfAssetResolver.loadModel(path, scope)` starts or joins a model's shared load (#1316).
- **A played project's scenes prewarm their audio clips and particle images with no host code.** `runProject` gives each scene it plays its own shared clips and particle images, seeded with what the scene read when it loaded. The scene's `AudioSystem` and `ParticleContentSystem` use them, they are registered as the runtime's `SceneAssetLibrary.audioClips` and `particleImages`, and they are closed when the scene stops or switches. A prewarm in a played scene therefore decodes into what its systems play and draw. `CoreSceneContent.AudioClipLoads` and `ParticleImageLoads` let a host that builds the systems itself give its own (#1316).
- **Prewarm a scene tree's assets before it spawns in `awake:scene:runtime`.** `SceneNode`, `ScenePrefab` and `SceneDocument` gain `assetReferences()`, which lists the meshes and materials, sprite, tilemap and 2D particle textures, and audio clips a tree names without putting it into a world. `SceneAppLifecycleRuntime.prewarm(node)` (or `SceneAssetLibrary.prewarm(runtime, references)`) builds and uploads its meshes and materials a frame at a time, up to `SceneAssetLibrary.prewarmFrameBudgetBytes` of new mesh a frame, and has the scene's resolvers load its textures off the frame. It returns a `ScenePrewarm` with progress, `failed`, a suspending `await()`, and `close()`, so a later `spawn` of the tree draws on its first frame and shares what was built. A prewarm holds what it built, so the retained-mesh budget can't evict it before the spawn, until it is closed; closing early, cancelling the coroutine that awaits it, or tearing down the scene stops it, and a ready prewarm never closed is logged as a warning at teardown. `SceneSession.coroutineScope` is new and public: a scope for work that lives as long as the scene's session, a child of the app's `AppCoroutineScope` when one is registered, cancelled when the session is disposed, and run on `SceneAppSpec.sessionDispatcher` (#1316).
- **`LocalAppCoroutineScope` gives app UI the app's coroutine scope (#1320).** `composeAppModule` and a scene's `content { }` host provide the `AppCoroutineScope` an app registers as a service, so UI can remember stores under it with `rememberStore(LocalAppCoroutineScope.current) { … }`: their failures reach the app's `AppErrorHandler` and disposing the app cancels them. Reading it with no scope registered fails with a message saying how to register one. `ProvideAppCoroutineScope` lets a custom host do the same. The compose showcase now uses it instead of its own local.
- **Disposing a Compose host releases what its UI remembered (#1320).** `ComposeHost.dispose()` drops the composed tree and tells every remembered `RememberObserver` it was forgotten, so a remembered store is closed when its host goes away. The Compose app module disposes its host when the app is disposed, and a scene app disposes its legacy `content {}` host when there is one, both before their renderer resources are released. A frame after `dispose()` composes a fresh tree.
- **Remembered values can release what they own when the composition drops them (#1320).** A value held by `remember` that implements `RememberObserver` gets `onForgotten()` once when the composition lets it go: its key changed, its call stopped being made, its `key` / `rememberGroup` block went, its node (or one above it) left the tree, or its `Composition` was disposed. `Composition.dispose()` and `LayoutComposition.dispose()` drop a whole tree. `SubcomposeLayoutState` now disposes the subcompositions it stops retaining, and disposes itself when its node leaves. A pass that keeps every value calls nothing.
- **`rememberStore` and `rememberReducerStore` can run their store under a parent scope, and close remembered stores (#1320).** New overloads take a `parent: CoroutineScope` first, normally the app's `AppCoroutineScope`, and run the store on `parent.childStoreScope()`: its uncaught failures reach the parent's handler and cancelling the parent cancels it. Every remembered store, with or without a parent, is now closed when the composition forgets it (its key or parent changed, its call stopped being made, or its node left the tree), so its coroutines no longer outlive the UI that made it.
- **`core:state` stores can run under a parent scope (#1320).** `CoroutineScope.childStoreScope(dispatcher)` creates a store scope whose `SupervisorJob` is a child of the given scope (normally the app's `AppCoroutineScope`) and which inherits its context. Pass it as the `scope` of `store`, `reducerStore`, `MutableStore` or `MutableEffectStore`, or use the new `DefaultStoreScope(parent, dispatcher)` constructor. Uncaught store failures then reach the parent's `CoroutineExceptionHandler` (the app's `AppErrorHandler`), cancelling the parent cancels every store, and closing a store cancels only that store. Stores created without a parent are unchanged.
- **The build checks who owns each coroutine scope.** `./gradlew awakeVerify` runs the new `verifyCoroutineScopes`, which fails on a `CoroutineScope(...)` or `MainScope()` built in main code outside an approved owner (`AppCoroutineScope`, `SceneSession`, `core:state`'s store scopes, the `net:server-ktor` host) and on any `GlobalScope`. The sites that predate it are listed in `config/coroutine-scopes-baseline.txt`, which can only shrink. Detekt's `GlobalCoroutineUsage` and `SuspendFunSwallowedCancellation` are on; the second needs type resolution, which detekt 1.23.8 cannot do against Kotlin 2.4 classes, so it reports nothing until detekt is upgraded. `CoroutineScope.childScope(context)` and `AppServiceLookup.appChildScope(context)` in `awake:engine:platform` give code that is not an owner a scope under one. In a debug build a `FrameThreadGuard` (`awake:ecs`) makes `World`'s structural changes, `SceneAssetLibrary.requireMesh` / `requireMaterial` and `ScenePrewarm.close` throw off the frame thread the scene session recorded; it is on on the JVM with assertions on or `-Dawake.frameThreadChecks=true` and in debug Kotlin/Native binaries, does nothing on wasmJs, and costs one field read when off. "Coroutine scopes" in the app lifecycle guide lists the owners and the rules (#1321).
- **The frame-thread checks run in a debuggable Android app, and cover registering a component type.** `AwakeSurfaceView` turns `FrameThreadGuard.enabled` on when the app is debuggable (`ApplicationInfo.FLAG_DEBUGGABLE`, as a debug build is), before the scene records its frame thread; a release app leaves them off. The first `World.add` of a component type, which registers the type, now throws off the frame thread in a debug build before anything is registered, as `World`'s other structural changes do (#1321).
- **Session-scoped render quality with physical pixel budgets (#1324).** `RenderQuality` presets (`Auto`, `High`, `Balanced`, `Performance`) resolve through `RenderQualityPolicy` in `engine:render:contract` to a `Renderer.renderScale` from the presented surface's physical size, never `1 / devicePixelRatio`: `High` renders the full buffer, `Balanced` and `Performance` cap the short edge at 720 and 540 physical pixels, and `Auto` caps it by `GpuDeviceClass` (`Discrete` 1440, `Integrated` 1080, `Mobile` 900, `Software` 540, `Unknown` 1080), never upsampling. The budgets are overridable data (`RenderQualityBudgets`), and each preset also sets `Renderer.effectQuality` (`Auto` keeps the device's recommendation). It is opt in: call `renderQuality { persistence = ...; budgets = ...; initial = ... }` in `app { }` to register one `RenderQualitySettings` per app, which `GraphicsEngine` applies before every frame on every backend, scene or not; an app that never calls it renders exactly as before. `RenderQualitySettings.quality` is an observable `StateFlow` changed with `select`, saved through the app's `RenderQualityPersistence` callback, and scene overlays read it through `LocalRenderQuality`. A `launchWebGpuGame(..., renderScale = ...)` provider is now `GraphicsEngine.renderScaleOverride` and still wins over the setting's scale.
- **Per-bundle key overrides in encrypted project indexes.** `ProjectIndexBundle` adds an optional `keyId` override (resolved via `ProjectIndex.keyIdOf` and mixed into `ProjectIndex.cacheKeyOf`) so a single version 4 `ProjectIndex` can seal shared bundles under the index's default `encryption.keyId` and gated region or entitlement-tier bundles under their own keys while keeping existing single-key indexes byte-identical. `ContentBundleWriter` adds `groupEncryption`, `awake bundle` adds `--group-key-file` and `--group-key-env`, `generateContentBundles` adds `projectContent.bundleGroupKey(...)`, and `IndexedAssetSource` keeps one `MemberSeal` per distinct `keyId`, asking `BundleKeyProvider` only when a bundle sealed under that `keyId` is read or prefetched (#1325).
- **Desktop fullscreen (#1355).** `desktopHostActions(window)` takes the GLFW window handle `runDesktopWindow` passes to `onCreate`, and fills `HostActions.fullscreen` with `glfwFullscreen(window)`: borderless fullscreen on the monitor under the window's centre at its current video mode, so entering never switches the display mode. Leaving restores the windowed position and size from the last `enter`, and the swapchain follows through the framebuffer size as it does for any resize. `desktopHostActions()` with no window is unchanged, with `fullscreen` still null. `GlfwWindow` gains `glfwIsWindowFullscreen`, `glfwGetWindowBounds`, `glfwSetWindowFullscreen` and `glfwSetWindowWindowed`, in the new `GlfwFullscreen_jni.cpp` of `libawake-window`. Rebuild it with `./gradlew :awake:engine:window:buildDesktopNative`.
- **Undecorated (frameless) desktop windows (#1357).** A new `runDesktopWindow(game, options, …)` overload takes `DesktopWindowOptions`, built with `desktopWindowOptions { decoration = WindowDecoration.None }`, to open the window frameless; `WindowDecoration.System` (the OS title bar and border) is the default. `DesktopWindowOptions` is a class of properties with defaults, so later window options are added to it without breaking callers. The existing `runDesktopWindow` is unchanged and stays decorated. `windowDecoration(window)` and `setWindowDecoration(window, decoration)` read and change it at runtime, and a fullscreen window leaves fullscreen with the decoration it had. Shared code changes it through the new optional `HostActions.windowFrame: WindowFrame?`, whose `decoration` reads and sets it. `desktopHostActions(window)` fills it in; it's null on the web, Android, iOS and a desktop host made without its window. `WindowDecoration` now lives in common code. With no title bar the OS can't move the window, so `glfwWindowDrag(window)` returns a `WindowDrag`: call `update(dragging)` each frame while the player holds the game's own drag area, and the window follows the pointer. It does nothing on a fullscreen window or on Wayland, and resizing from the edges isn't offered. `GlfwWindow` gains `glfwSetWindowDecorated` and `glfwSetWindowPos`, in the new `GlfwWindowFrame_jni.cpp`. Rebuild `libawake-window` with `./gradlew :awake:engine:window:buildDesktopNative`.
- **Immersive fullscreen on Android (#1359).** `androidHostActions(activity)` fills `HostActions.fullscreen` with `androidFullscreen(activity)`, which hides the status and navigation bars through the platform `WindowInsetsController`. A swipe from the edge shows the bars briefly without leaving fullscreen. `enter` and `exit` post to the activity's UI thread, so the game loop's render thread may call them, and `isActive` reads the window's insets each time, because the system can bring the bars back by itself. Given the application context instead of an `Activity`, `fullscreen` stays null. iOS is still null.
- **Stall detection works on every transport (`:awake:net:api`).** `Transport.watchStalls(scope)` returns a `StallWatch` that fits the transport. A `DirectTransport` gets `TransportStallWatch`, which watches both directions on the socket's own thread. Any other transport, such as the Ktor WebSocket client on the JVM and Android, gets the new `PolledStallWatch`. It's a coroutine that watches downstream only, because such a socket can't say how many bytes it holds unsent. Both expose the same `state: StateFlow<TransportStallState>`, `expectInbound`, `received()` and `onEnded`.
- **Stalled connections are detected (`:awake:net:api`).** `TransportStallDetector` reports an upstream stall when a socket's send buffer (`DirectTransport.bufferedBytes`) holds bytes that haven't fallen for over 1 s, and a downstream stall when nothing has arrived for over 2 s while the client expects a stream. A gap between readings, such as a frozen thread or a background tab, restarts the wait instead of counting as a stall. `DirectTransport.watchStalls()` runs it on the socket's own timer and exposes a `StateFlow<TransportStallState>` that a reconnect policy or diagnostics panel can observe, plus an `onEnded` callback with each stall's length.
- **Fullscreen as a host capability.** `HostActions.fullscreen` is a `Fullscreen` (`isActive`, `enter`, `exit`, `toggle`) or null where the host can't offer it. On the web, `browserHostActions()` fills it with `browserFullscreen()`, which puts the whole page in fullscreen through the Fullscreen API (falling back to Safari's `webkit` names) and is null when `document.fullscreenEnabled` is false, such as in an `<iframe>` without `allow="fullscreen"`. Desktop, Android and iOS report null. The engine binds no key or button to it, so each game chooses its own control. `fullscreen` has a default getter, so existing `HostActions` implementations still compile and link.

### Changed

- **The compose showcase runs its stores under the app's coroutine scope (#1320).** It registers an `AppCoroutineScope`, provides it to its UI, and its State & DI page remembers its stores with `rememberStore(appScope)` / `rememberReducerStore(appScope, …)`, so their failures reach the app's error handling and disposing the app cancels them.
- **Scene loads run under the scene's or the app's coroutine scope.** `AssetSourceTextureResolver` and a project's spawned glTF models load in a child of `SceneSession.coroutineScope`, and a `SceneRouterRuntime`'s deferred routes in a child of the app's `AppCoroutineScope`, so their failures reach the app's error handler and disposing the scene or the app stops them. `SceneAssetResolver.attach(sessionScope)` is new: the session calls it before its first frame. An `AssetSourceTextureResolver` used outside a scene session takes the scope its loads run under, `AssetSourceTextureResolver(files, scope, cooked)`; one that has neither throws when it is first asked for a texture (#1321).
- **The engine's start-up, the browser canvas's start-up and WebGPU's GPU timestamp readbacks run under the app's coroutine scope.** `GraphicsEngine.create` starts the backend in a child of the app's `AppCoroutineScope`, kept as the engine's protected `coroutineScope` for a backend's background work and cancelled by `dispose()`, and a start-up cancelled that way is not reported as a failure. `WindowLifecycle.services` is new: a `GraphicsEngine` answers with its app's services, and `runBrowserCanvas` starts its backend in a child of that app's scope, on the browser's main dispatcher, instead of a `MainScope()`. The WebGPU renderer reads its GPU timestamps back in a child of the engine's scope, which disposing the engine cancels (#1321).
- **A played project's background work runs under the scene session's scope.** Scene switch loads, `terrain` surface resolving and `paged_terrain` cell reads run in children of `SceneSession.coroutineScope`, so their failures reach the app's error handler and disposing the scene stops them; `runProject` passes the session's scope. `SceneHostServices.withCoroutineScope(scope)` is new and passes a host's scope to `sceneSystemsFor`, and `LoadedProject.sceneSystems` takes it as `coroutineScope`. `Strings.removeSourceSoon(source)` is new: it takes a source out without suspending or starting a coroutine, and `LoadedProject.close` removes the project's tables from the app's `Strings` with it (#1321).
- **Deprecated: building a scene's systems without a scope.** `LoadedProject.sceneSystems(input, renderer, audio, fixedStep)` without `coroutineScope` is deprecated, and a host whose `SceneHostServices` has no scope logs a warning once: their systems' background work falls back to a scope nobody owns, which nothing cancels with the scene. To migrate, pass the scene session's scope: `project.sceneSystems(input, coroutineScope = session.coroutineScope)`, or `services.withCoroutineScope(session.coroutineScope)` before `sceneSystemsFor`. The fallback goes with the deprecated overload (#1321).
- **`AssetLoads` runs under its owner's scope.** `AssetLoads(scope, context, read)` takes the scope a load nobody gave a scope of its own runs in, under a job of the loads' own that `close()` cancels, instead of a scope it built itself; `audioClipLoads(assets, scope, ...)` and `particleImageLoads(assets, scope, ...)` take it too, and a played project passes its scene session's (#1321).
- **`ShaderEffectSystem` and `WorldstreamTerrainDriver` run their background work under an owner's scope.** `ShaderEffectSystem(host, assets, scope)` takes the scope its attaches run in, such as the scene session's `coroutineScope`, and parents them under a job of its own that `close()` cancels; `runProject` and `sceneSystemsFor` pass the scope the host gave `SceneHostServices.withCoroutineScope`. A `WorldstreamTerrainDriver` given no `loadScope` generates cells in a child of the scene session's scope instead of a scope of its own, and one given a `loadScope` in a child of it, so `dispose()` no longer cancels the caller's scope's other work. `ShaderEffectSystem(host, assets)` is hidden: code compiled against it still links and runs its attaches in an unowned scope of their own, as before, and code compiled now passes the scene session's scope (#1321).

### Fixed

- **A Vulkan backend whose start-up is cancelled part way releases what it built**, as a failed one already did, and the cancellation goes on instead of being reported as a start-up failure. `GraphicsEngine.create` and `SaveScheduler` keep treating a cancellation their own work raised, such as a backend's or a save writer's own timeout, as a failure, and stop only when their own coroutine is cancelled; a `SaveScheduler` closed mid-write still answers that batch's callback with `false` (#1321).
- **A cancelled read in `awake:core:io` or `awake:project` stops instead of reporting a failure.** `FunctionResourceReader.read`, `FileSystem.read`/`write`, `InMemoryFileSystem.transaction`, `FileSystemContentCache.put`, `IndexedAssetSource.read`, `BundleCipher.seal` and `TokenAuthorizedFetch` wrapped suspend calls in `runCatching`, which caught the coroutine's cancellation too. They now rethrow it, through the new `suspendRunCatching` in `awake:core:io`, a `runCatching` that rethrows the cancellation of the coroutine running it; a cancellation the work raised itself, such as its own `withTimeout`, is still a failed result. On desktop, a `FileSystem.transaction` cancelled while it applies its changes now puts the files back before the cancellation goes on, as a failed one already did (#1321).
- **Cancelling a glTF, collision mesh or pipeline load stops it instead of failing it.** `GltfParser.load`/`loadExternalResources`, `GltfAssetResolver`'s bundled reads and material preload, and a project's collision-mesh reads caught the coroutine's cancellation in `runCatching`; they now use `suspendRunCatching`. `withPipelineLoadContext` wrapped a cancellation in an `IllegalStateException` naming the pipeline, so a cancelled engine start reported a pipeline that failed to build; it now lets the cancellation through. A content feature whose build is cancelled part way releases its pipeline and uploads, as a failed one already did (#1321).

### Security

- **Session-wrapped non-extractable bundle keys (`BundleKeyProvider.wrapped`).** `:awake:project` adds `BundleKeyHandle`, `BundleSessionKeyExchange`, `BundleEncryptionKey.wrapFor`, `BundleKeyStore`, and `platformBundleKeyStore` (`IndexedDbBundleKeyStore` on `wasmJs`) while keeping `BundleKeyProvider` source- and binary-compatible for SAM callers. On `wasmJs`, ephemeral RSA-2048-OAEP-SHA256 unwrapping produces a non-extractable SubtleCrypto `HKDF` `CryptoKey` (`extractable = false`) that can be structured-cloned into IndexedDB and opens sealed bundle members entirely inside SubtleCrypto without placing the master key or derived AES keys in `WebAssembly.Memory`; software-backed handles on JVM, Android, and iOS zero intermediate and master key buffers on close or authentication failure (#1326).

## [0.38.0-rc.4] - 2026-11-06

### Added

- **3D free-motion locomotion clips in `LocomotionPlayer` and scene free-motion binding (`#1314`).** `LocomotionConfig.free` (`FreeLocomotionConfig`) and `LocomotionPlayer.update(..., freeMotion = true)` select `idle`, `move`, `fast`, and optional directional `ascend` and `descend` clips from exponentially smoothed 3D `speed` and vertical velocity, with optional `crossFade` override, `moveReferenceSpeed` and `fastReferenceSpeed` playback scaling, 3D teleport filtering, external-clip yielding, and clean `Grounded <-> Free` transitions without firing `takeOff` or `land` one-shots. In the scene layer, `GroundContact.freeMotion` carries free-motion state from `CharacterControllerSystem` (`CharacterMotionMode.Free`) to `LocomotionAnimationSystem`, authored on `locomotion_animation` via `SceneLocomotionAnimation.free` (`SceneFreeLocomotionAnimation`) (#1314).
- **A pre-animation frame phase on `SceneSystemPlan` and `SceneSchedule`, and `LocomotionPlayer` yields to external clips.** `SceneSystemPlan.preAnimation(name) { ... }` (`SceneSystemPhase.PreAnimation`, `SceneAppDsl.preAnimationSystem`, `SceneSystemSet.preAnimation`) runs once per rendered frame after fixed-step interpolation and before `TransformSystem` propagates world matrices for `LocomotionAnimationSystem`, `CameraSystem` and `AnimationSystem`, so snapshot smoothing and pose drivers are seen in the same frame while existing `plan.frame(...)` signatures stay unchanged. `LocomotionPlayer` now tracks motion while leaving `player.activeClipId` and `player.speed` untouched whenever an unfinished clip outside `LocomotionConfig` holds the `AnimationPlayer`, resumes the desired locomotion clip on the next update once an external one-shot finishes, and matches playback speed from `player.activeClipId` (#1311).
- **Multiplatform message routing and client network feature DSL in `awake:net:api`.** `MessageRouter<C, M>` (`messageRouter { on<T> { ... } }`, `MessageRouter.from`, `MessageRouter.empty`) dispatches incoming packets by `KClass` in `O(1)` without per-packet allocation or central `when` branches, and `ClientNetFeature<C, M>` with `ClientNetFeatures<C, M>` (`clientNetFeature(id) { on<T> { ... }; flushOutbound { ... }; onConnected { ... }; onDisconnected { ... } }` and `clientNetFeatures { install(...) }`) let each client feature own its inbound handlers, outbound request pump and connection lifecycle hooks across desktop, mobile and `wasmJs`, rejecting duplicate feature IDs and colliding message routes at registration time. `awake:net:server-ktor`'s `MessageRouter` delegates to the shared router with unchanged binary compatibility (#1308).
- **Idle connections and backgrounded tabs stay alive and recover cleanly across frame pauses.** `connectBrowserSocket` in `awake:net:client-browser` holds a shared browser Web Lock (`navigator.locks`, when available) while connected so Chromium-based browsers do not freeze background tabs after five minutes, and runs `DirectTransport.schedule` timers on the dedicated `socket-worker.js` thread so background heartbeats are not throttled with the page. `awake:net:api` adds `TransportKeepAlive` (`DirectTransport.startKeepAlive`) for zero-closure periodic or idle-only heartbeats, `SplitPacketInbox` to separate discrete reliable messages from a `DROP_OLDEST` world-snapshot lane during main-thread stalls, and `ViolationWindow` for tick-decaying server violation counters. `SnapshotTimeline` in `awake:net:prediction` smooths snapshot playback offsets during steady play and rebases immediately across pause gaps, while `GameTransport` in `awake:net:server-ktor` validates WebSocket `pingPeriod` and `timeout`, coexists with preinstalled Ktor `WebSockets`, and closes timed-out peers cleanly with `SessionCloseReason.PeerClosed` (#1307).

### Fixed

- **Project-content tasks run after `generateAssetsLock` when scheduled together.** Selecting `generateProjectIndex` (or `checkProjectContent` / `generateContentBundles`) alongside `generateAssetsLock` in one Gradle invocation failed Gradle's implicit-dependency validation on `assets.lock.json` because the tasks shared the file without an ordering edge. `validateProject`, `verifyAssetsLock`, `generateProjectIndex`, `generatePublicContentBundles` and `generateContentBundles` now declare `mustRunAfter(generateAssetsLock)`, and `generateProjectIndex` and `validateProject` follow `projectContent.assetsLockFile` (and `manifestFile`) instead of hardcoding `assets.lock.json`, so combined runs write the lock before indexing, bundling or verifying it in either requested task order while standalone `generateProjectIndex` and `check` still leave `assets.lock.json` untouched (#1312).
- **Shared form recipes complete button keyboard activation, disabled-input blocking, and submit forwarding.** `ShadcnButton` (along with `ShadcnButtonGroup`, `ShadcnPagination`, `ShadcnToggle`, and `ShadcnToggleGroup`) now publishes `SemanticsRole.Button` and `SemanticsProperties.Disabled`, joins the focus ring when enabled, activates once per unmodified `Enter` or `Space` key-down, and excludes disabled buttons from focus and activation. `BasicTextField` adds a binary-compatible `enabled: Boolean = true` parameter forwarded by `ShadcnInput`, `ShadcnInputGroup`, and `ShadcnTextarea` so disabled text fields drop and refuse focus, publish `SemanticsProperties.Disabled`, block pointer selection, typing, paste, IME composition/commit, and edit commands while preserving the caller's `TextFieldState`, and `ShadcnInput` and `ShadcnInputGroup` add binary-compatible `onSubmit` parameters forwarding single-line `Enter` submission (#1304).

## [0.38.0-rc.3] - 2026-11-05

### Fixed

- Keep changing UI geometry up to date when staging arrays are reused across frame-in-flight slots; retained immutable runs still skip redundant uploads.

## [0.38.0-rc.2] - 2026-11-04

### Added

- **One set of actions for keys, touch controls and a keymap.** `world.shareKeymap(entries)` in `awake:scene:controls` makes a keymap's actions and the scene's `input_actions` one set, so W A S D on desktop and web and a `canvas_element` joystick on a phone steer the same `move`, and the keymap's handlers run on presses from either. The scene keeps its own actions and bindings, and a saved scene leaves out the actions only the keymap added. `Keymap` takes a larger `InputActions` to share, whose bindings become its defaults, and `usePreset` makes a layout picked in settings the defaults, so `reset` goes back to it and `changedBindings` saves only the player's own changes (#1300).
- **Keymaps put labels, groups and handlers around input actions.** `Keymap<C>` in `awake:core:input`, built with `keymap { press(...); hold(...); toggle(...); axis(...) }`, gives each action a label and group for a rebinding screen and an optional handler a press runs with a context of the caller's choosing. A `layer` gives handlers a priority and a condition: a press shared by several handlers goes to the highest enabled one, which takes the keys it was pressed with, so Escape closes an open window without also opening the menu. Features declare their own actions with `keymapEntries { }` for one keymap to `include`. `unbind`, `reset`, `resetAll`, `changedBindings` (only what differs from the defaults) and `load` handle a player's bindings, and `entriesBoundTo` finds clashes. `KeymapSystem` in `awake:scene:controls` runs a keymap over a world each frame (#1300).

## [0.38.0-rc.1] - 2026-11-03

### Added

- **Frame-rate-independent damping helpers in `awake:core:math`.** `damp(current, target, halfLife, dt)` (`Float`, `Double`), `Vec3f.damp` in place and `dampAngle` (shortest arc) close half the remaining gap every `halfLife` seconds, the same at any frame rate; `DampedFloat` and `DampedVec3` `.smoothDamp` run a critically damped spring with a velocity and an optional speed cap; `ErrorOffset` shows a netcode correction as a fading offset while the simulation jumps at once. `dampingFraction` and `halfLifeForRate` cover blends with no `damp` form and port `1 - exp(-rate * dt)` lerps. Nothing allocates per call, and the third-person camera now eases through `Vec3f.damp` with unchanged behaviour (#1289).
- **The fixed-step loop reports the time it drops, and its cap is configurable.** A frame runs at most 5 fixed steps and drops the rest of its time, as before. A scene can now raise that cap with `maxFixedStepsPerFrame(...)` in its scene block (or `SceneAppSpec.maxFixedStepsPerFrame`). The loop now reports each frame: `FixedTimestepLoop` implements the new `FixedStepReport`, which gives `stepsThisFrame`, the frame's `droppedSeconds` and whole `droppedSteps`, a running `droppedStepsTotal`, and a `TimeDroppedListener` that is called once for each frame that drops time. Systems read it from `SceneAppLifecycleRuntime.fixedStep`, and a capability's systems from `SceneHostServices.fixedStep`, which `runProject` fills. A host that steps the systems itself passes its own loop with `withFixedStep` or `LoadedProject.sceneSystems(..., fixedStep = loop)`. A networked game that predicts its local player can now send or replay the steps a long frame dropped, without copying Core's cap and working the dropped steps out itself. Nothing is allocated per frame, and the default behaviour is unchanged (#1292).
- **Client-side prediction and reconciliation for any networked game.** The new `awake:net:prediction` module keeps a `PredictionHistory` of the pose each input left a locally predicted entity at, and a pure `reconcile` compares a server snapshot with the pose kept for the input it acknowledged, not the pose drawn now. It answers with a `Correction`: `Blend` a small drift into movement, `Shift` by a real one keeping the steps the server hasn't acknowledged, `Snap` for a far drift, a lost history or a game's own `SnapReason` through `ReconcileRules`, or `Wait` to ease the entity to a stop once the server has heard none of its inputs for as long as it guesses them on (by default its 0.5 s guess window plus a 0.25 s ease), timed from the newest input it heard rather than its acknowledgement, which counts guessed ticks. A snapshot corrects only when its acknowledgement is fresh and the server guessed few of its ticks. `ReconcileConfig` holds the thresholds, and `PredictedEntity` applies a correction to a plain pose with a shift drawn as a short glide through `core.math`'s `ErrorOffset`. It depends on `awake:core:math` alone (#1290).
- **A browser game's socket runs in a Web Worker, so a busy frame no longer delays it.** The new `awake:net:client-browser` module's `connectBrowserSocket(url)` (wasmJs) opens the browser's own `WebSocket` in a dedicated worker (`awake-net/socket-worker.js`), which stamps each message as it arrives, sends what the page posts at once and reports `bufferedAmount` from the socket's own thread. It returns a `BrowserSocketTransport`, a `DirectTransport` (new in `awake:net:api`) whose `arrivalLag` takes the time a packet waited for the page out of ping timing and whose `bufferedBytes` never reads less than the socket holds, with the close code and reason. It falls back to a socket on the page when the browser has no `Worker` or the script doesn't load, and `BrowserSocketMode` picks either; the new `com.awakekt.awake.plugin.socket-worker` Gradle plugin puts the script beside a web app's page. The Ktor server transport needs no change (#1280).
- Added `awake:scene:net`: a `predicted_entity` scene schema, runtime prediction component and fixed-step system binding `net:prediction` to root scene transforms.
- Added scene-independent `LocomotionPlayer` and validated `LocomotionConfig` APIs in `core:animation`; the scene binding delegates playback to them and uses shared damping with equivalent timing while retaining its public API and saved format.

### Changed

- **A release cut is rehearsed before its tag spends the version number.** A `release-cut/*` pull request now runs the Publish workflow as a rehearsal that uploads nothing: Verify, Consumer (the starter templates built against the latest Vulkan release on Maven Central) and the natives the release collects, on the runners the tag's run uses and at the release's version. It must be green before the cut is merged. The publish run's Verify moved to Linux, so a release waits for one fewer macOS runner; a publish run whose failed jobs never got a runner is re-run once, automatically, by the new Publish recovery workflow; and a pull request that changes build-logic runs its tests on macOS too. `docs/release-process.md` says when a failed publish may be re-run: only when it never reached an upload (#1285).
- **Pull-request CI catches a starter template that calls a Vulkan API not yet on Maven Central.** A Core release builds the templates against the latest Vulkan release on Central, because the Vulkan family is released by its own tag after Core, so a template using a newer Vulkan API passed pull-request CI and failed the release. When a pull request changes `templates/game` or `templates/project`, the Templates workflow now also compiles their desktop apps against that Vulkan release and the pull request's Core, and fails with a message that the template has to wait for the Vulkan release. `docs/release-process.md` states the rule (#1282).

### Fixed

- Restored custom image cursors in the game and project desktop templates now that Vulkan 0.1.44 publishes the required cursor-image API.

## [0.37.1] - 2026-11-02

### Fixed

- **The starter templates' desktop apps build against the latest Vulkan release again.** They passed `cursorImage` to `runVulkanDesktopGame`, which only the next Vulkan release adds, so v0.37.0's publish run failed in its Consumer job and 0.37.0 was not published. They pass the pointer shape only, as before; the image cursor returns on desktop with that Vulkan release (#1282). The web templates keep it.
- **0.37.0 was not published.** Its tag exists, but its publish run's Consumer job failed (see above), so the release job was skipped and nothing reached Maven Central. The next release carries its changes.

## [0.37.0] - 2026-11-02

### Added

- **Custom image cursors (desktop, web and per node).** `core:input` adds `CursorImage` (RGBA pixels + hotspot). A scene application sets `SceneAppLifecycleRuntime.cursorImage`, and `Modifier.pointerCursor(image)` asks for one while a node is hovered; `pointerCursorImageOf` reads the one to show (the hovered node's, else the scene's) and a host shows it over the system `PointerCursor` shape, falling back to the shape otherwise. The desktop host (`runVulkanDesktopGame`, `runDesktopWindow`, a new `glfwSetCursorImage` binding backed by `glfwCreateCursor`, one native cursor cached per image) and the browser host (`runBrowserCanvas` and the `launchWebGpuGame` overloads that take `cursorImage`, as a CSS `url(data:image/png;base64,...) x y, auto` cursor encoded once per image) both apply it. `PlatformEffects` gains `cursorImage`, `ComposeAppRuntime` and `SceneRouterRuntime` gain `effectiveCursorImage`, and released signatures stay as hidden overloads.

### Changed

- **0.36.0 was not published.** Its tag exists, but a build-logic test from #1271 failed on the macOS runner of its publish run, so the release job was skipped and nothing reached Maven Central (#1278 fixes the test). 0.37.0 is the first published version with the changes listed under 0.36.0, 0.35.0 and 0.34.0 below.

### Fixed

- **A model image that fails as its material is made fails only that material.** A cooked model image is transcoded from Basis Universal when its material is made, and a transcode that failed there threw out of `GltfAssetResolver.createMaterial`, which stopped the scene from loading, refused a scene switch, or stopped spawned models attaching. The resolver now logs the failure and makes that material with a plain white texture under the model's own factors, as a model whose images fail to load draws untextured, and the model's other materials keep their images (#1261).

## [0.36.0] - 2026-11-02

### Added

- **A web app gets the Basis Universal transcoder from a Gradle plugin.** Applying `com.awakekt.awake.plugin.basis-transcoder` to a module with a `wasmJs` target takes `basis/basis_transcoder.js` and `.wasm` out of the `texture-ktx-loader` klib on its runtime classpath, fails the build if either isn't Core's pinned Basis Universal file, and adds them to the web resources, so the development server and the production distribution serve them beside the page without a hand-copied `unzip`; a module that doesn't depend on the loader gets nothing. `templates/game`'s web app applies it (#1261).

### Changed

- **0.35.0 was not published.** Its tag exists, but GitHub never gave its publish run's release job a macOS runner, so the job was cancelled before it ran and nothing reached Maven Central. 0.36.0 is the first published version with the changes listed under 0.35.0 and 0.34.0 below.

### Fixed

- **The engine showcase's web build loads its Basis Universal textures.** Its wasm distribution now puts `basis/basis_transcoder.js` and `.wasm` beside its page, from the single copy `texture-ktx-loader` vendors and checks against the pinned release digests, so the cooked textures it reaches through `project:runtime` transcode instead of falling back to their source images (#1261).
- **A Basis Universal file the browser can't transcode fails only its texture.** `BasisWasmTranscoder.transcode` turned a bad file's JavaScript error into a `JsException`, which isn't an `Exception` and escaped a caller's `catch (Exception)` as the missing transcoder did. It now throws an `IllegalStateException` carrying the transcoder's message, and `Ktx2TextureLoader` wraps any transcoder's non-`Exception` throwable the same way, so `CookedTextureLoader` fails that texture as it does a broken image and the app keeps running (#1261).
- **A shrunk desktop release builds with the KTX texture loader on its classpath.** `texture-ktx-loader` now ships a ProGuard rule (`META-INF/proguard`) that ignores `lwjgl-ktx`'s references to LWJGL's Vulkan bindings: its `KTXVulkan` helper is never called, and `lwjgl-vulkan` isn't on Awake's classpath, so ProGuard stopped on "can't find referenced class org.lwjgl.vulkan.*" in obfuscated desktop builds.

## [0.35.0] - 2026-11-02

### Changed

- **Collider wireframes are drawn by `awake:physics:api`, with no scene.** The shape-to-lines half of the physics debug overlay moved out of `awake:scene:physics` into `PhysicsShapeWireframe` (`com.awakekt.awake.physics.debug`), which writes one `PhysicsShape` at a position and rotation into any `DebugLines` without allocating, so a body created on a `PhysicsWorld` with no entity behind it can be drawn too. `awake:physics:api` now exposes `awake:core:diagnostics` (math and colour only, no renderer). `PhysicsDebugSource` and `physicsDebugLines(world)` keep their signatures and draw the same lines; the writer they used was internal, so nothing is deprecated (#1252).
- **0.34.0 was not published.** Its tag exists, but its publish run's Verify job ran past its time limit, so the release job was skipped and nothing reached Maven Central. 0.35.0 is the first published version with the changes listed under 0.34.0 below.

### Fixed

- **A web page without the Basis Universal transcoder keeps running.** When `basis/basis_transcoder.js` or its `.wasm` couldn't be loaded, the browser's rejection reached Kotlin as a `JsException`, which isn't an `Exception`, so `CookedTextureLoader` didn't catch it and the uncaught error stopped the app at its first cooked texture. The loader now catches it, logs one error naming the path and the fix, and loads each texture's mobile file or source image instead; `BasisWasmTranscoder.load` fails with an `IllegalStateException` that says which file was missing or refused and to ship `basis/` beside the page, as the browser guide now explains (#1261).
- **WebGPU (desktop): a headless shutdown no longer reports a queue that is still being released.** wgpu4k gives the device's last reference back on its event-pump thread, and wgpu-native's release of it unregisters the device before the queue the device owns, so `HeadlessWebGpuEngine`'s shutdown report, which waited only for the device to go, could read `queues=1` in between. It now waits for the device's whole release, device and queue, before reading what the instance still holds; a handle nobody releases is still reported (#1263).

## [0.34.0] - 2026-11-02

### Added

- The `culling` debug source draws each copy of an instanced mesh (`InstancedMeshRenderer`, `InstancedSkinnedMeshRenderer`) in cyan and counts them as "not culled (instanced)": they are drawn every frame without being culled, which the overlay now shows rather than leaving them out.
- **Culling debug source:** `--debug=culling` draws each mesh's bounds coloured by what culling decided (drawn, outside the view, occluded, shadow only), with the counts in the overlay, and F9 freezes culling so you can fly out and see what the frozen view kept.
- **Physics and navigation debug sources.** `PhysicsDebugSource(world)` in `awake:scene:physics`, id `physics` (`--debug=physics`, `?debug=physics`), counts bodies by motion type, sensors and bodies not yet built on the debug panel, and draws every collider's wireframe coloured by motion type. `NavDebugSource` in `awake:navigation`, id `nav`, over a `NavGridTile` or a `StreamedNavGrid`, counts resident cells, walkable and blocked samples and agents with a route, and draws blocked-sample crosses, resident cell outlines and each agent's route, laid on the ground by a `NavGroundHeight`. Both write their lines through `DebugLines` with reused points, so a steady frame allocates nothing, and draw the same lines as `physicsDebugLines` and `navGridDebugLines`, which now share their writers. `awake:navigation` and `awake:scene:physics` now depend on `awake:core:diagnostics` (#1252).
- **A `sight` debug source for AI perception.** `PerceptionDebugSource(world, space)` in `awake:ai`, turned on with `--debug=sight` or `?debug=sight`, draws each perceiver's focus and peripheral cones, its hearing range, and a line to everything it remembers, red while it is in sight and grey once only remembered; its rows count the perceivers and what they see, remember and hear. It allocates nothing per frame and costs nothing while off (#1252).
- **Visualization toggles from the debug flag:** `--debug=bounds,grid,skeleton,wireframe,view-world-normals` (or `?debug=` on the web) turns on `WorldDebugSettings` toggles and shader views without adding the component in code (`DebugToggleIds`).

### Fixed

- **The physics debug overlay draws a corner-anchored heightfield where it collides.** `physicsDebugLines` and `PhysicsDebugSource` drew every heightfield footprint centred on its body, so a `GridOrigin.Corner` field showed half a field off; the footprint now follows the field's `origin` as the physics backend places it, and turns with the body's rotation.
- `WorldPartitionSystem` no longer allocates a `WorldCellCoord` for every cell around the observer each frame, nor an iterator over its active cells: a frame that loads and unloads nothing now allocates nothing in its scan, with the observer still or moving (#1250).

## [0.33.0] - 2026-11-02

### Added

- **Free motion options for the character controller.** `CharacterController.freeHalfHeight` (and `KinematicCharacterController.freeHalfHeight`) gives free motion a shorter capsule of the same radius, so a flyer fits under arches and low overhangs; the feet stay put, entering free motion shrinks it, and walking again grows it back once a headroom sweep finds room, staying short under a low ceiling until it walks out. `freeCollidesWithMoving = false` makes free motion sweep static geometry only, passing through every moving body (other characters' bodies, crates, moving platforms) while walls, floors and terrain still stop it. `groundHeightBelow(maxDistance)` returns the height of the first static surface straight below the character, one ray against static geometry, for an altimeter or a landing check. All are run-time state, not saved with the scene, and `CharacterConfig` is unchanged (#1239).
- **Free motion mode for the character controller.** `CharacterController.motionMode` switches a character between `CharacterMotionMode.Grounded` (walking, as before and the default) and `CharacterMotionMode.Free`, the primitive swimming, flying, no-clip-style spectating and similar movement build on: the intent's `moveX`/`moveY`/`moveZ` become a world velocity in units per second, gravity, ground snapping, step-up/down and the slope limit are off, the body is never turned, and the same capsule still collides with walls, floors, ceilings and terrain. Switching modes drops the fall speed; returning to walking finds the ground again. `CharacterController.lastContact` (a `CharacterContact` from `KinematicCharacterController.lastContact`) reports the last step's first contact normal as the sweep met it, before the slide, and whether anything lies below, so a game can bounce, damp or find the floor without becoming grounded. `freeMinY`/`freeMaxY` optionally bound free motion's height. The physics capability gains `KinematicCharacterController.moveFree`. Momentum, drag and any flight model stay with the game.
- **Diagnostics: debug source lines.** `DebugVisualizationSystem` takes a `DebugRegistry` and draws the lines of every debug source that is on in the same `drawDebugLines` call as its own toggles, so neither wipes out the other's lines; with no source on it draws what it did before. `DebugLineBuffer` holds a frame's lines and keeps them from frame to frame, so steady frames allocate nothing, and caps them at the renderer's line ceiling, counting what it drops. An editor drawing its own lines merges them in the same buffer (#1218).
- **Diagnostics: debug sources.** The new `com.awakekt.awake.core:diagnostics` module is the contract a game uses to show things about itself while it plays. A `DebugSource` (an `id`, a `title`, `rows(out: DebugRows)` and `lines(out: DebugLines)`) is a view of a probe's counters, and writes readings and world-space lines into sinks a host owns and reuses, so it allocates nothing per frame and depends only on `Vec3f` and `Color`. A `DebugRegistry` holds the sources a game has and turns on only the ids in its `enabled` set, so a source that is off is never called. `DebugFlags` reads those ids from `?debug=a,b` on the web or `--debug=a,b` on desktop. The hosts that draw sources (a line host and an overlay) and a world-partition source follow (#1218).
- **Diagnostics: an overlay for debug sources' rows.** `DebugRowBuffer` in `awake:core:diagnostics` lays out the title and rows of every debug source that is on in fixed slots and keeps what each slot shows between readings, so a number becomes text only when it changed and a steady reading allocates nothing. `DebugPanelSystem` in `awake:scene:canvas` shows those slots in a canvas panel ten times a second, pushing only the changed slots to their elements, and makes no panel while no source is on; `debugPanelPrefab` and `DebugPanelStyle` give the panel's prefab and its slot count, anchor, offsets and size. A scene app on the default infrastructure systems gets the panel when it registers a `DebugRegistry` service (#1218).
- **Diagnostics: a scene app's debug sources.** A scene app on the default infrastructure systems draws its debug sources' lines once it registers its `DebugRegistry` as an app service (`service(DebugRegistry::class, registry)`): `defaultInfrastructureSystems` hands that registry to the `DebugVisualizationSystem` it creates, with no change to its signature (#1218).
- **A world-partition debug source, and the debug tools guide.** `WorldPartitionSystem.probe` is a `WorldPartitionProbe` the system writes every update, with no allocation in steady frames: the observer and its cell, and each active cell's `WorldCellState` (`Reading` while its load is in flight, `Shown`, or `Leaving` once past the loading radius but inside the unloading one), with a count of each. `WorldPartitionDebugSource(probe)`, id `cells` (`--debug=cells`, `?debug=cells`), shows the observer's cell and the three counts on the debug panel and draws each active cell's outline coloured by its state, with the loading and unloading radius circles, around the observer; it reuses its points and colours, so drawing allocates nothing. Both are in `awake:world`, which now depends on `awake:core:diagnostics`. The new "Debug tools" guide covers probes and sources, writing one, turning sources on with `--debug=a,b` or `?debug=a,b`, `service(DebugRegistry::class, registry)`, the panel and the lines, and the zero cost of a source that is off (#1218).
- **Physics: a raycast can skip one body, and the character's rays can look past the static layer.** `PhysicsWorld.raycast` has an overload taking `ignore: BodyHandle?`, skipped inside the query on every Jolt backend as `shapeCast` already does, so a ray cast from inside a body of the caller's own reports the nearest other body. `KinematicCharacterController.staticLayer` (also on the scene wrapper and `CharacterController`) names the layer its rays look for static ground on: the push-out guard, `liftOutOf` and `groundHeightBelow`. It defaults to `CollisionLayers.World`, as before; a game with static ground on its own layer sets that layer, and `null` looks at every layer while seeing through the character's own body (#1241).

### Fixed

- **Physics (web): a heightfield keeps the layer it was created on.** The wasm Jolt backend put every heightfield body on the world layer whatever layer the caller asked for, so on the web a query restricted to a game's own static layer never saw its terrain, and one restricted to the world layer saw terrain it shouldn't have (#1241).

## [0.32.0] - 2026-11-02

### Added

- **Distance-based animation update rate.** `AnimationSystem` now takes an optional `AnimationUpdateRate` so a consuming app can pose far skinned models less often: within a near distance they pose every frame as before, beyond a far distance their joint palette is held for an authored interval, easing linearly between. The clip's clock keeps advancing, so playback timing is unchanged, and `AnimationUpdateRate.EveryFrame` (the default) preserves current behavior. The renderer records each drawn model's camera distance for it, so the throttle needs no camera of its own. Cuts the per-frame `jointPalette` cost for a distant crowd of skinned characters (#1223).
- **Texture cook step.** The new `awake:asset:texture-cook` tool (`cookTextures`) compresses a project's PNG and JPEG textures to KTX2 with libktx, through LWJGL: ETC1S for colour, UASTC with Zstandard for normal maps and data, with mips filtered in linear light (renormalised for normal maps), and ASTC 4x4 and ETC2 files for mobile. `awake:asset:texture-ktx` adds `ProjectTextureSettings`, the project's `awake.textures.json`: defaults, per-texture overrides and opt-outs (#1211).
- **Loading KTX2 textures.** The new `awake:asset:texture-ktx-loader` module turns a KTX2 file into what a device uploads: `GpuDevice.createKtx2Material` takes the best block format the device samples (BC7, ETC2, ASTC or BC3), uploads the cook's ASTC and ETC2 files as they are, and falls back to RGBA8. On desktop, `LibKtxBasisTranscoder` transcodes Basis Universal with libktx; the module's LWJGL BOM keeps every LWJGL module an app has on one version. The texture cook now stores rows bottom first, as every Awake texture is, and `Ktx2Texture.bottomRowFirst` reads it back (#1211).
- **Cooked textures on a played project's models.** A glTF model's image that ships cooked to KTX2 beside it loads from the Basis Universal file on desktop and web, transcoded to the device's block format when its material is made, or decoded to RGBA8 where the device takes none. `GltfAssetResolver.setImageDecoder` takes a decoder tried before the image, `CookedTextureLoader` adds `withCookedImages()` and `decode(bytes)`, and `GpuImageSource.compressed(formats)` lets a source pick its block format at upload (#1211).
- **Compressed textures on Android, verified.** A device test draws the cook's ASTC 4x4 and ETC2 files on Android Vulkan, loaded as they are with no transcoder, and compares them with the source pattern in RGBA8: the mobile half of #1211, and the first place ETC2 and ASTC are drawn, since lavapipe has neither.
- **Texture compression, measured.** The texture cook's `textureSizeReport` task prints what cooking saves: gzipped download sizes against the source and a lossless PNG, GPU memory in RGBA8 and in block formats, and PSNR. On the engine showcase's colour textures, the Basis Universal files download 8.1x smaller than lossless PNG (5.6x than the shipped files) and take a quarter of RGBA8's GPU memory (#1211).
- **Cooked textures in a played project.** A sprite or tilemap texture whose image ships cooked to KTX2 beside it loads from the cooked file: the mobile ASTC or ETC2 file on a device that samples it, else the Basis Universal file transcoded to the device's block format, or decoded to RGBA8 where it takes none. `CookedTextureLoader` (`awake:asset:texture-ktx-loader`) does the lookup, `AssetSourceTextureResolver` takes it as a loader tried before the image, and `createImageMaterial` uploads a `GpuImageSource` that is already block-compressed as it is (#1211).
- **Compressed textures on Vulkan.** The Vulkan backend answers `GpuCompressedTextures`: a BC1, BC3, BC7, ETC2 or ASTC 4x4 image is uploaded as it is, with its mips, and bound as a material's base colour, so `createKtx2Material` keeps the texture compressed in GPU memory. The formats are the families the device enables (`textureCompressionBC`, `ETC2`, `ASTC_LDR`); on desktop Vulkan, Android and MoltenVK alike. A block format is sampled as UNORM, as RGBA8 is, since Awake's shaders decode sRGB themselves (#1211).
- **KTX2 textures in the browser.** `BasisWasmTranscoder` transcodes Basis Universal KTX2 textures in the browser with Basis Universal's own prebuilt WebAssembly transcoder (release v2_50, Apache-2.0), which `awake:asset:texture-ktx-loader` ships unchanged and loads only when the first KTX2 texture does. With WebGPU's texture-compression features it feeds `createKtx2Material` BC7, ETC2 or ASTC, and RGBA8 otherwise (#1211).
- **Compressed textures on WebGPU.** The WebGPU backend answers `GpuCompressedTextures` as Vulkan does: it requests `texture-compression-bc`, `-etc2` and `-astc` wherever the adapter offers them, uploads a block-compressed image as it is with its mips, and binds it as a material's base colour. An image whose base size isn't whole 4 x 4 blocks, which WebGPU refuses, is decoded to RGBA8 instead (#1211).
- **KTX2 texture containers.** The new `awake:asset:texture-ktx` module reads KTX2 files in pure Kotlin on every target: mip levels, Basis Universal (ETC1S, UASTC) or GPU block encoding, supercompression and colour space, with `Ktx2FormatException` for a malformed file. `render:contract` adds `CompressedTextureFormat`, `CompressedTextureImage` and the optional `GpuCompressedTextures` capability, through which a backend will take textures that stay compressed in GPU memory (#1211).

### Changed

- **Canvas sync runs once per change, not three times per frame.** `SceneCanvas` and the runtime input and action systems now call `World.syncActiveCanvasElements()`, which reconciles the canvas only when a component, an element or an element's visibility changed, and leaves elements inside hidden windows alone until they show again; `syncCanvasElements()` still reconciles every element. `ComponentStore.revision` counts a store's adds, replaces and removes. (#1222)
- **Per-frame UI staging and index-byte allocation reuse their buffers instead of churning them.** The 2D coalescer (`render:passes2d`) now takes an optional renderer-owned `DynamicRunArrayPool` and stages a UI run whose contents change every frame into reused ping-pong `FloatArray`/`IntArray` buffers rather than allocating a fresh pair per run per frame -- a steady full-HUD-like scene with 22 moving meshes dropped from ~700 KB/frame of staging garbage to ~2 KB/frame on a desktop `ThreadMXBean` probe. The pool's generation flip guarantees a changing run is still handed a different array instance than last frame, so both backends' `DynamicMesh` identity-skip keeps re-uploading it correctly while an unchanged run still skips through `RetainedDrawRunCache`; retained runs keep their own immutable arrays and never pass through the pool. `IntArray.toByteArrayLE(into)` adds an in-place variant (`core:geometry`) and the Vulkan `ui.DynamicMesh` keeps one reused index-byte buffer per frame slot instead of allocating a `ByteArray` per upload. `UniformWriter.reset()` (`render:contract`) lets a caller keep one writer per layout and refill it each draw. All additions are additive and binary-compatible (#1224).
- **UI dynamic meshes upload through one-copy linear-memory staging on the web.** The WebGPU backend's `ui.DynamicMesh` staged its vertex and index data with `ArrayBuffer.setFloats`/`setInts`, which on the web crossed into JS once per value; a busy UI frame spent most of its `DynamicMesh.update` time there. It now takes the same `fastArrayBufferOf` + `writeBufferData` path textures, meshes and instance buffers have used since 0.17.0: the floats are stored into wasm linear memory and copied out in a single call. The uploaded bytes, the retained-run upload skip and buffer growth are unchanged, and the desktop path still stages in one bulk copy (#1221).

### Fixed

- Stop a character's push out of an overlap short of static ground, so a capsule pressed against a mesh, a wall or other characters is no longer pushed through a heightfield and left under the terrain.
- Put a character found under the scene's terrain back on top of it: `KinematicCharacterController.liftOutOf(TerrainCollider)`, which `CharacterControllerSystem` runs for every character not standing on the terrain. A heightfield is solid only from above, so a capsule under it used to stay there.
- Give the Jolt browser tests a 120 s mocha timeout, so the character crowd soak from #1210, which takes about 19 s against JoltPhysics.js, no longer fails the Web job.
- **Speed-matched locomotion playback.** `locomotion_animation` gains optional `walkReferenceSpeed` and `runReferenceSpeed` — the ground speed its walk or run cycle was authored for. When set, `LocomotionAnimationSystem` scales that clip's playback by the mover's smoothed ground speed over the reference, so the stride matches the distance covered and the feet plant instead of sliding; a mover whose speed differs from the clip's authored cadence no longer foot-skates. Left unset (the default), clips play at their authored rate, as before (#1226).
- **A teleport no longer reads as running.** `locomotion_animation` measures ground speed from the entity's world position, so a single frame's jump — a character-controller reconcile, a respawn, a networked entity's leash home — used to spike the smoothed speed and switch the clip to a run (and, under speed-matched playback, race it) for the fraction of a second the smoothing took to bleed the spike off. One frame's move faster than any stride is now treated as a teleport and left out of that speed, so a jump in position keeps whatever clip was playing instead of flapping into a run (#1226).

## [0.31.0] - 2026-11-01

### Added

- **One release workflow for every repository.** `.github/workflows/release-reusable.yml` runs the `release-cut` plugin's two-step release for any Gradle repository: a dispatch cuts the release and opens the `chore(release): cut <tag>` PR, and merging it tags the squash commit by its full SHA. It takes `channel`, `bump`, `runs-on` (JSON labels, for self-hosted runners), `java-version`, `version-key`, `version-file`, `sync-version-files`, `gradle-args`, `milestone` and `dry-run`, refuses while another cut is open, and explains a missing or under-scoped `RELEASE_TOKEN` (Contents, Pull requests and Workflows) without printing it. Core's own Release workflow now calls it; `docs/templates/release.yml` is the caller to copy, and `docs/release-process.md` shows how to adopt it.
- **`releaseCut` serves a repository that keeps its version in files.** A missing `CHANGELOG.md` is created, and one without `## [Unreleased]` gets the section. Optional properties, all off by default: `-Prelease.versionKey=<key>` (in `-Prelease.versionFile`, default `gradle.properties`) counts on from that version instead of the newest tag and writes the new one back; `-Prelease.syncVersionFiles=<a,b>` also rewrites each listed file's first JSON `"version"` member or `version =` line, e.g. `awake.project.json`; `-Prelease.tag=false` commits without tagging, for a workflow that tags the squash commit after review; and `-Prelease.git=false` only edits files. With none of them a cut behaves as before.
- Add frosted-glass canvas elements: `CanvasStyle.backdrop` (`CanvasBackdrop`: `blur`, `tint`, `saturation`, `fallback`, also `canvas_element.style.backdrop` in a scene document) blurs whatever is drawn beneath the element, the 3D scene included, in its corner-radius shape on Vulkan and WebGPU, sharing one blur between panels that do not overlap; where blur does not run, or the host provides `LocalCanvasBackdropBlur` false, it draws `fallback` with no extra pass.
- **Levels of detail at run time, decided per entity.** A glTF model cooked with `MSFT_lod` (or with `_LOD1`-named levels) now draws them: its `mesh_renderer` gets an `LodGroup` that switches it by screen coverage, keeping its material, so copies at one level still fold into instanced draws. A skinned character's parts get levels too and switch together. Each level shares its full mesh's GPU vertex buffer through the new `GpuDevice.createMeshSharingVertices`. `LodGroup` gains a `LodPolicy` (`forcedLevel`, `minLevel`/`maxLevel`, `bias`, `shadowLevelOffset`), `follow` so one model switches with another, `minScreenCoverage`, and shadows can cast with a coarser level. `SceneLod.quality` is the host's global LOD bias. Each is read every frame. The selection logic is the new scene-free `awake:core:lod` module. In the render parity tests, eight copies of a model at increasing distances hand Vulkan and WebGPU 15,827 of 36,864 triangles and look the same as at full detail (#1185).
- Add a render scale for the 3D scene: `Renderer.renderScale` (in `(0, 1]`, default 1) and a `renderScale` provider on new `launchWebGpuGame` overloads, read before every frame. Below 1 the WebGPU backend renders the scene, its depth and its post-processing into a smaller target and upscales it bilinearly to the canvas before the UI draws at the full device pixel ratio, so text stays sharp; at 1 the frame is unchanged, with no extra target or pass. `Renderer.surfaceWidth`/`surfaceHeight` report the scene target, and the new `Renderer.outputWidth`/`outputHeight` the presented surface that viewports and picking are measured in. `RenderScale` sizes a scene target for a scale. The Vulkan backend does not implement the scale yet and keeps 1.

### Changed

- **Shader-effect textures upload to the GPU without a readback on the web.** `loadShaderEffects` decodes a `shader_effect`'s images with `decodeImage` into the new `ShaderEffectAssets.images`, and the effect's content feature binds them through the new `ContentFeature.images`. WebGPU in a browser copies them with `copyExternalImageToTexture` and draws their mips on the GPU; Vulkan and wgpu-native upload their CPU pixels as before (#1184).
  - New API, all additive: `ContentFeature.images`; `CompiledShaderDocument.contentFeature(inputs, textures, images, name)`; and `ShaderEffectAssets.images`, `imagesOf` and `hasImage`. Each comes with a constructor or overload that takes it, and the old ones are kept.
  - Behaviour change for hosts: a scene's loaded shader effects hold their images in `ShaderEffectAssets.images`, not `textures`. A host's own `textures` still draw, but an image for the same path is taken first.
- **The engine's own texture loaders upload to the GPU without a readback on the web.** glTF models (base colour and every PBR map), scene sprite sheets and tilemap atlases that `AssetSourceTextureResolver` loads, and particle sprites now decode with `decodeImage` (`awake:core:image`), which a browser keeps as an `ImageBitmap`. Their materials are made with `createImageMaterial`, so WebGPU copies the images on the GPU and every other renderer uploads their CPU pixels as before (#1184).
  - On headless Chromium, making a glTF material with two 1024×1024 maps now holds the main thread for about 6–7 ms, where the CPU path took about 390–450 ms.
  - New API, all additive:
    - `DecodedImage`, `decodeImage` and `Bitmap.asDecodedImage`;
    - `PbrImageSet`, plus `asGpuImageSource` for a `DecodedImage` or a single-layer `TextureAsset`;
    - `SceneTextureLoad.Loaded(source)` and `SceneAssetLibrary.textureImage`;
    - image-taking constructors on `SpriteRenderBatch`, `TilemapRenderBatch` and `ParticleContentSystem`;
    - `loadParticleImages`, `CoreSceneContent.ParticleImages` and `GltfAssetResolver.createMaterial(renderer, name)`.
  - Behaviour change for hosts: a project's loaded content now holds particle sprites under `ParticleImages`. A host's own `ParticleSprites` still works, but an emitter takes an image from `ParticleImages` first.
  - Changed since 0.30.0, in API that has not been released: `createImageMaterial` and `GpuImageUpload.createMaterial` take a `PbrImageSet`, and `BrowserImage.asGpuImageSource()` (`awake:backend:webgpu`) is replaced by `DecodedImage.asGpuImageSource()`.
- **Textures on the web can go straight from the browser's decode to the GPU.** `decodeBrowserImage` (`awake:core:image`, wasm) keeps the browser's decoded `ImageBitmap` and reads nothing back. `GpuDevice.createImageMaterial` uploads one through the new optional `GpuImageUpload` capability: WebGPU in a browser copies it with `copyExternalImageToTexture` and draws `Linear` mips on the GPU, so no pixel crosses into wasm (#1184). Any other device, or a browser without the API, reads the pixels on the CPU as before. A mipmapped 1024×1024 texture now holds headless Chromium's main thread for about 16–19 ms, decode and upload together, where decoding with `createBitmap` and uploading a `TextureAsset` took about 240 ms on the same machine. Orientation, straight alpha, colour and the `RGBA8Unorm` format are unchanged, and mips are within rounding of the CPU chain. WebGPU textures are now created with `CopySrc` usage, so they can be read back.

## [0.30.0] - 2026-10-31

### Added

- Add movable canvas windows: a `moveHandle` canvas input (`CanvasInput.moveHandle` / `moveStrip`, `canvas_input.moveHandle` / `moveStrip`, `CanvasElementScope.moveHandle`) moves its root window by the pointer's travel past the drag threshold, with mouse or one finger, keeps a strip of it on the canvas through resizes, brings a pressed window to the front (`CanvasElement.bringToFront`), and reports the new offset once through `CanvasElement.moved` for a host to save.
- **Cook-time mesh LOD.** The new `awake:asset:mesh-lod` module simplifies meshes with an attribute-aware quadric simplifier that keeps UVs, normals, tangents, vertex colours, skin joints and weights, and doesn't tear seams or borders, and writes 50%, 25% and 10% levels (configurable) into a glTF asset as `MSFT_lod` with screen-coverage hints. Assets that already carry `MSFT_lod` or `_LOD1`-named levels are kept as authored. A project's `awake.lod.json` sets the defaults, per-asset and per-mesh ratios or opt-outs, and per-joint importance so the vertices a skinned mesh's named joints move (a face, hands) keep their detail longest, and `./gradlew :awake:asset:mesh-optimizer:cookLods` cooks a project's models. `GltfParser.parseMeshPrimitives` reads every primitive of a GLB or `.gltf` (#1185).
- **Find out why draws don't fold into instances.** With `RenderDiagnostics.drawStatsEnabled` on, or the scene runtime's perf stats (F2), `RenderDiagnostics.drawStats` holds a `SceneDrawStats` for the last planned frame: the draws handed to the main, shadow (per cascade and point face) and mask passes, the instanced draws folding made, and the main-pass draws that stayed on their own counted by `InstanceFoldMiss` reason (single copy, blended, masked, vertex format, cull mode, distinct material, distinct uniforms, skinned not instanced). `ScenePassCompiler.compile` gains an overload that fills one. Off by default, it costs nothing while off.

### Fixed

- **A shrunk release of an app on `awake:project` builds and finds its crypto provider again.** Since content bundle encryption (#1153), `awake:project` uses cryptography-kotlin, whose JDK provider refers to BouncyCastle for when an app ships it. Against Core 0.29.0, a release that shrinks with ProGuard (desktop) or R8 (Android) fails with unresolved `org.bouncycastle` references, and once those are silenced, an obfuscated release finds no crypto provider at run time when it decrypts a bundle or checks a plugin signature. `awake:project` and `awake:plugin-archive` now ship consumer keep rules for both. On 0.29.0, add the same lines to the app's own `proguard-rules.pro`:

  ```
  -dontwarn org.bouncycastle.**
  -keep interface dev.whyoleg.cryptography.CryptographyProviderContainer
  -keep class * implements dev.whyoleg.cryptography.CryptographyProviderContainer { <init>(); }
  ```
- **Texture decode on the web no longer reads pixels one JS call at a time.** The wasm `createBitmap` read `getImageData` back one byte per JS call (four per pixel) and drew each image on a new `<canvas>`, which held the browser's main thread while textures streamed in (#1184). The encoded bytes and the decoded pixels now cross between wasm and JS through linear memory in one call each way, and every decode reuses one `willReadFrequently` 2D context (an `OffscreenCanvas` where there is one), so the readback stays on the CPU instead of a GPU readback per texture. A 1024×1024 decode holds headless Chromium's main thread for about 19 ms instead of 70–88 ms. Pixels, packing and orientation are unchanged. The browser now decodes without colour-space conversion, as the desktop decode does, so an image with an embedded colour profile or gamma keeps its stored values.
- **Copies of a back-culled mesh fold into one instanced draw in a scene.** The scene planner asked the backend whether it could instance a format only for unculled copies, so copies of a single-sided (`cull_mode: Back`) prop drew one by one in every pass although both backends build a back-culled instanced pipeline for them. In a town of glTF models, eight copies each of four models now take 11 main-pass and 33 shadow draws instead of 18 and 54. Skinned characters still draw one each; `SceneDrawStats` reports them as `SkinnedNotInstanced`.

## [0.29.0] - 2026-10-31

### Added

- Add canvas-space particle emitters (`CanvasParticles`, `CanvasBurstPool`, and `SceneCanvasParticles` / `canvas_particles`) backed by `awake:core:particles`'s `ParticleSimulation` (stepping, `emit`, `spawn` and the `ParticleDeathListener` / `ParticleSpawnRate` hooks allocate nothing per frame; drawing draws a texture per particle), along with `DrawScope.drawTexture`, `DrawScope.unclipped`, and contiguous textured quad coalescing in `DrawRunCoalescer`.
- **Shared `ParticleSimulation` (`com.awakekt.awake.core:particles`) and `ParticleEmitter.emit(count)`.** Extracted a pure structure-of-arrays `ParticleSimulation` pool (`step`, `emit(count)`, `spawn`, `isAlive`, `clearSlot`, `reset`), `ParticleSpawnShape` (`Point`, `RingXZ`, `RingXY`, `Box`, `RectEdge`), `ParticlePlane` (`XZ`, `XY`), `ParticleAlphaRamp`, `ParticleBurstSchedule`, `ParticleSpinRange`, and the `ParticleDeathListener` and `ParticleGroundHeight` hooks into `:awake:core:particles` depending only on `:awake:core:math`, with zero steady-state or burst heap allocations. `:awake:particles` delegates its simulation storage and stepping to `ParticleSimulation` while preserving every 0.28 public signature and fixed-seed 3D RNG determinism, and exposes `ParticleEmitter.emit(count)`, `droppedParticleCount` and `random` (#1103).
- **2D particle emitters that sort with sprites.** `awake:particles` gains `ParticleEmitter2D`, `Particle2DSystem` and `BurstEmitter2DPool`, the 2D counterparts of the 3D emitter, on the same `ParticleSimulation` in the `XY` plane. Their `onParticleDeath` (`ParticleDeathListener`) and `dynamicSpawnRate` (`ParticleSpawnRate`) hooks are `fun interface`s, and a pooled burst copies a template emitter, so stepping, the hooks and `spawn` allocate nothing per frame; drawing still builds one sprite draw per live particle, as a sprite does. `awake:scene:scene2d` binds the emitter as `particle_emitter_2d` (`SceneParticleEmitter2D`), places it by `Transform` (`Transform2DPlacement`), builds validated burst templates with `toBurstTemplate()`, and `collectSpriteDraws()` draws its quads alongside sprites and tilemaps by `sortingLayer` and `sortOrder`, alpha-blended or additive. `spriteScenePipeline(buildAdditive = true)` builds the additive companion; the default stays alpha-only.
- Add a `maxPixelRatio` provider to `launchWebGpuGame` and `runBrowserCanvas` (new overloads; the existing signatures are unchanged) that caps the browser canvas's buffer at that many pixels per CSS pixel. It is read on every resize and before every frame, so a game can expose it as a graphics setting; the UI density follows the capped ratio so layout keeps its size, pointers map onto the capped buffer, and `null` (the default) is pixel-identical to before. This first cut scales the whole swapchain, UI included.

### Changed

- **`ParticleEmitter.forEachLiveParticle` passes scratch vectors.** The `position` and `velocity` it hands to the action are copies refilled for each particle, so writing through them no longer moves the particle. Copy what you keep, and use `spawn` or `emit` to add particles (#1103).

### Fixed

- **Played projects draw sprites and tilemaps.** `ProjectRenderPlan`, which `awake render` and a game built on a project draw with, had no pipeline for the sprite batch's `PositionUv` quads, so the renderer dropped every sprite, tilemap and 2D particle draw. It now builds `spriteScenePipeline(buildAdditive = true)`.
- **Unlit draws keep their texel under distance fog.** `depthFogContentFeature` blends fog over every pixel the scene depth holds, after the geometry, so it also painted over `PbrMaterial.unlit` draws, which promise to skip fog. With a pale fog an unlit skin came out a few levels brighter than its texture, most on its darker channels. A draw can now be exempt from the frame's coverings (`GpuDrawRequest.exemptFromCoverings`), and the scene sets it for every unlit material, static or skinned. Exempt opaque draws mark their pixels in a reserved mask layer (`COVERING_EXEMPT_MASK_LAYER`), and the fog leaves the pixels whose nearest surface they are as drawn. Paint order is unchanged: lit and transparent draws are fogged as before. A plan with depth fog gets the mask pass, built from its scene-depth shaders when it names no `maskShaderSet` (`RenderPlan.maskShadersFor`).

## [0.28.1] - 2026-10-30

### Fixed

- Reading a canvas element component with `get(type)`, and the scene canvas syncing its elements each frame, allocate nothing again on the JVM and Android: the types `get` and `remove` compare against are made once instead of a new class reference per read, which had turned a HUD's steady frame into per-frame garbage since 0.28.0.

## [0.28.0] - 2026-10-30

### Added

- Canvas gradient styles can save and draw an optional `middle` colour at 50%, including themed and state styles, through the shared multi-colour background brush; existing two-colour styles are unchanged.
- Canvas camera Views can clear to transparent and composite over translucent or gradient panels,
  with rounded, circular, pill or cut-corner picture masks and existing ancestor clips. Focused
  `canvas_view` settings persist through scene export; the opaque default is retained.
- App error routing: Core now catches failures from engine start-up, `projectRoute` loads, scene switches, `AppCoroutineScope` coroutines and frame-loop systems and hands each once to an `AppErrorHandler` service the app registers, with its source, cause and, where it makes sense, a retry; a system that throws is skipped instead of ending the frame, and with no handler registered behaviour is unchanged (#1138).
- Let `CanvasStateStyle` (`hovered`, `pressed`, and `disabled`) override `shadow` and centre `scale` alongside `alpha` and paint without affecting layout or hit-testing, and interpolate between states over `CanvasStyle.transitionSeconds` or `CanvasControlTheme.transitionSeconds` across CPU, Vulkan, and WebGPU (#1114).
- Subtree-scoped `CanvasScaler` (`CanvasScaleScope.Subtree` and `CanvasItem.scaler`) so a `canvas_scaler` can scale only its own node and descendants — including snapped `WholeStep`/`HalfStep` pixel-art subtrees — while sibling subtrees keep the canvas's scale (#1034).
- Wrap Chinese, Japanese, Korean, and mixed Latin+CJK paragraphs without spaces using a zero-allocation UAX #14 line-breaking subset (`LineBreaks`) with kinsoku punctuation rules, grapheme-cluster fallback for overlong unbreakable words/URLs, `TextStyle.wordBreak` (`WordBreak.Normal` and `WordBreak.KeepAll` for Korean), and matching `WordBoundaries` word navigation (`TextEditAction.WordLeft`/`WordRight` and double-click word selection in `BasicTextField`) (#1066).
- Content bundles can be encrypted: `ContentBundleWriter(encryption = BundleEncryptionKey(...))` seals each distinct member with AES-256-GCM under an HKDF-derived key and nonce (bundle format 2, project index format 4). Bundles stay byte-identical for the same key and range reads still authenticate one member. `IndexedAssetSource` takes the key through a `BundleKeyProvider` and keeps only sealed bytes in its `ContentCache`. See the Encrypted content guide and D42. A `ContentCache` of your own must prune by `ProjectIndex.cacheKeyOf`, not by an entry's `sha256`.
- Add the `generateContentBundles` task to `com.awakekt.awake.plugin.project-content` (running `com.awakekt.awake:project`'s writer in an isolated Gradle worker with CLI-identical output; it prunes unlisted bundles only in an output folder inside the build unless `projectContent.pruneStaleBundles` says otherwise, and `awake bundle` prunes with `--prune`), split multi-bundle groups on content-defined hash boundaries so adding a file typically changes one or two bundles rather than every later one, and trust a SHA-256-verified bundle's table of contents for members read without a content cache instead of rehashing each member slice (#1038). The first publish after upgrading re-splits existing multi-bundle groups at the new boundaries, so those bundles are uploaded and downloaded once more.
- **Launch origin and primary input.** `LaunchEnvironment` reports what the host knows about itself, read once at launch: on the web, the page's `LaunchOrigin` (scheme, host and port, `null` for `file:` and other opaque origins), so a game can derive its default server or content address without `js()` interop; and a `PrimaryInput`, `Touch` or `Pointer`, from `matchMedia('(pointer: coarse)')` on the web, the touchscreen system feature on Android, `Touch` on iOS and `Pointer` on desktop. The origin is `null` off the web. Both are documented as hints, not security boundaries (#1139).
- **Launch parameters and host actions on every platform.** `LaunchParameters` reads what a game was launched with, the page URL query on the web, `--key=value` and bare `--flag` arguments on desktop, an Android launch `Intent`'s data query and extras, and the launch URL's query on iOS, keeping repeated keys as a list of values and bare flags, with one set of parsing rules in common code. `HostActions` is a separate service: `openUrl` for `http`, `https` and `mailto` links on web, desktop (headless-safe), Android and iOS, and `pageReload`, which is `null` everywhere but the web so a game checks for it instead of calling a no-op. Launch parameters are documented as untrusted input (#1139).
- **A default content cache per platform.** `platformContentCache(namespace)` answers the `ContentCache` to pass to `IndexedAssetSource.open`, so a second run reads unchanged files instead of downloading them: `IndexedDbContentCache` in a browser, and a `FileSystemContentCache` in `<namespace>/awake-content` under the user's cache folder on desktop (`$XDG_CACHE_HOME` or `~/.cache` on Linux, `~/Library/Caches` on macOS, `%LOCALAPPDATA%` on Windows) and the app's `Library/Caches` on iOS. Android code passes the app's `Context.cacheDir` with `platformContentCache(namespace, cacheDir)`, since `awake:project` reaches no `Context`; the one-argument call answers null there. The caller names the cache: `namespace` is one folder name (letters, digits, `.`, `_`, `-`), checked before any storage is touched. Storage the platform blocks or fills still falls back to the network, and a cache folder that can't be created gives null, which means no cache. The Protected content guide shows the setup (#1140).
- **Loading progress through wrapped content sources.** `PrefetchableAssetSource` is the contract a content source implements to fetch files ahead of their reads and count the bytes: `IndexedAssetSource` implements it, and `LockVerifiedAssetSource` passes it on to the source it wraps, so a project loaded through `verifiedByAssetsLock()` reports scene-switch and `loadProject` progress in steps instead of jumping from 0 to 1, with every asset still checked against the lock as it's read. A wrapper over a source that can't prefetch still reports 0 and then 1 (#1137).
- A project can declare a public sign-in set in `projectContent` (`publicScenes`, each with every file it names, and `publicFiles` globs): `generateProjectIndex` then writes a public index next to the protected one, each file in exactly one, and `generateContentBundles` bundles each set into its own folder. `LayeredAssetSource` serves the public set before sign-in and the protected source the app attaches after it, which wins for files both have, with one fetch per read and each layer's SHA-256 checks intact; it prefetches through both layers, so scene-switch progress counts their bytes. A `SceneSwitch` to a protected scene before the source is attached reports `SceneSwitchState.WaitingForContent` and loads once it arrives, through the new `GatedAssetSource` contract, which `LockVerifiedAssetSource` forwards.
- **Generated component registries across every scene module.** `scene:controls`, `scene:audio`, `scene:physics`, `scene:character`, `scene:navigation`, `scene:worldstream`, `scene:blueprint`, and `scene:ai` now apply `com.awakekt.awake.plugin.scene-components`, generating `ControlsSceneComponents`, `AudioSceneComponents`, `PhysicsSceneComponents`, `CharacterSceneComponents`, `NavigationSceneComponents`, `WorldstreamSceneComponents`, `BlueprintSceneComponents`, and `AiSceneComponents` alongside compile-time missing-binding checks, field-copied `@SceneBinding` implementations (`MovementControlBinding`, `BlueprintBinding`, `PatrolBinding`, `PerceiverBinding`, `PerceivableBinding`, `BehaviorTreeBinding`, `StateMachineBinding`), and module-backed `SceneCapability.components` lists.
- A played project's scene switch can now be watched: the `SceneSwitchStatus` service exposes a `StateFlow` that goes from loading (with progress in content bytes) to ready once the new scene has had its first frame, or to failed with the scene's path and the cause, and `loadProject` takes an optional `onProgress` callback, so a game can draw its own loading curtain or error message.
- Add `pbr_material.unlit` (`PbrMaterial.unlit` / `ScenePbrMaterial.unlit`) so `textured`, `instanced_textured`, `skinned`, and `skinned_textured` meshes output `baseColor * texture * vertexColor` as stored without lighting or tone mapping, and make `skinned`, `skinned_textured`, `skinned_instanced`, and `instanced` shaders follow `light.ambient` when set with their `0.35` fallback when unset (#1044).
- **A game and its project share one `Strings`.** Every `loadProject` overload takes an optional `strings`, placed before `physicsWorld` so a trailing physics lambda still binds to it: a game that made its own `Strings` before the project loaded, for a connection screen's text, passes it, and the project's `strings/` tables are added to it at `StringLayer.Game` instead of loading into a second instance. `LoadedProject.strings` is then that same instance, the game's chosen locale is kept, one `setLocale` changes the game's text and the project's together, and the project's keys win over the game's within a locale. The tables are added only once the rest of the project has loaded, so a failed load leaves the game's `Strings` as it was. Without `strings`, loading is unchanged. The previous `loadProject` signatures stay, hidden, for binary compatibility. The Localization guide covers it (#1141).
- Support tabular and proportional digit spacing (`TextStyle.numerals = FontNumerals.Tabular` / `FontNumerals.Proportional`) via OpenType `GSUB` `SingleSubst` (`tnum`/`pnum`), including built-in Roboto outlines, loaded fonts (`UiFonts.load`), `WeightedUiFont`, `FallbackUiFont`, and `:awake:ui:canvas` / `:awake:scene:canvas` `numerals` JSON round-tripping (#1023).
- Text outlines and shadows draw from the font's distance field in one draw a glyph (#1061): a thick outline stays round with no gaps between stamps, a `TextShadow` (and a `canvas_element` `textShadow`) can take a `blur` for a soft shadow or a glow, and outlined, shadowed text costs one quad a glyph on Vulkan, WebGPU and the CPU snapshot raster. The built-in Roboto faces and fonts from `UiFonts.load` carry a coarse effect field beside their atlas for it; other fonts stamp as before.
- Add the multi-band text proof specimen in both dark-on-light and light-on-dark polarities at 1x and 1.5x display density (`TextProofSpecimenTest`), complete the Black 1x light-on-dark glyph specimen baseline (`GlyphSpecimenBaselineTest`), and hold every specimen band's ink weight and polarity balance against Linux Chromium (`#1064`).
- Text in the 3D world (#1062). Name plates (canvas followers scaled by distance) are laid out again at their final on-screen size, rounded to 16 sizes per doubling with hysteresis, land on whole device pixels while they move slowly, and fade without a layer that cuts their ink; planning a hundred of them allocates nothing per frame. New `awake:worldtext` capability and `world_text` scene component (`awake:scene:worldtext`): text laid out once and drawn as distance-field quads in the scene pass, edge width from screen-space derivatives, optional billboard mode, depth tested and sorted with other transparent draws, on Vulkan and WebGPU through `worldTextScenePipeline()`, which `ProjectRenderPlan` now includes. Adds `VertexFormat.PositionUvColor`.

### Changed

- **`SpatialGrid` moves to `com.awakekt.awake.core:spatial` (`com.awakekt.awake.core.spatial`), with `BoundedVolume` in `com.awakekt.awake.core:math`.** `SpatialGrid` and `DEFAULT_SPATIAL_CELL_SIZE` now live in `:awake:core:spatial`, depending only on `:awake:core:math`, so spatial AABB, range, frustum and volume queries can be used without the scene or render modules. `BoundedVolume` in `:awake:core:math` (`ShadowCasterVolume` implements it) backs a general `SpatialGrid.queryVolume(volume, out)`. `:awake:scene:scene3d` keeps `SpatialIndex` and `SpatialIndexSystem`, and keeps `com.awakekt.awake.scene.rendering.spatial.SpatialGrid` and `DEFAULT_SPATIAL_CELL_SIZE` as deprecated forwards to the core grid, with every 0.27 member and JVM signature, so code compiled against 0.27 keeps linking; they stay for binary compatibility until 1.0. `SpatialIndex.grid` keeps its 0.27 type, exposes the core grid as `grid.core`, and a new `SpatialIndex(coreGrid)` constructor builds one over a core grid (#1025).

### Fixed

- Preserve antialiased outlines on rounded multi-colour gradient backgrounds through the shared cached mesh path on CPU, Vulkan and WebGPU.
- Blended 3D draws on Vulkan and WebGPU now accumulate destination alpha as source-over coverage
  (`ONE` / `ONE_MINUS_SRC_ALPHA`) instead of squaring it, so a translucent mesh, particle or glow
  drawn into an offscreen render target that is later sampled (a camera View, render-to-texture,
  a readback) leaves premultiplied coverage. Colour is unchanged, and on-screen targets presented
  with an opaque alpha mode look the same.
- Keep moving, scrolling, and scaling text free of pixel-snap shimmer: subpixel translations slide exact-size glyphs smoothly and ease back onto whole pixels at rest, whole-pixel scrolling stays snapped, and scale or em-size animations stay on continuous distance-field sizing without switching paths across `1.0x` or `24 px`.
- Frame work the first app error routing left unguarded now reaches the `AppErrorHandler` and the app keeps running: the app's update block (skipped after its first failure, like a system) and UI build (skipped for that frame only), a routed scene that fails to go in (the previous route is put back), and the project runner's own switch steps, whose failure no longer disables scene switching for the app (#1138).
- Render targets on Vulkan and WebGPU build their multisampled colour and depth on the first scene pass, so a target used only as a UI layer holds its single-sample colour alone instead of reserving scene attachments at the plan's sample count.
- WebGPU shutdown now releases the native device's queue handle and closes the surface, device and adapter in order, and the desktop headless engine releases its wgpu instance, so repeated full-plan boots in one process no longer leak native devices.
- **Closing a project takes its tables out of a shared `Strings`.** When a game passed its own `Strings` to `loadProject`, `LoadedProject.close()` now removes the `strings/` tables that load added and leaves the game's own, so loading a project again into the same instance, as a `projectRoute` does on each entry, no longer keeps the earlier copies. The removal needs no suspend call: it is done when `close()` returns, or right after a locale switch already in flight. Closing twice is still harmless, and a project loaded without a shared `Strings` closes as before (#1141).
- Restore the public JVM signatures 0.27.1 shipped and main had dropped, as hidden overloads, so a consumer built against 0.27 still links: the `TextStyle`, `CanvasScaler`, `CanvasStyle`, `CanvasStateStyle`, `CanvasControlTheme`, `SceneCanvasElement`, `SceneCanvasText`, `SceneCanvasScaler`, `PbrMaterial` and `ScenePbrMaterial` constructors and `copy`, the `CanvasItem` constructor, and `pbrMaterialFloats` and `skinnedMaterialFloats`. CI now fails a change that drops a signature the last stable release has (`scripts/api-binary-compat.sh`).

## [0.27.1] - 2026-10-29

### Fixed

- Move macOS native, publication and template consumer jobs to supported macOS 15 runners so macOS 14 retirement does not block releases.

## [0.27.0] - 2026-10-28

### Added

- **A canvas scaler can snap its scale, so pixel art on a fractional scale is a clean multiple of itself.** `CanvasScaler.snap` (`None`, the default, `WholeStep` or `HalfStep`, also the `snap` field of `canvas_scaler`) rounds the scale the rule gives to the nearest whole number or half before `minScale`, `maxScale` and `playerScale` apply, and the canvas is laid out at the rounded scale: 1.4125 draws at 1.5 with `HalfStep` (6% larger) and at 1 with `WholeStep` (29% smaller). Text needs no snapping: a canvas already rounds each text element's size to whole device pixels after the scale and the density, so text up to 24 pixels draws from exact-size glyphs at any scale, now pinned by tests at 1.25, 1.4125, 1.5 and 1.775. Scenes saved without `snap` load and draw as before (#1028).
- **A canvas element is made of focused components.** `CanvasElement` now holds a `CanvasRect` (where it sits), and optionally `CanvasText`, `CanvasAppearance`, `CanvasLayout` or `CanvasCluster`, `CanvasBinding`, `CanvasFollow`, `CanvasFollowArrow`, `CanvasInput`, `CanvasTooltip`, and one `CanvasWidget` (`CanvasButtonWidget`, `CanvasBarWidget`, `CanvasSweepWidget`, `CanvasStepperWidget`, `CanvasJoystickWidget`, `CanvasTextFieldWidget`, `CanvasViewWidget`, `CanvasLookAreaWidget` or `CanvasImageWidget`), read with `get<T>()` and set with `set(component)`. Its live input (taps, hover, drag and drop, wheel, links, focus, stick, look and aim) is in a runtime-only `CanvasPointerState`. `kind` now follows from the components: the widget's, else `Text` with words, else `Panel`. The flat properties read and write the components, so existing code keeps working, except that an option set for another kind is no longer kept: a Button's `camera` or a Panel's `text` reads its default (#1088).
- Publish the scene binding KSP processor and `com.awakekt.awake.plugin.scene-components` Gradle plugin so external game and package modules can generate bindings and registries with the same SDK version.
- Generate bindings for live components saved under one schema field with `@SceneBinding(whole = "...")`, including converters, hooks and compile-time validation; migrate the canvas layout, cluster and data bindings without changing their saved JSON.
- **Scene component bindings are generated at compile time.** Annotate a scene schema with `@SceneBinding(LiveComponent::class)` in a module that applies the `com.awakekt.awake.plugin.scene-components` build plugin, and a KSP processor writes its `SceneComponentBinding` (fields copied both ways by name, with `toComponent()` and `toSceneComponent()`) and the module's `SceneComponentModule` registry, such as `SceneCoreSceneComponents`, on every target. A field with no counterpart, two types with no `SceneValueConverter` between them, a scene component with no binding, or a public hand-written binding not marked `@RegisteredBinding` fails the build. `@RuntimeOnly`, `@SavedAs` and `@SavedOnly` mark fields, and `SceneBindingHooks` (`afterCopyToLive`, `afterCopyToSaved`, `afterAttach`, `beforeExport`) cover bindings that are mostly copies; asset, link and native bindings stay hand-written. `SceneComponentRegistry.register(module)` registers a whole module. The tag, spin control, static transform, fog, ambient light, tone mapping and light bindings are now generated and save the same bytes as before (#1089).
- Add opt-in scene MSAA with device count negotiation on Vulkan and 1x/4x WebGPU, masked material alpha to coverage, and single-sample post-processing and UI after colour resolve.
- Touch hosts report Android system-gesture insets separately from visual safe areas. Runtime-added canvas controls receive project input actions, systems can observe host/device changes through `GameplayInput.hostState`, and `CanvasElement.setJoystickInput` supports direct deterministic joystick input (#1116).

### Changed

- Canvas drawing and input now dispatch through focused widget components, and prefab helpers save the component set directly. Existing scenes and flat accessors remain compatible; invalid unused prefab settings report their node and field, and the canvas guide explains migration (#1088).
- **Canvas elements are saved as focused components.** A scene or prefab now saves a canvas element as `canvas_rect`, and the `canvas_text`, `canvas_appearance`, `canvas_layout`, `canvas_cluster`, `canvas_bind`, `canvas_follow`, `canvas_follow_arrow`, `canvas_input`, `canvas_tooltip` and widget component (`canvas_button`, `canvas_bar`, `canvas_sweep`, `canvas_stepper`, `canvas_joystick`, `canvas_look_area`, `canvas_text_field`, `canvas_view` or `canvas_image`) it needs, each loaded by its own binding, generated with `@SceneBinding` and listed in the module's `CanvasSceneComponents` registry, which `DefaultSceneComponentResolvers` now registers in place of its hand-kept canvas list; `canvas_scaler`, `canvas_controls`, `canvas_follow_limit` and `canvas_follow_occlusion` are generated too, and save byte for byte as before. A node lists its canvas components in binding-name order. Files saved with the single `canvas_element` still load and draw unchanged, read as the same component set, and save in the new form; a field a kind never used, such as a Panel's `text`, is dropped. The ECS holds each component on the element's entity, with a runtime-only `CanvasPointerState` for what the player is doing, so a system can query `family<CanvasButtonWidget, CanvasPointerState>()`; `World.syncCanvasElements()` keeps the entity's components and its `CanvasElement` in step, and `SceneCanvas` calls it each frame, as `SceneLoader.fromWorld` does before it saves. Typed canvas parts expose their components (`rect`, `pointer`, a widget part's `widget`, a Text part's `words`). `SceneDocument.withCanvasComponents()` rewrites an older file, and `SceneNode.canvasElementView()` reads a node in either form (#1088, #1104).
- **`DefaultSceneComponentResolvers` composes module registries.** Its `bindings` are its new `modules` (scene core, 3D, particles, 2D, shader effects) followed by the canvas bindings, so a node saved by `fromWorld` may list its components in a different order than before; each component saves the same, and loading is unaffected (#1089).
- **One text coverage rule for every glyph path, held to Chromium in both polarities.** Exact-size pixel glyphs and distance-field text now turn coverage into alpha by the same rule, on Vulkan, WebGPU and the CPU snapshot raster: Skia's mask gamma with Chromium's Linux constants (gamma 1.2, contrast 0.2), which assumes the ground is the text colour's opposite. It replaces gamma 1.8 with contrast 1 for pixel glyphs and `pow(coverage, 1 / 1.45)` for the distance field. Light text on dark grounds no longer draws heavier than dark text on light ones: against Chromium rendering the same Roboto label from 9 to 48 px, ink is now within 6% in both polarities (light-on-dark small text was 1.16 to 1.29 times Chromium's). Text keeps its weight across the 24 px pixel-glyph limit, where ink per em used to jump 9 to 10%. Text with a light colour, and text larger than 24 px or scaled, draws with lighter edges; 41 component baselines and the four two-font GPU baselines are re-recorded. The glyph specimen gains light-on-dark sheets, `TextPolarityWeightTest` measures against Chromium references written by `tools/fonts-tooling/chromium_polarity_reference.cjs`, and the UI guide documents the rule and how text colour and custom shaders interact with it (#1003, #1064).
- **Small text spaces evenly and keeps its crossbars solid.** Exact-size pixel glyphs now come in four subpixel variants, and a run draws each glyph as the variant nearest its pen's fraction of a pixel, with its main stem still on the pixel grid and the rest of the glyph where layout puts it, so gaps no longer jump by up to a pixel between letters: the error in the gaps of "0123456789" at 11 to 14 px falls from 0.51, 0.41, 0.41 and 0.44 px rms (up to 0.82) to 0.13, 0.05, 0.20 and 0.23 (up to 0.44), and "HP 87/100" at 15 px leaves 3 clear pixels after the 1 and 1 between the zeros, as Chromium does, where it left 4 and 0. Only a glyph whose straight stem is at least 45% of its height is pinned, so a round glyph such as a zero is no longer widened by one. The main horizontal bars of a glyph, such as the crossbar of an `e` and the bars of `H`, `A`, `F`, `E` and `B`, are found from its outline and snapped to whole rows through the vertical hinting map, so each is one solid row instead of two grey ones, keeping the baseline, x-height and cap-height snaps. A size's page holds every variant, about 148 KB of atlas per font weight and size for the 102 built-in glyphs (was 41 KB) and about 11 ms to build (was 3 ms), and is byte-identical on every target. `PixelGlyphs.glyph` gains an overload taking the subpixel step, and `PixelGlyph` gains `subpixelSteps` (#1005).

### Deprecated

- **`PixelGlyph.anchorX` is deprecated.** The subpixel variants replace it: a renderer picks the variant for the pen's fraction of a pixel (`PixelGlyph.subpixelSteps`, `PixelGlyphs.glyph` with a step), and each variant already has its main stem on the pixel grid. `anchorX` now always returns 0, which keeps a renderer that still draws `round(penX + anchorX) + left` working with the whole-pixel variant, and it will be removed in a later minor (#1005).

### Fixed

- Preserve browser font-test assertion details and measured metric labels when the runner reports a bare error; retain the font-baking time budget without retries or relaxed font tolerances.
- Keep circular canvas clips convex across sizes and display scales on Vulkan and WebGPU, and rasterize rounded CPU shadows with the GPU's radius, spread and blur coverage.
- Start each textured UI primitive's mesh at one quad instead of a 256-quad batch on Vulkan and WebGPU, reducing a screen of images' initial buffer capacity while preserving growth for larger primitives.
- Escape the canvas binding placeholder's closing brace so Android's regular expression parser can initialize bindings and load a scene's UI.
- Exercise Android Vulkan uploads and textured UI readback on API 34 and API 36, and report the first drawn UI frame promptly so the 30-second launch check also works on slow emulators.

## [0.26.0] - 2026-10-26

### Added

- **Canvas text fields get a placeholder and an inner padding, and any canvas element a tooltip.** A `TextField` element's `placeholder` is a text key shown muted while the field is empty and unfocused, and its `padding` (default 12 dp across, shadcn's input, and 0 above and below) keeps typed text off the edge: the caret, selection and scrolling work inside it, and the field now clips at its edge like `BasicTextField`, so a leading `j`'s tail and an `Å`'s ring are no longer cut. Existing text fields draw their text 12 dp further in and have 24 dp less room for it, so a field sized exactly to its value now scrolls; set `padding` to `{ "horizontal": 0 }` (`CanvasPadding.None`) to keep the old layout. Any element's `tooltip` is a text key shown near the pointer after half a second over it, kept inside the canvas and hidden by a press or when the pointer leaves. The three fields are on `CanvasElement` and `canvas_element`; scenes saved without them load with the defaults (#1035).
- **Canvas prefabs get typed element handles shared by the builder and the binder.** Declare a widget's elements once as a `CanvasWidgetParts` in `awake:scene:canvas`, with groups and `list`s of parts for repeated ones such as slots; each part's id is composed from the declaration (`bar.slot-3.icon`) or pinned to an id a prefab already saves. `canvasPrefab` and the builder's kind functions take the handles and save the same plain string ids, so scene documents, editors, themes and overrides are unchanged. `resolve(world, root)` binds one placed copy in a single pass and throws a `CanvasPartResolutionException` naming each missing or wrongly kinded part instead of a lookup that returns null; each handle (`CanvasImagePart.image`, `CanvasBarPart.value`, `CanvasButtonPart.cooldown`, ...) exposes only its kind's fields and writes the cached element with no per-frame lookup or string building. `findCanvasElement(root, id)` stays for tools and data-only lookups (#1082).
- **Ready-made content transports, and protected content that waits out a 429.** Two optional modules hold a `ContentTransport` each, so a game takes only the HTTP stack it uses and `com.awakekt.awake:project` still carries none: `com.awakekt.awake.project:transport-ktor`'s `KtorContentTransport(client, baseUrl)` sends through the game's own Ktor `HttpClient` (the game picks the engine) on desktop, Android, iOS and the web, and `com.awakekt.awake.project:transport-browser`'s `BrowserContentTransport(baseUrl)` calls the browser's `fetch()` on wasmJs with no HTTP library, aborting the request when the fetch is cancelled and naming in its error what a cross-origin server's CORS answers must allow. Both resolve relative index URLs against `baseUrl`, send the token's `Authorization` header and a bundle member's `Range` header, and answer every status with the response headers. `TokenAuthorizedFetch` now waits out a 429 Too Many Requests and sends the request again, as the new `RateLimitBackoff` says: exactly as long as `Retry-After` asks, in seconds or as an HTTP date, otherwise a jittered exponential delay (up to 1 s, doubling, capped at 8 s), for at most 4 sends of a request and 30 s of waiting per fetch by default, then a `ContentFetchException` with status 429 that says why it stopped; waits suspend and never block, the token is checked again after each, and `RateLimitBackoff.None` turns it off. Content bundles, whole or one member at a time, go through the same path. `ContentResponse` gains `headers` and a case-insensitive `header(name)` (its two-argument constructor is kept), and `TokenAuthorizedFetch`'s constructor gains an optional `rateLimitBackoff` before `tokenProvider`, which changes its JVM signature. The Protected content guide shows both transports, the CORS headers a content server must send, and the backoff policy (#1036).
- Let a routed app declare a route whose scene is supplied after it starts: `deferredRoute` and `DeferredSceneRoute` load the scene the first time the route is entered (or `preload`ed), off the frame thread, showing the route's loading scene and reporting `routeStatus` meanwhile, and `projectRoute` plays a project loaded then, such as protected content read once the player has signed in. A failed load stays on the loading scene until the route is entered again, a load the player leaves waits for the next entry, and routes declared with `route` load before the app starts as before.
- **Glyph specimen baselines for the built-in font.** `:awake:compose:ui-testing` now holds snapshots of every glyph `UiFonts.default()` draws at 12, 24 and 48 sp: Regular, Bold and Black at device scale 1 and Regular at 1.5, plus Regular at both scales with each glyph's layout box outlined so ink outside it shows. A change to how text draws re-records them, so its Render Evidence comment shows the before and after. A coverage test reads the code points each weight draws off the atlas, fails when a declared glyph draws as '?', and records which code points the subset covers and lacks per Unicode block. The new `assertMatchesGrayscaleBaseline` records a baseline as an 8-bit grey PNG at the strongest compression, which keeps these sheets to 373 KB in all, and compares it exactly as `assertMatchesBaseline` does (#1055).
- **Accented letters and common symbols in the built-in font and `UiFonts.load`.** `UiFonts.default()` and a `UiFonts.load` with no chars named now draw the 339 chars of `UiFonts.DEFAULT_CHARS`: printable ASCII, Latin-1 Supplement, Latin Extended-A (Filipino, Indonesian and the Western and Central European languages) and `‘ ’ ‚ “ ” „ † ‡ ‰ ′ ″ ‹ › € ™`, which drew as `?` before. The built-in atlases are packed tile by tile, so each weight's atlas is the size it was (about 0.9 million texels), its exact-size outlines grow from 12 to 29 KB, and a default `UiFonts.load` takes about four times as long; `UiFonts.ASCII_CHARS`, the previous 102 chars, keeps the smaller atlas and the faster load (#1058).
- **A mesh can opt out of casting shadows.** `MeshRenderer.castsShadows` (default `true`, so existing scenes are unchanged) keeps a mesh out of every shadow map, whether the camera sees it or not, while it still draws and still receives shadows: decals, ground cards, small props, distant filler. Scene documents carry it as `mesh_renderer.castsShadows`, and a document without the field still casts. `LodGroup` and `ModularCharacterComponent` take the same flag. Scene culling no longer draws such a mesh as a shadow-only caster when it is off screen, and `ScenePassCompiler` leaves draws whose new `GpuDrawRequest.castsShadows` is false out of the cascade and point-shadow passes and out of the cascade near-plane fit (#997).
- **`PluginArchiveSigner` signs `.awakeplugin` archives with the same code hosts verify with.** `signature(entries, key)` and `signedEntries(entries, key)` run on every target; on the desktop JVM, `sign(archive, key)` rewrites a whole archive after the reader's own checks, so an archive a host would refuse is never signed, and `PluginArchiveSignerMain` signs a file from a build. `templates/plugin`'s new `signAwakePlugin` task runs it in its own JVM after `awakePlugin`, replacing the copy of the digest and signing code the template carried.
- **Plugin packaging and trust formats in one public module, `com.awakekt.awake:plugin-archive`.** It holds `plugin.json` (`PluginManifest`), the `.awakeplugin` zip with a reader for every target (at most 4096 entries and 64 MiB unpacked, safe unique paths), archive signature checks, root-signed `PublisherKeyList` and `PluginRevocationList` documents (`{document, signature}`, SHA256withRSA, domain-separated), one `PluginTrust` decision (verified by publisher, unsigned, bad signature, revoked), and `plugins.lock.json` (`AwakePluginsLock`). Signatures and digests are checked by each platform's own provider through cryptography-kotlin 0.6.0, so verification now really runs on Android, iOS and the browser (WebCrypto); the checks are `suspend` on every target. Archives signed before the move still verify. Decision D41.
- **Before/after text-clipping sheets, with lost-ink counts, in the Render Evidence comment of every font or text PR.** `./gradlew :awake:engine:render:parity:captureTextClipEvidence -Pevidence.dir=<dir>` draws 55 cases (text fields, `graphicsLayer` around text, the shadcn sidebar, font scale, a loaded font's distance-field edge, and the game canvas's text, field and fading follower) with their clips and layers and again without, on the CPU raster, and counts the pixels whose ink the clip took away (at least 8/255 missing from the render). `tools/fonts-tooling/text-evidence` composes a base and a head capture into one zoomed sheet per group, with lost ink in red and the clip or layer rect in green, and the workflow adds a "Text clipping" section to its one comment with an overview and a count table that marks the cases whose count changed. A PR that touches font data, text, clip or layer code, shaders for glyphs, the canvas or the shadcn inputs and sidebar, or any TTF or OTF, runs it; `run_local.sh <base-ref>` reproduces it locally, on a base that predates the capture too (#1079).
- **Text is pair-kerned, as a browser kerns it.** Fonts are read for pair kerning when they load: the x-advance adjustments of the `GPOS` `kern` feature's pair positioning lookups (formats 1 and 2), or a `kern` table's format 0 subtables for a font without them. Measuring, painting, line breaking, ellipsizing, the caret, hit testing and selection all take the same kerned pen, so "AVATAR", "To Ty Yo" and "WAVE Tower" at 14 px now measure 50.76, 52.77 and 79.08 px, within 0.02 px of Chrome (were 53.29, 54.65 and 80.92), and a caret between two kerned letters sits where the second one starts. Exact-size pixel glyphs move by the kerning before each is snapped to its whole pixel. The built-in Roboto family carries its kerning in the outline subset `tools/fonts-tooling/subset_roboto_outlines.py` embeds (459 to 462 pairs a weight, about 2.6 KB a face), and `UiFonts.load` reads a project font's own. Kerning is on by default; `TextStyle(kerning = false)` turns it off for a subtree, as `font-kerning: none` does. `UiFont` gains `kerningFor`, `kerningBefore` is the shared per-pair step, `measureTextWidth` and `ellipsize` gain overloads taking `kerning`, and `TextStyle` gains `kerning`, which changes its constructor and `copy` JVM signatures. The layout conformance suite's 205 kerning metrics now pass against Chrome, so its expected-failure signature for this issue is gone (#1022).

### Changed

- **Protected content waits out a 503 with `Retry-After` like a 429, and the headless runtime path stays free of transport modules.** `TokenAuthorizedFetch` now treats a 503 Service Unavailable that carries `Retry-After` (seconds or an HTTP date) as RFC 9110 describes, and sends the request again after exactly that wait under the same `RateLimitBackoff` limits as a 429 (attempts and total wait shared with 429s; a wait past the budget fails at once with a `ContentFetchException` whose status is 503), in both `transport-ktor` and `transport-browser`. A 503 without a `Retry-After`, or with one that doesn't parse, fails the fetch at once with status 503 as before; there is no exponential fallback for it. `verifyHeadlessRuntime` now also fails when `:awake:project` or `:awake:project:runtime` reaches a `:awake:project:transport-*` module, so a played project never takes an HTTP stack the host did not choose (#1036)
- **Formalized `AwakeKt` naming rules, tonal monochrome glyph, and creator game WebGPU loader.** Documented the three-tier `AwakeKt` / short role label / `awake` technical identifier hierarchy, added `awake-mark-monochrome.svg` (`currentColor` with four facet opacities preserving the 3D cube and A-ribbon folds), and added `data-mode="game"` / `data-attribution` support to `awake-loader.js` so creator games load on a neutral monochrome surface with `Made with AwakeKt` attribution by default and clean unbranded loading when disabled.

### Deprecated

- **`com.awakekt.awake.editor.core.plugin`'s manifest and archive types moved to `com.awakekt.awake.pluginarchive`.** `PluginManifest`, `PluginDependency`, `PluginArchiveEntry` and `PLUGIN_ARCHIVE_SIGNATURE_ENTRY_NAME` are deprecated aliases, and `PluginArchiveDigest`, `PluginArchiveVerifier` and `PluginArchiveVerification` blocking forwards, kept for one release. Source compatible; code compiled against the old classes must be rebuilt. The replacements' digest and verify functions `suspend`.

### Fixed

- **A wrapping canvas row sized to fit its children stays on one line at fractional scales.** `FlexBox` compared each child's rounded pixel width against the box with no tolerance, so at a scale such as 0.75, 1.5 or 1.75 the rounding added up and a row of slots authored to fill its bar exactly pushed its last slot onto a new line. When the density is not whole, a line may now run up to one pixel per child past the box, the most rounding can add; the children still draw on whole pixels, a row over by more still wraps, and whole densities are unchanged.
- Stop character sweeps at the back faces of one-sided meshes, push a character found inside a surface back out instead of holding it there, and count a capsule wedged between two steep faces as grounded so it can jump out.
- **Desktop text fields type what the keyboard types.** `pollGlfwTextInput` mapped held keys through a fixed US table, so Shift changed only letters (an email address typed `name2example.com`), backtick, backslash and the keypad typed nothing, AZERTY and QWERTZ users got the wrong letters, Caps Lock was ignored, and AltGr typed the bare key. Typed text now comes from GLFW's character callback, queued per window by `libawake-window`, with the layout, Shift, Caps Lock, AltGr and dead keys applied by the platform; keys drive only editing and the clipboard shortcuts, and Ctrl+Alt (AltGr on Windows) no longer copies, cuts, pastes or selects all. `GlfwWindow` adds `glfwSetCharCallback` and `glfwConsumeTypedText`, and `GlfwWindowInput.consumeTypedText()` lets a test fake typed characters.
- **Text lines are no longer too loose at fractional display scales.** The line box was built from the glyph size rounded to whole device pixels, so 14 sp text at 125% advanced 23 px per line instead of 21. It is now built from the size as authored, as a browser does, while the glyphs are still drawn at whole device pixels; whole scales such as 100%, 150% and 200% are unchanged. (#1072)
- An obfuscated desktop release no longer crashes at startup: the GLFW key map and canvas layout map their enums case by case instead of looking them up by name, which a shrunk build breaks (#1091).
- **A turned picture drawn in place of its graphics layer samples the same pixels on every GPU.** A layer holding only pictures skips its offscreen pass and draws them straight into the parent, but the picture's image carried a mip chain the layer's one-level target does not, so its colour followed the driver's level-of-detail estimate for the turn: an RTX drew a 4x2 picture turned 30 degrees differently from its layer while lavapipe drew both alike. A picture the layer holds at no less than its image's size now samples only the image's full-size level, as the layer would; a picture the layer shrinks keeps its mips.
- **UI snapshots draw distance-field text as sharp as the GPU does.** The CPU raster behind every UI baseline took half the glyph shader's screen-pixel range (only the horizontal scale, halved) and averaged several samples a pixel when a glyph was drawn smaller than its atlas cell, so text above the 24 px pixel-glyph limit, and text under a display scale, came out soft and grey, with grey marks where channels disagree inside `6`, `9` and `e`. It now computes the shader's own range, median, coverage ramp and gamma from one bilinear sample at each pixel centre the quad covers, checked against the shader through the ASL evaluator, and agrees with headless Vulkan to a mean of 0.5 luminance levels at 28-96 px and scales 1 and 1.5, where it was 10-33 before. `AslEvaluator.traceFragment` takes `letOverrides`, to supply a texture read or derivative the evaluator cannot compute. Two baselines moved: `pixel-text-large` and `scene-canvas-font-file`.
- **Glyphs are no longer cut off by clips and layers sized to the text box.** A text field now clips its text at its padding box, as CSS does, keeping the tight clip only on a side its single line is scrolled past (new `DrawScope.clippedWithMargin`), and `ShadcnSidebar` clips before its padding, so an accent's ring, a leading `j`'s tail or a descender that reaches past the text box keeps its ink. A `graphicsLayer`'s render target grows to what its content paints instead of cutting it at the node, so text no longer loses its edges when a fade or a press scale starts. Text and text fields paint at the font scale they were measured at, a loaded font's distance-field fringe fades out inside each glyph's quad instead of ending at a hard edge, and the GPU scissor for a fractional clip covers the pixels whose centres the clip contains.
- **Text line boxes match a browser's, and every line of a paragraph is the same distance apart.** `line-height: normal` is now the font's line ascent and descent each rounded to a whole pixel, as Chromium rounds them, so Roboto at 11, 12, 14 and 18 px lays out at 13, 14, 17 and 22 px like the pinned Chromium oracle instead of its exact 12.89, 14.06, 16.41 and 21.09. A font file's line ascent, descent and gap come from its `OS/2` table as DirectWrite reads them (the new `UiFont.lineAscentEm`, `lineDescentEm` and `lineGapEm`). Lines advance by one whole-device-pixel line height per run rather than a fractional one with each baseline snapped, which alternated the gaps at 125% and 150% scaling; measuring and painting now share that rule (`TextLineBox`). The font's own line box never ends inside its ink: where the rounded descent falls short of the font's deepest descender at a fractional density, or of a distance-field glyph's antialiased edge, the box grows by the whole pixels it needs. An authored `TextStyle.lineHeight` below the font's own now applies to multi-line text too, and any authored line height splits its leading above and below the glyphs as CSS does, so glyphs may overlap a tight line box (#1024).
- **Wrapped text breaks a line where a browser does.** A line that wrapping made was kept on the line when it overran the box by up to half a pixel, so a 12 px paragraph in a 110 px box took 3 lines where Chromium takes 4. A wrapped line now fits only when it is no wider than the box, compared in a browser's 1/64 px units, and a box sized to wrapped text is rounded up to the next whole pixel so the text still fits the box it was measured to; a single unwrapped line is sized as before. (#1021)
- **A client dropped for a full outbound queue is now logged and reported to the host as such.** `GameTransport` closed a slow session on outbound overflow without a trace, so the host saw an ordinary disconnect. It now logs one warning with the session id and the outbox capacity, and `TransportSession.closeReason` (`PeerClosed`, `OutboundOverflow` or `ServerClosed`, `null` by default for other implementations) is set before `incoming()` closes. (#1056)
- **Tone-only and bloom-only post-processing no longer sample the target they draw into on Vulkan.** A stack whose last step was tone mapping (an explicit tone-only stack, or bloom's Passthrough composite on display-ready colour) read `ImagePassSource.DestinationSnapshot` while writing the active target. WebGPU copies the snapshot, but Vulkan samples the image in place, so that step read the image it was drawing into, and validation reported `VUID-VkDescriptorImageInfo-imageLayout-00344`. `PostProcessingStack.buildChain` now copies the target's colour into `TRANSIENT_SCENE_COPY_ID` (in the target's own format, so HDR stays HDR) and the last tone-mapping step reads that copy, as FXAA already did after #1007.
- **Desktop WebGPU no longer encodes colour twice.** Over wgpu-native the backend drew into the surface's first format, `BGRA8UnormSrgb`, so the GPU applied its own sRGB encode to colour the shaders had already encoded for display: frames came out washed out and a tone-mapping step drifted up to 17/255 from its CPU twin. It now draws into the UNORM counterpart when the surface offers one, as Vulkan does and as a browser canvas always does, so a WebGPU frame matches the Vulkan one and tone mapping matches its twin within 1/255 on both backends. Browser builds are unchanged. (#1011)

## [0.25.0] - 2026-10-25

### Added

- **Published projects load from content bundles, one request per bundle instead of one per file.** A content bundle (`ContentBundleFormat`, `.awkb`) is a header and table of contents (key, offset, size and SHA-256 per member) followed by the members' bytes, stored and fetched by its own SHA-256. `ContentBundleWriter` packs a loose index's files into bundles grouped by folder (`ContentBundleGrouping.byFolder`), by a grouping of your own such as per scene, or into one group, filled to a size target (16 MiB by default); the same files always give byte-identical bundles, so a publish uploads only changed ones. The new `awake bundle <index> --output <dir>` command does it from the command line. The project index gains `formatVersion` 3: a `bundles` list, entries that name a bundle and an offset instead of a URL, and optional opaque ids (`ProjectPathIds`, a salted hash of each path) so the published index and bundles list no readable paths; version 2 indexes load exactly as before. `IndexedAssetSource` reads bundled entries transparently, through a plain fetch or a `TokenAuthorizedFetch`: the first read fetches the whole bundle once, checks the bundle and every member, and caches each member by its own SHA-256; concurrent reads share one fetch; `prefetch` downloads whole bundles; a damaged bundle fails naming each damaged member's path. An optional `rangeFetch` (or `IndexedAssetSource.open(..., rangeReads = true)` with the new `TokenAuthorizedFetch.fetchRange`, which sends a `Range` header with the token) reads one member alone. `IndexedAssetSource`'s constructor and `open` factories, and `ProjectIndex` and `ProjectIndexEntry`, gain trailing optional parameters, which changes their JVM signatures. The Content bundles guide covers choosing groups and sizes (#1032).
- Add a pinned Chromium text-layout measurement corpus and CPU conformance tests for advances, glyph origins, wrapping, baselines and line boxes, with tracked expected failures for existing kerning, numeric-feature and line-metric gaps.
- **Protected content loads with a short-lived read token.** `TokenAuthorizedFetch` wraps the host's HTTP client, behind the new `ContentTransport`, with a token provider the game supplies (`suspend () -> ReadToken`, the token and how long it stays valid). It attaches the token to the index and every file request, as an `Authorization: Bearer` header or, for a host that loads through a URL alone, a query parameter (`ReadTokenPlacement.QueryParameter`, `access_token` by default); asks for the next token shortly before the current one expires; and on a 401 or 403 refreshes once and retries that request, throwing `ContentFetchException` with the status if the fresh token is refused too. Requests running at once, such as `IndexedAssetSource.prefetch`'s, share one refresh. The token never appears in an exception message, a printed `ReadToken` or `ContentRequest`, or a `ContentCache` key or value, so the cache stays keyed by SHA-256 and a new token or release finds the files it already has. The new `IndexedAssetSource.open(indexPath, fetch: TokenAuthorizedFetch, ...)` reads the index through the same path; existing `IndexedAssetSource(index, fetch, cache)` callers are unchanged. The Protected content guide shows a game wiring its token provider (#1031).

## [0.24.0] - 2026-10-25

### Added

- Expose optional inbound packet-loss telemetry for transport sessions; Ktor counts undelivered queue packets while retaining its drop-oldest policy.

### Fixed

- **FXAA no longer shifts the colours of a scene.** `PostProcessingStack.buildChain` inserted a default `ToneMappingGradeEffect` whenever the list named none, so a camera with FXAA alone re-applied the PBR Neutral curve and the gamma 2.2 encode to colour the lit shaders had already tone mapped and encoded: measured on the headless shadow scene, pixels away from edges moved by up to 61/255 on Vulkan and 50/255 on WebGPU. The chain now follows the new `ImagePassTargetContext.colorEncoding`: a `DisplayReferred` target, the default and what every scene camera renders, gets no tone-mapping step, and FXAA reads a copy of the frame and takes luma from its colour, so only edges change (within 1/255 elsewhere, on both backends). A `LinearHdr` target still gets the default curve. `ToneMappingGradeEffect` has a `mode`: `PbrNeutral`, the default and unchanged, or `Passthrough`, which grades without the curve or the encode and is what bloom composites in when no tone mapping is listed. A listed tone-mapping effect renders exactly as before. `ScenePostProcessing.validate` now refuses an enabled `tone_mapping_grade` in `PbrNeutral` mode, which would encode the frame twice, and a second enabled `tone_mapping_grade`; a scene document using one must set `"mode": "Passthrough"` or drop it. The Lights and shadows guide lists the valid combinations (#1007).
- Prevent movement turning and character yaw interpolation from hanging on non-finite or very large yaw; ignore invalid movement inputs and blend fractions.
- **A tall caster far toward a low sun keeps its shadow.** A cascade's depth range reaches only about 1.5 slice radii toward the light, so a caster the shadow caster volume admitted from farther away, such as a tower or cliff in front of a low sun, was clipped by the rasterizer at the cascade's near plane and its shadow went missing from the near cascades. The directional shadow depth pass now clamps depth where the device can: Vulkan sets `depthClampEnable` when the device has the `depthClamp` feature, and WebGPU in the browser requests `depth-clip-control` and sets `unclippedDepth`, so such a caster is flattened onto the near plane, which is exact for everything the cascade shades. Where clamping is unavailable, including desktop WebGPU (the binding does not pass `unclippedDepth` through yet), `ScenePassCompiler` pulls each cascade's near plane back to the opaque casters it draws, from their world bounds, each frame, and rescales the receiver depth scale to match; only the depth range changes, so the map's footprint and texel snapping stay put. A backend says which it does through the new `GpuDrawPreparer.clampsShadowDepth`. Existing shadow scenes render pixel for pixel as before on both backends (#998).
- Recover degenerate Jolt cast normals, tolerate tiny fraction rounding errors, and block malformed character moves without stopping other characters; retain the scene character API over a scene-independent physics capability.
- **An entity that rises within its spatial-index column is no longer culled while in view.** `SpatialGrid.insert` kept an entity's column lists when it stayed in the same columns, but it also skipped those columns' height bounds, so an entity that moved up or down without crossing a column boundary sat outside its column's box. `queryFrustum` and `queryShadowCasters` skip a column by its box, so the entity was culled from the scene, or dropped from the shadow maps, while it was visible. Each entry now remembers the height range already folded into its columns: a move within it still costs two comparisons, and a move past it widens the columns' heights and the indexed content's extent (#1000).
- Drain accepted Ktor transport packets before normal close, with bounded shutdown and immediate outbound-overflow cleanup.

## [0.23.0] - 2026-10-25

### Added

- **Crisp small UI text.** Text of 24 device pixels or less (after display density and canvas scale) now draws from glyphs rasterized from the font's outlines at exactly that size and drawn 1:1, instead of from the distance field, whose anti-aliased edge made 11–14 px strokes two or three grey pixels wide. Light hinting puts a glyph's main stem on a whole pixel and the x-height and cap height on whole rows, so a one-pixel stem is one solid column, and the coverage blends with gamma 1.8 after a mild contrast boost, so light-on-dark and dark-on-light text keep the same weight. That blending is tuned against a pinned FreeType 2.13.2 reference (light hinting, stem darkening, gamma 1.8) rendered by `tools/fonts-tooling/reference_render.py`; `TextReferenceMetricsTest` holds stem width, ink mass, curve-to-stem darkness and the share of faint pixels to it. Each font and size is rasterized once, on first draw, into its own atlas page (about 1 ms). The built-in Roboto family carries its outlines as a 9.7 KB subset per weight (`tools/fonts-tooling/subset_roboto_outlines.py`); fonts from `UiFonts.load` keep theirs. Larger or scaled text, and `UiFonts.bitmap()`, draw as before. `UiFont.withPixelGlyphMaxSize(n)` moves the limit, and `0` draws a font from its distance field at every size. `UiFonts.load` now bakes its distance field at 64 texels per em with an 8-texel range (was 32 and 2), stepping down for glyph sets too large for an 8192 px atlas. Per-frame text allocation in `TextFrameProbe` fell from 153 KB to 52 KB, because the weighted Roboto family no longer copies a glyph rect or builds a comparator for each glyph it draws.

### Fixed

- **Shadows no longer vanish when their caster leaves the camera's view.** Scene culling ran one test per mesh, the camera's frustum (or the spatial index's camera query) plus occlusion, so the shadow pass only ever saw meshes the camera saw: a tree just off screen lost its shadow on the visible ground, and shadows popped as the camera turned. A mesh the camera rejects is now still drawn into the shadow maps, as a `shadowsOnly` draw, when it lies inside a cascade's light-space box extended toward the light or inside a shadowed point light's range. Camera occlusion never drops a caster. Transparent meshes and scenes without shadows draw exactly as before, and a skinned mesh drawn only for its shadow keeps a current pose. The test is the new `ShadowCasterVolume`, shared with the shadow pass's own per-cascade culling; with a `SpatialIndex` it is one `SpatialGrid.queryShadowCasters` call per frame. `RenderSystem3D.minShadowCasterRatio` optionally skips small off-screen casters, and `RenderSystem3D.lastShadowOnlyCount` reports how many were drawn for shadows alone (#994).

## [0.22.0] - 2026-10-24

### Added

- **A transport session can carry the identity its server verified.** `TransportSession.principal` is an opaque, nullable string attached by whatever accepted the connection, so the host reading `TransportServer.sessions()` can tell which verified peer each session belongs to. It defaults to `null`, so existing implementations compile unchanged. The Ktor `GameTransport` plugin sets it at accept time through the new `GameTransportConfig.principal` resolver, which reads the upgrade request (for example a value an earlier route plugin stored in `call.attributes` after verifying it).

## [0.21.0] - 2026-10-23

### Added

- **Synchronous frame-loop MVI stores, `IndexedAssetSource.open`, canvas UI widgets (`CanvasScrollBar`, `CanvasSpriteSheet`, `consumeSecondaryPress`, `World.canvasElements`), animation/audio cues (`crossedTimelineMarker`, `FocusAudioPlayer`, `AudioCueQueue`), and 2D spatial/streaming utilities (`SpatialHashGrid2D`, `BudgetedCellNodeSpawner`).** `:awake:core:state` makes `DefaultReducerStore` effect emissions non-allocating on the frame thread (`trySend` / `tryEmit`) and adds `MutableEffectStore<S, E>`. `:awake:project` adds `IndexedAssetSource.open` and `ContentCache.retainOnly` for one-step remote/bundled pack initialization and cache pruning. `:awake:ui:canvas` and `:awake:scene:canvas` add `CanvasElement.consumeSecondaryPress()`, `CanvasScrollBar`, `CanvasSpriteSheet`, horizontal button/checkbox strip helpers, and `World.canvasElements(prefix)`. `:awake:core:animation`, `:awake:core:audio`, and `:awake:scene:audio` add `crossedTimelineMarker`, `FocusAudioPlayer`, and `AudioCueQueue`. `:awake:core:math` and `:awake:scene:world` add `SpatialHashGrid2D` and `BudgetedCellNodeSpawner`.

### Fixed

- Generate browser filesystem metadata serializers and preserve Kotlin Long metadata across the JavaScript BigInt/JSON bridge so creating and reopening IndexedDB-backed projects succeeds; exercise file and metadata persistence in browser CI.
- Resolve Naga's Cargo executable from CARGO_HOME and PATH instead of assuming a home-directory installation, including the Windows executable name and path separator.

## [0.20.0] - 2026-10-23

### Added

- **FileSystemContentCache for multiplatform asset streaming.** Added `FileSystemContentCache` to `:awake:project`, implementing `ContentCache` over Awake's portable `FileSystem` abstraction. It provides persistent, two-character hex-sharded disk caching with optional project namespacing and index-based garbage collection (`retainOnly`) across Desktop, Android, and iOS.
- **Compile-time `PacketFormat` and `PacketOpcodeRegistry` for zero-boilerplate binary packets (`:awake:net:api`).** Added a `kotlinx.serialization` `BinaryFormat` (`PacketFormat`) and opcode dispatch table (`PacketOpcodeRegistry`) backed directly by `PacketWriter` and `PacketReader`, along with `@SerialInfo` bounds and quantization annotations (`@PacketMaxBytes`, `@PacketCollectionSize`, `@PacketIntRange`, `@PacketLongRange`, `@PacketMillis`, `@PacketEmptyNull`, `@PacketZeroNullNetId`). Standard `@Serializable` network packet messages now require zero manual `write*`/`read*` boilerplate while preserving tagless varint/zigzag wire compatibility and pre-allocation DoS bounds validation.
- **Direct `launchWebGpuGame(game, plan)` overloads, `loadProject(files, entryScene = ...)`, and `pointerCursorOf(game)`.** `launchWebGpuGame` in `:awake:backend:webgpu` now accepts `(game: AwakeAppLifecycle, plan: RenderPlan, canvasId, cursor)` and `(game, plan, canvas, cursor)`, matching `runVulkanDesktopGame(game, plan)` on desktop so browser entry points no longer construct `WebGpuEngine` manually. `loadProject` in `:awake:project:runtime` adds overloads taking `entryScene: String` so multi-scene games, servers, and tests can start at a named project scene without loading `manifest.entryScene` first or rewriting `awake.project.json` in an `AssetSource` wrapper. `:awake:scene:runtime` adds `SceneRouterRuntime.cursor` and `pointerCursorOf(game: AwakeAppLifecycle)` to resolve the active UI pointer cursor across single-scene, routed-scene, and Compose app runtimes.
- **Text atlas pages for fallback fonts taller than 8192 px.** Fallback fonts whose stacked faces exceed the maximum atlas texture height (8192 px) are partitioned into multiple atlas pages, recording the page index on each glyph quad. Text painting batches glyph emissions by atlas page across runs, minimizing render pass draw calls so mixed-script and multi-page text lines coalesce into single draw calls per page.
- **Colour emoji fonts and multi-font fallback with grapheme clusters.** Added OpenType colour emoji font support across `COLRv0`/`CPAL` vector layers and `CBDT`/`CBLC` and `sbix` bitmap tables via pure Kotlin PNG decoding and a `ColorRgba` glyph sampling mode. `UiFonts.fallback` and `TextRun` split mixed text and emoji code points across font faces while preserving grapheme clusters, rendering untinted full-colour emoji alongside tinted distance-field text.
- **Vulkan 1.4 API negotiation and device capabilities discovery.** Vulkan initialization queries and negotiates supported instance API versions from 1.4 down to 1.0 gracefully with driver-level fallback, and extracts modern device capabilities into a new structured, inspectable `DeviceCapabilities` model on `GraphicsDevice` and `Renderer` (covering dynamic rendering, synchronization2, timeline semaphores, descriptor indexing, push descriptors, and maintenance features).

### Fixed

- Request deepest contact points in Jolt shape casts so stationary initial overlaps report finite separating normals instead of propagating NaN into character motion.

## [0.19.0] - 2026-10-20

### Added

- **Post-processing stack on image passes (`PostProcessingStack`) and per-camera ECS wiring.** Added a backend-neutral post-processing chain for tone-mapping (Reinhard, ACES, AgX, neutral with exposure, contrast, saturation, and colour tint grading), bloom with multi-pass downsampling/upsampling, FXAA 3.11, and custom effect shaders. Extended `SceneDisplayTransform` with `isLinear` for HDR scene colour pass-through, bound camera-attached `PostProcessing` components in `awake:scene:scene3d` to `ImagePassChain` execution in Vulkan and WebGPU, and documented the `post_processing` scene schema component (#958).

### Fixed

- **Multiple follow limits and canvas components on a single scene node are rejected, and showcase plates limit is enforced.** `SceneCanvasFollowLimit`, `SceneCanvasFollowOcclusion`, `SceneCanvasScaler`, `SceneCanvasControls`, and `SceneCanvasElement` now enforce `allowsMultiplePerNode = false`, allowing `SceneValidator` to flag duplicate components on a node that would otherwise overwrite ECS store values. In `many-followers.scene.json`, `"plates"` and `"quest"` limits now live on separate nodes (`limits-plates` and `limits-quest`), restoring the 150-plate cap and eliminating uncapped follower layouts (#924).

## [0.18.0] - 2026-10-20

### Added

- **Compose backdrop blur source/effect pair with themable glass styles and presets.** Added ecosystem-standard source/effect backdrop blur to `:awake:compose:ui` (#879, #957). `Modifier.backdropSource(state)` and `rememberBackdropSourceState()` register content surfaces to be captured and blurred, while `Modifier.backdropEffect(source, style, shape)` applies a dual-filter frosted glass blur over the source content with full support for arbitrary shapes, rounded corners, and paths. Visual appearance is configured via `BackdropGlassStyle` (blur radius, tint, saturation, noise, fallback) with material presets (`UltraThin`, `Thin`, `Regular`, `Thick`, `UltraThick`), and `DrawScope.drawBackdropBlur(...)` in `:awake:compose:ui:graphics:drawscope`.
- **Jetpack Compose-aligned `Modifier.blur` and `ImagePassChain`-backed layer blur.** Replaced the legacy 9-tap binomial pass in `GraphicsLayerCompositor` with dual-filter Kawase blur (`LayerBlurEffect`) lowered into generic `ImagePassChain` passes (D40, Part of #957). `:awake:compose:ui` now provides Jetpack Compose-aligned `Modifier.blur(radiusX, radiusY, edgeTreatment)`, `Modifier.graphicsLayer { ... }` with `GraphicsLayerScope`, `BlurredEdgeTreatment` (`Rectangle`, `Unbounded`, and custom `Shape`), `TileMode` (`Clamp`, `Repeated`, `Mirror`, `Decal`), and `RenderEffect.createBlurEffect` / `createOffsetEffect`, with legacy `RenderEffect.Blur` deprecated for removal in 0.19.0.
- **Backend-neutral image-pass layer (`ImagePassChain`) and `:awake:engine:render:effects`.** `:awake:engine:render:contract` now declares a generic multi-step image-pass contract (`ImagePassChain`, `ImagePassStep`, `ImagePassTargetSpec`, `ImagePassSource`, `ImagePassDestination`, `ImagePassShaderProgram`, `ImagePassPlacement`, `ImagePassTargetContext`, `GpuDeviceClass`, and `EffectQuality`), executed once in Vulkan (`VulkanImagePassExecutor`) and once in WebGPU (`WebGpuImagePassExecutor`) with pooled transient targets and mid-pass snapshot/resume (`loadOp = LOAD`). Shared effects live in the new `:awake:engine:render:effects` module (`TintImageEffect`, `ImageEffectShaders`, `ImagePassShaderRegistry`), and `VerifyBackendLayeringTask` forbids effect-specific names and imports in `render:contract` and both backends (D40, #957).
- **Authoritative game server host and Ktor transport plugin.** Added `:awake:net:server-ktor` module providing `install(GameTransport)` for Ktor WebSockets with bounded queues and slow-client termination, and `install(GameServerHost)` for authoritative lifecycle management, fixed-rate simulation tick loops, typed zero-allocation `MessageRouter`, `GameFeature` API, session phase pipeline (Accept -> Auth -> PrePlay -> Play -> Leave), pluggable `MessageCodec`, and transactional `SaveScheduler` (#961).
- **Rebuilt backdrop blur on top of generic `ImagePassChain` and `:awake:engine:render:effects`.** Backdrop blur is now staged and executed without any backend-specific blur code (D40, Part of #957). The dual-filter Kawase blur pipeline (`BlurChain`, `BlurEffectShaders`, `BackdropBlurEffect`, `BackdropBlurReference`) executes multi-pass downsampling, upsampling, and frosted-glass compositing across transient render targets via the backend-neutral `ImagePassChain` layer. Panel coalescing (`BackdropGrouping`) batches and shares non-interleaved blurs in paint order and falls back cleanly under `EffectQuality.Off` or exceeded blur limits, fully verified with cross-backend pixel parity and CPU reference testing.

### Fixed

- **Small UI text lands on the pixel grid.** Each text line's start and baseline now snap to whole device pixels, so a stem or a flat glyph bottom is one solid pixel row or column instead of two grey ones, and a line box's leftover height no longer changes how the same text renders. Glyph advances stay fractional within the line, and text under a scale transform keeps sub-pixel positions so animated text still moves smoothly (`DrawScope.isDevicePixelAligned` says which). The em is a whole number of device pixels: at 125% and 150% display scale `13.sp` is 16 and 20 pixels rather than 16.25 and 19.5, and measuring and painting read the same rounded size. On Vulkan, `HHHH` at 12sp used to end on a row peaking at 215 to 230 of 255 with up to 188 on the row below, depending on the line height; it is now 255 and 0 for every line height. The software-rasterizer baselines that contain text moved by at most a pixel.
- **Small UI text is no longer soft on Vulkan.** The font atlas was uploaded with a mip chain, and at 11 to 22 pixels the sampler's automatic level of detail read mip 1 or 2 of a distance field, where averaging distances erodes thin stems. "Mesh Terrain Texture" at 11px had 13 solid pixels (at least 200 of 255) and now has 194. `ensureFontAtlas` samples the base level only (`TextureFiltering.BaseLevelLinear`), and the WebGPU font sampler no longer asks for a linear mip blend, though WebGPU only ever uploaded one level. The Vulkan baselines that draw text from an atlas are re-recorded.
- **Every keyboard key is polled on desktop.** `DefaultGlfwGameplayKeys` previously only mapped W/A/S/D, arrow keys, space, escape, and F1..F12, so letter keys (such as `I` for inventory or `N` for navigation) and digit keys were not forwarded to Awake `Input` on desktop. It now maps all letters A..Z, digits 0..9, F1..F12, Tab, Enter (including keypad Enter), Backspace, Delete, Home/End, PageUp/PageDown, and modifier keys without allocating on the frame loop.
- **Frustum culling drops degenerate planes safely instead of throwing.** `Frustum.planes` and `Frustum.intersects` now gracefully return empty planes / false when aspect ratio is `NaN` or non-positive (such as during window minimization or initial window creation), and silently ignore degenerate normal vectors rather than throwing `IllegalArgumentException` in `Plane.through`.
- **Smooth multi-snapshot remote player interpolation and low-latency audio playback.** `SnapshotInterpolator` now retains a rolling history buffer of recent snapshots (up to 16 snapshots, zero allocations) to bracket interpolation targets across network tick arrival jitter, eliminating holding and snapping artifacts when interpolating remote entities at 20 Hz ticks with a 100 ms delay buffer, and decoupled render polling from network packet arrival loops. `WavDecoder` now skips exactly 6 bytes past `sampleRate` in 16-byte format chunks, correctly reading 16-bit PCM `bitsPerSample` without corrupting duration and frame metrics. `JvmAudioPlayer` pools and rewinds reusable open audio clips for repeated sound effects (such as footsteps), bypassing native audio line allocation and open latency.

## [0.17.0] - 2026-10-18

### Added

- **Build canvas prefabs in code.** `canvasPrefab(guid, name) { ... }` builds a `ScenePrefab` of `canvas_element` nodes with a typed setting for every field (`Dp` sizes and offsets, an `Sp` font size, `Color` colours) and a function for each kind, so a plugin's HUD covers anchors, layout, text keys, bindings, actions, nine-slice styles, bars, sweeps, steppers and the controls kit. It validates what it builds, and `CanvasPrefabs.toJson` writes the file an editor saves, which loads into a world and saves back unchanged. A new `canvas_element.elementId` gives an element a stable id: `World.findCanvasElement(root, id)` finds it under one placed copy, whatever its name or the copy's, and `ScenePrefab.findCanvasNode(id)` finds it in the prefab. `Color.toHex()` writes the canvas hex form, `#RRGGBB` when opaque and `#RRGGBBAA` otherwise, and `DpSerializer`, `SpSerializer` and `ColorHexSerializer` in `awake:core:schema` save typed sizes and colours as numbers and hex (#889).
- **Compile a definition's formulas together, and declare variables in data.** `FormulaSet.Builder` in `awake:core:expression` takes a definition's formula and condition slots, each with a path such as `combat.chances.miss`, its variables and whether it has a random source, and compiles them all: `compile()` gives every compiled slot or every `FormulaSetProblem` (path, source, kind, message and position), and `build()` throws one `FormulaSetException` listing them, one per line. A slot without a random source rejects `random()` when it is compiled, with the new `FormulaProblemKind.RandomUnavailable`. A game declares typed variables in its own data with the serializable `FormulaVariableDeclaration`, which `FormulaVariables.Builder.declare(declarations, prefix = "attacker.")` adds; `FormulaVariables.isValidName` and `validateName` check a name and say why it is not valid (#950).
- **A canvas Button can be an action button.** Its new `button` settings (`CanvasButton`) fire `action` on a `Tap` or the moment it goes `Down`, report `consumeDown()`, `consumeRelease()`, `consumeLongPress()` and `heldSeconds`, and press a `longPressAction` and a `releaseAction` in a played project. Its live `cooldown` (0 to 1) sweeps a shade over it and its `charges` show in a badge, set from code or bound with `bind.cooldown`, `bind.cooldownMax`, `bind.charges` and `bind.enabled`; a cooling button with no charge left takes no press, and `consumeReady()` says when it is usable again. `enabled: false` disables a Button, drawn in the new `style.disabled` look. Each action button follows only the pointer that landed on it first (#878).
- **A mobile controls scene, and buttons that run their own cooldown.** The game UI guide has a complete touch layout to start from: a floating stick that runs at its edge, a look area that turns the camera, and a cluster of a jump button and two skills with cooldowns, one dragged to aim, shown by the device last used in the `MinimalFlat` theme. An action button's new `cooldownSeconds` starts its `cooldown` at 1 each time it fires and runs it down to 0 over that many seconds, with no code (#878).
- **Every part of an on-screen control is a themable slot.** A stick's `base`, `knob`, `sprintRing` and `arrows`, an action button's `background`, `icon`, `label`, `cooldown`, `charges`, `aimCursor`, `aimRange` and `cancelZone`, and a look area's `feedback` are each a `CanvasSlot`: a style, images (single, nine-slice, atlas, per state, or `frames` played as a sprite animation), or a custom composable registered with `canvasSlotContent` and given the control's live state. Each `CanvasControlState` (`Idle`, `Pressed`, `Held`, `Disabled`, `CoolingDown`, `Ready`, `Aiming`, `Cancelling`) can change a slot's style, scale, opacity or frames, faded in over its `transitionSeconds`. `canvas_controls.theme` (`CanvasControlTheme`) restyles every control at once from a built-in preset, `MinimalFlat`, `Glass` or `Textured`, `@name` colour and image tokens, and a skin, and an element's own `skin` styles just that control. `canvas_controls.playerLayout` (`CanvasPlayerLayout`) scales, moves and fades controls by their new `controlId`, saved with `toJson()`. `previewState` shows one state for an editor's preview (#878).
- **Action buttons drag to aim.** A canvas Button's `button.aim` (`CanvasAim`) makes a drag away from it aim, as a `Direction` or a `Ground` target out to its `radius`, past a `deadZone`, and letting go fires its `action` with that aim wherever the thumb is. While it is dragged, the element reports `aiming`, `aimX` and `aimY`, and the canvas draws the reach, a cursor and a `cancel` zone; letting go over the zone cancels the shot (`consumeAimCancel()`). A played project pushes the aim to its axis `aimAction`. With `lockTarget`, a code-set `aimLock` (`CanvasAimLock`) locks the aim onto a target the game picks, named by `aimTarget` (#878).
- **Touch controls show by the device last used, and every control is a thumb's size.** A scene's new `canvas_controls` component (`CanvasControls`) sets `touchVisibility`: `Auto` shows `touchOnly` elements once a finger touches the screen and hides them once a controller, a key or the mouse is used, switching live, while `Host`, `Always` and `Never` keep or override the host's choice. core:input's new `InputDeviceTracker` follows the `InputDevice` last used, and `SceneAppLifecycleRuntime.lastInputDevice` reports it. A stick, action button or look area hidden mid-press lets go of its pointer, and one drawn smaller than `minTouchSize` (44 dp by default) still takes a touch up to that size around its centre (#878).
- **A Joystick has modes, a dead zone, a response curve and a sprint threshold.** A canvas Joystick's new `joystick` settings (`CanvasJoystick`) make it `Fixed`, `Floating` (the pad appears where the thumb lands in the element's zone) or `Dynamic` (dragged along past its reach), with a `radius`, `deadZone`, a `Linear`, `Quadratic` or `Cubic` `response` or a `curve` of points, `Four` or `Eight` way `directions`, `snapBack`, and an idle fade. Past its `sprintThreshold` it reports `sprinting` and `consumeSprintStart()`, and a played project holds its `sprintAction`. Each stick now follows only the pointer that landed on it first, so a second thumb pressing a button never moves it, and a fixed stick deflects from its centre wherever the thumb lands rather than from the touch point. Older scenes read unchanged (#878).
- **A canvas look area and a button cluster layout.** The new `LookArea` kind is a region where one thumb's swipe looks and two thumbs pinch to zoom, read through `consumeLook()` and `consumeZoom()` and shaped by its `look` settings (`CanvasLook`: `sensitivity`, `invertX`, `invertY`, `pinchZoom`, `zoomSensitivity`). In a played project its swipe turns the active camera rig and its pinch zooms it, and each is pushed to the axis actions it names. `CameraRig.turnBy` and `CameraRig.zoomBy` turn and zoom a rig from code. An element's new `cluster` (`CanvasCluster`) places its children as a button cluster: the first on a pivot and the rest on an arc around it (#878).
- **Nine-slice frames for high-density art, hollow frames, and bars that keep their caps.** `ImageFill` and a canvas `CanvasImage` take `pixelsPerDp`, so art drawn at 2x keeps its corners and tiles at the same size on screen, and `hollow`, which leaves the centre out so a frame shows what is behind it. `drawImageFillBar(fill, value, direction)` draws a fill from any edge with both end caps whole at every value above 0, and a canvas Bar's new `style.fillImageMode` `Capped` draws its fill that way. Editor hosts get `InspectorFieldScope.imageSlices` and `ImageSlices`, the hook for editing a picture's region and slice guides on the picture itself (#880).
- **`awake validate --code` opens a project with its own code, as an editor does.** Given the project's built classes or jars, `validate` loads each plugin's `capabilityClass` in a class loader of its own whose parent holds Core, and checks it is a `SceneCapability` with the plugin's id. It then opens every scene with those capabilities through the new `checkProjectOpens` in `awake:project:runtime`: decoded with the project's registry, prefabs expanded, every component known, instantiated, loaded with its content and physics world, and its systems run a step. Each scene and prefab is saved, reopened and compared, and saved again to the same text. Last, the project closes, every physics world it made must be destroyed, and the project's code must not stay loaded. Each problem comes with its file, node path and code, and any error exits 1. Plain `validate` now also checks the engine version the manifest needs and each asset-lock pin's size and SHA-256 (#926).
- **A host without a frame loop plays any of a project's scenes.** `LoadedProject.switchTo(path)` moves a loaded project to another of its scenes the way a `SceneSwitch` does inside `runProject`: the scene loads with the project's registry, capabilities, content and physics world factory, then the scene it leaves is closed and its physics world destroyed. A test, a server or a project check can now open each scene with its capabilities, with no rewritten manifest. A path that leaves the project, names no file or doesn't load throws `IllegalArgumentException` and leaves the playing scene as it was; a closed project, or one `runProject` plays, refuses with `IllegalStateException` (#925).
- **Sprites turn about a pivot, draw on named sorting layers, and play their clips in `sceneSystemsFor`.** A `sprite`'s new `pivot` (a fraction of its frame from the bottom left, the centre by default) is the point placed at the node, which it turns and scales about, for every frame of its sheet; a flipped sprite mirrors about it. The project manifest's new `sortingLayers` lists named layers back to front, and a `sprite` or `tilemap` names one in `sortingLayer` (`"Default"` by default): a later layer draws over an earlier one, and `sortOrder` orders within a layer, then depth from the camera. A layer the list leaves out draws on `Default` and is a warning when the project loads; a project without the list draws as before. The render contract gains `sortLayer` on `GpuDrawRequest` and `PreparedDraw`, and `SceneAppLifecycleRuntime.sortingLayers` carries the project's layers to the sprite and tilemap draws. `sceneSystemsFor` now runs `SpriteClipSystem` for a scene with `sprite_clips`, so an editor's Play advances them; `runProject` leaves it out when the app's infrastructure already runs one, which `SceneAppLifecycleRuntime.hasInfrastructureSystem` reports (#934).
- **A radial sweep, a game-style progress bar and a number stepper, in Compose and on the canvas.** `ui:shadcn` adds `ShadcnRadialSweep` (a pie or ring from 0 to 1, a start angle, either direction, cut to any `DrawShape`), `ShadcnProgressBar` (horizontal, vertical or radial, with a trailing fill, segments or ticks, a label, and nine-slice art whose caps stay whole) and `ShadcnNumberStepper` (minus and plus around an editable field, min, max and step, a hold that repeats, and keys). On the canvas, a `Bar`'s new `bar` settings do the same, and the new `Sweep` and `Stepper` kinds take `sweep` and `stepper` settings; each binds through `bind.value`. The action button's cooldown sweep is now the same drawing. They share `sweepPath` (`core:graphics2d`), `TrailingValue` and `animateTrailing` (`compose:foundation`), and `NumberStepping` and `HeldStep` (`core:input`), which also map a controller's pad to steps (#888).

### Changed

- `SceneColor.toHex()` rounds each channel to the nearest 8-bit step, as `Color.toHex()` and the editor do, instead of rounding down, so hex text reads back to the same text: a half now writes `80`, not `7F` (#889).
- **A large scene canvas no longer re-sorts every element and re-indexes every named node each frame.** `SceneCanvas` keeps its hierarchy order from frame to frame and sorts again only when an element, a node above one, or where the world stores one of their `Transform`s changes; and it keeps the index of nodes by `Name` that followers, Views and binds look their node up in, building it again only when a lookup finds it out of date, at most once a frame. A HUD of 3,460 elements, mostly in closed windows, over 15,000 named nodes went from 13.4 ms to 1.8 ms a frame on a desktop JVM. A name several nodes share now resolves to the one the index found first for as long as that node keeps the name.
- **WebGPU uploads on the web no longer cross into JS once per value.** On Kotlin/Wasm the backend's texture, mesh, font-atlas, instance-buffer and uniform uploads made their JS `ArrayBuffer` one element at a time; they are now stored into wasm linear memory, a word per store, and copied out in one call. A 1024x1024 RGBA texture's buffer took 58 ms and now takes 3 ms in Chrome, which shortens the frame that attaches a newly loaded model's textures, or a terrain layer or a font.

### Fixed

- **The network demo's browser client loads again under Kotlin 2.4.20.** Ktor 3.5.1 brought kotlinx-io 0.9.0, whose wasm Node helper reads a bare `import.meta` that Kotlin 2.4.20's webpack no longer rewrites, so `samples/net-demo`'s page and its `wasmJsBrowserTest` failed with "Cannot use 'import.meta' outside a module". The repository's Ktor moves to 3.5.2, which brings kotlinx-io 0.9.1, and CI now runs net-demo's browser tests (#915).
- **The node graph canvas allocation ratchet gives the same answer on every run.** `NodeGraphCanvasFrameProbe` read anywhere from 346,920 to 385,384 bytes per frame on one commit, because how many of the frame's temporaries the JIT's escape analysis removed changed from one JVM to the next. It turned main red with no regression. The probe now runs with escape analysis off and counts every byte a frame allocates: 606,856 and 521,552, identical across runs and windows. It keeps warming until two windows agree, logs each window with their spread, and fails only when every window is over the limit. Its limits are re-based for the new count (#945).

## [0.16.0] - 2026-10-18

### Added

- **Perception in scenes, through physics, at scale.** The `perceiver`, `perceivable` and `factions` scene components (`ScenePerceiver`, `ScenePerceivable`, `SceneFactions`) put perception in scene documents, and a played project runs it for them: entities are placed and faced by their transforms (`TransformPerceptionSpace`), and sight is blocked by the physics world when there is one and by the navigation grid otherwise. `PhysicsLineOfSight` in `awake:ai:behavior` answers line of sight with physics rays, seeing past the viewer's own body and counting the target's as reaching it. `PerceptionSystem` buckets perceivable entities into cells once per update (`indexCellSize`), so a look reads only those within its reach, and takes a `sightBudget` that stops looks once that much time has passed in an update, beside `maxSightUpdates`. `LineOfSight.isClear` now also receives the `World`, so a physics answer can find each entity's body (#877).
- **AI agents perceive: sight cones, line of sight, hearing, memory and factions.** In `awake:ai`, a `Perceiver` sees within a focus cone and a wider peripheral cone (`SightSettings`), through a pluggable `LineOfSight`, hears `SoundEvent`s within a range scaled by loudness and muffled when blocked (`HearingSettings`), and keeps a `PerceptionMemory` of each entity's last known position and time that forgets after `forgetAfter` seconds and snapshots to data. A `FactionTable` of hostile, neutral and friendly relations decides how it regards what it perceives. `PerceptionSystem` runs it on a budget: each perceiver looks every `updateInterval` seconds, staggered, and at most `maxSightUpdates` look per update, fairly in turn; 1,000 agents among 1,000 targets cost about 0.6 ms an update on a desktop JVM. It writes the target, its position, whether a hostile is in sight, how many, and the latest noise to the agent's blackboard under configurable `PerceptionKeys`, and the registry gains the `ai.perception.sees`, `ai.perception.remembers` and `ai.perception.heard` conditions. All settings are `@Serializable`. `NavFieldLineOfSight` in `awake:ai:behavior` takes line of sight from a navigation grid, through the new `NavField.hasLineOfSight(from, to)` in `awake:navigation` (#877).
- **Behaviour trees and state machines can be data.** `BehaviorTreeDefinition` and `StateMachineDefinition` in `awake:ai` are `@Serializable` documents a game authors as JSON, read with `AiDefinitionJson` (versioned, with `AiFormatMigration`s for older formats). Each node or state names a kind registered in an `AiRegistry`: an id, a typed `@Serializable` parameter class and a factory. `compileTree` and `compileStateMachine` check a whole definition and list every problem with where it is, such as an unknown kind (with the closest known one), a misspelt or missing parameter, the wrong number of children, or a transition with no trigger. Core registers `ai.sequence`, `ai.selector`, `ai.parallel`, `ai.inverter`, `ai.repeat`, `ai.cooldown`, `ai.timeout`, `ai.succeeder`, `ai.wait`, `ai.status`, `ai.compare`, `ai.has`, `ai.chance`, `ai.set`, `ai.copy`, `ai.remove`, `ai.add`, `ai.emit` and the state kind `ai.state`; a game adds its own with `register`, `action`, `condition` and `state`. A running `BehaviorTree`, an `AiStateMachine` and a `Blackboard` snapshot to data and restore exactly, a restored machine without entering its state again, and `ai.chance` draws from a per-tree seed, so runs repeat. Blackboard values are typed (`BlackboardValue`). For editors, `parameterSchema` describes each kind's parameters, `behaviorTreeNodeRegistry()` and `toNodeGraph()` bring trees into `awake:node-graph`, and `BehaviorTree.statusOf(path)` reports what each node returned on the latest tick. `BehaviorTreeSystem` and `AiStateMachineSystem` take an `AiEventSink` for emitted events, and `StateTransition` takes `afterSeconds`. `awake:ai` now depends on `awake:core:math`, `awake:core:schema` and `awake:node-graph` (#875).
- **Data-driven AI walks, and scenes name their trees and machines.** `registerSpatialKinds(placement)` in `awake:ai:behavior` adds `ai.move-to`, `ai.follow`, `ai.flee`, `ai.wander`, `ai.face`, `ai.distance` and `ai.in-area` to an `AiRegistry`. They target a blackboard key holding an entity or a position, such as `perception.target`, or a fixed point, and the moving ones route through the agent's `PathRequest` as patrol and chase do. `AgentPlacement` gains `face`, which `TransformAgentPlacement` and `MovementAgentPlacement` answer by setting the yaw. The new `behavior_tree` and `state_machine` scene components (`SceneBehaviorTree`, `SceneStateMachine`) name a definition file. A played project reads and checks every such file when it loads, refusing one with a problem and naming the file and node, then runs the trees and machines with Core's and the spatial kinds. Outside a project, `AiDefinitionLibrary` in `awake:ai` holds compiled definitions by path and `AiDefinitionAttachSystem` in `awake:scene:ai` builds entities from it, rebuilding them when a file is loaded again (#875).
- **A visual editor can edit state machines.** `AiRegistry.stateMachineNodeRegistry()` describes machines as an `awake:node-graph` vocabulary, and `StateMachineDefinition.toNodeGraph()` and `NodeGraph.toStateMachineDefinition()` convert a machine to a graph and back. The graph has one machine node carrying its id and starting blackboard, wired to the initial state; a node per state, typed by its kind (`state/ai.state`) and carrying its name, parameters, enter and exit nodes and tree; and a node per transition, in order, wired from the state it leaves (unwired for an any-state transition) to the state it enters. States are known by their name, so an editor may give graph nodes its own ids, and every problem in a graph is listed together. `TransitionDefinition` gains `layout`, so a transition's place on the canvas is kept (#907).
- **A canvas tells a host the order it draws in and what is on top at a point.** An editor that picks a canvas element under a click had to copy `CanvasOverlay`'s rules: a child over its parent, a higher `order` over a lower one, and the later of two equals over the earlier. `canvasDrawOrder(items)` and `canvasItemAt(items, x, y)` now answer from those rules for any host's items, and `world.canvasDrawOrder(siblingOrder)` and `world.canvasElementAt(x, y, siblingOrder)` answer for a `World`, with the same sibling order `SceneCanvas` takes. `CanvasAnchor` and the canvas README now also state how a centred element lands on whole pixels: when the spare room is odd, the extra pixel goes on the right or at the bottom, so an editor can round the same way.
- **Canvas followers hide behind walls.** A follower whose `followRules.occlusion` is `true` now hides in a played project while a physics body stands between the camera and the point it follows, its followed node's own body, its character's, and a body the camera is inside left out. `PhysicsCanvasOcclusion` casts the rays within a budget: a new `canvas_follow_occlusion` component sets the most rays a frame, how many frames an answer stands, and the one collision layer they hit. The longest-waiting answers are cast first. `LineOfSightRays` in `awake:physics:api` is the budgeted, cached ray query behind it, for any caller with many askers a frame. `CanvasProjector.occluded(target, x, y, z)` passes the followed node, and a host with another answer, such as a depth read-back, sets its own `CanvasOcclusion` with `world.setCanvasOcclusion`. `CharacterController.body` exposes a character's own body.
- **Canvas followers scale to a crowd.** An element's new `followRules` keep many world-following elements cheap and readable. A follower wholly off the screen, behind the camera by its view depth, beyond `maxDistance`, or occluded through a host's `CanvasProjector.occluded` hook is left out. `scale` and `fade` curves size and fade it by distance, and with `pinToEdge` a follower whose target is off screen or behind the camera holds to the screen's edge, reporting `pinned` and `pinAngle`. A child with `followArrow` points to the target from there. A new `canvas_follow_limit` component, or `CanvasOverlay(followLimits = …)`, draws at most `max` of a group, keeping the nearest, the highest `priority`, or the highest `followScore` game code sets. `CanvasFollowerPool` hands follower entities out and takes them back hidden, so damage numbers and name plates make no entities as they come and go. `CanvasResolver.project` and `CanvasProjector.projectFollow` report a `CanvasProjection` with depth, distance and whether the point is behind the camera. A scene saved before these draws its followers as before, except that one wholly off the screen is no longer composed.
- **The scene canvas keeps clear of a notch, and a physical-size HUD is true to the screen, on every platform without host code.** Each window host now reports the safe area and the screen's real dots per inch to the engine. Android reports its system bars and display cutout plus its display metrics' dpi. iOS reports its view's safe area. The browser reports `env(safe-area-inset-*)`, and the templates' and engine showcase's pages now set `viewport-fit=cover`. A desktop window reports the dpi of the monitor it is on. Each `AppFrame` carries them as `safeArea` (`DisplayInsets`) and `dpi` (0 where unknown), and `WindowLifecycle.setSafeArea`/`setDpi` are how a host reports them. `SceneAppLifecycleRuntime` hands them to the canvas unless a host sets `canvasSafeArea` or the new `canvasDpi`; `canvasSafeArea` is now nullable, and null uses the platform's. `CanvasOverlay` and `SceneCanvas` take the dpi a `ConstantPhysicalSize` `canvas_scaler` uses.
- **A HUD fits every screen: a scaler, a safe area, and a layout that places UI on a point.** A scene's new `canvas_scaler` component, the saved form of `CanvasScaler`, works the canvas's scale out from the screen each frame: `ScaleWithScreenSize` from a reference size and a `match` between following the width and the height, `ConstantPixelSize`, or `ConstantPhysicalSize`, held by `minScale` and `maxScale` and times a player's `playerScale`. `CanvasOverlay(safeArea = CanvasInsets(…))`, `SceneCanvas(world, safeArea = …)` and `SceneAppLifecycleRuntime.canvasSafeArea` keep anchored elements clear of a notch, rounded corners or a home indicator, and an element's new `safeArea` field, `true` by default, opts a backdrop out. `PointAnchor(x, y, pivot, offsetX, offsetY)` puts any Compose content's pivot point, such as its bottom centre, on a point of its box. A scene saved before these loads and draws as it did.
- **Formulas as data: a safe, deterministic expression language (`awake:core:expression`).** A game can now write a number as a formula string in its data, such as damage from attack and defence, an experience curve or a drop weight, and a plugin takes it as a `Formula`, the same interface Kotlin code implements. `Formula.compile` parses once, checks the formula against the variables a plugin declares with `formulaVariables { }`, folds its constant parts, and evaluates without allocating. The language has numbers, `+ - * / % ^`, comparisons, `and`/`or`/`not`, `if(c, a, b)` and a fixed set of functions (`min`, `max`, `clamp`, `floor`, `ceil`, `round`, `abs`, `sqrt`, `pow`, `log`, `lerp`, and `random` drawing from a caller-supplied seeded source); it has no loops and reaches nothing else. Every problem carries a kind, message and position, `Formula.check` lists them for an editor, and `FormulaSerializer` validates a formula as data loads. `log` and `^` are computed from IEEE operations every target rounds alike, so a server and its clients get the same bits on the JVM, Android, iOS and wasm. Limits on length, nesting and size bound every formula, and `UndefinedMath` chooses whether `x / 0` and similar give 0 or throw.
- **Input actions take modifier chords, and a player's bindings are data that can be rebound at run time.** A `ButtonAction` now takes `chords` beside its keys and pointer buttons: a `KeyChord` such as Shift+1 or Ctrl+Alt+K, or a `GamepadChord`, a controller button pressed while a shoulder or trigger is held. Bindings on the same key resolve across every action: the chord whose modifiers were held when the key went down wins, the most specific first, and keeps the key until it is released, so Shift+1 does not also fire 1, and Ctrl+S bound to saving does not walk the player back on an S axis. A chord's `extraModifiers` says whether other held modifiers stop it (`Block`, the default) or not (`Allow`); a plain key allows them, so existing single-key bindings behave as before. `InputActions.bindings()` returns an `InputBindings` that saves and loads with kotlinx.serialization (`"type": "button"`/`"axis"` per action, `"type": "key"`/`"gamepad"` per chord), `rebind` and `rebindAll` change bindings while the game runs, keeping each action's trigger and toggle state, and `actionsBoundTo` says what a new chord would clash with. `ButtonBinding.describe()` gives each binding's modifiers and control, typed, for a label formatter. Controllers come in as `GamepadButton`, named by position, through `Input.setGamepadButton` and the snapshot's `gamepadButtonsDown`/`Pressed`/`Released`; no built-in host reads a controller yet. `ButtonAction` and `InputSnapshot` gained constructor parameters at the end, so code compiled against the old constructors must be recompiled.
- **Every built-in host reads a controller.** Desktop reads one through GLFW's gamepad API while its window has focus, Android through a controller's key and joystick events (hat d-pad and analog triggers included), the browser through the Gamepad API once a frame for a controller in the standard layout, and iOS through GameController's extended gamepad. Each writes it into `Input.setGamepadButton` by button position and releases every button when the controller goes away. `GameplayInput` now passes controller buttons to the input actions, so a `GamepadChord` on an action fires in a played scene. `Input.setGamepadButtons` and `Input.releaseGamepadButtons` let a host of its own do the same (#887).
- **A scene's `input_actions` take chords.** A button action's new `chords` holds key chords such as Ctrl+1 and controller chords such as a shoulder held with a face button, in the same JSON form as a saved `InputBindings`. A chord is validated like a key: one bound to two actions is refused, and a chord with no modifiers is the plain key. Exporting a scene now keeps the chords a player rebound while it ran, where it dropped them before. A scene written before chords loads as it did (#887).
- **Plugins ship default text a game overrides, Compose UI reads the active table, and keys and buttons have names in the player's language.** `Strings.addSource(source, layer)` adds a layer of tables: the game's own (`StringLayer.Game`) win over a plugin's defaults (`Plugin`), which win over Core's built-in text (`BuiltIn`). Each locale's table is the layers merged key by key, and the locale comes before the layer, so a plugin's Korean shows for a Korean player while the game's English overrides the plugin's English. `removeSource` takes a layer away. The new `compose:localization` module gives Compose UI `LocalStrings`, `stringResource(key, args)`, `LocalInputLabels` and `ProvideStrings`; text shows a new locale on the frame after `setLocale`. `InputLabels` names keys, mouse buttons, controller buttons (`GamepadButton`, in a `ControllerLayout`), and the chords and bindings `core:input` describes (`binding(BindingDescription)`, `chord(InputChord)`, `bindings(ButtonAction)`), in the player's language and `ShortcutStyle` (`Ctrl+Shift+K` on Windows, `Control+Shift+Cmd+K` on Apple platforms), with built-in English, German, French and Spanish names that a game overrides through `input.*` keys. `core:localization` now depends on `core:input` through `api`.
- **Messages write numbers the player's way, and pick a branch by ordinal.** `{n, number}` now writes a number with its locale's separators and minimum grouping (`1,234.5`, `1.234,5`, `1 234,5`, and `1234` in Spanish), and takes the styles `integer`, `percent` (`45 %`, `%45`) and `compact` (`1.2K`, `1,2 Mio.`, `1.2万`, or ICU's `::compact-short`). A plural's `#` is written the same way, so `1,000 items` in English and `1.000 Punkte` in German; a plain `{n}` is unchanged. `{rank, selectordinal, one {#st} two {#nd} few {#rd} other {#th}}` picks a branch by the CLDR ordinal category, through the new `OrdinalRules`. The new `NumberFormat` and `NumberStyle` write numbers outside messages. The data is Unicode CLDR 48's for every language `PluralRules` covers, generated by `./gradlew :awake:core:localization:generateCldrNumberData`; another language uses CLDR's root format. `MessageFormat.format` gains `ordinals` and `numbers` parameters and a `format(arguments, locale)` overload, and `Strings.load` an `ordinalRules` parameter. Code that called `MessageFormat.format` with only plural rules now writes `#` with CLDR root grouping (`1,000`).
- **A many-followers showcase to measure world-following UI.** The engine showcase's new `many-followers` demo puts name plates over 100 to 1,000 walking cubes. The plates are culled, capped, scaled, faded, pinned to the edge, and hidden behind walls by physics rays. It has an on-screen frame-time readout. A benchmark sweep (Debug → Run benchmark, or the `benchmark` launch option) prints one `BENCH` line of frame-time, UI and CPU percentiles per follower count, with occlusion on and off. The showcase now takes launch options on every platform: Android intent extras, iOS scheme environment variables (`AWAKE_SHOWCASE…`) and a browser query (`?showcase=…&benchmark=true`), as well as the desktop's `-P` properties.
- **`SceneLoader.fromWorld` writes siblings in a host's order.** It wrote a node's children, and the roots, in the order the world stores their `Transform`s, so an editor whose hierarchy lets siblings be moved had to sort the exported document itself, matching each node back to its entity. It now takes an optional `siblingOrder: Comparator<Entity>`, as `SceneCanvas` does: siblings are written in that order, and those it calls equal keep the world's. Without it, nothing changes.
- **A scene reloads a sprite or tilemap texture it forgets, so an edited image redraws.** A texture was kept for the runtime's lifetime once loaded, so an image edited on disk never redrew, one that failed and was then fixed was never tried again, and another project played in the same runtime with the same paths drew the first one's images. `SceneAssetLibrary.forgetTexture(name)` and `forgetTextures()` now forget one texture or all of them: the sprites and tilemaps destroy what they uploaded from it, each resolver drops what it kept (`SceneAssetResolver.forgetTexture` and `forgetTextures`, which `AssetSourceTextureResolver` implements, dropping a load still in flight), and the next frame asks again, reading the file again. A host calls them on the frame thread when a file changes or its files switch to another project. `SpriteRenderBatch` gains `forgetTexture(name)` and `forgetTextures()`.
- **A scene's sprites and tilemaps draw textures from a project's files, loaded when first drawn.** A scene drew a `sprite` or `tilemap` only from a texture registered by name when it was built, and threw `No scene texture named ... is registered` on every frame for any other, so a host whose textures are project files loaded later, such as an editor, couldn't draw them. `SceneAssetResolver.texture(name)` now supplies one as a `SceneTextureLoad` (loaded, loading or failed), and `AssetSourceTextureResolver` reads and decodes each from an `AssetSource` off the frame the first time it is drawn; `runProject` installs one with the project's files. A registered texture still comes first. A texture not loaded yet draws nothing and is logged once as not drawn yet, then draws from the frame it arrives; one that fails to load, or that nothing supplies, draws nothing and is logged once as an error. Neither throws. `SpriteRenderBatch` and `TilemapRenderBatch` take a resolver that returns null for a texture not available yet, and ask again on the next frame.
- **An editor's Play loads Core's content for a scene it switches to, every kind.** An editor holds Core's content for the scene it edits. When Play switched to another scene through a `SceneSwitch`, it had to load that scene's content one kind at a time, and a kind it missed didn't draw: a level's shader effects stayed blank after a menu loaded it. `loadCoreSceneContent(scene, files)` now reads everything Core's own capabilities load for a scene and nothing of a game's. `SceneContent.plus` and `ShaderEffectAssets.plus` lay the editor's own content, such as the documents being edited, over it. `ShaderEffectSystem` also tells apart a document that failed to load, now listed in `ShaderEffectAssets.failed`, from one that hasn't been loaded yet: it reports the second once, as not drawn yet, rather than as an error, and draws the effect once the document arrives.
- **A trackpad pinch is a typed gesture, on the web and on macOS desktop.** `InputSnapshot.pinch` is a `PinchGesture`: the frame's zoom `scale` (above 1 zooms in, and steps multiply), `zoomDelta` (`ln(scale)`), and the `focusX`/`focusY` it zooms about. A host feeds it with `Input.addPinch`. In the browser, a pinch still arrives as Ctrl held with a scroll (#905), and now also as `pinch`, whose `zoomDelta` equals that frame's `scrollDeltaY`; a Ctrl+wheel with Control really held is not a pinch. Safari's `gesturestart`/`gesturechange`/`gestureend` arrive as `pinch` and no longer zoom the page. On macOS desktop the trackpad's magnify gesture, which GLFW does not report, arrives as `pinch` about the cursor. Read the pinch or the scroll, never both: on a frame with a pinch, zoom by it and ignore that frame's scroll. `GameplayInput.pinch` withholds it while the UI holds the pointer or a modal is open, and `CameraSystem` and `CameraInputProcessor` zoom by it in place of that frame's scroll (#891).
- **A texture can be forgotten from any thread.** `SceneAssetLibrary.forgetTexture` and `forgetTextures` run on the frame thread, and a host's file watcher runs on its own. `requestForgetTexture(name)` and `requestForgetTextures()` are safe from any thread: the scene runtime applies them at the start of the next frame, before its systems and draws run. A host that drives the library itself applies them with `applyRequestedForgets()`. `TilemapRenderBatch` takes an optional `UndividedTextures`, which layers share to log an atlas once between them.

### Changed

- **The starter templates git-ignore Awake Studio's editor state.** Awake Studio writes per-project editor state, such as the 2D view's camera, to `.awake-editor.json` at a project's root. The game, project and plugin templates' `.gitignore` now list it, so a project made from them doesn't commit one person's view of it.

### Fixed

- **A sprite sheet or tile atlas that doesn't divide into its cells is logged once and not drawn, instead of throwing.** `SpriteRenderBatch` and `TilemapRenderBatch` threw on every frame when an image's size didn't divide into the sprite's or tilemap's columns and rows of whole pixels, which a file-backed texture first shows at run time. That sprite or tilemap is now not drawn, the sheet is logged once with its size and grid, and everything else draws. `TilemapRenderBatch` takes the atlas's name for that log line.
- **A stroked closed circle, ellipse or arc path draws as an outline instead of a filled disc.** A full arc ends a float's rounding away from where it began, so closing it added a segment a few millionths of a pixel long, and that segment's direction was noise. Offsetting it folded the stroke's inner edge back on itself, so the hole was lost and the whole shape filled. The stroker now merges points less than a thousandth of a pixel apart before it offsets a contour, so zero-length segments, a repeated point included, join their neighbours with no fill and no spike. This holds at any stroke width, for every join and on every backend, since they all stroke through `strokeToFillPath`.
- **A wrapping `FlexBox` sizes its `Text` items by their real wrapped height.** `Text` reported no intrinsic height, so a FlexBox column gave every label none, a wrapping row planned its lines as if they held only the fixed-size items, and `alignContent` placed and stretched lines from those planned heights, so rows overlapped or were clipped. `Text` now answers its min and max intrinsic height at a width with the height it measures there, line breaks at the width a parent planned from its intrinsic width no longer push the last word onto a second line, and `FlexBox` plans each line at its items' final main sizes, places lines by what its items measured, shares a stretch's leftover pixels instead of dropping them, and reports intrinsics for its direction and wrap instead of summing every child's width.
- **A malformed glTF or GLB file fails promptly with one typed error instead of hanging, exhausting memory or throwing whatever broke first.** `GltfParser` trusted the counts, lengths and indices a file declared: a GLB chunk length of `0xFFFFFFF8` looped forever, an accessor `count` allocated its array before anything checked the buffer could hold it, and a bad buffer, bufferView, accessor, node or skin reference threw `IndexOutOfBoundsException` partway through an import. Every parse now checks the GLB header and chunk lengths and alignment, the JSON size, buffer and bufferView ranges, accessor count × stride × size against the bytes present in overflow-safe arithmetic, index values against the vertex count, sparse substitutions, base64 payloads, inverse bind matrix and keyframe counts, and the node hierarchy for out-of-range children, shared parents, cycles and depth, before it allocates or reads. Any failure throws `GltfFormatException`, an `IllegalArgumentException` whose `location` names where in the file the problem is (`accessors[3].count`, `glb.chunks[1].length`, `nodes[7].children[0]`). The parse functions take `GltfLimits` to bound JSON size, accessor count, total decoded bytes and node depth, and read sparse accessors, which they used to reject or ignore.
- **A corner-anchored heightmap stays where it is through an edit.** `Heightmap.mutableCopy()` and `MutableHeightmap.snapshot()` left out the map's `GridOrigin`, so the copy fell back to centred: a corner-anchored terrain moved half a map on the first edit made through a copy, such as an editor's sculpt stroke, and `heightAtWorld` read the wrong place. Both now keep it, and `MutableHeightmap` has an `origin`, centred by default.
- **A tile atlas that doesn't divide into its cells is logged once, not once for each tilemap layer.** The scene runtime's tilemap layers share one record of the atlases already logged, as the sprite sheets do. A forgotten atlas that still doesn't divide is logged again, once.
- **The starter templates show the pointer shape their UI asks for.** The game and project templates' desktop and browser mains didn't pass the app runtime's `cursor` to `runVulkanDesktopGame` or `launchWebGpuGame`, so a game made from them kept the default arrow over a text field or a resize handle. Their shared module now has `pointerCursorOf(game)`, and both mains pass it. The plugin template has no app, so it is unchanged.
- **A trackpad pinch reaches the app on the web.** A browser sends a pinch as a `wheel` event with `ctrlKey` set, and `BrowserCanvas`'s wheel listener forwarded neither the modifier nor `preventDefault()`, so a pinch zoomed the whole page instead. The wheel now holds the event's Ctrl, Shift, Alt and Meta in `Input` for the frame that reads it, as desktop's Ctrl+wheel arrives (a held `Key.Ctrl` beside the scroll delta), and the listener is non-passive and cancels every wheel over the canvas so the page neither zooms nor scrolls beneath the app. macOS desktop, where GLFW reports no magnify gesture, is still open (#891).

### Security

- **Kotlin 2.4.20, Netty 4.2.17.Final and jackson-core 2.18.11, past their published advisories.** Kotlin moves from 2.4.10 to 2.4.20 (CVE-2026-53914, unsafe deserialization of build cache metadata) in the version catalog, the templates and the standalone tools, and `build-logic` now takes its Kotlin and Android Gradle plugin versions from the catalog instead of hard-coding them. The game and project template servers, which a new game copies, and `samples/net-demo` hold Netty at 4.2.17.Final with `netty-bom` (CVE-2026-75595, an SNI routing bypass in `SslClientHelloHandler`), since Ktor 3.5.x still brings 4.2.16. `build-logic` constrains the jackson-core the Android Gradle plugin brings from 2.12.7 to 2.18.11 (CVE-2025-52999, CVE-2026-68494, CVE-2026-89425, parser denial of service).
- **The publish workflow refuses unexpected refs, runs with a read-only token and pins its actions.** A first job checks the ref before any other starts: only `main`, `release/**`, and `v*` / `vulkan-v*` tags made of `[0-9A-Za-z.+-]` publish, and every script reads the ref through `env:` rather than as `${{ }}`, so a tag name is never shell syntax. A Core release must also tag a commit on `main` or a `release/**` branch. The default token is `contents: read`; only the two jobs that create GitHub releases get `contents: write`. The Maven Central and signing secrets sit on the one step that uses each, not on the job, and every third-party action is pinned to a full commit SHA, moved by Dependabot. `scripts/central-upload.sh` asks Central whether a bundle's version is already published and uploads nothing if it is, so a re-run cannot send a release twice.

## [0.15.0] - 2026-10-17

### Added

- **Text steps by grapheme cluster, so an emoji is never split.** `core:text` gains `GraphemeClusters`, Unicode's extended grapheme cluster boundaries (UAX #29, Unicode 18.0) from a table generated from the Unicode Character Database and checked against Unicode's own `GraphemeBreakTest.txt`: a ZWJ family emoji, a skin-toned emoji, a flag, a keycap, a letter with its combining marks, a Hangul syllable spelled in jamo, an Indic conjunct and CR LF are one character each. `TextFieldState` moves the caret, deletes with Backspace and Delete, and selects one cluster at a time, and a caret or selection set inside a cluster moves to its edge. `Text`, `BasicTextField` and `UiFont.measureTextWidth` measure, paint and hit-test by cluster, so an emoji the font lacks draws as one missing-glyph box rather than one per code point, and a masked field draws one mask per character. `UiFont.ellipsize` cuts a line to a width with "…" between clusters. `TextFieldState.maxLength` limits typing, pasting and IME input, counting graphemes by default or `TextLengthUnit.CodePoints` or `Utf8Bytes` to match a server, and lets an emoji in whole or not at all; a canvas `TextField` sets it with `maxLength` and `maxLengthUnit`. `UiFont` gains `hasGlyph(codePoint)`, `glyphFor(codePoint, weight)` and `advanceFor(codePoint, glyphPx, weight)`, which `PackedUiFont`, `UiFonts.fallback` and `UiFonts.family` answer past U+FFFF, so a font loaded with CJK Extension B characters is found for them, and `Strings.loadFont` bakes fallback fonts by code point (`Strings.codePoints()`). `hasGlyph(Char)` keeps working for the Basic Multilingual Plane. Emoji still draw as missing glyphs until colour emoji fonts arrive.
- **A scene's text shows in the player's language, and a played project loads its `strings/`.** A `canvas_element` of kind `Text` or `Button` takes a `textKey` in place of `text`, and `textArgs` for its placeholders; a `bind`'s new `textArgs` reads an argument from a component field the game sets, such as a player's name or a count, each frame. The words are the key's text in the active locale and change the frame after `Strings.setLocale`, with no reload. A key no table has shows as the key and is logged once. `loadProject` reads the project's `strings/<locale>.json` tables through its files, as it reads scenes and assets, so they stay indexed by content hash: the device's locale's table and `strings/en.json`, the default, and another only when the game switches to it. `LoadedProject.strings` holds them, and `runProject` shows them in every scene it plays, with no game code; a project with no `strings/en.json` has none. `SceneCanvas` and `CanvasOverlay` take `strings`, and `SceneAppLifecycleRuntime` has `canvasStrings`, for a host that draws the canvas itself. Scenes saved before keyed text load unchanged, and save and load round-trip `textKey`, `textArgs` and `bind.textArgs`.
- **shadcn components have a Compact density.** A dense UI, such as an editor, used to pass a small size at every call, and inputs, selects, checkboxes, switches and menu rows had no smaller size to ask for. `LocalShadcnDensity` is a `CompositionLocal<ShadcnDensity>`, `ShadcnDensity.Default` when nothing provides one, so an existing UI is unchanged. Under `ShadcnDensity.Compact` every component's default size drops a step: buttons and button group members are 32dp (`Sm`) and inputs, input groups, comboboxes and select triggers 28dp with `px-2`; textareas start at 48dp; select, combobox, dropdown and context menu rows are 28dp; checkboxes and radios are 14dp and switches 28 by 16dp; toggles are 32dp and toggle group items `Sm`; tabs of every variant are `Sm`; table heads are 32dp and list rows (`ShadcnItem`, the command palette) `px-3 py-2`. Labels, field labels and descriptions are `text-xs`, and field, field group, field set and popover spacing tightens. A size passed explicitly still wins, so the `size` parameter of `ShadcnButton`, `ShadcnToggleGroup` and `ShadcnTabs` is now nullable and `null` means "follow the density". Colours, radii and the type scale do not change with density, and no baseline changes at `Default`. `ShadcnTabs` now applies its `size` to the `Pill` and `Line` variants as well as `Ghost`, which used to ignore it. The shadcn guide and README show the two densities side by side.
- **The project template shows localized text.** `templates/project` pins Core 0.14.0 and keeps its overlay's text in string tables, `strings/en.json` and `strings/fil.json`, read through `core:localization` with a plural message and a button that switches language while the app runs. Its README explains how to add a locale. The sample scene's own text stays in code until scene-level string keys ship in a release.

## [0.14.0] - 2026-10-17

### Added

- **An asset source can say whether a file is there without reading it.** `AssetSource` gains `exists(path)`. It has a default that reads the asset and reports whether the read worked, so existing sources, lambdas included, compile unchanged. `FileSystemAssetSource` asks the filesystem for the entry instead, `IndexedAssetSource` looks the path up in its index without fetching anything, and `LockVerifiedAssetSource` passes the question on. The project-load warning for a Load Scene naming a missing scene now uses it, so finding the target no longer reads it. A graph that several of a project's scenes use now warns as the first of them loads, not again for each.
- **Canvas elements of the same order draw in hierarchy order.** Two elements with equal `order` drew in the order their components happened to be made, so a label moved below another in the hierarchy could still draw underneath it. `SceneCanvas` now draws them as the hierarchy lists them: a node before the nodes under it, and an earlier sibling, with everything under it, before a later one, which is the order the scene saves them in. The one drawn on top is also the one a tap reaches, and a higher `order` still wins. An editor whose hierarchy can move siblings passes its own order as `SceneCanvas(world, siblingOrder = …)`.
- **A corner handle can show a diagonal resize cursor.** `PointerCursor` gains `ResizeNorthWestSouthEast` and `ResizeNorthEastSouthWest`, CSS's `nwse-resize` and `nesw-resize`, so `Modifier.pointerCursor` on a top-left or bottom-right corner, or on a top-right or bottom-left one, asks for the arrow that matches it. The desktop window shows them through GLFW 3.4's diagonal shapes; with a system GLFW older than 3.4, or a cursor theme without them, it shows the default arrow.
- **Localization: string tables per locale.** The new `awake:core:localization` module loads `strings/<locale>.json` tables through a project's `AssetSource`, one locale at a time and only when it is used, and `Strings.text(key, args)` looks a key up in the active locale, its parents (`pt-BR`, then `pt`) and the default locale. A missing key or locale shows the key or the default text and is logged once, never thrown. Text is ICU MessageFormat style: named `{placeholders}`, `plural` with Unicode CLDR rules for English, Spanish, Filipino, Korean, Japanese, Chinese, Russian, Arabic and a dozen more, `select`, and ICU apostrophe quoting. `strings.locale` is a `StateFlow`, `setLocale` switches at run time, and `systemLocale()` reads the device language on desktop, Android, iOS and the web. `LocaleFonts` and `Strings.loadFont` give a locale fallback fonts for scripts the UI font lacks, through the new `UiFonts.fallback` chain and `UiFont.hasGlyph` in `core:text`. The project-content index now covers `strings/`, and the engine showcase has a `localization` sample in English and Filipino.

### Fixed

- **A Load Scene naming a scene the project doesn't have warns as the project loads.** A blueprint's Load Scene whose `scene` path names no file of the project was only found out when the node ran and the switch failed. Each such node now logs one warning on the `blueprint` log as the project loads, naming the graph, the node and the path, and the project still plays. A `scene` wired from another node is only known when it runs, so it isn't checked.
- **A node moved by `Modifier.offset` shows its cursor, takes focus and scrolls where it is drawn.** A cursor request, a focus target and a scroll area were judged against the node's own box, which an offset leaves in place, so an offset handle showed its resize cursor, took a press and caught the wheel at the place it had left, and hid whatever lay under that place. They now follow the modifier chain as a click target already did: one declared after an offset is where the offset put it, one declared before stays with the node. A padding outside them still leaves the node's whole box, as before.
- **A Vulkan release finds the Windows library in its desktop jar.** The release's check that the bindings' desktop jar carries every platform's library looked for `libawake-vulkan` on Windows, where the library is `awake-vulkan.dll`, so it failed every Vulkan release since Windows joined the required platforms, before anything was published.
- **A browser canvas shows the pointer shape the UI asks for.** The web host never read a frame's cursor request, so a text field, a link or a resize handle left the browser's arrow in place. `launchWebGpuGame` (both overloads) and `runBrowserCanvas` take an optional `cursor` lambda, as the desktop hosts do, and set the canvas's CSS `cursor` from it when it changes: `default`, `ew-resize`, `ns-resize`, `nwse-resize`, `nesw-resize`, `pointer` and `text`. Pass `cursor = { runtime.cursor }`; without it the canvas keeps the page's own cursor. The UI and Compose showcases pass theirs.

## [0.13.2] - 2026-10-16

### Fixed

- **Desktop games start on Windows.** `awake:engine:window` and the Vulkan bindings shipped their natives for macOS and Linux only, so a desktop game on Windows stopped at "Native library 'awake-window' is not available for 'windows-x86_64'". Releases now build both on a Windows runner and carry `awake-window.dll` and `awake-vulkan.dll`, with GLFW 3.4 as `glfw3.dll` beside the window library, which `GlfwWindow` loads first so both share one GLFW. The Windows natives link the C runtime in, so a player needs no Visual C++ redistributable, only a Vulkan driver. Building them needs Visual Studio's C++ tools, CMake and the Vulkan SDK; GLFW is fetched by the build.
- **Up and Down in a focused single-line text field no longer walk the player.** Since 0.13.1 such a field lets Up and Down through to the game, so a chat line can step through its sent history, but the scene's input actions read them as well, and the default movement actions bind them to moving forward and back. Input actions now read no key while the UI has the keyboard (`ActionInputSource.keysWithheldFromActions`, which `GameplayInput` answers), while a system reading `GameplayInput.isDown` or `wasPressed` still sees the keys the field lets through.
- **A canvas TextField the game clears after a send stays empty, even when the line was typed the same frame as its Enter.** `consumeSubmit()` returned the whole line, but the typing hadn't reached `text` yet, so the game's `text = ""` looked like no change and the next frame put the sent line back. Submitting now writes the line to `text`, so clearing it afterwards empties the field.
- **A blueprint's Destroy takes the nodes under its target.** Destroying a node now also destroys its children and theirs, deepest first, freeing each physics body, as deleting a node in an editor does. Before, the children were left at the scene's root, still drawn where they were, such as a pickup's glow left behind when the pickup was destroyed.
- **Set Text and Set Visible say when the element they name isn't there.** A node whose `name` matches no node, such as a typo or a node renamed since, still does nothing, but now warns once, as a wired target that finds no one does since 0.13.1. It also warns when the named node has no canvas element.

## [0.13.1] - 2026-10-16

### Fixed

- **The WebGPU backend resolves its pinned wgpu4k builds again.** Sonatype removed the `io.ygdrasil` snapshots the backend pins, and a restored Gradle cache that recorded them as coming from Sonatype searched only there, so the v0.13.0 release stopped at `wasmJsPackageJson`. The build and the templates now read those builds, hosted by Awake, for `io.ygdrasil` only and leave that group off the Sonatype snapshot repos. The website guide and the README show the same two repositories, and the Maven fallback deploy checks that every pinned file is still served.
- **A component lookup on the web no longer builds and hashes the class name.** Kotlin/Wasm hashes a `KClass` by building its qualified name anew, so every `world.get`, `has` and `family` on wasm paid a string build and a full hash. The ECS now keys component types by a token that hashes the class's pooled simple name. In a consumer pack's web build this took about 3.5 ms off each frame.
- **A model the renderer culls is no longer posed every frame.** `AnimationSystem` sampled every animated model's clip and built its joint palette each frame, seen or not. A model culled and drawn by no renderer now only advances its clock, through the new `AnimationPlayer.advance`, and is posed again once drawn; a model in a world no renderer draws is posed as before. In a consumer pack's region of 1,245 characters this cut the web build's gameplay systems from about 15–20 ms to 8–12 ms a frame.
- **Posing an animated model no longer allocates every frame.** `AnimationPose` keeps its bones' TRS in flat float arrays and builds the joint palette in a buffer of its own, `AnimationPose.jointPalette(skin, into)` writes the palette into a caller's array, which `AnimationSystem` now does with each model's own, a clip's duration is found once, and the player keeps its active clip. `blend` no longer writes into the skeleton's bind-pose vectors. In a consumer pack's web build this took the frame systems from about 6 ms to 3.3 ms a frame.
- **Full garbage collections on the web no longer take seconds.** Setting a bind group through wgpu4k in a browser passed a new offsets array each call, and Kotlin/Wasm kept a WeakMap entry for each, tens of thousands a minute, which V8 marks in every full collection. The WebGPU backend now sets bind groups on the browser's pass directly. In a consumer pack's web build, full collections went from 0.9–4.4 s to under 0.3 s, and a minute's walk lost its multi-second frames.
- **A rotated picture no longer makes the CPU wait for the GPU every frame.** A `Modifier.graphicsLayer` that only moves, scales or turns its content, such as a canvas element with `CanvasStyle.rotation`, was always rendered to an offscreen target, and on Vulkan the CPU then blocked on that pass's fence, about 4.5 ms a frame in a consumer pack with one rotated minimap arrow. When the layer has no blur, a `SourceOver` composite and only unturned textures inside its bounds, `GraphicsLayerCompositor` now draws each texture straight into the parent with the layer's transform, as Compose does for a transform-only layer. A picture at its own size, or turned a quarter turn, draws the same pixels as before; a scaled picture turned at another angle is sampled once instead of twice, so its edges can differ slightly. Layers holding anything else keep their offscreen pass.

## [0.13.0] - 2026-10-16

### Added

- **A canvas element reports where a tap landed on it.** `CanvasElement.consumePressAt(): Vec2?` gives the point in the element's own units from its top-left, whatever the canvas's scale. On an element with a `style.rotation`, it gives the point on its picture as if unturned. It then takes the tap as `consumePress()` does. `canvas_element` and `CanvasElement` gain `pressable: Boolean = false`, so an `Image` or `Panel` can take a tap as a `Button` does, for a map picture a player clicks to place a mark. Without it, a tap still passes through them.
- **A host can spawn a scene node into a `World` it owns.** `SceneAppLifecycleRuntime.spawn` gains
  overloads that take a `world: World` alongside `node`, so a host that plays a scene in a world of
  its own, such as an editor's Play mode, gets a working `SpawnedNode` back for it instead of only
  the runtime's own world. `SpawnedNode.attachRenderers` now attaches into that node's own `world`
  (a new public property) rather than the runtime's, and the no-`world` overloads keep spawning into
  the runtime's own world as before.

### Changed

- **`CanvasElement.followOffset` is a `Vec3f`.** It was the scene document's `SceneVec3`, a scene type that the game UI canvas can't hold once it moves out of `awake:scene:canvas` (#804). The `canvas_element` document's `followOffset` is unchanged. Code that sets the component writes `followOffset = Vec3f(x, y, z)` in place of `SceneVec3(x, y, z)`. `Vec3f`'s own defaults are 1, so write all three values.
- **The game UI canvas is `awake:ui:canvas`, a scene-free capability; `awake:scene:canvas` is now its wrapper.** `CanvasElement`, its style/layout/binding/image types, text and link parsing, and the drawing itself (`CanvasOverlay`) moved; `awake:scene:canvas` keeps the `canvas_element` schema, `CanvasElementBinding`, `SceneCanvasResolver`, `CanvasProjector`, `CanvasViews` and `SceneCanvas(world, …)`, whose signature is unchanged (#804). Non-deprecated typealiases for the 16 moved public types, and a `consumeLink` forwarder, keep source written against `awake:scene:canvas` compiling. The moved types' binary (JVM class) names changed, so a precompiled consumer needs a recompile, not just a classpath bump.

### Deprecated

- **The `com.awakekt.awake.scene.canvas` names of the canvas capability's types are deprecated.** `CanvasElement`, its kinds and anchors, and the style, layout, binding and image types now live in `com.awakekt.awake.ui.canvas` (`awake:ui:canvas`). The old names are typealiases that still compile, each with a `ReplaceWith` the IDE applies. The same goes for `CanvasElement.consumeLink()`. The scene names (`SceneCanvasElement`, `CanvasElementBinding`, `SceneCanvas`, the loaders, `CanvasProjector` and `CanvasViews`) are unchanged.

### Fixed

- **A passive hover observer is hovered under a later sibling's plain box.** When no sibling took the point, hit testing kept the topmost child that merely held it, so a `hoverable(blocksHitTest = false)` under a later sibling's empty padding box was never hovered. Now a node that only watches the point outranks one that only holds it, as Compose's rule says: a box with no pointer input is transparent to the pointer. A node that takes the point still wins over both. In a `SceneCanvas`, a non-button element is now hovered even where a later element's anchor padding covers it.
- **A focused text field blocked every key from gameplay, not just the ones it uses.** `InputOwnership.blocksGameplayKeys` took the whole keyboard while any field was focused, so a consumer pack's single-line chat field could never read Up/Down to step through its sent lines. `InputOwnership` now carries whether the focused field is single-line and any extra keys it lets through (`BasicTextField(singleLine = ..., passThroughKeys = ...)`), and a new `InputOwnership.blocksGameplayKey(key)` answers per key: typed text, Backspace/Delete, caret movement, Enter, Escape and Tab stay taken, Up/Down are also taken only by a multi-line field, and `GameplayInput` now gates each key this way. Pointer capture and an open modal still block every key. `blocksGameplayKeys` is unchanged and still means "this field is taking some keys."
- **A Core fix now reaches a consumer through a Vulkan release that pins an older Core.** Each Vulkan release names the exact Core release it was built with, so `vulkan-desktop:0.1.28` kept requesting `shader-compiler-desktop:0.11.0` and a build on Core 0.12.0 never got #795's Windows and Linux Naga natives, because nothing else in its graph asked for a newer one. Core now publishes `com.awakekt.awake:bom`, a platform listing every published Core module at the release version in the same Central deployment. Every Core module depends on it, and so does the Vulkan backend at the Core release it pins. A build holding two Core versions resolves the platform to the newest and lifts every Core module with it, with nothing to declare; Maven builds import the BOM in `dependencyManagement`. `verifyPublishedArtifacts` checks that every variant names the platform and that it lists exactly the Core modules published.

## [0.12.0] - 2026-10-14

### Added

- **A canvas element can draw in a project font or a built-in family.** `canvas_element` and
  `CanvasElement` gain `font: String = ""`: a `.ttf` or `.otf` path from the project's root, or the
  built-in `default` (Roboto) or `bitmap`. A Text, TextField or Button draws its words in it.
  `loadProject` loads each file once with a renderer and none without; `loadCanvasFonts` loads them
  for a host of its own, `SceneCanvas` takes them as `fonts`, and `SceneAppLifecycleRuntime` keeps
  them in `canvasFonts`. A file that cannot be read or is not a font is logged once, and its elements
  draw in the default font. Another family name, or a path with another extension, is reported.
- **Text in several fonts draws in one UI frame.** `UiDrawPrimitive.Glyph` carries the `font` whose atlas its UVs index, and `Text` and `BasicTextField` fill it from the font they measured with. Vulkan, WebGPU and the offscreen path split a glyph batch where the font changes, in paint order, and bind that font's atlas; each atlas is uploaded once and kept, keyed by font identity, until the renderer is destroyed. `drawUi(primitives, font)` keeps its signature: `font` is the default for glyphs that carry none. `DrawScope.drawGlyph` takes an optional `font`, and `DrawRunRecorder` gains `bindGlyphFont`. Each backend's `UiRenderPipeline` no longer holds a font: `writeFontInfo`, Vulkan's `fixedTexture` and WebGPU's `font` parameter are gone.
- **Load a TrueType or OpenType font at run time.** `UiFonts.load(bytes, name, chars, cellSize)` reads
  a `.ttf` (`glyf`, composite glyphs included) or `.otf` (CFF Type 2 charstrings with their
  subroutines) and bakes `chars`, by default `UiFonts.DEFAULT_CHARS`, the built-in atlas's own set, into
  a distance-field atlas laid out like the built-in Roboto's, so the glyph shader draws it unchanged.
  It is pure Kotlin: desktop, Android, iOS and the browser bake the same bytes from the same file, and
  no display is needed. A char the font lacks draws as `?`. Truncated, corrupt or unsupported files
  (collections, WOFF, CID-keyed CFF, CFF2) throw an `IllegalArgumentException` that names the table.
- **`TextStyle` carries the font `Text` and `BasicTextField` measure and draw with.** A null `font`
  inherits `LocalFont`, same as before. `Text`, `BasicTextField`'s glyphs, its caret, its selection
  and its masked-password path all measure and paint through the resolved `style.font ?: LocalFont.current`,
  so two text nodes in one frame can each use a different font. `UiFonts.bitmap()`, `trueSans()` and
  `msdf()` are now memoized per cell size, matching `default()`, so a `TextStyle` built fresh every
  frame does not re-upload its atlas every frame.
- **A plugin archive can be signed and checked against its publisher.** `PluginManifest` gains a
  reverse-domain `publisher` id, validated separately from the free-text `author`. The plugin
  template's `awakePlugin` task signs the archive's canonical digest (every entry except
  `signature.sig`, sorted by name) with `SHA256withRSA` when `AWAKE_PLUGIN_SIGNING_KEY` (PEM or
  base64 PKCS#8, never from the repository) or `-Pawake.plugin.signingKey` is set, and writes
  `signature.sig` into the archive; with no key it still packages, unsigned, and says so. The
  editor contract's new `PluginArchiveVerifier.verify` checks that signature in pure Kotlin
  (`com.ionspin.kotlin:bignum` for the RSA public-key operation), so any host can check a plugin on
  every Awake target, including wasmJs and iOS, without a platform crypto provider.
- **Blueprints drive game UI.** Three nodes join the ones `BlueprintSystem` registers, so a menu or
  a HUD reacts to its buttons without code: On Button Pressed (`event.button.pressed`) fires once for
  each press of the Button whose `Name` is its `name`, or of the blueprint's own Button, and gives the
  pressed `element`; Set Text (`ui.set-text`) and Set Visible (`ui.set-visible`) change a
  `canvas_element`'s `text` and `visible`, found by a wired `target`, by `name`, or as the
  blueprint's own. `CanvasElement.presses` counts a Button's taps and takes none, so a blueprint takes
  no tap from the Button's `action` or from a system calling `consumePress()`.
  `BlueprintInterpreter.fire` takes an `EventFilter`, which runs only the event nodes whose own inputs
  it accepts.
- **A host that draws the scene canvas itself gets the runtime's projector and views.** A host
  that turns `SceneAppLifecycleRuntime.drawsSceneCanvas` off to draw `SceneCanvas` in part of its
  window, such as an editor's game view, could not pass a `projector` or `views`, so its followers
  never drew and its Views showed only their style. `canvasProjector(world)` and
  `canvasViews(world)` now hand it the runtime's own, for the runtime's world by default or for
  another world its render system draws, such as a Play world. The runtime still renders every
  View picture before the frame's UI, frees one nothing draws, and frees all of them on `dispose`.
  `SceneCanvas` now places a follower by where its own box sits in the window, so one drawn over
  part of it lands on the node rather than offset by the box's corner; `CanvasProjector` reports
  the window's pixels, as before for a canvas that fills it.
- **A played project switches to another of its scenes.** A project run by `runProject` can leave its entry scene for any other scene in its files, as a menu's Play button or a level's exit does: a system asks with `SceneHostServices.sceneSwitch?.request("scenes/level-2.scene.json")`, the app through its `SceneSwitch` service, and a blueprint with the new Load Scene node (`scene.load`, input `scene`), which `BlueprintCapability` connects to the switch. The next scene loads off the frame thread the way `loadProject` loads the entry scene (decoded and checked, its models, capability content and physics world made) while the old one plays on, then takes its place at the start of the next fixed step or frame, never inside a system's update. The old scene's systems close, its sounds stop, its spawned nodes despawn, every entity in the world goes, its meshes are given back and its physics world is destroyed; nothing of it carries across. A scene that can't be loaded or drawn is logged once and the old one plays on. `LoadedProject.scene` is the scene playing now and `close()` closes it. Where nothing switches scenes, such as an editor playing one scene, Load Scene warns once and carries on; a host that runs the systems itself passes its own switch with `SceneHostServices.withSceneSwitch`.

### Fixed

- **A played project's fixed-step interpolation no longer allocates every frame.** `SceneSystemSet.interpolate` walked its systems with `forEach`, which takes an iterator, 32 bytes each frame in every game that `runProject` plays. It walks them by index now.
- **A headless `loadProject` no longer reads render models.** `loadProject(..., hasRenderer = false)` still preloaded every `mesh_renderer` glTF, textures decoded included, so a host with no renderer, such as a consumer pack's game server, read megabytes of render models it never drew. The preload now runs only with `hasRenderer = true`; a collision shape's model still loads through its capability either way.
- **The web Jolt backend no longer runs its fixed heap out with `Aborted(OOM)`.** JoltPhysics.js has a fixed 128 MiB heap, and most calls into it left their temporary vectors, body ids, filters and query objects on that heap. A shape cast kept about 200 bytes and a velocity read 16 bytes. A consumer pack that makes about 1,900 casts and 1,200 velocity reads a step filled the heap in about 200 steps after loading, and the page aborted. Every call now frees what it makes, and destroying a world frees its contact listener too.
- **A character standing still on the ground no longer sweeps every step.** `KinematicCharacterController.move` probed for ground on every call, so each standing character cost one shape cast per fixed step. Grounded, asked to move less than a sweep is worth, on a body that is not active, it now keeps its ground state and makes no sweep; ground that starts moving, such as a lift setting off, is active and is probed again. In a consumer pack's region of 1,245 characters, a fixed step went from 1,270 casts to 33, and its web frame from about 100 ms to about 68 ms. Ground destroyed under a character that stands still holds it up until it moves.
- **The web Jolt backend's queries build their filters and settings once per world.** A `shapeCast` made and freed 13 Jolt objects on every call, a `raycast` 9 and an `overlapShape` 11. The unit scale, zero offset, settings, collectors, layer, broadphase, body and shape filters and scratch vectors are now built with the world and freed with it, and a query makes only its shape and its cast. A capsule sweep against a floor went from about 5 µs to about 2.4 µs in Node, and a consumer pack's web frame at about 6,300 sweeps a frame from p50 93.5 ms to 81.7 ms.
- **Every shadcn component, and `BasicTextField`, keeps its own `remember` state.** These components remembered in their caller's node, so one that came or went beside another could hand over its state. Each now holds its state in a `rememberGroup` of its own:
  - the remaining shadcn components, 51 functions;
  - foundation's `BasicTextField`, `rememberStyleState`, `animateFloat` and `rememberLoopingPhase`;
  - `SubcomposeLayout`.
- **A `remember` call no longer gets another call's value when a call before it comes or goes.** `remember` slots are positional within a node, so a branch or list item that remembered and then went away shifted every slot after it. A value of another type then threw `ClassCastException` (Studio's inspector hit `InteractionSource cannot be cast to TextFieldState`), and one of the same type silently moved to the wrong call.
  - `key(value) { }` now also gives its block's `remember` calls a slot group of their own, found by key. A keyed branch or list item keeps its state as it comes, goes or moves, and the calls after it keep theirs.
  - New `rememberGroup(key) { }` gives a component's own state such a group without changing node identity. `ShadcnText`, `ShadcnInput`, `ShadcnButton`, `ShadcnSwitch` and `ShadcnDropdownMenu` use it.
  - A slot holding a value of another type is recomputed rather than cast. `remember` is now `inline` with a reified type for that check, so code compiled against an earlier Core must be recompiled.
- **A desktop app can start on Windows and Linux, not only macOS.** The published
  `shader-compiler-desktop` jar carried `libawake_naga` for `macos-arm64` alone in every
  0.6.0-0.11.1 release, because the one job that built it ran on a single macOS host and nothing
  else fed it the other platforms. `VulkanShaderResolver` compiles every WGSL shader through it at
  startup, so a Windows or Linux app threw `Native Naga library 'awake_naga' not found` before its
  first frame. A `naga-desktop` matrix now builds the library on macOS, Linux and Windows and the
  publish jobs collect all three before the jar is packaged, and `verifyNagaDesktopNatives` fails
  the build if one goes missing again.
- **A canvas element can sit left of or above centre.** Every negative `offsetX` and `offsetY` was
  clamped to 0, so on a centred axis (`TopCenter`, `Center`, `BottomCenter` across, `CenterLeft`,
  `Center`, `CenterRight` down) an element could only move right of or below the centre. A
  negative offset there now moves it that far left or up, its hit area with it. At an edge a
  negative offset is still held at the edge, and the scene format is unchanged.
- **A canvas drawn over part of the window reports its elements' boxes from its own corner.** In a
  host's view, such as an editor's game view, `CanvasElement.screenBounds` was measured from the
  window's corner rather than the canvas's, as its documentation says, so a dragged element's ghost
  drew that far past the pointer, `droppedOutside` reported a point that far off, and a tooltip a
  system placed beside a hovered element landed that far away. Each is now in canvas units from the
  canvas's own top-left, the same as a canvas filling the window, which nothing changes for. A host
  that added its view's corner to compare a pointer with `screenBounds` no longer adds it.
- **A canvas Button's hover and press pictures load.** `loadCanvasImages`, `checkCanvasImages` and
  `hasCanvasImages` read only `style.image` and `style.fillImage`, so a Button whose
  `style.hovered.image` or `style.pressed.image` named a file of its own drew its state without
  that picture. They now read both states' images too, each file once.
- **A wired target that finds no one makes a blueprint node do nothing.** Destroy, Play Animation,
  Set Text and Set Visible fell back to the blueprint's own entity whenever their `target` held no
  entity, so a wired Find By Name with a mistyped name destroyed, animated or changed the blueprint's
  own entity or element instead. Only a `target` with nothing wired to it now means the blueprint's own
  entity; a wired one that gives no entity, such as a Find By Name that found no one or a sensor body
  no entity owns, makes the node do nothing, and it warns once rather than every time it runs. Set
  Text and Set Visible no longer fall back to their `name` then either. A node tells the two apart
  with `BlueprintContext.isWired`, and says why it did nothing with `BlueprintContext.warnOnce`.
- **The WebGPU backend prepares a frame's draws about four times faster on the web.** Each draw's uniform block crossed from wasm into JS one float at a time, so a consumer pack's web frame of about 4,900 draws spent 32 to 35 ms in draw preparation. The blocks are now staged in one reused array and written before the frame records: one copy into wasm memory, then one write per buffer. In Chrome on a Mac, preparing and uploading 4,900 distinct lit and textured draws went from about 60 ms to about 14 ms a frame.

## [0.11.1] - 2026-10-13

### Fixed

- **Jolt physics starts on every arm64 Linux CPU.** The bundled jolt-jni 5.2.0 Linux arm64 native was compiled for SVE2. On CPUs without it, such as Apple silicon under Docker Desktop, Graviton2, Graviton3 and Ampere Altra, it died with SIGILL in `JPH::CollisionDispatch::sInit` at physics init. jolt-jni is now 6.1.1, whose native uses no SVE. A test reads the bundled native's code and fails if an SVE instruction comes back.

## [0.11.0] - 2026-10-13

### Added

- **A canvas TextField can be a password field.** `canvas_element` and `CanvasElement` gain
  `mask: String = ""`; a TextField with a one-character mask draws it once for each typed character
  while `text` keeps what was typed, so the caret, selection and clicks follow the masked string,
  copy and cut yield nothing, and accessibility services and the platform keyboard see a password.
  Clearing `mask` at runtime shows the password. A longer mask, or one on another kind, is reported.

### Fixed

- **A skinned mesh is lit by the scene's sun.** A skinned mesh drawn on its own (`skinned_textured` and the non-instanced `skinned` shader) lit every pose with a fixed sun, so turning the scene's `Light` or changing its colour left the mesh as it was. Both shaders now take the sun's direction and colour from the skinned uniform block, which already carried them for the debug views; a scene without a light gets the default sun, which points where the fixed one did. The sun's colour tints only its own light: a black sun adds nothing to a skinned mesh's ambient share, where the fixed sun lit it.
- **Vulkan no longer draws a UI texture whose render target was destroyed after the UI was staged.** `drawUi` stages a frame's UI and the next `draw` records it, so a scene switch that freed the old scene's canvas View targets in between left the new scene's first frame writing their freed image view and sampler into a UI descriptor set, which crashed natively inside MoltenVK's `vkUpdateDescriptorSets`. Destroying a render target now removes the staged textures that sample it.
- **Staged UI never draws a destroyed material or render target, and never draws a past frame again.** On WebGPU, UI staged by `drawUi` and recorded at the next `draw` threw `Material has no previewTextureView` when a scene switch destroyed a canvas View's material in between, and sampled the closed texture when only its render target went. It now draws nothing of them, as Vulkan does since #760. On both backends the next `draw` uses staged UI up, so a frame that stages none draws none. Before, a canvas-only scene that lost its last element kept drawing its last UI. On Vulkan that UI came back every other frame.
- **A skinned mesh is lit by point lights.** A skinned mesh drawn on its own (`skinned_textured` and the non-instanced `skinned` shader) took the scene's sun but none of its point lights, so in a scene lit only by point lights, such as a torch-lit interior, it drew at its ambient share alone. The skinned uniform block now carries the point-light slots the lit static-mesh shaders read, filled from the same frame light payload, and both shaders add each light by its cosine and the same windowed inverse-square falloff, reaching zero at its range.

## [0.10.0] - 2026-10-13

### Added

- **A canvas Text element can turn off its `[[key|shown words]]` links.** `canvas_element` gains
  `links: Boolean = true`; with `links` set to `false`, a `[[key|shown words]]` span draws as typed
  and a click on it reports no key, so a game can show untrusted text, such as player chat, without
  letting it make its own words clickable.
- **Function keys F6 through F12.** `Key` gained `F6`-`F12`, mapped on desktop (GLFW) and the
  browser canvas alongside the existing `F1`-`F5`.

### Changed

- **A canvas `TextField`'s Enter behaves one frame earlier.** `CanvasElement.consumeSubmit()` now
  returns the submitted line (`String?`, `null` when nothing was submitted) instead of a `Boolean`,
  taken from the field's live state at submit time so a character typed the same frame Enter is
  pressed is included, not just what `text` held as of the frame's last composition. An Enter whose
  down event focused the field -- a system reading that same Enter to open a chat window, say --
  no longer also submits the field it just opened; only a later Enter does.
- **A `World` holds more than 64 component types.** Registering a 65th type no longer throws
  `IllegalArgumentException`: each entity's component signature grows by one `Long` per further 64
  types, and a world that stays within 64 keeps its one-`Long` signature.

### Fixed

- **On MoltenVK, an offscreen render can no longer overwrite a shadow map the main frame is still sampling.** An offscreen render (a canvas View, `readback()`) reuses the shadow map, and the scene-depth and mask targets, rendering into them before the frame that samples them has finished. Their render pass declares that ordering as a subpass dependency, which MoltenVK ignores, and only the barrier after each depth pass was recorded explicitly. Each depth pass now records the one before it too: earlier sampling and depth writes finish before it writes.

## [0.9.0] - 2026-10-13

### Added

- **A canvas text field the player types into.** `CanvasElementKind.TextField` is a single-line
  `canvas_element` drawn with `BasicTextField`: typing fills `text`, a system writing `text`
  replaces the field's content with the caret at the end, and a system setting `focused` gives or
  takes the keyboard the way a click would. Enter submits once (`consumeSubmit()`) and frees focus;
  Escape frees it without submitting. `BasicTextField` itself gains `onSubmit`, called on Enter in
  a single-line field, and `FocusRequester` gains parameterless `requestFocus()`/`freeFocus()`,
  queued and applied by `ComposeHost` at the start of its next frame.
- **Canvas elements can take the mouse wheel.** `canvas_element` gains `wheel: Boolean = false`; a
  `canvas_element` with `wheel` set takes the mouse wheel while the pointer is over it or its
  children -- the innermost such element wins -- so the frame reports the wheel consumed and
  `GameplayInput.scrollDeltaY` reads zero instead of zooming the camera. `CanvasElement.consumeWheel()`
  reads what it collected since the last call, then zero.
- **A canvas element's hover state and its box on screen.** `CanvasElement.isHovered` is true while
  the pointer is over a Button, Image, Panel, Text, Bar or TextField; a non-button's hover is a
  passive observer that never swallows a tap meant for something else at the same point.
  `CanvasElement.screenBounds` is where every kind, Joystick included, was placed last frame in the
  canvas's own units, in canvas coordinates even for a child, and null when it was not drawn. A
  system can place a tooltip at a hovered item's `screenBounds` by setting a root element's
  `offsetX`/`offsetY` from it. `Modifier.hoverable` gains a `blocksHitTest` parameter for this.
- **Canvas elements can be dragged and dropped onto one another.** `draggable` on a `canvas_element`
  picks it up once the pointer has moved a few pixels from the press -- a plain click still fires
  below that -- and shows a dimmed ghost of it and its children following the pointer while `CanvasElement.dragging`
  is true; the source itself stays put. Releasing over a `dropTarget` element, the one drawn on top where they overlap, reports the source
  through that target's `CanvasElement.dropped`; releasing elsewhere reports the release point, in
  canvas units, through the dragged element's own `CanvasElement.droppedOutside`. A drag claims the
  pointer like a click does, so gameplay never sees the presses or moves it used.
- **A clockwise cooldown sweep over a canvas element.** `CanvasFillImageMode.Sweep` fills a Bar's
  box with a wedge clockwise from 12 o'clock by `value`, in its colour fill or, if set, its
  `fillImage` cut to the same wedge -- the item and skill cooldown darkening a consumer pack's
  original client draws over an icon. `0` draws nothing and `1` fills the whole box.
- **Rotate a canvas element's picture.** `CanvasStyle.rotation` turns an element's image,
  background and content, children included, clockwise about its own centre in degrees, through
  `Modifier.graphicsLayer` -- the way a consumer pack's minimap turns the player's arrow with its
  heading. Hit-testing still uses the element's unrotated layout box.
- **Clickable words in canvas text.** A `Text` element's `text` can mark a `[[key|shown words]]`
  span: "shown words" draws in `CanvasStyle.linkColor` (a default blue when unset), and a click on
  them reports `key` once through `CanvasElement.consumeLink()` -- the clickable keywords a
  consumer pack's original client shows in NPC dialogs. Text with links wraps by word at the box's
  edge and at line breaks. `[[` is reserved, and plain text with no span draws unchanged.
- **A canvas element showing a 3D view.** `CanvasElementKind.View` is a `canvas_element` whose
  `camera` names a camera node: each frame it is drawn, that camera renders the scene into a target
  the size of the element's box in pixels, which fills the box, opaque, inside its
  `style.cornerRadius` and under its children. The target is rebuilt when the box changes size and
  freed when the element or its camera goes. `SceneCanvas` takes the `CanvasViews` that supplies
  each picture, and `SceneAppLifecycleRuntime` passes its own, rendering every View before the UI
  that samples it. With no renderer or no such camera a View draws only its style.
  `DrawScope.drawTexture` gains `premultiplied` for a render target's colours.
- **`IndexedAssetSource` can cache a published project's verified files in the browser.** `IndexedDbContentCache` implements `ContentCache` over IndexedDB, keyed by SHA-256: a return visit to the same project doesn't download the files unchanged since the last one. Storage the browser blocks or fills never fails a load: it reads as a miss, and the file comes from the network. Every read and write shares one connection, which lets go when another tab upgrades the store. `retainOnly(index)` deletes the files a project's current release no longer lists, so the store doesn't keep every release's changed files.

### Changed

- **A Core release no longer needs a bump PR in any of the three starter template repositories.** Once a release and its WebGPU release pin both succeed, `.github/workflows/publish-templates.yml` stamps that release's Core, Vulkan and WebGPU versions into `templates/game`, `templates/project` and `templates/plugin` (`tools/stamp_template_versions.sh`) and pushes each to its own repository's `main` as one commit (`tools/publish_template.sh`), leaving anything only that repository carries, such as the project template's web player, untouched.
- **A file `IndexedAssetSource` reads from its cache is no longer hashed again.** Every `ContentCache` hit got a full SHA-256 check, so a return visit still paid to hash every file, about 4 s for a 130 MB project on the web. A hit is now checked for size only: the cache holds bytes `IndexedAssetSource` hashed before storing them, and `ContentCache` now states that `get` must return them intact. A cached copy of the wrong size is still fetched again.

### Fixed

- **Vulkan draws a UI frame whose only textures are render targets.** The UI pass skipped every
  texture in a frame until a straight-alpha image had been drawn once, so a premultiplied render
  target such as a graphics layer or a canvas View drew nothing; WebGPU already drew it. And a
  capture planned through `RenderSystem3D.planCapture` now makes the next frame plan afresh, so a
  host that replays a planned frame never draws it with uniforms the capture's camera wrote.
- **`IndexedAssetSource.prefetch` downloads shared content once and reports progress as files finish.** Paths whose files have the same SHA-256 were each downloaded and hashed; they now share one download. Progress waited behind the first file in the list even after later ones had finished; it now moves as each download finishes. Six fixed workers do the fetching instead of one coroutine per file, and the KDoc now says `prefetch` calls the host's `fetch` and cache for several files at once.
- **An element's `alpha` now fades its `image` too.** `drawTexture` built every image quad without the enclosing `Modifier.alpha`/`CanvasStyle.alpha` dim, so a Panel's or Image element's picture, a 9-slice image included, stayed opaque while a colour background on the same element faded correctly. It now carries the dim in the texture primitive's own `alpha` field, the same field the software rasterizer and the Vulkan/WebGPU UI pipelines already multiply into the drawn colour.
- `generateAssetsLock` reruns when an asset under its roots changes, instead of staying up to date and pinning the old hash (#729).
- **A published project's files load faster through `IndexedAssetSource` on web.** `readResourceBytes` copied a fetched file into a `ByteArray` one byte at a time, each one crossing the JS/Wasm boundary; it now reads the buffer as 32-bit words, crossing once per four bytes instead. `IndexedAssetSource.prefetch` fetched and verified its files strictly one at a time; it now fetches and verifies up to six at once, in the same order it reported progress in before.

## [0.8.6] - 2026-10-12

### Fixed

- **WebGPU draws a textured material that has no PBR maps.** `createMaterial(texture, pbrTextures = null)`, which a glTF material with only a base-colour texture produces, gave the material no textures for the metallic-roughness, normal, occlusion and emissive bindings, so its first draw failed ("Declaration needs 4 sampled textures past the base-color one … supplied 0") and the engine never started. Each missing map now gets its neutral 1×1 texture, as on Vulkan.
- **A browser game no longer stops after its first frame.** A frame's delta was capped at `MAX_FRAME_DELTA_SECONDS` but never floored at 0. In the browser, the first `requestAnimationFrame` timestamp can read earlier than the `performance.now()` taken before it, so the first delta could be negative, `AnimationPlayer` rejected it ("Animation delta must be non-negative.") and the frame loop stopped. Every host now clamps through `clampFrameDelta`, to `0..MAX_FRAME_DELTA_SECONDS`.
- `validateProject` accepts a plugin compiled into the game: a `manifest.plugins` entry with a `capabilityClass` and no `path`, which the project contract already allowed (#715).
- **A pointer moving over a deep stack of plain boxes no longer stalls the frame.** Finding what the pointer is over walked a box that handles nothing again after trying its siblings, which doubled the work at every level. It also searched every child's whole subtree for popup layers at every level. Over Awake Studio's 3D view, a stack of such boxes, a pointer move cost about 70 ms a frame on desktop and most of a second on the web, so camera drags collapsed into a frame or two and Play lagged.
  - **The walk is now linear in the number of nodes.** A passed-over box keeps the path it already found. The search for popup layers runs once per walk, from its root, and each dispatch marks which subtrees hold a layer, so the search skips the rest.
  - **Nothing it allocates grows with the tree.** What the pointer reaches, and in what order, is unchanged.
- **`generateProjectIndex` reruns when a project file changes, and finds files with spaces in their names.** The task declared only its settings as inputs, so after an asset changed it stayed up to date and kept the old size and SHA-256, and a browser loading the project through `IndexedAssetSource` rejected the file. It now takes the files it indexes as inputs. A file's URL also encodes a space as `%20` instead of form encoding's `+`, which a static server reads as a literal plus.
- **The WebGPU backend keeps building after Maven Central drops its wgpu4k snapshots.** Central removes a snapshot after 90 days, and the wgpu4k builds Core pins date from 2026-07-16. A byte-for-byte copy of them is served from the Maven fallback, `https://awakekt.github.io/awake/`, and Core resolves `io.ygdrasil` there too. A project that builds the WebGPU backend from Central adds the same repository, limited to that group: `maven("https://awakekt.github.io/awake/") { content { includeGroup("io.ygdrasil") } }`.
- **Each Core release publishes a WebGPU backend built from it.** `com.awakekt.awake.backend:webgpu:<release>-SNAPSHOT` holds every Core module at that release, so pairing a Core release with WebGPU no longer pulls a newer Core into web builds. WebGPU stays out of Central releases while it builds on wgpu4k snapshots, and the only WebGPU snapshot after a release used to be `main`'s next patch, whose Core snapshots sort above the release and moved part of Core up on the web build alone.
  - **Now:** the release's tag publishes the pin from the tagged commit once Core is on Central, with every published Core coordinate held `strictly` at the release, so a build that also asks for a newer Core fails to resolve instead of failing to link at startup. Pin `awake-webgpu = "<awake>-SNAPSHOT"`; a weekly workflow republishes the newest three pins before Central's snapshot cleanup removes them.

## [0.8.5] - 2026-10-11

### Fixed

- **A sensor detects the player in a project played from data.** A character moves by sweeping its shape, so it had no body for a sensor to report, and a blueprint's On Sensor Enter never fired for it (#701).
  - **Now:** in a scene with a sensor, the project player gives each `character_controller` a kinematic body of its own, as `CharacterConfig.innerBody` does. Scenes without a sensor are unchanged.
  - **Cleanup:** `CharacterControllerSystem` now destroys a character's own body when the character is destroyed or its `CharacterController` replaced. Before, the body stayed behind in the physics world, solid and still tripping sensors.

## [0.8.4] - 2026-10-11

### Fixed

- **A tap or quick click is seen by code that reads the held pointer.** A press and release that both land between two frames, as a trackpad tap, a fast click or an automated click often do, used to arrive as both edges with `pointerDown` false. A UI took the click, but code that reads `pointerDown` or `isDown(PointerButton.Primary)` never saw it, and nor did `wasPressed(PointerButton.Primary)`. In an editor, that left a tapped object unselected.
  - **Now:** `Input.updateSnapshot` shows such a press held for one snapshot and released in the next, so every reader sees the click, and a UI that captures on press still takes it first.
  - **Two clicks inside two frames** read as one press.

## [0.8.3] - 2026-10-11

### Fixed

- **A glTF whose sidecar file names need percent-encoding loads.** glTF writes a buffer's or image's `uri` as an RFC 3986 reference, so a texture named `Part Foot.png` appears as `Part%20Foot.png`. Core looked for a file with the encoded name and the model failed to load. It now decodes the URI first, `%C3%A9` and other UTF-8 escapes included, then reads the file by its real name. `data:` URIs, and names with nothing encoded, work as before.
- **A skinned model with no animation clips loads and spawns, every time.** A body part another skeleton poses, such as a piece of armour, has no clips. Loading a project whose scene drew one, or spawning one once it had loaded, threw `IllegalArgumentException: An AnimationLibrary needs at least one clip`. Such a model now stands in its rest pose with no animator, and whoever owns it can replace the pose.
- **A desktop app with physics builds with ProGuard.** jolt-jni's desktop jar names a test class in its module-info, `testjoltjni.app.helloworld.HelloWorld`, that the jar doesn't ship, and ProGuard failed the build on the unresolved reference. The Jolt backend's shipped rules now tell ProGuard not to warn about it.

## [0.8.2] - 2026-10-11

The same code as 0.8.0, published. 0.8.0 and 0.8.1 never uploaded: in both, the Publish run's Verify lost the Android NDK download its iOS native step needs, once corrupt and once hung past the job's time limit. That step now caches the NDK and installs it bounded and retried.

## [0.8.1] - 2026-10-11

Never published: its Publish run's Verify timed out while downloading the Android NDK, before uploading. Its code first ships in 0.8.2.

## [0.8.0] - 2026-10-11

Never published: its Publish run stopped before uploading, so these changes first ship in 0.8.1.

### Added

- **A readback can render any world, not only the runtime's own.** `SceneAppLifecycleRuntime.readback(world, camera, width, height)` and `readbackAttachment(world, width, height, attachment)` draw another world the way the frame draws the runtime's, through the same render plan, from that world's own camera, its virtual viewport included. An editor can capture the world it plays a scene in, such as a Game view screenshot during Play, so long as the world's meshes and materials came from the runtime's renderer and its systems have run. The existing overloads draw the runtime's own world, as before.
- **A played project can check its assets against its asset lock as they load.** `loadProject(files.verifiedByAssetsLock())` reads the project's `assets.lock.json` and checks each asset it pins, by size and then SHA-256, as it's read, which catches a model, texture or scene modified, replaced or corrupted since the lock was written. A mismatch is logged and the asset still loads, unless the game handles `onMismatch` itself, such as telling its server, or passes `refuseMismatches = true`, when the read fails with an `AssetMismatchException`. An asset the lock doesn't pin loads unchecked, and so does a project with no lock, with a warning. The check costs one hash of each pinned asset, about 3 ms per MB on desktop.
  - `LockVerifiedAssetSource` is the check on its own, for any `AssetSource` and any `AwakeAssetsLock`. A lock read from the project's own files catches corruption and casual edits; a game that must catch deliberate ones gives it a lock built into its code.
- **A desktop game can be checked in CI as it ships, with no code in the game.** `runVulkanDesktopGame` reads `-Dawake.frames=120`, which plays 120 frames in the window and returns, and `-Dawake.capture=frame.png`, which plays with no window and writes the last frame as a PNG. The capture needs a Vulkan driver but no display. Either run fails with the reason if the engine never starts, so a missing driver or native library can't pass as a short run. That's how a game's obfuscated release can be run on a CI machine.
  - `VulkanEngine.playHeadless(width, height, frames)` plays an app the same way and returns its last frame's pixels. `DesktopRunLimits` reads the two properties, and `runDesktopWindow` takes a `frames` limit.
  - `GraphicsEngine` exposes `isReady`, `startupError` and `readPresentedPixels()`.
- **A silhouette outline for hovered and selected entities.** Mark an entity `Outlined(set)` and a line is drawn around its edge, over the scene, in that set's style: an editor's selection and hover, or a game's interactable under the cursor. `World.outline(root, set)` marks an imported model's whole hierarchy, and `null` clears it. `OutlineStyles` sets each set's colour and width in pixels; by default set 0 is orange, 3 px, and set 1 a fainter white, 2 px. Set 0 draws over set 1 where they meet. It works on Vulkan and WebGPU, skinned meshes in their pose included, and `ProjectRenderPlan` has it. It costs nothing on a frame with nothing outlined.
  - **Mask pass.** `RenderPlan.maskShaderSet` opts a plan into it: depth from the camera, one layer per mask layer, of only the draws whose `GpuDrawRequest.maskLayer` names that layer. Each layer's sub-pass, `GpuPassInput.maskPasses`, carries that layer's uniforms. The mask is bound at `BindingSemantic.MaskDepth`, which shares the fourth group with the joint palette, because WebGPU guarantees only four groups. A content feature reads it by declaring `samplesMask`.
  - **Outline overlay.** `outlineContentFeature()` is the overlay that reads the mask: a full-screen pass, shared by both backends, that draws each layer's `OutlineStyle` where a pixel is outside the layer's silhouette but within its width of it.
  - `ScenePassCompiler.compile` takes `maskLayers`, and instancing keeps masked and unmasked copies of a mesh in separate batches.
- **A Bar's fill image can squeeze to its value instead of being cut at it.** A `canvas_element` Bar's `style.fillImage` is laid out at the bar's full width and cut at the value, so its right end cap shows only at 100%. `style.fillImageMode` now chooses: `Cut`, the default, keeps that, and `Squeeze` draws the fill's nine-slice at the value times the bar's width, so both end caps stay and only the middle stretches, as many games' gauges do. Below the two caps' combined width they shrink together rather than overlap, an empty bar draws no fill, and every piece lands on a whole pixel at any scale. A bar with no `fillImage` ignores the mode, and a scene that leaves it out looks as it did.
- **A node spawned into a played project can draw a model its scene didn't load.** `spawn(project, node)`, which a capability's `SceneHostServices.spawn` calls too, loads a glTF model the scene never named from the project's files, off the frame thread, instead of failing. The node is in the scene at once, and the model's renderer is attached, and its clip started, on the first frame after the model has loaded. A model loads once, however many nodes wait for it, and stays loaded, so the next node that draws it draws at once and shares its mesh, as a model the scene loaded does. A model that can't be loaded is logged as an error naming it and the node, which stays in the scene without it.
  - `SceneAppLifecycleRuntime.spawn(node, componentRegistry, attachNow)` leaves off a spawned node the renderers `attachNow` turns down, `SpawnedNode.attachRenderers(which)` attaches them later, and `SpawnedNode.unattachedRenderables` lists those still waiting.
  - `GltfAssetResolver.adopt(path, from)` takes a model another resolver preloaded, so a host preloads off the frame thread and resolves on it, and `isPreloaded(path)` says whether a model is there.
- **A project's scene plays its sound as data.** `audio_source` is now a Core scene component, `SceneAudioSource` in `awake:scene:audio`: a WAV clip from the project's files, at the node's place for a 3D sound, with volume, distance, auto-play and loop. Its fields are the ones Awake Studio has saved, so existing scenes load unchanged.
  - **Loading:** `loadProject` registers it and reads each clip once. A clip that can't be read or decoded is logged with its node, and only that source stays silent.
  - **Playing:** `AudioSystem` plays the clip once it has loaded, and a 3D sound fades and pans from the active camera.
  - **The player:** `runProject` plays through the platform's audio player, which it opens only for a scene with sound. Another host passes its own to `LoadedProject.sceneSystems(audio = …)` or `SceneHostServices.withAudio`. With none, as on a server or in a test, the sources run silently.
  - **New API:** `SceneComponentRegistry.registerAudio()` registers the component on its own. `loadAudioClips` and `CoreSceneContent.AudioClips` give a host the decoded clips.
- **A bound text shows a whole number exactly, and can group its digits.** A `{component.field}` in a `canvas_element` binding's `text` used to read the field as a `Float`, so a whole number above 16,777,216, such as an amount of currency or experience, was shown rounded. A whole number now shows every digit, whatever its size. A format after a colon sets how a number is written: `{purse.gold:n0}` shows `1,234,567`, `{health.current:f0}` rounds to a whole number, and `{health.share:p0}` shows a fraction as a percentage. A format is a letter, `n` for grouped digits, `f` for the digits alone or `p` for a percentage, and a digit for the places after the point, so `n2` shows `1,234,567.50`. Without a format, text looks as it did. A format that is not one leaves its placeholder as written, scene validation reports it, and a field that is not a number ignores the format.
  - `NumberFormat` in `awake:core:text` is the formatter on its own: `NumberFormat.parse("n0")?.format(1234567L)`. It works from a number's decimal digits, so a `Long` is exact to its last digit and a `Double` rounds the way it reads (1.005 to two places is 1.01), half away from zero.
- **A `followBounds` element can reach past the node it frames.** `followOutset` grows the box on each side by that many dp, so a target marker's corner pieces, anchored to its corners at offset 0, sit outside the node: one box follower instead of four point followers whose offsets a game recomputes from the camera every frame. A negative outset pulls the box in, never below nothing. It's 0 by default and isn't written to a saved scene unless set.
- **A canvas Button can act on a double-click.** `canvas_element` gains `doubleAction`, fired by two presses within half a second (`CanvasElement.DOUBLE_CLICK_SECONDS`); the second press still fires `action`. A played project presses a `doubleAction` that names one of the scene's input actions, as it does `action`, and game code can read any other with `CanvasElement.consumeDoublePress()`. An inventory can now equip on double-click and select on a click.

### Fixed

- **An app whose GPU backend fails to start reports why, rather than a `lateinit` error at exit.** A scene's `onDispose` hooks now run only once it has become ready, since they undo what `onReady` did. Before, disposing an app that never started ran them anyway, and a hook that used the renderer threw `UninitializedPropertyAccessException`, hiding the startup error.
- **An app that shrinks and obfuscates its release keeps what Awake's native code finds by name.** A shader that fails to compile in a shrunk Android build now throws `NagaException`, as it does unshrunk, rather than a `NoClassDefFoundError`, because the shader compiler's rules keep the exception Naga's Rust throws by name. The desktop window, `awake:engine:window`, ships rules for the first time, so a ProGuard'd desktop build can still link `GlfwWindow`'s native functions. Every module with native code now ships its rules in its desktop jar too, under `META-INF/proguard/`, where R8 looks for a library's rules, as well as in its Android library. `./gradlew verifyKeepRules`, part of `awakeVerify`, fails when a module's C, C++ or Rust names a class, or binds a native method, that no rule in its `consumer-rules.pro` keeps.
- **An entity attached to a joint with `SocketAttachmentComponent` lands on that joint, not at the character's feet.** `SocketAttachmentSystem` read the joint's skinning matrix, which is close to identity near the bind pose, as if it were the joint's transform. It now multiplies the bind matrix back in through the target's skin, so the entity follows the joint's world transform. The offset applies in the joint's own space, so a grip turns with the hand. A `jointName` resolves to the joint's index in the skin, the palette's order, rather than the skeleton's bone index. The system composes the target's world transform from its current position, rotation and scale, so the attachment no longer trails a moving character by a frame. An attached entity that has a parent gets the local transform that puts it on the joint. `Skin.jointTransform(palette, joint)` gives a joint's own transform under a palette, for code outside a scene.
- **A skinned glTF draws every primitive of its meshes, and its mesh nodes with no skin.** A skinned mesh with several primitives, one per material as exporters write it, drew only its first; now each is a `gltf-primitive:<path>#<index>` part with its own material in `materialSlots(path)`. A mesh node with no skin, such as a prop parented to a hand joint, was never drawn; now it is a part too, bound to the joint above it so it follows that joint as the clip plays, or drawn in place as static geometry when no joint is above it. The parts a model already had keep their numbers, so a saved scene still names the same ones. Parts that share a pose now each draw in their own material's colour; they all took the last part's. `GltfParser.parseSkinned` reads every primitive into `LoadedSkinnedScene.primitives` and lists the unskinned mesh nodes in `rigidNodes`, and `bindRigidNode` and `restTransform` place one.
- **A click reaches the topmost element under the pointer that handles it, instead of stopping at a box that handles nothing.** Hit testing used to stop at the first sibling whose box held the point, whether or not anything in it took the event. A scene UI of nested canvas elements anchored `TopLeft` with offsets could therefore be clicked only on its last-drawn button, because each element sits in a box inset by its offset and that box reaches back over every earlier sibling. A child whose subtree does nothing with a pointer where it lands, such as a layout's padding box or a decorative panel, is now passed over and the walk goes on to the sibling beneath it, as in Compose. A pointer link counts by its own box, so `padding(..).clickable { }` leaves its padding to whatever is behind it. A node that scrolls, takes focus or asks for a cursor still takes the point, an overlay still blocks what it covers, and a point over nothing but plain boxes finds the same nodes as before.
- **A host with no renderer no longer decodes the scene UI's images.** `loadProject` decoded every image a `canvas_element` names, such as an item icon sheet of 2048 by 1856 pixels, which is 15 MB decoded, even on a game server that draws nothing. `loadProject(files, hasRenderer = false)` now only reads them, to check that their paths resolve, and logs one it cannot read as a drawn host does, so no `CoreSceneContent.CanvasImages` are loaded. `loadSceneContent` and `loadCapabilityContent` take the same `hasRenderer`, and a capability reads it as `SceneContent.Builder.hasRenderer` to skip what only drawing needs. A project loaded that way and then played by `runProject` draws its canvas without its images. Particle sprites and shader effects still load as before.
  - `checkCanvasImages(document, assets)` in `awake:scene:canvas` is the check on its own: it reads each image once, decodes none, and returns the paths it could not read.
  - `hasRenderer` comes before `physicsWorld` in `loadProject`, which stays last so a trailing lambda still makes the physics world. A call that passed `physicsWorld` as its third positional argument names it now.

## [0.7.1] - 2026-10-10

### Added

- **`awake mcp`: a project's files served to an AI agent.** The command line's commands, served over the Model Context Protocol's stdio transport to Claude Code, Codex CLI, Gemini CLI or any MCP client. An agent can then validate a project, read and edit its scenes, and render one as an image it sees, with no Studio running, in a cloud agent or a CI job as well as on a desktop. The tools are `validate`, `list_scenes`, `show_scene`, `set_field`, `add_node`, `remove_node`, `add_component`, `remove_component` and `render`. Edits take `dry_run`, go through the same checks and minimal patch as the commands, and share Studio's MCP vocabulary (`component.field`) where the two overlap.

### Fixed

- **Particles no longer vanish behind props they are in front of.** A particle draw was recorded with the opaque draws, and static meshes recorded after it painted over it, since particles write no depth. It is now a transparent draw, recorded after every opaque one and sorted far to near by where its particles are.

## [0.7.0] - 2026-10-10

Never published: its Publish run stopped before uploading, so these changes first ship in 0.7.1.

### Added

- **`awake render`: a project's scene, played headless, saved as a PNG.** `awake render <scene>` loads the scene as a played project loads its entry scene, plays `--frames` frames and writes what its primary camera sees, `--width` by `--height` pixels, on Vulkan (no window or display) or WebGPU (`--backend`). `--view` shows a debug view instead (`clay`, `normals`, `depth`, `albedo`, `shadows`, `joint-weights`, `wireframe`), and `--camera` picks a camera by its node's name. A script, CI job or agent can now see the scene it edits without Studio. The command line needs Java 25, as the WebGPU backend does.
- **`ProjectRenderPlan`, everything a played project can draw.** `awake:project:runtime` names the render plan a host hands its backend to play a project: lit, shadowed, skinned, textured and instanced meshes, particles and the skybox. A component that needs a pipeline gains it beside the systems `runProject` runs for it, instead of in each host's copy.
- **Clay and rig debug views, and debug views on skinned meshes.**
  - `RenderDebugView.Clay` draws every lit surface one neutral grey, lit by the scene's sun, its shadow and the ambient, with no texture, colour or material and the geometric normal. It's one shared formula, so a textured surface and an untextured one draw the same clay.
  - `JointWeights` gives each of a skinned mesh's joints its own colour, summed by each vertex's weights. Smooth skinning blends, rigid weights show hard seams, and weights that don't sum to one draw darker or brighter.
  - `SelectedJointWeight` paints how much the joint `WorldDebugSettings.renderDebugLayer` names moves each vertex, from blue through green to red.
  - The `skinned` and `skinned_textured` shaders now honour every debug view instead of drawing lit. `SkinnedUniformLayout` gains the sun, the eye, the view and the selected joint after its existing fields, and their lit output is unchanged.
  - Clay and the views work headless, through `readbackAttachment`, on Vulkan and WebGPU alike.
- **A wireframe overlay.** `WorldDebugSettings.showWireframe` draws every opaque mesh's triangle edges in near-black over the frame, over whichever debug view is on, so the mesh's topology reads against the lit frame or clay.
  - A skinned mesh's edges move with its pose: each edge is the mesh drawn again through its own shader, as lines.
  - Edges are drawn at the pixel the surface is on, a thousandth of its distance nearer, so they win against their own faces and stay hidden behind nearer ones, at any range and in orthographic views.
  - It works on Vulkan, through line rasterization, and on WebGPU, which has none, through each mesh's line indices. It is headless-capable on both.
  - Single draws of the `lit_shadow`, `textured` and skinned shaders draw edges. Instanced draws, transparent draws, and shaders that show no debug views draw none.
  - `PipelineRequest.buildEdges` asks for the edge pipeline, which `RenderPlan` requests for every opaque scene format. `PipelineVariant.EdgeOverlay` depth-tests without writing depth.
- **WebGPU's `Renderer.wireframe` draws each mesh's line indices.** It used to pair the triangle indices as lines, which joined the wrong corners.
- **UI images can draw part of a texture, tinted, and pixel-crisp.**
  - The UI texture draw takes a `region` (`TextureRegion`), such as one icon of a sheet, and a `tint` that multiplies each texel.
  - `drawImage` takes a source rectangle, a tint and a `FilterQuality`.
  - `Image` takes `tint` and `filterQuality`.
  - `FilterQuality.None` samples the nearest texel, so pixel art stays crisp when scaled.
  - Existing draws are unchanged: white tint, whole texture, blended sampling.
- **UI images can fill any size as frames, strips and gauges (nine-slice).**
  - `ImageFill` cuts an image, or a region of a sheet, into nine by four slice insets: the corners keep their size, and the edges and centre stretch or repeat.
  - `Modifier.background(ImageFill)` and `DrawScope.drawImageFill` draw it in Compose.
  - `canvas_element` gains an `Image` kind and a `style` holding `image` and `fillImage`: an image's picture, a frame for a Panel, Button or Text, and a Bar's track and fill. A Bar's fill image is cut at its value, not squeezed.
  - A played project decodes the images its canvas names at load, and `SceneCanvas` takes them as `images`.
- **Scene UI elements nest, and the canvas scales with crisp pixels.**
  - A `canvas_element` below another in the scene hierarchy is drawn inside it, anchored and offset within its parent, and moves and hides with it.
  - `SceneCanvas(scale = …)` and `SceneAppLifecycleRuntime.canvasScale` multiply every size, offset, text and image pixel.
  - `drawImageFill` lands every piece on a whole pixel, so frames stay crisp and seamless at fractional scales.
- **Scene UI elements take a full style: corners, borders, gradients, shadows and button states.**
  - A `canvas_element`'s `style` gains `background`, `gradient`, `cornerRadius`, `borderWidth`, `borderColor`, `shadow`, `textColor` and `alpha`, with `hovered` and `pressed` states for Buttons. It is drawn as a Compose `Style` through `Modifier.styleable`.
  - Compose gains `Modifier.background(Brush, Shape)` for gradient fills, and `StyleScope` gains `background(Brush)`, `backgroundImage(ImageFill)` and `dropShadow(Shadow)`.
  - Elements saved before load unchanged.
- **Scene UI elements can lay their children out in rows and columns.**
  - A `canvas_element` with a `layout` places its children with `FlexBox`: `direction`, `wrap`, `gap`, `padding`, `justify` and `align`, and a child's `grow` takes a share of the leftover space.
- **`awake`, a command line for a project's files** (`awake:project:cli`). It validates a project and reads and edits its scenes with no Studio and no GPU, through the scene codec and validation a played project uses. `installDist` builds an `awake` script.
  - `awake validate` checks the manifest, the entry scene and every scene, naming each finding's file and node path. Components nothing installed provides, and tags the manifest's `tags` list leaves out, are warnings.
  - `awake scene list` and `scene show` list the scenes and print one's nodes and components.
  - `awake scene set`, `add-node`, `remove-node`, `add-component` and `remove-component` edit a scene. An edit is refused, and the file left alone, when a value has the wrong type, the component has no such field, or the edit adds a validation error. `--dry-run` reports the change without writing it.
  - An edit changes only what it sets: a hand-written scene keeps its layout, its old component names and the fields it leaves at their defaults, and a one-line scene stays on one line.
  - Every command takes `--json`, and exits 0 on success, 1 on findings or a refused edit, and 2 for a wrong command line.
- **Text can be placed, outlined and shadowed, in scene UI and Compose.**
  - `canvas_element` gains `textAlign`, one of the nine anchor points, for where a Text's or Button's text sits; left out, each keeps its own.
  - A `canvas_element` style gains `textShadow` and `textOutline`.
  - `TextStyle` gains `shadow` (`TextShadow`) and `outline` (`TextOutline`), drawn under a Compose `Text` and a `BasicTextField`'s text.
- **Scene UI elements can follow a node on screen.**
  - A `canvas_element` with `follow` stands where that node is drawn, its `anchor` on the node's projected point, with `followOffset` moving the point in the world. It hides behind the camera.
  - `followBounds` covers the screen rectangle of the node's meshes instead, for a marker around a target.
  - `SceneCanvas` takes a `CanvasProjector`; `SceneAppLifecycleRuntime` supplies one from the camera it draws with.
- **Scene UI shows game state without code.**
  - A `canvas_element`'s `bind` reads a node's component fields each frame: a Bar's fill as `value` over `max`, and a Text's words from a template such as `HP {health.current}/{health.max}`.
  - Fields are read through each component's scene binding, so a game's own components bind too, on every target.
- **An Awake add-on in a manifest needs no version.** A `plugins` entry's `artifact` from one of Awake's own groups (`com.awakekt.awake` and below) may leave out `version`; the game takes it at the Core version it builds on, so the two can't drift apart. Any other artifact still names its version.
- **Blueprints play in a project, as a capability it opts into.** The new `com.awakekt.awake.project:blueprint` module has `BlueprintCapability`. A project names it in its manifest's `plugins` (id `com.awakekt.awake.blueprint`) and passes it to `loadProject`; its scene's `blueprint` components then run with Core's blueprint runtime, after the physics step, so sensor events fire. Every graph the scene names is read and checked when the project loads, so a broken one refuses the load. A host that edits graphs while the game runs, such as an editor's Play, puts a `BlueprintReloads` in the scene's content and swaps edited graphs in with it. The project runtime itself still knows nothing of blueprints, so a game without them carries none of this. `SceneSystemPlan.physicsSystem` is public, for any capability whose systems read the physics step's contacts or remove bodies.
- **Dialogs and sheets have upstream's close X.** `ShadcnDialog` and `ShadcnSheet` now draw the close control shadcn's `DialogContent` and `SheetContent` draw by default: Lucide's X, 16dp in from the panel's top-right corner, at 70% opacity until hovered. It calls `onDismissRequest`, is labelled "Close", and is addressable as `<id>.close`. Pass `showCloseButton = false` to leave it out, for example where the content draws its own close. Apps that drew their own X in a dialog's header can now drop it. `ShadcnIcons.x` points at the new glyph.
- **A skeleton overlay.** `WorldDebugSettings.showSkeleton` draws each animated skin's bones as lines over the scene, in its current pose: one from every joint to the nearest joint above it, passing through bones the skin doesn't bind, such as an armature root. Each bone takes its joint's `JointWeights` colour, so the bones and the weight paint read together. It shows whether a character's rig sits inside its mesh and moves with it. The engine showcase's Debug panel has a **Skeleton** toggle.
- **`debugLayerColor(layer)`** in `render:passes` gives the colour the layer and joint debug views paint a palette index, on the CPU. The shaders use the same `DEBUG_LAYER_HUE_STEP`, so a line or a UI swatch drawn in it matches them.

### Fixed

- `FlexBox` with `alignContent = Stretch` no longer counts each line's share of the free cross space twice, which pushed centred and later-line children past where they belong.
- **Debug lines draw over every surface, on both backends.** The scene feature recorded them after the primary pipeline's draws but before every other pipeline group, so geometry in another vertex format (a skinned mesh, a textured surface) painted over the lines where they overlapped. A skinned mesh hid its own skeleton, and a bounds box vanished behind a leg. Vulkan hid it in part by writing depth from its lines; WebGPU didn't. Lines are now recorded last in the scene pass, after the wireframe overlay and transparent surfaces. `SharedOpaqueRenderFeature.recordLines` records them.
- **A running character no longer shakes on a bump.** `locomotion_animation` chose idle, walk or run from a single frame's speed, so two slower frames up a step or against a wall switched the clip and restarted its cycle. It now chooses from the speed across the ground smoothed over a tenth of a second; a confirmed stop still stands at once.
- **A jump no longer snaps mid-air.** `locomotion_animation` looped the `jump` and `fall` clips, so a rise or fall longer than its clip wrapped back to the first frame. The clips for the air now play once and hold their last frame.
- **Depth fog no longer fogs batched, skinned and textured meshes as if they were the background.** The scene-depth pass, the camera's own depth that depth fog, water and soft particles sample, had a pipeline for the primary vertex format alone. Instanced (including automatically batched), skinned and textured meshes were missing from it, so the fog read whatever stood behind them and blended them toward the fog colour: a batched cube in front of the ground looked see-through. The scene-depth pass now draws every kind of caster the shadow pass does, on Vulkan and WebGPU, built by the same code, with no shadow depth bias. `DepthOnlyPipeline` takes `shadowBias` on both backends.
- **The engine showcase no longer draws a white rectangle under its toolbar.** An early proof that a sample's 2D content needs only `render:passes2d`, a system that staged a hard-coded white quad into the UI every frame, was still installed, on every showcase. It's removed; the 2D showcases demonstrate 2D drawing properly.
- `ShadcnSlider` and `ShadcnRangeSlider` fill the width they are allowed, as shadcn's `w-full` slider does. One placed without a width used to measure zero wide and could not be dragged; a caller's own `width` or `weight` still wins.
- **The Maven fallback serves a release again when no Vulkan release has a bundle yet.** Its index page read the versions of each family it holds, and with no Vulkan bundle the lookup of the missing Vulkan folder failed the whole script under `pipefail`, so the v0.6.0 fallback deploy stopped without a word. A family with no bundle is now listed as nothing.
- **`validateProject` accepts a manifest's `tags` list.** It refused any project that listed its tags with "manifest has unsupported property: tags". It now checks the list as the engine does: no duplicates, and each a tag the `tag` component accepts.
  - A manifest list (`assetRoots`, `tags`) that isn't an array of strings is now an error the task reports, where an object in it stopped the task with an exception, a number passed, and a value that wasn't an array was ignored.
- **A Vulkan release reaches Maven Central again.** The Vulkan family's Android native library now stages for the release's single Central deployment, as its other two modules do. Its absence failed the `vulkan-v0.1.20` release before anything was uploaded, so 0.1.20 is a gap and 0.1.21 is the next Vulkan release. Each Vulkan snapshot now resolves the release's task list too, so a module missing from it fails on `main` instead of at the tag.
- **Web touch and clicks land where you see them.** The browser host sized the canvas buffer from the window and measured pointers against the window at the device pixel ratio. A page that makes the canvas a different size, such as `100vh` on a phone with its toolbar showing, stretched the buffer, so touches landed further off the further down the screen they were. The buffer is now sized from the canvas's own box on the page, and mouse and touch are mapped through that box into buffer pixels. `bindWindowPointerInput` and `currentCanvasSize` take the canvas, defaulting to `awake-canvas`.
- **The showcases' canvases fill only the visible height** (`100dvh`). At `100vh`, the bottom of the frame hid behind a phone's toolbar.

## [0.6.0] - 2026-10-10

### Added

- **An additive surface can stay lit.** A textured `mesh_renderer` drawn `additive` adds only its base and emissive colour, unlit, which suits fire, sparks and glows. Its `pbr_material` can now set `"litWhenAdditive": true` (`PbrMaterial.litWhenAdditive`) to add the colour the scene's light gives it instead: the sun's direction, its shadows, the ambient and point lights shade it as they shade an opaque surface, and it is still added, never covering what is behind it. Fog fades it out either way rather than adding the fog colour over its quad. The default is unchanged. The shared packer turns the draw's blend and the material's switch into one `TexturedBlend` code, which the textured shader reads on Vulkan and WebGPU alike.
- **Entity tags.** A scene node's `tag` component (`"tags": ["enemy", "flying"]`) becomes its entity's `Tags` (`awake:ecs`), and gameplay finds entities by role with `world.withTag("enemy")` and `world.hasTag(entity, "enemy")`. An entity can have several tags; each is letters, digits, `_`, `.` and `-`. A project can list its tags in the manifest's optional `tags`, which editors offer as choices: `ProjectContentValidator.unlistedTagIssues` warns about a scene tag the list leaves out, and `loadProject` logs it. A prefab's tags ride on its root entity.
- **A scene binds its controls as input actions.** A new `input_actions` component names actions and what triggers each: keys, pointer buttons and on-screen controls, active while held, for the frame pressed, or switched by each press, and a toggle can start on. Systems ask for an action, never a key. A player's `movement_control` follows `move`, `jump` and `run`, which keep today's keys (W A S D or the arrows, Space, Shift held) unless the scene rebinds them, and a game reads actions of its own with `world.inputActions()`. A `canvas_element` naming an action adds to it, so a `run` Button runs and a button for a game's own action holds and presses it. A key bound to two actions is refused. The mapping itself is `InputActions` in `awake:core:input`. Running unless a key is pressed to walk is a `run` action with `"trigger": "Toggle"` and `"startsOn": true`.
- **An editor or tool opens a scene without the game's code.** Decoding with `registry.sceneJson(keepUnknownComponents = true)`, or `SceneSerializers.createJson(keepUnknownComponents = true)`, keeps a component nothing registered as a `SceneUnknownComponent` holding its JSON, instead of refusing the scene. The rest of the scene validates and instantiates; the unknown component runs nothing, is kept on its entity as `SceneUnknownComponents`, and is written back, key for key, when the scene or its world is saved through any scene `Json`. `SceneValidator.unknownComponentIssues` names each one. `loadProject` and the default `Json` still refuse such a scene, so a shipped game fails loudly on a component it doesn't link.
- **A free-fly camera's keys are input actions.** `CameraGesturePolicy.flyActions` binds the `fly` and `rise` axes and the `fast` button (`CameraFlyActions`), so a host rebinds free-fly without code in `CameraSystem`; the defaults are still W/S/A/D, E and Q, and Shift. `CameraInputProcessor` flies by `CameraControlConfig.flyActions`, by default the same with Space rising too, as before. `InputSnapshot` is now an `ActionInputSource`, so code without a scene reads a frame straight into `InputActions`.
- **An editor can play a project's own capabilities.** `SceneDocumentEditSession` takes a `componentRegistry`, which Play's snapshot is encoded, decoded and instantiated with. An editor that loads each project into a `SceneComponentRegistry.scoped` registry passes it, so a component only that project registers survives into Play; the default is still the global registry. `SceneManager.switchTo(document, componentRegistry)` instantiates the editing world with such a registry as it is. `loadCapabilityContent(scene, files, capabilities, loaded)` adds what a game's capabilities load to content the host already holds, running only their `load` and none of Core's, so an editor that keeps Core's content loaded while a scene is edited still starts Play at once. A manifest's `plugins` entry may leave `path` empty when it names a `capabilityClass`: a capability compiled into the game's own app project has no file in the project.
- **Vulkan releases reach Maven Central as one deployment and are served by the fallback repository.** A `vulkan-v*` release stages its three modules and uploads them once, as a Core release does, and attaches the bundle to its GitHub Release whatever Central says. The fallback at `https://awakekt.github.io/awake/` now serves the newest two Vulkan releases beside the newest two Core releases, so a desktop game can build on a Vulkan release Central refused.

### Changed

- **`backend:vulkan`, `backend:vulkan:bindings` and `backend:webgpu` document their whole public API.** Every public class, function and property has KDoc, and Detekt now enforces it for all three modules, as it already did for `backend:jolt`.
- **`awake:core:text` no longer ships the Roboto `.ttf` files.** They were only the font atlas generator's input, and nothing loaded them at run time; the packed atlases text is drawn with are unchanged. Each `core:text` artifact, and every game that uses it, is about 1.1 MB smaller (the desktop jar goes from 1.6 MB to 1.0 MB). The faces now live in `awake/ui/font-atlas-generator/fonts/`.

### Deprecated

- `MOVE_ACTION` and `JUMP_ACTION` in `awake:project:runtime`: use `MovementActions.MOVE` and `MovementActions.JUMP` from `awake:scene:controls`, the names of the input actions a player follows.
- `KeybindingProfile`, `KeyBinding`, `KeybindingProfileBuilder` and `keybindingProfile` in `awake:scene:controls`: use `InputActions` from `awake:core:input`, or a scene's `input_actions`. `CameraGesturePolicy.flyKeys`, `defaultFlyKeys()` and `CameraFlyAction`: use `CameraGesturePolicy.flyActions` and `CameraFlyActions`. A policy given `flyKeys` still flies by them.

### Fixed

- **Character sweeps and overlap queries make far less garbage on desktop and Android.** `JoltPhysicsWorld` keeps the Jolt shapes, collectors, settings and filters `shapeCast` and `overlapShape` used to build on every call, each registered with a `Cleaner`. A character controller's sweep now allocates about 500 B instead of 3.1 KB, and an overlap query about 100 B instead of 1.5 KB, so a scene's garbage no longer grows with how many characters it moves. `MeshColliderSystem` no longer builds a `KClass` per collider each tick. A world's queries share their scratch objects, so use a world from one thread at a time, as the loop that steps it does.
- **Snapshots keep arriving on a busy day.** A push to `main` no longer cancels the Publish run already in progress, which threw away the snapshot it was about to publish; on a day of steady merges none was published. A run in progress now finishes, at most one more waits, and each newer push replaces the waiting one, so a snapshot lags `main` by at most one run.
- **A game project with a wasmJs module configures.** `com.awakekt.awake.plugin.project-content` registered a bare `check` task in a project's root, so when Kotlin's wasm setup later applied Gradle's lifecycle plugin there, configuration failed with "Cannot add task 'check' as a task with that name already exists". The plugin now applies `base` and hangs the content checks on its `check`.
- **A physics world holds an open-world region.** `JoltPhysicsWorld` allowed 5,000 bodies on desktop, Android and iOS, and Jolt.js's default of 10,240 on wasm; one more threw "ran out of bodies", so a region with thousands of prop colliders and characters could not load. Every backend now allows 65,536, Jolt's own suggestion for a real project.
- **A turned skinned mesh is lit from where the light is.** A skinned mesh drawn on its own (`skinned_textured` and the non-instanced `skinned` shader) lit its pose-space normals against the world's light, so turning the entity turned its lit side with it while its shadow stayed right. Both shaders now turn the normal by the entity's `model`, which the skinned uniform block already carried for the shadow pass; instanced skinned meshes already did.
- **A walking character moves on every frame.** `CharacterControllerSystem` stepped characters at the fixed rate and showed only those poses, so with more frames than steps, as on a 120 Hz display, a character stood still on every other frame: a camera following it shook and its walk stuttered. It is now an `InterpolatedSystem`, as `PhysicsSystem` is. Between steps it shows each character between its last two stepped poses, the yaw turning the short way, and each step starts from the real pose. `CharacterController.teleport` shows the new place at once instead of blending to it. A host that never interpolates sees the newest step, as before.
- **A project played with `runProject` draws its `terrain`.** Only Studio installed `TerrainContentSystem`, so the project player, a game host and an app built on the template showed a scene's props over no ground. On a renderer, a played scene now draws each `terrain`, with the built-in terrain shading or the surface its `surface` names. A project's content holds the layered-terrain kit's provider (`awake.terrain.layers`), and a host that runs the scene's systems itself passes providers under `CoreSceneContent.TerrainSurfaces`. Closing the scene's systems detaches the terrains; a headless host draws none.
- **No hard edge across baked terrain at night.** A layered terrain with a lightmap was dark inside the shadow distance and lit like noon beyond it when the sun was below the horizon, split by a straight line at the shadow range's far end. The bake's sunlit share now fades out as the sun sets, so at night the bake sits at ambient everywhere, like the rest of the scene. Daytime lighting is unchanged.
- **A game's shrunk Android release no longer crashes at launch.** R8 renamed classes and fields that Core's native code finds by name, such as jolt-jni's contact listener and the Vulkan bindings' models and `Function4` callback, so a minified release aborted creating its physics world or Vulkan device. The Jolt backend (`:awake:backend:jolt`), the Vulkan bindings (`:awake:backend:vulkan:bindings`) and the shader compiler (`:awake:asset:shader-compiler`) now ship consumer R8 rules in their Android artifacts, so an app needs no keep rules of its own for them. A test fails when the Vulkan bindings' C++ names a class those rules don't keep, and the nightly device tests launch the engine showcase's shrunk release.
- **The Vulkan backend starts on a driver without `VK_EXT_debug_utils`.** `GraphicsDevice` created its debug messenger whatever the instance enabled, and the bindings called `vkCreateDebugUtilsMessengerEXT` through the null pointer such an instance returns, so an app on a driver with no validation layer, such as an emulator's software Vulkan, crashed creating its device. It now sets up the messenger only when the instance has the extension, and the bindings report a missing one instead of calling it.
- **A raycast makes far less garbage on desktop and Android.** `JoltPhysicsWorld.raycast` reuses its settings, collectors and filters as shape casts do, and normalizes its direction without a temporary vector: a ray now allocates about 280 B instead of 940 B.
- **Roboto's license notices name the right license.** The Roboto 3.015 font Awake uses comes from Google Fonts' `ofl/` directory and is licensed under the SIL Open Font License 1.1, as its own `name` table says, but every `Roboto-LICENSE.txt`, including the one `awake:core:text` ships beside its UI font atlases, carried the Apache License 2.0. They now carry the OFL with Roboto's copyright notice; `LICENSES/OFL-1.1.txt` and a Roboto entry in `NOTICE.md` are added, and the generated `Roboto*UiFontData` atlases, a modified version of the font, mark their data as `OFL-1.1`.
- **A scene with `texture_clips` exports as one that loads.** `texture_clips` shows its cell through a `TextureAnimation` it gives the entity, and exporting the world saved that as a `texture_animation` of its own beside the clips, a pair no scene may have. An editor that saved such a scene, or played a copy of it, got a document that failed validation. `TextureAnimationBinding` now leaves out the animation of an entity with `TextureClips`, which the clips export.

## [0.5.0] - 2026-10-09

### Added

- **Read a published project over the network, checked file by file.** `IndexedAssetSource(index, fetch, cache)` in `awake:project` reads each file a `ProjectIndex` lists through the host's `fetch`. Every file is checked against its size and SHA-256 before a parser sees it, and a `ContentCache` keyed by SHA-256 keeps it, so a file unchanged between releases downloads once. `prefetch` reads a list ahead of play and reports progress. A mismatch fails the read and names the file, and a corrupt cached copy is fetched again.
- **A project runs with no renderer, as a game server runs it.** `SceneHostServices.headless(input, physics, content)` makes a host that doesn't draw, and `LoadedProject.sceneSystems(input, renderer = null)` builds a loaded project's systems with its own physics world, content and capabilities. On a headless host the scene simulates as it does in a drawn game, and the systems that make GPU content (particle sprites, shader effects) are left out. `SceneSystemPlan.hasRenderer` tells a capability which kind of host it's planning for.
- **The project runtime is checked to need no display.** `verifyHeadlessRuntime`, part of `awakeVerify`, fails a change that puts a GPU backend or the window module on the path of `awake:project` or `awake:project:runtime`, naming the chain, so a game server keeps playing projects with no renderer.
- **A manifest names where a plugin's runtime code is published.** `AwakeProjectPluginReference` gains `artifact` (`group`, `name`, `version`) and `capabilityClass`, the `SceneCapability` object's fully qualified name, so an export or an editor can resolve what a project's plugins need. The validator checks both, and a required plugin with no linked capability is still refused, now naming its capability class and artifact too.
- **One process can load projects whose components share a name.** `SceneComponentRegistry.scoped()` holds only what is registered on it, keeps its serializers out of the global set and decodes with its own `sceneJson()`. `loadProject(files, registry, capabilities)` loads a project into such a registry, decodes its scene and prefabs with it and plays it with it, and `registerProjectComponents` prepares one for a host that decodes scenes itself. Global registration is unchanged for a game that loads one project.
- **A project scene plays streamed terrain with no Kotlin.** Core's streamed-terrain capability registers `paged_terrain`; `loadProject` reads its page index and shared images, and the scene streams cells around the primary camera, draws them as one clipmap (with terrain layers when the index names a palette), and keeps collision cells near the camera through the scene's physics step when the component is a `collider`.
- **Characters the player doesn't drive.** `movement_control` takes `driver`: `Player` (the default) follows the keys and touch controls relative to the camera, while `Agent` leaves the intent to code, such as AI, a network or a script, as a world-space direction. `PlayerInputSystem` and the touch controls now drive only player characters, and `CharacterControllerSystem` and `MatrixRelativeMovementSystem` move an agent in world space, so a monster or a remote player walks with the same walls, steps and slopes as the player.
- **AI agents walk through the character controller.** A `patrol`, `chase` or `flee` agent with a `movement_control` whose `driver` is `Agent` is steered through it at the behaviour's speed (`MovementAgentPlacement`, `MovementControl.moveSpeed`), so with a `character_controller` walls stop it and it climbs slopes and steps instead of walking through them. Each frame clears those intents first (`AgentIntentResetSystem`), so an agent that arrived or lost its target stops. `AgentPlacement.steer` passes the behaviour's velocity to a placement. A behaviour agent with a `character_controller` and no `Agent` control is refused at load, where the controller would have held it in place.
- **A host can hand Core's capabilities the content it already holds.** `CoreSceneContent` names the keys Core's capabilities read from `SceneHostServices.content`: `CollisionMeshes`, `ParticleSprites` and `ShaderEffects`. An editor that loads that content while a scene is edited builds it with `SceneContent.build` and runs `sceneSystemsFor`, instead of keeping its own list of Core's systems. `loadSceneContent` and `runProject` fill the same keys and behave as before. A paged terrain's content still comes only from `loadSceneContent` (#553).
- **Spawn into a running scene.** `SceneAppLifecycleRuntime.spawn(node)` puts a scene node and its children into the running world, as loading the scene does: components attached, and models given renderers through the scene's asset library. `SpawnedNode.despawn()` takes it out and releases what its renderers held. In a played project, `spawn(project, node)` also starts its skinned glTF models animating. Use it for a player joining over the network, a monster a server spawns, a drop or a projectile.
- **Teleport a character.** `CharacterController.teleport(transform, position)` puts a character at a position at once, without sweeping through what lies between, and stops its fall. Use it for a respawn or a portal; movement still goes through `movement_control`.
- **A capability's systems can spawn.** `SceneHostServices.spawn(node)` puts a node into the running scene from inside a capability's system, for whatever joins the scene while it plays (a player over the network, a monster a server spawns). `runProject` gives its systems a spawner that also starts skinned models. A host that builds its own services adds one with `withSpawner`, and `canSpawn` says whether it did.
- **A fallback Maven repository for releases Maven Central refuses.** Each Core release attaches its signed files to its GitHub Release, and the newest two are served from `https://awakekt.github.io/awake/` under the same coordinates, so a build adds one repository line after `mavenCentral()` to resolve a release Central refused under its publishing limits.

### Changed

- **`compose:ui` and `compose:foundation` document their whole public API.** Every public class, function and property has KDoc, and Detekt now enforces it for both modules, as it already did for `compose:runtime`.
- **Maven Central releases are smaller.** Each published module now ships an empty placeholder javadoc jar instead of the Dokka HTML jar (about 1.1 MB per target, uploaded once per KMP target), and the checksum files of `.asc` signatures and the SHA-256 and SHA-512 checksums, which Central does not require, are no longer uploaded (publish plugin 0.37.0). IDEs still read KDoc from the sources jar, and `./gradlew developerDocs` still builds the Dokka API reference.
- **A Core release reaches Maven Central as one deployment.** The modules and the Gradle plugins are staged together and uploaded once, so a release publishes whole or not at all, where two uploads could leave modules on Central without the plugins that build against them.

### Removed

- **Paged terrain uploads moved to the shader pack.** `PagedTerrain` no longer uploads to the GPU: its upload journal and binding numbers (`uploadJournal()`, `initialTextures()`, `isUploaded()`, `updates()`, `bindings`, and `TERRAIN_HEIGHT_PAGES_BINDING` / `TERRAIN_PAGE_TABLE_BINDING` in `com.awakekt.awake.terrain`) are removed, and it is no longer a `ContentTextureUpdates`. Use `PagedTerrainUploads(terrain)` and the same-named constants in `awake:asset:shader-pack`, which `pagedTerrainContentFeature` already uses; `PagedTerrainUploads` also refuses a surface on a reserved binding. `PagedTerrain` now exposes `residentPages`, `resident`, `residencyRevision`, `fallbackRevision`, `surfaceFallbackRevision` and `surfaceFallbacks` for uploaders, and its residency, edit and save API is otherwise unchanged.

### Fixed

- **A game server plays a scene with streamed terrain.** On a headless host, `paged_terrain` streams its cells and keeps their collision without asking for a renderer, which a headless host refuses.

## [0.4.0] - 2026-10-09

### Added

- Add an integrated 2D runtime showcase with editable chunked tiles, animated sprites, orthographic viewport scaling and planar Jolt physics, verified through the sample app on Vulkan and WebGPU.
- Orthographic cameras support virtual viewport scaling (`fit`, `extend`, `fill`, `stretch`, `screen`). Shared allocation-free viewport math resolves world extents and pixel bounds, scene rendering and picking use the same view, and captures accept their own pixel dimensions. Camera export preserves authored dimensions across resizing; the 2D sprite showcase cycles strategies with V.
- Added streamed terrain with one clipmap over bounded height, control and lighting pages, a shared palette and coarse fallback, frame-safe Vulkan/WebGPU region uploads, per-cell scene collision, and revision-aware page editing and saving.
- Add finite orthogonal tilemap layers with atlas mapping, editable cells, cached chunk meshes, camera-frustum culling, and scene document binding on Vulkan and WebGPU.
- WebGPU shader hot reload support via `ShaderReplacement` capability, allowing runtime WGSL pipeline swapping and dependent bind group cache invalidation.
- Runtime shader hot reload for UI pipelines (`UiQuad`, `UiGlyph`, `UiTexture`, `UiRoundedQuad`, `UiTargetComposite`) via `ShaderReplacement` across Vulkan and WebGPU backends.
- Support per-instance RGBA tinting of instanced skinned draws on Vulkan and WebGPU, defaulting omitted tints to white while preserving the joint-palette layout used by depth and shadow passes.
- Report GPU frame time on WebGPU adapters supporting timestamp queries and include offscreen scene and UI rendering in frame timing on Vulkan and WebGPU without blocking for readback.
- Headless WebGPU test harness `HeadlessWebGpuEngine` and `webGpuHeadlessPlan` in `:awake:backend:webgpu` to boot a production `RenderPlan` dynamically over wgpu-native GLFW surfaces, verified with a lit shadowed cube frame test against committed pixel baselines and negative control.
- Sprite manifest clips can wrap across atlas rows in reading order, starting partway along their declared first row. Long animations no longer require a single wide texture; grid alignment, uniform cell size, bounds, contiguous playback order and fixed timing remain validated.
- Verify the showcase's production WebGPU render plan with an offscreen pixel comparison covering lit geometry, scene depth, and depth fog in CI.

### Fixed

- Preserve virtual viewport scaling in scene framebuffer captures by passing the capture's pixel dimensions to the scene planner.
- Validate WebGPU shader reloads through the GPU driver on browsers and desktop, preserve running pipelines after rejected replacements, and release abandoned prepared candidates.
- Preserve running shader identity across consecutive UI reloads on Vulkan and WebGPU and validate WebGPU UI pipeline candidates before swapping them in.
- Release Vulkan camera-depth resources and placeholder descriptor layouts during engine teardown.
- Make the template consumer check work on runners without ripgrep and preserve an existing snapshot repository declaration.

## [0.3.0] - 2026-10-07

### Added

- Added AndroidAudioPlayer backed by AudioTrack for low-latency PCM audio, volume mixing, and stereo panning on Android (#155).
- Add backend-neutral `DegreesOfFreedom.PLANE_2D` body creation and scene `physics_body.degreesOfFreedom`, enforced by Jolt on Desktop, Android, iOS and Web, with X/Y translation and Z rotation for 2D simulations.
- Add scene-authored `sprite_clips` with named runs, simulation-time playback, switching, pause and one-shot completion; share the extracted `core:animation` frame clock with existing textured-mesh clips and animate the firefly showcase through scene data.
- Render scene sprites as unlit transparent atlas quads on Vulkan and WebGPU, with nearest filtering, cell sizing, flips, tint and paint order; migrate the generated sprite showcase to the sprite component.
- Import sprite-gen regular-grid manifests as named sprite clips, bake metadata into scene documents, and drive the 2D showcase idle animation from its real manifest.
- **Copy, cut, paste and select-all in iOS text fields.** The iOS view answers UIKit's standard edit actions, so the edit menu and a hardware keyboard's Cmd+C/X/V/A work in a focused Awake text field: copy and cut put the field's answer on `UIPasteboard`, paste types the pasteboard's text, and a password field still gives nothing (#252).
- **Export a standard JSON Schema (Draft 2020-12) for scene documents and validate example scenes against it.** Generates a deterministic JSON Schema from `SceneComponentCatalog` with sorted keys and definitions, canonical snake_case component discriminators, and validation for data types, numeric ranges, and open `custom` extensions (#445).
- Annotate controls, character, and AI behavior components (`camera_rig`, `movement_control`, `character_controller`, `navigation`, `patrol`, `chase`, `flee`) with `@PropertyRange` and record numeric property decisions (#446).
- Scene document `day_cycle` now declares property ranges for `dayLengthSeconds`, `time` and `noonElevationDegrees`, and the remaining environment and lighting components (`ambient_light`, `fog`, `skybox`, `light`) record which numeric fields are deliberately unconstrained (#446).
- Scene document components `canvas_element` (`width`, `height`, `fontSize`, `value`), `pbr_material` (`metallic`, `roughness`, `alphaCutoff`), and `physics_body` (`layer`) declare property ranges matching their validation rules, and unconstrained coordinates and factors in `camera`, `canvas_element`, and `pbr_material` are recorded in the numeric decisions ledger (#446).
- Added `@PropertyRange` bounds and decisions for Batch 5 scene components (`locomotion_animation`, `keyframe_animation`, `texture_animation`, `texture_clips`, and `terrain`).
- Added property range annotations for particle emitter scene component, completing property range coverage across all registered scene components (#446).
- **Verification of scene components reference documentation.** `SceneComponentReferenceDocsTest` now validates field types, defaults, and numeric range constraints against `SceneComponentCatalog.schemas()`, ensuring reference documentation does not drift from component schemas (#447).
- Map `PropertySchema` onto `InspectorFieldScope` via `SchemaInspectorRenderer` and extend `InspectorFieldScope` with integer, color, readOnly, section, nullable, and list field kinds (#448).
- **Shaders as project data: `awake:asset:shader-document`.** A shader document is a JSON file a published project ships: a restricted subset of ASL with a surface (`background`, `overlay` or a displaceable `plane`), named parameters and textures, expressions over engine inputs (`time`, `uv`, `viewDirection` and others), and `let`/`var`/`if`/`for`/`discard_if` statements. `ShaderDocuments.compile` checks it against `ShaderDocumentLimits` before anything compiles (size, nesting, cost, loop bounds, texture samples), types it by WGSL's rules, folds every constant so none can fail in the shader compiler, and replaces every name with a generated one; each issue names its path and what is wrong. A `CompiledShaderDocument` emits WGSL for both backends and builds a `ContentFeatureSource` fed by `ShaderEffectInputs` (clock, model matrix, parameters). Every document that passes is valid WGSL: naga validates hand-written and 1,200 seeded random documents in both clip spaces. Scene binding follows in `awake:scene:shader` (#476, part of #456).
- **A project's shader documents draw in its scenes: the `shader_effect` component.** A node names a `*.shader.json` document the project ships, with parameter values and an image for each texture, and the generic player draws it as a sky, an overlay or a plane placed by the node, on Vulkan and WebGPU alike, with no Kotlin in the project. The new `awake:scene:shader` module holds the component, `loadShaderEffects`, which compiles each document once and never throws, and `ShaderEffectSystem`, which advances each effect's clock, follows its node, updates parameters in place and re-attaches when a document changes. `loadProject` loads them, `sceneSystemsFor` runs them, and `SceneHostServices` takes the loaded documents as `shaderEffects`. A document or effect that does not check out is logged with its node and parameter, and only that effect is not drawn (#477).
- **Scene capabilities: a game's own components and systems in a played project.** A `SceneCapability` names the scene components it adds, reads what its systems need from the project's files into `SceneContent`, and adds the systems a scene that uses it runs. Pass capabilities to `loadProject`, `loadSceneContent` and `sceneSystemsFor`; they run after Core's, which use the same contract. A plugin the manifest marks `required` must have a capability with its id, and a scene component no capability registers refuses the load, naming the component (#508).
- Add an animated transparent sprite atlas, generated with sprite-gen, to the orthographic 2D engine showcase.
- Add an original RPG ranger and thorn beast sprite sample with transparent twelve-frame breathing idle loops, manifest import, and a dedicated engine showcase entry.
- **A `sprite` scene component, in a new module `awake:scene:scene2d`.** The first 2D scene component: one cell of a frame sheet (`texture`, `columns`, `rows`, `frame`), sized by `pixelsPerUnit`, with `flipX`, `flipY`, a `tint` and a `sortOrder`. Its schema validates the sheet and the frame, `SpriteBinding` attaches a live `Sprite` a game can change and exports it back, and `DefaultSceneComponentResolvers` registers it. Nothing draws it yet: the sprite draw feature, unlit and nearest-pixel rendering follow in later PRs (#158).

### Changed

- **The browser canvas host moved to `awake:engine:window`.** Its wasmJs target now owns the canvas frame loop (`runBrowserCanvas`), canvas sizing, pointer, touch, wheel and keyboard input, and the hidden-`<input>` text bridge (`DomTextInputBridge`). `awake:backend:webgpu` keeps only the WebGPU device and surface, and `launchWebGpuGame` keeps its signature. `bindWindowPointerInput`, `bindWindowKeyboardInput`, `bindWindowTextInput` and `DefaultDomGameplayKeys` moved from `com.awakekt.awake.webgpu.application` to `com.awakekt.awake.engine.window`; update the imports. There are no deprecated aliases (#320).
- `SceneHostServices` carries what a scene's capabilities loaded as one `content` map, read with `loadSceneContent`, instead of the `particleSprites`, `collisionMeshes` and `shaderEffects` fields. `loadProject` takes `capabilities` before `physicsWorld`, so a trailing lambda still names the physics world. `ParticleContentSystem` and `ShaderEffectSystem` are `AutoCloseable`, and their `release()` is now `close()` (#508).
- Make engine-showcase navigation responsive with a scrollable sidebar and mobile hamburger sheet, and move debug controls and detailed stats into a dismissible panel with touch-accessible phase timings.
- **`awake:ai:behavior` no longer depends on the scene layer; its scene components moved to `awake:scene:ai` and `awake:scene:navigation`.** The `patrol`, `chase` and `flee` schemas and bindings (`ScenePatrol`, `SceneChase`, `SceneFlee`, `PatrolBinding`, `ChaseBinding`, `FleeBinding`), `AiBehaviorBindings` and `registerAiBehaviors()` are now in `awake:scene:ai`, package `com.awakekt.awake.scene.ai` (was `com.awakekt.awake.ai.behavior`); `SceneNavigation`, `NavigationBinding` and `NavigationGrid` are in `awake:scene:navigation`, package `com.awakekt.awake.scene.navigation`. `PatrolAiSystem`, `ChaseAiSystem` and `FleeAiSystem` now take an `AgentPlacement`, which reads an entity's position and moves it: in a scene pass `TransformAgentPlacement`, from `awake:scene:ai`. Scene documents do not change. A project that registers or runs these behaviours in a scene adds `awake:scene:ai`. There are no deprecated aliases (#386).
- **The terrain surface types moved to a new scene-free module, `awake:terrain`.** `TerrainSurfaceReference`, `TerrainSurfaceProvider` and `TerrainSurface` were in `awake:scene:scene3d`, so a surface provider had to depend on the scene layer. Their package is now `com.awakekt.awake.terrain` (was `com.awakekt.awake.scene.rendering.terrain`); update the imports. `scene:scene3d` depends on `awake:terrain` with `api`, so code that already depends on it needs no new dependency. `awake:kit:terrain-layers` now depends on `awake:terrain` and `asset:shader-pack` instead of `scene:scene3d`; code that used `scene:scene3d` through it must declare that dependency itself. There are no deprecated aliases (#386).
- **The world-cell types moved to a new scene-free module, `awake:world`.** `WorldCellCoord`, `WorldPartitionConfig`, `AsyncWorldCellStreamListener`, `CellContent` and `CompositeCellStreamListener` were in `awake:scene:world`, so `awake:navigation` depended on the scene layer to stream its grid by cell. Their package is now `com.awakekt.awake.world` (was `com.awakekt.awake.scene.world`); update the imports. `scene:world` depends on `awake:world` with `api`, so code that already depends on it needs no new dependency. `awake:navigation` now depends on `awake:world` and `awake:ecs` instead of `scene:scene-core` and `scene:world`; code that used those through it must declare them itself. There are no deprecated aliases (#386).
- `awake:project:runtime` uses the engine's own vocabulary instead of "play" names: `PlayableProject` is `LoadedProject`, `loadPlayableProject` is `loadProject`, `playProject` is `runProject`, `PlaySystems` is `SceneSystemSet`, `playSystemsFor` is `sceneSystemsFor` and `PlayServices` is `SceneHostServices`. There are no deprecated aliases; callers rename.

### Removed

- **The no-argument `ParticleSystem()` constructor is removed.** It was deprecated in 0.2.0 because it silently turned off entity following and rotation orientation. Pass a placement: `TransformPlacement` in a scene, or `EmitterPlacement.None` when an emitter should not follow or turn with its entity on purpose. The once-per-system warning that only this constructor could trigger is gone with it, and `awake:particles` no longer depends on `awake:core:logging` (#423).

### Fixed

- Preserve landscape swapchain dimensions during Android quarter-turn orientation changes instead of inverting already-rotated surface extents, preventing horizontally stretched rendering.
- Shader DSL (ASL) WGSL output keeps the parentheses an expression needs: a negated sum or a double negation, `&&` mixed with `||`, a comparison of comparisons, and an integer quotient on the right of `*` no longer emit WGSL that computes something else or that naga or Tint refuses.
- Shader DSL (ASL) WGSL output keeps the grouping of a right-nested operand: `viewProjection * (model * position)` is two matrix-vector products instead of a matrix-matrix product first, which the skinned, instanced, shadow and terrain vertex transforms now save per vertex, and `a + (b + c)` no longer rounds as `a + b + c`.
- A played project no longer leaks its physics world: `LoadedProject` is `AutoCloseable` and `close()` destroys the world `loadProject` made, which now reads every file before making it, so a cancelled load leaves none behind. `SceneSystemSet.interpolate(world, alpha)` lets a host that plays a scene in its own world smooth physics bodies between fixed steps, as `runProject` does.
- **Property schemas now agree with the decoder about nullable and omitted properties.** `propertySchemaOf` reads a nullable property with no default as not required when the `Json` has `explicitNulls = false`, because that decoder reads a missing one as null (`SchemaOptions` gains `nullablesAreOptional`, which `propertySchemaOf` sets from the `Json`). `deriveDefaults` decodes with the `Json` as given and reports a default the encoder never writes (`@EncodeDefault(NEVER)`) as unknown, not as `null` (#465).
- Support finger drags in Compose vertical and horizontal scroll containers; swiping a child button cancels its click and pressed state while small finger movement still permits taps.
- Play spatial audio in the web engine showcase using Web Audio, with user-gesture unlocking, live volume/mute and stereo panning, looping, and source cleanup.

## [0.2.0] - 2026-10-06

### Added

- **Convex hull colliders in scene documents.** Scene documents support a `convex_hull` collision shape on dynamic, kinematic or static `physics_body` components (`SceneConvexHullShape`), shrink-wrapping model vertices loaded through `loadCollisionMeshes` and `MeshColliderSystem`. Round-trip export preserves the model and primitive reference, and sensors are supported. (#428)
- Added `sprites-2d` showcase demonstrating orthographic camera projection, layer depth sorting, and animated sprite quads.
- Added `spatial-audio` showcase demonstrating 3D positional audio emitters with distance attenuation, stereo panning, and volume controls.
- Added interactive prop spawner (boxes, spheres, wedges) and orbit/free-fly camera mode controls to heightfield terrain showcase.
- **The first components describe their limits to editors, and every numeric property needs a decision.** `spin_control`, `camera`, `light` and `tone_mapping` now carry `@PropertyRange` on each limit their `validate()` already enforces (`camera.near` above 0, `camera.fovYDegrees` between 0 and 180, `light.shadowDistance` above 0, `light.ambient` above 0 and at most 1, `tone_mapping.exposure` above 0, and so on), and `spin_control.radians` is hidden from editors. A test now finds every numeric property of every registered component and fails for one with no `@PropertyRange`, no `free` line with a reason, and no `undecided` line; the `undecided` ledger only shrinks as each module is done. A second test loads a value just outside every annotated range and requires `validate()` to report it, so an annotation cannot claim more than the component enforces. No document that loaded before is rejected now (#446).
- **A property schema read from serialization descriptors.** New module `awake:core:schema`: `propertySchemaOf` turns a `@Serializable` type into a `PropertySchema` with each property's kind, nullability, required flag, default, numeric constraint and editor hints, and `deriveDefaults` learns the defaults a descriptor does not carry. Eight `@SerialInfo` annotations (`@PropertyRange`, `@PropertySlider`, `@PropertyStep`, `@PropertyUnit`, `@PropertyHint`, `@PropertyHidden`, `@PropertyReadOnly`, `@AssetReference`) say what an editor shows and what a validator enforces. It depends on no scene module, so inspectors, reference docs and a JSON Schema exporter can read any component the same way. No component is annotated yet (#443).
- **Day and night from scene data.** `day_cycle` (`SceneDayCycle`, `DayCycleSystem`) on the directional light's node moves the sun along a tilted path over `dayLengthSeconds`, rising at `sunriseAzimuthDegrees` and peaking at `noonElevationDegrees`, and blends the sky's horizon and zenith colours, the light's colour, intensity and ambient share, and the fog colour between authored stops, wrapping across midnight. Below the horizon the light keeps pointing at the sun, so the sky's moon stays opposite it and night comes from the stops. The shared play systems run it, saving writes the authored start time back, and `Light.intensity` and `Light.ambient` are now mutable. (#410)
- **A catalog of the scene components the engine can load.** `SceneComponentCatalog` lists every registered component id with its descriptor and property schema (defaults learned, required properties flagged, vectors and colours recognised), and describes a `SceneNode`, including its transform, which no component owns. An editor, a reference page or a schema exporter reads it instead of hard-coding components. `SceneSerializers.registeredSerializers()` exposes the registry as a snapshot (#444).
- **Static mesh colliders in scene documents.** A static `physics_body` can take a `mesh` shape (`SceneMeshShape`) naming a `.glb` or `.gltf` model, so props collide with their real triangles. `MeshColliderSystem` builds the body with the node's scale baked in, `loadCollisionMeshes` reads each model once and names the model and node when one is missing, `loadPlayableProject` and `playSystemsFor` wire both, and saving writes the model path back. (#422)
- Add falling wedge convex hull prop (`falling-wedge`) to heightfield terrain showcase with dynamic convex hull physics body.
- Document all public declarations and enforce strict Detekt KDoc rules for `:awake:backend:jolt`.
- Document all public declarations and enforce strict Detekt KDoc rules for `:awake:engine:window`.
- Document all public declarations and enforce strict Detekt KDoc rules for `:awake:kit:terrain-layers`.
- Document all public declarations and enforce strict Detekt KDoc rules for `:awake:ui:node-graph-canvas`.
- Document all public declarations and enforce strict Detekt KDoc rules for `:awake:engine:render:parity` and `:awake:engine:render:testing`.
- Document all public declarations and enforce strict Detekt KDoc rules for `:awake:engine:render:passes`.

### Deprecated

- **Deprecated no-argument `ParticleSystem()`.** `ParticleSystem()` silently disabled entity following and rotation orientation by defaulting to an unplaced configuration. Pass a concrete placement (such as `TransformPlacement` in a scene) or explicitly pass `EmitterPlacement.None` when disabling following and rotation on purpose (#423).

### Fixed

- Reuse typed ECS family views within each world generation so warmed `queryEach` and `firstOrNull` calls allocate no family wrappers or lookup keys.
- **Scene validation rejects nodes with both `texture_clips` and `texture_animation`.** Nodes declaring both components are now flagged with an explicit validation error naming the node, preventing silent conflicting animation states.
- **Remediated Kotlin 2.5 copy visibility, compiler warnings, and test deprecations.** Added `@ConsistentCopyVisibility` to `BindingLayout` to prevent KT-11914 error in future Kotlin compilers, removed redundant non-null assertions on `u.cameraPosition` in `AslShadowShaders`, cleaned up channel draining in `TerrainContentSystem`, and migrated test suites away from deprecated authoring DSL methods. (#427)
- Replace deprecated `content { ... }` and `appDefinition` bootstrap DSL calls with `ui { ... }` and `app { ... }` in `samples/engine-showcase`. (#450)
- **Terrain no longer disappears when the camera is off the map.** Clipmap rings centred on the camera with no bound, so zooming far out or moving past the map's edge left the far side undrawn while props stayed in the air. `TerrainClipmapTracker` now takes the heightmap it covers and clamps its centre into the map's rectangle; `terrainContentFeature` and `TerrainClipmapSystem` pass theirs. (#404)
- **The bounds debug overlay no longer crashes a big scene.** It outlined every mesh, instance and occluder box, so about 5,500 boxes or more passed the renderer's 65,536-line ceiling and threw. `debugVisualizationLines` now stays under `DEBUG_VISUALIZATION_MAX_LINES`, leaving room for an editor's own lines, and fills the budget with the boxes nearest the camera after the frustum, light, grid and axis overlays. (#418)
- **A `ParticleSystem` built with no placement says so.** `ParticleSystem()` places nothing, so an emitter that follows an entity or inherits its orientation does neither, which used to be silent. It now logs one warning per system when such an emitter appears, naming what to pass (`TransformPlacement` in a scene, or `EmitterPlacement.None` to say it is intended, which stays quiet). `awake:particles` takes a small `core:logging` dependency for it. Behaviour is otherwise unchanged; the no-argument form is deprecated in a later minor (#423).
- **Terrain no longer shadows its own cliffs in patches.** Terrain cast its shadows from a stand-in heightmap mesh, which at a sharp height change stood above the clipmap rings actually drawn and shaded the lit rim and face in polygon patches. The rings now cast themselves: a content feature can declare a `depth` pipeline built over its own bind group, and the terrain's depth shader places and discards its rings exactly as the drawn surface does, on Vulkan and WebGPU. (#402)
- Stabilize node-graph allocation checks with a fixed warm-up and multiple measurement windows, and expose the measured values and ceilings in CI logs and test reports.
- Prevent excluded release families from registering empty Maven Central bundles during snapshot publishing, and wait for tagged Vulkan artifacts before building consumers against Central.
- Wait for submitted Vulkan work before destroying mesh buffers, material uniform buffers and descriptor pools, and renderer-owned resources during scene replacement and shutdown.
- Run WebGPU and Vulkan/WebGPU pixel parity suites in CI, retain their diagnostics, bound WebGPU buffer uploads to the source length, release cached neutral textures once to prevent native heap corruption, and support the Vulkan SDK in desktop accessor builds.

## [0.1.0] - 2026-10-05

### Added

- **Every particle option a scene file can write is in `particle_emitter`.** It gains `acceleration`, `inheritOrientation`, `alphaCurve`, `burstCycle`, `turbulence`, `turbulenceFrequency`, `convergeToOrigin`, `stretchWithVelocity`, `stretchFactor`, `burstCount` and `ground` (`groundY`, `restitution`, `friction` and box `colliders`), each with the name and default of the runtime option it sets, so sparks that arc, bounce, streak and pulse no longer need Kotlin. Only what is code stays code: `onParticleDeath`, `groundHeightProvider`, `dynamicSpawnRate` and sub-emitters. A `burstCount` emitter removes its node once every particle has died, so a one-shot emitter belongs on a node of its own. `ParticleExposureTest` fails when a runtime particle option is neither mapped from a scene field nor listed as code only, so the two cannot drift apart unnoticed again.
- **Particles can spin.** `ParticleVisual.spin` takes a `ParticleSpin(minDegreesPerSecond, maxDegreesPerSecond, randomStartAngle)`: each particle draws its own turn rate between the two when it spawns and turns its quad in its own plane at it, for camera-facing and flat emitters alike, and a particle that has landed stops turning. `particle_emitter` gains the matching `spin` object. A stretched particle points along its motion, so spin does not apply to it. `setParticleInstance` takes a `rotation`, carried in column 2 of the instance matrix, which the particle shader and the particle shadow caster read: no new vertex attribute, so no backend code changed. Seen on WebGPU in `WebGpuParticleSpinTest`; the same scene is a render parity test and a render-evidence picture for Vulkan.
- **A frame sheet can start at any cell.** `TextureAnimation` and `texture_animation` gain `firstFrame`, so one sheet can hold several runs, an idle and a walk, and each entity plays its own; `frameCount` counts from it, and `0` plays to the sheet's last cell. With `framesPerSecond` 0 an entity shows that one cell. The cell travels in `textureScroll.w`, which nothing used, so the uniform block keeps its size, and a sheet that does not set it plays exactly as before.
- **Sprite sheets with named clips.** A new `texture_clips` component cuts a frame sheet into named clips (`firstFrame`, `frameCount`, `framesPerSecond`, `loop`) and plays one on the entity. `TextureClipSystem` steps it on the scene's clock and shows the cell through the entity's `TextureAnimation`, so a game switches clip with `TextureClips.play("walk")`, reads `isFinished` for a one-shot clip, and a paused game holds still. Asking for the clip that is already playing does nothing, so it can run every frame. `playProject` and `playSystemsFor` add the system for scenes that have the component. It builds on the new `firstFrame` of `texture_animation`; sprites, tilemaps and a 2D scene module are still to come under #158.
- 100% KDoc coverage and Detekt enforcement for `:awake:asset:gltf`.
- Document all public declarations and enforce strict Detekt KDoc rules for `:awake:asset:shader-dsl`.
- Document all public declarations and enforce strict Detekt KDoc rules for `:awake:asset:shader-pack`.
- Document all public declarations and enforce strict Detekt KDoc rules for `:awake:asset:shaders`.
- Document all public declarations and enforce strict Detekt KDoc rules for `:awake:asset:terrain`.
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for core foundations modules (`:awake:core:geometry`, `:awake:core:io`, `:awake:core:text`).
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for 2D graphics primitive and vector tessellation engine (`:awake:core:graphics2d`).
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for core memory pooling and mathematics modules (`:awake:core:pool`, `:awake:core:math`).
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for core ECS architecture library (`:awake:ecs`).
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for editor and tooling contracts (`:awake:editor:contract`, `:awake:node-graph`, `:awake:blueprint`).
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for the navigation subsystem (`:awake:navigation`).
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for network and platform cluster (`:awake:net:api`, `:awake:engine:platform`, `:awake:project:runtime`).
- Document all public declarations and enforce strict Detekt KDoc rules for `:awake:engine:render:contract`.
- Document all public declarations and enforce strict Detekt KDoc rules for `:awake:engine:render:passes2d`.
- 100% KDoc coverage and Detekt enforcement for `:awake:scene:scene3d`.
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for scene authoring DSL (`:awake:scene:authoring`).
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for scene document library (`:awake:scene:document`).
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for glTF scene bridge library (`:awake:scene:gltf`).
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for the scene management cluster (`:awake:scene:controls`, `:awake:scene:world`, `:awake:scene:worldstream`).
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for scene runtime (`:awake:scene:runtime`).

### Changed

- **`ParticleEmitterSource.authored` is now `settings`.** It names what the property holds, as `KeyframeAnimation.tracks` and `LocomotionAnimation.clips` do, not where it came from. Source-breaking for code that read it. `loadParticleSprites` and `ParticleContentSystem` moved to their own files, so a Java caller sees `loadParticleSprites` on `ParticleSpritesKt` rather than `SceneParticleEmitterKt`; Kotlin callers are unaffected.
- **Particles are their own module, `awake:particles`, with no scene dependency.** The emitters, the simulation (`ParticleSystem`), the burst pool and the draw builder (`ParticleDrawBuilder`) moved out of `awake:scene:scene3d`, so an app with its own world and camera can use them. `awake:scene:particles` is the scene wrapper: the `particle_emitter` component, its binding, `loadParticleSprites`, `ParticleContentSystem` and the new `TransformPlacement`. `ParticleSystem` no longer reads `Transform`; it asks an `EmitterPlacement` where an entity is, so a scene passes `ParticleSystem(TransformPlacement)` and an app with no scene passes its own or nothing. `ParticleEmitter` gains `spawn`, `liveParticleCount` and `forEachLiveParticle`. Source-breaking: the packages are now `com.awakekt.awake.particles` (library) and `com.awakekt.awake.scene.particles` (scene wrapper), where they were `com.awakekt.awake.scene.rendering.particles`, and a project that used particles through `scene:scene3d` alone must now add `awake:scene:particles` (`scene:runtime` already includes it). Scene files are unchanged.

## [0.1.0-rc.14] - 2026-10-05

### Added

- **A frame-scoped `ScratchPool`, and the ECS and bounds APIs that let a hot loop avoid allocating.** `ScratchPool<T>` in the new `awake:core:pool` module hands out reusable instances in order and rewinds them in one `reset()`. `World.componentStore(typeId)` hoists a store lookup out of a per-entity loop, and `World.generation` changes on every `clear()` so anything that caches type ids, families or stores can tell they are stale. `MeshBounds.writeWorldBounds` writes world-space bounds into a caller-provided `Aabb`. (#318)
- **Layered terrain blends up to eight layers where more than four meet.** `TerrainControlMap.reduce` keeps eight layers per texel when a texel, or the 2 x 2 texels one pixel blends, holds more than four, and the surface then uses an eight-slot shader. Where five or more ground textures met, the weakest used to vanish at a pixel boundary and leave a hard seam. Terrains with four or fewer keep the four-slot shader and its cost. `.terrainctl` files are now version 2 with a slots byte; version 1 files still load. (#273)

### Changed

- **Scene extraction stops allocating per visible mesh.** For entities with a `MeshRenderer` (with or without `MeshBounds`, billboarded, with a `PbrMaterial` and a `TextureAnimation`), `LodGroup` entities, modular characters and skinned entities (with or without a material), `SceneDrawCollector` allocates no draw command, bounding box, matrix or vector in steady state; a probe over 1,000 entities of each kind measures zero bytes per frame. Draw requests are now pooled and rewritten by the next collection, so a `GpuDrawRequest` (and its `model` and `worldBounds`) is valid only until then. `GpuDrawRequest`'s properties become mutable. Modular characters walk their slots by index, and `UniformLayout.offsetOf` no longer builds a list per call, which a tinted skinned draw paid for every frame. An `InstancedSkinnedMeshRenderer` splits its transforms and joint palettes out once at construction, so mutating its `instances` list in place is no longer picked up. (#318)

## [0.1.0-rc.13] - 2026-10-04

### Added

- **A pass can render its own draws alone, on a backdrop of its choosing.** `EnvironmentUniforms` (and `GpuEnvironmentState`) gain `contentFeatures`, which, when false, keeps the plan's content features (sky, terrain, fog and the like) out of the pass, and `clearColor`, the colour it clears to instead of the renderer's. An asset preview rendered with the running scene's renderer no longer shows that scene's terrain behind the asset.
- **Particle emitters take acceleration, an alpha curve, burst cycles and the node's orientation.** `ParticleMotion.acceleration` adds a constant world-space acceleration (gravity) to every live particle, `ParticleMotion.inheritOrientation` turns the spawn ring and launch velocity by the emitter entity's rotation, `ParticleVisual.alphaCurve` fades a particle in, holds, then fades it out instead of the plain linear fade, and `ParticleLifecycle.burstCycle` spawns bursts during part of a looping cycle and pauses for the rest. All default to the previous behaviour. Per-particle rotation is not included yet.
- **An editor can play a scene with the same systems as `playProject`.** `playSystemsFor(scene, PlayServices(input, renderer, physics, particleSprites))` returns the systems a `SceneDocument`'s components call for (movement, physics and characters, the camera rig, spin, locomotion, keyframes, particles, canvas actions and skinned animation) as plain `System`s: `fixed` ones for each fixed step, then `frame` ones for each rendered frame, in the order `playProject` runs them, with `close()` to release what they created. `playProject` is built on the same decision, so a host that plays a scene in a world of its own, with no app builder, no longer keeps a list that drifts when Core adds a component that needs a system.
- **Patrol, chase and flee run in a played project.** A scene with one of those behaviours and a new `navigation` component (`SceneNavigation`: `rows` of `.` walkable and `#` blocked cells, plus `cellSize`, `originX` and `originZ`) plays with the behaviours and the system that answers their routes already running, so `playProject` and `playSystemsFor` need no AI code in the host. The behaviours arrive with the `PathRequest` they ask through, which a host used to add to every agent by hand, and `loadPlayableProject` refuses a scene with a behaviour and no `navigation`. The grid is authored data, so a baker in Studio or a Core tool can write the same component later; `awake:project:runtime` now depends on `awake:ai:behavior`.
- **A scene camera can be orthographic, and 2D shapes can be tested for overlap.** `camera` gains `projection` (`perspective`, the default, or `orthographic`) and `orthoHalfHeight`, the half of the vertical world extent an orthographic view covers; an orthographic camera ignores `fovYDegrees` and keeps things the same size at any distance, which a 2D game draws through. `Box2`, `Circle2` and `Overlap2` in `awake:core:math` answer `overlaps` for any pair and `penetration`, the smallest move that separates two overlapping shapes, as a unit normal and a depth. The shapes are mutable and the result is written into a reusable `Overlap2`, so a frame of checks allocates nothing. Gravity and ground-snapping stay with the game.
- **One helper for the input gameplay may act on.** `SceneAppLifecycleRuntime.gameplayInput()` (in `awake:scene:authoring`) returns the running input minus whatever the UI has claimed. The camera, camera-input and player-input systems, `playProject` and the showcase now ask for it instead of each spelling out the same expression.

### Changed

- **The loading screen and site headers show the AwakeKt glyph, light or dark.** `awake-loader.js` drops the app-icon tile for the field-free glyph and follows the system light/dark setting, background and text included. The docs, awakekt.com, the samples page and the brand page inline the glyph so its gold follows their own theme toggle. Favicons, launchers and name lockups keep the icon on its dark field.
- **A WGSL shader text compiles once.** `CachingShaderCompiler` (in `awake:asset:shader-compiler`) hands back the SPIR-V of a text it has already compiled, keyed by the text itself and bounded to the 128 most recently used, so the vertex and fragment stages of one inline program, and a hot-reload preview of an unchanged file, skip naga after the first compile. `VulkanShaderResolver` uses it for `InlineText` sources and now takes the compiler as an optional constructor argument. A text naga rejects is never cached.
- **A replacement shader compiles off the render thread.** `ShaderReplacement` splits `replace` in two: `prepare(new)` compiles on a background dispatcher, one program at a time, and suspends the caller until it is done, touching no pipeline; `swapIn(old, prepared)` is the only step that must run on the render thread, between frames, and it does not compile. A live preview prepares in the background while frames keep drawing and swaps in at the start of the next one, so a large shader no longer drops a frame. `replace` keeps working and still compiles on the caller's thread. The Vulkan backend compiles replacements through a resolver of its own, so the compiled-shader cache of #216 is never shared between threads, and the showcase's shader swap now prepares in the background. New `BackgroundShaderCompile` in `awake:asset:shaders`.

### Fixed

- **The font atlas generator gives the same metrics on every platform.** `generateFontAtlas` took its ascent, descent and cell height from `java.awt.Font.getLineMetrics`, which reads `hhea` on Linux but the `OS/2` win metrics on Windows, so the same font file gave a different line height (0.950 em against 0.928 em for Roboto), cell size and glyph offsets on each. It now reads them from the font's own `hhea` table, so Windows now produces the committed metrics, and on Linux its output is byte-identical to before. Atlas pixels still depend on the `msdfgen` build; the generator's new README says which one reproduces the committed atlas.
- **One prefab can be placed more than once.** Node names had to be unique across the whole expanded document, so a second `prefab_link` to the same prefab failed to load with `duplicate node name`. Each prefab instance is now its own name scope: its nodes need unique names only within it, and a component linking a node by name, such as `camera_rig`'s target, resolves to its own instance's node first, then to the scopes around it.
- **A glTF skinned part keeps the factors its material was authored with.** A part of a skinned model drew with default factors, so its base colour, emissive and alpha mode were dropped, textured or not, while static models already kept theirs. `GltfMaterialSlot.parameters` now carries each part's factors, and `SceneAssetResolver.materialDefaults(mesh, material)` (new, defaulting to the material-only form) lets a resolver answer by mesh, so the untextured parts that all draw with `skinned-material` each get their own. Names in saved scene documents do not change. A skinned draw uses base colour and emissive; its shader does not read metallic or roughness yet, so those are kept on the part's default material for when it does. Tinting a skinned draw per instance is still open in #314.
- **The bundled UI font draws the middle dot, ellipsis, en and em dashes, multiplication sign and minus sign.** They had no glyph and drew `?`; they are now packed after the bullet in every weight, so ` · `, `…`, `–`, `—`, `×` and `−` render as written.

## [0.1.0-rc.12] - 2026-10-04

### Added

- **Multi-touch on the web and iOS, and tooltips a finger can open.** The web canvas and the iOS view report every finger, as Android already did, and the browser no longer turns a tap into a second, emulated mouse click or a pinch into page zoom. A finger no longer hovers, so a tooltip doesn't stick after a tap; holding a finger on a trigger shows its tooltip until it lifts, and that lift is not a click.
- **Editor plugins can add viewport tools, edit-time scene systems and component inspectors.** `:awake:editor:contract` adds `ViewportToolProvider`, `SceneSystemsProvider` and `ComponentInspectorProvider`, plus the host-implemented `EditHistory`, `EditCommand`, `SceneSelection` and `InspectorFieldScope`, so these hooks no longer need a host's own editor library. Decision D36.

### Changed

- **Skinned meshes, instanced meshes without shadows, and terrain now go through the same exposure and tone curve as lit meshes.** The `skinned`, `skinned_textured`, `instanced`, `terrain` and `terrain_layers` shaders used to write their colour straight out, so a `tone_mapping` exposure left them untouched and their highlights and darks didn't match the lit meshes around them. Their colour is display-referred, so it is decoded first: at the default exposure, colours below the curve's shoulder come back nearly as authored, highlights roll off the same way, and the darkest tones deepen as they do on lit meshes. The skinned, instanced and terrain uniform blocks gain an `exposure` field. `SceneDisplayTransform.displayReferred` is the helper a custom surface uses.

### Removed

- **`packedImageVector` is gone.** Icon codegen emits builder calls, so nothing produced its packed-string input, and only its own parity test called it. The unused LWJGL entries in the version catalog are gone too.

### Fixed

- **Metallic and roughness factors apply without a metallic-roughness map, and imported models draw with their own factors.** The 1x1 stand-in map a material binds when it has none held metallic at 0 and roughness at a half, so a `PbrMaterial`'s metallic did nothing and its roughness was halved. It is now neutral (one shared set in the render contract, used by both backends). Meanwhile imported glTF materials' own metallic, roughness, colours and alpha mode were never applied: `SceneAssetResolver.materialDefaults` now reports them and an entity without a `PbrMaterial` draws them (`MeshRenderer.defaultMaterial`, not saved). A textured draw with no factors at all keeps its old look (metallic 0, roughness 0.5). Models and materials that set roughness now look as rough as they say.
- **Camera-facing particles keep their shape from every angle.** Each particle's size sat where the particle shader reads its velocity stretch, so whenever world up was on screen a plain particle drew twice as tall as wide and mirrored left to right. Instance matrices are now written by one helper, `setParticleInstance`, which leaves the stretch zero unless the emitter stretches with velocity.
- **A newer push to `main` cancels the snapshot publish it supersedes**, so release tags no longer queue for hours behind snapshot runs.
- **Android no longer raises the soft keyboard with nothing to type into.** `AwakeSurfaceView` told Android it was always a text editor, so the system could open the keyboard whenever the window gained focus, such as at launch, on resume or after rotation. It now says so only while a text field holds focus.
- **Particles cast shadows on WebGPU where a render plan opts them in.** A particle draw reported no uniform buffer, so the WebGPU shadow pass skipped it; it now reports its per-draw slot, as plain instanced draws do. The headless scene renderers on both backends now build the particle shadow-depth pipeline, so the parity suite covers it.

## [0.1.0-rc.11] - 2026-10-04

### Fixed

- **A Core release no longer fails its consumer check when Vulkan has unreleased changes.** The template now builds against the last Vulkan release, which is what a consumer gets, instead of a Vulkan snapshot the Core-only publish never built.
- **An unfocused single-line text field shows the start of its value.** It kept scrolling to its caret, which sits at the end, so a field narrower than its value cut the first characters off (an inspector showed `12.75` as `2.75`). It follows the caret again once focused.

## [0.1.0-rc.10] - 2026-10-03

### Added

- **Multi-touch on Android.** Every finger reaches `Input.touches` and the UI as its own pointer, so two-finger gestures such as `Modifier.transformable`'s pinch and pan work on a phone. The first finger still drives the primary pointer for code that reads only that. Holding a finger opens a context menu, the way right-click does with a mouse, and a press that moved past touch slop is a drag, not a long press.

### Changed

- **`awake:engine:window` hosts the Android view.** The `SurfaceView`, its render thread, and its touch, key and IME input moved out of `awake:engine:platform` into the window module. Breaking: `com.awakekt.awake.engine.platform.VulkanView` is now `com.awakekt.awake.engine.window.AwakeSurfaceView`, with the same constructor; it never used Vulkan, so the name now says what it is.

### Fixed

- **Additive textured quads add nothing where their texture is black.** A transparent, additive textured mesh was lit like a surface, so a glow sprite with a black base colour still added the sun's specular reflection, and in fog the fog colour, over its whole square. An additive textured draw now shades unlit: it adds its base and emissive colour only, and fades out in fog instead of turning toward the fog colour.
- **Desktop `FileSystem.watch` honours `recursive` and reports the right kind of change.** It watched only the top directory and reported every event as a modified file. A recursive watch now covers every subdirectory, including ones created later, and creates, edits and deletes arrive as `Created`, `Modified` and `Deleted`, with directories marked as directories.
- **Alpha-masked skinned meshes cast their cut-out shadow and draw cut out.** A skinned mesh with a `Masked` material, such as hair cards, cast no shadow at all and drew its whole card, because the skinned material block never carried the alpha cutoff and no skinned depth shader could discard. The block now carries the draw's cutoff, the textured skinned shader discards below it, and `PackShaderSets.SkinnedMaskedTexturedShadowDepth` casts the cut-out shape; map `DepthRenderKey(DepthCasterKind.Skinned, AlphaMode.Masked)` to it in a `RenderPlan`.
- **Particles near the side edges of a wide view stay on screen.** Particle culling used a fixed 16:9 frustum, so in a wider viewport particles near the left and right edges vanished while still visible, and a narrow or portrait view drew particles it could not show. Particles are now culled with the aspect of the viewport or render target they are drawn into, the one the camera projection uses.
- **A scene readback shows what the window shows.** `SceneAppLifecycleRuntime.readback` and `readbackAttachment` drew a simplified copy of the scene. It had no particles, no `PbrMaterial` colours, alpha mode or texture animation, and no poses for skinned meshes. Transparent, additive and camera-facing meshes drew opaque and unturned, LOD groups and modular characters were missing, hidden meshes were drawn, and the scene's light, shadows and environment were replaced by the defaults. Captures are now planned by the scene's own `RenderSystem3D`, the same extraction the frame uses, through the new `RenderSystem3D.planCapture`. `SceneAppLifecycleRuntime.collectDrawCalls()`, which built the simplified list, is removed.
- **Curved strokes, icons and holes are drawn at their true weight and shape.** Four defects in the anti-aliased outline compounded. Shrinking a corner was capped at half its adjacent edge, which on a curve's sub-pixel segments put the fringe almost entirely outside the shape. A stroke outline closes on a point a float epsilon from its first, and that sliver edge skewed the fringe along the first edge it touched. A hole's fringe was built facing the wrong way, so every hole drew hard and too small. And the inside of every stroke turn folded back into a small loop, which hid the inner edge's fringe. Strokes from `tessellateStrokeAa`, which includes `Modifier.border`, now centre their fringe on the outline as icons already did: identical pixels on a pixel-aligned edge, but a 1 px rounded border no longer draws 35% heavier at its corners, and the anti-aliased rim reaches half the fringe past the node rather than all of it. Against Chromium rendering the same SVGs, Lucide icons went from 7-24% too much ink at 16 px and overlap (IoU) as low as 0.35 to 96-101% ink and an overlap of at least 0.97. The spinner's arc now carries exactly its geometric ink, where it drew 31% heavy. `tools/icons/compare_icon_sheets.py` measures an icon sheet against the Chromium capture.

## [0.1.0-rc.9] - 2026-10-03

### Added

- **Editor plugins can add toolbar controls, workspaces, floating cards, keybindings and entity templates through the Apache contract.** `:awake:editor:contract` gains `ToolbarProvider`, `WorkspaceProvider`, `FloatingCardProvider` (with the host's `FloatingCardDeck`), `KeybindingProvider` (`Keybinding`, `KeyChord`, `ActionId`) and `EntityTemplateProvider` (`EntityTemplate`, which configures a new entity's scene components). Each fixes its own kind, and simple providers need no codec: `NoProviderConfiguration` is the default, `PanelProvider` included. The contract now also depends on `:awake:compose:ui` and `:awake:ecs`.

## [0.1.0-rc.8] - 2026-10-03

### Added

- **Editor plugins can draw their own panels.** `PanelProvider` in `:awake:editor:contract` adds one `context(_: Composer) fun content()` to a provider whose kind is `BottomPanel`, `Sidebar` or `InspectorPanel`, so a plugin ships UI against the Apache contract alone instead of linking a particular editor's UI library. The host labels the tab with the provider's display name; `ProviderRegistry` rejects a panel provider in any other slot.
- **Particles can lie flat.** `particle_emitter` takes `facing: "Flat"` (and `ParticleVisual` takes `facing = ParticleFacing.Flat`) to lay each particle in the plane perpendicular to the emitter node's up axis instead of turning it to the camera, for ground glows, ripples and magic circles that spread on the floor. Particles keep their position, size, colour and fade, the node's rotation tilts the plane, and `Camera`, the default, leaves existing scenes unchanged. On WebGPU, particle draws that share a sprite no longer share one uniform block, so each keeps its own frame count and facing.
- **Publish a checkout to the local Maven repository under a version no release uses.** `./gradlew publishToMavenLocal -Pawake.version=0.1.0-local` (and `-p build-logic` for the Gradle plugins) gives every module and the Vulkan family that one version, so a consumer such as Awake Studio can build against unreleased Core from `mavenLocal()` without including Core's source build. `awake.version` cannot be combined with `awake.publishFamily`.
- **Prefab links load.** A node with `prefab_link { path }` places a prefab file there: `SceneDocument.withPrefabs` puts the prefab's root under the node, reading each file once however many nodes link it, and prefabs may link others. `loadPlayableProject` runs it. The live `PrefabLink` component exports back as the link, so a saved world does not copy the prefab in. `ScenePrefab` files now decode their components. The unused `prefabGuid`, `isRoot`, `SceneNode.prefabGuid` and `SceneNode.overrides` are removed.
- **A material tints skinned meshes.** A skinned entity's `PbrMaterial` base colour and emissive factors now reach its draw, so a greyscale part such as hair or dyed armour takes a per-character colour instead of drawing its raw texture. The skinned shaders multiply the texture and vertex colour by the base colour (its alpha included) and add the emissive, as the static textured shader does; a skinned draw with no material stays untinted. `skinnedMaterialFloats` packs a palette with factors for callers that build draws themselves. Instanced skinned draws are not tinted yet.

### Changed

- **`awake:engine:window` hosts the iOS view.** The UIKit view, its display link, and its touch and text input moved out of the Vulkan family into Core, so an iOS input change releases with Core. `makeVulkanGameViewController` keeps its signature. Breaking: `VulkanMetalView` is now `com.awakekt.awake.engine.window.AwakeMetalView`, and the `syncAwake*` UIKit bridges moved to the same package.

### Fixed

- **`awake:engine:window` publishes for every target.** It had desktop sources only, so its iOS targets compiled no library and publishing the release failed. The module now has common code as well.
- **`publishToMavenLocal -Pawake.version=<v>` publishes every target.** The Android, desktop and iOS publications ran only with `-PisMainHost=true`, so a local publish carried wasm alone and a desktop consumer could not resolve it. A local version now implies it.

## [0.1.0-rc.7] - 2026-10-03

### Added

- The engine showcase has an `ecs-stress` demonstration: up to 100,000 moving entities, each an ordinary ECS entity with Transform and MeshRenderer components, drawn in a few instanced calls. Its stats card shows p99 and worst frame time, game/render/UI split, recorded draws and triangles, and `-Pawake.showcase.perfLog=true` prints a `PERF` summary line, so a frame-rate drop can be reproduced without Studio.
- **`awake:engine:window` opens the desktop window.** The GLFW window, its keyboard, pointer, scroll, text input, clipboard and cursor moved out of the Vulkan family into this Core module, with its own native library (`libawake-window`) and a backend-neutral loop, `runDesktopWindow`. An input or text-field change now releases with Core instead of forcing a Vulkan release. `runVulkanDesktopGame` keeps its signatures. Breaking: `VulkanWindow` keeps only surface creation, the instance-extension list and the size queries, and `destroySurfaceWindow` is gone (the window host destroys its window); the `Glfw*` input bridges now live in `com.awakekt.awake.engine.window`.
- Renderers report what each frame recorded through `Renderer.frameStats` (draw calls, instances, triangles, and a slot for GPU time), and scene frame stats add the p99 and worst frame time plus a game/render split of the frame.
- Vulkan renderers report GPU frame time in `Renderer.frameStats.gpuTimeMs`, measured with timestamp queries around each frame's command buffer. The engine showcase stats card and `PERF` log show it. Devices whose graphics queue writes no timestamps, and WebGPU, keep reporting none.
- **Any module can generate its own icons from SVG.** The `com.awakekt.awake.plugin.icon-codegen` Gradle plugin is now published. Put a `manifest.json` and the SVGs it names under `src/<sourceSet>/svg/<pack>/` and the build generates one `ImageVector` object for that source set, with each icon a lazy `val` built on first use. The generator is Kotlin in build-logic, so Python is no longer a build requirement. Its output is byte-identical to the old script's.

### Changed

- **Lit surfaces keep their colour instead of washing out to grey.** Every lit shader (`lit_shadow`, `textured` and their instanced and skinned variants, on Vulkan and WebGPU) shows its colour through one shared transform: an exposure, Khronos PBR Neutral, then the gamma encode. This replaces per-channel Reinhard, which compressed bright channels more than dim ones and turned an amber cube khaki. `lit_shadow` now treats light colour as reflectance, as `textured` already did, so a light of intensity 1 lights a white face to near white instead of mid-grey. Scenes that raised intensities to make up for this need about a third of the old value. The engine showcase's point lights go from 6 to 2 and its ECS stress sun from 3 to 1. A new `tone_mapping` scene component sets `exposure` (default 1), and the curve deepens surfaces only the ambient reaches.
- Draws on Vulkan cost less CPU and fewer driver objects: the lit-shadow uniform block packs the frame's lights, cascades, camera and fog once per frame and copies them into each draw instead of re-packing them per draw, and a material's per-draw uniform buffers come out of 32-slot memory and descriptor-pool blocks instead of one allocation each, which kept scenes of a few thousand distinct draws under the device allocation limit.
- Copies of a back-face-culled mesh (`MeshRenderer.cullMode = Back`) are auto-instanced like unculled ones: every plain instanced scene pipeline now builds its back-culled twin, and batching folds back-culled copies wherever the backend has one. Before, each back-culled prop was its own draw.
- Scenes with many moving entities cost about 40% less CPU per frame and collect garbage about 94% less often (50,000 moving entities, measured with `ecs-stress`): world bounds are computed without allocating a corner list, culling a moving entity builds no box, `World.queryEach` no longer boxes each `Entity`, extraction reuses its lists, `TransformSystem` skips reference stores that change nothing, and instance batching groups consecutive copies without a key per draw.
- **Texture animation is its own scene component, `texture_animation`, instead of a field of `pbr_material`.** A PBR material now holds only glTF's metallic-roughness values; the frame sheet and UV scroll sit beside it as `SceneTextureAnimation`, live as the entity's `TextureAnimation`, and play with glTF's default factors on an entity that has no material. A scene that set `pbr_material.textureAnimation` loads with a still texture: move the object to a `texture_animation` component on the same node. `PbrMaterial.textureAnimation` is gone; `PbrMaterial.packedFloats` takes the animation.

### Removed

- **Core names no product and ships no biome presets.** `PluginManifest.isPro` is gone: a plugin's entitlement is `requiredLicense`, which each editor host maps to its own tiers, and manifests that still carry `"isPro"` parse unchanged. `ProceduralTerrainMaterialConfig.MountainAlpine`, `RollingHills` and `DesertCanyon` are removed; a project authors its own `ProceduralTerrainRule` set as data. `ChaseBehavior`, `FleeBehavior` and `PatrolBehavior` are now supported API rather than copy-and-adapt starters.
- **The `heroicons` artifact is gone.** Copy the SVGs you draw from the Heroicons `v2.2.0` release into your own module and apply `com.awakekt.awake.plugin.icon-codegen`; `HeroIcons.Solid20Mini.x` and the other tiers keep their names if your manifest declares the same tier objects. `com.awakekt.awake.ui:shadcn` now carries its eight Lucide glyphs internally, so read them through `ShadcnIcons`. `tools/icons/svg_to_ui_image_vector.py` is removed along with its `--packed`, `--batch`, `--svgo` and `--expand-strokes` modes.

### Fixed

- `./gradlew :samples:engine-showcase:run -Pawake.showcase=<id>` opens the requested demonstration again; the run task had stopped forwarding the property. The engine showcase web dev server no longer shares port 8088 with the net demo.
- Game and render phase times read during a frame, by a frame-time logger or any system, report the last completed frame instead of the current one half-counted; the engine showcase `PERF` line printed `game=0.0 render=0.0` because of it.
- An `InstancedMeshRenderer` (or any authored instance list) with more copies than one draw holds is split into several draws instead of throwing; skinned instance lists split at the palette buffer size. The frame stats no longer report every auto-instanced entity as an unresolved draw. Vulkan draw preparation waits for the frame slot before rewriting its uniforms, which an app without UI never did.

## [0.1.0-rc.6] - 2026-10-03

### Added

- Renderers report what each frame recorded through `Renderer.frameStats` (draw calls, instances, triangles, and a slot for GPU time), and scene frame stats add the p99 and worst frame time plus a game/render split of the frame.

### Fixed

- **A Core release no longer re-uploads the Vulkan family.** `-Pawake.publishFamily=core` was registered on the root project's publish tasks only, so it filtered nothing, and a Core release uploaded the Vulkan modules too. That went unnoticed while the Vulkan version was a snapshot. `v0.1.0-rc.4` was the first Core release after a Vulkan tag with no Vulkan changes since, so it re-uploaded `vulkan` 0.1.11, which Central already had, and Central rejected the whole release. The filter now applies to every project's publish tasks.

## [0.1.0-rc.5] - 2026-10-02

### Added

- `assertMatchesBaseline` also takes a list of draw primitives, so a screen captured by driving a whole app through a capturing renderer can be compared against a committed baseline.

## [0.1.0-rc.4] - 2026-10-02

### Added

- **Re-read a changed glTF model.** `GltfAssetResolver.forget(path)` drops the geometry, skinned scene, materials and part textures parsed from one model file, so the next `preload` reads it again. An editor reloading a scene from disk calls it for each model that changed; meshes and materials already created stay until released.

## [0.1.0-rc.3] - 2026-10-02

### Added

- **Keyframe animation from scene documents.** `keyframe_animation` (`SceneKeyframeAnimation`, `KeyframeAnimationSystem`) loops a node's local position, rotation and scale and its material's base colour alpha through linearly interpolated keys, with no skeleton. Pulsing glows, rising sparks and fading effect parts can be authored as data. `playProject` runs it when a scene has one.
- **Password fields.** `BasicTextField` and `ShadcnInput` take `mask: Char?`. A masked field draws one mask per character of its text, IME pre-edit included, and the caret, selection and click positions line up with the masked glyphs. `TextFieldState` keeps the real text. `revealLastTyped = true` shows each typed character in clear for 1.5 seconds, as Android and iOS do on a touch keyboard; a paste or any later edit hides it at once. A masked field carries the new `SemanticsProperties.Password`. While it has focus the frame reports `PlatformEffects.passwordKeyboard`, which reaches `Input.textInputPassword`: Android then declares the editor `TYPE_TEXT_VARIATION_PASSWORD` with no suggestions and iOS answers `isSecureTextEntry`, so the keyboard neither learns nor suggests the password. New `ComposeHost.copyFocusedSelection()`/`cutFocusedSelection()`, the path any clipboard adapter must take, return nothing from a masked field. Pass `PasswordMask` (`'•'`, U+2022) so every field masks alike; the bundled Roboto atlas now packs the bullet beside printable ASCII, in every weight.
- **Bullet glyph in the bundled UI font.** All seven bundled Roboto faces now pack U+2022 `•` beside printable ASCII, in what was the atlas's one free cell, so the atlas size and every existing glyph are unchanged. `font-atlas-generator` packs it from `EXTRA_GLYPHS`, which appends after ASCII so existing cells never move.
- **Copy, cut, paste and select-all in text fields.** Ctrl+C/X/V/A (Cmd on macOS) work on desktop through GLFW's clipboard, on the web, and on Android from a hardware keyboard and from the keyboard's own Select all/Copy/Cut/Paste buttons. Platforms push `ClipboardCommand`s and `TextEditAction.SelectAll` into `Input`; the focused field answers in `PlatformEffects.clipboardText`, which the host writes to the system clipboard, and paste arrives as typed text. Password fields still give nothing. Clipboard text keeps characters outside the BMP intact on desktop, where JNI's own string calls would have garbled them. iOS has no clipboard path yet.
- **A hidden input element for web text fields.** While an Awake text field has focus, the WebGPU host focuses a hidden `<input>` (`DomTextInputBridge`), so mobile browsers raise their keyboard, IME composition arrives as pre-edit and commit, dead keys and autocorrect type what the user meant, and a masked field becomes `type=password`, so keyboards and password managers treat it as one.
- **Particle emitters from scene documents.** `particle_emitter` (`SceneParticleEmitter`) places a `ParticleEmitter` at its node and follows it: a project image as the sprite, rate, lifetime, fade, size over life, velocity, cone, spawn ring, outward speed, tint, sprite strip and additive glow. `loadParticleSprites` reads the sprites and `ParticleContentSystem` creates the emitters, sharing one quad and one material per sprite. `playProject` does both when the scene has an emitter.
- **Additive, growing and outward-blown particles.** `ParticleVisual.additive` draws an emitter's particles added to what is behind them, through the particle pipeline's additive twin (`PipelineVariant.AdditiveBlendedParticle`, built with `buildAdditive = true`); `ParticleVisual.endScale` grows or shrinks each particle linearly over its life; `ParticleMotion.radialSpeed` blows particles horizontally outward from the spawn ring. `ParticleDynamics.followEntity` now follows a child node's world position rather than its local one.
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for AI core and behavior modules (`:awake:ai`, `:awake:ai:behavior`).

### Fixed

- **Ctrl and Cmd shortcuts no longer type their letter on desktop.** The GLFW text bridge ignored modifiers, so Ctrl+S or Ctrl+C in a focused text field also inserted "s" or "c". A letter pressed with Ctrl or Cmd held is now a shortcut only.

## [0.1.0-rc.2] - 2026-10-02

### Added

- **Billboard meshes.** `mesh_renderer` takes `billboard: true` (`MeshRenderer.billboard`): the mesh keeps its entity's position and scale but turns to face the camera every frame, local +Z toward the eye. Glows, flares and other effects authored as flat quads stay facing the viewer. A billboard is not culled, because its bounds turn with the camera.
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for animation and audio core modules (`:awake:core:animation`, `:awake:core:audio`).
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for asset tooling and project modules (`:awake:asset:mesh-optimizer`, `:awake:asset:shader-compiler`, `:awake:project`).
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for physics subsystem modules (`:awake:physics:api`, `:awake:scene:physics`, `:awake:physics:ragdoll`).

### Fixed

- **Skinned meshes cast shadows.** A textured skinned mesh was never classified as skinned, so no shadow pipeline matched it and the shadow pass skipped it. Untextured ones cast only where the plan declared a skinned depth variant, and that shader projected the camera's matrix into the shadow map. A skinned scene pipeline now names its caster with `depthShaders` (`PackShaderSets.SkinnedTexturedShadowDepth` or `SkinnedShadowDepth`). Any format with joints casts as skinned, and the skinned uniform block carries the model matrix the shadow shader places the posed mesh with. `VertexFormat.isSkinned` reports whether a format has joints.

## [0.1.0-rc.1] - 2026-10-01

### Added

- **Asset converters can be unregistered.** `AssetConverterRegistry.unregister(converter)` removes a converter from every extension it handled, and a converter it had replaced converts that extension again, so an editor can unload a plugin's converters without losing the ones it overrode.
- **Run an app without Vulkan validation.** `-Pawake.vulkan.validation=false` keeps the Khronos validation layer off for a Gradle `run` task, which otherwise turns it on. The layer checks every Vulkan call, which costs a large scene about a tenth of its frame, so measure frame time with it off. Tests still validate.
- **Static props cost almost nothing per frame.** A `static_transform` component (`StaticTransform`) marks a node that never moves. `TransformSystem` builds its world matrix once and then skips it without reading its values. On a region of about 8,000 placed props, comparing every prop each frame took about 16% of a Play frame. An editor that moves static nodes builds `TransformSystem(skipsStatic = false)`.
- **KDoc public API completeness audit and Detekt enforcement.** Performed a comprehensive public API KDoc audit across all 77 repository modules, identifying documentation coverage tiers and gaps. Enabled Detekt's public documentation rules (`UndocumentedPublicClass`, `UndocumentedPublicFunction`, `UndocumentedPublicProperty`) scoped to verified modules, and completed 100% public KDocs for `:awake:core:color`, `:awake:core:image`, and `:awake:engine:bootstrap`.
- **Complete KDoc documentation and Detekt enforcement for core foundation and utilities.** Documented 100% of public declarations across `:awake:core:logging`, `:awake:core:host`, `:awake:core:input`, and `:awake:core:math2d`. Expanded Detekt's scoped public KDoc rules (`UndocumentedPublicClass`, `UndocumentedPublicFunction`, `UndocumentedPublicProperty`) to enforce documentation completeness on all four modules.
- **Complete KDoc documentation and Detekt enforcement for core foundation modules.** Documented 100% of public declarations across `:awake:core:state`, `:awake:scene:binding`, `:awake:core:config`, `:awake:core:di`, `:awake:scene:character`, and `:awake:scene:scene-core`. Expanded Detekt's scoped public KDoc rules (`UndocumentedPublicClass`, `UndocumentedPublicFunction`, `UndocumentedPublicProperty`) to strictly enforce completeness on these modules.
- Completed 100% public declaration KDoc coverage and enabled strict Detekt enforcement for scene extensions and Compose integration modules (`:awake:compose:di`, `:awake:compose:state`, `:awake:scene:audio`, `:awake:scene:canvas`, `:awake:scene:blueprint`, `:awake:ui:material3`, `:awake:engine:compose`).

### Changed

- **A material is packed for the GPU once, not every frame.** `PbrMaterial.packedFloats()` keeps the uniform floats until a field changes, and the draw collector uses it. A region of about 8,000 props packed and allocated each masked prop's material every frame, about a tenth of a Play frame.
- **Cheaper UI frames on Vulkan.** An unchanged UI run is not uploaded again: the retained staging cache hands back the same arrays, and Vulkan now skips writing them, as WebGPU already did. The shared 2D loop also stops rebinding a pipeline or setting a scissor rect that the previous run left in place. Binding a UI mesh no longer allocates.

### Fixed

- **A scene that unloads frees the meshes and materials it drew.** `SceneAssetLibrary` cached every asset by name and nothing released it, so after a scene switch the next scene got the previous one's mesh whenever a name repeated, for example two projects shipping different files at the same model path. `SceneManager` now runs an unload hook before destroying a scene's entities, and the session releases each renderer that `resolve` built through the new `SceneAssetLibrary.releaseRenderable`. A mesh or material that fails to build no longer keeps a hold.

## [0.1.0-beta.1] - 2026-10-01

### Changed

- **The 0.1.0 public API is frozen.** From this beta until `0.1.0`, a change to a published API deprecates the old form before removing it. Android multi-touch, display density and audio (#155, #156) and AI in the project player (#213) move to 0.2.0, since each changes a public API. Everything else in this milestone shipped in `0.1.0-alpha.18`.
- **Static scenes cost less per frame.** `TransformSystem` rebuilds a world matrix only when the entity's position, rotation, scale, parent or parent's matrix changed, instead of every entity every frame; a region of thousands of static props now rebuilds none. `Transform.worldVersion` counts the rebuilds, and `MeshBounds.worldBounds(transform)` caches world bounds on it, so culling a prop that has not moved is one integer comparison. The draw collector resolves its component types once per frame.

## [0.1.0-alpha.18] - 2026-09-30

### Added

- **Jumps play in phases.** `locomotion_animation` gains `takeOff`, played once as the character leaves the ground, `fall`, looped while it comes down (`jump` now covers the rise), and `land`, played once as it touches down unless it is already walking away. All three are optional; a scene naming only `jump` plays it for the whole jump as before.

### Fixed

- **Android Vulkan apps follow a rotation.** The swapchain was built once for the starting orientation, so turning the device left the picture turned or stretched. It now asks the surface for an unrotated image (identity pre-transform, extent swapped on a quarter turn) and is rebuilt when the host reports a resize or the surface changes size or orientation. A suboptimal acquire no longer throws, and a suboptimal present rebuilds only when the surface actually changed. `GraphicsEngine.resizeBackend()` lets a backend react to a resize.
- Generate shadcn Lucide icons from pinned SVGs, correct round stroke inner joins, and center vector stroke antialiasing to keep icon edges close to the source at small and large sizes.
- **Textured skinned parts sample their texture the right way up.** `PackShaderSets.SkinnedTextured` passed UVs straight through, while every other textured shader undoes `createBitmap`'s bottom-up decode by flipping V, so a character's textures landed upside down on its parts.

## [0.1.0-alpha.17] - 2026-09-30

### Added

- **The scene DSL sets a sun's shadows.** `directionalLight(...)` and both `sun(...)` helpers take `shadowsEnabled` and `shadowDistance`, with the `Light` component's defaults, so a Kotlin scene can say everything a scene document can. The `direction` parameter is documented as the direction the light comes from, as `Light` has always used; it said the opposite before.
- **Additive blending for glowing surfaces.** A transparent draw with `additive` (`mesh_renderer.additive` in a scene, `MeshRenderer.additive`, `RenderDrawCommand.additive`) adds its colour to what is behind it (`SRC_ALPHA`/`ONE`) instead of covering it, the blend fire, light shafts and magic effects are authored for. `PipelineVariant.AdditiveBlended` is the new companion; `RenderPlan`'s primary pipeline builds it, and `ScenePipeline.buildAdditive` opts other formats in. Without one, an additive draw falls back to alpha blending.
- **A host can draw the scene canvas itself.** `SceneAppLifecycleRuntime.drawsSceneCanvas` (on by default) lets an editor or any host that shows the game in part of its window turn off the runtime's full-window scene canvas and draw `SceneCanvas` in its own game view.
- **Terrain is solid ground.** A `terrain` scene component with `collider: true` (`TerrainComponent.collider`) gets a static heightfield body built from its own heightmap and laid where its mesh lies, so characters and bodies stand on the ground they see. `TerrainColliderSystem` in `awake:project:runtime` builds it before `PhysicsSystem`; `loadPlayableProject` asks for a physics world when a scene has one, and `playProject` runs it. A collider needs a square terrain, which scene validation checks.
- **A skinned glTF draws every part, each with its own texture.** In a skinned `.gltf`, `gltf-primitive:<path>#<i>` is its i-th node with both a mesh and a skin, and `gltf-material:<path>#<i>` that part's base colour texture; `GltfAssetResolver.materialSlots` lists them. A textured part draws through a `PositionNormalColorUvSkin` pipeline (`PackShaderSets.SkinnedTextured`), which the host's render plan declares. `playProject` gives a model's parts one shared animator on their parent node, so they move as one character. Skinned formats no longer get a depth pipeline built from the plan's unskinned depth shader, which cast a wrong shadow; they cast none until they have their own. WebGPU binds a textured material against the pipeline shader's own group 0 when the plan declares no material bindings.
- **Characters run, turn and play clips for how they move.** `movement_control` gains `runSpeed`, used while Shift is held (`PlayerInputSystem` sets `MovementControl.run`), and `turnSpeed`, the radians per second a character turns to face where it moves; both `MatrixRelativeMovementSystem` and `CharacterControllerSystem` honour them. New `locomotion_animation` (`SceneLocomotionAnimation`, loaded by default) names a skinned model's idle, walk, run and jump clips and the speeds between them; `LocomotionAnimationSystem` measures how the entity moves and cross-fades to the matching clip, however it is moved. A `character_controller` keeps a `GroundContact` (new, in scene-core), and jump plays exactly while it is off the ground; other movers play jump from take-off until they land. A mover stepped at a fixed rate keeps its clip between steps. `playProject` runs it when a scene uses it.

### Fixed

- **Alpha-masked textures cut out, in the scene and in shadows.** A masked material's clear texels drew as their stored colour, usually black: the textured shader never discarded below the cutoff, so a tree's leaf cards showed as dark rectangles. The shadow pass drew masked casters as whole cards too, and its masked caster shader placed them with the camera matrix. Now the textured shader discards below a masked material's cutoff (opaque materials write a cutoff of 0, so their texture alpha is ignored), masked casters draw through `MaskedTexturedShadowDepth` or the new `InstancedMaskedTexturedShadowDepth` placed by the cascade, and a masked draw with no masked caster casts nothing rather than its card. Declare the masked casters in `RenderPlan.depthPrePassKeyedVariants` to get cut-out shadows.

## [0.1.0-alpha.16] - 2026-09-30

### Added

- **Scenes carry the player marker.** `movement_control` is now a Core scene component (`SceneMovementControl`), loaded after `registerControls()`, so games load scenes that Awake Studio authored with a controllable character. Its `speed` becomes `MovementControl.speed`, which `MatrixRelativeMovementSystem` uses in place of its own speed, and `PlayerInputSystem` sets `MovementControl.jump` from Space for a `character_controller` to act on.
- **Game UI in scenes.** New `awake:scene:canvas`: `CanvasElement` (saved as `canvas_element`) puts text, panels, bars and buttons on screen, pinned to one of nine anchors with an inward offset, and `SceneCanvas(world)` draws them. `SceneAppLifecycleRuntime` draws a scene's canvas over the game, and under the app's own `ui { }`, even when the app declares no UI. A button's `consumePress()` reports taps. It works like Unity's in-scene Canvas or Godot's `Control` nodes.
- **Brand guidelines and name lockups.** awakekt.com/brand shows the Ember Signal mark, the colours, the usage rules and six downloadable name lockups (`AwakeKt`, `AwakeKt Engine`, `AwakeKt Studio`, each for dark and light surfaces). The mark keeps its dark field on both; only the name's colour changes. `tools/fonts-tooling/brand_lockups.py` regenerates them with the text outlined in Roboto, and `docs/reference/brand-system.md` records them as the approved wordmark assets. The engine showcase's Android icon now sits inside the adaptive-icon safe zone instead of losing the A's corners on round launchers.
- **Images in Compose UI.** `Image(bitmap, contentDescription, contentScale = Fit | Crop | FillBounds | Inside)` draws decoded pixels: `decodeImageBitmap(bytes)` decodes PNG or JPEG with each platform's decoder into an `ImageBitmap`, and `DrawScope.drawImage` draws one into any rectangle. The engine's Compose host uploads each bitmap to the GPU the first frame it appears and keeps it for the host's lifetime, since a texture uploaded through `createMaterial` is freed only at renderer teardown; reuse a decoded bitmap rather than decoding the same file again. The software rasterizer used by `composeFrame` tests draws images too. WebGPU's UI pass can now sample a material built from an uploaded texture; it only accepted render-target materials before.
- **Camera rigs are saved in scenes.** `camera_rig` (`SceneCameraRig`) stores how a camera follows or orbits: mode, the node it follows, distance and its limits, pitch, yaw, aim offset and fly speed, so a template or game authors its camera feel as data. `CameraMode` is serializable. It loads after `registerControls()`, and the first `CameraSystem` update keeps the authored angles rather than resetting them for the mode.
- **Touch controls are scene UI.** `canvas_element` gains a `Joystick` kind, whose knob drag sets `stickX` and `stickY`, an `action` name and a `touchOnly` flag, and Buttons report `isHeld`. `SceneCanvas(world, showTouchControls)` and `SceneAppLifecycleRuntime.showTouchControls` show touch-only elements on touch screens. In `awake:project:runtime`, `CanvasActionSystem` steers the player with a `move` Joystick and jumps while a `jump` Button is held, and `playProject(project, touchControls = true)` turns them on; the scene decides where they sit and how big they are.
- **Repeated props draw as instances.** `ScenePassCompiler` folds opaque, unculled draws that differ only in their model matrix into one instanced draw whenever the backend has an instanced pipeline for the mesh's format (`GpuDrawPreparer.canInstance`), so a scene of repeated props costs one uniform upload, bind and draw call per mesh and material instead of one per copy. Textured meshes can now be instanced: `PackShaderSets.InstancedTextured` and `InstancedTexturedShadowDepth`, declared through the new `PipelineKey.InstancedFormat` and `ScenePipeline.depthShaders`. Instance buffers grow to what a draw holds instead of reserving 4096 matrices each, are allocated per instanced draw rather than per draw position, and WebGPU gives each instanced draw its own uniforms instead of one buffer every instanced draw overwrote. A draw with a single instance now casts its shadow from its instance matrix.
- **Colliders and rigid bodies are saved in scenes.** `physics_body` (`ScenePhysicsBody`) stores a body's shape (`box`, `sphere` or `capsule`), motion type, collision layer and whether it is a sensor, so floors, walls and props are authored as data and `PhysicsSystem` builds them from a loaded scene. It loads after `SceneComponentRegistry.registerPhysics()`. A body whose shape a scene can't describe, such as a terrain heightfield, is left out when saving.
- **Play an Awake project without the editor.** New `awake:project:runtime`: `loadPlayableProject(files, physicsWorld)` reads and checks `awake.project.json`, reads the entry scene, loads its glTF models and asks the host for a physics world only when the scene has bodies or characters; `SceneAppDsl.playProject(project)` then runs only what the scene's components call for (movement, physics and characters, the camera rig, spinning, skinned animation) with no tuning of its own. `builtInSceneAssets()` provides the neutral `cube`, `sphere`, `ground` and `plane` meshes and the `lit-shadow` material. `SceneAssetLibrary.meshName(mesh)` returns the name a live mesh was built under.
- **Characters that walk and jump through physics, saved in scenes.** New `awake:scene:character`: `character_controller` (`SceneCharacterController`) sets a character's capsule, step height, slope limit, jump speed and gravity, and `CharacterControllerSystem` moves it by its `movement_control` intent relative to the active camera through `KinematicCharacterController`, so walls stop it and it lands on `physics_body` floors. It loads after `registerCharacter()`. `CameraRelativeBasis` in `awake:scene:controls` turns movement intent into world motion for both this system and `MatrixRelativeMovementSystem`.
- **glTF models in scenes.** New `awake:scene:gltf`: `GltfAssetResolver` resolves `.gltf` and `.glb` paths in scenes to meshes and materials, including external `.bin` and image files, multi-material models and skinned models; register it with `assets { resolver(...) }`. A model whose textures fail to load logs why and draws untextured. It moves from Awake Studio, so a game loads the same models the author placed.
- **`Renderer.submitToTexture` renders offscreen without waiting for the GPU.** Vulkan's `renderToTexture` submits and then blocks until the GPU finishes, and since the queue runs in order, that includes all of the frame's earlier work: a small viewport widget rendered this way after the scene made the CPU sit idle through the whole scene's GPU time every frame. `submitToTexture` submits and returns, for a texture drawn every frame whose resources the caller keeps alive; later work, such as the UI that composites it, still runs after it. `renderToTexture` keeps waiting, for readbacks. WebGPU already rendered this way.
- **A loading screen for WebGPU pages.** `awake-loader.js`, shipped in the WebGPU backend's web resources, shows the AwakeKt mark and a progress bar while an app starts: the `.wasm` download by bytes, then WebGPU and shader startup, dismissed by the first frame drawn to the canvas. A missing download, a browser without WebGPU or an engine startup error shows a message instead of a black canvas. Load it before the app bundle with `<script src="awake-loader.js" data-product="…">`; the engine and UI showcases do. `prepare-samples-site.sh` now checks every script for a `.wasm` reference, so a second script beside the bundle no longer gets the bundle's wasm deleted.

### Changed

- **Changelog entries are fragments.** A PR adds `changelog/unreleased/<section>/<branch>.md` instead of editing `CHANGELOG.md`, and `releaseCut` files every fragment under the new version, in Keep a Changelog order, then deletes them. Every PR used to insert its bullet at the same line under `## [Unreleased]`, so open PRs conflicted there, and one merged after a cut landed its entry under a release that did not ship it. CI now asks `feat:`/`fix:` PRs for a fragment and rejects direct `CHANGELOG.md` edits outside `release-cut/*` branches.

### Removed

- **`awake:ui:builder` is removed.** The visual UI layout builder (layout documents, drag-and-drop reflow, Kotlin code generation) had one consumer, Awake Studio, which retired it. Game UI is heading toward anchored scene entities instead.

### Fixed

- **Jolt no longer crashes when two processes load it at once.** The desktop backend extracted `libjoltjni` into the shared temp directory and rewrote it on every load, so two test processes (or games) starting together could crash with SIGBUS when one rewrote the library the other had mapped. Each process now extracts into a folder of its own.
- **A kinematic character's jump is no longer cancelled on take-off.** For the first steps of a jump `KinematicCharacterController`'s ground probe still reached the floor, so it reported the character grounded and the next move snapped it back down. A move that rises faster than the ground under it now leaves the ground; a character riding a rising platform stays grounded.
- **Shadow passes draw only the casters they can see.** Every shadow cascade and point-light face used to draw every visible opaque draw, so a wide view of a large scene recorded its draw list five times over. Each pass now skips a draw whose world bounds lie beside or beyond its depth map. `GpuDrawRequest.worldBounds` carries those bounds; the scene fills it from `MeshBounds`, and a draw without bounds still casts into every pass.
- **Textured meshes cast their shadows where they stand.** The shadow pass draws every mesh with one depth shader, which reads the draw's model matrix at the lit block's offset. The textured PBR block kept its model elsewhere, so the pass read a cascade matrix instead, and a textured mesh's shadow landed out of view, moving with the camera. `MaterialUniformLayouts.PbrTextured` now starts with the same shadow-depth prefix as `LitShadow` (192 floats, up from 188). A textured caster's shadow matches an untextured one on both backends.

## [0.1.0-alpha.15] - 2026-09-29

### Added

- **Apps can tell a trackpad from a mouse wheel on macOS.** `InputSnapshot.scrollSource` (and `GameplayInput.scrollSource`) says whether the frame's scroll came from a `Trackpad` or a `Wheel`, so a scene view can pan with two fingers and zoom with a wheel instead of guessing from the deltas. GLFW does not report it; a native AppKit event monitor reads `NSEvent.hasPreciseScrollingDeltas` beside GLFW's scroll callback. Other platforms report `Unknown`. `InputSnapshot` gains a trailing field, so code built against its constructor or `copy` must be recompiled. Ships with the next Vulkan release.

### Fixed

- **Sideways scroll reaches the app on desktop.** GLFW's scroll callback kept only `yoffset`, so a trackpad's two-finger swipe left or right never arrived and `Input.scrollDeltaX` stayed 0 outside the browser. The callback now accumulates both axes and `pollGlfwInput` fills `scrollDeltaX`; `GameplayInput.scrollDeltaX` exposes it, gated like `scrollDeltaY`. The scroll functions move to `@JniNative` implementations in `VulkanWindow_native.cpp` (D11). Ships with the next Vulkan release.
- **Scrolling goes the right way in the browser.** The WebGPU canvas host passed DOM wheel deltas through with the wrong sign: the DOM counts how far the page scrolls (positive down), GLFW how far the wheel turned (positive away from the user), and every scroll container reads GLFW's convention. A wheel turned toward the user scrolled lists up in the browser and down on desktop, and a scene camera zoomed the wrong way. Both axes are now negated to match desktop.

## [0.1.0-alpha.14] - 2026-09-29

### Fixed

- **Android UI is sized for the screen.** The engine reported a density of 1 on Android, because a `Surface` carries no display metrics, so dp-sized UI drew at desktop pixel size: about 2.6× too small on a typical phone. `VulkanView` now passes `displayMetrics.density` through the new `WindowLifecycle.setDensity()`, and reads it again on every surface change, so folding or moving to DeX updates it.
- **A camera whose near plane passes the shadow distance no longer crashes.** Far enough out, a camera's near plane sat beyond the sun's `shadowDistance`, and fitting cascades to that empty range threw `Cascades need a positive near..far range`, which took the app down. Nothing that camera sees is within shadow reach, so the frame now draws without a shadow pass.
- **Shadows stay put while the camera moves on Vulkan.** The shadow pass read each cascade's matrix from one buffer shared by every frame in flight, so while the GPU still owed a frame its shadow maps, the CPU recording the next frame overwrote them. A moving camera then had its shadow maps drawn with the next frame's cascades and sampled with its own, and flat ground and water shadowed themselves in dark patches that vanished when the camera stopped. Each frame in flight, and the offscreen frame, now has its own cascade slots. The shadow map's render pass also now waits for the previous frame's sampling before overwriting it. WebGPU orders its buffer writes on the queue and was not affected. (Ships with the next Vulkan release: it came after the 0.1.0-alpha.13 tag.)

## [0.1.0-alpha.13] - 2026-09-29

### Added

- **Free-fly moves, and middle-drag pans.** A `CameraMode.FreeFly` camera now flies with W/S/A/D along the view, Q/E down and up, and Shift four times faster, at `CameraRig.flySpeed` units a second (default 10). `CameraGesturePolicy.flyKeys` rebinds them, and `canFly` gates them: always for games, only while Right is held in `CameraGesturePolicy.Editor`, where W is a tool shortcut. `isPanDragging` was declared but never read; a pan drag now moves the orbit point (`CameraRig.offsetPosition`), or a free-fly eye, across the view by `panSensitivity` times the distance per pixel. The editor pans with Middle; the default policy no longer claims Shift + Left, so a game's follow camera stays on its target.
- **Editor zoom keeps pace with distance.** `CameraGesturePolicy.zoomProportion` adds that share of the current distance to each scroll notch; the editor uses 0.1, so a far view no longer crawls in half a unit at a time.

### Changed

- **Switching camera modes keeps the view.** Free-fly starts from the eye, yaw and pitch it replaces instead of snapping level to -Z, and top-down keeps the rig's distance instead of jumping to 15.

### Fixed

- **Android apps survive going to the background.** `VulkanView` disposed the whole engine when its surface was destroyed and built a new device when it came back, while the app kept resources made on the old device, so the first draw after returning failed. The surface is now released and replaced on the same device and renderer: `WindowLifecycle` gains `releaseSurface()`/`restoreSurface(surface)`, the app is paused in between, and the engine is disposed when the view detaches.
- **A second Vulkan debug messenger no longer aborts the process.** The messenger's JNI accessor was copied on every use, and the copy freed the global references the singleton still held; recreating the device (an Android app returning from the background) then freed them again and ART aborted with a stale global reference. The accessor is now returned by reference and can't be copied.

## [0.1.0-alpha.12] - 2026-09-29

### Added

- **Terrain casts shadows.** Clipmap terrain is displaced on the GPU, so no shadow pass drew it and hills and cliffs cast nothing. `RenderSystem3D` now submits each visible terrain's heightmap as a mesh drawn into the shadow maps only -- up to 513 samples a side, every n-th sample past that -- rebuilt when the heightmap or its revision changes. `RenderDrawCommand.shadowsOnly` marks such a draw for any other stand-in caster: the pass compiler hands it to every shadow pass and keeps it out of the scene.
- **Scenes set the ambient light.** `SceneLight.ambient` (`Light.ambient` at runtime) on the directional light is how much of a surface's colour shows with no direct light, above 0 and up to 1. `lit_shadow`, the textured shader and terrain (base and layered) use it in place of their own 0.08 or 0.35; unset, each keeps its own, so existing scenes look the same. It travels in the scene light payload's `lightColor.w`, where 0 means unset.

### Fixed

- **The Android Vulkan library is 16 KB page aligned.** `libawake-vulkan.so` (arm64-v8a and x86_64) linked with 4 KB LOAD segments, which Google Play rejects for apps targeting Android 15+. It now links with `-z max-page-size=16384`.
- **Textured meshes keep their shade out of the sun.** The textured PBR shader lit a glTF base-colour texture's sRGB bytes as if they were linear and wrote the result unencoded, while targets take sRGB-encoded colour, as `lit_shadow` writes it. Lit faces came out about right, but a face lit by ambient alone lost almost all of it: mid-grey 128 came out as 10, near black, on Vulkan and in the browser. Base colour and emissive textures are now decoded to linear, and the output is encoded, as `lit_shadow` does; that face now comes out as 41.

### Fixed

## [0.1.0-alpha.11] - 2026-09-29

### Added

- **Cubemap skies draw.** `Skybox.Mode.Cubemap` (`SceneSkybox(type = "Cubemap", cubemapPath = ...)` in a scene file) rendered nothing. `SkyboxCubemapSystem(host, scope, assets)` now reads the path as a cubemap strip -- six square faces side by side, +X, -X, +Y, -Y, +Z, -Z, each laid out as the GPU samples a cube face -- and draws it behind the scene through `skyboxCubemapContentFeature(cubemap)`; another path swaps it and leaving cubemap mode removes it. An app registers the system like `TerrainContentSystem`. `decodeCubemapStrip` decodes a strip, and a content feature can now bind a cube texture.

## [0.1.0-alpha.10] - 2026-09-28

### Added

- **Ragdolls, world-stream content and glTF simplification are free runtime.** They lived in Studio's commercial modules, but a shipped game needs them at runtime, which is never commercial. New `com.awakekt.awake.physics:ragdoll` (`humanoidRagdoll`, `RagdollRig`, `Ragdoll`, `RagdollSkeleton`, on `physics:api` only) and `com.awakekt.awake.scene:worldstream` (`MeshCellStreamer`, `PhysicsCellStreamer`, `heightFieldCellStreamer`, `VirtualTerrainCellStreamListener`, `WorldstreamTerrainDriver`); `ProceduralTerrainSplatGenerator` joins `asset:terrain`'s splat package and `GltfMesh.simplified` joins `asset:gltf`.
- **Replace a running shader without a restart (Vulkan).** `renderer.capability(ShaderReplacement)` returns a `ShaderReplacement` whose `replace(old, new)` rebuilds every pipeline running the `old` shader program with `new`, in place, so the renderer, the pipeline table and content features all draw with it from the next frame. `ShaderStages.program()` turns an ASL set into a `ShaderProgram`. A replacement that does not compile, or binds differently from the pipeline, is refused with `ShaderReplacementException` and changes nothing; replacements chain. Call it on the render thread between frames. WebGPU returns null for now, and depth-only and debug-line pipelines are not replaced.
- **Lit shader variants, and a hot reload sample.** `litShadowShader(clipSpace, ambientStrength)` builds a variant of the shipped `lit_shadow`; the default emits the shipped shader byte for byte. The engine showcase uses it on desktop: L swaps the lit shader for a brighter-ambient variant while the showcase runs, and K tries a broken one, which is refused and printed as a warning. The desktop showcase now prints warnings and errors.
- **Scenes set how far directional shadows reach.** `SceneLight.shadowDistance` (and `Light.shadowDistance`) is how far from the camera a directional light's shadow cascades extend, in world units; the camera's far plane still caps it. It defaults to the previous fixed 100, so existing scenes are unchanged, and a large outdoor scene can push it out instead of losing shadows past 100 m. A distance that is not finite and positive fails scene validation.
- **Animated textures.** A textured PBR material can play its base texture as a frame sheet and scroll it: `ScenePbrMaterial.textureAnimation = SceneTextureAnimation(columns, rows, frameCount, framesPerSecond, scrollU, scrollV)` in a scene file, or `PbrMaterial.textureAnimation` at runtime. Frames play in reading order from the image's top-left and loop; the draw's `timeSeconds` drives both. The textured uniform block gains `textureFrames` and `textureScroll` (104 floats, from 96); a 12-float factor payload still packs as before. ASL gains `textureSampleGrad`.
- **Textured meshes receive the sun's shadow.** The textured PBR shader samples the cascaded shadow map like `lit_shadow`, so glTF props and buildings darken under what casts onto them, and the shadow debug views cover them. The textured uniform block gains the cascades (188 floats; the masked depth shader's offsets are unchanged), a UV mesh now picks the textured plan by its exact block size, and `PackShaderSets.Textured` is built per clip space: `TexturedShader` becomes `texturedShader(clipSpace)`. A custom pipeline for the textured shader must lay out the shadow map's set, as `lit_shadow`'s does.

### Fixed

- **Vulkan validation is opt-in.** The Vulkan backend enabled the Khronos validation layer whenever one was installed, so a packaged app failed to start with `VK_ERROR_LAYER_NOT_PRESENT` on a machine with the Vulkan SDK or Homebrew validation layers. It now enables the layer only with `-Dawake.vulkan.validation=true` or `AWAKE_VULKAN_VALIDATION=1`, which the Gradle run and test tasks set, and starts without it if a requested layer fails to load.
- **Projects keep opening once the engine reaches alpha.10.** `AwakeProjectValidator.isCompatible` compared pre-release tags as text, so `0.1.0-alpha.10-SNAPSHOT` sorted before `0.1.0-alpha.4` and an engine at alpha.10 refused every project requiring alpha.4 or later. Numeric parts now compare as numbers, and a `-SNAPSHOT` sorts just below the version it leads to.
- **Clipmap terrain no longer cracks between rings.** Levels had an odd number of cells, holes a fixed size and centres snapped each on its own grid, so a ring's border never met the level inside it: from above, 1937 of 25600 pixels in the seam test were background. `TerrainClipmapConfig.ringResolution` now counts cells (vertices are one more), each level's corner snaps to the next level's grid so the two share their border vertices, the edge morph runs in world space onto those vertices, and a coarse level discards what the finer one covers. A custom terrain fragment stage must call `terrainClipmapDiscardUnderFinerRing(terrain)`; ASL rejects one that does not.
- **Alpha-masked meshes cast shadows.** The masked shadow-depth shader discarded every fragment: `discard()` called from inside an `iff` lands in the enclosing block, ahead of an empty `if`. It now uses the new `AslFragmentBuilder.discardIf(condition)`, and `discard()` from inside a nested block throws instead of compiling.
- **`SceneTransform.rotation` is documented as radians.** Its KDoc said degrees, but the runtime passes it unconverted to `Mat4.setEulerTRS`, which takes radians applied X, then Y, then Z; Studio edits and saves it as radians too. A scene written in degrees rendered at the wrong angle.

## [0.1.0-alpha.9] - 2026-09-28

### Added

- **Scene files can author blended meshes.** `SceneMeshRenderer.transparent` (default `false`) serializes and reaches `MeshRenderer.transparent`, so a scene can draw water or glass in the transparent pass, blended by its material's alpha.
- **Render debug views.** Set `WorldDebugSettings.renderDebugView` (or `EnvironmentUniforms.debugView`) to make every scene shader draw a diagnostic instead of its lit colour: `WorldNormals`, `LinearDepth` (view distance over the far plane), `ShadowVisibility` (what the shadow lookup returns, tinted by the cascade that answered and grey past the shadow distance), `Albedo`, and for layered terrain `LayerWeights`, `DominantLayer` and `Lightmap`. `shadowMapViewContentFeature()` adds `ShadowMap`, which shows one layer of the real shadow depth array (`renderDebugLayer`; negative shows an empty map). `SceneViewLighting` compiles a world's lighting and cascades for a camera other than the primary one, so an editor preview lights and shadows like the main view. One shared `debugViewColor` in the shader pack decides what each view shows; backends only forward the pass's `GpuDebugView`, and the lit image is pixel-identical when the view is `Off`. **Breaking:** the lit, textured and terrain uniform blocks end with a new `debugView` field (`LitShadow` is 176 floats, `PbrTextured` 96), `TexturedUniformLayout` now re-exports `MaterialUniformLayouts.PbrTextured`, `EnvironmentUniforms.toGpuState` takes the camera's far distance, and `terrainShadowSampling` returns `CascadeShadowSampling`.
- **Physics contacts reach every system that wants them.** `PhysicsSystem` now drains the world's contacts after each step and republishes them as `contacts`, a list of `PhysicsContact` pairs with the entities their bodies belong to, readable by any number of systems registered after it; `entityFor(handle)` is public. Draining every step also stops the contact buffer growing in a game that never reads it. **Behaviour change:** code that called `PhysicsWorld.drainContacts` itself while a `PhysicsSystem` runs now receives nothing and should read `PhysicsSystem.contacts`. The engine showcase's goal zone moved over, and its linear body-to-entity scan is gone.
- **Terrain receives cascaded shadows.** The base and layered terrain surfaces sample the engine's shadow map, lit by the scene's own sun instead of a fixed default; the layered surface dims its bake toward the ambient floor in shadow. Behind it, content features can read the frame's shadows: `GpuPassInput` carries `cameraForward` and `shadowCascadeData`, `RenderFrameContext` exposes `passInput`, `shadowCascades` and `engineBinding(pipeline, semantic)`, a runtime-attached pipeline gets each engine-owned group its shader declares, and an engine with no shadow pass binds a placeholder shadow map. **Breaking:** `TerrainShader` and `TerrainLayersShader` are now `terrainShader(clipSpace)` and `terrainLayersShader(clipSpace)`, since shadow sampling depends on the backend's clip space.
- **`SceneManager` loads scenes with a caller's components.** `SceneManager(world, componentRegistry)` adds the registry's bindings to the globally registered ones on every load, so a kit's or a game's scene components (for example `registerAiBehaviors()`) load through `SceneManager` without being registered globally first. The one-argument constructor is unchanged.
- **Node graph canvas.** New module `com.awakekt.awake.ui:node-graph-canvas`: `NodeGraphCanvas`, a controlled editing surface for `:awake:node-graph` documents. Nodes render as a header, one row per port pair and a caller-owned body slot; wires are curves coloured by port type. Dragging between ports connects or reconnects, dragging nodes moves the selection, Shift/Ctrl-drag box-selects, the wheel zooms around the pointer, and every edit is reported as a `NodeGraphIntent` for the caller to apply. Zoom scales node content through density, so text stays sharp and controls are hit where they are drawn; labels hide below a legible zoom, and idle wires redraw retained meshes.
- **Find entities by name.** `EntityNames(world).find(name)` returns the live entity carrying that `Name`. Hits are checked on use and misses rebuild the index once, so an existing name costs a map lookup, renames are followed and destroyed entities are never returned.
- **Blueprint runtime.** New module `com.awakekt.awake:blueprint` runs event-driven game logic stored as node-graph documents. Node types are Kotlin objects carrying their `NodeSpec` (`EventNode`, `ActionNode`, `PureNode`, `LatentNode`), each marked `Effect.Logic` or `Effect.Presentation`. `BlueprintCompiler` turns a validated graph into a `BlueprintProgram`, rejecting data cycles and execution loops with no wait. `BlueprintInterpreter` fires events, polls waits each tick, and reloads an edited graph keeping matching variables. Runs allocate nothing. `CoreNodes` provides On Start, Branch, Delay, Add, Greater and typed variables.
- **Blueprints run on scene entities.** New module `com.awakekt.awake.scene:blueprint`. A `blueprint` scene component (graph path plus variable overrides) becomes a `BlueprintComponent`, and `BlueprintSystem`, registered in the fixed phase after `PhysicsSystem`, starts each blueprint, polls its waits and fires sensor events from the step's contacts. New nodes: On Sensor Enter, On Sensor Exit, Self, Find By Name, Destroy and Play Animation. `BlueprintSystem.reload(path, graph)` swaps an edited graph into running instances, and a step with nothing to do allocates nothing. Alongside: `BlueprintInstance.setVariable(name, value)`; `PhysicsSystem.destroyBody(world, entity)`, which frees a body before its entity is destroyed; and a `Delay` triggered again while it waits now restarts, instead of counting down twice as fast and continuing twice.

### Fixed

- **`releaseCut` never re-cuts or silently restarts a version.** Its tag lookup swallowed git failures, so a git that failed read as "no tags on this channel" and the cut restarted at `.1`: a dry run proposed the already-published `v0.1.0-alpha.1` instead of `v0.1.0-alpha.9`. The cause was a Gradle daemon first started by a git hook, which keeps the hook's `GIT_DIR` and hands it to every git it spawns. The task now clears git's repository-locating variables, fails with git's own message when a lookup fails, and refuses to cut a tag that already exists.
- **Oversized corner radii shrink together, as CSS border-radius does.** `RoundedCornerShape` clamped each corner to half the short side, which kept `rounded-full` pills symmetric but cut a one-ended full radius such as `rounded-t-full` to half height. All radii now scale by the one factor that fits the tightest side, which keeps pills and circles exact and lets a one-ended radius reach the whole short side. This fixes `PaintTest.roundedCornerShapeClampsAdjacentCornersLikeCompose`, which had been failing on `main`.
- **Unchanged text is no longer re-shaped every frame.** Each `Text` node keeps its last measurement and glyph run on its retained paint node and reuses them while the text, style, font and density are unchanged, and `TextStyle.then` returns an existing instance when a merge changes nothing. `TextFrameProbe` (60 labels) went from 293 KB to 126 KB allocated per frame (layout 110 KB to 5 KB) and from 0.29 ms to 0.16 ms, with rendered output unchanged; the node-graph canvas editor view fell from 451 KB to about 260 KB.
- **WebGPU consumers resolve the tested wgpu4k builds.** The WebGPU backend's published metadata named the floating io.ygdrasil SNAPSHOTs, so a consumer picked up webgpu-ktypes build 4, which does not match wgpu4k, and its web app stalled before the first frame with no error. The backend now publishes the pinned builds as dependency constraints.
- **WebGPU startup failures reach the browser console.** `GraphicsEngine` reports a failed start through `Log`, which has no sink on the web by default, so a failure left a black canvas and an empty console. `launchWebGpuGame` now installs a `PrintLogSink` at warning level when the app has not installed one.
- **The hosted engine showcase renders again.** The samples site shipped only each showcase's `index.html` from its processed resources, so models, scenes and textures were missing and the engine showcase stayed black. The site now ships every processed resource, caches only content-hashed `.wasm` as immutable, and has a redesigned index page matching awakekt.com.

## [0.1.0-alpha.8] - 2026-09-27

### Added

- **Terrain content can draw only surfaced terrains.** `TerrainContentSystem(surfacedOnly = true)` skips terrains without a `TerrainSurfaceReference`, so an editor can keep its own mutable preview for those and still draw layered terrain through the content system.
- **Node graph documents and registry.** New module `com.awakekt.awake:node-graph`: the shared model behind blueprint, state-tree and shader graph editors. `NodeGraph` documents with ordered edges, `GraphKind` rules for port compatibility and cycles, an explicit `NodeRegistry` of documented `NodeSpec`s with a JSON catalogue export, validation that reports every `GraphIssue` by node id, and a strict `NodeGraphJson` codec whose `load` refuses any graph that does not validate.
- **glTF images embedded in GLB buffers.** `GltfImage.bufferView` is parsed and material textures resolve their encoded bytes from the GLB binary chunk, with range checks, in addition to data URIs and pre-fetched external URIs.

### Fixed

- **Release tooling finds every release tag.** `releaseCut` now reads all `v*` tags instead of those reachable from `HEAD`, so a squash-merged release commit no longer makes it re-cut an existing version; the snapshot job skips publishing when a just-pushed tag makes the commit resolve to a release version.
- **WebGPU desktop renders again.** A `webgpu-ktypes` snapshot published on 2026-09-26 broke binary compatibility with the only `wgpu4k` snapshot there is, so every WebGPU desktop run failed with `NoSuchMethodError` once Gradle refreshed its snapshot cache. Every io.ygdrasil SNAPSHOT, including transitive requests, is now pinned to the builds published together on 2026-07-16.
- **Headless presentable Vulkan rendering is valid.** `VulkanEngine` boots a `HeadlessSurface` into stand-in images that end each frame in `PRESENT_SRC_KHR`, but headless devices never enabled `VK_KHR_swapchain`, so every render pass using that layout was invalid (VUID-VkAttachmentDescription-finalLayout-parameter). Headless devices now enable it when offered, and presentable mode refuses a device without it. Teardown no longer calls `vkDestroySwapchainKHR` with no swapchain, which crashed the JVM on such a device, and `readPresentedPixels` reads the image `draw` wrote instead of inferring it from the frame slot, which was wrong whenever frames in flight differed from the image count.

## [0.1.0-alpha.7] - 2026-09-27

### Added

- **Layered terrain kit.** New optional module `com.awakekt.awake.kit:terrain-layers`: an unbounded layer palette (`*.terrainpalette.json`), a top-4 index/weight control map per texel (`TerrainControlMap.reduce`, binary `*.terrainctl`), and `TerrainLayersShader`, which merges the four control texels around each pixel into four slots and height-blends only those, so per-pixel cost does not grow with the palette. `terrainLayersSurface()` returns the `TerrainSurface` for `terrainContentFeature`, and `TerrainLayersSurfaceProvider` loads one from project files when a scene terrain's `surface` names `awake.terrain.layers`. An optional `TerrainLightmap` (`*.terrainlight`) carries baked lighting: RGB multiplies the surface with 128 as x1, and alpha hands lighting over from the scene's sun to the bake.
- **Terrain in scene documents.** `"component": "terrain"` is a Core binding (`TerrainBinding`, installed by `DefaultSceneComponentResolvers`): embedded heights plus an optional `surface: { provider, version, payload }` that Core preserves unread. `TerrainContentSystem` draws every `TerrainComponent` entity through `ContentFeatureHost`, resolving its surface with the matching `TerrainSurfaceProvider` or falling back to base shading, and detaches it when the entity or component goes away. **Breaking for hosts that registered their own `terrain` scene class:** two classes with one serial name make every scene encode and decode throw.
- **Runtime content features.** Cast the app's renderer to `ContentFeatureHost` and `attachContentFeature(source)` to draw a content feature that arrives with a scene; `detach()` frees its pipeline, textures and geometry after the GPU is idle. Both engines build plan and attached features through one shared path, which now uploads arrayed and cubemap content textures with their real layer count. Features that sample scene depth, or share a registered pipeline spec, are rejected at attach.
- **Pluggable terrain surface shading.** `terrainClipmapVertexStage()` is the shared clipmap vertex stage; a surface shader adds only its fragment stage and bindings from `TERRAIN_SURFACE_FIRST_BINDING`. `terrainContentFeature` now reads bindings from the `ShaderSet` it is given and accepts `surfaceTextures`. `TerrainShader` renders pixel-identically. **Breaking:** removed the unused `TerrainSplatShader`, `PackShaderSets.TerrainSplat`, `TerrainMaterial`, and `TerrainComponent.material`.
- **Manual Release workflow.** Actions → Release opens a `chore(release): cut <tag>` PR via `releaseCut`; merging it tags the merge commit and triggers Publish. Workflow and job names are shortened (CI, Verify, Publish, Docs, Deploy Samples…).
- **Configurable Spotless SPDX license header.** `com.awakekt.awake.plugin.spotless` reads `awake.spotless.spdxLicense` (default `Apache-2.0`) so consumers under another license, such as Awake Studio's `AGPL-3.0-only OR LicenseRef-AwakeKt-Commercial`, keep their own file headers.
- **Cross-platform Awake application icon.** Applied the approved Ember Signal mark to the Engine Showcase Android adaptive launcher icon, iOS AppIcon catalog, Desktop taskbar/Dock identity, and Wasm favicon; the SVG master and 1024px PNG now ship with the sample assets.
- **Project content validation and browser index tooling.** Added the generic `ProjectContent*` contract, metadata-only `ProjectIndex`, streaming-safe path and digest checks, and Gradle tasks for project validation, asset-lock verification, lock generation, and index generation.
- **Stable project-content diagnostics.** Added machine-readable `ProjectIssueCode` values and path-aware `ProjectContentIssue` details while preserving the existing string validation APIs.
- **Published Awake Gradle plugins.** Publish only the `application`, `library`, `project-content`, `shader-pipeline`, `dokka`, `detekt`, and `spotless` plugin IDs to Maven Central, using the engine's tag-derived version and keeping internal convention markers private.
- **Dependency-aware Vulkan release family.** Version the Vulkan renderer, raw bindings, and Android JNI bridge together, independently from the shared Core release train, with exact stable Core dependency pins.
- **Stable shadow cascade transitions and camera-centered debug grid.** Blend shadow sampling across cascade edges, keep third-person camera poses synchronized with their targets, and center the infinite grid overlay on the active camera.
- **Public editor plugin contract and project plugin SHA-256 pin.** Added public `:awake:editor:contract` module with `EditorPlugin`, `EditorProvider`, `PluginManifest`, and `AssetConverterPlugin` contracts for open-source and commercial plugin authoring. Added optional `sha256` content integrity pin and default version semantics to `AwakeProjectPluginReference` in `:awake:project`.
- **Three-layer architecture governance and Awake Core Editor skill.** Formally codified the 3-layer architecture (Awake Core, Awake Core Editor, Awake Studio Pro) across agent guides and skills, adding the new `awake-core-editor` skill.

### Fixed

- **Terrain ends at its heightmap.** Clipmap rings reach past the heightmap and its sampler repeats, so terrain tiled across the view; vertices beyond the footprint now collapse onto its edge. Heightmap UVs also put the first and last samples on texel centres, where they had been half a texel off with edge heights averaged against the opposite edge.
- **Vulkan's first frame with shadows off is valid.** The scene pass binds the shadow map whether or not the depth pass runs, so a renderer whose first frame had shadows disabled sampled layers still in `UNDEFINED` (VUID-vkCmdDraw-None-09600). Every layer is now initialised once before that first bind.
- **Vulkan shadows no longer drop out on macOS.** MoltenVK up to 1.4.1 ignores render-pass subpass dependencies, so the scene pass could sample a shadow-map layer the depth pass was still writing and render a frame with no shadows. Each depth pass now records an explicit memory barrier, which also makes `RendererHeadlessCascadedShadowTest` deterministic (about 1 in 5 processes failed before).
- **Core releases no longer blocked by WebGPU.** Maven Central rejected the release because the WebGPU backend depends on a wgpu4k SNAPSHOT. `:awake:backend:webgpu` is now held out of Central releases while wgpu4k is a SNAPSHOT; it still publishes as a snapshot.
- **Texture arrays get mip chains.** `TextureAsset.mipChain()` downsamples each array layer on its own, and both backends upload every level of an array texture instead of level 0 only, so tiled terrain layers sampled with implicit LOD no longer shimmer at a distance. Cubemaps stay single-level.
- **Vulkan backend no longer ships LeakCanary.** `vulkan-android` declared `leakcanary-android` as a runtime dependency, so every consumer's signed release crashed on launch with "LeakCanary in non-debuggable build". Apps that want it add it as `debugImplementation`; the engine showcase does.
- **Android renders again.** The published `shader-compiler` Android AAR never contained `libawake_naga.so`, so every WGSL shader failed and Android apps showed a black screen; Publish now builds it with cargo-ndk and `verifyPublishedArtifacts` rejects an AAR without both ABIs. The Vulkan debug-messenger callback also looked up the `JNIEnv*` of the thread that created the instance, which aborted the render thread the first time a validation message fired off the main thread; it now uses the calling thread's env.
- **Snapshot publication after verification.** Ensure successful `main` verification cannot silently skip publishing the Core snapshot consumed by downstream projects.

- **Project-content Gradle task validation.** Declared explicit cache policies for project
  validation, asset-lock, and project-index tasks so Gradle plugin validation and Maven
  publication remain reliable on the supported Gradle version.
- **Vulkan publication scope and native verification.** Publish only the three Vulkan family
  modules, and verify the final desktop JAR contains both supported native library paths before
  Maven publication.
- **KMP desktop run-task runtime classpath resolution.** Resolve desktop runtime dependencies from
  the KMP main compilation's named runtime configuration and report missing target configuration
  clearly instead of failing with an absent Gradle provider.
- **Third-person camera orbit smoothing.** Restored delta-time-based eye easing without changing other camera modes.
- **Retained unchanged UI draw runs across frames.** Include active clip context in cached geometry keys, skip exact clipping for meshes wholly inside a clip's safe interior, and let vector painters and cached borders reuse staged geometry by stable identity rather than hashing every vertex each frame.
- **Camera-motion shadow shimmer and ultrawide cascade under-coverage.** Select and blend cascades by camera depth over a fitted overlap, use the live viewport aspect for cascade fitting, and make the shadow-frustum overlay match the active camera and viewport. Restrict the extra PCF sampling to split transition bands instead of broad light-map edges.

### Changed

- Consolidated maintained repository verification and release tooling into Gradle, retaining Python only for visual and vendored tooling.
- **Target-aware CI and Naga caching.** Classify Core, iOS, Vulkan, Web/Wasm, and docs-only changes before platform jobs, skip unrelated native matrices, and cache desktop and iOS Naga builds with Rust and source-aware keys.
- **Publication inventory and release dependency validation.** Inventory every published coordinate and direct API/runtime edge, and reject snapshot dependencies instead of rewriting them to unverified stable versions.
- **Separated agent-skill ownership from Awake product tooling.** Public `awake-*` guidance now ships from the Apache-2.0 `awake-agent-skills` bundle, Studio scoring and creative roles ship from a private `studio-*` overlay, vendor KMP content is pinned upstream, and UI/icon tooling now lives in stable `tools/` paths independent of agent installation.
- **Canonicalized `:awake:project` and retired `V1` suffixes.** Replaced legacy `AwakeProjectManifestV1`, `AwakeProjectPluginReferenceV1`, `AwakeAssetsLockV1`, `AwakeAssetLockEntryV1`, and `AwakeProjectV1Validator` with canonical `AwakeProjectManifest`, `AwakeProjectPluginReference`, `AwakeAssetsLock`, `AwakeAssetLockEntry`, and `AwakeProjectValidator`. Fully retired deprecated legacy `AwakeProject.kt` manifest format.
- **Retired deprecated editor shims.** Removed deprecated `EditorProviderKind.Dock` from `:awake:editor:contract`.
- **Stripped redundant `Editor` prefix from `:awake:editor:contract` plugin/provider types.** Canonical names are now `PluginId`, `PluginMetadata`, `PluginRegistry`, `PluginLifecycle`, `ProviderId`, `ProviderMetadata`, `ProviderConfiguration`, `ProviderCodec`, `ProviderRegistry`, `ComponentProvider`, `AssetProvider`, `EnvironmentProvider`, `AnimationProvider`, `BuildProvider`. Old `Editor*` names remain as deprecated typealiases for zero-churn migration.
- **Removed `contributesDockTab` and `dockTabTitle` from `PluginManifest`.** These stale fields from the retired `EditorDock` era have been fully removed. Bottom panel contributions are now declared by plugin `createProviders()` returning `ProviderKind.BottomPanel` providers.
- **Cleaned the public MkDocs site.** Replaced internal development-document passthroughs with
  curated public pages, removed speculative editor/roadmap pages, aligned examples with
  `0.1.0-alpha.4`, added a compiler-verified Button example with a reviewed render capture,
  documented the public example workflow, added release-coupled versioned docs with a Material
  version selector, and made the Cloudflare deployment fail on strict-build or deploy errors.

## [0.1.0-alpha.4] - 2026-09-19

### Added

- **Named scene entity creation helper.** Added `SceneAppLifecycleRuntime.findOrCreateEntity(name)` to retrieve or instantiate and label missing scene entities during runtime authoring and testing.
- **Autonomous 3D scene dirtiness tracking and frame loop pacing override.** Added `isRealtimeProvider` and `isDirtyProvider` parameters to `RenderSystem3D` and `defaultInfrastructureSystems` with allocation-free primitive camera and viewport change tracking, enabling the engine to bypass full scene re-planning and draw call compilation on static viewports. Added `frameRateOverride` to `DesktopFrameLoop` to allow host applications to dynamically rebind target frame rates at runtime.
- **Window focus throttling and background frame rate pacing.** Added `throttleCpuWhenNotForeground` and configurable `backgroundFrameRate` to `WindowConfig` and `AppWindowConfigBuilder`, bound GLFW window focus querying (`glfwGetWindowAttrib(window, GLFW_FOCUSED)`), and wired focus-adaptive frame pacing into `DesktopFrameLoop` and `VulkanDesktopHost` to eliminate unnecessary CPU/GPU battery drain when unfocused.
- **MutableState and mutableStateOf restoration.** Restored `State<T>`, `MutableState<T>`, and `mutableStateOf(initial)` with Kotlin property delegation (`getValue`/`setValue`) and destructuring operators in `:awake:compose:runtime`, providing standard, idiomatic local state containers for `remember` across all Compose UI targets.
- **Sealed skybox mode hierarchy, cubemap orientation, and clip-space math helpers.** Refactored `Skybox.mode` into a sealed interface (`Procedural`, `Cubemap`, `SolidColor`) with backward-compatible property delegates, introduced `CubemapFaces` orientation definitions and 90° FOV lens projection, added `unprojectFarRay` and `unprojectClipToWorld` in `shader-dsl`, and scoped the clip space decision matrix to engine skills.
- **Cubemap texture and runtime shader pipeline.** Added 6-face cubemap metadata validation and packing in `TextureAsset`, cubemap binding contracts in `ResourceBinding`, ASL `textureCube` resource bindings and `textureSampleCube`/`textureSampleLevelCube` builtins in `shader-dsl`, hardware cubemap image view creation for Vulkan (`VK_IMAGE_VIEW_TYPE_CUBE`) and WebGPU (`GPUTextureViewDimension.Cube`), and `SkyboxCubemapShader` with uniform layout packing in `shader-pack`.
- **Pull request governance and milestone policy.** Added CI verification and agent workflow invariants requiring every pull request to be linked to an active milestone and to update `CHANGELOG.md`.
- **Version-one project contract.** Added the shared `awake.project.json` and `assets.lock.json` models and structural validators for Core and Studio consumers, including project-relative path, plugin, version, and SHA-256 pin checks.
- **Portable SHA-256 content digest.** Added a multiplatform Core IO digest utility for reusable content identity and integrity verification.
- **Composable project storage and streaming integrity.** Added a writable Core overlay filesystem,
  chunked SHA-256 sessions, and a versioned IndexedDB Wasm filesystem that keeps browser metadata
  separate from lazily loaded file content.
- **Bounded browser storage migration.** Existing v1 Base64/localStorage files are migrated once
  into the v2 IndexedDB metadata/content stores with file-count and byte-size limits.
- **Derived project compatibility metadata.** Canonical project manifests can declare an explicit `minEngineVersion`, while the published project module exposes the Git-derived engine version without hardcoded defaults; Central releases now publish automatically after validation.

### Fixed

- **Rotation-invariant shadow cascade stabilization and allocation-free chart rendering.** Derived analytical bounding spheres for frustum cascades in `ShadowCascadesMath` to eliminate projection scaling wobble on camera rotation/orbit, corrected cascade containment and border PCF clamping in `AslShadowShaders`, and added `showDots = false` option with direct path evaluation in `ShadcnLineChart` to eliminate per-frame allocations and canvas draw call spikes.
- **Selective shadow depth pre-pass recording.** Restrict Vulkan and WebGPU depth pre-pass loops to only active directional cascades and authored subpasses instead of clearing and submitting passes across all 28 shadow array layers each frame.

## [0.1.0-alpha.3] - 2026-09-18

### Added

- **Slider drag completion callback.** Core sliders now expose a single release/keyboard completion
  seam so editors can preview values continuously and commit one undoable change.
- **Core capability extraction foundation.** Added rooted asynchronous file I/O, atomic write and
  transaction contracts, asset sources, a bounds-checked binary reader, pure scene byte codecs,
  and the portable project manifest module for Core and Studio consumers.
- **Core platform storage adapters.** Added rooted Android and iOS file storage with atomic
  publication and watches, plus durable browser virtual storage for Wasm; Studio now uses the Core
  Wasm adapter instead of an in-memory-only runtime.
- **Milestone 3 physics and character-controller coverage.** Moved the real Jolt controller suite
  to multiplatform `commonTest`, including heightfield terrain, ground probes, traversal, and
  moving-platform behavior.
- **Named skeletal sockets.** glTF bone names are preserved, skeletons support name lookup, and
  socket attachments now follow joint translation and rotation in world space.
- **Pure terrain asset codecs (`RawHeightmapCodec`, `SplatWeightMapCodec`).** Added pure byte codecs
  and `TerrainMaterial` contracts in `:awake:asset:terrain` for synchronous, headless terrain decoding
  and splat painting.
- **Audio playback lifecycle and dynamic spatial positioning.** Extended `:awake:core:audio` with
  playback state transitions, looping, volume and pitch modulation, and dynamic 3D listener-relative
  spatial updates.
- **shadcn Tabs Ghost variant.** Added containerless `Ghost` variant for toolbar and editor tab bars
  without heavy background containers.

### Fixed

- **Context menu secondary press dismissal.** Added auto-dismissal on secondary click outside menu
  bounds to match native desktop interaction paradigms.
- **Shadow map texel snapping.** Stabilized directional light cascaded shadow map texel snapping to
  eliminate sub-pixel swimming artifacts during camera movement.
- **Desktop Vulkan environment rendering.** Map the generic environment packet into Vulkan's frame
  context so the shared skybox feature no longer inherits the default hidden-environment flag.
- **Button-group divider visibility.** Use a readable interaction divider tint instead of the 10%-alpha
  page border token, which disappeared in dark Studio overlays.
- **Render environment boundary.** Make the lowered `GpuEnvironmentState` the only environment
  value exposed to render features and remove the duplicate compatibility projections.
- **Desktop Vulkan scene picking.** Align CPU viewport projection and picking rays with Vulkan's
  positive-height Y convention so model and gizmo hover/click coordinates match rendered pixels.
- **shadcn spinner motion.** Cached the tessellated arc and rotate the stable mesh per frame, removing
  per-frame stroke tessellation that caused uneven animation under load.
- **shadcn spinner placement.** Route the rotated cached mesh through the Canvas node's placement
  path so padded and nested spinners remain visible instead of rendering at the root origin.
- **UI showcase input forwarding.** Scene runtime frames now preserve secondary pointer presses,
  pointer modifiers, and key events so context menus and keyboard interactions work in the running
  showcase, not only in isolated component tests.
- **shadcn surface parity.** Matched dark field tinting to `dark:bg-input/30` and changed toast
  surfaces and text to the official Sonner `popover` tokens.
- **shadcn modal geometry.** Centered Dialog and Alert Dialog layers in the window, constrained
  their surfaces with the official responsive gutter/max-width rules, and kept Sheets and Drawers
  pinned to the window when declared inside nested showcase content.
- **UI showcase samples.** Removed React, Next.js, Radix, Stitches, and other web-framework copy
  from Awake UI examples, keeping the showcase self-contained and Awake-specific.

## [0.1.0-alpha.2] - 2026-09-12

### Added

- **Renderer onscreen pixel readout (`Renderer.readPresentedPixels`).** Promoted onscreen pixel
  readout into the backend-neutral `Renderer` contract (`awake:engine:render:contract`), implemented
  across both Vulkan and WebGPU backends. Decoupled sample test suites from platform backend casts.
- **Post-processing pass orchestration (`GpuPassInput.postPasses`).** Extended generic `GpuPassInput`
  with `postPasses: List<GpuSubPass>`, wiring Vulkan and WebGPU pass executors to run post-processing
  draws (bloom, tone mapping, color grading) after main forward lighting passes.
- **Hardware capability query tier (`GpuDevice.capability`).** Introduced typed optional extension
  querying via `GpuCapability` and `GpuCapabilityKind<T>` on `GpuDevice`, allowing Vulkan extensions
  (e.g., timeline semaphores, bindless descriptors) to be queried safely without breaking WebGPU
  browser compatibility.
- **WebGPU point-light omnidirectional shadow contact parity (`WebGpuPointLightShadowTest`).**
  Configured `HeadlessSceneRenderer` with full `MAX_SHADOW_TARGET_LAYERS` (9 layers: 3 directional
  cascades + 6 point-light cube faces) in parity with `WebGpuEngine`, and added hardware contact
  probe asserting attached point-light shadows without peter-panning.
- **Milestone 2 web hosting and showcase preview deployment.** Automated continuous Cloudflare Pages
  deployments for `demo.awakekt.com` (WasmJs WebGPU 3D Engine showcase & Compose UI gallery) and
  `docs.awakekt.com` (MkDocs documentation site).

## [0.1.0-alpha.1] - 2026-09-12

### Added

- **Frame rate pacing & FPS control (`FrameRateMode`).** Introduced `FrameRateMode` (`Unlimited`,
  `DisplaySync`, `TargetFps(fps)`) in `:awake:engine:platform` allowing explicit frame rate capping,
  display VSync locking, or unlimited rendering across all target platforms.
- **Interactive FramebufferDebugger & render diagnostics.** Added visual render target diagnostics,
  depth/color buffer inspection, and diagnostics tooling to sample showcases.
- **ECS family caching and component storage optimization.** Optimized query family matching,
  sparse set lookups, and system iteration performance.

### Changed

- Deprecated the legacy scene-shaped renderer and offscreen overloads. They remain migration
  bridges during the render architecture cutover and are scheduled for removal at A7; new code
  should submit resolved `GpuPassInput` packets.
- Routed `RenderSystem` scene frames through `GpuSceneFrame.toPassInput`, carrying directional and
  point-light payloads plus planned shadow subpasses through the generic render contract.
- Vulkan's generic packet executor now forwards planned shadow matrices into its existing depth
  pre-pass recorder for onscreen and offscreen submissions.
- Generic Vulkan and WebGPU offscreen packet preparation now consumes the authored lighting payload
  instead of silently falling back to default directional light values.
- Vulkan resolved packets now preserve camera-depth and planned shadow-depth passes by using the
  retained transitional source draws only for depth recording; the resolved packet remains the
  color-path source.

### Fixed

- **Frame loop timing and delta measurement.** Corrected `DesktopFrameLoop`, `AndroidFrameLoop`, and
  `IOSFrameLoop` to measure delta time from frame start to frame start (`currentFrameTime - previousFrameTime`)
  rather than excluding frame execution overhead, preventing runaway / infinite FPS calculations.

## [0.1.0-dev.12] - 2026-09-07

### Changed

- **Platform backend selection simplification (`AppWindowBackend.DEFAULT`).** Enhanced desktop Vulkan host
  (`VulkanDesktopHost`) to accept `AppWindowBackend.DEFAULT` alongside `AppWindowBackend.VULKAN`. Removed
  redundant expect/actual `PlatformBackend` boilerplate across `samples:engine-showcase`, `samples:ui-showcase`,
  and `samples:compose-showcase`, allowing all multiplatform sample entrypoints to rely on framework defaults.

### Removed

- **Commercial Awake Pro duplicate samples in `samples:engine-showcase`.** Removed proprietary showcase drivers,
  scenes, and tests (`ragdoll`, `skinned-ragdoll`, and `streamed-nav`) from the open-source repository. These
  commercial features and workflows now reside in the standalone `awake-pro` repository under
  `com.awakekt.awake.pro.*`.

## [0.1.0-dev.11] - 2026-09-07

### Added

- **Engine Showcase Android runner (`samples:engine-showcase:androidApp`).** Added a native Android application
  runner module (`com.android.application`) hosting a hardware-accelerated `VulkanView(this, application)`
  lifecycle surface. Added `com.android.kotlin.multiplatform.library` target to `samples:engine-showcase` and created
  an `Engine Showcase [Android]` IDE run configuration.

- **Automated framework embedding & IDE run configurations.** Modernized `iosApp.xcodeproj` build phases to invoke
  `./gradlew :samples:engine-showcase:embedAndSignAppleFrameworkForXcode`, bundle common assets, and enforce
  active-architecture compilation. Added standardized IDE run configurations for `Engine Showcase [iOS]`,
  `Engine Showcase [Desktop]`, and `Engine Showcase [Wasm]`.

### Changed

- **Collocated `iosApp` under sample directory.** Relocated `iosApp/` to `samples/engine-showcase/iosApp/` matching
  modern KMP Wizard layout conventions and collocating sample-specific platform hosts with their sample sources.

### Fixed

- **iOS `CAMetalLayer` upside-down presentation & retina resolution.** Fixed inverted render orientation in
  `VulkanMetalView` by applying a vertical scaling transform (`CATransform3DMakeScale(1.0, -1.0, 1.0)`) matching
  UIKit view coordinate space, and configured `metalLayer.contentsScale` to render at native retina resolution.

- **iOS Simulator Vulkan image view allocation in MoltenVK.** Attached `VkImageViewUsageCreateInfo` with
  `VK_IMAGE_USAGE_SAMPLED_BIT` to arrayed image views in `Vulkan.kt`, resolving MoltenVK texture array view creation
  failures on iOS Simulator Apple 2 GPU targets.

## [0.1.0-dev.10] - 2026-09-06

### Changed

- **Migrated coordinates, packages, and namespaces to `com.awakekt`.** Updated Maven group to
  `com.awakekt`, moved package root to `com.awakekt.awake`, and transferred repository to
  `awakekt/awake`.

### Added

- **GitHub issue templates.** Added structured YAML forms for bug reports, feature requests, and
  engine tasks under `.github/ISSUE_TEMPLATE/`.

### Fixed

- **Console log column overlap & text bleeding.** Resolved text collisions in `EditorConsolePanel`
  where long subsystem tags (such as `studio.plugins` and `studio.repository`) overflowed the
  hardcoded 72.dp column and painted over log messages. Increased default tag column width to
  120.dp, added bounds clipping (`clipToBounds()`), and added a vertical column divider.

- **Marketplace dialog extension misclassification and post-install UX.** Fixed an issue where newly
  installed extensions were misclassified as built-in engine subsystems (`RealInstalledPluginCard`)
  without controls. The Installed tab now clearly partitions user-installed extensions from engine
  core subsystems, surfacing full management controls (`Enable`/`Disable`, `Details`, `Uninstall`)
  for extensions, correctly counting installed extensions in the tab badge, and resetting import
  form states cleanly.

### Added

- **Resizable console tag column.** Added interactive horizontal column resizing in
  `EditorConsolePanel`. Users can drag the column divider handle in the header or table rows with
  `PointerCursor.ResizeHorizontal` to smoothly widen or narrow the tag column between 50.dp and
  320.dp.

- **Studio execution & transaction logging.** Connected all Studio state intents, plugin lifecycle
  events, repository mutations, and file operations to Awake's `LogRingBuffer`, surfacing a
  complete, frame-indexed audit trail in the bottom Console dock tab.

- **Floating toast notifications (`ShadcnToaster`).** Wired `ShadcnToastState` and `ShadcnToaster`
  into Studio root, displaying non-modal, transient bottom-right toasts on scene save, project
  folder open, asset import, and extension lifecycle changes.

- **Dynamic project directory scanning (`StudioFileOps`).** Added multiplatform `StudioFileOps`
  contract and desktop file walker to scan opened project directories, populating project assets
  dynamically into the Studio Files dock tab.

- **Real scene serialization on save.** Connected "Save Scene" and "Save Scene As..." in the Studio
  top bar to live `SceneLoader.fromWorld(world)` and `SceneLoader.encode(document)`, serializing and
  writing the scene document directly to disk.

- **Extension manifest validation.** Added schema validation for imported plugin manifests (`id`
  format, `version` semver, non-blank `name`), logging validation issues and displaying inline
  errors.

- **Directory selection and file save dialog support (`EditorFileChooser`).** Added `openDirectory`
  and `saveFile` APIs to multiplatform `EditorFileChooser`, backed on desktop by out-of-process
  native platform dialogs (`osascript` on macOS, `zenity` on Linux, and PowerShell/.NET
  `FolderBrowserDialog`/`SaveFileDialog` on Windows) with automatic fallback to AWT `FileDialog`.
  Wired into Studio toolbar as "Open Project Folder..." and "Save Scene As...".

- **Studio extension plugin enable/disable lifecycle.** Added `isEnabled` flag,
  `PluginLifecycleListener`, and `setEnabled(id, enabled)` to `StudioPluginRepository` and
  `DefaultStudioPluginRepository`. Studio now persists disabled plugin state across sessions and
  dynamically registers or tears down dock tabs and engine systems without requiring full
  uninstallation. Added Enable/Disable toggles to `StudioMarketplaceDialog`.

- **Dependency injection migration for Studio dialogs.** Migrated `StudioSettingsDialog` and
  `StudioLicenseDialog` to ambient DI (`rememberResolveOrNull<StudioThemeState>()` and
  `rememberResolveOrNull<AwakeLicenseRegistry>()`), registering singletons in `StudioDi.kt` and
  refactoring `StudioLicenseDialog` to an immutable `rememberReducerStore`.

### Changed

- **`StudioStore` refactored to `ReducerStore`.** Migrated `StudioStore` to delegate to Awake's
  canonical `reducerStore`, adding pure intents `StartPlay`, `StopPlay`, and `ReloadFixture` while
  preserving synchronous effect draining for frame-loop fidelity.

## [0.1.0-dev.9] - 2026-09-05

### Added

- **Native file chooser abstraction (`EditorFileChooser`).** Added multiplatform file chooser
  contracts to `:awake:editor:core` with an AWT-based native desktop implementation and platform
  fallbacks, wired into the Studio top bar (`File -> Open Scene...`, `File -> Import Asset...`)
  and the Marketplace import dialog.

- **Marketplace import redesign and JSON viewer.** Overhauled the Marketplace dialog with dedicated
  *Package* and *Bundle* tabs, native filesystem browsing, and read-only manifest JSON inspection.

- **Two-way `SceneComponentBinding` decouples scene export from hardcoded domain types.**
  Previously, `SceneLoader.fromWorld` hardcoded manual checks for each known component type,
  forcing all domain components to be compiled directly into the scene runtime.
  `SceneComponentBinding<C, S>`
  now defines a pluggable export and resolution contract on `SceneComponentRegistry`. Features and
  plugins
  can register custom bindings that export live ECS components into persistent scene records and
  reattach
  them during instantiation.

- **`snake_case` serialized component names.** All `@SerialName` discriminators (`mesh_renderer`,
  `spin_control`, `pbr_material`, `prefab_link`) and property names (`cull_mode`, `prefab_guid`,
  `is_root`) now use idiomatic `snake_case`. A lightweight pre-decode pass in `SceneLoader` and
  `@JsonNames` properties preserve 100% backward compatibility for existing `.scene.json` files.

- **Independent `awake:navigation`, `awake:ai`, and `awake:ai:behavior` modules.** Pathfinding
  (`awake:navigation`), behavior primitives (`awake:ai`), and starter NPC behaviors
  (`awake:ai:behavior`) are promoted from `awake:scene:ai` into standalone first-class modules,
  allowing games to use navigation and decision trees independently without pulling in scene
  rendering or UI runtimes.

### Changed

- **Modernized Studio app bootstrap & theme.** Migrated `StudioApp` to the canonical `app` and `ui`
  DSLs,
  set the default theme base to Zinc, and replaced deprecated `shadcnSurface` containers across the
  editor dock, toolbar, and viewport chrome with scoped `ShadcnCard` and foundation primitives.

- **Scene inspector card container layout.** Enclosed inspector component properties in card
  containers
  with consistent padding and hierarchical layout.

### Fixed

- **`BasicTextField` text bleed in single-line inputs.** Fixed overlapping text rendering in
  single-line
  dialog inputs by enforcing line-height bounds and layout clipping.

- **Every showcase camera glided down through its own scene on activation.** `EngineShowcaseLoader`
  derives a rig's yaw and pitch from the authored eye, and `CameraSystem` places the eye *behind*
  the pivot — so the vector from centre to eye is the negation of the forward vector, and both
  angles pick up a sign from that. The hand-written derivation had both the wrong way round, aiming
  each camera at the mirror image of its shot: for the heightfield showcase, `(5, 10, 10)` became
  `(-5, -9, 10)`, below the terrain. It did not look like a mirrored view because the orbit mode
  eases the eye toward where the rig says it belongs, so what a viewer saw was the camera sliding
  smoothly downward over about a second. The inverse now lives beside the forward as
  `CameraRig.aimAt`, round-tripped against `CameraSystem` itself rather than against the algebra.

- **A terrain mesh and its heightfield collider were cut on opposite diagonals.** Each grid quad is
  drawn as two triangles, and which diagonal splits it decides the surface *inside* that quad.
  `gridTriangleIndices` cut on the anti-diagonal while Jolt's heightfield takes its diagonal through
  `(x, z)`–`(x+1, z+1)`, so the ground being drawn and the ground things landed on were two
  different surfaces — up to 0.16 apart on the showcase terrain, which is a box resting visibly
  above or below the slope it stands on. Matching Jolt brings it to 0.003, and both consumers of the
  helper are terrain, so the matching diagonal is the right default rather than a special case.

## [0.1.0-dev.8] - 2026-09-01

### Added

- **The editor has pixel baselines.** It had no visual coverage at all, which the icon-role change
  made concrete: moving the hierarchy's header actions from filled 20px glyphs to 24px outlines
  changed what is on screen and the whole suite stayed green. The console (at every severity) and
  the tool palette (the four transform glyphs) are pinned through the same `assertMatchesBaseline`
  the shadcn corpus uses -- same zero-tolerance compare, same recording workflow, no second tool.
  Repointing one icon role moves 98 pixels while the icon invariant tests stay green, which is the
  class of defect only the pixels can see.

- **The editor's glyphs are named by role and drawn from one tier.** The scene hierarchy drew its
  header actions as filled 20px mini glyphs directly above rows drawn as 24px outlines -- two
  weights adjacent in one panel, which nothing had decided: each icon was picked at its call site
  from whichever tier carried the glyph, and five roles used mini only because their outline
  variants had never been vendored. `EditorIcons` names 30 roles on `Outline24`, so switching the
  editor between outline and filled is editing one file. That is the only variant switching offered
  -- Heroicons' tiers do not carry the same glyphs (19 of 57 exist in both mini and outline), so a
  general `icon(name, variant)` lookup would miss for most of the set at runtime; a role wanting a
  tier the glyph lacks is a compile error instead.

- **Solid bodies can report their contacts.** Only sensors did, and a sensor is the thing you pass
  *through* -- so hit sounds and impact damage had nothing to hang on. `setContactReporting` opts a
  body in, per body: Jolt offers every touching pair in the scene on every step, so reporting them
  all would queue an event per pair per frame for a settled pile of crates that nothing reads.

- **Heroicons are generated from vendored SVGs at build time.** `HeroIcons.kt` was 3,082 lines
  pasted in by hand, with provenance as an assertion rather than a fact: each glyph named an
  upstream source nothing checked, no Heroicons version was recorded anywhere, and the file had been
  hand-edited despite saying not to. The 78 SVGs are now vendored at a pinned **v2.2.0** and the
  build produces the Kotlin. All 78 reproduce byte-identically from that release -- both the proof
  that the pipeline reproduces what shipped, and the answer to the version question that was the
  only unrecoverable part of this and got worse with time. Adding a glyph is copying its SVG in.
  Heroicons' MIT license is retained beside the SVGs.

- **`packedImageVector`, so an icon can be one string instead of forty method calls.** A generated
  icon set is mostly `lineTo`/`cubicTo` statements: 78 Heroicons are 3,082 lines of Kotlin. The same
  geometry as text is 47,331 characters against 111,937 of builder calls. It is deliberately not an
  SVG parser and cannot become one -- no XML, no shape elements, no transforms, no arcs, no relative
  commands -- because codegen already resolved those into cubics and hole nesting, which is what
  keeps decoding cheap enough to do at class init and keeps the icon reference a compile-time
  symbol. Every committed Heroicon is proven to survive the round trip. The generated `HeroIcons.kt`
  still emits builder calls: it lands in `build/`, where its size stops mattering and reproducing
  what shipped byte-for-byte is worth more. `--packed` is one flag away if that changes.

- **A skinned character goes limp: the "Skinned ragdoll" showcase.** CesiumMan collapses wearing his
  own mesh, then is dropped again once he settles. The bodies are shaped from his own bind pose by
  `ragdollFromSkeleton` over twelve of his nineteen joints, and `RagdollSkeleton` writes them back
  into the pose the joint palette is built from. Hands, feet and the lower neck are left undriven
  and follow their parents.

- **A ragdoll can be built from a character's own skeleton.** `ragdollFromSkeleton` shapes one
  capsule per named bone, spanning from that bone to the bone below it, with joints following the
  same hierarchy -- and records the fixed transform between each capsule and its bone.
  That last part is what makes a skinned ragdoll possible at all: a capsule lies *along* a limb and
  a rig's bones point down whatever local axis their exporter chose, so binding a generic ragdoll to
  somebody else's rig shears the mesh. `RagdollSkeleton` applies the offset on the way back out, and
  an unmoved ragdoll now reproduces its skeleton's bind pose exactly.

- **A ragdoll showcase, and the showcase's physics is interpolated.** The engine showcase gained a
  "Ragdoll" entry: an eleven-limb figure collapsing under gravity and dropped again once it settles,
  which is where the joint limits are visible -- a shoulder that folds flat against a back and a
  knee that bends the wrong way are what a ragdoll without them looks like. Separately,
  `ShowcasePhysics.system()` wraps `PhysicsSystem` in a lazy delegate, and `SceneSchedule` decides
  who to interpolate by testing the *registered* system: the wrapper declared plain `System`, so
  the interpolation added alongside it never ran anywhere. `Mat4.setTrs` came with the showcase --
  the in-place form, so a set of instanced transforms rebuilt each frame stops allocating a matrix
  per instance per frame.

- **Physics is drawn between fixed steps instead of snapping between them.** The simulation runs at
  a fixed 60 Hz and a display refreshes whenever it likes, so most frames redrew a pose that had not
  changed and every so often one jumped -- stutter from a perfectly smooth simulation. `alpha` had
  been computed since `FixedTimestepLoop` was written and thrown away by `SceneSchedule`, which took
  no parameter for it. `InterpolatedSystem` is the seam; `PhysicsSystem` implements it and blends
  each body's last two poses. Rotation is blended as a quaternion and only then converted to the
  Euler angles `Transform` stores -- doing it the other way round makes a body spinning past the
  wrap point snap a full turn backwards, once per revolution.

- **A ragdoll can drive a skinned character's bones.** Until now a ragdoll was eleven invisible
  capsules falling next to a character still playing its idle animation -- the simulation was right
  and nothing wore it. `RagdollSkeleton` maps limbs onto bones and converts each limb's world pose
  into the parent-relative form `AnimationPose` stores, so a corpse keeps its own mesh; bones no
  limb is bound to (fingers, face) keep whatever the animation left there. `AnimationPose` gained
  the read/write surface that needs, which is also the seam an IK solver or a procedural head-turn
  would use. `Ragdoll.forEachLimb` now reports every limb rather than only the awake ones.

- **Ball-and-socket joints with real angular limits, so a ragdoll folds like a body.** A ball joint
  used to be a distance constraint pinned nearly to zero length, which held limbs together and
  limited nothing -- a shoulder could fold flat against the back. `BallSocketConstraint` is the real
  thing on all four Jolt bindings: a swing cone and a twist range about an axis, built on six-DOF
  with translations locked, because Jolt's point, cone and swing-twist constraints are all absent
  from JoltC and six-DOF is the only one every binding has. `humanoidRagdoll` now carries anatomical
  limits per joint, and `PhysicsWorld.setAngularVelocity` came with it -- the rotational twin of
  `setLinearVelocity`, and the only way to induce twist and so to test a twist limit at all.

- **The inspector can add a component.** Until now it could show and edit what an entity already
  carried and nothing else, so building an entity meant editing the scene file.
  `SceneComponentFactory`
  is the seam -- the third over the same types, beside the inspector's form and the snapshotter's
  copy, and for the same reason: the editor cannot name `PhysicsBody` or a game's own component, so
  whoever owns the type supplies the constructor call. `Transform` and `SpinControl` come from the
  scene, `PhysicsBody` from its plugin, and the menu offers only what the entity does not already
  have -- `World.add` replaces, so offering a present type is offering to discard what the user
  configured on it. Undoable, like every other edit.

- **`BoxScope.align`, so a Box can anchor each child where it belongs.** A Box could only stack
  every child at one alignment, which is why the scene viewport spent a layout row on its display
  toggles -- and a row across the top of a 3D view is a band of the view that is gone, at the height
  where a horizon and an object's head sit. `BoxWithConstraintsScope` is a `BoxScope` now too, as
  upstream's is, so a responsive layout can anchor per child without nesting another Box.

- **The backend parity harness renders a lit, shadowed scene, not just UI.** `vulkanHeadlessScene`
  and `webGpuHeadlessScene` stand up `lit_shadow` with a real cascaded depth pre-pass, and the new
  scenario draws a ground plane with a quad hovering over it and compares where the shadow lands on
  each backend. This is the case the UI scenarios could not reach: WebGPU sampled the shadow map
  along the wrong axis for as long as the shader existed, Vulkan's rendering of this same scene has
  had coverage the whole time, and nothing compared them. Reintroducing that bug now fails here.

- **One headless harness both backends answer to.** `:awake:engine:render:parity` opens Vulkan and
  WebGPU in a single run, draws the same scenarios through each, writes every capture to
  `build/reports/render-parity/`, and compares the two. Each backend exposes its windowless fixture
  as ordinary API (`vulkanHeadlessUi`, `webGpuHeadlessUi`, both returning `HeadlessRenderSession`)
  instead of hiding it in its own test source set, which is what made "do these draw the same
  thing?" a question with nowhere to live. It found a real divergence on its first run -- see the
  two glyph fixes below. Vulkan is opened first, deliberately: `libwgpu_native` brings its own
  Vulkan loader into the process and an instance created after it loads fails at `vkCreateInstance`.
  Every scenario is enforced. Coverage is compared everywhere and colour only where alpha is full:
  the two targets store colour differently -- Vulkan's offscreen target is UNORM and premultiplied,
  WebGPU's takes its format from the surface, which is sRGB on macOS -- so partial-coverage colour
  is not comparable across them, while the shape is.

- **A file panel with a pluggable viewer, and Studio's Files tab on top of it.**
  `EditorFilePanel` lists the files a host gives it and previews the selected one with whichever
  registered `EditorFileViewer` claims the extension. The editor never reads a file -- the host
  passes bytes, because `readResourceBytes` suspends and on the web it is a `fetch`, so a panel that
  owned loading could not run in a browser. The built-in `PlainTextFileViewer` deliberately does not
  claim `.md`: a built-in that took every text-shaped file would take the extension an add-on exists
  to handle, and the add-on would only win if the host happened to install it first. Studio's Files
  tab ships a Markdown document nothing can draw, so the seam is visible in the running app --
  install a viewer for `md` and the same document renders.

- **Ragdolls.** `Ragdoll` builds jointed limbs above `PhysicsWorld`, and `humanoidRagdoll` gives an
  eleven-limb figure that collapses under gravity and stays in one piece. Not a binding to Jolt's
  own `Ragdoll` — **JoltC exposes none**, so that would work on three targets and throw on the
  fourth; a ragdoll is bodies and constraints, and Jolt's class is convenience over that.
  **A zero-length distance constraint is not a ball joint**, which is what this cost to learn: Jolt
  solves one along the axis between its two points, and when they coincide that axis is undefined,
  so it never converges — eleven limbs still twitching after fifteen seconds. Two centimetres of
  slack makes it solvable and it settles in two. Self-collision was the first suspect and was
  innocent: a non-self-colliding layer changed nothing.
  Ball joints still have no angular limits, so a shoulder folds in ways a body cannot. That wants a
  six-DOF-backed joint, the only type all four bindings share.
- **Physics replays exactly: the same scene, stepped the same way, produces the same numbers.**
  Contact events are normalised low-id-first and sorted before delivery, and every map whose
  iteration feeds teardown order is insertion-ordered — teardown decides which body ids Jolt hands
  out next, which feeds its island ordering and so the simulation itself.
  This is same-build, same-machine reproducibility. Cross-platform is not available: the four
  backends are three different Jolt builds on three architectures.
  What it buys during development: physics tests that assert exact values instead of tolerances,
  bug reports that replay instead of "sometimes", and contact-ordering flakes that cannot happen.
  **The test only has teeth at scale** — with six falling bodies, removing the sort still passed;
  with forty it fails every run. Jolt guarantees deterministic simulation, not the order it invokes
  a contact listener across worker threads.
- **Fixed: buoyancy crashed the process on Android.** Applying it to a body that had settled and
  fallen asleep aborted, because buoyancy adds velocity and a sleeping body has no motion state to
  receive it. Only Android found it: it ships jolt-jni's *debug* artifact, so it asserts where
  desktop's release build runs on quietly — the same way the iOS simulator does, and worth
  remembering as where misuse surfaces first.
  The first fix asked `BodyInterface.isActive` while already holding a write lock on that body,
  which is a recursive lock and crashed a different test instead. It asks the locked body now. That
  is the second time nested body locks have bitten, after iOS's constraint creation.
- **The player can swim.** Walking into the showcase's pool now dampens gravity, slows horizontal
  movement, and turns Space and Ctrl into rise and dive. It needed **no character-controller
  change**: vertical velocity is already the caller's to integrate — the controller's guarantee is
  that it only ever removes motion from what it was handed — so swimming is the caller integrating
  differently while the pool reports the player inside it. `applyBuoyancy` could not do this job,
  because the character's body is kinematic and buoyancy only moves dynamic ones.
  Three ways to get it wrong, each a test: no drift is a swimmer hanging motionless, full gravity is
  a swimmer falling, and a drift stronger than the swim speed is water that cannot be climbed out
  of.
- **Water you can drop something into.** The terrain showcase has a pool: a sensor volume is the
  water, contact events track what is inside it, and the fixed step applies buoyancy to each
  occupant so a box dropped in floats instead of reaching the bottom. That composition is the point
  — physics has no idea where water is, so the sensor answers "who is in it" and the loop answers
  "how often".
  Two things worth knowing. **There can be only one `drainContacts` caller**: it hands over the
  events since the last call and forgets them, so the goal zone and the pool share one loop that
  routes by which sensor was touched. And **a pool whose surface is level with its own bed proves
  nothing** — floating and resting end at the same height — so a placement test asserts the surface
  clears the ground beneath it.
- **A trigger can finally detect the player.** `CharacterConfig(innerBody = true)` gives the
  character controller a kinematic body of its own. Without one it is invisible to physics — it
  moves by sweeping shapes, so Jolt has nothing to report contacts about, and every sensor built for
  pickups and checkpoints was deaf to the one thing it exists for. The showcase's goal zone now
  reacts to the player, not only to crates pushed into it.
  The body is excluded from the controller's own sweeps, which is what `shapeCast`'s `ignore` was
  needed for: a body at the character's own position is nearer than anything else in every sweep it
  makes, so without the exclusion the character stops dead on its first frame. Removing it fails
  three tests.
  **It does not give pushing for free** — the obvious guess, and wrong. The controller refuses to
  move into a crate, so the kinematic body never drives through one and there is no contact to
  solve; shoving stays the caller's job. A test asserts that after claiming the opposite and being
  corrected by the simulation.
- **Control over which bodies are actually being simulated.** `setActive` and `isActive` on all four
  backends. Jolt already sleeps a settled body, so this is control over *when* — the open-world case
  where a world holding thousands of crates should not be simulating thousands of crates.
  **Deactivating is not disabling:** a sleeping body still collides and is woken by what hits it, so
  an open world that sleeps distant scenery does not become scenery the player falls through. Two
  consequences bite from elsewhere in the contract — a sleeping body is not visited by
  `forEachBodyTransform`, and a sensor only detects *active* bodies, so deactivating something
  inside a trigger makes the trigger forget it.
  The distance-based *policy* is deliberately not here: nothing consumes it, and what counts as
  "far" is a game's decision, not the engine's.
- **Hinge and distance constraints, so a world can have doors and ropes.** `HingeConstraint` is
  every door, lid, lever and wheel; `DistanceConstraint` is every rope, chain and grapple. Two of
  Jolt's ten, because two cover the verbs that asked for them.
  **A constraint dies with either body it joins.** Jolt does not detach one when a body is
  destroyed — it crashes on the next step — so `destroyBody` removes them first and `destroy()`
  clears them before freeing bodies.
  Three traps, each caught by a test rather than reasoned about: **two write locks at once trips
  Jolt's lock-ordering assert** (iOS died in `BodyLockInterfaceLocking::LockWrite`; it now takes one
  at a time); **a constraint is ref-counted, so freeing it by hand double-frees** (on wasmJs that
  corrupted the shared heap and showed up as unrelated tests failing later); and **Jolt wants a
  hinge's normal axis and will not derive one**.
- **Buoyancy, so things float.** `PhysicsWorld.applyBuoyancy(handle, surfaceY, Buoyancy, deltaTime)`
  on all four backends. Called every step for every body in the fluid — it is one step's worth of
  push, not a state a body is put into — because physics has no idea where the water is and a
  sensor covering the volume does. That is the composition the contact-event work was for.
  A horizontal surface at a height rather than an arbitrary plane: every water body in a game is
  level. **Dynamic bodies only, and enforced**, because Jolt's own call reaches for motion
  properties a static body lacks and aborts the process rather than returning — the KDoc claimed
  that guard before the code had it, and the test that passes a static body found it as a SIGABRT.
- **Streamed terrain colliders, and rebuilding them when the ground is deformed.**
  `heightFieldCellStreamer` gives every streamed cell a tile of a larger heightfield, and **derives
  the cell size** instead of taking one — the streamer's cell centres and a tile's own extent agree
  only at one value, and a hand-passed mismatch offsets every collider from its terrain uniformly,
  which reads as the whole world being subtly wrong rather than as a mistake.
  `PhysicsCellStreamer.reloadCells` rebuilds a deformed cell, off the frame thread like a load and
  only for cells actually streamed in. `tilesTouchedByEdit` says which cells an edit invalidated —
  **an edit on a tile boundary invalidates both sides**, since neighbours share that sample, and
  rebuilding one leaves a wall exactly where the player just dug.
- **Terrain can be collided with as a grid of tiles, not one body for the whole map.**
  `heightFieldTile` cuts one tile out of a larger sample grid; `heightFieldTileCenter` places its
  body, for a centred authored heightmap or a corner-anchored streamed one.
  **Neighbouring tiles share their edge samples** — tile `k` starts at `k * (samples - 1)` — and
  that off-by-one is the entire difficulty: cut disjointly, the two sides of a seam end at
  different heights, so a character catches on a one-sample wall or drops through a gap, and
  nothing about it looks like a slicing bug. Verified against a real Jolt world on all four
  backends; cutting disjointly fails three of the five tests.
- **iOS can collide with terrain, and no vendored library was forked to do it.** JoltC wraps no
  heightfield at all, so that backend threw for one — the last per-target capability gap, and a
  blocker for anything terrain-shaped. It now builds the field as a triangle mesh: a heightfield
  *is* a grid of triangles, so the binding was missing an optimisation rather than a capability.
  The cost is one float per sample becoming three per vertex plus six indices per cell, which is
  nothing at 9x9 and half a million triangles at 512x512.
- **Vertex buffers are built through `VertexFormat` now, not by counting floats.**
  `InterleavedVertices` writes attributes by name — `put(vertex, VertexSemantic.Normal, x, y, z)` —
  and takes the offset from the format. The format had always known every attribute's offset and
  the stride; nothing used it to *write*, so every producer hand-packed `vertices[cursor++] = ...`
  and had to remember its write order matched the format it declared. When those disagree the mesh
  still loads and still draws, rendering UVs as colours, with nothing pointing at the packing loop.
  `GltfMesh`'s five near-identical interleave functions collapse to two shared helpers — 165 lines
  gone — and the heightmap mesh builder uses it too. **Four of those five had no test at all** while
  the showcase's skinned and glTF-viewer drivers depended on them, so they were pinned by
  characterisation tests first; those caught two things I had wrong, including that joint indices
  are stored as `Float.fromBits` patterns because the GPU reads that slot as `uint4`.
  The clipmap builders follow: their two byte-identical vertex loops become one, and their
  hand-maintained `COLOR_OFFSET = 6` and `STRIDE = 11` are now asked of the format through the new
  `VertexFormat.floatOffsetOf`. Pinned first by a test asserting a clipmap vertex slot by slot,
  which nothing did — the existing ones count vertices and read the colour channel, so a packing
  change kept every count intact and rendered UVs as colours.
- **One definition of grid winding, replacing four copies.** `gridTriangleIndices` in
  `:awake:core:geometry`, used by the heightmap mesh builder, both clipmap ring builders and the
  new physics conversion. Winding is the part worth centralising: wound backwards a surface still
  draws, and rays still hit it from both sides, and only a body falling through it shows the
  difference — so the shared version has the test that asserts the face normal, which none of the
  four copies had.
- **Continuous collision detection, so a bullet cannot cross a wall.** A step moves a body by
  velocity times delta and then looks for contacts where it landed, so at 400 units/s a projectile
  is six metres past a wall before anything is asked about it.
  `PhysicsWorld.setContinuousCollision(handle, enabled)` makes Jolt sweep the body's shape along
  that displacement instead. A setter rather than a `createBody` argument: whether a body needs it
  depends on how fast it is *now*, unlike `sensor`, which is what a body is.
  Off by default — it is a shape cast per step per body. **It protects the body it is set on, not
  the ones it hits:** whichever thing moves fast is the one that needs it.
  The test asserts both directions, because "it stopped" proves nothing if the bullet was never
  fast enough to tunnel; the no-CCD run must tunnel, and does, identically on all four backends.
- **Jolt's asserts are on for the iOS simulator build, off for the device.** With them off, Jolt
  does not check its callers at all — a wrong body type or an unlocked body read is silent
  corruption rather than a stop — and the simulator is where the tests that would catch that run.
  The device build stays off: an assert there stops a player's game over something the simulator
  should have caught.
  Worth knowing before relying on it: **this does not get you the message.** Jolt's default
  `AssertFailed` breakpoints and prints nothing, and its default `Trace` is a stub, so a violation
  is `signal 5: Trace/BPT trap` plus a stack trace rather than text. The frame under
  `JPH::DummyTrace` in the crash report is the site — and `DummyTrace` appearing at all is the tell
  that Jolt formatted a diagnostic and had nowhere to put it. Installing a real handler means
  setting C++ globals that cinterop cannot reach and JoltC does not expose.
- **Android instrumented tests, so all four physics backends are now actually run.** Android was
  the last blind spot and could not be covered by host tests at all: jolt-jni's Android artifact
  ships device ABIs and nothing for a JVM host, so `System.loadLibrary("joltjni")` has nothing to
  load. `connectedAndroidDeviceTest` runs the same `commonTest` sources on a device — 44 tests,
  including the heightfield ones, which had never executed on that binding. `testAndroidHostTest`
  is disabled in this module for the reason above; it would fail every test with
  `UnsatisfiedLinkError`. The four jolt-jni capability tests moved to a `joltJniTest` directory
  shared by desktop and Android, since those two are the same binding.
- **The Jolt backend's tests moved to `commonTest`, and found three more bugs on the way.** 40 of
  them now run on desktop, the iOS simulator and a headless browser instead of desktop alone. What
  the first run turned up, all of it invisible to a compiler:
    - **iOS `raycast` accepted `onlyLayer` and ignored it**, so a camera meant to see only the level
      was stopped by every crate — and it reported sensors as solid.
    - **iOS swept meshes silently**, returning a hit instead of the `PhysicsCapabilityException`
      every other backend throws for a surface with no inside.
    - **wasmJs's body filter compared a pointer to an id.** JoltPhysics.js hands its filter
      callbacks
      Emscripten *pointers*, not values, so `ignore` matched nothing and silently did nothing.
      Four tests stayed in `desktopTest` because they assert jolt-jni *capabilities* the contract
      makes
      optional — heightfields (unimplemented in JoltC) and active-body readback (
      `forEachBodyTransform`
      explicitly permits visiting everything).
- **Fixed: the iOS physics backend aborted on its very first step, and always had.**
  `TempAllocatorImpl` is a linear allocator over a fixed block — overrunning it calls `abort()`
  rather than falling back to malloc — and Jolt sizes its per-step arrays from the *configured*
  maxima, not from the bodies present. So 10 MB was under what a world with one box in it asks for,
  and every `step` killed the process. Raised to 32 MiB.
  It survived four features because nothing ever *ran* that backend: it compiled, and compiling
  proves nothing about a temp allocator. Found by moving one test into `commonTest`, where it runs
  on desktop, iOS and wasmJs instead of desktop alone. `JoltBackendSmokeTest` now guards all three.
- **Casts no longer report sensors, so a trigger volume is not an invisible wall.** Found by
  spiking the assumption rather than trusting it: a sweep at a sensor hit it at fraction 0.17, which
  meant the goal-zone trigger added a commit earlier was a solid obstacle the character bumped into.
  A sensor is not solid, so it is not an answer to "what would block me" -- `shapeCast` and
  `raycast` now skip them, and `overlapShape` is the query that does see them. That is the division:
  casts ask what stops you, overlaps ask what you are inside.
- **Overlap queries, and a sweep that can ignore one body.** `PhysicsWorld.overlapShape` visits
  every body inside a convex volume -- spawn validity, an explosion's victims, a melee arc's
  targets -- which no cast can answer, because a sweep stops at the first thing that would block
  it. A visitor rather than a list, so an explosion does not allocate at the rate the game is
  played. `shapeCast` gains `ignore`, which skips one body *inside* the query: filtering the result
  afterwards cannot substitute, since a closest-hit cast only ever reports the ignored body and
  everything behind it stays invisible.
  The backends split on how, and the reason is worth knowing: **jolt-jni's `BodyFilter` cannot be
  overridden** -- it has a public `shouldCollide` and no callback subclass, and an override is never
  called. Measured, not assumed: a filter rejecting everything left the ray hitting the body anyway.
  So the JVM backends collect every hit and take the nearest other one; iOS builds a real
  `JPC_BodyFilter` and wasmJs uses `IgnoreSingleBodyFilter`.
- **A pickup you can push a box into, in the terrain showcase.** A `goal-zone` post marks a trigger
  volume; boxes shoved into it are collected and removed, body first. The first thing in the
  showcase that reacts to physics having *happened* rather than to physics having moved something --
  nothing here measures a distance to the zone, it waits for Jolt to say a box entered.
  `PhysicsBody`
  gained a `sensor` flag so a scene can author a trigger at all.
  **The player is not what trips it, and cannot be.** `KinematicCharacterController` owns no body --
  it sweeps shapes -- so Jolt has nothing to report contacts for, and giving it an inner body is
  blocked until a sweep can exclude one: `onlyLayer` restricts a query to a single layer and a
  character needs two, and skipping a specific body needs multi-hit queries. Until then a trigger
  fires on the crates, not on the character.
- **Sensors and contact events, so physics can be a gameplay verb.**
  `createBody(..., sensor = true)` builds a body that detects what passes through it instead of
  blocking it, and `PhysicsWorld.drainContacts` hands over the `BEGAN`/`ENDED` pairs once per step.
  Pickups, checkpoints and damage volumes are expressible now; before this, physics could push
  things around but could not tell anyone that something had happened.
  The queue exists because **Jolt calls its contact listener from worker threads, in the middle of
  a step** — acting there would mean mutating a running simulation from a thread that does not own
  it, so the callback only records and the drain replays on the frame thread. Guarded by
  `synchronized` on the JVM backends, a pthread mutex on iOS, and nothing on wasmJs, which has no
  threads. Only sensors report, because Jolt reports every touching pair in the scene on every step
  and forwarding all of it would allocate an event per contact per frame for events nothing reads.
  No contact point, normal or impulse: `ENDED` arrives from a callback that carries none of them.
  `MeshShape` and `HeightFieldShape` are rejected as sensors — both are surfaces with no inside.
- **Snap and transform-space toggles in the scene editor's viewport.** `GizmoSnap` and `GizmoSpace`
  were complete and tested but nothing read them: the editor's only `GizmoFrame` left both at their
  defaults, so it snapped never and dragged in world space always. `EditorState` now carries
  `snapEnabled` and `transformSpace`, and `EditorGizmoOptions` toggles them beside the tool palette.
  Snapping is one flag rather than a step per tool, at one world unit, fifteen degrees and tenths
  of scale.
- **`EditorPlugin` has its first implementation, so the plugin registry is live.** A feature that
  simulates, draws and is editable has to reach `SceneSystemsDsl`, the shader pack's
  `ContentFeatureSource` and `EditorProviders` separately, and a host that forgets one gets a
  feature that runs but cannot be edited. `EditorPluginRegistry.install(plugin)` bundles the editor
  half and rejects a duplicate id or an incompatible API version on the way in. Plugins are linked
  at build time, not loaded at runtime -- Kotlin/Native and wasmJs cannot load code, so a
  marketplace would be a desktop host above this contract. Systems are not on the plugin:
  `SceneSystemsDsl` sits in a module `awake:editor:scene` depends on, so a plugin cannot reach the
  DSL without inverting that edge, and a host installs both for now.
- **`awake:editor:ai` and `awake:editor:render`.** The AI behaviour and rendering inspector fields
  were `when` branches inside `awake:editor:scene` while physics editing was already a plugin. Each
  feature's editor now ships with the feature, and what stays built into the scene editor is
  `Transform` and `SpinControl` -- what every scene has. A new engine feature adds a plugin rather
  than a branch. Both dropped Compose in the move: `SceneFieldScope` describes a form, so an
  inspector no longer knows how a field is drawn.
- **`awake:editor:physics`**, joining `awake:editor:scene` and `awake:scene:physics`. Neither may
  depend on the other -- the editor must not pull in the physics backend, and physics must not
  depend on an editor -- so the plugin that makes `PhysicsBody` inspectable needs a module of its
  own rather than a home inside whichever sample happened to see both.
- **Inspecting something no longer requires this ECS.** `EditorFieldScope` and
  `EditorInspector<T>` moved to `awake:editor`, which does not depend on `awake:ecs`; the ECS
  binding stays in `awake:editor:scene` as `SceneInspectorTarget(World, Entity)` and a
  `SceneComponentInspector` over it. The field vocabulary never named an entity, world or
  component -- it described a form -- but it lived beside the ECS-typed inspector, so an engine
  with a different object model could not reach it. `SceneFieldScope` is now a typealias, so
  existing inspectors compile untouched.
- **`PhysicsBody` is inspectable.** `PhysicsScenePlugin` contributes a motion-type field through
  the inspector seam, which until now had no user outside its own test -- `awake:editor:scene`
  cannot name the type without depending on the physics backend, which is what the seam exists to
  avoid. `shape` stays read-only: editing one means choosing a sealed variant and then its
  parameters, and there is no field for that.
- **Physics runs in a scene for the first time.** `createJoltPhysicsWorld` gives common code a way
  to obtain a world at all -- `JoltPhysicsWorld` is a separate class per target rather than one
  `expect` class, so until now nothing outside the backend could construct one. The
  heightfield-terrain showcase drops four boxes onto the same samples the terrain mesh is built
  from, stepped on a fixed timestep.
- **A capsule, and a shape cast to move it with.** `CapsuleShape` and
  `PhysicsWorld.shapeCast(shape, from, to)` on all four backends. `ShapeCastHit` carries a
  contact normal, which is what collide-and-slide projects along; without it a hit cannot be slid
  against. No rotation parameter, deliberately.
- **A character that walks on the world instead of through it.**
  `KinematicCharacterController` sweeps, slides along whatever stops it, steps up kerbs and
  follows the ground down the far side, and reports what it is standing on. It is Awake's own
  rather than a binding to Jolt's `CharacterVirtual`: collide-and-slide needs exactly one thing
  from a backend, so written once here it behaves identically on all four. Gravity stays the
  caller's -- the controller integrates nothing, which is what makes it predictable. The engine
  showcase drives one with WASD, Space to jump, a camera that follows it and stops at walls, and
  crates it can shove around.
- **Velocity and impulse: `setLinearVelocity`, `getLinearVelocity`, `addImpulse`,
  `moveKinematic`.** Four methods rather than one because each does what the others get wrong --
  an impulse is mass-aware where a velocity write is not, and a kinematic body moved toward a pose
  genuinely has a velocity rather than teleporting, so what stands on a platform rides it.
- **Level geometry can collide.** `MeshShape` gives static geometry a triangle-mesh collider built
  from the same vertex and index arrays the renderer draws, and `ConvexHullShape` gives a moving
  prop a shape that is not a box. Both on all four backends. A mesh is a surface -- no inside, no
  mass -- so it is static only, and its **winding decides which side is solid**: wound the wrong
  way, bodies fall through it while rays still hit it from both sides.
- **Crouching, and refusing to stand where there is no room.** `CharacterConfig.crouchHalfHeight`
  gives a character a shorter capsule; `crouch()` swaps to it with the feet planted, and
  `standUp()` sweeps upward first and returns whether it managed. A caller that ignores the answer
  puts the capsule inside the ceiling, which is the one state a swept character cannot get out of.
  Held on Ctrl in the engine showcase, tried every frame, so the character stands the moment it
  walks back into the open.
- **Moving platforms carry what stands on them.** `KinematicCharacterController` reports
  `groundVelocity` -- how fast the ground underfoot is moving -- which a caller adds to the
  displacement it asks for. Reported rather than applied, for the same reason gravity is: a move
  only ever does what it was asked, so the caller decides whether walking against a lift should
  win. The terrain showcase has a lift beside the mound, driven with `moveKinematic` so Jolt
  derives the velocity to arrive rather than teleporting it.
- **Colliders stream with their cells.** `PhysicsCellStreamer` gives every streamed world cell a
  collider and takes it back when the cell leaves, so an open world's body count follows the view
  distance rather than how far the player has walked. The shape is built off the frame thread and
  the body created on it, mirroring `MeshCellStreamer` -- including its cell-centre convention, so
  a streamed collider lands where the streamed mesh does. `PhysicsBody` gained a `layer`.
- **Colliders can be seen.** `physicsDebugLines(world)` builds world-space wireframes of every
  collider at the pose the simulation has it in, coloured by motion type, and the engine showcase
  has a "Colliders" toggle for them. The collider and the mesh drawn for it are two different
  things, and the bugs that matter live in the gap -- a capsule sunk into terrain, a heightfield
  offset by half a tile, a body whose collider never moved with its transform. All of them read as
  rendering faults until this is on. Heightfields draw as a footprint rather than a sample grid.
- **Collision layers.** `CollisionLayers` gives a world its own matrix -- how many layers, which
  collide, which move -- instead of the two every backend hardcoded, and bodies carry a
  `CollisionLayer`. Queries can be restricted to one layer, which is what stops the showcase
  camera being shoved about by the crates around the player's feet. Broadphase is two trees now,
  static and moving, rather than one. The limit worth knowing: a query takes ONE layer, not a
  mask, because that is all jolt-jni and JoltPhysics.js expose in public API.

### Fixed

- **Bone hierarchies were composed with quaternions multiplied the wrong way round.** `Quat.times`
  is the Hamilton product with its operands swapped, so composing a child under its parent is
  `local * parent` -- not the `parent * local` that reads correctly and that the matrix APIs are
  spelled as. Six places in the ragdoll code had it backwards, which was invisible because their
  tests recomposed with the same swap; it only surfaced against a walker mirroring real playback.
  `QuatCompositionTest` now pins the order against the matrix path a joint palette actually uses.
- **A bone authored as a baked matrix was read as though it had none.** `RagdollSkeleton` took an
  undriven bone's transform from the pose, which holds nothing for such a bone, and
  `ragdollFromSkeleton` took the matrix's rotation but not its translation. A glTF Z-up root is
  exactly this kind of bone, so every bone under one was posed a quarter-turn out.

- **Physics readback values were kept by reference where they had to be copied.**
  `PhysicsWorld.forEachBodyTransform` hands out a position and a rotation that the next body
  overwrites. Positions were copied everywhere; rotations were not, in three places -- so every body
  ended up sharing whichever rotation happened to be visited last. The pose interpolation added
  alongside it was affected: rolling previous from current made both halves the same object, leaving
  nothing to interpolate between. The shared test fake now hands out scratch the way the real
  backends do, which is what would have caught it.

### Changed

- **A stroked path is tessellated once, not once per frame.** Stroking is the most expensive
  tessellation the 2D coalescer runs -- flatten every curve, offset both sides of every contour with
  per-join arc trig, scanline-fill the ring -- and a UI redraws the same icons every frame in the
  same place. The frame ratchet's own scene went 41,016 to 56,184 vertices when the icon set became
  real outlines, and every one of those was being recomputed. `StrokedPathMeshCache` keys on the
  placed path, so a stroked path that moves still misses; normalising to the origin costs a full
  walk of the commands and is not worth it until something that moves strokes every frame.

- **The scene hierarchy's header actions are one button group.** Duplicate, delete and add all
  perform an action, which is shadcn's own rule for choosing `ButtonGroup` over `ToggleGroup`, and
  the reference cites it as well. Joined and at `size-6` they fit a 160dp sidebar, which three
  separate `size-9` buttons did not -- the Row overlaps rather than shrinks, so the title and the
  entity count were being painted over. The count is gone: the tree below shows what matched.

- **The hierarchy's duplicate and delete actions are always in the header, disabled with nothing
  selected.** They were composed only while a selection existed, which reflowed the header under the
  pointer as the selection changed -- and, worse, made a subtree come and go in an engine whose
  `remember` is positional, the exact shape that surfaced once as a `ClassCastException` in an
  unrelated panel. The React reference shows both permanently for the same reason.

- **The scene viewport's controls float over the scene, and move when it is too narrow to hold
  them.** Tools in one corner, display and debug toggles centred on the top edge, gizmo in the
  other -- the anchors the React reference (`tools/shadcn/reference-app`, case `studio-shell`) uses,
  and the reason it gives: a single strip across the top costs the scene its most useful band. Below
  760dp the three top anchors collide, so the toggles stack into the top corner and the tools move
  to the bottom one. Both were measured from the rendered shell rather than chosen.

- **The viewport's display and debug toggles read as two groups, and the inspector's empty state
  fits its column.** The two toggle groups sat eight pixels apart in identical styling, so ten
  unlabelled glyphs read as one strip a user navigates by counting positions; each group now sits on
  its own surface. The inspector showed `shadcnEmpty` -- shadcn's page-scale empty state, `p-12` and
  a `text-lg` title -- centred in a 300dp column, which is two lines of near-heading text floating
  in the middle of the panel; it is one muted line at the top now. The shared component is
  unchanged:
  the parity baselines hold it to the web's dimensions, and the call site is what was wrong.

- **A shader's clip space is handed to it, not remembered by whoever wrote it.**
  `aslShaderSet { clipSpace -> ... }` builds a definition once per backend with that backend's
  `ClipSpace` in scope, and `ndcToUv` in the shader DSL is the one place an NDC coordinate becomes a
  texture coordinate. `ClipSpace` used to govern only matrix construction, so the inverse -- reading
  an image back by screen or light-space position -- was arithmetic each shader author typed from
  memory. Two got it wrong: `depth_fog` was patched with a hand-passed `flipDepthV` boolean, and
  `lit_shadow` then sampled every shadow map mirrored on WebGPU. `litShadowShader` and
  `depthFogShader` both take a `ClipSpace` now and neither does the arithmetic itself.

- **Studio's bottom dock has Console, Assets and Timeline tabs**, composed through the stateless
  `EditorDock` with the selection in Studio's own store. `AwakePluggableWorkbench` is deleted: it
  derived its tabs from data presence, so an empty asset list meant no Assets tab and a user who
  deleted their last asset watched one disappear. The capability panels it wrapped are unchanged
  and now reachable directly. Assets lists the fixture's registered meshes; selecting one does
  nothing until drag-to-viewport exists, and the timeline is empty because the fixture has no
  clips -- both shown rather than hidden, which is the point.
- **Studio moved from `samples/studio` to `apps/studio`.** Its Gradle path is now `:app:studio`,
  so the quickstart is `./gradlew :app:studio:run`. It was never a sample: it is the product the
  README points a new user at, and the only host every editor seam is proven through. `samples/`
  now holds only illustrative code. No Kotlin changed -- the package was already
  `com.awakekt.awake.studio`.
- **Body poses are read back by visitor, and only while they are awake.**
  `PhysicsWorld.syncTransforms()` became `forEachBodyTransform`, which hands out scratch values
  instead of allocating a list plus a vector and a quaternion per body per frame, and on jolt-jni
  and JoltPhysics.js enumerates only the bodies Jolt considers awake -- so a settled scene costs
  almost nothing to read. `syncTransforms()` remains as an extension for tests and tools.

  This changes what a caller may assume: **a body may never be visited at all.** Static bodies are
  never awake and settled ones stop being awake, so neither is reported. Hold the last pose you
  were given -- which a scene's `Transform` already does -- or ask the world where a body is.
- **A body's rotation is a quaternion.** `BodyTransform.rotation` and `createBody` take
  `core.math.Quat` rather than Euler angles, so the solver's own rotation passes straight through
  instead of being converted in four backends. `Transform` still stores Euler, so the conversion
  moved to one place at the ECS boundary rather than disappearing -- this does not fix gimbal
  lock, which lives in `Transform`.
- **`PhysicsBody.motionType` is settable, and changing it rebuilds the body.** It was a `val`, and
  `PhysicsSystem` created a body once and never rebuilt one, so a hypothetical edit would have left
  the component saying `STATIC` while the simulation kept a dynamic body falling. The system now
  tracks what each live body was built with and destroys the old one on a mismatch. A rebuild
  rather than a mutation, because the backend port has no `setMotionType`; the body's velocity does
  not survive it.

### Fixed

- **Shadows compare in hardware, and the last of the acne is gone.** `lit_shadow` now samples its
  cascades through a linear-filtering comparison sampler (`textureSampleCompareLevel`, new to the
  shader DSL alongside `sampler_comparison`; `compareEnable`/`compareOp` new to the Vulkan sampler
  binding), so each PCF tap blends four comparison *results* instead of flipping on one near-tie
  depth -- the shadow edge is a smooth penumbra instead of a three-texel dither. The residual
  waffle on tilted faces turned out to be the map polygon's own slope, which no receiver-side
  `nDotL` estimate can see, so the cascade depth pass now applies the rasterizer's per-polygon
  depth bias at the source. Together they take the studio cube's worst yaw from 24 (Vulkan) and
  32 (WebGPU) self-shadowed pixels to 1 and 0, while the receiver bias constants *shrink*
  (2.5/3 -> 1.5/2 texels, normal offset 1.5 -> 1), so resting casters hold their shadows tighter,
  not looser. What the frame looks like is now pinned by `SceneShadowBaselineTest`: per-backend
  pixel goldens over one symmetry period of yaws, zero tolerance, on both backends.

- **Heroicons' outline tier is stroked path data again.** All 32 glyphs were generated before the
  script emitted `path(stroke = ...)`, so each was a *filled stroke centreline* -- the
  silent-garbage
  case the generator's own comment names. Regenerated from the official SVGs. Two of them,
  `userCircle` and `lightBulb`, still rendered as solid shapes afterwards -- a stroke-tessellation
  bug that predated the data, fixed below. `OutlineIconStrokeTest` measures the hole rather than
  leaving it to be noticed on screen.

- **A stroke outline is no longer mistaken for a convex shape.** `isConvex` only compared turn
  signs, and a stroked arc's ring turns one way the whole way round while wrapping about twice: out
  along one side, round the cap, back along the other, cap again. It read as convex,
  `tessellateFill`
  centroid-fanned it, and the fan covered the hole the outline was supposed to leave -- `userCircle`
  and `lightBulb` rendered as solid discs. It now also requires the total turning to be one
  revolution, summed over edge directions with zero-length edges dropped: pairing raw vertex triples
  across such an edge discards the turn at that vertex, enough to push a genuinely convex rounded
  rectangle out of tolerance. Those icons now go through the scanline triangulator, which is what an
  outline costs -- the frame ratchet moves from 41,016 to 56,184 vertices, and the cheaper number
  was
  measuring blobs.

- **A stroked contour that ends where it began is stroked as a loop.** The open-contour path walks
  the outer and inner boundaries the same way round, so under `NonZero` the windings add and the
  hole fills. Found while chasing the icons above; not what was wrong with those two, but wrong.

- **The icon generator emits types that exist.** It still wrote `UiImageVector`/`uiImageVector` and
  `UiStroke`, which went with `ui-core`, so its output no longer compiled against the file it feeds
  -- adding an icon meant hand-editing generated code, which is the one thing the icon rule forbids.

- **The hierarchy's header actions are all one Heroicons tier.** Duplicate came from `Solid24` while
  delete and add came from `Solid20Mini`; the two tiers are drawn for different pixel sizes, so one
  button read heavier than its neighbours. `square2Stack` is generated at 20 now.

- **The console marks warnings and errors with a glyph.** A letter column was standing in for the
  reference's `exclamation-triangle`/`x-circle`, which the icon set did not have. It does now. The
  column is reserved even on lines with no glyph, so a warning appearing above does not shift every
  message's left edge.

- **An inspector section's state belongs to the section, not to its position.** `remember` stores
  its slots on the nearest enclosing node and indexes them by call order, so every component
  section's expanded flag lived in the panel's own slot list -- adding or removing a component
  shifted them all by one, silently swapping which section was open. Each section is now a keyed
  node, which is what makes its state its own. The add-component menu made the same latent bug
  fatal rather than silent: its remembered state landed on a section and was read back as one.
- **A lit face no longer speckles itself as it turns.** The shadow slope bias approximated
  `tan(acos(n))` as `(1 - n)/n`, described as the same shape without a square root. The two differ
  by `sqrt((1 + n)/(1 - n))` -- 2.4x at `n = 0.7`, 4.4x at 0.9 -- and agree only at grazing angles,
  so the cheap form was weakest exactly where a surface faces the light. A rotating cube sweeps its
  lit faces through that band, which is why the studio's cube stippled at some angles and not
  others, and why it looked like a WebGPU fault when both backends measure it identically. The two
  texel counts had been fitted against the wrong slope and were re-swept with it. The parity harness
  gains the scene that can show this at all: its existing one uses a single-sided plane under one
  fixed box, which cannot self-shadow however wrong the bias is.

- **A horizontal `ShadcnButtonGroup` with a separator no longer takes its parent's whole height.**
  The separator is a hairline that fills the cross axis, and the group's `Row` set no height, so it
  read whatever the parent offered: dropped into the scene hierarchy's header it became as tall as
  the panel and pushed every entity row off the bottom of the screen. The vertical orientation
  already guarded this with `IntrinsicSize.Min`; the horizontal one does now too. A
  height-constrained bar -- the only place a separated group was used before -- hides it completely.

- **WebGPU sampled the shadow map upside down, so shadows landed away from what cast them.**
  `lit_shadow` turned a fragment's light-space NDC into a shadow-map UV with one formula for both
  backends. That formula is only right for a Y-down NDC: Vulkan's projection flips Y
  (`ClipSpace.Vulkan.flipY`), WebGPU's does not, so on the web the lookup was mirrored about the
  map's centre. The shader takes the axis as a parameter now -- the same shape `depthFogShader`
  already used for the identical divergence -- and `PackShaderSets.LitShadow` emits one source per
  backend. A test holds the two sources to differing on that line and no other.

- **WebGPU's shadow binding test reads the shader it is meant to check.** It loaded
  `assets/shader/webgpu/lit_shadow.wgsl` from the classpath, and that file stopped existing when the
  packed shaders moved their WGSL inline -- so the test failed on its first line and the binding it
  exists to verify has been unchecked since. It resolves both shaders from `PackShaderSets` now,
  and passes.

- **WebGPU's glyph shader was told what kind of atlas it had, so web text is sharp.** The font-info
  uniform was written as a partial `writeBuffer` at its own offset -- which reached the buffer and
  never the shader, leaving `fontInfo` at zero. The glyph shader read that as "coverage-alpha
  atlas" and sampled an MTSDF atlas's alpha channel as if it were ink, turning every edge into a
  wide linear ramp: the same letter came out about two pixels wider on every side than Vulkan's,
  with no solid interior at all. The pipeline now holds both halves of the uniform block and writes
  it whole from offset zero, the way Vulkan always has.

- **WebGPU scaled UI colour by coverage, so web text stopped rendering as blobs.** The UI blend
  state hardcoded `srcFactor = One` for every pipeline kind, but only the texture pipelines emit
  premultiplied colour -- quads, rounded quads and glyphs emit straight alpha, so a half-covered
  pixel painted at full strength and every antialiased glyph edge came out at full weight. Vulkan
  has always chosen the factor per kind from the same `isPremultiplied` flag this backend already
  carried and never read. Found by the new cross-backend parity harness, not by looking at Studio.

- **The WebGPU backend reports its display scale, so the web UI is no longer half size.**
  `BackendResources.density` was left at its `1f` default, while the canvas is sized in physical
  pixels -- so on any 2x display the whole UI laid out as though one dp were one physical pixel and
  came out at half the size it does on desktop, with distance-field text sampled far below the size
  it was tuned for. Vulkan has always derived the ratio from its window's logical extent; WebGPU now
  asks the platform, which on wasmJs is `devicePixelRatio`. Native desktop WebGPU still reports 1x:
  it never sees the GLFW window the ratio would come from.

- **Delete, undo and duplicate no longer drop components in silence.** `SceneEntitySnapshot` copied
  seven named component types; everything else an entity carried was not captured, so it did not
  come back and nothing reported the loss -- delete an NPC and undo, and it returned without its
  behaviour. `SceneComponentSnapshotter` is the seam a module registers a copy through, capture is
  driven by `World.componentTypes`, and a type with no snapshotter is warned about rather than
  skipped quietly. `PhysicsBody` and the AI behaviours are covered; `PhysicsBody.handle` is
  deliberately not, so a restored entity gets a fresh body instead of a pointer to a destroyed one.
- **The slider's bar tracked its value again**, along with the progress bar's. Both drew through
  `drawWithCache`, which rebuilds on size, density and layout direction only, so a drag changed the
  value while the paint kept the fraction from the frame that built the cache.
- **Terrain collision works on wasmJs.** It was refused outright, so the terrain showcase would
  have thrown in a browser. JoltPhysics.js ships heightfields in full and the case was simply
  unimplemented. iOS genuinely has none -- JoltC exposes no heightfield settings -- and still
  refuses.
- **Android and iOS compile again.** Both were left unbuildable by the floating-origin work:
  Android never got `shiftOrigin` at all, and iOS called a JoltC function it had not imported and
  passed pointers where that binding takes values.
- **The heightfield showcase renders again.** Its follow camera flew out of the scene, taking the
  view with it. `EngineShowcaseLoader` built every rig with `offsetPosition = camera.lens.center`
  -- the same `Vec3f` instance, not a copy -- and `CameraSystem` writes the pivot it computes back
  into `lens.center`. With no target the pivot is the offset and nothing changes, which is why it
  sat there harmlessly; with a target the pivot is `target.position + offsetPosition`, so the
  character's position was added again every frame. Nothing threw and nothing logged, which is
  what made it look like a rendering fault.
- **The third-person camera keeps its distance.** Its collision sweep starts on the character, and
  a sweep that starts in contact reports a fraction of zero -- so anything touching the player
  collapsed the eye onto them and the near plane clipped the world away. There is now a floor on
  how close it may be pulled, and it sweeps static geometry only, so crates rolling past no longer
  shove the view.
- **The character no longer hovers, or stalls against a step it can climb.** Ground was reported
  the moment the probe saw a surface, and since being grounded is what stops a caller accumulating
  gravity, nothing pulled the character the rest of the way down; it stood in the air. And the
  step probe advanced by whatever motion was left, which at walking pace leaves the capsule on its
  own rounded shoulder at the edge, where the sweep reports the edge rather than the top face and
  the step is refused.

- **A lit surface no longer shadows itself where the light grazes it.** A face nearly parallel to
  the light has almost no area in the shadow map, so its texels hold whatever stands above it and
  the face reads as shadowed by itself; no bias fixes that, because the stored depth is a
  different surface. The lookup now steps `texel / nDotL` along the normal, and -- the part that
  actually mattered -- the cascade is selected from the fragment's own position rather than from
  the offset one, so the offset can no longer change which cascade a fragment reads.
- **Turning shadows off no longer darkens the scene.** A primary draw with no cascades was handed
  `mvp + light.directional` -- a block sized for the UNSHADOWED lit shader -- while the pipeline
  was still the shadowed one, so material, camera position and fog read whatever the buffer held.
  A renderer that owns a depth target now always writes the full block, with a cascade set that
  shadows nothing. Measured: the frame's peak brightness went from 104 with shadows off to 144,
  matching shadows on.
- **A headless frame can go through the on-screen path.** `HeadlessSurface` now allocates
  stand-in swapchain images, so `Renderer.draw` -- acquire, record, submit -- runs without a
  display, and `readPresentedPixels` copies the frame it produced back. `renderToTexture` is a
  different recording, and the two have diverged before; this is how they get compared.
- **An app's render plan can be rendered without a window.** `HeadlessSurface` makes
  `VulkanEngine` create its device and swapchain headlessly, so a test can boot an app's OWN plan
  -- its content features, depth passes and pipelines -- instead of a hand-built fixture. Every
  shadow probe until now built its own single-pipeline renderer, which cannot reproduce a scene
  that looks wrong on screen while the probes pass.
- **Cascades can be turned off, not just outlined.** The showcase's "Shadow cascades" toggle drew
  cascade wireframes; there was no way to see the scene WITHOUT cascades, which is the only way to
  see what they buy. `WorldDebugSettings.cascadedShadows` switches the fit back to the single
  fixed box, and the showcase exposes it as its own checkbox.
- **An authored sun points where the scene says it does.** `SceneLight` had no `direction` field,
  and `SceneJson` ignores unknown keys, so every scene that authored one -- the cascaded-shadows
  showcase among them -- was lit from the engine's default angle instead. Nothing failed: the
  light existed and the shadows fell, just not where the file said. Found by making a test load
  the real scene rather than a copy of its numbers.
- **Shadows are fitted to a shadow DISTANCE, not to the camera's far plane.** A 1000m view gave a
  5m-wide scene cascades 329m, 676m and 2338m across -- texels of 16cm to 114cm, on which a 2m box
  is six texels wide and no amount of bias helps. `DEFAULT_SHADOW_DISTANCE` is 100m; a camera that
  sees less than that is unaffected.
- **A cascade slice keeps its camera's projection.** The per-slice `Lens` copied eye, centre and
  field of view but not `projection`/`orthoHalfHeight`, so every slice of an orthographic camera
  was fitted as a perspective cone -- the other half of the frustum fix below.
- **An orthographic camera is culled and shadowed as the box it is.** `Frustum.corners` derived a
  cone from the field of view whatever the lens said, so culling, the spatial index's frustum
  query, the debug overlay and the shadow cascade fit were all wrong together for such a camera:
  a 5m-wide top-down view was fitted with a 480m cascade.
- **A single-box light had no shadow bias at all.** Bias and normal offset are now sized in
  cascade texels, and a cascade set built from matrices alone -- which is what a non-cascaded
  light produces -- reported a texel size of zero, so both came out zero and every lit surface
  self-shadowed. The scale is now read off the matrix instead of defaulted.
- **Shadow bias is measured in texels, not metres.** A texel is the unit the error is actually in:
  the map stores one depth per texel, so a surface is misrepresented by its own slope across it.
  A fixed distance is too much in a near cascade and too little in a far one.
- **Shadows no longer scale over their own lit surfaces.** A metres-valued bias is the right unit
  but the wrong tool for a far cascade, whose texel covers tens of centimetres of slope -- more
  error than any bias small enough to keep the shadow attached. The lookup now steps along the
  surface normal by two texels of whichever cascade it lands in, so the fragment reads its
  neighbour's depth instead of its own. Acne and peter-panning are the two ends of one knob, and
  both are now asserted on the same scene.
- **A heightmap is centred on its own origin.** `generate { cube() }` and `plane()` already were;
  a heightmap put its corner at the origin, so a tile's `Transform.position` sat most of a tile
  from anything drawn -- which LOD distance, culling, origin rebasing and collider placement all
  read. `heightAtWorld`, the mesh builder, the nav bake, Jolt's heightfield offset and
  `MeshCellStreamer`'s cell placement all move together.
- **Shadow bias is a distance in metres, not a number in NDC.** The bias was a constant in
  shadow-map depth, and each cascade maps a different world depth range into 0..1 -- so the same
  constant was a centimetre in the near cascade and half a metre in the far one, which is what
  peter-panned the far one. Cascades now upload their NDC-depth-per-world-unit and the shader
  scales a metres-valued bias by it.

---

## Older Releases

For releases prior to `0.1.0-dev.8` (`v0.1.0-dev.1` through `v0.1.0-dev.7`),
see [CHANGELOG Archive](docs/archive/CHANGELOG-v0.1-archive.md).

[unreleased]: https://github.com/awakekt/awake/compare/v0.1.0-dev.9...HEAD

[0.1.0-dev.9]: https://github.com/awakekt/awake/compare/v0.1.0-dev.8...v0.1.0-dev.9

[0.1.0-dev.8]: https://github.com/awakekt/awake/compare/v0.1.0-dev.7...v0.1.0-dev.8
