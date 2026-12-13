import hashlib
import importlib.util
import io
import json
from pathlib import Path
import tarfile
import tempfile
import unittest
import zipfile


SPEC = importlib.util.spec_from_file_location("receiver", Path(__file__).with_name("publish-native-update.py"))
RECEIVER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(RECEIVER)
FORMATS = {
    "png": b"\x89PNG\r\n\x1a\n",
    "webp": b"RIFF\x00\x00\x00\x00WEBP",
    "jpg": b"\xff\xd8\xff",
}


class PublishBannerTest(unittest.TestCase):
    def archive(self, urls=None, images=(), code=59):
        apk = io.BytesIO()
        with zipfile.ZipFile(apk, "w") as archive:
            archive.writestr("AndroidManifest.xml", "Test APK")
        apk = apk.getvalue()
        manifest = {
            "versionCode": code,
            "versionName": "0.1.50",
            "url": f"https://tandem.axolet.com/apk/tandem-{code}.apk",
            "sha256": hashlib.sha256(apk).hexdigest(),
            "changelog": "- Updated player.",
        }
        if urls is not None:
            manifest["banners"] = urls
        entries = [("tandem.apk", apk), ("latest.json", json.dumps(manifest).encode())]
        entries.extend(images)
        upload = io.BytesIO()
        with tarfile.open(fileobj=upload, mode="w") as archive:
            for name, content in entries:
                member = tarfile.TarInfo(name)
                member.size = len(content)
                archive.addfile(member, io.BytesIO(content))
        upload.seek(0)
        return upload

    def test_publishes_mixed_formats_and_retains_history(self):
        for count in (1, 3, 6):
            with self.subTest(count=count), tempfile.TemporaryDirectory() as directory:
                destination = Path(directory)
                files = [(f"{i}.{ext}", FORMATS[ext]) for i, ext in enumerate(list(FORMATS) * 2, 1)][:count]
                urls = [f"https://tandem.axolet.com/apk/banners/59-{name}" for name, _ in files]
                images = [("banner-" + name, data) for name, data in reversed(files)]
                RECEIVER.publish(self.archive(urls, images), destination)
                self.assertEqual(json.loads((destination / "latest.json").read_text())["banners"], urls)
                RECEIVER.publish(self.archive(code=60), destination)
                self.assertNotIn("banners", json.loads((destination / "latest.json").read_text()))
                for name, data in files:
                    self.assertEqual((destination / "banners" / ("59-" + name)).read_bytes(), data)

    def test_rejects_mismatches_and_unexpected_files_before_writing(self):
        url = "https://tandem.axolet.com/apk/banners/59-1.png"
        second = url.replace("1.png", "2.png")
        png = ("banner-1.png", FORMATS["png"])
        other = ("banner-2.png", FORMATS["png"])
        for urls, images in (
            (url, [png]), ([None], [png]), ([url], []), (None, [png]),
            ([url, second], [png]), ([url], [png, other]), ([url, second], [png, png]),
            ([second, url], [png, other]), ([url, url], [png, other]),
            ([url.replace("59", "58")], [png]), ([url.replace("tandem.axolet.com", "example.org")], [png]),
            ([url], [("banner-1.png", FORMATS["jpg"])]),
            ([url], [("banner-1.jpg", FORMATS["jpg"])]),
            ([url], [("banner.png", FORMATS["png"])]),
            ([url], [("banner-7.png", FORMATS["png"])]),
            ([url], [("../banner-1.png", FORMATS["png"])]),
            ([url], [("banner-1.png", FORMATS["png"] + bytes(RECEIVER.MAX_BANNER_BYTES))]),
            ([url] * 7, [(f"banner-{i}.png", FORMATS["png"]) for i in range(1, 7)] + [("banner-1.jpg", FORMATS["jpg"])]),
        ):
            with self.subTest(urls=urls, names=[name for name, _ in images]), tempfile.TemporaryDirectory() as directory:
                destination = Path(directory)
                with self.assertRaises(SystemExit):
                    RECEIVER.publish(self.archive(urls, images), destination)
                self.assertFalse((destination / "latest.json").exists())
                self.assertFalse((destination / "banners").exists())
