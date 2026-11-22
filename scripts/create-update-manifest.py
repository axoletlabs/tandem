#!/usr/bin/env python3
"""Produce the exact manifest consumed by the native updater from a signed APK."""
import argparse
import hashlib
import json
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("apk", type=Path)
parser.add_argument("--version-code", type=int, required=True)
parser.add_argument("--version-name", required=True)
parser.add_argument("--changelog", type=Path, required=True)
parser.add_argument("--output", type=Path, default=Path("out/latest.json"))
args = parser.parse_args()
manifest = {
    "versionCode": args.version_code,
    "versionName": args.version_name,
    "url": f"https://stremio.imlucky.me/apk/watchparty-native-{args.version_code}.apk",
    "sha256": hashlib.file_digest(args.apk.open("rb"), "sha256").hexdigest(),
    "changelog": args.changelog.read_text().strip(),
}
args.output.parent.mkdir(parents=True, exist_ok=True)
args.output.write_text(json.dumps(manifest, indent=2) + "\n")
