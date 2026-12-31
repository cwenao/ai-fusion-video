#!/usr/bin/env python3
"""用独立 Git 副本做真实反证。仅在 /tmp 创建测试仓库，保留验证器的证据。"""
import sys

sys.dont_write_bytecode = True
import os

os.environ["PYTHONDONTWRITEBYTECODE"] = "1"

import hashlib
import json
import shutil
import stat
import time
from pathlib import Path
import runpy
import subprocess
import tempfile
from types import SimpleNamespace
import unittest
import uuid

ROOT = Path(__file__).resolve().parents[1]
WEB = "ai-fusion-video-web"
MAIN = "ai-fusion-video/src/main/java/com/stonewu/fusion/"
VERIFY = "scripts/verify-ai-fusion-video"
ENV = dict(os.environ, PYTHONDONTWRITEBYTECODE="1", GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull)
IDS = {"afv-signoff-snapshot-approval", "afv-billing-freeze-unknown", "afv-mcp-project-workflow", "afv-wave8b3"}


class PathMatchingTest(unittest.TestCase):
    def test_temp_alias(self):
        # 在 Linux 也使用真实目录链接，既接受标准别名也拒绝意外重定向。
        api = runpy.run_path(str(ROOT / VERIFY))
        with tempfile.TemporaryDirectory(dir="/tmp") as tmp:
            root = Path(tmp).resolve()
            target = root / "private/tmp"
            target.mkdir(parents=True)
            alias = root / "tmp"
            alias.symlink_to(target)
            self.assertEqual(api["resolve_temp_alias"](alias, target), target)
            with self.assertRaises(api["Stop"]):
                api["resolve_temp_alias"](alias, root)
        self.assertEqual(api["temp_root"](), Path("/tmp").resolve())

    def test_container_ocr(self):
        api = runpy.run_path(str(ROOT / VERIFY))
        docker = (ROOT / "ai-fusion-video/Dockerfile").read_text()
        api["check_container_ocr"](docker)
        for item in ("fonts-noto-cjk", "tesseract-ocr ", "tesseract-ocr-chi-sim", "tesseract-ocr-eng",
                     "tesseract --list-langs", "grep -Fxq 'chi_sim'", "grep -Fxq 'eng'"):
            with self.subTest(missing=item), self.assertRaises(api["Stop"]) as error:
                api["check_container_ocr"](docker.replace(item, ""))
            self.assertEqual(error.exception.code, 10)

    def test_portable_freeze(self):
        with tempfile.TemporaryDirectory() as temp:
            repo = Path(temp)
            (repo / "scripts").mkdir()
            shutil.copyfile(ROOT / VERIFY, repo / VERIFY)
            script = repo / VERIFY
            data = repo / "one"
            data.write_bytes(b"a")
            script.chmod(0o755)
            data.chmod(0o644)
            for args in (["init", "-q"], ["add", "."], ["-c", "user.name=verify", "-c", "user.email=verify",
                                                       "commit", "-qm", "权限基线"]):
                subprocess.run(["git", *args], cwd=repo, env=ENV, check=True)
            snapshot = runpy.run_path(str(script))["snapshot"]
            baseline = snapshot()
            self.assertTrue(baseline["clean"])
            script.chmod(0o775)
            data.chmod(0o664)
            self.assertEqual(baseline, snapshot())
            data.chmod(0o755)
            self.assertNotEqual(baseline["live_worktree_sha256"], snapshot()["live_worktree_sha256"])
            data.chmod(0o644)
            data.write_bytes(b"b")
            self.assertNotEqual(baseline["live_worktree_sha256"], snapshot()["live_worktree_sha256"])

    def test_repository_segments(self):
        matches = runpy.run_path(str(ROOT / VERIFY))["matches"]
        for path, pattern, expected in [
            ("service/Access.java", "service/**/*Access*.java", True),
            ("service/a/b/UserAccessPolicy.java", "service/**/*Access*.java", True),
            ("service/a/b/User.java", "service/**/*Access*.java", False),
            ("service/a/b/User.java", "service/*/*.java", False),
            ("service/a/User.java", "service/*/*.java", True),
            ("service/a/User.java", "./service/a/", True),
            ("service/aa/User.java", "service/a", False),
        ]:
            with self.subTest(path=path, pattern=pattern):
                self.assertEqual(matches(path, pattern), expected)


class VerificationTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="afv-negative-", dir="/tmp")
        self.addCleanup(temp.cleanup)
        self.repo = Path(temp.name).resolve()
        with tempfile.TemporaryFile(dir="/tmp") as archive:
            subprocess.run(["git", "archive", "HEAD"], stdout=archive, cwd=ROOT, env=ENV, check=True)
            archive.seek(0)
            subprocess.run(["tar", "-xf", "-"], stdin=archive, cwd=self.repo, env=ENV, check=True)
        self.git("init", "-q")
        self.git("config", "maintenance.auto", "false")
        self.commit()
        self.base = self.git("rev-parse", "HEAD")
        self.modules = self.repo / WEB / "node_modules"
        self.modules.symlink_to(ROOT / WEB / "node_modules", target_is_directory=True)
        self.run_id = "self-" + uuid.uuid4().hex
        self.run_dir = Path("/tmp").resolve() / f"afv-verify-{os.getuid()}-{self.run_id}"

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.repo, env=ENV, text=True).strip()

    def commit(self):
        self.git("add", "-f", "--", ".", ":!" + WEB + "/node_modules")
        self.git("-c", "user.name=AFV", "-c", "user.email=afv@localhost", "commit", "-qm", "隔离故障夹具")

    def invoke(self, action, expected, *args, **env):
        proc = subprocess.run([VERIFY, action, "--base", self.base, "--run-id", self.run_id, *args],
                              cwd=self.repo, env=dict(ENV, **env), capture_output=True, text=True)
        self.assertEqual(proc.returncode, expected, proc.stderr + proc.stdout)
        return proc

    def result(self, expected, status, *args):
        proc = self.invoke("run", expected, *args)
        result = json.loads(proc.stdout)
        self.assertEqual(result["exit_code"], expected)
        self.assertEqual(result["status"], status)
        self.assertIs(result["doctor_before_write_passed"], True)
        self.assertEqual(result["cleanup"], "PASS")
        self.assertFalse((self.run_dir / "build").exists())
        self.assertEqual(self.git("status", "--porcelain", "-uall"), "")
        self.assertTrue(result["assertions"])
        self.assertEqual(json.loads((self.run_dir / "verification.json").read_text()), result)
        self.assertTrue(all(not Path(p).is_absolute() and ".." not in Path(p).parts
                            and (self.run_dir / p).is_file() for p in result["artifacts"]))
        self.assertNotIn(str(self.run_dir), proc.stdout)
        self.assertNotIn(str(self.repo), proc.stdout)
        freeze = json.loads((self.run_dir / "freeze.json").read_text())
        self.assertEqual(freeze["repo_root"], str(self.repo))
        self.assertEqual(freeze["verified_head"], self.git("rev-parse", "HEAD"))
        self.assertEqual(freeze["verified_tree_hash"], self.git("rev-parse", "HEAD^{tree}"))
        self.assertRegex(freeze["verified_worktree_sha256"], "^[0-9a-f]{64}$")
        self.assertEqual(freeze["run_id"], self.run_id)
        self.assertIs(freeze["worktree_dirty"], False)
        self.assertEqual(freeze["drive_sha256"], hashlib.sha256((self.run_dir / "drive.json").read_bytes()).hexdigest())
        self.assertEqual(freeze["verified"], freeze["current"])
        self.assertFalse(list(self.repo.rglob("*.pyc")))
        self.assertFalse(list(self.repo.rglob("__pycache__")))
        state = json.loads((self.run_dir / "state.json").read_text())
        print(self.run_dir, expected, state.get("plan", {}).get("expansion"), flush=True)
        return result, state

    def fault(self, reason, *failed):
        self.commit()
        result, state = self.result(10, "FAIL")
        self.assertEqual(set(state["plan"]["features"]), IDS)
        self.assertTrue(any(r.startswith(reason) for r in state["plan"]["expansion"]))
        self.assertCountEqual([a["id"] for a in result["assertions"] if a["status"] != "PASS"], failed)
        self.assertCountEqual([r["id"] for r in state["results"] if r["status"] == "FAIL"], failed)
        self.assertNotEqual(state["commands"]["backend"]["exit_code"], 0)

    def missing(self, expected, path):
        # 缺依赖时只能留下首检诊断，不能启动编译、测试或创建构建副本。
        before = self.git("status", "--porcelain", "-uall")
        start = time.monotonic()
        proc = self.invoke("doctor", 60, PATH=path)
        elapsed = time.monotonic() - start
        self.assertLess(elapsed, 2)
        report = json.loads(proc.stdout)
        self.assertIs(report["doctor_before_write_passed"], False)
        self.assertEqual({d["name"] for d in report["missing_dependencies"]}, expected)
        self.assertTrue(all(d["probe"] and not d["available"] for d in report["missing_dependencies"]))
        self.assertTrue({"java", "javac", "node", "npm", "pnpm", "git", "python3", "maven",
                         "ffmpeg", "ffprobe", "node_modules"} <= report["dependencies"].keys())
        for name in ("doctor.json", "state.json"):
            self.assertEqual(json.loads((self.run_dir / name).read_text()), report)
        self.assertEqual({p.name for p in self.run_dir.iterdir()}, {"state.json", "doctor.json"})
        self.assertEqual(before, self.git("status", "--porcelain", "-uall"))
        print(self.run_dir, round(elapsed, 3), report["missing_dependencies"], flush=True)

    def filtered_path(self, *omit):
        folder = self.repo / ".git/bin"
        folder.mkdir()
        for name in ("python3", "node", "npm", "pnpm", "git", "docker", "tar",
                     "javac", "java", "ffmpeg", "ffprobe"):
            if name not in omit:
                (folder / name).symlink_to(shutil.which(name))
        return str(folder)

    def test_missing_maven(self):
        (self.repo / "ai-fusion-video/mvnw").chmod(0o644)
        self.missing({"maven"}, self.filtered_path())

    def test_missing_media(self):
        self.missing({"ffmpeg", "ffprobe"}, self.filtered_path("ffmpeg", "ffprobe"))

    def test_missing_modules(self):
        self.modules.unlink()
        self.missing({"node_modules"}, ENV["PATH"])

    def test_wrapper_priority_and_private_output(self):
        # 将真实 Maven 放在 PATH 首位，仍须选择仓库 Wrapper，且宽松 umask 不得放开证据权限。
        deps = runpy.run_path(str(self.repo / VERIFY))["dependencies"]()
        binary = Path(deps["maven_distribution"]["path"])
        path = str(binary.parent) + os.pathsep + ENV["PATH"]
        self.assertEqual(shutil.which("mvn", path=path), str(binary))
        mask = os.umask(0o002)
        try:
            report = json.loads(self.invoke("doctor", 0, PATH=path).stdout)
        finally:
            os.umask(mask)
        self.assertEqual(report["dependencies"]["maven"]["path"], str(self.repo / "ai-fusion-video/mvnw"))
        self.assertEqual(report["missing_dependencies"], [])
        self.assertIs(report["doctor_before_write_passed"], True)
        self.assertEqual(stat.S_IMODE(self.run_dir.stat().st_mode), 0o700)
        self.assertEqual(self.run_dir.stat().st_uid, os.getuid())
        self.assertFalse(self.run_dir.is_symlink())
        self.assertFalse(list(self.repo.rglob("__pycache__")))
        self.assertFalse(list(self.repo.rglob("*.pyc")))

    def test_root_wrapper_and_system_maven(self):
        # 使用已缓存的真实 Maven 和原版 Wrapper，覆盖根目录优先及无 Wrapper 的仓库。
        api = runpy.run_path(str(self.repo / VERIFY))
        mvn = Path(api["dependencies"]()["maven_distribution"]["path"])
        backend = self.repo / "ai-fusion-video"
        wrapper = self.repo / "mvnw"
        shutil.copy2(backend / "mvnw", wrapper)
        shutil.copytree(backend / ".mvn", self.repo / ".mvn")
        self.commit()
        path = str(mvn.parent) + os.pathsep + ENV["PATH"]
        report = json.loads(self.invoke("doctor", 0, PATH=path).stdout)
        self.assertEqual(report["dependencies"]["maven"]["wrapper"], "mvnw")
        wrapper.chmod(0o644)
        (backend / "mvnw").chmod(0o644)
        self.commit()
        self.run_id = "self-" + uuid.uuid4().hex
        report = json.loads(self.invoke("doctor", 0, PATH=path).stdout)
        self.assertEqual(report["dependencies"]["maven"]["path"], str(mvn))
        self.assertNotIn("wrapper", report["dependencies"]["maven"])

    def test_crlf_checkout_keeps_raw_byte_anchor(self):
        # Git 可将两种检出字节映射到同一索引，验后仍必须识别仅换行变化。
        folder = self.repo / ".verification"
        (folder / ".gitattributes").write_text("sample.cmd text=auto eol=crlf\n")
        sample = folder / "sample.cmd"
        sample.write_bytes(b"echo test\r\n")
        self.commit()
        self.assertRegex(self.git("ls-files", "--eol", ".verification/sample.cmd"), r"^i/lf\s+w/crlf\b")
        api = runpy.run_path(str(self.repo / VERIFY))
        before = api["snapshot"]()
        self.assertIs(before["clean"], True)
        index = self.git("ls-files", "-s", ".verification/sample.cmd")
        sample.write_bytes(b"echo test\n")
        # 更新 Git 缓存的文件大小，确认换行差异没有产生新的索引对象。
        self.git("add", ".verification/sample.cmd")
        self.assertEqual(self.git("ls-files", "-s", ".verification/sample.cmd"), index)
        self.assertEqual(self.git("status", "--porcelain"), "")
        after = api["snapshot"]()
        self.assertIs(after["clean"], True)
        self.assertNotEqual(before["live_worktree_sha256"], after["live_worktree_sha256"])

    def test_dirty_before_doctor(self):
        with (self.repo / VERIFY).open("ab") as stream:
            stream.write(b"\n")
        report = json.loads(self.invoke("run", 30).stdout)
        self.assertIs(report["doctor_before_write_passed"], False)
        freeze = json.loads((self.run_dir / "freeze.json").read_text())
        self.assertIs(freeze["worktree_dirty"], True)
        self.assertIs(freeze["verified"]["clean"], False)
        self.assertFalse((self.run_dir / "build").exists())

    def map(self, *args, expected=0):
        # 覆盖 .git/index 及忽略文件。禁用可选 Git 锁后，读取变更不能刷新索引或创建输出。
        def files():
            return {p: p.lstat().st_mtime_ns for p in self.repo.rglob("*")}

        before = files()
        existing = set(self.run_dir.parent.glob(f"afv-verify-{os.getuid()}-*"))
        start = time.monotonic()
        proc = subprocess.run([VERIFY, "map", *args], cwd=self.repo, env=ENV, text=True, capture_output=True)
        elapsed = time.monotonic() - start
        self.assertEqual(proc.returncode, expected, proc.stderr + proc.stdout)
        self.assertLess(elapsed, 1)
        after = files()
        self.assertEqual([p for p in set(before) | set(after) if before.get(p) != after.get(p)], [])
        self.assertEqual(existing, set(self.run_dir.parent.glob(f"afv-verify-{os.getuid()}-*")))
        return json.loads(proc.stdout)

    def test_map(self):
        all_features = self.map("--all")
        self.assertEqual(set(all_features["features"]), IDS)
        self.assertEqual({f["id"] for f in all_features["scenarios"]}, IDS)
        self.assertIn("scripts/verify-ai-fusion-video", all_features["shared_core_paths"])
        args = ("--changed-from", self.base)
        empty = self.map(*args)
        self.assertEqual(empty["paths"], [])
        self.assertEqual(empty["expansion"], ["empty"])
        self.assertEqual(set(empty["features"]), IDS)
        normal = MAIN + "service/mcp/McpProjectValues.java"
        with (self.repo / normal).open("a") as stream:
            stream.write("\n")
        self.commit()
        narrow = self.map(*args)
        self.assertEqual(narrow["paths"], [normal])
        self.assertEqual(narrow["features"], ["afv-mcp-project-workflow"])
        self.assertEqual(narrow, self.map(*args))
        shared = MAIN + "service/mcp/McpProjectTools.java"
        with (self.repo / shared).open("a") as stream:
            stream.write("\n")
        self.git("add", shared)
        with (self.repo / VERIFY).open("a") as stream:
            stream.write("\n")
        (self.repo / "unmapped.txt").write_text("未跟踪")
        expanded = self.map(*args)
        self.assertEqual(expanded["paths"], sorted([normal, shared, VERIFY, "unmapped.txt"]))
        self.assertEqual(expanded["shared_core_hits"], sorted([shared, VERIFY]))
        self.assertEqual(expanded["unmapped_paths"], ["unmapped.txt"])
        self.assertEqual(set(expanded["features"]), IDS)
        for sha in ("HEAD", "f" * 40, "--help-me"):
            self.assertEqual(self.map("--changed-from", sha, expected=40)["exit_code"], 40)

    def test_controller_import(self):
        file = self.repo / MAIN / "controller/InjectedController.java"
        file.write_text("""package com.stonewu.fusion.controller;
import com.stonewu.fusion.mapper.team.TeamMemberMapper;
class InjectedController {
    TeamMemberMapper mapper;
}
""")
        self.fault("unmapped:", "architecture-boundaries")

    def test_lost_unknown_charge(self):
        file = self.repo / MAIN / "service/supervision/kernel/ChargeLedgerService.java"
        source = file.read_text()
        old = 'transition(key, UNKNOWN, "SUBMITTING", "ACCEPTED", ACCRUED);'
        self.assertEqual(source.count(old), 1)
        file.write_text(source.replace(old, old.replace("UNKNOWN", '"RELEASED"')))
        # 原单防重、配音渠道拒绝和分集钱包冻结均应检出错误释放。
        self.fault("shared:", "billing-freeze-readonly", "tts-voice", "episode-budget")

    def test_zero_scenarios_denied(self):
        file = self.repo / ".verification/feature-map.json"
        mapping = json.loads(file.read_text())
        mapping["features"] = []
        file.write_text(json.dumps(mapping))
        self.commit()
        self.result(40, "POLICY_DENIED")

    def test_no_writes_before_doctor(self):
        self.invoke("launch", 20)
        self.invoke("doctor", 40, SPRING_DATASOURCE_URL="jdbc:mysql://production/shared")
        self.invoke("doctor", 40, PYTHONDONTWRITEBYTECODE="0")
        self.assertFalse(self.run_dir.exists())

    def test_explicit_selection_cannot_hide_shared_changes(self):
        plan = runpy.run_path(str(self.repo / VERIFY))["plan"]
        args = SimpleNamespace(feature=["afv-mcp-project-workflow"], changed_paths=None, all=False, frontend=False)
        narrow = plan(args, self.base)
        self.assertEqual(narrow["features"], args.feature)
        self.assertIn("architecture-boundaries", narrow["tests"])
        self.assertIn("object-authorization", narrow["tests"])
        self.assertNotIn("billing-freeze-readonly", narrow["tests"])
        # 仅传场景时也要读取真实提交，避免选项掩盖共享核心或未映射的变更。
        for path, reason in [(MAIN + "service/mcp/McpProjectTools.java", "shared"),
                             (MAIN + "service/ProjectAccess.java", "shared"),
                             ("unmapped.txt", "unmapped")]:
            with self.subTest(path=path):
                base = self.git("rev-parse", "HEAD")
                with (self.repo / path).open("a") as file:
                    file.write("\n")
                self.commit()
                expanded = plan(args, base)
                self.assertEqual(set(expanded["features"]), IDS)
                self.assertEqual(expanded["expansion"], [reason + ":" + path])
        args.changed_paths = [MAIN + "service/supervision/DeliverySnapshotService.java"]
        self.assertEqual(set(plan(args, self.base)["features"]), IDS)
        args.feature = None
        args.changed_paths = [MAIN + "service/mcp/McpProjectValues.java"]
        self.assertEqual(plan(args, self.base)["features"], ["afv-mcp-project-workflow"])

    def test_drift_invalidates_launch_and_cleanup(self):
        self.invoke("doctor", 0)
        (self.repo / "unexpected").write_text("残留")
        self.invoke("launch", 30)
        result = json.loads(self.invoke("cleanup", 30).stdout)
        self.assertEqual(result["cleanup"], "FAIL")
        self.assertEqual(result["status"], "EVIDENCE_INVALID")
        self.assertTrue((self.repo / "unexpected").exists())
        self.assertIs(json.loads((self.run_dir / "freeze.json").read_text())["worktree_dirty"], True)

    def test_clean_empty_diff(self):
        result, state = self.result(0, "PASS")
        self.assertEqual(state["plan"]["expansion"], ["empty"])
        self.assertEqual(set(state["plan"]["features"]), IDS)
        self.assertTrue(all(a["status"] == "PASS" for a in result["assertions"]))


if __name__ == "__main__":
    unittest.main(verbosity=2)
