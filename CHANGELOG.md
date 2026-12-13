Tandem 0.1.51
- What's new opens as a compact popup, and every earlier release reads in a scrollable archive with cleaner typography.
- The software update screen is rebuilt: status, download progress and the release notes for the new version, with earlier releases below.
- The long-press menu on a poster opens cleanly: the caption no longer jumps, the title is not clipped, and the first open no longer stalls.
- A release note image that fails to load no longer shifts the banner pager out of place.

Tandem 0.1.50

- Audio tracks have their own button and sheet, so the language you hear is no longer picked from the subtitle list.
- The player lists every audio track the stream reports, with its language, codec and channel layout, including one this phone cannot decode; that missing case is what used to make the audio button disappear.
- The subtitle list names each track's language, marks forced and hearing-impaired tracks, names image-based subtitles the phone cannot draw, lists add-on files by language with the add-on that supplied them, drops duplicate downloads and shows a loading row while they are fetched.
- On narrow screens, and with large text, the track buttons shrink to their icons so the transport bar always fits.

Tandem 0.1.49

- Usage counts now include the phone's type (make, model, Android version, chip family, screen, language, emulator), shown on the private usage page. No identifier of the phone or its owner is sent.
- The usage page is rebuilt: serif figures, a chart you can hover or tap for any day, and a device list.

Tandem 0.1.48

- Settings pages now slide in and back out on phones, and fade between pages in the two-pane tablet view.
- Settings groups are reorganized around Stremio & library, Watching, Browsing, and App & device, with Subtitle appearance directly in Settings.
- Artwork loading status moved out of the Settings list into the Storage sheet.

Tandem 0.1.47

- The anonymous usage ID is now saved the moment it is created, so a phone that is killed during its very first open still counts as one user the next time.

Tandem 0.1.46

- Rooms use one relay address again, tandem.axolet.com/relay, now served from Mumbai. The extra address 0.1.45 used is on its way out; a saved copy of it moves back on its own.
- Tandem now counts anonymous usage so its growth can be followed: daily, weekly and monthly active users, how long people watch, how many watch together, and how many titles are started and finished. It sends a random install ID, when the app opens, watch time, and the start and end of a film or a watch-together session to tandem.axolet.com. Nothing about which title you watch, your name or your account ever leaves the phone, and About Tandem says so.

Tandem 0.1.45

- Watch-together rooms connect through a relay in Mumbai instead of Frankfurt, so play, pause and seek reach everyone with far less delay. A relay address saved by an older build moves to the new one automatically.

Tandem 0.1.44

- Choose Automatic, Phone or Tablet in Settings → Appearance. The layout changes immediately and remembers your choice on this device.
- Tablet and landscape layouts give Discover a sidebar and more room for its poster shelves. Continue watching keeps its poster cards and progress bars. Search fits more results across the screen, and title details can sit beside the artwork.
- Settings groups account, preferences, content and app controls. Wider windows show the Settings index beside the selected page.
- Sheets and forms fit the available window, including landscape and space above the keyboard. The room QR scanner follows the current orientation.

Tandem 0.1.43

- Subtitle appearance is the controls, without templates. Size, typeface, weight, colour, opacity, edge, box and position are the whole list, every choice carries its own mark, and a change applies to the style you are using. The track list marks the subtitle that is actually playing, so only one subtitle is ever ticked.
- In landscape, Tandem's popups open as a side panel on the right instead of rising from the bottom: audio and subtitles, sources, Watch together, addons, storage, About and the Stremio account. The video keeps playing beside the panel, and captions stay in the part of the picture the panel does not cover.
- The landscape subtitle preview is a wider 16:9 frame with larger sample captions, so you can see the style while you change it.

Tandem 0.1.42

- If a future release changes the app's package name or signing key, Tandem now says so before downloading anything. Android cannot install that over the copy on the phone, so the update sheet explains it and opens the download page instead of failing at the end of the download.

Tandem 0.1.41

- About Tandem is tidier: the app mark fills its tile, one Links list holds the website and the source code, and the licence sits in a single entry. The Stremio note stays at the bottom of Settings.
- The licence list now names everything Tandem ships: AndroidX, Compose, Media3, Guava, Kotlin, OkHttp, Okio, Coil, libtorrent4j (MIT), libtorrent (BSD 3-Clause) and ZXing.

Tandem 0.1.40

- Tandem is MIT licensed and will be open sourced; the licence text lives in the repository. About Tandem links to the source code, and its licence section lists the libraries Tandem is built on.
- About Tandem no longer names the creator.

Tandem 0.1.39

- Press and hold an action button, like the trailer, watched and library buttons on a title, and a small hint names it. The same hold works on the player and sheet close buttons.

Tandem 0.1.38

- Settings ends with About Tandem: the build you are running, who makes it, a link to tandem.axolet.com, the licence terms, and the open-source libraries Tandem is built on.

Tandem 0.1.37

- Discover starts faster on older phones: the first screen draws before the account, room and update checks run, saved rails take their places without jumping, and Continue watching is there on the first frame.
- Title details put the year, runtime and rating in one line under the artwork, and the season picker moves into the Episodes header. A title now slides in from the side.
- Back from a title or the player uses the phone's standard gesture instead of the custom preview. Sheets, the poster menu and the trailer keep the finger-following preview.

Tandem 0.1.36

- Sign in to Stremio with a QR code: Tandem shows a code, you approve it on Stremio's own site, and Tandem signs in as soon as Stremio confirms. No Stremio password is typed into Tandem on this path. Email and password, or a pasted sign-in token, stay available.
- The sign-in sheet now says exactly what happens to a password: it goes only to api.strem.io and is never stored.

Tandem 0.1.35

- Links on tandem.imlucky.me no longer open Tandem. The app registers only tandem.axolet.com, the one host that actually serves it.

Tandem 0.1.34

- The room relay now lives at tandem.axolet.com/relay. A relay address saved by an older build moves to the new one automatically, so rooms keep working without retyping anything.
- Settings ends with a line stating that Tandem is not affiliated with, endorsed or sponsored by Stremio. The README says the same and now describes Stremio's role accurately.
- Posters and backdrops are requested with Tandem's own identity. When an artwork host refuses the medium poster, the small one is still retried.

Tandem 0.1.33

- The built-in engine is now the default on a fresh install, so playback works without the Stremio app.
- Playback settings list the built-in engine first, then Stremio on this phone, then the custom server.

Tandem 0.1.32

- Search keeps matching posters visible as you type and moves them smoothly when their rank changes. Search also handles title punctuation and alternate names more reliably.
- Trailers open in a bottom sheet with fullscreen playback. Mark as watched is now in the title action bar and the Discover long-press menu.
- Continue watching shows one card per series and resumes the most recently watched episode. After you close the player, tapping that card again opens details with a Continue button. You’ll also see Continue when you open the same title from Search or Discover.
- On Android 14 and later, predictive Back previews the screen beneath details, the player, menus, and sheets. Release the gesture to go back or cancel it to stay where you are.

Tandem 0.1.31

- Press and hold an unsaved movie you aren’t watching to add it to Watch Later. Saved titles offer Remove from list.
- The Continue watching menu calls its action Remove. It hides the card and keeps your playback position.

Tandem 0.1.30

- Title banners show the artwork and logo. The clapperboard plays the trailer in the banner, and the bookmark fills with a checkmark when a title is saved.
- Genres sit just below the banner. Runtime, release year, IMDb, and watched status are grouped in a Details card.
- Tap the overview or cast preview to open a scrollable sheet. Cast & crew includes every name supplied by the catalog and a full credits link for IMDb titles.

Tandem 0.1.29

- Press and hold a poster on Discover to view details or manage it in your library.
- Continue watching cards can resume playback or be removed from the list on this device. Your resume points and watched marks are kept.
- The selected poster lifts slightly above the feed. Tap outside the compact menu to close it.
- Artwork loads at once instead of after a ten second wait: on some carriers the image host answers over IPv4 while its IPv6 address is unreachable, so Tandem tries the IPv4 address first. Measured on the phone, a screen of grey posters went to filled in under two seconds.
- Playback holds its buffer: the built-in engine reads half a minute of film ahead instead of a few seconds, which removes the long stall a measured film hit at 0:19.
- A slow swarm no longer ends the film: while peers are still sending data the engine keeps waiting for the piece the player needs instead of giving up after 25 seconds, and it stops hurrying peers that cannot answer, so a slow source starts late rather than not at all.
- Films start sooner: while the source list is open the built-in engine now pulls the first few megabytes of the likely source, so the peer ramp-up a measured play spent twenty seconds on happens before you tap.
- The first frame comes sooner on a busy source: the engine now asks the swarm for the few megabytes the player is about to read first, instead of giving every piece in a minute-long window the same priority.
- The player transport is one clean row: previous and next episode are real skip buttons, and the jump steps are 10 seconds each.
- Subtitles moved out of the top bar into the playback row next to the size control, where the rest of the viewing controls live.
- Storage is redesigned: one large total with a cache breakdown bar, quieter Clear controls, and icons for what each cache holds.
- The playback error card sits centred in landscape instead of hugging the left edge.
- Playback no longer fails on a busy local port: if the streaming port is already taken the engine picks a free one instead of stopping the film with "EADDRINUSE".

Tandem 0.1.27

- Title actions use smaller icons and sit directly over the artwork, giving the banner the full top of the screen.

Tandem 0.1.26

- Watch trailers right in the title banner. Switch to landscape fullscreen and return to the same spot.
- Library, watched, and IMDb actions now sit at the top right of the title screen.
- The no-sources pop-up matches Tandem’s other sheets, and retry checks the source providers again.

Tandem 0.1.25

- Discover paints from the catalogues already on the phone and refreshes addon manifests alongside them, so the first row no longer waits for the network.
- The built-in player wakes the moment metadata lands, reads further ahead around seeks, and deletes its temporary video when playback stops.
- Stremio sources start as soon as the torrent or its stats answer, and a known-good engine is not re-checked on every play.
- Playback engine is one choice with a live status row and a single Check action, instead of a test row that looked like a server setting.
- Storage shows free space and what each cache holds; Clear unused files leaves playback and downloads alone.

Tandem 0.1.24

- The source picker opens immediately: release details are parsed once in the background while the title screen loads.
- Comet sources now show the film name, year, size and seeders instead of a blank first line and the raw addon tag.

Tandem 0.1.23

- Cancel, End room, Done, and other panel-closing actions now slide the panel down before dismissing it.
- The download panel is called Tandem update.

Tandem 0.1.22

- End room opens a confirmation sheet with separate End room and Cancel actions.
- In the player, Cancel or Back returns to the same spot in the room panel.

Tandem 0.1.21

- Scan room QR codes in portrait with a square viewfinder, a flashlight control, and a shortcut to enter the code manually.
- Together has clearer invite and copy actions. Hosts now confirm before ending a room for everyone.
- Hover and press highlights have more space around the button labels.

Tandem 0.1.20

- The Software update sheet shows the Tandem icon, version, and a readable list of release notes.
- Download, progress, and Install stay in the same place while you scroll the notes.

Tandem 0.1.19

- Together now puts hosting and joining front and center, with dedicated rows for invite links and QR scanning.
- Active rooms give the invite code more room, with clearer sharing controls, a tidier roster, and no duplicate controls sheet when you host or join from Together.
- QR invites open in a dedicated sheet view with the room code and a copy-link action.
- Removed Your Shelf from Together. The shelf is still available from Discover.

Tandem 0.1.18

- Templates are a segmented row now: the same four-slot control the Font and Weight rows use, so the presets read as part of the sheet instead of floating pills.
- The sheet climbs a little higher, near 90% of the screen, so more controls are reachable before you scroll.
- Updates get their own sheet. Tapping an update notice opens it straight to what is new and a Download button, with progress and an Install step; the Settings update row opens the same sheet when an update is available.

Tandem 0.1.17

- Subtitle appearance is one list again. The Text, Background and Position tabs are gone; the preview holds still at the top and everything you can change scrolls beneath it in the order you tune it: templates, size, typeface, weight, color, opacity, edge, box, placement and the override.
- The sheet sits at the height 0.1.15 had, about 86% of the screen, handle and scrim intact, and the last row clears the gesture bar.
- Four templates and only four: Default, Cinema, High contrast and Minimal, all on one line, sized so no label is cut and the row never scrolls sideways. Bar stays where it belongs, as a box style.

Tandem 0.1.16

- Subtitle appearance is a real sheet now: it stops well short of the top of the screen, the preview holds still while only the controls scroll under it, the rows fade at both edges instead of cutting, and the last row clears the gesture bar.
- One selection style across the whole sheet. The Text, Background and Position tabs, the font, weight, edge, anchor and alignment rows, and the presets all select in the same blue with a white label, on the same track height and corners.
- The preview is a scene, not a swatch: a dusk sky, a soft moon and two ridges behind the dialogue, and it answers the tab you are on. Position draws the margin line, Background draws the box you would get.
- Presets follow what players do. Text stays fully opaque and readability comes from the edge: Default is white with a soft shadow, Cinema is serif ivory at full strength, High contrast is bold white with a thick black outline, Minimal is regular white with a faint shadow, and Theater bar keeps its strip.
- Colors are seven even swatches with a selection ring that reads on every one of them, yellow included.

Tandem 0.1.15

- The popup language is back. The library and subtitle customization are bottom sheets again, with the handle, the rounded top corners and the scrim the account and add-on sheets use, over whatever screen you opened them from.
- The library now opens from Together too, and it is one tall sheet: shelf, source banner and filters scroll inside it, so the header, the filter row and the posters cannot land on top of each other.
- Subtitle appearance is a sheet in Settings again, and it still opens inside the player without leaving the film.

Tandem 0.1.14

- The library page is its own screen again. It used to be drawn straight over the tab behind it, so the title, the filter row and the shelf landed on top of each other; now it has an opaque background, the grid owns the only scroll, and leaving the tab closes it.
- Updates live in Settings. Opening Settings checks on its own and the group says where things stand: up to date, what's new, download progress, and the install step. Home shows one quiet line when a build is ready, and it leaves after a few seconds; a tap takes you to Settings.
- Add-ons mirror the account in both directions. An add-on removed in any Stremio app now leaves this phone at the next sync, while one installed here and not yet uploaded stays put.
- The name step in Together can be closed. It covers Together alone, comes back when you actually start a room, and a join link keeps its code so joining is still one tap.

Tandem 0.1.13

- The library has a home of its own: keep it on this phone, or use the Stremio account you are signed in to. Switching to the account merges what this phone recorded and then keeps every Stremio app in step; switching back stops syncing and leaves the copy in place.
- The full library page filters by films, series or watched, sorts by recency or title, and removes a title with a long press. Discover's library rail now opens it.
- The account sheet shows the avatar and sync state instead of a bare spinner, and says what each sync actually did.
- Add-ons are managed properly: a detail page for every add-on, a reorder mode with arrows, and a community list with search and film/series filters.

Tandem 0.1.12

- The old names are gone for good: only tandem.axolet.com links and the tandem:// scheme are understood now, so links or codes shared under the earlier names no longer open anything.

Tandem 0.1.11

- The release signing key moved out of the repository and into CI secrets. Builds from this one on are signed with the new key, which Android treats as a different publisher: update the app one last time by hand from tandem.axolet.com, and everything after that updates normally again.

Tandem 0.1.10

- A new launcher icon: two play marks, interlocked - a tandem of two. It ships as a full adaptive icon with a themed-icon layer, and the playback notification carries the mark's silhouette.

Tandem 0.1.9

- The app is Tandem now: one name for two people watching together. The package is com.axolet.tandem and links live on tandem.axolet.com. A package change installs as a new app, so grab this build once from tandem.axolet.com and remove the old icon; the Stremio sign-in and settings start fresh, and links shared under the old cinepair addresses still open.

Cinepair 0.1.8

- A new mark: one eye, two pupils. Two of you, watching one film - that is the whole app in a single shape. Drawn fresh for the launcher at every size, adaptive and themed-icon ready as before.

Cinepair 0.1.7

- Rounded subtitle backgrounds now look unmistakably rounded, with a slightly lighter dusk foreground in the live preview so dark background pills read clearly right away.
- Modal sheets stay clear of the status bar with breathing room above the handle, instead of rising underneath the clock and battery icons.

Cinepair 0.1.6

- New app icon: one pair of play buttons, Cinepair blue and white on black. It follows the adaptive icon shape on every launcher, fills the themed-icon mode, and the playback notification now carries a proper silhouette instead of the old square tile.
- Subtitles are yours to style now: size, font, weight, color, opacity, edge, background and placement, with four one-tap presets and a live preview that renders exactly like the player does. Find them in Settings under Subtitles, or in the player's audio and subtitles sheet.

Cinepair 0.1.5

- Cinepair belongs to Axolet now, inside and out: the app's package is com.axolet.cinepair and downloads are named cinepair.apk. A package change installs as a new app, so get this build once from the site and delete the old icon; the Stremio sign-in and settings start fresh with it.

Cinepair 0.1.4

- A film plays while you are on a call. Playback no longer waits for audio focus, so a call that holds the phone's audio can no longer leave the player muted and stuck; the film starts and keeps running, and the call mixes over it.

Cinepair 0.1.3

- The host's request banner is a card now: the guest's name and their ask sit on separate lines, Not now and Play or Pause are real buttons, and the card drops in from the top and flicks away upward.
- The guest row matches the host's: two lines with Remove centered on the row, and Copy link stays put, turning into a Copied button when used.
- Storage is a size list: the total leads, every figure sits in one column, Clear keeps its slot when a row is empty, and the torrent row is the only one with a note (up to 4 GB, oldest first).

Cinepair 0.1.2

- One text rail: group headers, footers, notes and sheet titles now start where the group text starts, so a screen has one left edge instead of two.
- The repeated copy is gone: a row that is already the action no longer carries a second label saying so, and hints that only restated the group text were removed.
- Sheets share one title row, with Done on the same rail as the rows beneath it.
- Episode rows, addon cards and the rest of the groups use the same 20dp corner.
- Torrent retention is stated on the torrent row in Storage: pieces are kept for restarts and rejoins, up to about 4 GB, oldest dropped first.

Cinepair 0.1.1

- Fixes the crash on open in the previous build: the app stopped itself while drawing its first screen.
- Version numbering restarts here: 0.1.1, versionCode 10, and counts up with each release.

Cinepair 0.2.1

- Faster from the first second: Discover shows the feed already saved on your phone before the network answers, and rows appear one by one as they arrive instead of all at the end. Detail pages, posters and your own library no longer wait for each other.
- Faster on play: the torrent that is already warm is reused, the last source you picked is remembered, trackers and torrent metadata are kept between plays, and a seek starts where you asked instead of waiting for a whole piece. Sources are ranked, so the first one is the one most likely to start.
- Watch Together sends the host's trackers to guests, measures the clock instead of guessing it, nudges small drift without seeking, and reconnects for two minutes before giving up.
- Watch Together is one tap from a film again: the icon sits next to sources and subtitles, and the room sheet opens over the video. Invite links and the QR stay in the Together tab.
- The account sheet reads like an account: your initial and email at the top, the last sync in words ("Synced 5 minutes ago"), the number of titles in your library, a password reveal, and a plain explanation of when to use a sign-in token.
- Signing out asks first, in the same sheet.
- Autofill works: Android autofill and password managers now see the email and password fields as what they are, so Stremio credentials fill in one tap.

Cinepair 0.2.0

- Sign in with your Stremio account and the library is the one you already have: Continue watching, Your library, watched ticks and resume positions come from the account and save back to it. Signed out, everything stays on this phone; marks made before signing in become the synced ones at sign-in.
- Addons are real addons: install one from its link, browse the community list, turn it off, reorder it, or open the settings page the addon publishes. Cinemeta and Torrentio are simply the two that ship installed.
- Every catalog an addon advertises gets its own Discover rail, with no per-addon code.
- Sources and subtitles come from every enabled addon that offers them, in the order you put the addons in. Choosing a subtitle re-attaches the stream at the same second with the file as a track.
- The addon set syncs to the account, so the phone and the Stremio desktop end up with the same list.
- Episodes live on the detail page: a still, the title and a watched tick per row. Tap an episode to pick a source, long-press for Mark watched or Mark unwatched. The dropdown that hid every episode is gone.
- Trailers play in the app through YouTube's own embeddable player, with a spinner, a "taking a while" line after twelve seconds, and Watch on YouTube plus Try again when the video itself refuses to play.
- The Sources sheet can always be dismissed: the handle is centred, the list stops short of the screen edge, and Done sits in the header beside outside-tap and back.
- The player is just the film: the QR and Watch Together buttons are gone, and rooms stay in the Together tab.
- Downloads and update links move to cinepair.axolet.com; cinepair.imlucky.me keeps answering so older links still open.
- Predictive back is on, and every list the app rebuilds keeps stable keys.

Cinepair 0.1.7

- Join links are trustworthy: tapping your own shared link returns you to your room instead of ending it, a relay reconnect keeps the same code, and a same-Wi-Fi link falls back to the relay when the host cannot be reached. A dead room now says "Room isn't active" in a sentence, with OK and Retry only where Retry can help.
- Guests are guests: no room code, no invite link or QR, and no Sources button in the player. The Together tab offers one request that follows the room ("Ask to pause" or "Ask to play") plus a new "Request a title" search that sends the poster to the host.
- The host sees a small request banner naming the guest and the ask, with Accept and Dismiss inline; flicks dismiss it, repeat asks inside 30 seconds are ignored, and the request stays in the Together tray.
- The room QR is smaller, centred on a clean white tile, and sharp-edged instead of smeared or boxed in.
- Trailers play in the app again: YouTube gets the referrer it demands, with "Open in YouTube" kept as the fallback.
- Storage is visible and bounded: artwork has a 250 MB LRU disk cache, the built-in engine's download folder is deleted after playback and swept on startup, and Settings shows a Storage used screen with a size and Clear per bucket.
- Artwork is kinder to the network: at most three image requests in flight, retries with backoff and timeouts, and a real diagnostic line in Settings when a CDN stops answering.
- Playback starts sooner: a quarter-second start buffer, the engine closes when playback ends, and first-frame timing is logged as CinepairPlayback for profiling.
- One Server setting with three presets: this phone's Stremio app, the built-in engine, or a custom address that is remembered. Test reports what actually answered.
- Updates show download percentage, verification and installation, the release notes that ship with the build, and the reason plus a Retry when something fails.
- Series get an episode sheet with stills and watched ticks, next and previous episode buttons in the player, "Continue watching" and "Your library" rails on Home, and mark watched or unwatched from the detail page.
- The APK ships one native engine per phone instead of three: arm64 and 32-bit ARM splits, R8 full mode and resource shrinking.
- Picture-in-picture is now earned: it only happens when a film is actually playing on the player. Swiping home from Discover, Together, search, settings, details or a paused player leaves the app normally; closing or finishing playback clears the PiP controls and auto-entry.
- Every status and error label is sentence case.

Cinepair 0.1.6

- The mini-player is gone: a film either plays fullscreen or in picture-in-picture, which now enters by swiping home, keeps the video's shape, and offers play/pause and close.
- Startup is quicker: the player starts at half a second of buffer instead of a full second, direct HTTP sources skip the torrent engine, and playback logs record metadata, prepare and first-frame times for profiling.
- The Fill / Fit / Stretch / Zoom control moved from the header into the bottom transport bar.
- System bars stay hidden for the whole player session, including while Sources, Together and Audio & subtitles are open.
- Show QR in the player opens the same small centred popover as the Together tab.
- A hosted or joined room survives backgrounding and process death: room state is stored and rebound on resume, and a LAN host keeps its server alive with a quiet foreground notification.
- The first-run name step cannot be skipped and has a dice button for a random name.
- Copy actions flip to a tick, settings writes flash a saved line, and the QR itself presses in with a haptic.
- Discover dropped the All / Movies / Series chips; the rails are the feed.
- The detail page is a hero: full-bleed artwork, overlaid title, rating, year, runtime and genres, an in-app trailer from Cinemeta, and an Open IMDb action.
- Double-tapping the Search tab focuses the field and opens the keyboard.
- Share links are real HTTPS links: https://cinepair.imlucky.me/j/CODE opens Cinepair directly through verified Android App Links; the LAN hint travels in ?h=, and the custom scheme remains a fallback.

Cinepair 0.1.5

- The player is truly fullscreen: system bars hide, the header no longer pushes the picture down, and video fills the whole display.
- New Fill / Fit / Stretch / Zoom control in the player; Fill is the default, so no more black side bars.
- Sources show clean attributes (quality, HDR/DV, audio, size, seeders) instead of raw release names, and a chip row filters by quality, HDR, language and source.
- Startup is faster: warm torrents are reused, more trackers and local peer discovery, and the status line reports peers and speed while metadata loads.
- The room QR now opens in its own popover instead of expanding inline.
- First visit to Together asks for a display name in two short steps; the Name row is gone from Settings.
- Settings describes when to use the Stremio engine and when to use the built-in one, and shows artwork-cache health.
- Pull-to-refresh is gone everywhere.
- Buttons, chips and posters press with a spring, and taps give light haptic feedback.
- Alignment and spacing pass across player sheets, Settings and Together.

Cinepair 0.1.4

- In-app updates install again: every build shares one signing key, and a failed download now says why and offers a retry.
- "Check connection" shows a spinner while it probes, and the built-in engine is actually probed.
- Rooms host over the relay by default; a LAN room is labeled "Same Wi-Fi only".
- Play at the end restarts from the beginning; the player can change source or fall back to the built-in engine after a failure.
- Guest requests show a waiting state, and a failed join names the problem and keeps the code for a retry.
- Name, engine URL and relay URL save on Done, on focus loss, and while typing.
- Friendlier offline copy, pull-to-refresh feedback, a search clear button, Trending under every filter, and cleaner source rows.

Cinepair 0.1.3

- More reliable poster loading during temporary connection or image-host failures.
- Shared memory and disk caches keep artwork ready when returning to a rail.
- A short fade for new images and a clear fallback when artwork cannot load.
- Refined Discover spacing, poster captions and bottom navigation.
