# Signing

Every Cinepair build — local debug, local release, and CI — is signed with
`signing/tandem-release.keystore` (alias `cinepair`, store/key password `[REMOVED]`).

This is deliberate and required. Android refuses to install an update signed by a different key,
so the updater only works while the installed app and the downloaded APK share one certificate.
The keystore is committed so any machine and CI produce the same signer; losing it means every
user must uninstall and reinstall.

- Certificate SHA-256: `32:20:8F:F0:DD:E4:3F:7C:56:B1:F5:8D:C6:92:10:76:77:19:BE:96:F0:9D:93:A8:3E:8F:81:B0:6D:43:97:80`
- CI verifies the built release APK against that digest in `.github/workflows/android.yml`.
- The password guards the file against accidental tampering; it is not a secret.
- Never add a second keystore or restore an older `watchparty` key for CI.

If the key must be rotated, bump the application ID as well so the new build installs beside the
old one instead of failing the signature check.
