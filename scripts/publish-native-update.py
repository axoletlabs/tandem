#!/usr/bin/env python3
"""Restricted SSH receiver. Accept an APK, its optional 32-bit split and the manifest on stdin.

Install on the delivery server as /usr/local/bin/watchparty-native-publish.
Use as a forced command on a dedicated SSH key; no shell or SCP access is needed.
The manifest is replaced last and points at immutable versioned APKs.
"""
import fcntl
import hashlib
import json
import os
from pathlib import Path
import shutil
import sys
import tarfile
import tempfile
import zipfile

# Allowed one-time resets of the versionCode line: (currently published, new). The published
# 3001-3005 line was retired in favour of 10, 11, 12, ... so the first release of the new line
# is legitimately lower. Every other downgrade stays refused.
LINE_RESETS = {(3005, 10), (3004, 10)}

destination = Path("/srv/watchparty-apk")
destination.mkdir(exist_ok=True, parents=True)
maximum = 250 * 1024 * 1024
allowed = {"watchparty-native.apk", "watchparty-native-armv7.apk", "latest.json"}
with (destination / ".native-publish.lock").open("w") as lock:
    fcntl.flock(lock, fcntl.LOCK_EX)
    with tempfile.TemporaryDirectory(prefix="watchparty-publish-") as temporary:
        temporary = Path(temporary)
        names = set()
        with tarfile.open(fileobj=sys.stdin.buffer, mode="r|*") as archive:
            for member in archive:
                if member.name not in allowed or not member.isfile() or member.name in names:
                    raise SystemExit("Unexpected upload entry")
                if member.size > (64 * 1024 if member.name == "latest.json" else maximum):
                    raise SystemExit("Upload exceeds size limit")
                names.add(member.name)
                source = archive.extractfile(member)
                with (temporary / member.name).open("wb") as output:
                    shutil.copyfileobj(source, output, length=65536)
        if "watchparty-native.apk" not in names or "latest.json" not in names:
            raise SystemExit("APK and manifest are both required")
        manifest = json.loads((temporary / "latest.json").read_text())
        code = manifest.get("versionCode")
        if type(code) is not int or code < 1 or not isinstance(manifest.get("versionName"), str) or not isinstance(manifest.get("changelog"), str):
            raise SystemExit("Invalid manifest")
        accepted_urls = {
            f"https://{host}/apk/watchparty-native-{code}.apk"
            for host in ("cinepair.axolet.com", "stremio.imlucky.me", "cinepair.imlucky.me")
        }
        if manifest.get("url") not in accepted_urls:
            raise SystemExit("Unexpected update URL")
        apk = temporary / "watchparty-native.apk"
        with apk.open("rb") as source:
            digest = hashlib.file_digest(source, "sha256").hexdigest()
        if manifest.get("sha256") != digest or not zipfile.is_zipfile(apk):
            raise SystemExit("APK checksum or format is invalid")
        alt = temporary / "watchparty-native-armv7.apk"
        alt_url = manifest.get("urlArmv7")
        if alt_url is not None:
            accepted_alt = {
                f"https://{host}/apk/watchparty-native-{code}-armv7.apk"
                for host in ("cinepair.axolet.com", "stremio.imlucky.me", "cinepair.imlucky.me")
            }
            if alt_url not in accepted_alt:
                raise SystemExit("Unexpected 32-bit update URL")
            if not alt.exists():
                raise SystemExit("The manifest names a 32-bit APK that was not uploaded")
            with alt.open("rb") as source:
                alt_digest = hashlib.file_digest(source, "sha256").hexdigest()
            if manifest.get("sha256Armv7") != alt_digest or not zipfile.is_zipfile(alt):
                raise SystemExit("32-bit APK checksum or format is invalid")
        previous = destination / "latest.json"
        same_release = False
        if previous.exists():
            published = json.loads(previous.read_text())
            if code < published["versionCode"]:
                # The code line may be restarted on purpose, once, by an explicit pair above.
                # A plain older upload is still refused: nothing else can move the code back.
                if (published["versionCode"], code) not in LINE_RESETS:
                    raise SystemExit("Refusing an older update")
                print(f"Code line reset {published['versionCode']} -> {code}", file=sys.stderr)
            # The newest release may be rebuilt and republished before anyone installs it (a
            # failed client fix, a retried job). Older versions are history and stay immutable.
            same_release = code == published["versionCode"]
        immutable = destination / f"watchparty-native-{code}.apk"
        if immutable.exists() and hashlib.file_digest(immutable.open("rb"), "sha256").hexdigest() != digest:
            if not same_release:
                raise SystemExit("Version already exists with a different checksum")
            print(f"Replacing the current {code} build with a new checksum", file=sys.stderr)
        uploads = [(immutable.name, apk), ("watchparty-native.apk", apk), ("latest.json", temporary / "latest.json")]
        if alt_url is not None:
            alt_immutable = destination / f"watchparty-native-{code}-armv7.apk"
            uploads = [
                (alt_immutable.name, alt),
                ("watchparty-native-armv7.apk", alt),
            ] + uploads
        for name, source in uploads:
            staged = destination / f".{name}.new"
            shutil.copyfile(source, staged)
            staged.chmod(0o644)
            os.replace(staged, destination / name)
        print(f"Published Cinepair {manifest['versionName']} ({code}), sha256 {digest}")
