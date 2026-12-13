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
import shutil
from urllib.parse import urlparse

BASE_URL = "https://tandem.axolet.com/apk"
# An ASCII JSON string also bounds the decoded UTF-16 length on older clients.
# Leave room for manifest metadata under the receiver's 64 KiB upload limit.
MAX_ENCODED_NOTES = 24 * 1024
MAX_BANNER_BYTES = 4 * 1024 * 1024
BANNER_EXTENSIONS = ("png", "webp", "jpg")
RELEASE_HEADING = re.compile(
    r"^[ \t]*(?:#{1,6}[ \t]+)?(Tandem|Cinepair)[ \t]+v?([0-9]+(?:\.[0-9]+)*)(?:[ \t]+#+)?[ \t]*$",
    re.IGNORECASE | re.MULTILINE,
)


def manifest_notes(changelog, version_name):
    headings = list(RELEASE_HEADING.finditer(changelog))
    notes = changelog.strip() if not headings else ""
    for index, heading in enumerate(headings):
        product, version = heading.groups()
        if version != version_name.strip().lstrip("vV"):
            continue
        end = headings[index + 1].start() if index + 1 < len(headings) else len(changelog)
        # Older apps recognize plain release headings.
        notes = f"{product} {version}{changelog[heading.end():end]}".strip()
        break

    if len(json.dumps(notes)) <= MAX_ENCODED_NOTES:
        return notes

    # Reserve room for the omission marker while keeping as much of the release as fits.
    suffix = "\n\n…"
    low, high = 0, MAX_ENCODED_NOTES
    while low < high:
        middle = (low + high + 1) // 2
        if len(json.dumps(notes[:middle] + suffix)) <= MAX_ENCODED_NOTES:
            low = middle
        else:
            high = middle - 1
    return notes[:low].rstrip() + suffix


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
parsed_base = urlparse(base)
if parsed_base.scheme != "https" or not parsed_base.netloc or parsed_base.username or parsed_base.password:
    parser.error("--base-url must be a secure HTTPS address")

manifest = {
    "versionCode": args.version_code,
    "versionName": args.version_name,
    "url": f"{base}/tandem-{args.version_code}.apk",
    "sha256": hashlib.file_digest(args.apk.open("rb"), "sha256").hexdigest(),
    "changelog": manifest_notes(args.changelog.read_text(encoding="utf-8-sig"), args.version_name),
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
root = args.changelog.parent / "changelog" / "banners"
if Path(args.version_name).name != args.version_name or args.version_name in ("", ".", ".."):
    parser.error("Expected a version name without path components")
folder = root / args.version_name
if any((root / f"{args.version_name}.{ext}").is_file() for ext in BANNER_EXTENSIONS):
    parser.error("Use a numbered image folder under changelog/banners/<version>/")
images = sorted(p for p in folder.iterdir() if not p.name.startswith(".")) if folder.is_dir() else []
if len(images) > 6:
    parser.error("At most 6 banners are allowed per release")
for index, image in enumerate(images, 1):
    if not image.is_file() or image.name not in {f"{index}.{ext}" for ext in BANNER_EXTENSIONS}:
        parser.error(f"Expected {index}.png, .webp or .jpg in {folder}. Number images consecutively from 1.")
    if not 0 < image.stat().st_size <= MAX_BANNER_BYTES:
        parser.error("Release banner must be between 1 byte and 4 MiB")

# Reusing an output directory must not include images from an earlier build.
for ext in BANNER_EXTENSIONS:
    for old in args.output.parent.glob(f"banner-[1-6].{ext}"):
        old.unlink()
if images:
    manifest["banners"] = []
    for index, image in enumerate(images, 1):
        shutil.copyfile(image, args.output.with_name(f"banner-{index}{image.suffix}"))
        manifest["banners"].append(f"{base}/banners/{args.version_code}-{index}{image.suffix}")
args.output.write_text(json.dumps(manifest, indent=2) + "\n")
