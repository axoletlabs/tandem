#!/usr/bin/env python3
"""Produce the exact manifest consumed by the native updater from signed APK splits.

The primary APK is the arm64 split. A 32-bit ARM split rides alongside it so a phone that
cannot run arm64 still updates; both URLs are immutable per version, like before.
"""
import argparse
import hashlib
import json
import re
from pathlib import Path
from urllib.parse import urlparse

BASE_URL = "https://tandem.axolet.com/apk"

parser = argparse.ArgumentParser()
parser.add_argument("apk", type=Path)
parser.add_argument("--alt-apk", type=Path, default=None)
parser.add_argument("--base-url", default=BASE_URL)
parser.add_argument("--version-code", type=int, required=True)
parser.add_argument("--version-name", required=True)
parser.add_argument("--changelog", type=Path, required=True)
parser.add_argument("--output", type=Path, default=Path("out/latest.json"))
# Identity, so a client can tell an upgrade from a different app. Set both or neither; the
# signer digest is the one `apksigner verify --print-certs` prints.
parser.add_argument("--package-name", default=None)
parser.add_argument("--signer-sha256", default=None)
parser.add_argument("--page-url", default=None)
parser.add_argument("--identity-notice", action="store_true")
args = parser.parse_args()
base = args.base_url.rstrip("/")

if (args.package_name is None) != (args.signer_sha256 is None):
    parser.error("--package-name and --signer-sha256 must be given together")
if args.signer_sha256 is not None:
    digest = args.signer_sha256.strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", digest):
        parser.error("--signer-sha256 must be 64 hexadecimal characters")
    if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+", args.package_name):
        parser.error("--package-name is not an Android package name")
if args.page_url is not None:
    page = urlparse(args.page_url)
    if page.scheme != "https" or not page.netloc or page.username or page.password:
        parser.error("--page-url must be a secure HTTPS address")

manifest = {
    "versionCode": args.version_code,
    "versionName": args.version_name,
    "url": f"{base}/tandem-{args.version_code}.apk",
    "sha256": hashlib.file_digest(args.apk.open("rb"), "sha256").hexdigest(),
    "changelog": args.changelog.read_text().strip(),
}
if args.package_name is not None:
    manifest["packageName"] = args.package_name
    manifest["signerSha256"] = args.signer_sha256.strip().lower()
if args.page_url is not None:
    manifest["pageUrl"] = args.page_url
if args.identity_notice:
    # The last build on the old identity: it carries the manual-install notice, and the
    # publisher demands it before it will accept a release on a new identity.
    manifest["identityNotice"] = True
if args.alt_apk is not None:
    manifest["urlArmv7"] = f"{base}/tandem-{args.version_code}-armv7.apk"
    manifest["sha256Armv7"] = hashlib.file_digest(args.alt_apk.open("rb"), "sha256").hexdigest()

args.output.parent.mkdir(parents=True, exist_ok=True)
args.output.write_text(json.dumps(manifest, indent=2) + "\n")
