#!/usr/bin/env python3
"""Produce the exact manifest consumed by the native updater from signed APK splits.

The primary APK is the arm64 split. A 32-bit ARM split rides alongside it so a phone that
cannot run arm64 still updates; both URLs are immutable per version, like before.
"""
import argparse
import hashlib
import json
from pathlib import Path

BASE_URL = "https://cinepair.axolet.com/apk"

parser = argparse.ArgumentParser()
parser.add_argument("apk", type=Path)
parser.add_argument("--alt-apk", type=Path, default=None)
parser.add_argument("--base-url", default=BASE_URL)
parser.add_argument("--version-code", type=int, required=True)
parser.add_argument("--version-name", required=True)
parser.add_argument("--changelog", type=Path, required=True)
parser.add_argument("--output", type=Path, default=Path("out/latest.json"))
args = parser.parse_args()
base = args.base_url.rstrip("/")

manifest = {
    "versionCode": args.version_code,
    "versionName": args.version_name,
    "url": f"{base}/watchparty-native-{args.version_code}.apk",
    "sha256": hashlib.file_digest(args.apk.open("rb"), "sha256").hexdigest(),
    "changelog": args.changelog.read_text().strip(),
}
if args.alt_apk is not None:
    manifest["urlArmv7"] = f"{base}/watchparty-native-{args.version_code}-armv7.apk"
    manifest["sha256Armv7"] = hashlib.file_digest(args.alt_apk.open("rb"), "sha256").hexdigest()

args.output.parent.mkdir(parents=True, exist_ok=True)
args.output.write_text(json.dumps(manifest, indent=2) + "\n")
