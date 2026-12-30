#!/usr/bin/env python3
"""用真实编码、解码与简体中文 OCR 检验采集器，无网络请求。"""
import copy
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from PIL import Image, ImageDraw, ImageFont

TOOL = Path(__file__).with_name("verify-milestone-a-episode.py")
FLAGS = {"FUSION_ALLOW_MOCK_PROVIDERS": "false", "FUSION_DISABLE_HEURISTIC_PASS": "true"}
LINE = "今天的天气很好"


class EvidenceTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.root = Path(cls.temp.name)
        image = Image.new("RGBA", (1920, 1080))
        draw = ImageDraw.Draw(image)
        draw.rectangle((0, 810, 1920, 1080), fill="black")
        font = subprocess.check_output(["fc-match", "-f", "%{file}", "Noto Sans CJK SC"]).decode()
        draw.text((960, 946), LINE, font=ImageFont.truetype(font, 76), fill="white", anchor="mm")
        image.save(cls.root / "subtitle.png")
        bill = dict(status="SETTLED", provider_code="cloud-video", submission_key="shoot-01",
                    provider_request_id="v-084e2e9b-630c", raw_usage_json={"duration": 2},
                    rate_card_version="v1", currency="CNY", accrued_units=None, actual_units=20,
                    external_billing_id="invoice-0753", terminal_state="CHARGED")
        fields = ["shoot-01", "cloud-video", "v-084e2e9b-630c", {"duration": 2}, "v1", "CNY", None, 20,
                  "invoice-0753", "CHARGED"]
        bill["billing_evidence_hash"] = hashlib.sha256(json.dumps(fields, separators=(",", ":")).encode()).hexdigest()
        cls.base = dict(runtime={key: val == "true" for key, val in FLAGS.items()}, bills=[bill], unresolved_freezes=0,
                        shots=[dict(shot_id=1, provider_url="https://api.minimax.io/v1/video_generation",
                                    provider_request_id=bill["provider_request_id"], dialogue=LINE, frames=48)],
                        target_frames=48)
        cls.encode("master")

    @classmethod
    def tearDownClass(cls):
        cls.temp.cleanup()

    @classmethod
    def encode(cls, kind):
        picture = "color=blue:s=1920x1080:r=24" if kind == "blue" else "testsrc2=s=1920x1080:r=24"
        audio = "anullsrc=cl=stereo:r=48000" if kind == "mute" else "sine=frequency=440:r=48000"
        gain = "10dB" if kind == "loud" else "5.8dB"
        scale = ",scale=640:360" if kind == "small" else ""
        overlay = "[0:v][1:v]overlay" if kind != "no-caption" else "[0:v]null"
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", picture, "-i", "subtitle.png",
                        "-f", "lavfi", "-i", audio, "-filter_complex", overlay + scale + "[v]", "-map", "[v]",
                        "-map", "2:a", "-af", "volume=" + gain, "-ac", "2", "-ar", "48000", "-t", "2",
                        "-c:v", "libx264", "-preset", "ultrafast", "-threads", "2", "-c:a", "aac", kind + ".mp4"],
                       cwd=cls.root, check=True, timeout=60)

    def check(self, data, error=None, kind="master", flags=FLAGS):
        data = copy.deepcopy(data)
        data["mp4"] = kind + ".mp4"
        data["master_sha256"] = hashlib.sha256((self.root / data["mp4"]).read_bytes()).hexdigest()
        path = self.root / "evidence.json"
        path.write_text(json.dumps(data))
        result = subprocess.run([sys.executable, TOOL, path], env={**os.environ, **flags},
                                capture_output=True, timeout=90)
        report = json.loads(result.stdout)
        self.assertEqual(result.returncode, int(error is not None), report)
        self.assertEqual(report.get("error"), error, report)
        self.assertEqual(report["status"], "PASS" if not error else "FAIL")
        if not error:
            self.assertEqual(len(report["subtitle_frames"]), 1)
            self.assertEqual(report["frames"], 48)
            print(json.dumps(report))

    def test_positive(self):
        self.check(self.base)

    def test_accrued(self):
        data = copy.deepcopy(self.base)
        bill = data["bills"][0]
        bill.update(status="ACCRUED_PENDING_RECONCILE", actual_units=None, accrued_units=20,
                    terminal_state=None, external_billing_id=None)
        receipt = b'["shoot-01","cloud-video","v-084e2e9b-630c",{"duration":2},"v1","CNY",20,null,null,null]'
        bill["billing_evidence_hash"] = hashlib.sha256(receipt).hexdigest()
        self.check(data)

    def test_requests_and_endpoints(self):
        for url in ("http://localhost", "https://127.0.0.1", "https://[::1]", "mock://endpoint",
                    "https://provider.local", "https://api.example.com"):
            with self.subTest(url=url):
                data = copy.deepcopy(self.base)
                data["shots"][0]["provider_url"] = url
                self.check(data, "INVALID_CLOUD_URL")
        data = copy.deepcopy(self.base)
        data["shots"][0]["provider_request_id"] = ""
        self.check(data, "INVALID_PROVIDER_REQUEST_ID")
        self.check(dict(self.base, shots=self.base["shots"] * 2), "DUPLICATE_SHOT_OR_REQUEST")

    def test_reject_unsettled_or_tampered(self):
        self.check(dict(self.base, unresolved_freezes=1), "UNRESOLVED_FREEZE")
        data = copy.deepcopy(self.base)
        data["bills"][0]["actual_units"] = 21
        self.check(data, "BILLING_HASH_MISMATCH")
        self.check(dict(self.base, bills=[]), "MISSING_BILL")
        self.check(dict(self.base, target_frames=49), "TARGET_FRAMES_MISMATCH")
        for key in FLAGS:
            self.check(self.base, "UNSAFE_" + key, flags={**FLAGS, key: "true" if FLAGS[key] == "false" else "false"})

    def test_real_negative_files(self):
        for kind, error in [("small", "INVALID_FORMAT"), ("loud", "INVALID_LOUDNESS"),
                            ("mute", "SILENT_OR_INCOMPLETE_METER"), ("blue", "BLACK_OR_SOLID_FRAME"),
                            ("no-caption", "CHINESE_SUBTITLE_MISMATCH")]:
            with self.subTest(kind=kind):
                self.encode(kind)
                self.check(self.base, error, kind)


if __name__ == "__main__":
    unittest.main(verbosity=2)
