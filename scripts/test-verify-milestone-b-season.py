#!/usr/bin/env python3
"""三集证据验真器回归，使用实际编码及 OCR 的离线样片。"""
import copy
import hashlib
import json
import os
from pathlib import Path
import runpy
import subprocess
import sys
import unittest

TOOL = Path(__file__).with_name("verify-milestone-b-season.py")
B = runpy.run_path(str(TOOL))
A = runpy.run_path(str(TOOL.with_name("test-verify-milestone-a-episode.py")))


class SeasonTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        fixture = A["EvidenceTests"]
        fixture.setUpClass()
        cls.addClassCleanup(fixture.tearDownClass)
        cls.root = fixture.root
        cls.episodes = []
        rows = []
        for i in range(1, 4):
            data = copy.deepcopy(fixture.base)
            name = "episode-" + str(i)
            # 无损重封装，三份独立媒体摘要。
            subprocess.run(["ffmpeg", "-v", "error", "-i", "master.mp4", "-c", "copy", "-metadata",
                            "title=" + name, name + ".mp4"], check=True, cwd=cls.root)
            bill = data["bills"][0]
            bill["provider_request_id"] += "-" + str(i)
            bill["submission_key"] += "-" + str(i)
            bill["external_billing_id"] += "-" + str(i)
            data["shots"][0].update(shot_id=i, provider_request_id=bill["provider_request_id"],
                                    renderTrackType=B["LAYERED"] if i == 2 else B["CLOUD"],
                                    asr="PASS", ocr="PASS", vlm="PASS")
            if i == 2:
                shot = data["shots"][0]
                del shot["provider_request_id"], shot["provider_url"]
                data["bills"] = []
                for role in ("first_frame", "voice"):
                    row = copy.deepcopy(bill)
                    for key in ("provider_request_id", "submission_key", "external_billing_id"):
                        row[key] += "-" + role
                    row["provider_code"] = "cloud-" + role
                    shot[role] = dict(provider_request_id=row["provider_request_id"],
                                      provider_url="https://api.minimax.io/v1/" + role)
                    data["bills"].append(row)
            for bill in data["bills"]:
                fields = [bill[k] for k in ("submission_key", "provider_code", "provider_request_id", "raw_usage_json",
                          "rate_card_version", "currency", "accrued_units", "actual_units", "external_billing_id", "terminal_state")]
                bill["billing_evidence_hash"] = hashlib.sha256(json.dumps(fields, sort_keys=True,
                                                                          separators=(",", ":")).encode()).hexdigest()
            data.update(episodeId=i, hardRed={key: 0 for key in B["RED"]}, mp4=name + ".mp4",
                        master_sha256=hashlib.sha256((cls.root / (name + ".mp4")).read_bytes()).hexdigest(),
                        cloudVideoRatio=int(i != 2), bTier25dRatio=int(i == 2),
                        cloudVideoDurationMs=2000 * (i != 2), bTier25dDurationMs=2000 * (i == 2))
            cls.episodes.append(data)
            rows.append(dict(episodeId=i, manifest=name + ".json", startMs=i * 100, endMs=1000 + i))
        digest = "ac" * 32
        cls.season = dict(episodes=rows, externalMcpCalls=80, mcpCallIds=list(range(80)), evidence=dict(
            burnRate=dict(code="BURN_RATE_BREAKER_TRIPPED", httpStatus=409, spent=70, limit=80,
                          quote=11, newDispatches=0, inFlightMaster="COMPLETED"),
            fence=dict(current=3, rejected=2, rowsWritten=0), resume=dict(hits=2, misses=1),
            redline=dict(shotId=2, attempts=2, recheck="PASS", rendered=[2], durationMs=6000, cacheHits=2,
                         beforeHash="01" * 32, afterHash="02" * 32),
            blastRadius=dict(protectedFrozenEpisodeIds=[1], affectedUnfrozenEpisodeIds=[2, 3],
                             refused="BLAST_RADIUS_CONFIRMATION_REQUIRED", confirmed=True,
                             estimatedIncrementalUnits=12, affectedShotCount=2, blastRadiusDigest=digest,
                             confirmedDigest=digest, frozenBefore={"1": digest}, frozenAfter={"1": digest},
                             ruleVersion=1, distinctRules=1)))

    def check(self, change=None, error=None, index=0):
        season, episodes = copy.deepcopy((self.season, self.episodes))
        if change:
            change(season, episodes[index])
        for row, data in zip(season["episodes"], episodes):
            (self.root / row["manifest"]).write_text(json.dumps(data))
        manifest = self.root / "season.json"
        manifest.write_text(json.dumps(season))
        proc = subprocess.run([sys.executable, TOOL, manifest], capture_output=True, timeout=90,
                              env={**os.environ, **A["FLAGS"]})
        report = json.loads(proc.stdout)
        self.assertEqual(proc.returncode, int(error is not None), report)
        self.assertEqual(report.get("error"), error, report)
        self.assertEqual(report["status"], "FAIL" if error else "PASS")
        if not error:
            self.assertEqual(len(report["episodes"]), 3)

    def test_actual_media(self):
        self.check()

    def test_layered_sources(self):
        for role in ("first_frame", "voice"):
            self.check(lambda s, e: e["shots"][0].pop(role), "MISSING_" + role.upper() + "_RECEIPT", 1)
            self.check(lambda s, e: e["shots"][0][role].update(provider_url="https://localhost/v"),
                       "INVALID_CLOUD_URL", 1)
            self.check(lambda s, e: e["shots"][0][role].update(provider_request_id="fake-0001"),
                       "INVALID_PROVIDER_REQUEST_ID", 1)
        self.check(lambda s, e: e["bills"].pop(), "MISSING_BILL", 1)
        self.check(lambda s, e: e["shots"][0].update(voice=e["shots"][0]["first_frame"]), "REUSED_REQUEST", 1)
        self.check(lambda s, e: e["shots"][0].pop("provider_url"), "KeyError")

    def test_scope(self):
        self.check(lambda s, e: s.update(externalMcpCalls=81), "MCP_CALL_LIMIT")
        self.check(lambda s, e: s["episodes"].pop(), "THREE_EPISODES")
        self.check(lambda s, e: s["episodes"][0].update(endMs=300), "NOT_CONCURRENT")
        self.check(lambda s, e: e["shots"][0].update(provider_url="https://127.0.0.1/v"), "INVALID_CLOUD_URL")
        self.check(lambda s, e: e["shots"][0].update(provider_request_id=""), "INVALID_PROVIDER_REQUEST_ID")
        for key in A["FLAGS"]:
            self.check(lambda s, e: e["runtime"].update({key: not e["runtime"][key]}), "UNSAFE_" + key)

    def test_quality_and_tracks(self):
        for key in B["RED"]:
            self.check(lambda s, e: e["hardRed"].update({key: 1}), "HARD_RED_QC")
        self.check(lambda s, e: e["shots"][0].update(asr="UNKNOWN"), "UNVERIFIED_QC")
        self.check(lambda s, e: e.update(cloudVideoRatio=.9), "TRACK_RATIO")
        self.check(lambda s, e: e.update(bTier25dDurationMs=1), "TRACK_DURATION")
        self.check(lambda s, e: e.update(master_sha256="0" * 64), "MASTER_HASH_MISMATCH")

    def test_injections(self):
        for key, field, value, code in [
                ("burnRate", "inFlightMaster", "KILLED", "BURN_RATE"), ("fence", "rowsWritten", 1, "FENCE"),
                ("resume", "hits", 0, "RESUME"), ("redline", "attempts", 3, "REDLINE"),
                ("redline", "durationMs", 16000, "REDLINE"), ("blastRadius", "frozenAfter", {}, "BLAST_RADIUS"),
                ("blastRadius", "confirmedDigest", "old", "BLAST_RADIUS")]:
            with self.subTest(field=field):
                self.check(lambda s, e: s["evidence"][key].update({field: value}), code + "_EVIDENCE")


if __name__ == "__main__":
    unittest.main()
