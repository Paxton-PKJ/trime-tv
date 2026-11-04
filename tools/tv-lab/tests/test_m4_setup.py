"""Offline safety and evidence tests; never contacts ADB."""
import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
spec = importlib.util.spec_from_file_location("m4_setup", ROOT / "m4_setup.py")
m4 = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m4)

SELF = "test.tv/.ime.core.TrimeInputMethodService"
BASE = "system.keyboard/.Ime"


class Adb:
    def __init__(self):
        self.default = BASE
        self.enabled = BASE + ";7"
        self.hard = "0"
        self.forward = {"tcp:7000": "tcp:8000"}
        self.reverse = {}
        self.calls = []
        self.fail_restore = False

    def __call__(self, command, **kwargs):
        args = command[3:]
        self.calls.append(args)
        value = ""
        rc = 0
        if args[:4] == ["shell", "settings", "get", "secure"]:
            value = {"default_input_method": self.default,
                     "enabled_input_methods": self.enabled,
                     "show_ime_with_hard_keyboard": self.hard}[args[4]]
        elif args[:4] == ["shell", "settings", "put", "secure"]:
            if args[4] == "enabled_input_methods":
                self.enabled = args[5]
            elif args[4] == "show_ime_with_hard_keyboard":
                self.hard = args[5]
        elif args[:3] == ["shell", "ime", "enable"]:
            if args[3] not in self.enabled.split(":"):
                self.enabled += ":" + args[3]
        elif args[:3] == ["shell", "ime", "set"]:
            if self.fail_restore and args[3] == BASE:
                rc = 1
            else:
                self.default = args[3]
        elif args[:3] == ["shell", "ime", "list"]:
            value = BASE + "\n" + SELF
        elif args[:3] == ["shell", "pm", "path"]:
            value = "package:/data/app/test.tv/base.apk"
        elif args[:3] == ["shell", "dumpsys", "activity"]:
            value = "mResumedActivity: ActivityRecord{a u0 system.home/.Home t1} "
        elif args[:3] == ["shell", "getprop", "ro.build.version.sdk"]:
            value = "29"
        elif args[:3] == ["shell", "dumpsys", "meminfo"]:
            value = " TOTAL PSS: 12345 TOTAL RSS: 34567\n"
        elif args[0] in ("forward", "reverse"):
            table = self.forward if args[0] == "forward" else self.reverse
            if args[1] == "--list":
                value = "\n".join("serial " + key + " " + val for key, val in table.items())
            elif args[1] == "--no-rebind":
                if args[2] in table:
                    rc = 1
                else:
                    table[args[2]] = args[3]
            elif args[1] == "--remove":
                table.pop(args[2], None)
        return subprocess.CompletedProcess(command, rc, value.encode(), b"private text and token must not be logged")


class M4SafetyTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.adb = Adb()

    def lab(self, scenario="recovery", extra=()):
        args = m4.parse_args(["--serial", "serial", "--scenario", scenario,
                              "--output", str(Path(self.tmp.name) / "run"),
                              "--package", "test.tv", *extra])
        return m4.M4Lab(args, runner=self.adb)

    def result(self, lab):
        return json.loads((lab.out / "result.json").read_text(encoding="utf-8"))

    def test_failure_cancellation_and_unexpected_exception_always_restore(self):
        for exception, result in [(AssertionError("body secret"), "fail"),
                                  (KeyboardInterrupt(), "cancelled"),
                                  (RuntimeError("token secret"), "error")]:
            with self.subTest(exception=type(exception).__name__):
                with tempfile.TemporaryDirectory() as temp:
                    args = m4.parse_args(["--serial", "serial", "--scenario", "recovery",
                                          "--output", str(Path(temp) / "run"), "--package", "test.tv"])
                    adb = Adb()
                    lab = m4.M4Lab(args, runner=adb)
                    def work():
                        lab.select_target()
                        lab.mapping("forward", "tcp:9000", "tcp:9001")
                        lab.mapping("reverse", "tcp:9002", "tcp:9003")
                        raise exception
                    with patch.object(lab, "perform", side_effect=work):
                        self.assertNotEqual(lab.run(), 0)
                    evidence = self.result(lab)
                    self.assertEqual(evidence["result"], result)
                    self.assertEqual(evidence["restoration"]["result"], "pass")
                    self.assertEqual(adb.default, BASE)
                    self.assertEqual(adb.enabled, BASE + ";7")
                    self.assertEqual(adb.forward, {"tcp:7000": "tcp:8000"})
                    self.assertEqual(adb.reverse, {})
                    self.assertNotIn("secret", (lab.out / "result.json").read_text())

    def test_restore_failure_preserves_actual_state_and_overrides_success(self):
        lab = self.lab()
        def work():
            lab.select_target()
            self.adb.fail_restore = True
        with patch.object(lab, "perform", side_effect=work):
            self.assertEqual(lab.run(), 1)
        result = self.result(lab)
        self.assertEqual(result["result"], "restore-failed")
        self.assertEqual(result["observedDefaultAfter"], SELF)
        self.assertEqual(result["restoration"]["actual"]["default_input_method"], SELF)

    def test_subprocess_failure_timeout_and_cancellation_restore_partial_mutation(self):
        for failure in ("exit", "timeout", "cancel"):
            with self.subTest(failure=failure), tempfile.TemporaryDirectory() as temp:
                args = m4.parse_args(["--serial", "serial", "--scenario", "recovery",
                                      "--output", str(Path(temp) / "run"), "--package", "test.tv"])
                adb = Adb()
                fired = False
                def runner(command, **kwargs):
                    nonlocal fired
                    response = adb(command, **kwargs)
                    if command[3:6] == ["shell", "ime", "set"] and command[-1] == SELF and not fired:
                        fired = True
                        if failure == "exit":
                            return subprocess.CompletedProcess(command, 1, b"", b"private-token")
                        if failure == "timeout":
                            raise subprocess.TimeoutExpired(command, 90)
                        raise KeyboardInterrupt()
                    return response
                lab = m4.M4Lab(args, runner=runner)
                lab.run()
                self.assertTrue(fired)
                self.assertEqual(adb.default, BASE)
                self.assertEqual(adb.enabled, BASE + ";7")
                self.assertEqual(self.result(lab)["restoration"]["result"], "pass")

    def test_cancelled_mapping_creation_is_not_falsely_claimed(self):
        lab = self.lab()
        original = self.adb
        def runner(command, **kwargs):
            result = original(command, **kwargs)
            if command[3:5] == ["forward", "--no-rebind"]:
                raise KeyboardInterrupt()
            return result
        lab.runner = runner
        with patch.object(lab, "perform", side_effect=lambda: lab.mapping("forward", "tcp:9000", "tcp:9001")):
            lab.run()
        self.assertEqual(self.result(lab)["result"], "restore-failed")
        self.assertEqual(self.result(lab)["scenarioResult"], "cancelled")
        self.assertEqual(self.adb.forward["tcp:9000"], "tcp:9001")
        self.assertEqual(self.result(lab)["forwarding"]["owned"], [])

    def test_every_mapping_creation_failure_tracks_uncertain_actual_mapping(self):
        for kind in ("forward", "reverse"):
            for failure in ("nonzero", "called-process-error", "generic-exception"):
                for origin in ("applied-command", "foreign-same-target", "foreign-other-target"):
                    with self.subTest(kind=kind, failure=failure, origin=origin), tempfile.TemporaryDirectory() as temp:
                        args = m4.parse_args(["--serial", "serial", "--scenario", "recovery",
                                              "--output", str(Path(temp) / "run"), "--package", "test.tv"])
                        adb = Adb()
                        local, remote = "tcp:9000", "tcp:9001"
                        actual_remote = "tcp:9999" if origin == "foreign-other-target" else remote
                        table = adb.forward if kind == "forward" else adb.reverse
                        def runner(command, **kwargs):
                            if command[3:5] == [kind, "--no-rebind"]:
                                if origin.startswith("foreign"):
                                    # A shared client wins the race after --list,
                                    # potentially using the same requested target.
                                    table[local] = actual_remote
                                response = adb(command, **kwargs)
                                if failure == "nonzero":
                                    return subprocess.CompletedProcess(command, 1, b"", b"private-token")
                                if failure == "called-process-error":
                                    raise subprocess.CalledProcessError(1, command)
                                raise OSError("private-token")
                            return adb(command, **kwargs)
                        lab = m4.M4Lab(args, runner=runner)
                        def work():
                            lab.select_target()
                            lab.mapping(kind, local, remote)
                        with patch.object(lab, "perform", side_effect=work), patch.object(lab, "provenance", return_value={}):
                            self.assertEqual(lab.run(), 1)
                        result = self.result(lab)
                        self.assertEqual(result["result"], "restore-failed")
                        self.assertEqual(result["scenarioResult"], "error")
                        self.assertEqual(result["forwarding"]["owned"], [])
                        self.assertEqual(result["forwarding"]["uncertain"], [{"kind": kind, "local": local, "remote": remote}])
                        self.assertIn(local + " " + actual_remote, result["restoration"]["actual"][kind])
                        self.assertIn("mapping-creation-outcome-unknown", result["restoration"]["errors"])
                        self.assertEqual(table[local], actual_remote)
                        self.assertFalse(any("--remove" in call for call in adb.calls))
                        self.assertEqual(adb.default, BASE)
                        self.assertEqual(adb.enabled, BASE + ";7")
                        self.assertNotIn("private-token", json.dumps(result))

    def test_foreign_enabled_change_is_not_overwritten(self):
        lab = self.lab()
        def work():
            lab.select_target()
            self.adb.enabled += ":other.keyboard/.Ime"
        with patch.object(lab, "perform", side_effect=work):
            lab.run()
        self.assertIn("other.keyboard/.Ime", self.adb.enabled)
        self.assertNotIn(SELF, self.adb.enabled)
        self.assertEqual(self.result(lab)["result"], "restore-failed")

    def test_manual_system_page_switch_restores_without_select_target_step(self):
        lab = self.lab()
        def work():
            self.adb.default = SELF
            self.adb.enabled += ":" + SELF
        with patch.object(lab, "perform", side_effect=work):
            lab.run()
        self.assertEqual(self.adb.default, BASE)
        self.assertEqual(self.adb.enabled, BASE + ";7")
        self.assertEqual(self.result(lab)["restoration"]["result"], "pass")

    def test_foreign_subtype_change_is_not_overwritten(self):
        lab = self.lab()
        def work():
            lab.select_target()
            self.adb.enabled = self.adb.enabled.replace(";7", ";8")
        with patch.object(lab, "perform", side_effect=work):
            lab.run()
        self.assertIn(";8", self.adb.enabled)
        self.assertNotIn(SELF, self.adb.enabled)
        self.assertEqual(self.result(lab)["result"], "restore-failed")

    def test_rebound_owned_mapping_is_not_removed(self):
        lab = self.lab()
        def work():
            lab.mapping("forward", "tcp:9000", "tcp:9001")
            self.adb.forward["tcp:9000"] = "tcp:9999"
        with patch.object(lab, "perform", side_effect=work):
            lab.run()
        self.assertEqual(self.adb.forward["tcp:9000"], "tcp:9999")
        self.assertEqual(self.result(lab)["result"], "restore-failed")

    def test_existing_mapping_cannot_be_claimed_or_removed(self):
        lab = self.lab()
        with patch.object(lab, "perform", side_effect=lambda: lab.mapping("forward", "tcp:7000", "tcp:9999")):
            lab.run()
        self.assertEqual(self.adb.forward, {"tcp:7000": "tcp:8000"})
        self.assertFalse(any("--remove" in call for call in self.adb.calls))

    def test_restore_keeps_attempting_after_cancelled_restore_command(self):
        lab = self.lab()
        original = lab.adb
        fired = False
        def adb(*args, **kwargs):
            nonlocal fired
            if args == ("shell", "ime", "set", BASE) and not fired:
                fired = True
                raise KeyboardInterrupt()
            return original(*args, **kwargs)
        def work():
            lab.select_target()
            lab.mapping("reverse", "tcp:9000", "tcp:9001")
        with patch.object(lab, "perform", side_effect=work), patch.object(lab, "adb", side_effect=adb):
            lab.run()
        self.assertEqual(self.adb.reverse, {})
        self.assertEqual(self.adb.enabled, BASE + ";7")
        self.assertEqual(self.result(lab)["result"], "restore-failed")

    def test_fresh_refuses_existing_package_without_install_or_clear(self):
        lab = self.lab("fresh", ["--apk", str(ROOT / "README.md")])
        self.assertEqual(lab.run(), 1)
        self.assertEqual(self.result(lab)["result"], "fail")
        self.assertFalse(any(call[0] == "install" or "clear" in call for call in self.adb.calls))

    def test_environment_only_is_unmeasured_and_has_provenance(self):
        lab = self.lab("upgrade")
        self.assertEqual(lab.run(), 2)
        result = self.result(lab)
        self.assertEqual(result["result"], "unmeasured")
        for key in ("sourceSha", "apkSha", "dictionaryVersion", "device", "inputSource",
                    "forwarding", "snapshotBefore", "observedDefaultAfter", "expected",
                    "actual", "result", "artifactPaths"):
            self.assertIn(key, result)

    def test_help_is_offline(self):
        with patch("subprocess.run", side_effect=AssertionError("must not execute")):
            with self.assertRaises(SystemExit) as ctx:
                m4.parse_args(["--help"])
        self.assertEqual(ctx.exception.code, 0)

    def test_probe_assertion_checks_commit_once_and_final_value_without_logging_text(self):
        lab = self.lab("regression")
        events = [{"event": "commitText", "field": "A", "value": "synthetic-secret"},
                  {"event": "text", "field": "A", "value": "synthetic-secret"}]
        with patch.object(lab, "events", return_value=events):
            lab.probe_assertion({"field": "A", "text": "synthetic-secret", "commits": 1, "editorActions": 0})
        self.assertEqual(lab.checks[-1]["result"], "pass")
        self.assertNotIn("synthetic-secret", json.dumps(lab.checks))
        with patch.object(lab, "events", return_value=events + [events[0]]):
            with self.assertRaises(AssertionError):
                lab.probe_assertion({"field": "A", "text": "synthetic-secret", "commits": 1})

    def test_no_probe_events_cannot_satisfy_empty_final_value(self):
        lab = self.lab("regression")
        with patch.object(lab, "events", return_value=[]):
            with self.assertRaises(AssertionError):
                lab.probe_assertion({"field": "A", "text": "", "commits": 0})

    def test_am_stdout_error_is_not_a_successful_launch(self):
        lab = self.lab("candidates")
        with patch.object(lab, "adb", return_value="Error type 3\nError: Activity class does not exist"):
            with self.assertRaises(AssertionError):
                lab.step({"type": "launch", "screen": "setup"})

    def test_private_tv_page_launch_uses_app_uid_and_explicit_user(self):
        lab = self.lab("candidates")
        with patch.object(lab, "adb", return_value="Starting: Intent") as adb:
            lab.step({"type": "launch", "screen": "setup"})
        self.assertEqual(adb.call_args.args[:8],
                         ("shell", "run-as", lab.args.package, "am", "start", "--user", "0", "-n"))

    def test_security_exception_stdout_is_not_success(self):
        lab = self.lab("candidates")
        with patch.object(lab, "adb", return_value="Security exception: Permission Denial"):
            with self.assertRaises(AssertionError):
                lab.step({"type": "launch", "screen": "setup"})

    def test_recipe_rejects_arbitrary_shell_and_non_adb_injection(self):
        recipe = Path(self.tmp.name) / "recipe.json"
        recipe.write_text(json.dumps({"steps": [{"type": "shell", "command": "kill-server"}]}))
        with self.assertRaises(ValueError):
            self.lab(extra=["--recipe", str(recipe)])
        recipe.write_text(json.dumps({"steps": [{"type": "key", "code": "DPAD_CENTER"}]}))
        with self.assertRaises(ValueError):
            self.lab(extra=["--recipe", str(recipe), "--input-source", "physical-remote"])

    def test_meminfo_measurement_parses_numeric_values(self):
        lab = self.lab("resources", ["--samples", "2", "--interval", "0"])
        self.assertEqual(lab.run(), 2)
        result = self.result(lab)
        self.assertEqual(result["actual"]["resources"]["peakObservedPssKiB"], 12345)
        self.assertEqual(len(result["actual"]["resources"]["samples"]), 2)
        self.assertEqual(result["result"], "unmeasured")

    def test_file_preservation_assertion_uses_real_hashes(self):
        lab = self.lab("upgrade")
        entry = {"root": "user", "path": "default.custom.yaml"}
        expected = [{**entry, "sha256": "a" * 64}]
        with patch.object(lab, "file_hashes", return_value=expected):
            lab.step({"type": "file-snapshot", "label": "original", "files": [entry]})
            lab.step({"type": "assert-files-unchanged", "label": "original"})
        with patch.object(lab, "file_hashes", return_value=[{**entry, "sha256": "b" * 64}]):
            with self.assertRaises(AssertionError):
                lab.step({"type": "assert-files-unchanged", "label": "original"})

    def test_unsafe_file_paths_are_rejected_before_output_or_adb(self):
        recipe = Path(self.tmp.name) / "recipe.json"
        recipe.write_text(json.dumps({"steps": [{"type": "file-snapshot", "label": "before",
                                                 "files": [{"root": "user", "path": "../shared/secret"}]}]}))
        with self.assertRaises(ValueError):
            self.lab("upgrade", ["--recipe", str(recipe)])
        self.assertEqual(self.adb.calls, [])

    def test_no_raw_probe_text_or_tokens_are_archived(self):
        lab = self.lab("regression")
        raw = json.dumps({"event": "text", "field": "A", "value": "body-token-secret", "elapsedMs": 12})
        with patch.object(lab, "adb", return_value=raw):
            records = lab.events()
        self.assertEqual(records[0]["value"], "body-token-secret")
        artifact = (lab.out / "probe-events-redacted.json").read_text()
        self.assertNotIn("body-token-secret", artifact)
        self.assertIn("sha256", artifact)


if __name__ == "__main__":
    unittest.main()
