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
