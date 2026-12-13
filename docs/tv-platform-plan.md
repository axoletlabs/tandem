# Tandem on TV: platform decision and build plan

Research and plan only. No app code changed. Findings marked ASSUMED are my inference, not a
verified source.

---

## 1. Decision

**Build Android TV first, as the same APK we already ship, with a TV mode inside the existing
Compose UI. Do not build a second app or a second design.**

Order of targets:

1. **Android TV OS 9+ (API 28)**, which covers Google TV boxes and sets, Sony, Philips, TCL,
   Hisense and Xiaomi Android TVs, the Nvidia Shield, and Amazon Fire TV (Fire OS 7 and 8). One
   artifact, one signer, one update feed.
2. **Fire TV** in the same build. It is the same Android app; only listing and review differ.
   Ship by sideload first, then decide on the Amazon Appstore.
3. **Samsung Tizen and LG webOS** only after a Tandem LAN streaming server exists, because these
   platforms cannot run the torrent engine at all. They are a web client and a second UI, so they
   come later or never.
4. **Apple tvOS: not planned.** It needs a Swift rewrite and has no torrent runtime.

Why Android TV wins, in one line each:

- The torrent engine, the player and the room code already run there unchanged. The APK installs.
- Nothing in the app uses Google Play Services, Firebase, Cast or billing (verified by search of
  the source and dependencies), so Fire TV and AOSP TV boxes are not excluded.
- We distribute signed APKs ourselves and the app self-updates, so there is no store gate, no
  review, and no Play policy problem on day one.
- The Android app already has the landscape and tablet layouts, the six-poster rail with a
  peeking last card, and the left rail that the desktop app calls a sidebar. TV is the same
  layout at a larger scale, not a third one.
- Joining a Together room on TV is a first-class peer: the TV runs its own engine and its own
  decode. On webOS and Tizen a guest cannot join at all without a server elsewhere.

What this plan deliberately does not do: no Cast receiver, no separate TV activity, no fork of the
screens, no web client, no second design language.

---

## 2. Comparison

| | Reuse of this code | Torrent playback on the TV | 4K, HDR, surround | Store and signing | Remote | Effort |
|---|---|---|---|---|---|---|
| **Android TV / Google TV** | Total: same APK, same engine, same player | Yes, as today, engine runs on the box | Device dependent, needs a matrix test | None today (APK + updater); Play optional later | Full D-pad API | Small to medium |
| **Amazon Fire TV** | Total: same APK, Fire OS is an AOSP fork | Yes, same engine | Same matrix, weaker boxes | Amazon Appstore or sideload | D-pad, Alexa search is system-level | Small on top of Android TV |
| **Samsung Tizen** | None: web app (HTML/CSS/JS) or C# .NET TV | No. Needs a server on another device | TV player (AVPlay) handles decode | Samsung TV Seller Office, mandatory signing | D-pad key events in JS | Large: new UI, new runtime, new server mode |
| **LG webOS** | None: web app, packaged .ipk | No. Needs a server on another device | TV player handles decode | LG Seller Lounge, self-checklist, QA | D-pad key events in JS | Large: same as Tizen |
| **Apple tvOS** | None: Swift and SwiftUI | No. No torrent runtime on the platform | AVPlayer, HDR10, Dolby Vision, Atmos | App Store review, Apple Developer Program | Focus engine | Largest: full rewrite, policy risk |

### Android TV

Primary-source facts:

- A TV app is the same app structure as a phone app; the launcher entry is an activity with
  `CATEGORY_LEANBACK_LAUNCHER`, plus `android.software.leanback` and
  `android.hardware.touchscreen` declared `required="false"`, a 320x180 banner and a 160x160
  icon. Google recommends one app that supports both mobile and TV.
  https://developer.android.com/training/tv/start/start
- The quality checklist requires D-pad operation of all function, predictable back behaviour,
  landscape with no letterboxing, no clipped content, minSdk 31 or lower, and 32-bit plus 64-bit
  with 16 KB page sizes from 1 August 2026 (already in force).
  https://developer.android.com/docs/quality-guidelines/tv-app-quality
- Compose is the recommended TV toolkit; `androidx.tv:tv-material` is optional and mixing it with
  `androidx.compose.material3` can produce inconsistent theming, which matters because Tandem has
  its own `Wp` token system and only borrows Material for icons, text and `BasicTextField`.
  https://developer.android.com/training/tv/playback/compose
- Since Compose Foundation 1.7, standard `LazyRow` and `LazyColumn` handle focus-driven scrolling
  by themselves, with `BringIntoViewSpec` when a custom pivot is needed. Tandem ships Compose BOM
  2025.05.01, so it already has this.
  https://developer.android.com/training/tv/playback/compose/lists

Playback: the engine is `libtorrent4j` in process plus a local byte-range HTTP server
(`StandaloneEngine`, `HttpRangeServer`), consumed by Media3 ExoPlayer 1.7.1. It needs no Google
services, no network privileges beyond internet, and no external server. It will run on a TV box
exactly as it runs on a phone.

Codec caveat: ExoPlayer is built here with the platform decoders only (no ffmpeg extension), so
what plays is what the box can decode. H.264 is safe. HEVC Main10, HDR10, AV1, AC3/EAC3 and DTS
vary by device. Android requires HDR10 and HLG10 on devices that do HDR, but not Dolby Vision.
https://developer.android.com/guide/topics/media/media-formats

Distribution today: Tandem is not on Google Play. It publishes signed APKs from
tandem.axolet.com and updates itself after a checksum and signature check (README). That means
the TV build inherits a working distribution and update path with no store gate. A Play listing
would require an AAB, the TV quality tiers, and removal of the self-updater, so treat it as a
separate later track.

### Fire TV

- Fire OS is a fork of AOSP with Android app compatibility. Google-specific services are not
  available. Leanback widgets and the `LEANBACK_LAUNCHER` intent are honoured, `SearchFragment` is
  not.
  https://developer.amazon.com/docs/fire-tv/differences-from-android-tv-development
- Fire TV review wants a 1080p design, readable text at 10 feet, limited text entry, and an
  install under 4 GB (2 GB recommended).
  https://developer.amazon.com/docs/app-testing/test-criteria.html
- Multimedia apps must handle lifecycle, audio focus, MediaSession and decoder release on stop.
  https://developer.amazon.com/docs/fire-tv/multimedia-app-requirements

Tandem uses no Google APIs, so the engineering cost is near zero. Two real differences: Fire TV
boxes are the weakest hardware we would support (2 GB RAM class), and an Amazon listing may be
refused for a torrent client. Stremio itself is not in the Fire TV store; guides tell users to
sideload. ASSUMED: we should plan for sideload-first on Fire TV and treat Amazon review as
upside, not a dependency.

### Samsung Tizen and LG webOS

- Tizen TV apps are web apps with `config.xml`, built in Tizen Studio, signed with an author
  certificate, submitted to the Samsung TV Seller Office.
  https://developer.samsung.com/smarttv/develop/getting-started/quick-start-guide.html
  https://developer.samsung.com/tv-seller-office/checklists-for-distribution/launch-checklist.html
- webOS TV apps are packaged or hosted web apps, built with the webOS CLI or Studio, tested
  through the Developer Mode app, submitted through LG Seller Lounge.
  https://webostv.developer.lge.com/develop/getting-started/developer-workflow
  https://webostv.developer.lge.com/develop/getting-started/web-app-types
- Neither can run Kotlin, Media3 or `libtorrent4j`. The community Stremio client for these
  platforms states the consequence plainly: torrents need a streaming server on another computer,
  and playback uses the TV's own player (AVPlay).
  https://github.com/StremCompat/samsung

So a Tizen or webOS Tandem is a new UI in JavaScript, plus a LAN server mode inside the Android or
desktop app, plus a second design. It fails the hard requirement and buys the two largest TV
brands only after that work. Later, not first.

### Apple tvOS

tvOS apps are Swift and SwiftUI or UIKit with AVKit and AVPlayer, distributed through the App
Store. The platform has no torrent runtime and no path to `libtorrent4j`. A Tandem there is a
full rewrite of the UI, the engine and the room client, and a review risk for the content model.
https://developer.apple.com/tvos/
https://developer.apple.com/design/human-interface-guidelines/designing-for-tvos

### Pattern check: what real TV apps do

Stremio ships a native Android TV app, a Samsung Tizen app (2019+), an LG webOS app (2020+) and an
Apple TV build. Its TV interface is the same layout on LG, Samsung and Android TV, and on the web
platforms the torrent work happens elsewhere.
https://www.stremio.com/downloads
https://stremio.zendesk.com/hc/en-us/articles/360021473791-Smart-TV
https://github.com/StremCompat/webos

That is the pattern this plan follows: one design, and the engine wherever it can run.

---

## 3. Architecture

### 3.1 One app, one activity, one design

Keep the single `:app` module, the single `MainActivity`, and the existing state-driven shell in
`TandemApp` (four tabs plus overlays). No TV activity, no `:tv` module, no product flavour for the
first release.

What gets added:

- `LayoutMode.TV` next to `AUTO`, `PHONE`, `TABLET` in `AppContract`, plus automatic detection
  with `packageManager.hasSystemFeature(FEATURE_LEANBACK)`. Manual override matters: it lets us
  force TV layout on a phone or emulator, which is how most of this gets tested.
- `TandemLayout` gains a `tv` flag and TV token values (section 3.2). Every screen keeps its
  existing composable.
- A manifest pass: `LEANBACK_LAUNCHER` on the existing activity, `android:banner`, and
  `uses-feature` entries for leanback, touchscreen, camera and wifi all `required="false"`, plus
  `android.software.leanback.supports_touch` false.
- A focus layer (section 3.4) and a small number of TV-only composables (keypad, focus ring,
  player scrim). Everything else is reused.

Manifest and behaviour adjustments that follow from TV rules:

- Turn off picture in picture when leanback is present. TV quality rules gate PiP on explicit
  user action, no controls inside PiP, and no auto-enter; the app currently enables auto-enter.
- Keep the self-updater. It is fine for an APK we sign and host. Put it behind a build flag so a
  future Play build can omit `REQUEST_INSTALL_PACKAGES` and `UpdateManager`.
- Keep `minSdk` at 26 for phones. `libtorrent4j` 2.1.0-39 documents a minimum of API 28, so the
  two ARM artifacts must be checked for API 26 linkage before we promise Android 8 phones; a TV
  build can require 28 regardless. See risk R4.
- No leanback library. We do not adopt `tv-material`; we keep `material3` and draw our own focus
  states, for the theming reason above and to keep one design.

### 3.2 The layout is the existing layout, scaled

Google's TV layout guidance: design at 960x540dp, keep 5% margins (48dp left and right, 27dp top
and bottom), use a 12 column grid of 52dp columns and 20dp gutters, fill the screen, and design
assets for 1080p.
https://developer.android.com/design/ui/tv/guides/styles/layouts

Tandem already has the pieces:

- `TandemLayout` with 600dp and 840dp breakpoints and a rail of 72, 84 or 96dp.
- `discoverShelves` which chooses 4 to 8 posters by width and leaves a 0.25 of the next poster
  visible as the scroll cue. At 960dp it picks 6 posters at roughly 134dp with a 24dp gutter,
  which is already the desktop app's rail idea (8 tiles with a 0.28 peek) at TV scale.
- `sheetPlacement` which already moves a sheet to a trailing pane in landscape.

TV mode changes tokens, not structure:

| Token | Phone | Tablet | TV (960x540dp) |
|---|---|---|---|
| Screen gutter | 20dp | 24dp | 48dp (overscan safe) |
| Left rail | 0 | 84 to 96dp | 160dp, labels 18sp |
| Rail title | 22sp | 22sp | 28sp |
| Body | 17sp | 17sp | 20 to 22sp |
| Poster width | 116dp | 134dp | 134 to 150dp |
| Posters per rail | 2.3 | 6 | 6 plus peek |
| Row height | 52dp | 52dp | 64 to 72dp |
| Minimum focus target | 48dp | 48dp | 64dp |

Rules:

- Type never goes below 18sp effective on TV, and no label is smaller than 16sp.
- Elevation and hairlines stay as they are. The design language is the existing Night canvas,
  graphite groups, one blue accent, Inter. TV adds size and focus, not new colours or shapes.
- The desktop's 10-foot proportions map as: 224 to 288px sidebar at 1280 to 1920 becomes a 160dp
  rail at 960dp (16.6% against 15 to 17%), 40px gutter becomes 48dp, eight tiles become six, and
  the clipped last card is kept.
- Poster ratio stays 2:3 on TV, not the desktop's 3:4, because Cinemeta artwork is 2:3 and cropping
  it would break the one-design rule in the other direction.

Overscan and 4K:

- Apply a single `TvSafeInset` padding (48dp horizontal, 27dp vertical) at the shell, and let
  background art bleed past it, per the guidance to fill the screen.
- 1080p Android TV devices normally report a 1920x1080 window at 320dpi, so Compose sees 960x540dp
  and the same layout serves 1080p and 4K. Poster and backdrop decode sizes must be raised for 4K
  (Coil request width) so the art is sharp on a 4K panel. ASSUMED: some boxes report other
  densities; the layout must be tested at 960dp and at 1280dp logical width.

### 3.3 What maps from the desktop app

The desktop layout is the visual reference, and it already agrees with the Android tablet layout:

- Sidebar with icon plus label, search field at the top, sections, account at the bottom.
  On TV the search field leaves the rail and becomes a Search destination, because a text field
  in a rail is the wrong focus target at 10 feet.
- Poster rails with a heading, a horizontal row, and the next card clipped at the right edge as
  the scroll affordance.
- Sheets and overlays instead of nested pages, which on TV become centred or trailing panels with
  a scrim.

Differences that TV forces, all inside the same components: no hover, no drag, no pull, focus ring
instead of cursor, and a key map instead of a pointer.

### 3.4 Focus layer

One new modifier, `Modifier.tvFocus(...)`, used by the existing `Poster`, `PosterCell`, `GroupRow`,
`PrimaryButton`, `TabItem`, source rows, episode rows and player controls:

- Rest: as today. Focused: 2dp accent ring at 2dp offset, 1.04 scale, and a label brightened from
  `SecondaryLabel` to `Label`. Pressed: the existing press scale.
- `focusProperties` for the two awkward seams: content to rail (left) and the last row back up to
  the rail. Compose's default nearest-neighbour search gets most of this right.
- `LazyRow` and `LazyColumn` already scroll the focused item into view on Compose 1.7+; use a
  `BringIntoViewSpec` only where the pivot needs to be 30% from the edge.
- Initial focus per screen: first rail's first card on Discover, the primary action on Detail, the
  play button on Player, the code field on Together join, the first row on Settings.
- Back: close the top overlay, then the screen, then the rail, then exit. No exit confirmation
  dialog, no soft back button: both are explicit TV rules.

### 3.5 What is new, and what is not

New (small, TV-only):

- `TvFocus.kt`: focus modifier, focus ring, focus group helpers.
- `TvKeypad.kt`: a D-pad code entry grid for room codes, plus a small on-screen keyboard fallback.
- `TvPlayerScrim.kt`: the player control layer described in section 4.
- `TvTextEntry.kt`: a wrapper around the system IME with a visible hint, and a "type on your
  phone" path reusing the join link.
- Manifest, banner assets, `LayoutMode.TV`, TV tokens.

Reused unchanged: `AddonRepository`, `AddonStore`, `CatalogSearch`, `LibraryStore`,
`SettingsStore`, `StremioAccount`, `StremioSync`, the whole `engine` package, `sync` package,
`PlaybackService`, `RoomService`, `UpdateManager`, and the screen composables.

Not reusable on TV, and must be hidden or replaced: camera QR scanning (`RoomScannerActivity`),
PiP, haptics, drag gestures (scrubber drag, sheet drag to dismiss), long-press poster menu.

---

## 4. TV UX rules, screen by screen

### Global

- 16:9 only, landscape, no letterboxing.
- Every action reachable with five buttons: up, down, left, right, select. Back and Home come from
  the system.
- One focus ring, everywhere, in the accent colour. If focus is lost, move it to the nearest
  sensible control rather than nowhere.
- No text entry unless unavoidable; when it is, offer a keypad or a phone.
- Nothing auto-plays on launch. A TV in a living room must not start a film because the app
  resumed.

Key map:

| Key | Browse | Player |
|---|---|---|
| D-pad left/right | move focus / scroll rail | seek 10s |
| D-pad up/down | move between rows | show scrim, then move within it |
| Select | open | play/pause, or activate the focused control |
| Back | close overlay, then screen | close scrim, then leave the player |
| Play/Pause | n/a | play/pause |
| FF/RW (if present) | n/a | seek 30s |
| Menu | n/a | open sources and tracks (optional, never required) |

### Sign-in and first run

- Stremio sign-in already works without a password: code plus link, approved on a phone, then
  polled (`LinkSignIn`). On TV show the code large, the URL under it, and a QR for a phone to
  scan. No camera on the TV is needed.
- Name entry: offer the keypad, and default to the Stremio account name when there is one.
- A "skip for now" path must exist, because a TV app that blocks on an account is a bad first
  ten feet.

### Discover

- Left rail: Discover, Search, Together, Settings, matching the four tabs today. The library is a
  rail on Discover plus a sheet, as now.
- Continue watching first, then library, then catalog rails.
- Six posters plus a peek. Rail heading 28sp. No filter chips on the top row; the movie and series
  filter becomes a focusable row above the rails, or moves into Search.
- Loading: skeleton rails, no spinner in the middle of the screen.

### Search

- Enter with Select on the rail item; the field takes focus and opens the system IME (Gboard on
  Google TV supports voice, which satisfies the TV voice-search quality item).
- Results as a grid, not a rail, with a type filter above it.
- Empty state offers recent searches. No query history is sent anywhere.

### Detail

- Hero backdrop bleeding to the edges, title and metadata over it, primary Play or Resume button
  as the initial focus, then sources, then seasons and episodes.
- Season selector as a focusable row; episodes as a vertical list with 64dp rows.
- The cast sheet and the long overview stay, but the "read more" expansion becomes a full sheet
  rather than inline scrolling.

### Sources

- A centred overlay list, not a bottom sheet: each row shows quality, size, seeders and the
  provider label, reusing `SourceSheet` content with a TV row height and a focus ring.
- Sorting and "best" stay as today. Highlight the auto-picked source and keep focus on it.
- While the engine gets metadata, show progress in the row, not a blocking dialog.

### Player

- Picture full screen, one scrim, nothing else.
- Select or Up shows the scrim: title, seek bar with a focused thumb, play/pause, back and forward
  10 seconds, audio and subtitle buttons, next episode, Change source, Watch Together.
- The scrim hides after 5 seconds of no input, and any D-pad move resets the timer.
- Left and right seek without opening the scrim: 10s per press, with an on-screen "10s" puff, the
  same rhythm as the phone's two round buttons.
- Audio and subtitle pickers open as centred panels over a dimmed player, with focus trapped
  inside and Back closing them.
- Buffering: a quiet line with the engine phase, not a full-screen spinner, so a slow torrent
  reads as normal.
- Do not auto-enter PiP. When the user leaves the player on TV, playback stops.

### Together

- Host on TV: create a room, show the six-character code large plus the QR and the join link, and
  run the engine on the TV. Same `WatchRoom`, relay or LAN.
- Join on TV: keypad entry of the code, then the same guest path as the phone. The guest resolves
  its own stream from the host's snapshot (infoHash, trackers, file name), which is exactly what
  the TV can do.
- When the host is local, the TV plays the host's LAN stream through the existing
  `LanStreamProxy`; when the host is remote, the TV downloads its own copy. Both already work.
- Phones as remotes: the request protocol already exists (play, pause, movie asks, resolve,
  kick). Add a "phone remote" surface to the phone's Together screen later: pause, seek, volume,
  and the roster, so the person on the sofa does not need the TV remote.
- Roster and request tray become focusable lists on the TV, with Accept and Decline on the
  focused row.
- The incoming request toast becomes a corner card that can be answered with the D-pad, and it
  must not steal focus from playback.

### Library

- A sheet today. On TV make it a full screen section reachable from the Discover rail and from the
  rail item, with the same "Recently added, Movies, TV shows" grouping as the desktop sidebar.
- A grid of 5 or 6 columns, with the same filter row as Search.

### Settings and add-ons

- Grouped rows, 72dp tall, one column, 720dp max content width and centred.
- The layout setting gains "TV", with the description "Ten-foot layout with D-pad focus".
- Engine choice, room relay, local rooms, subtitles and storage all stay. Long text fields (custom
  engine address, addon URL) use the system IME, and validation errors appear inline under the
  field, not as a toast.
- Add-ons install by URL: support paste from a phone later; for v1 the IME is enough.
- Changelog and update prompt: D-pad answerable, and the update install is a system dialog. Verify
  on device that the package installer is fully D-pad operable; ASSUMED it is on Android TV and
  Fire OS.

### Text entry rules

- Room code: on-screen keypad, 6 cells, alphabet without ambiguous letters, matching
  `CODE_CHARS`.
- Search: system IME, voice where the remote has a microphone. Fire TV's Alexa search is global,
  not in-app, so do not promise in-app voice there.
- Account and addon URLs: system IME, with an option to finish on a phone.

### Performance and latency targets

These are our targets, to be measured, not platform guarantees:

- Cold start to first rail visible: under 2.5s on a Fire TV Stick 4K, under 1.5s on a Shield.
- Focus move to visible ring: within one frame (16.7ms); no focus animation longer than 120ms.
- Rail scroll: 60fps, no jank on poster decode.
- Player start from a warm engine: under 3s to first frame; torrent metadata under 10s with live
  peers.
- Scrim show and hide: under 150ms.
- Memory on a 2GB box: stay under the low-RAM foreground limits in the TV quality checklist.
  https://developer.android.com/training/tv/playback/memory

### Accessibility

- TalkBack on TV reads the focused label; every poster and row already carries a content
  description or text.
- Subtitles keep the existing style editor and add a high-contrast option.
- Focus ring contrast must stay at least 3:1 against the poster behind it; use a 1dp dark outer
  ring under the accent ring so it survives bright artwork.
- Respect "remove animations" and reduced motion in scrim and focus transitions.

---

## 5. Milestones

Sizes are relative, with rough durations for one developer. Estimates are ASSUMED.

### M0 Research and decision (done, S)

This document. Exit: a target, an architecture and a UX rule set Lucky can approve.

### M1 TV shell, manifest and tokens (S, 2 to 3 days)

Manifest leanback entry, banner and icon, `LayoutMode.TV`, TV tokens in `TandemLayout`, safe
insets, PiP off on TV, updater behind a flag.

Exit: the app installs on a TV AVD, appears in the launcher, and shows Discover at 960x540dp with
48dp margins and six posters.

Testable without a TV: all of it, on an Android TV x86_64 AVD, and on a phone with the TV layout
forced.

### M2 Focus system (M, 1 to 2 weeks)

`tvFocus` modifier, focus ring, focus groups, initial focus per screen, back behaviour, rail to
content seams.

Exit: every screen is fully operable with arrow keys and Enter on the emulator, with a visible
ring at all times and no focus traps.

### M3 Browse screens on TV (M, 1 to 2 weeks)

Discover, Search, Detail, Library, Settings and Add-ons at TV metrics with focus. Filter rows,
season and episode lists, skeletons.

Exit: a full browse and open flow with no pointer input.

### M4 Player on TV (M, 1 to 2 weeks)

Key map, scrim, seek puffs, track pickers, buffering line, no PiP, resume behaviour.

Exit: a torrent plays start to finish using only the D-pad, including a seek, an audio switch and
a subtitle switch.

### M5 Together on TV (M, 1 week)

Host with a large code and QR, join with a keypad, roster and requests as focusable lists, corner
request card.

Exit: TV hosts a room and a phone joins, then a phone hosts and the TV joins, both over relay and
over LAN, with sync within 250ms.

### M6 Text entry and sign-in (S, 3 to 4 days)

Keypad, IME wrapper, Stremio code and QR sign-in on TV, name entry, skip path.

Exit: a new TV box gets from install to playing without a phone except to approve the sign-in.

### M7 Performance and device matrix (M, 1 to 2 weeks)

Memory and cache caps for 2GB boxes, decode matrix, 4K art sizing, startup, scroll, engine
tuning, 16 KB check.

Exit: the numbers in section 4 met on the devices in section 6.

### M8 Release (S, 2 to 3 days)

Build flag for TV, update manifest and download page notes, telemetry device class, README and
release notes, a TV screenshot for the site.

Exit: the published APK installs and updates on a Fire TV Stick and a Google TV box.

Total: roughly 6 to 9 weeks of focused work, with the risky parts in M2 and M7.

---

## 6. Testing, hardware, and what must be measured on a real device

Without a TV:

- Android TV AVD (1080p, API 34 or 35) for layout, focus, back stack, and the full torrent engine:
  the x86_64 `libtorrent4j` artifact is already a dependency, so the engine runs in the emulator.
- A phone with the TV layout forced, for fast iteration and screenshots.
- Compose UI tests driving key events, in the style of the existing `androidTest` input and
  journey tests. Add: focus never lost after a screen change, every control reachable, scrim
  answers to left and right, keypad accepts a code.

Hardware needed, in order of value:

1. A Fire TV Stick 4K Max, the weakest realistic target (2GB RAM, Fire OS 8).
2. A Google TV box or a cheap Android TV box (Chromecast with Google TV, Onn 4K, or a Shield if
   budget allows; the Shield is the reference for 4K and audio).
3. A USB HDMI capture card, for screenshots and for latency measurement.
4. A phone with a 240fps camera, or the capture card, to time input to visible response.
5. Ethernet and a second machine for `iperf`, because torrent throughput on Wi-Fi is the number
   users feel.

Measure on device, not in the emulator:

- Decoders: H.264, HEVC 8-bit and 10-bit, AV1 where supported; HDR10 and HLG output; Dolby Vision
  presence per device; AC3, EAC3, DTS and AAC 5.1, with passthrough on and off.
- Memory and storage under a 4K stream with the torrent cache full, against the low-RAM limits.
- Startup and focus latency with the capture card.
- LAN throughput between phone-host and TV-guest, and the relay path for a remote guest.
- The system package installer on TV for the self-update, and the update after a reboot.
- 16 KB page size: `readelf -lW` on the packaged `libtorrent4j.so` for each ABI, plus an install
  on an Android 15 or 16 device that boots 16 KB pages if one can be borrowed.

---

## 7. Risks

**R1 Codec and audio gaps on cheap boxes.** Platform decoders only; a 10-bit HEVC release with DTS
audio may play as video with silence. Mitigation: source ranking that prefers H.264 and AAC when
the device reports limited decoders, an audio passthrough setting, a decode capability check on
first run, and a documented list of what each tested box can do. This is the top user-visible risk.

**R2 Memory and storage on 2GB devices.** `libtorrent4j` native code, a poster cache and a 4K
decoder in the same process. Mitigation: cap the torrent cache, reduce ExoPlayer buffering, keep
Coil's memory cache small on TV, and measure against the TV low-RAM limits before release.

**R3 Focus regressions in shared components.** Focus work touches Poster, GroupRow, buttons and
sheets that phones and tablets also use. Mitigation: TV layouts are additive tokens behind
`LayoutMode.TV`; keep the existing `TandemLayoutTest` and phone/tablet UI tests green; add TV key
tests before touching shared components.

**R4 Native library and minimum SDK.** `libtorrent4j` 2.1.0-39 documents API 28 minimum and is
built with NDK r29. The app declares minSdk 26. Mitigation: verify linkage and 16 KB alignment
before release; if needed, the TV build requires API 28 while phones keep 26. Play's 16 KB rule is
already in force for TV apps, so this must be checked before any Play listing.

**R5 Distribution and store risk.** Sideloading on a TV is awkward (no browser on some sets) and an
Amazon or Play listing may refuse a torrent client. Mitigation: sideload-first with a clear
Downloader guide, an install code that opens the APK from a phone, and store listings treated as
optional upside.

**R6 Scope drift into a third design.** The easy mistake is a "TV theme". Mitigation: the only
allowed differences are the token table in section 3.2 plus the focus layer. Any new screen
component needs a reason that also applies to tablet.

**R7 Room parity.** A TV guest must resolve and play the same source as a phone guest. Mitigation:
test both host directions over relay and LAN before release; the snapshot already carries
infoHash, trackers and file name.

---

## 8. Sources

Android TV and Compose

- Get started with TV apps: https://developer.android.com/training/tv/start/start
- TV app quality tiers and checks: https://developer.android.com/docs/quality-guidelines/tv-app-quality
- TV navigation, back behaviour, focus: https://developer.android.com/training/tv/start/navigation
- TV hardware and feature declarations: https://developer.android.com/training/tv/start/hardware
- Compose for TV: https://developer.android.com/training/tv/playback/compose
- TV lists and focus scrolling: https://developer.android.com/training/tv/playback/compose/lists
- Design for TV, 10-foot UI: https://developer.android.com/design/ui/tv/guides/foundations/design-for-tv
- TV layouts, overscan, grid: https://developer.android.com/design/ui/tv/guides/styles/layouts
- Media formats and HDR requirements: https://developer.android.com/guide/topics/media/media-formats
- Low-RAM limits: https://developer.android.com/training/tv/playback/memory
- 16 KB page sizes: https://developer.android.com/guide/practices/page-sizes

Amazon Fire TV

- Getting started with Fire TV: https://developer.amazon.com/docs/fire-tv/get-started-with-fire-tv
- Differences from Android TV: https://developer.amazon.com/docs/fire-tv/differences-from-android-tv-development
- Multimedia app requirements: https://developer.amazon.com/docs/fire-tv/multimedia-app-requirements
- Appstore test criteria: https://developer.amazon.com/docs/app-testing/test-criteria.html

Samsung Tizen

- Quick start, certificates: https://developer.samsung.com/smarttv/develop/getting-started/quick-start-guide.html
- Launch checklist and packaging: https://developer.samsung.com/tv-seller-office/checklists-for-distribution/launch-checklist.html

LG webOS

- Developer workflow: https://webostv.developer.lge.com/develop/getting-started/developer-workflow
- Web app types: https://webostv.developer.lge.com/develop/getting-started/web-app-types
- Web engine versions: https://webostv.developer.lge.com/develop/specifications/web-api-and-web-engine

Apple tvOS

- tvOS platform: https://developer.apple.com/tvos/
- Designing for tvOS: https://developer.apple.com/design/human-interface-guidelines/designing-for-tvos

Patterns and engine

- Stremio downloads and TV platforms: https://www.stremio.com/downloads
- Stremio Smart TV support: https://stremio.zendesk.com/hc/en-us/articles/360021473791-Smart-TV
- Stremio on LG webOS: https://blog.stremio.com/stremio-is-now-available-on-lg-tvs-for-models-2020
- Community webOS and Tizen client, torrents need a server: https://github.com/StremCompat/samsung
- libtorrent4j releases (API 28, NDK r29): https://github.com/aldenml/libtorrent4j/releases
- libtorrent4j 16 KB builds, explaining the alignment problem: https://github.com/indianpineappl/libtorrent4j-16kb-android

Repository

- `app/src/main/java/com/axolet/tandem/ui/AdaptiveLayout.kt` (`TandemLayout`)
- `app/src/main/java/com/axolet/tandem/ui/DiscoverScreen.kt` (`discoverShelves`)
- `app/src/main/java/com/axolet/tandem/ui/TandemApp.kt` (shell, tabs, overlays)
- `app/src/main/java/com/axolet/tandem/engine/StandaloneEngine.kt`, `HttpRangeServer.kt`
- `app/src/main/java/com/axolet/tandem/sync/RoomProtocol.kt`, `RoomModels.kt`
- `app/src/main/AndroidManifest.xml`, `app/build.gradle.kts`
- `/root/projects/tandem-desktop/src/ui/tokens.css`, `styles.css`, `screens/Discover.tsx`
