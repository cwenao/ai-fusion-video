#!/usr/bin/env python3
"""离线验真三集并发证据。每集 manifest 沿用里程碑 A 格式，追加逐镜轨道和独立质检结果。"""
import argparse
import json
import math
from pathlib import Path
import runpy
import subprocess
import sys

episode = runpy.run_path(str(Path(__file__).with_name("verify-milestone-a-episode.py")))
require = episode["require"]
cloud = episode["cloud"]
local = episode["local"]
CLOUD = "CLOUD_SYNC_VIDEO"
LAYERED = "B_TIER_LAYERED_25D"
RED = {"HARD_RED_" + code for code in ("MISSING_SHOT", "BLACK_OR_SILENT", "SUBTITLE_DEFECT",
                                       "IDENTITY_OR_VOICE_MISMATCH", "COMPLIANCE_VIOLATION")}


def integer(value, minimum=0):
    return type(value) is int and value >= minimum


def check_urls(value):
    if isinstance(value, dict):
        for key, field in value.items():
            if key.lower().endswith("url"):
                cloud(field)
            check_urls(field)
    elif isinstance(value, list):
        for item in value:
            check_urls(item)
    elif isinstance(value, str) and "://" in value:
        cloud(value)


def injection(data, shots, episodes):
    burn = data["burnRate"]
    require(burn["code"] == "BURN_RATE_BREAKER_TRIPPED" and burn["httpStatus"] == 409
            and integer(burn["limit"]) and integer(burn["spent"]) and integer(burn["quote"], 1)
            and burn["spent"] + burn["quote"] > burn["limit"] and burn["newDispatches"] == 0
            and burn["inFlightMaster"] == "COMPLETED", "BURN_RATE_EVIDENCE")
    fence = data["fence"]
    require(integer(fence["rejected"], 1) and integer(fence["current"], 1)
            and fence["rejected"] < fence["current"] and fence["rowsWritten"] == 0, "FENCE_EVIDENCE")
    resume = data["resume"]
    require(integer(resume["hits"], 1) and integer(resume["misses"], 1)
            and resume["hits"] + resume["misses"] <= len(shots), "RESUME_EVIDENCE")
    repair = data["redline"]
    require(repair["shotId"] in shots and integer(repair["attempts"], 1) and repair["attempts"] <= 2
            and repair["recheck"] == "PASS" and repair["rendered"] == [repair["shotId"]]
            and integer(repair["durationMs"]) and 5000 <= repair["durationMs"] <= 15000
            and integer(repair["cacheHits"], 1) and repair["cacheHits"] < len(shots)
            and repair["beforeHash"] != repair["afterHash"]
            and all(isinstance(repair[k], str) and len(bytes.fromhex(repair[k])) == 32
                    for k in ("beforeHash", "afterHash")), "REDLINE_EVIDENCE")
    impact = data["blastRadius"]
    frozen = set(impact["protectedFrozenEpisodeIds"])
    affected = set(impact["affectedUnfrozenEpisodeIds"])
    require(frozen and affected and frozen <= episodes and not frozen.intersection(affected)
            and impact["refused"] == "BLAST_RADIUS_CONFIRMATION_REQUIRED" and impact["confirmed"] is True
            and integer(impact["estimatedIncrementalUnits"], 1) and integer(impact["affectedShotCount"], 1)
            and len(bytes.fromhex(impact["blastRadiusDigest"])) == 32
            and impact["blastRadiusDigest"] == impact["confirmedDigest"]
            and set(impact["frozenBefore"]) == {str(key) for key in frozen}
            and impact["frozenBefore"] == impact["frozenAfter"]
            and all(len(bytes.fromhex(v)) == 32 for v in impact["frozenBefore"].values())
            and impact["ruleVersion"] == 1 and impact["distinctRules"] == 1, "BLAST_RADIUS_EVIDENCE")


def disclose(data):
    counts = {CLOUD: 0, LAYERED: 0}
    for shot in data["shots"]:
        track = shot["renderTrackType"]
        require(track in counts and integer(shot["frames"], 2), "INVALID_TRACK")
        counts[track] += shot["frames"]
        require(shot["vlm"] == "PASS" and (not shot["dialogue"].strip()
                or shot["asr"] == shot["ocr"] == "PASS"), "UNVERIFIED_QC")
    total = sum(counts.values())
    require(total > 0 and set(data["hardRed"]) == RED and all(integer(v) and v == 0
            for v in data["hardRed"].values()), "HARD_RED_QC")
    for key, track in (("cloudVideo", CLOUD), ("bTier25d", LAYERED)):
        ratio = data[key + "Ratio"]
        require(type(ratio) in (float, int) and math.isclose(ratio, counts[track] / total, abs_tol=1e-8),
                "TRACK_RATIO")
    ms = (total * 1000 + 12) // 24
    layered = (counts[LAYERED] * 1000 + 12) // 24
    require(data["cloudVideoDurationMs"] == ms - layered and data["bTier25dDurationMs"] == layered,
            "TRACK_DURATION")


def sources(shot):
    # 本地运镜只核对真实发生的云端工序。首帧必需，有对白时另需独立配音回执。
    if shot["renderTrackType"] == CLOUD:
        return (shot,)
    roles = ["first_frame"]
    if shot["dialogue"].strip() or "voice" in shot:
        roles.append("voice")
    for role in roles:
        source = shot.get(role)
        require(isinstance(source, dict) and source.get("provider_request_id") and source.get("provider_url"),
                "MISSING_" + role.upper() + "_RECEIPT")
    return tuple(shot[role] for role in roles)


def verify(path, report):
    root = path.resolve().parent
    data = json.loads(path.read_text())
    check_urls(data)
    calls = data["externalMcpCalls"]
    require(integer(calls, 1) and calls <= 80 and len(data["mcpCallIds"]) == calls
            and len(set(data["mcpCallIds"])) == calls, "MCP_CALL_LIMIT")
    rows = data["episodes"]
    ids = {r["episodeId"] for r in rows}
    require(len(rows) == len(ids) == 3 and all(integer(i, 1) for i in ids), "THREE_EPISODES")
    require(all(integer(r["startMs"]) and integer(r["endMs"]) for r in rows)
            and max(r["startMs"] for r in rows) < min(r["endMs"] for r in rows), "NOT_CONCURRENT")
    receipts, shots, hashes = set(), set(), set()
    manifests = []
    for row in rows:
        manifest = local(root, row["manifest"])
        item = json.loads(manifest.read_text())
        check_urls(item)
        require(item["episodeId"] == row["episodeId"] and item["master_sha256"] not in hashes, "REUSED_MASTER")
        hashes.add(item["master_sha256"])
        disclose(item)
        for shot in item["shots"]:
            require(shot["shot_id"] not in shots, "REUSED_REQUEST")
            shots.add(shot["shot_id"])
            for source in sources(shot):
                rid = episode["identifier"](source["provider_request_id"])
                require(rid not in receipts, "REUSED_REQUEST")
                receipts.add(rid)
        manifests.append(manifest)
    injection(data["evidence"], shots, ids)
    report.update(externalMcpCalls=calls, episodes=[], shots=len(shots))
    for manifest in manifests:
        result = {}
        episode["verify"](manifest, result, sources=sources)
        report["episodes"].append(result)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path)
    report = {"status": "FAIL"}
    try:
        verify(parser.parse_args().manifest, report)
        report["status"] = "PASS"
    except (ValueError, TypeError, KeyError, OSError, AttributeError, subprocess.SubprocessError, ArithmeticError) as exc:
        report["error"] = str(exc) if isinstance(exc, ValueError) else type(exc).__name__
    print(json.dumps(report, ensure_ascii=False))
    return int(report["status"] != "PASS")


if __name__ == "__main__":
    sys.exit(main())
