package com.axolet.tandem.ui

import com.axolet.tandem.update.ChangelogRelease
import com.axolet.tandem.update.UpdateNote
import com.axolet.tandem.update.updateNotes

internal data class ChangelogEntry(
    val version: String,
    val label: String,
    val notes: List<UpdateNote>,
    val copy: ReleaseCopy?,
)

internal data class ReleaseCopy(val headline: String, val notes: List<UpdateNote>)

internal fun releaseSummary(notes: List<UpdateNote>, copy: ReleaseCopy? = null): ReleaseCopy? {
    val lead = notes.firstOrNull() ?: return null
    return copy ?: ReleaseCopy(lead.text, notes.drop(1))
}

internal fun updateSummary(changelog: String, versionName: String): ReleaseCopy? {
    val version = versionName.trim().removePrefix("v").removePrefix("V")
    return releaseSummary(updateNotes(changelog, version), tandemCopy[version])
}

internal fun changelogEntries(releases: List<ChangelogRelease>): List<ChangelogEntry> {
    val cinepairVersions = mutableSetOf<String>()
    return releases.map { release ->
        val isTandem = release.product.equals("Tandem", ignoreCase = true)
        val copy = if (isTandem) {
            tandemCopy[release.version]
        } else if (cinepairVersions.add(release.version)) {
            cinepairCopy[release.version]
        } else {
            // Cinepair restarted its numbering. History is ordered newest first.
            earlierCinepairCopy[release.version]
        }
        val name = if (isTandem) "Version" else release.product
        ChangelogEntry(release.version, "$name ${release.version}", release.notes, copy)
    }
}

private fun releaseCopy(headline: String, vararg notes: String) =
    ReleaseCopy(headline, notes.map { UpdateNote(it, bulleted = true) })

// The screen summarises the bundled changelog. Releases without display copy use their original notes.
private val tandemCopy = mapOf(
    "0.1.50" to releaseCopy(
        "Switch audio, keep your subtitles",
        "See every audio track, even unsupported ones.",
        "Find subtitles by language, add-on or track type.",
        "Controls fit small screens and large text.",
    ),
    "0.1.49" to releaseCopy(
        "Device details in usage counts",
        "Usage counts include device and Android details while keeping phone and owner identifiers private.",
        "The private usage page adds a daily chart and a device list.",
    ),
    "0.1.48" to releaseCopy(
        "Find settings more easily",
        "Settings pages slide on phones and fade between panes on tablets.",
        "Subtitle appearance is on the main Settings page. Artwork loading status moved to Storage.",
    ),
    "0.1.47" to releaseCopy(
        "More accurate usage counts",
        "Tandem saves the anonymous usage ID on first open, so an interrupted start won’t count twice.",
    ),
    "0.1.46" to releaseCopy(
        "One address for watch rooms",
        "Watch rooms use the Mumbai relay. Saved addresses switch automatically.",
        "Tandem counts app opens, watch time and room activity while keeping titles, names and accounts private.",
    ),
    "0.1.45" to releaseCopy(
        "Faster watch-together controls",
        "Play, pause and seek reach friends sooner through the Mumbai relay.",
        "Tandem switches saved relay addresses automatically.",
    ),
    "0.1.44" to releaseCopy(
        "Choose a phone or tablet layout",
        "Switch layouts or let Tandem decide under Settings → Appearance.",
        "Wider screens gain a Discover sidebar, more search results and side-by-side Settings.",
        "Sheets, forms and the room QR scanner adapt when you rotate the screen.",
    ),
    "0.1.43" to releaseCopy(
        "Fine-tune subtitles directly",
        "Adjust caption styles control by control. The subtitle list marks the track that’s playing.",
        "In landscape, panels open beside the video so the film and captions stay visible.",
        "The landscape preview gives sample captions more room while you edit.",
    ),
    "0.1.42" to releaseCopy(
        "Know when to reinstall Tandem",
        "If Android can’t install a build over this copy, Tandem explains why and opens the download page.",
    ),
    "0.1.41" to releaseCopy(
        "Find Tandem’s links and licences",
        "About Tandem groups the website and source code under Links.",
        "One licence entry covers the libraries Tandem uses.",
    ),
    "0.1.40" to releaseCopy(
        "Tandem adopts the MIT licence",
        "Find the source code link and the licences for Tandem’s libraries in About Tandem.",
    ),
    "0.1.39" to releaseCopy(
        "Hold a button to see what it does",
        "Hints cover title actions like Trailer and Watched, player controls and sheet close buttons.",
    ),
    "0.1.38" to releaseCopy(
        "About Tandem in Settings",
        "Find the installed version, website and open-source licences at the bottom of Settings.",
    ),
    "0.1.37" to releaseCopy(
        "Faster opening on older phones",
        "Discover draws saved shelves and Continue watching before account, room and update checks.",
        "Title details group the year, runtime and rating. Pick a season in the Episodes header.",
        "Titles slide in. The player and title pages use Android’s standard Back gesture.",
    ),
    "0.1.36" to releaseCopy(
        "Sign in to Stremio by QR code",
        "Scan the code and approve on Stremio’s site. Tandem signs in as soon as Stremio confirms.",
        "You can also use email and password or a sign-in token. Stremio receives the password directly.",
    ),
    "0.1.35" to releaseCopy(
        "Tandem links move to Axolet",
        "App links open Tandem from tandem.axolet.com.",
    ),
    "0.1.34" to releaseCopy(
        "Rooms move to Axolet",
        "Saved room relay addresses switch automatically to tandem.axolet.com.",
        "Artwork retries with a smaller poster when the medium one fails.",
        "Settings and the project explain Tandem’s relationship to Stremio.",
    ),
    "0.1.33" to releaseCopy(
        "Play with the built-in engine",
        "Fresh installs use the built-in engine. Choose Stremio or a custom server in Playback settings.",
    ),
    "0.1.32" to releaseCopy(
        "Smoother search as you type",
        "Matches stay visible while they reorder. Search handles punctuation and alternate titles better.",
        "Trailers open in a sheet with full-screen playback. Mark titles watched from their action bar or poster menu.",
        "Continue watching groups episodes by series and opens the last episode’s details and resume button.",
        "On Android 14 and later, Back previews what’s beneath a page or sheet before you leave it.",
    ),
    "0.1.31" to releaseCopy(
        "Save a film from its poster",
        "Hold the poster of a film you aren’t watching to add it to Watch Later or remove it from the list.",
        "Remove hides a Continue watching card and keeps your playback position.",
    ),
    "0.1.30" to releaseCopy(
        "Play trailers from the title banner",
        "Use the clapperboard to play a trailer. The bookmark shows when a title is saved.",
        "Genres sit beneath the artwork. Details groups runtime, year, IMDb and watched status.",
        "Tap the overview or cast to read more. Cast & crew includes an IMDb credits link when available.",
    ),
    "0.1.29" to releaseCopy(
        "Faster artwork and playback",
        "Posters load faster on affected networks. Hold a poster to open details or manage the title in your library.",
        "Continue watching can resume or hide a card while keeping your place and watched marks.",
        "The built-in engine prepares likely sources sooner and buffers further ahead to avoid stalls.",
        "Slow sources keep waiting for peers, and a busy local port can use a fallback.",
        "Skip episodes or jump 10 seconds from the playback row. Subtitle and size controls sit together.",
        "Storage shows a cache breakdown. Playback errors sit centred in landscape.",
    ),
    "0.1.27" to releaseCopy(
        "More room for title artwork",
        "Smaller title actions sit right on the banner.",
    ),
    "0.1.26" to releaseCopy(
        "Watch trailers in the title banner",
        "Go full-screen in landscape and return to the same spot.",
        "Library, watched and IMDb actions sit at the top right. Empty source lists offer a retry.",
    ),
    "0.1.25" to releaseCopy(
        "Discover opens from saved catalogues",
        "Discover shows saved results while add-ons refresh.",
        "Playback starts and seeks sooner. The built-in engine clears its temporary video when you stop.",
        "Choose and check your engine in one row. Storage shows free space and can clear unused files.",
    ),
    "0.1.24" to releaseCopy(
        "Pick a source sooner",
        "The source list opens while release details load. Comet entries show title, year, size and seeders.",
    ),
    "0.1.23" to releaseCopy(
        "Sheets slide closed",
        "Cancel, Done and End room slide their panels down. Downloads open in the Tandem update panel.",
    ),
    "0.1.22" to releaseCopy(
        "Confirm before ending a room",
        "Cancel or Back returns you to the same spot in the room panel.",
    ),
    "0.1.21" to releaseCopy(
        "Scan room invites in portrait",
        "The QR scanner offers a flashlight and a shortcut to type a code.",
        "Together makes sharing clearer. Hosts confirm before ending a room for everyone.",
    ),
    "0.1.20" to releaseCopy(
        "Read notes while an update downloads",
        "The update sheet shows the version and notes. Download, progress and Install stay in reach as you scroll.",
    ),
    "0.1.19" to releaseCopy(
        "Host or join from Together",
        "Dedicated rows open invite links and scan QR codes. Active rooms give the invite code and roster more room.",
        "QR invites get their own sheet and Copy link. Find Your Shelf in Discover.",
    ),
    "0.1.18" to releaseCopy(
        "Updates get their own sheet",
        "Open a notice or Settings to see the changes and download, track and install the update.",
        "Subtitle presets share one row, and the taller sheet shows more controls before you scroll.",
    ),
    "0.1.17" to releaseCopy(
        "Subtitle controls in one list",
        "The preview stays in view while you scroll through style and placement controls.",
        "Default, Cinema, High contrast and Minimal fit on one row.",
    ),
    "0.1.16" to releaseCopy(
        "Preview subtitle styles as you change them",
        "The preview holds in place while you scroll. Its sample scene shows caption position and background.",
        "Presets keep text opaque and use edges and backgrounds for contrast.",
        "Style controls share one selection treatment. Colour swatches have a clearer selection ring.",
    ),
    "0.1.15" to releaseCopy(
        "Open your library from Together",
        "The library shelf, source banner and filters share one scrollable sheet.",
        "Subtitle appearance opens as a sheet in Settings or over the film.",
    ),
    "0.1.14" to releaseCopy(
        "A screen of its own for your library",
        "The library has its own background and scroll. Leaving its tab closes it.",
        "Settings checks for updates and shows download and install progress. Discover shows a short update notice.",
        "Stremio add-ons sync additions and removals. You can close the name prompt in Together and keep a join code.",
    ),
    "0.1.13" to releaseCopy(
        "Keep your library here or sync it to Stremio",
        "Switching to Stremio merges local activity. Switching back keeps a copy on your phone.",
        "Filter or sort the library and hold a title to remove it. The account sheet shows what synced.",
        "Open add-on details, reorder installed add-ons and search or filter the community list.",
    ),
    "0.1.12" to releaseCopy(
        "Shared links use Tandem addresses",
        "Open invites through tandem.axolet.com or with a tandem:// link.",
    ),
    "0.1.11" to releaseCopy(
        "A one-time reinstall for updates",
        "This build uses a new signing key. Install it once from tandem.axolet.com to resume in-app updates.",
    ),
    "0.1.10" to releaseCopy(
        "A new Tandem app icon",
        "Interlocking play marks appear in the launcher, themed icons and playback notifications.",
    ),
    "0.1.9" to releaseCopy(
        "Cinepair becomes Tandem",
        "Tandem installs as a separate app. Download it from tandem.axolet.com, then sign in and set it up again.",
        "Earlier Cinepair invite links still work in this release.",
    ),
)

private val cinepairCopy = mapOf(
    "0.1.8" to releaseCopy(
        "A new Cinepair app icon",
        "Two pupils share one eye on the launcher icon, including on themed launchers.",
    ),
    "0.1.7" to releaseCopy(
        "Clearer subtitle backgrounds",
        "Rounded backgrounds read more clearly in the subtitle preview.",
        "Sheets leave room for the status bar above their handles.",
    ),
    "0.1.6" to releaseCopy(
        "Make subtitles your own",
        "Adjust type, weight, colour, opacity, edge, background and position with presets and a live preview.",
        "Find the controls in Settings or the player. A pair of play buttons becomes the new app icon.",
    ),
    "0.1.5" to releaseCopy(
        "Cinepair moves to Axolet",
        "This version installs as a separate app. Download it from the site and sign in to Stremio again.",
    ),
    "0.1.4" to releaseCopy(
        "Watch while on a call",
        "Playback starts and continues while the call audio mixes over the film.",
    ),
    "0.1.3" to releaseCopy(
        "Clearer room requests",
        "The host sees who asked, what they want and options to respond or dismiss the request.",
        "Guest controls are easier to find. Storage lists each cache size and how long torrent pieces are kept.",
    ),
    "0.1.2" to releaseCopy(
        "Cleaner sheets and settings",
        "Labels and controls line up across sheets. Done sits in a consistent place.",
        "Storage explains how torrent pieces are kept for restarts and rejoins.",
    ),
    "0.1.1" to releaseCopy(
        "Fix for a crash on open",
        "The app opens normally again. Version numbering restarts at 0.1.1.",
    ),
    "0.2.1" to releaseCopy(
        "Faster playback and room reconnects",
        "Discover shows your saved feed first. Playback reuses warm sources and starts closer to where you seek.",
        "Watch Together opens from the player, smooths out minor drift and can reconnect for up to two minutes.",
        "The account sheet shows sync and library details, supports autofill and confirms sign-out.",
    ),
    "0.2.0" to releaseCopy(
        "Bring your library from Stremio",
        "Sign in to sync your library, watched marks and resume positions. Signed out, your activity stays on this phone.",
        "Install, configure or reorder add-ons. Their catalogues, sources and subtitles appear in the app and sync to Stremio.",
        "Play or mark episodes from the title page. Trailers play in the app with a YouTube fallback.",
        "The Sources sheet has clear ways to close it. Watch Together lives in its own tab.",
        "Downloads and invite links move to cinepair.axolet.com. Predictive Back is enabled.",
    ),
)

private val earlierCinepairCopy = mapOf(
    "0.1.7" to releaseCopy(
        "More reliable room invites",
        "Reopen your own room link, keep the same code on reconnect and fall back to the relay when needed.",
        "Guests can request playback changes or a title. Hosts can respond from a banner or the Together tab.",
        "The room QR is clearer. Trailers play in the app and can open in YouTube.",
        "Playback starts sooner and clears temporary downloads. Storage lists cache sizes and clear controls.",
        "Choose and test a server. Updates show progress, release notes and a retry when available.",
        "Series gain episode lists and skip controls. Picture-in-picture starts during active playback.",
    ),
    "0.1.6" to releaseCopy(
        "Keep watching in picture-in-picture",
        "Playback starts faster, fills the screen and continues in picture-in-picture when you swipe home.",
        "Picture size moves to the playback row. System bars stay hidden while player sheets are open.",
        "Rooms resume after backgrounding or a restart. QR invites open in a popover and shared HTTPS links open the app.",
        "Discover goes straight to the shelves. Double-tap Search to type, and play trailers from the title artwork.",
    ),
    "0.1.5" to releaseCopy(
        "Full-screen playback",
        "Playback fills the display by default. Change how the film fits from the player.",
        "Filter sources by quality, HDR, language and provider. Playback reuses ready sources for a quicker start.",
        "The room QR opens in a popover. Together guides you through choosing a name on first use.",
        "Settings explains the playback engines and shows artwork-cache health.",
    ),
    "0.1.4" to releaseCopy(
        "In-app updates work again",
        "Failed downloads explain what happened and offer a retry. Check connection tests the built-in engine.",
        "Rooms use the relay by default. Guest requests show when they’re waiting for the host.",
        "Play restarts a finished film. The player can switch sources or fall back to the built-in engine.",
        "Settings save as you finish editing. Search adds a clear button and Trending under every filter.",
    ),
    "0.1.3" to releaseCopy(
        "More reliable artwork",
        "Posters recover from temporary network failures and load from shared caches when available.",
        "New artwork fades in briefly. Discover spacing, poster captions and navigation are tidier.",
    ),
)
