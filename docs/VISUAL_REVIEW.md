# Visual review — emulator captures, 2026-11-22

Parent verification after the review: fresh adb captures now show typed search text, actual Settings, smooth group corners, and an opaque black player stage. The text-input defect was a missing `inner()` call in the field decoration and is covered by a real typing test. Metadata HTML entities are decoded and regression-tested. Player controls now span the stage and center correctly. Current gallery captures replace the earlier images discussed below.

Reviewed the 8 captures in `docs/screenshots/` (Android 15, 1080×2400) against `docs/DESIGN.md`
and the Cupertino dark inset-grouped brief, then applied focused fixes in `ui/`.
No Gradle/emulator runs here; everything below is from screenshots + code reading.

## Verdict

The language is right and consistent: black canvas, graphite groups, hairlines at the label
inset, single blue accent, sheet modals with handle, sentence-case Inter type, no gradients,
glow, pills or Material chrome. Source quality/size/seed metadata in the Sources sheet stays
legible. One component defect undermined all of it and is fixed; two small polish items
applied; the rest of this doc is evidence and follow-ups.

## Fixed

### 1. Group corners rendered notched, with side "ears" (home ok; detail, series, room affected)

Every `WpGroupShape` surface — Overview/Cast groups, room-code group, roster rows, End-room
row, toasts — showed a perpendicular "step" where the background left the straight edge, and
short single-row groups (Host row, End room in `room.png`) showed wing-like ears at the sides.

Root cause (verified by porting the path math to a rasterizer): `ContinuousCornerShape`
sampled an n=5 superellipse uniformly in θ. Two compounding problems:

- The superellipse quarter as mapped (points offset by `1 − cos^k`, `1 − sin^k` from the
  corner center) meets each edge at a **right angle** — the first sample after `(r, 0)` is
  `(52.4, 21.9)` at r=52.5px, a near-vertical chord. That is the notch, at any sampling
  density.
- 14 uniform-θ steps also left 22px flat chords mid-corner.

Fix in `ui/Theme.kt`: each corner is now a single cubic Bézier with control points **on the
edges** (`e = 0.8·r` handle length; 0.5523 would be a circle, 0.8 reads squircle-soft), so
the curve joins both edges tangentially. Simulated at the exact capture geometries (group
1000×300, row 1000×150, r-clamped toast 84×84, 3dp progress bar): bounds respected,
smooth chords everywhere, and the row renders as a clean rounded card instead of the
winged shape. All 12 `WpGroupShape` call sites benefit; API unchanged.

### 2. Trailing hairline after the last row in sheets

`SourceSheet` and the player's track sheet drew a `GroupDivider` after every row, so a
hairline hung below the final row (visible under the last Torrentio entry in `sources.png`).
iOS hairlines sit between rows only. Both lists now use `itemsIndexed` with
`if (index > 0) GroupDivider()`; section-header dividers in the track sheet kept.

### 3. No press feedback on sheet rows

`GroupRow`'s pressed tint (`Wp.Pressed` #2C2C2E) equals the raised sheet background
(`Wp.Raised` #2C2C2E), so tapping a source or track row gave zero visual response.
Added `Wp.PressedRaised` (#3A3A3C) and a `pressedColor` parameter on `GroupRow`;
Sources and track rows use it. Default behavior elsewhere is unchanged.

## Confirmed good in current code (captures predate it)

- **Tab bar bleed** (`home.png` shows poster titles through the icon row): current
  `TabBar` already paints `Wp.Chrome` (#F2000000) plus a hairline. Re-verify on next capture.
- **Giant loading ring** (`player.png` shows a huge ring over Discover): current
  `PlayerScreen` uses the hand-drawn `Spinner(26.dp)` centered on the black stage, and the
  expanded player is now a gated full-screen overlay. Re-verify.

## Needs attention (outside ui/ or parent-owned — not changed)

- **HTML entity in cast**: `series.png`/`detail.png` render "Judith O&apos;Dea". Cast comes
  from `data/AddonProtocol.kt:262` (`raw.stringList("cast")`) with no HTML-entity decoding
  of Cinemeta strings. Needs an unescape at the parse boundary.
- **`settings.png` is not the Settings screen**: it captured the movie detail screen with
  the tab bar visible and Settings highlighted. Either a journey/mislabel issue or an older
  build; the real Settings screen went unreviewed — please recapture.
- **`player.png` caught the pre-expanded state** floating a spinner over Discover; parent's
  landscape/miniplayer work should have superseded this. Recapture the expanded player.
- **Search field text invisible** (`search.png`): results are shown but the field renders
  no query text. Code looks correct (white 17sp `BasicTextField` + "Search" placeholder) —
  verify on the next capture before treating it as a bug.
- **RoomSheet press tint**: its roster/request/End-room rows sit on the raised sheet and
  share issue 3, but those composables are also used on the Together tab, so threading the
  `pressedColor` through is left to the parent (same one-line pattern as SourceSheet).

## Judgment on the brief

- Segmented control, large titles, inset groups, sheet handle, red reserved for destructive
  actions (End room) all match. Blue quality badge in Sources is information, not
  decoration. Meta "1968 · 96 min · IMDb 7.8" reads iOS-native.
- Rail titles are unboxed, posters clipped at the rail edge, touch targets ≥48dp, rows ≥52dp
  — spot-checked against code (`WpMetrics`, `RailSection`, `SeasonPicker`).
- With the corner fix, groups should finally read as Apple's continuous cards; the 0.8
  handle is deliberately a touch softer than a circle, matching the "continuous-looking"
  wording in DESIGN.md.
