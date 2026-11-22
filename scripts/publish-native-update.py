#!/usr/bin/env python3
"""Restricted SSH receiver. Accept exactly an APK and its manifest on stdin.

Install on the delivery server as /usr/local/bin/watchparty-native-publish.
Use as a forced command on a dedicated SSH key; no shell or SCP access is needed.
The manifest is replaced last and points at an immutable versioned APK.
"""
import fcntl
import hashlib
import io
import json
import os
from pathlib import Path
import shutil
import sys
import tarfile
import tempfile
import zipfile

destination = Path("/srv/watchparty-apk")
destination.mkdir(exist_ok=True, parents=True)
maximum = 250 * 1024 * 1024
with (destination / ".native-publish.lock").open("w") as lock:
    fcntl.flock(lock, fcntl.LOCK_EX)
    with tempfile.TemporaryDirectory(prefix="watchparty-publish-") as temporary:
        temporary = Path(temporary)
        names = set()
        with tarfile.open(fileobj=sys.stdin.buffer, mode="r|*") as archive:
            for member in archive:
                if member.name not in {"watchparty-native.apk", "latest.json"} or not member.isfile() or member.name in names:
                    raise SystemExit("Unexpected upload entry")
                if member.size > (64 * 1024 if member.name == "latest.json" else maximum):
                    raise SystemExit("Upload exceeds size limit")
                names.add(member.name)
                source = archive.extractfile(member)
                with (temporary / member.name).open("wb") as output:
                    shutil.copyfileobj(source, output, length=65536)
        if names != {"watchparty-native.apk", "latest.json"}:
            raise SystemExit("APK and manifest are both required")
        manifest = json.loads((temporary / "latest.json").read_text())
        code = manifest.get("versionCode")
        if type(code) is not int or code < 1 or not isinstance(manifest.get("versionName"), str) or not isinstance(manifest.get("changelog"), str):
            raise SystemExit("Invalid manifest")
        expected_url = f"https://stremio.imlucky.me/apk/watchparty-native-{code}.apk"
        if manifest.get("url") != expected_url:
            raise SystemExit("Unexpected update URL")
        apk = temporary / "watchparty-native.apk"
        with apk.open("rb") as source:
            digest = hashlib.file_digest(source, "sha256").hexdigest()
        if manifest.get("sha256") != digest or not zipfile.is_zipfile(apk):
            raise SystemExit("APK checksum or format is invalid")
        previous = destination / "latest.json"
        if previous.exists() and code < json.loads(previous.read_text())["versionCode"]:
            raise SystemExit("Refusing an older update")
        immutable = destination / f"watchparty-native-{code}.apk"
        if immutable.exists() and hashlib.file_digest(immutable.open("rb"), "sha256").hexdigest() != digest:
            raise SystemExit("Version already exists with a different checksum")
        for name, source in [(immutable.name, apk), ("watchparty-native.apk", apk), ("latest.json", temporary / "latest.json")]:
            staged = destination / f".{name}.new"
            shutil.copyfile(source, staged)
            staged.chmod(0o644)
            os.replace(staged, destination / name)
        print(f"Published WatchParty {manifest['versionName']} ({code}), sha256 {digest}")
