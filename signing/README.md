# Signing

The release keystore is not in this repository. It lives in the repository's GitHub Actions
secrets (`TANDEM_KEYSTORE_BASE64`, `TANDEM_KEYSTORE_PASSWORD`, `TANDEM_KEY_ALIAS`) and CI
restores it to `signing/tandem-release.keystore` before Gradle runs.

Local builds point the Gradle environment at a local copy of the keystore:

    export TANDEM_KEYSTORE_PATH=/path/to/tandem-release.keystore
    export TANDEM_KEYSTORE_PASSWORD=...
    export TANDEM_KEY_ALIAS=tandem

Without these variables the project still builds: debug builds use Android's own debug key and
a release build comes out unsigned, which the signature check in CI refuses to publish. Nobody
needs the release key to build, lint or test a clone, and the key must never be committed.

Losing the key means every existing install stops receiving updates, so keep a backup of it
outside this repository. The current certificate fingerprint is pinned in
`.github/workflows/android.yml` (`TANDEM_CERT_SHA256`) and published in the site's
`/.well-known/assetlinks.json` so App Links keep verifying.
