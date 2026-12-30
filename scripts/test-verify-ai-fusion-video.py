#!/usr/bin/env python3
"""用独立 Git 副本做真实反证。仅在 /tmp 创建测试仓库，保留验证器的证据。"""
import json
import os
from pathlib import Path
import runpy
import subprocess
import sys
import tempfile
from types import SimpleNamespace
import unittest
import uuid

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
MAIN = "ai-fusion-video/src/main/java/com/stonewu/fusion/"
VERIFY = "scripts/verify-ai-fusion-video"
ENV = dict(os.environ, PYTHONDONTWRITEBYTECODE="1", GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull)
IDS = {"afv-signoff-snapshot-approval", "afv-billing-freeze-unknown", "afv-mcp-project-workflow"}


class PathMatchingTest(unittest.TestCase):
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
        self.repo = Path(temp.name)
        with tempfile.TemporaryFile(dir="/tmp") as archive:
            subprocess.run(["git", "archive", "HEAD"], stdout=archive, cwd=ROOT, env=ENV, check=True)
            archive.seek(0)
            subprocess.run(["tar", "-xf", "-"], stdin=archive, cwd=self.repo, env=ENV, check=True)
        self.git("init", "-q")
        self.commit()
        self.base = self.git("rev-parse", "HEAD")
        self.run_id = "self-" + uuid.uuid4().hex
        self.run_dir = Path("/tmp") / f"afv-verify-{os.getuid()}-{self.run_id}"

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.repo, env=ENV, text=True).strip()

    def commit(self):
        self.git("add", "-f", ".")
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
        self.assertTrue(all(Path(p).is_file() for p in result["artifacts"]))
        state = json.loads((self.run_dir / "state.json").read_text())
        print(self.run_dir, expected, state.get("plan", {}).get("expansion"), flush=True)
        return result, state

    def fault(self, failed, reason):
        self.commit()
        result, state = self.result(10, "FAIL")
        self.assertEqual(set(state["plan"]["features"]), IDS)
        self.assertTrue(any(r.startswith(reason) for r in state["plan"]["expansion"]))
        self.assertEqual([a["id"] for a in result["assertions"] if a["status"] != "PASS"], [failed])
        self.assertEqual(state["results"][failed]["status"], "FAIL")
        self.assertNotEqual(state["commands"]["backend"]["exit_code"], 0)

    def test_controller_import(self):
        file = self.repo / MAIN / "controller/InjectedController.java"
        file.write_text("""package com.stonewu.fusion.controller;
import com.stonewu.fusion.mapper.team.TeamMemberMapper;
class InjectedController {
    TeamMemberMapper mapper;
}
""")
        self.fault("architecture-boundaries", "unmapped:")

    def test_lost_unknown_charge(self):
        file = self.repo / MAIN / "service/supervision/kernel/ChargeLedgerService.java"
        source = file.read_text()
        old = 'transition(key, UNKNOWN, "SUBMITTING", "ACCEPTED");'
        self.assertEqual(source.count(old), 1)
        file.write_text(source.replace(old, 'transition(key, "RELEASED", "SUBMITTING", "ACCEPTED");'))
        self.fault("billing-freeze-readonly", "shared:")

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

    def test_clean_empty_diff(self):
        result, state = self.result(0, "PASS")
        self.assertEqual(state["plan"]["expansion"], ["empty"])
        self.assertEqual(set(state["plan"]["features"]), IDS)
        self.assertTrue(all(a["status"] == "PASS" for a in result["assertions"]))


if __name__ == "__main__":
    unittest.main(verbosity=2)
