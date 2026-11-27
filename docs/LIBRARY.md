# Library and add-ons

Two local stores back the app: `tandem.library` (shelf, watched marks, resume points) and
`tandem.addons` (installed add-ons, in order). The Stremio account mirrors them; it never replaces
them as the thing the UI reads.

## Where the library lives

`AppSettings.librarySource` picks the owner, and the setting is written on its own key so flipping
it never disturbs the engine settings.

- `LOCAL`: this phone is the only copy. No pull, no push, no addon collection writes. Signing out
  lands here, and the last mirrored library stays on disk.
- `STREMIO`: the local stores mirror the signed-in account. Every shelf, watched and resume change
  is pushed as it happens; a foreground catch-up pull runs at most every three minutes.

Rules that follow from that:

- Signing in sets the source to `STREMIO` and starts a merge, not a replace.
- `AppSettings.syncsWithAccount(signedIn)` is the single gate for pushes. A signed-in phone set to
  `LOCAL` writes nothing to the account.
- Switching to `STREMIO` cancels nothing and pulls with `keepLocal = true`, so marks made while
  signed out survive long enough for `pushAll` to upload them.
- Switching to `LOCAL` cancels a running sync job and clears `SyncStatus`.
- A startup restore pulls with `keepLocal = false`: at launch the account is authoritative, which
  is how an unwatch made on another device reaches this phone.

`StremioSync` keeps the last record per id in memory, so a push patches the fields it changed and
leaves the rest of the document intact. Resume points are one per title in Stremio; watched
episodes are the bitfield from `stremio-watched-bitfield`, aligned against the episode id list
`LibraryStore` remembers (`rememberEpisodes`) rather than the one-episode copy on the shelf.

## Presentation

The shelf is a popup sheet, not a page: `LibrarySheet` in `LibraryScreen.kt`, opened from
Together's Library group, Discover's shelf rail and Settings. The body is one column with one
scroll (the grid), capped at 0.82 of the screen height like `RoomSheet`, so the title, the source
banner, the filters and the shelf cannot draw over each other and the tabs stay behind the scrim.

Subtitle appearance follows the same rule: `SubtitleAppearanceSheet` is a `WpSheet` from Settings,
and over playback it stays the in-window `modal = false` customizer inside the player's track
sheet. Account and add-on sheets are drawn from `TandemApp`, so any tab can open them with the
same chrome.

## Add-ons

`AddonStore` installs from an install link, a manifest URL, a `/configure` URL, a `stremio://`
link or a bare host. The set is ordered: sources and Discover rails follow that order, and the
order is part of the Stremio collection, so `mergeRemote` preserves remote order and the
comparison in `syncAddons` is ordered.

Removal mirrors in both directions. An add-on removed here is tombstoned in `tandem.addons` so the
next pull cannot bring it back, and an add-on removed in another Stremio app is deleted here too:
the keys the account was known to hold (`tandem.addons` `uploaded`, written after every pull and
every successful push) separate it from an add-on installed here that has not been uploaded yet.
That last one survives the pull and goes up with the push. `AddonMirrorTest` covers both cases,
the remote order and the tombstone.

Cinemeta and Torrentio are the shipped baseline (`isCoreAddon`); removing either asks for a second
confirmation, because Discover or Sources loses its only worker for that job.

The community list is `https://api.strem.io/addonscollection.json`, filtered to add-ons that
declare `movie`, `series` or `all`, cached for ten minutes in memory, and refreshed on demand.

## Verification

`LibrarySourceTest` covers the source policy, the watched-key rules and the sync copy. Add-ons are
covered by `AddonInstallTest` (URL shapes, core add-ons, hub parsing), `AddonMirrorTest` (account
removal, fresh local installs, order) and `AddonRepositoryTest`.
There is no local Gradle build on this box: CI builds, lints and runs the unit tests on every push.
