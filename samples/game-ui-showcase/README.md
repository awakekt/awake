# Game UI Showcase (`:samples:game-ui-showcase`)

Interactive starter sample demonstrating live theming and skinning with [`:awake:ui:game`](../../awake/ui/game/README.md) and `:awake:compose:foundation`'s unified `Skin` (`SurfaceStyle`, `NineSlice`, `Skin.ink`, `BarKey`, and `Skin + Skin` layering).

![Five skins, cooldowns, slot swapping and Party Finder controls](showcase.gif)

## Try it

- Tap a quick slot to see its description and start a two-second cooldown. Drag it onto another slot to swap their positions.
- Use the damage and heal buttons to compare the trailing health gauge across skins.
- Search for a party, page through the listings, then select **Join** or **Apply** to confirm the selected party locally.
- Drag the Party Finder title bar and close the window. **Party** reopens it at its saved position for this session. **Expand** and **Shrink** toggle the width. **Reset** restores the starting layout.
- On small screens, tap the current skin to cycle presets. Use **Party** to open the finder and its close button to return to the HUD.

The controls tab demonstrates local widget state. Its settings do not change the host's audio or renderer.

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
./gradlew :samples:game-ui-showcase:run

# Browser (WasmJs / WebGPU, port 8091)
./gradlew :samples:game-ui-showcase:wasmJsBrowserDevelopmentRun

# Headless interaction, layout and geometry tests
./gradlew :samples:game-ui-showcase:desktopTest
```

## Refresh the preview

Run from the repository root with FFmpeg installed. The capture test writes a sequence of 960 × 560 PNGs. Use an empty output directory to avoid including stale frames.

```bash
./gradlew "-DAWAKE_CAPTURE_SKIN_SHOWCASE_DIR=$PWD/build/game-ui-preview" :samples:game-ui-showcase:desktopTest --rerun
ffmpeg -y -framerate 8 -i build/game-ui-preview/frames/frame-%04d.png \
  -filter_complex "split[a][b];[a]palettegen=reserve_transparent=1[p];[b][p]paletteuse=dither=none:diff_mode=rectangle" \
  -loop 0 samples/game-ui-showcase/showcase.gif
```
