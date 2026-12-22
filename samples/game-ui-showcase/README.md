# Game UI Showcase (`:samples:game-ui-showcase`)

Interactive starter sample demonstrating live theming and skinning with [`:awake:ui:game`](../../awake/ui/game/README.md) and `:awake:compose:foundation`'s unified `Skin` (`SurfaceStyle`, `NineSlice`, `Skin.ink`, `BarKey`, and `Skin + Skin` layering).

## What It Demonstrates

The exact same screen (`UnitFrame`, `Gauge` with trailing drain, `Slot` hotbar with cooldown veil, `TooltipCard`, draggable `Window`, compact `TabBar`, `Input`, `Panel`, `Button` variants, `Badge`, `Pagination`, `Switch`, `Checkbox`, `Slider`, `Radio`, and modal `Dialog`) switches live across five starter skins:

1. **Default Dark** — `GamePalettes.Dark` out of the box (no `Skin`).
2. **Default Light** — `GamePalettes.Light` out of the box (WCAG AA + `GameOnTrack` dark gauges).
3. **Bronze & Stone** — procedural `SurfaceStyle` frames, `Skin.ink`, and custom `BarKey` painters.
4. **Tactical Steel** — sharp gunmetal `SurfaceStyle` frames with segmented tick `BarKey` painters.
5. **Retro 9-Slice** — genuine `ImageBitmap` nine-slice sprite sheet (`SliceInsets` + multi-state strips) layered with procedural `Skin.ink` and bar painters via `Skin + Skin`.

## Run

```bash
# Desktop (Vulkan)
./gradlew :samples:game-ui-showcase:runDesktop

# Browser (WasmJs / WebGPU, port 8091)
./gradlew :samples:game-ui-showcase:wasmJsBrowserDevelopmentRun

# Headless verification test
./gradlew :samples:game-ui-showcase:desktopTest
```
