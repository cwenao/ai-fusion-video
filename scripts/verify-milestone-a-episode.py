#!/usr/bin/env python3
"""离线复核单集云端回执、费用凭证及实际音画。仅读取指定目录内的文件，不向云商发请求。"""
import argparse
import hashlib
import ipaddress
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from fractions import Fraction
from urllib.parse import urlsplit


def require(condition, code):
    if not condition:
        raise ValueError(code)


def run(*command):
    result = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=300, check=False)
    require(result.returncode == 0, command[0] + "_FAILED")
    return result


def file_hash(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def local(root, name):
    path = (root / name).resolve()
    require(path.is_relative_to(root) and path.is_file(), "MISSING_ARTIFACT")
    return path


def identifier(value):
    require(isinstance(value, str) and re.fullmatch(r"[A-Za-z0-9_:.\-]{6,191}", value)
            and not re.search(r"(?i)(mock|stub|sample|placeholder|fixture|dummy|fake|localhost|^test|^0+$)", value),
            "INVALID_PROVIDER_REQUEST_ID")
    return value


def cloud(url):
    parsed = urlsplit(url)
    host = (parsed.hostname or "").lower().rstrip(".")
    require(parsed.scheme == "https" and parsed.username is None and not parsed.fragment
            and re.fullmatch(r"[a-z0-9.-]+", host) and "." in host and ".." not in host
            and not re.search(r"(?:^|[.-])(localhost|local|mock|stub|example|invalid|test|internal|placeholder)(?:[.-]|$)", host)
            and not re.search(r"(?:^|[.-])(nip|sslip)\.io$", host)
            and not re.search(r"(?i)(?:mock|stub|placeholder)", parsed.path), "INVALID_CLOUD_URL")
    try:
        address = ipaddress.ip_address(host)
    except ValueError:
        require(re.fullmatch(r"[a-z]{2,}", host.split(".")[-1]), "INVALID_CLOUD_URL")
    else:
        require(address.is_global, "INVALID_CLOUD_URL")
    require(parsed.port is None or parsed.port > 0, "INVALID_CLOUD_URL")


def verify_bills(data):
    require(type(data["unresolved_freezes"]) is int and data["unresolved_freezes"] == 0, "UNRESOLVED_FREEZE")
    receipts, keys = set(), set()
    for row in data["bills"]:
        rid = identifier(row["provider_request_id"])
        require(rid not in receipts and row["submission_key"] not in keys, "DUPLICATE_BILL")
        receipts.add(rid)
        keys.add(row["submission_key"])
        usage = row["raw_usage_json"]
        if isinstance(usage, str):
            usage = json.loads(usage)
        require(isinstance(usage, dict) and usage, "MISSING_USAGE")
        require(all(isinstance(row[k], str) and row[k].strip() for k in
                    ("submission_key", "provider_code", "rate_card_version", "currency")), "INCOMPLETE_BILL")
        if row["status"] == "SETTLED":
            require(row["external_billing_id"] and row["terminal_state"] == "CHARGED"
                    and type(row["actual_units"]) is int and row["actual_units"] >= 0, "MISSING_SETTLEMENT")
        else:
            require(row["status"] == "ACCRUED_PENDING_RECONCILE"
                    and type(row["accrued_units"]) is int and row["accrued_units"] >= 0, "UNRESOLVED_BILL")
        # 与 ChargeLedgerService.evidenceHash 的字段顺序和 CanvasJson 规范化规则一致。
        fields = [row["submission_key"], row["provider_code"], rid, usage, row["rate_card_version"],
                  row["currency"], row["accrued_units"], row["actual_units"], row["external_billing_id"], row["terminal_state"]]
        canonical = json.dumps(fields, sort_keys=True, separators=(",", ":"), ensure_ascii=False, allow_nan=False)
        require(hashlib.sha256(canonical.encode()).hexdigest() == row["billing_evidence_hash"], "BILLING_HASH_MISMATCH")
    return receipts


def frames_and_signal(video, start, count, line):
    seek = ("-ss", str(start / 24), "-i", str(video))
    result = run("ffmpeg", "-v", "error", *seek, "-frames:v", str(min(count, 8)),
                 "-vf", "crop=iw:ih*0.7:0:0,scale=96:54,format=gray", "-f", "rawvideo", "-")
    size = 96 * 54
    samples = [result.stdout[i:i + size] for i in range(0, len(result.stdout), size)]
    require(len(samples) >= 2 and all(max(s) - min(s) > 16 for s in samples), "BLACK_OR_SOLID_FRAME")
    require(any(sum(abs(a-b) for a, b in zip(samples[0], s)) / size > 0.15 for s in samples[1:]), "STATIC_FRAME")
    level = run("ffmpeg", "-nostdin", "-hide_banner", *seek, "-t", str(count / 24),
                "-vn", "-af", "volumedetect", "-f", "null", "-").stderr.decode()
    peak = re.search(r"max_volume:\s*(-?[0-9.]+) dB", level)
    require(peak and float(peak[1]) > -55, "SILENT_DIALOGUE" if line else "SILENT_AMBIENCE")
    if not line:
        return None
    capture = run("ffmpeg", "-v", "error", "-ss", str((start + count // 2) / 24), "-i", str(video),
                  "-vf", "crop=iw:ih/4:0:ih*3/4", "-frames:v", "1", "-f", "image2pipe", "-vcodec", "png", "-")
    ocr = subprocess.run(["tesseract", "stdin", "stdout", "-l", "chi_sim", "--psm", "6"],
                         input=capture.stdout, capture_output=True, timeout=30, check=True)
    observed = "".join(re.findall(r"[一-鿿]", ocr.stdout.decode()))
    expected = "".join(re.findall(r"[一-鿿]", line))
    require(expected and expected in observed, "CHINESE_SUBTITLE_MISMATCH")
    return hashlib.sha256(capture.stdout).hexdigest()


def verify(manifest, report, *, sources=lambda shot: (shot,)):
    root = manifest.resolve().parent
    data = json.loads(manifest.read_text(encoding="utf-8"))
    for flag, expected in [("FUSION_ALLOW_MOCK_PROVIDERS", "false"), ("FUSION_DISABLE_HEURISTIC_PASS", "true")]:
        require(os.environ.get(flag) == expected and data["runtime"][flag] is (expected == "true"), "UNSAFE_" + flag)
    receipts = verify_bills(data)
    shots = data["shots"]
    require(isinstance(shots, list) and shots, "MISSING_SHOTS")
    requests, ids = set(), set()
    frames = 0
    for shot in shots:
        require(shot["shot_id"] not in ids and shot["shot_id"], "DUPLICATE_SHOT_OR_REQUEST")
        evidence = sources(shot)
        require(evidence, "MISSING_RECEIPT")
        for source in evidence:
            rid = identifier(source["provider_request_id"])
            require(rid not in requests, "DUPLICATE_SHOT_OR_REQUEST")
            require(rid in receipts, "MISSING_BILL")
            cloud(source["provider_url"])
            requests.add(rid)
        ids.add(shot["shot_id"])
        require(type(shot["frames"]) is int and shot["frames"] > 1, "INVALID_SHOT_FRAMES")
        require(isinstance(shot["dialogue"], str), "MISSING_DIALOGUE_FIELD")
        frames += shot["frames"]
    require(type(data["target_frames"]) is int and frames == data["target_frames"], "TARGET_FRAMES_MISMATCH")
    video = local(root, data["mp4"])
    report["sha256"] = file_hash(video)
    require(report["sha256"] == data["master_sha256"], "MASTER_HASH_MISMATCH")
    probe = json.loads(run("ffprobe", "-v", "error", "-count_frames", "-show_streams", "-show_format",
                           "-of", "json", str(video)).stdout)
    visual, = [s for s in probe["streams"] if s["codec_type"] == "video"]
    audio, = [s for s in probe["streams"] if s["codec_type"] == "audio"]
    size = visual["width"], visual["height"]
    report.update(size=size, frames=frames, requests=len(requests), bills=len(receipts))
    require(size in [(1920, 1080), (1080, 1920)] and "mp4" in probe["format"]["format_name"], "INVALID_FORMAT")
    require(all(Fraction(visual[k]) == 24 for k in ("r_frame_rate", "avg_frame_rate")), "INVALID_FPS")
    require(int(visual["nb_read_frames"]) == frames and abs(float(visual["duration"]) * 24 - frames) < 0.01
            and abs(float(audio["duration"]) * 24 - frames) < 1, "DURATION_MISMATCH")
    require(int(audio["sample_rate"]) == 48000 and audio["channels"] == 2 and audio.get("channel_layout") == "stereo",
            "INVALID_AUDIO_FORMAT")
    meter = run("ffmpeg", "-xerror", "-hide_banner", "-nostdin", "-i", str(video),
                "-af", "ebur128=peak=true", "-f", "null", "-").stderr.decode()
    require("Summary:" in meter, "MISSING_METER_SUMMARY")
    summary = meter.rsplit("Summary:", 1)[1]
    loudness = re.search(r"I:\s*(-?[\d.]+) LUFS", summary)
    peak = re.search(r"Peak:\s*(-?[\d.]+) dBFS", summary)
    require(loudness and peak, "SILENT_OR_INCOMPLETE_METER")
    report.update(lufs=float(loudness[1]), dbtp=float(peak[1]), subtitle_frames=[])
    require(-17 <= report["lufs"] <= -15 and report["dbtp"] <= -1, "INVALID_LOUDNESS")
    start = 0
    for shot in shots:
        report["shot_id"] = shot["shot_id"]
        sample = frames_and_signal(video, start, shot["frames"], shot["dialogue"].strip())
        if sample:
            report["subtitle_frames"].append({"shot_id": shot["shot_id"], "sha256": sample})
        start += shot["frames"]
    del report["shot_id"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path, help="单集证据 JSON")
    args = parser.parse_args()
    report = {"status": "FAIL"}
    try:
        verify(args.manifest, report)
        report["status"] = "PASS"
    except (ValueError, TypeError, KeyError, OSError, subprocess.SubprocessError, ZeroDivisionError) as exc:
        report["error"] = str(exc) if isinstance(exc, (ValueError, KeyError)) else type(exc).__name__
    print(json.dumps(report, ensure_ascii=False))
    return int(report["status"] != "PASS")


if __name__ == "__main__":
    sys.exit(main())
