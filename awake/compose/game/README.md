# Awake Compose Game (`:awake:compose:game`)

Unstyled game UI mechanics built purely on Compose core (`compose:runtime`, `compose:ui`, `compose:foundation`).

Visual themes, palettes, skins, and styled game components live in sibling module [`:awake:ui:game`](../../ui/game/README.md), following the rule in [docs/reference/ui-ownership.md](../../../docs/reference/ui-ownership.md): `:awake:compose:*` owns neutral engine/mechanics and `:awake:ui:*` owns themed design systems.

## Admission rule

A piece goes in only if all four hold:

1. It is unstyled game UI mechanics built purely on Compose core (no theme palette or visual chrome opinion).
2. It depends on no `awake:scene` module.
3. At least two different games would use it unchanged.
4. Styled/skinned widgets using these mechanics live in `:awake:ui:game` instead.

## Contents

- `TouchStick`, `TouchStickState`: a fixed, floating or dynamic thumb stick.
- `TouchAim`, `TouchAimState`: drag to aim.
- `TouchLook`: the base and knob fills (`ImageFill` or a colour).
- `WorldAnchorLayout`, `Modifier.worldAnchor`: project 3D world positions onto 2D Compose overlays (nameplates, markers).
- `DragDropState`, `Modifier.dragSource`, `Modifier.dropTarget`, `TouchDragScrollArbitrator`: cross-window drag and drop with touch-scroll arbitration.
- `OverlayWindowHost`, `OverlayWindowStack`, `OverlayWindowPlaceStore`, `InMemoryOverlayWindowPlaceStore`: Z-ordered floating/modal window hosting, Escape dismissal, and position persistence.
- `WindowSize`, `WindowSizeClass`, `WindowSizeBox`, `LocalWindowSize`: responsive viewport tiers for compact/medium/expanded screens.
- `StableHudScaleHeight`, `WindowInsets.scaledBy`: soft-keyboard-stable HUD scaling helpers.

The dead zone, response and aim maths is `TouchStickMath` in `awake:core:input`, shared with the canvas controls.

To move a player or fire an action with them, attach `TouchStickInput` / `TouchAimInput` (`awake:project:runtime`) to an entity with the same state; they feed the actions a canvas joystick or aim button feeds. This module depends on no scene module, so the binding lives there.
