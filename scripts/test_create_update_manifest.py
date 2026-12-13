import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


SCRIPT = Path(__file__).with_name("create-update-manifest.py")


class ManifestNotesTest(unittest.TestCase):
    def create_manifest(self, changelog, version="0.1.50"):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            apk = root / "tandem.apk"
            apk.write_bytes(b"APK contents")
            notes = root / "CHANGELOG.md"
            notes.write_text(changelog, encoding="utf-8")
            output = root / "latest.json"
            subprocess.run([
                sys.executable, str(SCRIPT), str(apk), "--version-code", "59",
                "--version-name", version, "--changelog", str(notes), "--output", str(output),
            ], check=True)
            self.assertLessEqual(output.stat().st_size, 64 * 1024)
            return json.loads(output.read_text())

    def test_selects_only_the_named_release_in_the_existing_manifest_shape(self):
        manifest = self.create_manifest(
            "# Changelog\n\nTandem 0.1.51\n- Upcoming.\n\n## Tandem v0.1.50\n\n"
            "- Audio tracks.\n\nTandem 0.1.49\n- Earlier.\n" + "History. " * 20_000,
        )
        self.assertEqual(set(manifest), {"versionCode", "versionName", "url", "sha256", "changelog"})
        self.assertEqual(manifest["changelog"], "Tandem 0.1.50\n\n- Audio tracks.")

    def test_bounded_with_ascii_and_heavily_escaped_notes(self):
        for content in ("x", "😀", "\t"):
            with self.subTest(content=content):
                notes = self.create_manifest("Tandem 0.1.50\n- " + (content + "!") * 40_000)["changelog"]
                self.assertLessEqual(len(notes.encode("utf-16-le")) // 2, 32_000)
                self.assertTrue(notes.startswith("Tandem 0.1.50\n- " + content))
                self.assertTrue(notes.endswith("\n\n…"))

    def test_plain_notes_remain_compatible(self):
        self.assertEqual(self.create_manifest("\n- Updated player.\n")["changelog"], "- Updated player.")

    def test_does_not_send_notes_from_the_wrong_release(self):
        self.assertEqual(self.create_manifest("Tandem 0.1.49\n- Previous release.")["changelog"], "")

    def test_rejects_insecure_or_credential_bearing_base_url(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            apk = root / "tandem.apk"
            apk.write_bytes(b"APK contents")
            notes = root / "CHANGELOG.md"
            notes.write_text("Tandem 0.1.50\n- Note.\n", encoding="utf-8")
            output = root / "latest.json"
            for bad in ("http://tandem.axolet.com/apk", "https://user:pass@tandem.axolet.com/apk", "file:///tmp"):
                with self.subTest(base_url=bad):
                    result = subprocess.run([
                        sys.executable, str(SCRIPT), str(apk), "--version-code", "59",
                        "--version-name", "0.1.50", "--base-url", bad,
                        "--changelog", str(notes), "--output", str(output),
                    ], capture_output=True, text=True)
                    self.assertNotEqual(result.returncode, 0)
