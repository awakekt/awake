# UI Ownership

This document is the canonical source for Awake's current reusable UI boundaries.

## Current Module Model

| Module | Owns | Does not own |
|---|---|---|
| `:awake:compose:runtime` | Retained composition, invalidation, and composition lifecycle | Widgets, branded recipes, or sample policy |
| `:awake:compose:ui` | Compose-shaped layout, drawing, modifiers, text, and UI runtime contracts | Shadcn variants or sample-specific compositions |
| `:awake:compose:foundation` | Foundation-shaped layout and neutral controls such as text fields, sliders, selection, and scrolling | Branded colors, variants, or upstream-specific recipes |
| `:awake:compose:game` | Unstyled game UI mechanics: touch sticks/aim, world anchors, drag-and-drop coordination, overlay window hosting/stacking, place persistence, and responsive `WindowSize` | Design-system palettes, themed skins, or branded visual widgets |
| `:awake:ui:material3` | Material 3 color schemes, components, and screen recipes such as `Scaffold` | Shadcn tokens, recipes, or product branding |
| `:awake:ui:shadcn` | Shadcn themes, tokens, variants, and `shadcn*` recipes | Core layout/runtime mechanics |
| `:awake:ui:game` | Skinnable, themeable game UI design system: `GamePalette`, `GameMetrics`, `GameSkinKeys`, controls, responsive windows/dialogs, and HUD primitives built on `LocalSkin` | Game-specific lore, domain rules, or core layout/runtime mechanics |
| `:awake:ui:node-graph-canvas` | The node-graph editing surface: node placement, wires, pan and zoom, and selection and wiring gestures, reported as intents | Graph semantics (`:awake:node-graph` and each graph kind), palettes, inspectors, undo, and design-system styling |
| `:awake:ui:canvas` | The screen-anchored game UI capability: `CanvasElement` and its style/layout/binding types, text and link parsing, and drawing a flat item list through a host-answered `CanvasResolver` | A scene or ECS dependency, the `canvas_element` schema (`:awake:scene:canvas`), and design-system styling |
| `:awake:compose:ui-testing` | Frame composition, semantics, rasterization, and UI verification helpers | Production UI behavior |
| `:samples:*` | Showcase pages, debug shells, and sample-specific adapters | Reusable widgets and design-system policy |

The former immediate-mode UI modules were retired. New code must not use those names or recreate
that layering by default.

## Placement Rules

1. Put reusable layout, drawing, modifier, text, and neutral interaction behavior in the
   appropriate `:awake:compose:*` module.
2. Put APIs that AndroidX Compose exposes from `material3` in `:awake:ui:material3`; keep their
   Material color and layout policy there.
3. Put shadcn visual recipes in `:awake:ui:shadcn`, with a `shadcn*` public name when they
   represent the shadcn surface.
4. Put unstyled game UI mechanics in `:awake:compose:game` and skinnable, themed game UI controls,
   windows, dialogs, and HUD widgets in `:awake:ui:game`.
5. Keep sample/game overlays, inspector composition, and debug wiring in the owning sample or
   game module.
6. Prefer modifiers and styles for size, spacing, border, shape, and focus appearance. Do not
   add widget parameters that duplicate those capabilities.
7. Keep `Dp` and `Sp` in public UI APIs. Convert to pixels only at the rendering boundary.
8. Use `composeFrame` for a single static proof and `composeTestSession` for interaction or
   animation across frames. Use raw runtime objects only when the runtime mechanism itself is
   under test.

## Verification

UI fidelity claims require both semantic/layout evidence and raster evidence where appearance
matters. The active workflow and known limitations are maintained in
[`ui-validation.md`](ui-validation.md); the archived coverage matrix is historical and is not
the current component inventory.
