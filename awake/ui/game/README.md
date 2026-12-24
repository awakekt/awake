### Awake Game UI Design System (`:awake:ui:game`)

`com.awakekt.awake.ui:game` is Awake's reusable, skinnable, themeable design system for in-game
HUDs, menus, windows, dialogs, inventories, and overlays.

It sits directly on top of the unstyled engine layers:

- `:awake:compose:foundation` — retained layouts, input, scrolling, text fields, `Skin`, and `SurfaceStyle`
- `:awake:compose:game` — unstyled game mechanics (`OverlayWindowHost`, `OverlayWindowPlaceStore`, `WindowSize`, `DragDropState`)
- `:awake:core:color` — `Color` and WCAG `ColorContrast`

#### What it provides

- **Theme & Tokens (`com.awakekt.awake.ui.game.theme`)** — `GamePalette`, WCAG AA-verified built-in `GamePalettes.Dark` and `GamePalettes.Light`, `GameSpace`, `GameRadius`, `GameType`, `GameMetrics`, `GameSkinKeys`, `GameTheme`, and `GameOnTrack`.
- **Skinnable Controls (`com.awakekt.awake.ui.game.components`)** — `GameText`, `Panel`, `Well`, `Divider`, `Button`, `Input`, `Switch`, `Checkbox`, `Radio`, `Slider`, `TabBar`, `Badge`, `BadgeDot`, `EmptyState`, `SettingRow`, and `Pagination`.
- **Responsive Chrome (`com.awakekt.awake.ui.game.chrome`)** — `Window` (draggable, viewport-clamped, place-persisted, auto-fullscreen on compact screens), `Dialog` (modal scrim, Escape dismissal, IME-safe scrollable body), and `ListDetail` (2-pane desktop/tablet to 1-pane phone with back bar).
- **HUD Primitives (`com.awakekt.awake.ui.game.hud`)** — `Gauge` (smooth trailing resource bars), `Slot` (inventory/skill/hotbar slots with cooldown sweep, stack counts, hotkeys, and drag-and-drop), `UnitFrame`, and `TooltipCard`.

Every visual surface honors `:awake:compose:foundation`'s `LocalSkin` using `GameSkinKeys`, so games
can swap between clean vector themes, procedural `SurfaceStyle` themes, and nine-slice bitmap art
packs without rewriting screens.
