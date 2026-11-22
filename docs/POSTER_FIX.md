# Poster loading investigation

The report affected release 1201 on Android 16: catalog titles loaded but posters stayed gray. The user later confirmed that the same poster opened in the phone's browser and suspected a temporary server connection problem.

## Findings

The live Cinemeta movie catalog supplies `poster: "https://images.metahub.space/poster/small/tt33764258/img"`. The parser correctly selects the `poster` field and replaces only `/small/` with `/medium/` for tiles; it preserves HTTPS, the full `tt` ID and `/img`. The resulting medium URL returned HTTP 200 with a real JPEG from both the development machine and the boxd sandbox, including with OkHttp's user agent.

Installing the unchanged release 1201 into fresh Android 15 and Android 16 emulators also rendered posters. An invalid ID/URL and a universal decoder failure were therefore ruled out. The phone-specific failure was not reproduced; a transient image-host/network failure is consistent with the evidence, rather than a confirmed permanent server outage or URL bug.

## Changes

- The Application now provides one shared Coil ImageLoader with an explicitly registered OkHttp fetcher. Network support no longer relies solely on automatic component discovery.
- Coil uses the application's OkHttp connection/TLS stack, a 20% memory cache and a 192 MiB encoded-image disk cache. The 180 ms transition skips memory-cache hits.
- Images make real HTTP requests even when Android's active-network hint says offline. Some VPN/OEM stacks can misreport that hint; Coil otherwise turns it into a cache-only 504 response.
- An image-only interceptor makes one extra attempt for a dropped connection or transient HTTP 408/429/5xx response. Missing artwork is not retried, and long `Retry-After` values are respected without blocking the screen.
- Loading stays quiet; a failed or missing image gets an artwork icon rather than an indistinguishable blank box. Failures are logged, and artwork state is exposed to accessibility and UI tests.

## Verification

`PosterImagesTest` downloads a real medium Metahub poster, verifies decoded dimensions, then proves memory and disk hits make no additional network request. The first run recorded one HTTP request, `MEMORY_CACHE`, then `DISK`, at 360×540 pixels.

`NativePosterTest` checks the first three decoded posters in every Discover rail: trending, popular movies/series, top-rated movies/series and new movies/series. It scrolls back to the first rail and verifies those images are still loaded. All seven rails passed in the first run; eight real screenshot captures record the rails and return scroll.

JVM regression checks cover the exact Cinemeta URL shape, recovery from a dropped connection/temporary CDN error, the retry bound, and no retry for missing artwork or a long server backoff.

The sandbox's optimized, production-signed build also rendered real posters across all seven rails after a cold installation. JVM checks currently total 102 passing tests with no skips. The focused Android checks can be repeated inside the sandbox with:

```sh
./gradlew connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.imluckii.watchparty.PosterImagesTest,com.imluckii.watchparty.NativePosterTest
```

The rail captures are written to the app's external files `screenshots/` directory as `posters-<rail-key>.png`, plus `posters-scroll-return.png`. After the GLM 5.3 Flash max vision pass and final visual changes, both Android tests passed again in 20.472 seconds. Returning from the final rail recorded 16 memory-cache hits and zero network fetches. Debug/release lint, compilation and all 102 JVM tests passed in boxd.

The [visual review](POSTER_VISUAL_REVIEW.md) covers continuous poster corners, rail spacing and press feedback. The tab bar has an opaque backdrop and explicit stacking above the feed.

Final captures: [all seven rails and return scroll](screenshots/posters/all-rails.png), [Discover](screenshots/posters/trending.png), [popular series](screenshots/posters/popular-series.png), [top rated](screenshots/posters/top-rated-movies.png), [new titles](screenshots/posters/new-series.png).
