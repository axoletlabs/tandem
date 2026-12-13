#!/usr/bin/env python3
"""Restricted SSH receiver. Accept APKs, a manifest and optional release images on stdin.

Install on the delivery server as /usr/local/bin/tandem-publish.
Use as a forced command on a dedicated SSH key; no shell or SCP access is needed.
The manifest is replaced last and points at immutable versioned APKs.

Identity changes (another package name or signing key) cannot be installed over the old app, so
they are refused unless the receiver runs with TANDEM_IDENTITY_CHANGE=1 and the published
manifest carried identityNotice. Sequence for such a release:

  1. publish the last build on the old identity with --identity-notice on its manifest;
  2. wait until that notice build is out;
  3. run the receiver once with TANDEM_IDENTITY_CHANGE=1 for the new-identity build.
"""
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import sys
import tarfile
import tempfile
from urllib.parse import urlparse
import zipfile

# Allowed one-time resets of the versionCode line: (currently published, new). The published
# 3001-3005 line was retired in favour of 10, 11, 12, ... so the first release of the new line
# is legitimately lower. Every other downgrade stays refused.
LINE_RESETS = {(3005, 10), (3004, 10)}

# An identity change (another package or another signing key) cannot be installed over the old
# app. Accepting one is a deliberate act on the delivery server, never something a CI job can do
# by accident: the receiver runs with this variable set only for that publish.
IDENTITY_CHANGE_ENV = "TANDEM_IDENTITY_CHANGE"


def identity_of(manifest):
    """The app identity a manifest claims, or None when it claims none (older manifests)."""
    package, signer = manifest.get("packageName"), manifest.get("signerSha256")
    if isinstance(package, str) and isinstance(signer, str):
        return package, signer
    return None

MAX_BANNER_BYTES = 4 * 1024 * 1024
BANNER_FILES = {f"banner-{n}.{ext}" for n in range(1, 7) for ext in ("png", "jpg", "webp")}
BANNER_BASE_URL = "https://tandem.axolet.com/apk/banners"


def banner_format(path):
    with path.open("rb") as source:
        header = source.read(12)
    if header.startswith(b"\x89PNG\r\n\x1a\n"):
        return "png"
    if header.startswith(b"RIFF") and header[8:12] == b"WEBP":
        return "webp"
    if header.startswith(b"\xff\xd8\xff"):
        return "jpg"
    return None


def validate_banners(manifest, code, names, temporary):
    urls = manifest.get("banners", [])
    uploaded = names & BANNER_FILES
    if "banner" in manifest or not isinstance(urls, list) or len(urls) > 6 or len(urls) != len(uploaded):
        raise SystemExit("Expected a matching list of up to 6 banners")
    result = []
    for index, url in enumerate(urls, 1):
        allowed = {f"{BANNER_BASE_URL}/{code}-{index}.{ext}": ext for ext in ("png", "webp", "jpg")}
        ext = allowed.get(url) if isinstance(url, str) else None
        name = f"banner-{index}.{ext}"
        if name not in uploaded or banner_format(temporary / name) != ext:
            raise SystemExit("Release banner URL, upload or format is invalid")
        result.append((f"banners/{code}-{index}.{ext}", temporary / name))
    return result


def publish(stream, destination):
    destination.mkdir(exist_ok=True, parents=True)
    maximum = 250 * 1024 * 1024
    limits = {"tandem.apk": maximum, "tandem-armv7.apk": maximum,
              "latest.json": 64 * 1024, **dict.fromkeys(BANNER_FILES, MAX_BANNER_BYTES)}
    with (destination / ".tandem-publish.lock").open("w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        with tempfile.TemporaryDirectory(prefix="tandem-publish-") as temporary:
            temporary = Path(temporary)
            names = set()
            with tarfile.open(fileobj=stream, mode="r|*") as archive:
                for member in archive:
                    if member.name not in limits or not member.isfile() or member.name in names:
                        raise SystemExit("Unexpected upload entry")
                    if member.name in BANNER_FILES and len(names & BANNER_FILES) >= 6:
                        raise SystemExit("At most 6 banners are allowed")
                    if member.size > limits[member.name]:
                        raise SystemExit("Upload exceeds size limit")
                    names.add(member.name)
                    source = archive.extractfile(member)
                    with (temporary / member.name).open("wb") as output:
                        shutil.copyfileobj(source, output, length=65536)
            if "tandem.apk" not in names or "latest.json" not in names:
                raise SystemExit("APK and manifest are both required")
            manifest = json.loads((temporary / "latest.json").read_text())
            code = manifest.get("versionCode")
            if type(code) is not int or code < 1 or not isinstance(manifest.get("versionName"), str) or not isinstance(manifest.get("changelog"), str):
                raise SystemExit("Invalid manifest")
            package, signer = manifest.get("packageName"), manifest.get("signerSha256")
            if (package is None) != (signer is None):
                raise SystemExit("Manifest names half an identity")
            if package is not None:
                if not isinstance(package, str) or not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+", package):
                    raise SystemExit("Invalid package name")
                if not isinstance(signer, str) or not re.fullmatch(r"[0-9a-f]{64}", signer):
                    raise SystemExit("Invalid signing certificate digest")
            page = manifest.get("pageUrl")
            if page is not None:
                parsed_page = urlparse(page) if isinstance(page, str) else None
                if parsed_page is None or parsed_page.scheme != "https" or not parsed_page.netloc or parsed_page.username or parsed_page.password:
                    raise SystemExit("Update page must be a secure HTTPS address")
            accepted_urls = {
                f"https://{host}/apk/tandem-{code}.apk"
                for host in ("tandem.axolet.com",)
            }
            if manifest.get("url") not in accepted_urls:
                raise SystemExit("Unexpected update URL")
            apk = temporary / "tandem.apk"
            with apk.open("rb") as source:
                digest = hashlib.file_digest(source, "sha256").hexdigest()
            if manifest.get("sha256") != digest or not zipfile.is_zipfile(apk):
                raise SystemExit("APK checksum or format is invalid")
            alt = temporary / "tandem-armv7.apk"
            alt_url = manifest.get("urlArmv7")
            if alt_url is not None:
                accepted_alt = {
                    f"https://{host}/apk/tandem-{code}-armv7.apk"
                    for host in ("tandem.axolet.com",)
                }
                if alt_url not in accepted_alt:
                    raise SystemExit("Unexpected 32-bit update URL")
                if not alt.exists():
                    raise SystemExit("The manifest names a 32-bit APK that was not uploaded")
                with alt.open("rb") as source:
                    alt_digest = hashlib.file_digest(source, "sha256").hexdigest()
                if manifest.get("sha256Armv7") != alt_digest or not zipfile.is_zipfile(alt):
                    raise SystemExit("32-bit APK checksum or format is invalid")
            banners = validate_banners(manifest, code, names, temporary)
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
                # A different package or signing key is a different app; installed builds cannot
                # take it as an update. Only accept it after the old line shipped its notice.
                old_identity, new_identity = identity_of(published), identity_of(manifest)
                if old_identity and new_identity and old_identity != new_identity:
                    if os.environ.get(IDENTITY_CHANGE_ENV) != "1":
                        raise SystemExit(
                            "Refusing an app identity change: enable TANDEM_IDENTITY_CHANGE=1 on the "
                            "receiver for this one publish"
                        )
                    if published.get("identityNotice") is not True:
                        raise SystemExit(
                            "Refusing an app identity change: publish the last build on the old "
                            "identity with its manual-install notice first"
                        )
                    print(f"App identity change {old_identity} -> {new_identity}", file=sys.stderr)
                # The newest release may be rebuilt and republished before anyone installs it (a
                # failed client fix, a retried job). Older versions are history and stay immutable.
                same_release = code == published["versionCode"]
            immutable = destination / f"tandem-{code}.apk"
            if immutable.exists() and hashlib.file_digest(immutable.open("rb"), "sha256").hexdigest() != digest:
                if not same_release:
                    raise SystemExit("Version already exists with a different checksum")
                print(f"Replacing the current {code} build with a new checksum", file=sys.stderr)
            uploads = [(immutable.name, apk), ("tandem.apk", apk), ("latest.json", temporary / "latest.json")]
            if alt_url is not None:
                alt_immutable = destination / f"tandem-{code}-armv7.apk"
                uploads = [
                    (alt_immutable.name, alt),
                    ("tandem-armv7.apk", alt),
                ] + uploads
            for banner_name, banner in banners:
                banner_destination = destination / banner_name
                if banner_destination.exists() and not same_release and banner_destination.read_bytes() != banner.read_bytes():
                    raise SystemExit("Version already exists with a different banner")
            uploads = banners + uploads
            for name, source in uploads:
                target = destination / name
                target.parent.mkdir(exist_ok=True, parents=True)
                staged = target.with_name(f".{target.name}.new")
                shutil.copyfile(source, staged)
                staged.chmod(0o644)
                os.replace(staged, target)
            print(f"Published Tandem {manifest['versionName']} ({code}), sha256 {digest}")


if __name__ == "__main__":
    publish(sys.stdin.buffer, Path("/srv/tandem-apk"))
