# Poster visual review — Discover/Home UI pass

Date: 2026-11-23 · Reviewer: design sub-agent (GLM 5.3 Flash, vision) · Scope: `ui/DiscoverScreen.kt`, `ui/WatchPartyApp.kt` (tab bar layout), `ui/Components.kt` (`SectionTitle`, `PosterCell` layout only), `ui/Theme.kt` (one token). Poster composable, image loading, semantics, and `ImageRequest` untouched. Parent's uncommitted poster-fix edits in `Components.kt` / `DiscoverScreen.kt` / `Icons.kt` preserved verbatim.

## Screenshots inspected

All 8 PNGs in `out/poster-fix/screenshots/`, viewed directly (vision confirmed working — not inferred from logs):

- `posters-trending.png`, `posters-popular-movies.png`, `posters-popular-series.png`, `posters-top-rated-movies.png`, `posters-top-rated-series.png`, `posters-new-movies.png`, `posters-new-series.png`, `posters-scroll-return.png`
- Posters verified decoded in all seven rails; captions present, single-line ellipsis working.
- Note: `posters-scroll-return.png` is pixel-identical to `posters-trending.png` (byte-identical size, same content) — consistent with a successful return-to-top assertion.
- Also inspected a 2× crop of the tab bar region and sampled pixels with PIL to quantify the bleed below.

## Defects found

1. **Tab bar scrim did not render at its committed strength (blocking, parent action).** On every screenshot, poster captions and rail headers bleed through the bar ("Top rated mo…", "New movies", "The Lord of the …", "MobLand"). Pixel sampling puts fully-covered glyph pixels at a flat **152/255** plateau — exactly what a ~40% black scrim (`0x66`) produces over white text. The tree under review already has `TabBar.background(Wp.Chrome)` (`0xF2000000`, 95% black → expected bleed ≈13/255, invisible), unchanged since `49dd214`. The reviewer initially suspected a stale build. Parent verification showed these captures came from the freshly compiled poster build: the new `discover-feed` tag and decoded-artwork semantics had passed its instrumentation checks. The exact compositing cause was not isolated. Parent changed the bar to opaque `Wp.Canvas` and put its bottom container above the feed with `zIndex(1f)`; fresh captures verify the result.
2. **No press feedback on poster cells.** The old pressed state painted behind the opaque poster, so taps gave zero visual response.
3. **Rail rhythm too airy.** Gap between a caption and the next rail header totaled ~20dp of pure padding; headers sat 12dp above their own rail, further than iOS TV-app density.
4. **Poster corners are plain circular-rounded**, while inset groups use continuous Bézier corners — two corner families on one screen, against the "smooth continuous cards" mandate.

## Changes made

- `ui/Theme.kt` — `WpPosterShape` is now `ContinuousCornerShape(12dp)`, same family as `WpGroupShape`. Affects all posters/stills app-wide uniformly. (`WpButtonShape`/`WpSheetShape` untouched; `RoundedCornerShape` import still used.)
- `ui/Components.kt` — `PosterCell` layout only: poster now sits in an aspect-ratio `Box` with a pressed `Wp.Scrim` overlay clipped to the poster shape (iOS touch-dim). Caption text/color/spacing unchanged. `Poster`, its semantics, and `ImageRequest` construction untouched.
- `ui/DiscoverScreen.kt` — `RailSection` rhythm: `top 10 / bottom 4`, title-to-posters 10dp (was symmetric 10/10 + 12). Caption→next-header gap ≈14dp (was ≈20). `HomeSkeleton` mirrors the new rhythm.
- `ui/WatchPartyApp.kt` — tab bar layout only: tab items dim to 40% alpha while pressed (iOS behavior; previously no feedback). `Wp.Chrome` scrim, hairline, 49dp row, icon/label sizes unchanged.

## Deliberately kept

- Caption style (`Micro` 13sp, white `Label`) — matches iOS TV-app rails; changing to secondary gray would fight `docs/DESIGN.md`.
- 116dp poster width — verified 3-up + peek at this width on the emulator.
- `Segmented`, `LargeTitle`, tab label size (12sp vs iOS 10pt — deliberate Inter-scale decision), `Wp.Chrome` alpha.

## Remaining objections

1. **Resolved by parent:** the tab bar now has an opaque background and explicit stacking above the scrolling feed. Tab items also expose selected tab semantics. Final build/captures check that no underlying poster text shows through.
2. `posters-scroll-return` being identical to `trending` proves top-return but not mid-scroll restoration; if the parent wants that asserted, capture a mid-scroll frame before returning.
3. Wide titles truncate with a space before the ellipsis ("The Lord of the …") — cosmetic, inherent to `TextOverflow.Ellipsis`; not worth custom ellipsis handling.

Parent next: compile, rerun poster checks, capture final screenshots from this tree.
