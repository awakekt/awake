# Awake Engine: Agent Guide

Welcome to **Awake Engine**. This repository is the core Kotlin Multiplatform 3D/2D game engine runtime powered by Vulkan, WebGPU, and Compose Multiplatform.

## Three-Layer Architecture Boundary

Awake enforces strict boundaries across three distinct architectural layers:
1. **Layer 1: Awake Core Engine (`awakekt/awake`)** (Apache 2.0): Runtime engine libraries (`:awake:scene`, `:awake:physics`, `:awake:engine:render`, `:awake:ui:shadcn`, `:awake:project`, etc.).
2. **Layer 2: Awake Core Editor (`:awake:editor:contract` in `awakekt/awake`)** (Apache 2.0): Public, vendor-neutral editor contracts, provider extension points, and project plugin metadata published under `com.awakekt.awake.editor:contract`.
3. **Layer 3: Awake Studio Pro (`awakekt/awake-studio`)** (Commercial): Desktop authoring application (`:app:studio`), visual inspectors, collaborative workflows, and the secure runtime loader (`StudioPluginPipeline`).

## No third-party game brands

Never name a specific commercial game, its publisher, or its characters, places, items, or
proprietary file formats anywhere in this repository or its GitHub activity: code, tests,
fixtures, docs, commit messages, branch names, PRs, issues, and review comments. Call a consumer
game "a private consumer pack", describe its formats generically ("a legacy tiled terrain
format"), and use neutral fixture names ("Harbor Town"). Check the diff and any PR or issue text
for such names before committing or posting.

## Visual plans and evidence

Every issue, PR, and milestone must include a concise visual comparison. Show current versus
expected behavior (or current capability versus target), the gap, and testable acceptance
criteria. Use a minimal annotated sketch, diagram, screenshot, graph, or evidence matrix
appropriate to the change; distinguish observed evidence from proposed concepts and omit
decorative detail. No fabricated measurements or render evidence.

For milestones, maintain a linked tracker visualizing capability status, planned work, and
verification. For PRs, link the issue's plan and show the actual change and verification state;
the existing Render Evidence workflow remains authoritative for render comparisons. Follow
`awake-milestone-workflow` in the owning skill bundle for the workflow.

## Skill precedence and technology boundaries

Project-owned `awake-*` skills are authoritative for Awake engine code and the
Awake-owned UI/runtime framework. They take precedence over generic `kmp-*` skills.

- Use `awake-*` for ECS, rendering, physics, engine lifecycle, Awake UI, Awake styling,
  and Awake's Compose-like engine APIs.
- Use `kmp-compose-*` only when the target code has actual Jetpack Compose or Compose
  Multiplatform imports, source sets, or verified Compose dependencies.
- Use `kmp-shadcn-*` only when the target uses verified `Shadcn*` APIs or the real
  shadcn-compose dependency.
- Do not route by naming resemblance alone. An Awake-owned composable or shadcn-like
  component is not automatically Jetpack Compose or shadcn-compose.

When a task spans both systems, route the Awake-owned boundary first and explicitly
identify any generic KMP/Compose follow-up.

## Scene is the wrapper, not the home for features

Awake is a library first. `awake:scene:*` binds features into the ECS scene graph and the scene
document: a scene schema, its binding, the mapping to the feature's types, and the system that runs
the feature over a `World`. The feature itself, an algorithm or behaviour with an API of its own
(a simulation, sampling, culling, a clock), lives in a module outside `awake/scene/` and depends on no
`awake:scene` module; `./gradlew verifyFeatureLayering` enforces it. Before you add to or change
anything under `awake/scene/`, read "What belongs in a scene module" in `awake/scene/README.md` and
activate `awake-framework-boundary`. A feature that still lives in a scene module is separated
first, not extended in place.

A played project needs no display: `awake:project` and `awake:project:runtime` reach no GPU backend
or window module, because the host passes its backends in, and a system that draws checks
`hasRenderer`. `./gradlew verifyHeadlessRuntime` enforces the dependency half.

## Engine and Kotlin Multiplatform skills (plugins)

Awake architecture lives in `docs/*`; agent execution guidance comes from three public plugin bundles
registered in `.claude/settings.json` (`awake-agent-skills`, `awake-game-agent-skills`, and
`kmp-agent-skills`), so Claude Code offers to install them when this repository opens. Studio
repositories add the private `awake-studio-agent-skills` plugin under `studio-*` names; public Awake
must not register or consume that overlay.

| Work | Skill |
|---|---|
| Routing Awake Core maintenance to the right skill or persona | `awake` |
| Render features, pipelines, materials, and `Renderer` contracts | `awake-render-pipeline`, `awake-render-headless-verification` |
| Vulkan and WebGPU backends | `awake-render-vulkan`, `awake-render-webgpu` |
| Physics contracts and Jolt native bridge (`awake:physics:api`, `awake:backend:jolt`) | `awake-physics-jolt` |
| Awake UI layers, shadcn component authoring, icons, parity, and frame cost | `awake-ui-authoring`, `awake-shadcn-recipe-authoring`, `awake-shadcn-parity-workflow`, `awake-ui-icons`, `awake-ui-performance`, `awake-ui-verification` |
| ECS, scenes, features, app lifecycle, and retained Compose-shaped UI | `awake-ecs-authoring`, `awake-ecs-scene-runtime`, `awake-app-composition`, `awake-compose-authoring`, `awake-state-management`, `awake-core-math` |
| Portable features, editor contracts, framework boundaries, provenance, and milestones | `awake-platform-capability-design`, `awake-core-editor`, `awake-framework-boundary`, `awake-copyright-provenance`, `awake-milestone-workflow` |
| KMP module boundaries, Kotlin code quality & Detekt complexity, coroutines/Flow, `expect`/`actual`, JNI, publishing, and CI | `kmp-clean-architecture`, `kmp-code-quality`, `kmp-coroutines-flow-patterns`, `kmp-expect-actual`, `kmp-jni-pro`, `kmp-library-publishing`, `kmp-ci-github-actions` |

To install them without the prompt:

```bash
claude plugin marketplace add awakekt/awake-agent-skills
claude plugin install awake-agent-skills@awake-agent-skills
```

Do the same for `awakekt/awake-game-agent-skills` and `ronjunevaldoz/kmp-agent-skills`. New or changed
skills belong in their owning skills repository (`docs/skill-authoring.md` in `awake-agent-skills`),
never copied into this repository.

Before touching `Renderer.kt`, a render-contract type, or a backend renderer, load
`awake-render-pipeline` and read `docs/reference/render-hardware-interface.md`.

**Pull Request & Release Invariants**:
1. Every PR must be created with `--milestone "<milestone>"` (e.g. `gh pr create --milestone "v0.1.0-beta.1"`). Never create a PR without an assigned milestone.
2. Every `feat:` and `fix:` PR must add a changelog fragment, `changelog/unreleased/<section>/<branch-name>.md` (section: `added`, `changed`, `deprecated`, `removed`, `fixed`, `security`), holding its bullet. Never edit `CHANGELOG.md` directly: `releaseCut` files fragments under the release. CI enforces both.
3. A PR that leaves part of its scope out, or finds work it doesn't do, puts each item on a checklist line in an existing tracker before it merges: the issue it closes or refers to, or its epic. Then it links those lines under `## Follow-ups`. Never leave a free-standing "Not in this PR" list, whose items have no owner and are lost once the PR merges. Prefer a line on a tracker over a new issue per item, and record limits you accept, and won't track, once on the tracker.
4. When a milestone is empty, cut the version it names as a **stable** release, never another `rc`: `-Prelease.channel=stable` for `0.1.0`, then `-Prelease.bump=patch` (fixes only) or `minor` (features or API change). `rc`/`beta` are previews only when asked for. Follow "Cutting a Core release" in `docs/release-process.md` end to end: one owner, tag the squash commit, the Vulkan tag when Vulkan changed, the downstream bumps, and a failed publish is never re-run once it reached an upload step (one whose failed jobs never started may be, once).

Use `feat/*`, `fix/*`, `refactor/*`, or `docs/*` for topic branches. For dependent layers,
create a linear stacked PR chain with each PR targeting the branch immediately below it. Review
bottom-up, then collapse: once every layer is green, squash-merge each PR into the branch below it
from the top down, and squash the bottom PR into `main` once. Follow `docs/release-process.md`
before creating or retargeting stacked PRs.
