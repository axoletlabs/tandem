import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


SCRIPT = Path(__file__).with_name("create-update-manifest.py")


class ManifestNotesTest(unittest.TestCase):
    def create_manifest(self, changelog, version="0.1.50", banners=None):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            apk = root / "tandem.apk"
            apk.write_bytes(b"APK contents")
            notes = root / "CHANGELOG.md"
            notes.write_text(changelog, encoding="utf-8")
            if banners:
                banner_directory = root / "changelog" / "banners"
                banner_directory.mkdir(parents=True)
                for name, image in banners.items():
                    path = banner_directory / name
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.write_bytes(image)
            output = root / "latest.json"
            (root / "banner-6.jpg").write_bytes(b"stale")
            subprocess.run([
                sys.executable, str(SCRIPT), str(apk), "--version-code", "59",
                "--version-name", version, "--changelog", str(notes), "--output", str(output),
            ], check=True, capture_output=True)
            self.assertLessEqual(output.stat().st_size, 64 * 1024)
            manifest = json.loads(output.read_text())
            expected = {}
            for i, url in enumerate(manifest.get("banners", []), 1):
                suffix = Path(url).suffix
                expected[f"banner-{i}{suffix}"] = banners[f"{version}/{i}{suffix}"]
            self.assertEqual({p.name: p.read_bytes() for p in root.glob("banner-*")}, expected)
            self.assertNotIn("banner", manifest)
            return manifest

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

    def test_stages_current_images_in_number_order(self):
        manifest = self.create_manifest("Tandem 0.1.50", banners={
            "0.1.50/3.webp": b"third", "0.1.50/1.jpg": b"first", "0.1.50/2.png": b"second", "0.1.49/1.png": b"old",
        })
        self.assertEqual(manifest["banners"], [
            f"https://tandem.axolet.com/apk/banners/59-{name}" for name in ("1.jpg", "2.png", "3.webp")
        ])

    def test_omits_images_from_other_versions(self):
        self.assertNotIn("banners", self.create_manifest("Tandem 0.1.50", banners={"0.1.49/1.png": b"old"}))

    def test_single_and_six_images_both_use_lists(self):
        for count in (1, 6):
            images = {f"0.1.50/{i + 1}.png": b"image" for i in range(count)}
            self.assertEqual(len(self.create_manifest("Tandem 0.1.50", banners=images)["banners"]), count)

    def test_rejects_bad_names_gaps_duplicates_and_limits(self):
        for images in (
            {"0.1.50.png": b"old"},
            {"0.1.50/1.png": b"a", "0.1.50/1.jpg": b"b"},
            {"0.1.50/2.png": b"missing first"},
            {"0.1.50/1.gif": b"unsupported"},
            {"0.1.50/1.webp": b""},
            {"0.1.50/1.png": bytes(4 * 1024 * 1024 + 1)},
            {f"0.1.50/{i}.jpg": b"image" for i in range(1, 8)},
        ):
            with self.subTest(names=list(images)), self.assertRaises(subprocess.CalledProcessError):
                self.create_manifest("Tandem 0.1.50", banners=images)
