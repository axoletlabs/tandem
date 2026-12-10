# Releasing Tandem

`version.properties` is the only version source. CI reads it, Gradle reads it, and the update
manifest carries it. Nothing else may invent a version.

## Numbers

- `versionCode` goes up by exactly one for each published build. It never goes back and a code is
  never reused. A build that has shipped stays on its code, so a published version cannot be
  removed from the line afterwards without stranding every phone that installed it.
- `versionName` is the name people see: `0.1.N` until the public 1.0.
- Rebuilding the newest release keeps the same name and code. The publisher replaces that build in
  place; older builds are immutable.

## When a release earns a version

- A release is one coherent change a person can notice: a feature, a behaviour fix, a redesign, or
  a group of related small changes finished together.
- Group work into one release instead of shipping every commit. A one-line release is fine when
  that line is a real fix or a single change a person would notice, not because a commit landed.
- Do not create a version for an internal refactor, a test, a code move, a dependency bump, or a
  wording change that nobody would notice, unless it fixes something already shipped and broken.

## Changelog

`CHANGELOG.md` is the release record, newest first:

- one section per published version, titled `Tandem <versionName>`;
- only list what changed since the previous published version;
- never repeat a change that already appears in an earlier section;
- no version without notes, and no notes that belong to a version that did not ship;
- write what a person sees, not which file changed.

The top section is what the in-app update sheet shows. Keep that section short enough to read on
a phone.

## Publishing

1. Update `CHANGELOG.md`.
2. Bump `versionCode` by one and set `versionName` in `version.properties`.
3. Commit both with the change and push to `main`.
4. CI runs lint and tests, builds and signs both APK splits, writes `latest.json`, updates the
   rolling `android-latest` release, and publishes to the updater endpoint.

Never rename or renumber a version that has already been published. If a release was wrong, bump
again and describe the fix; do not rewrite the line.
