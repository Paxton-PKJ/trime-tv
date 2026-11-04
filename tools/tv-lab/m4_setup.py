#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""M4 device scenario driver. --help is offline; incomplete coverage is unmeasured.

No scenario claims full M4 acceptance. Assertions report their own measured scope.
Recipes contain only synthetic input and safe, bounded actions; no arbitrary shell.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import time
import uuid
import zipfile

from lab import Lab, PROBE, SERVICE

ROOT = Path(__file__).resolve().parents[2]
SCENARIOS = ("fresh", "upgrade", "migration-failure", "recovery", "candidates", "regression", "resources")
PENDING = {
    "fresh": ["first-session storage decision, no SAF, readiness gate and tv_pinyin must be observed"],
    "upgrade": ["preserve device originals and verify custom patch/user-frequency SHA before any upgrade",
                "external-sync permission/policy and actual M3 upgrade require device evidence"],
    "migration-failure": ["no product fault-injection endpoint: stage interruption, capacity budget, retry and backup SHA restore unmeasured"],
    "recovery": ["ADB round trip is not the product/system-page/DPAD recovery route",
                 "unknown, invalid, disabled and multiple-system targets require safe injection/manual evidence"],
    "candidates": ["font/width/height, long/overlong words, last/unknown page and asynchronous stale-request matrix require additional cases"],
    "regression": ["multiline/password, old phone epoch, settings re-pair and physical/shared/phone inputs require separate cases"],
    "resources": ["samples are observed peaks only; deployment stage/timing, Main Looper latency and ANR attribution require instrumentation"],
}
KEYS = {"DPAD_UP", "DPAD_DOWN", "DPAD_LEFT", "DPAD_RIGHT", "DPAD_CENTER", "BACK", "ENTER", "DEL"}


def fingerprint(value):
    value = value.encode("utf-8")
    return {"utf8Bytes": len(value), "sha256": hashlib.sha256(value).hexdigest()}


def foreign_enabled_entries(value, target):
    return {entry for entry in value.split(":") if entry and entry != "null" and entry.split(";")[0] != target}


def parse_args(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--scenario", choices=SCENARIOS, required=True)
    parser.add_argument("--output", required=True, help="New directory; one snapshot per invocation")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--package", default="io.github.paxtonpkj.trime.tv.debug")
    parser.add_argument("--apk", help="Local APK provenance; fresh may install only into an absent package with --aapt2")
    parser.add_argument("--aapt2", help="Required to verify APK package before fresh installation")
    parser.add_argument("--probe-apk", help="Explicit synthetic probe install/update; retained after run")
    parser.add_argument("--recipe", help="Local synthetic JSON steps; never copied into evidence")
    parser.add_argument("--input-source", default="adb-keycode",
                        choices=("adb-keycode", "physical-remote", "shared-client", "real-phone"))
    parser.add_argument("--samples", type=int, default=5)
    parser.add_argument("--interval", type=float, default=1.0, help="Meminfo sample interval in seconds, 0..60")
    args = parser.parse_args(argv)
    if not re.fullmatch(r"[a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+)+", args.package):
        parser.error("Invalid package")
    if not 2 <= args.samples <= 600 or not 0 <= args.interval <= 60:
        parser.error("Require samples 2..600 and interval 0..60")
    if args.probe_apk and not args.aapt2:
        parser.error("--probe-apk requires --aapt2 to verify the isolated probe package")
    args.out = args.output
    return args


class M4Lab(Lab):
    def __init__(self, args, runner=None):
        self.runner = runner or subprocess.run
        self.steps = []
        if args.recipe:
            recipe = json.loads(Path(args.recipe).read_text(encoding="utf-8"))
            self.steps = recipe["steps"]
            self.validate_steps(args)
        super().__init__(args)
        self.target = None
        self.owned = []
        self.uncertain_mappings = []
        self.helper = None
        self.checks = []
        self.actual = {}
        self.file_snapshots = {}
        self.before = None
        self.pending = list(PENDING[args.scenario])

    def validate_steps(self, args):
        allowed = {"launch", "select-target", "key", "wait", "assert-default", "assert-node",
                   "assert-candidates", "assert-probe", "probe-focus", "forward", "reverse", "resources",
                   "file-snapshot", "assert-files-unchanged"}
        if not isinstance(self.steps, list) or len(self.steps) > 1000:
            raise ValueError("Recipe must have at most 1000 steps")
        for step in self.steps:
            kind = step["type"]
            if kind not in allowed:
                raise ValueError("Unsupported recipe operation")
            if kind == "key" and (step.get("code") not in KEYS or args.input_source != "adb-keycode"):
                raise ValueError("Key injection requires adb-keycode source and an allowed remote key")
            if kind == "launch" and step.get("screen") not in ("setup", "settings", "probe"):
                raise ValueError("Unsupported screen")
            if kind == "wait" and not 0 <= float(step["seconds"]) <= 60:
                raise ValueError("Wait must be 0..60 seconds")
            if kind == "assert-node" and not re.fullmatch(r"tv:[a-zA-Z0-9:_-]+", step.get("id", "")):
                raise ValueError("Node assertions require a fixed tv: accessibility ID")
            if kind in ("assert-probe", "probe-focus") and step.get("field", "A") not in ("A", "B", "P"):
                raise ValueError("Invalid synthetic probe field")
            if kind == "assert-default" and step.get("target") not in ("self", "baseline"):
                raise ValueError("Default assertions must name self or baseline")
            if kind in ("forward", "reverse"):
                for key in ("local", "remote"):
                    if not re.fullmatch(r"tcp:[1-9][0-9]{0,4}", step.get(key, "")) or int(step[key][4:]) > 65535:
                        raise ValueError("Only explicit TCP ports 1..65535 are supported")
            if kind in ("file-snapshot", "assert-files-unchanged"):
                if not re.fullmatch(r"[a-zA-Z0-9_-]{1,40}", step.get("label", "")):
                    raise ValueError("Invalid file snapshot label")
            if kind == "file-snapshot":
                if not isinstance(step.get("files"), list) or not 1 <= len(step["files"]) <= 1000:
                    raise ValueError("File snapshot requires 1..1000 explicit files")
                for entry in step["files"]:
                    if entry.get("root") not in ("shared", "user", "backup"):
                        raise ValueError("Unsupported file root")
                    path = entry.get("path", "")
                    if not re.fullmatch(r"[a-zA-Z0-9_./+-]+", path) or any(part in ("", ".", "..") for part in path.split("/")):
                        raise ValueError("Unsafe relative file path")

    def adb(self, *argv, check=True, binary=False):
        started = time.monotonic()
        result = self.runner([self.args.adb, "-s", self.args.serial, *argv], capture_output=True, timeout=90)
        # No argv/stdout/stderr: UI, probe values and credentials remain in memory.
        with (self.out / "commands.jsonl").open("a", encoding="utf-8") as stream:
            stream.write(json.dumps({"operation": argv[0], "returncode": result.returncode,
                                     "elapsedMs": round((time.monotonic() - started) * 1000)}) + "\n")
        if check and result.returncode:
            raise RuntimeError("adb-command-failed")
        return result.stdout if binary else result.stdout.decode("utf-8", "replace").strip()

    def check(self, name, condition, expected, actual):
        self.checks.append({"name": name, "expected": expected, "actual": actual,
                            "result": "pass" if condition else "fail"})
        if not condition:
            raise AssertionError(name)

    def resolve_target(self, required=True):
        matches = [line.strip() for line in self.adb("shell", "ime", "list", "-a", "-s").splitlines()
                   if line.split("/")[0] == self.args.package]
        if len(matches) != 1:
            if not required:
                return
            raise AssertionError("one-installed-target-ime-required")
        if matches[0].split("/")[1] not in (SERVICE, ".ime.core.TrimeInputMethodService"):
            if not required:
                return
            raise AssertionError("unexpected-target-service")
        self.target = matches[0]

    def select_target(self):
        self.resolve_target()
        # Set target before enable: even a command that partially fails is restored.
        self.adb("shell", "ime", "enable", self.target)
        self.adb("shell", "ime", "set", self.target)
        self.adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "1")

    def mapping(self, kind, local, remote):
        existing = self.adb(kind, "--list")
        if any(line.split()[-2:-1] == [local] for line in existing.splitlines()):
            raise AssertionError("mapping-already-exists")
        try:
            self.adb(kind, "--no-rebind", local, remote)
        except BaseException:
            # Creation may have happened, but ownership cannot be proved. Never
            # remove a possibly foreign mapping after any failure or race.
            self.uncertain_mappings.append((kind, local, remote))
            raise
        self.owned.append((kind, local, remote))

    def nodes(self):
        if not self.helper:
            self.helper = f"/data/local/tmp/trime-tv-m4-{uuid.uuid4().hex}.apk"
            if self.args.probe_apk:
                self.adb("push", str(Path(self.args.probe_apk).resolve()), self.helper)
            else:
                paths = self.adb("shell", "pm", "path", PROBE).splitlines()
                path = next((p[8:] for p in paths if p.startswith("package:/data/app/")), None)
                if not path or not re.fullmatch(r"/data/app/[a-zA-Z0-9_./=+~-]+\.apk", path):
                    raise AssertionError("installed-probe-or-probe-apk-required")
                self.adb("shell", "cp", path, self.helper)
        raw = self.adb("shell", f"CLASSPATH={self.helper}", "app_process", "/", f"{PROBE}.WindowDump")
        return json.loads(next(line for line in raw.splitlines() if line.startswith("[")))

    def events(self):
        raw = self.adb("exec-out", "run-as", PROBE, "cat", "files/events.jsonl")
        records = [json.loads(line) for line in raw.splitlines() if line.strip()]
        safe_events = {"text", "commitText", "setComposingText", "editorAction", "deleteCodePoints", "deleteUnits",
                       "focus", "connection", "selection", "restart"}
        self.save("probe-events-redacted.json", [{"event": item["event"] if item.get("event") in safe_events else "unknown",
                                                  "field": item["field"] if item.get("field") in ("A", "B", "P") else "unknown",
                                                  "elapsedMs": item.get("elapsedMs"), "value": fingerprint(item.get("value", ""))}
                                                 for item in records])
        return records

    def file_hashes(self, entries):
        base = f"/sdcard/Android/data/{self.args.package}/files"
        roots = {"shared": base + "/shared", "user": base + "/rime", "backup": "files/tv-migrations"}
        hashes = []
        for entry in entries:
            raw = self.adb("exec-out", "run-as", self.args.package, "sha256sum", roots[entry["root"]] + "/" + entry["path"])
            match = re.match(r"([a-f0-9]{64})\s", raw)
            if not match:
                raise AssertionError("file-sha256-unavailable")
            hashes.append({**entry, "sha256": match[1]})
        return hashes

    def probe_assertion(self, step):
        field = step.get("field", "A")
        records = [item for item in self.events() if item.get("field") == field]
        texts = [item["value"] for item in records if item["event"] == "text"]
        actual_text = texts[-1] if texts else ""
        expected_text = step["text"]
        commits = sum(item["event"] == "commitText" for item in records)
        actions = sum(item["event"] == "editorAction" for item in records)
        matches = bool(texts) and actual_text == expected_text
        if "commits" in step:
            matches = matches and commits == step["commits"]
        if "editorActions" in step:
            matches = matches and actions == step["editorActions"]
        self.check("probe-final-value-and-event-counts", matches,
                   {"text": fingerprint(expected_text), "commits": step.get("commits"), "editorActions": step.get("editorActions")},
                   {"text": fingerprint(actual_text), "commits": commits, "editorActions": actions})

    def resources(self):
        samples = []
        for index in range(self.args.samples):
            raw = self.adb("shell", "dumpsys", "meminfo", self.args.package)
            match = re.search(r"TOTAL PSS:\s*(\d+)", raw) or re.search(r"^\s*TOTAL\s+(\d+)", raw, re.M)
            samples.append({"monotonicSeconds": time.monotonic(), "pssKiB": int(match[1]) if match else None})
            if index + 1 < self.args.samples:
                time.sleep(self.args.interval)
        pss = [sample["pssKiB"] for sample in samples if sample["pssKiB"] is not None]
        base = f"/sdcard/Android/data/{self.args.package}/files"
        disk = {}
        for name, directory in (("shared", base + "/shared"), ("user", base + "/rime"),
                                ("build", base + "/rime/build"), ("backups", "files/tv-migrations")):
            raw = self.adb("exec-out", "run-as", self.args.package, "du", "-sk", directory, check=False)
            match = re.match(r"\s*(\d+)\s", raw)
            disk[name] = int(match[1]) if match else None
        raw_frames = self.adb("shell", "dumpsys", "gfxinfo", self.args.package, "framestats", check=False)
        frames = [[int(part) for part in line.strip().rstrip(",").split(",")]
                  for line in raw_frames.splitlines() if re.fullmatch(r"\d+(?:,\d+)+,?", line.strip())]
        self.actual["resources"] = {"samples": samples, "sampleIntervalSeconds": self.args.interval,
                                    "peakObservedPssKiB": max(pss) if pss else None,
                                    "diskKiB": disk, "frameStatsNumericRows": frames,
                                    "deploymentElapsedMs": None, "mainLooperLatencyMs": None, "anr": "unmeasured"}
        self.check("meminfo-samples-contain-pss", len(pss) == self.args.samples and all(value > 0 for value in pss),
                   {"count": self.args.samples, "positivePss": True}, {"count": len(pss), "positivePss": all(value > 0 for value in pss)})

    def step(self, step):
        kind = step["type"]
        if kind == "select-target":
            self.select_target()
        elif kind == "launch":
            screen = step["screen"]
            components = {"setup": f"{self.args.package}/com.osfans.trime.ui.tv.TvSetupActivity",
                          "settings": f"{self.args.package}/com.osfans.trime.ui.tv.TvSettingsActivity",
                          "probe": f"{PROBE}/.MainActivity"}
            if screen == "probe":
                self.adb("shell", "am", "force-stop", PROBE)
            # TV pages are deliberately unexported. The debug lab may launch
            # them only as the application UID, with an explicit current user.
            prefix = ("shell", "am", "start") if screen == "probe" else (
                "shell", "run-as", self.args.package, "am", "start", "--user", "0")
            response = self.adb(*prefix, "-n", components[screen])
            rejected = bool(re.search(r"(?:^|\n)\s*(?:Error|Exception|Security exception)", response))
            self.check("activity-launch-request-accepted", not rejected,
                       {"screen": screen, "requestRejected": False}, {"requestRejected": rejected})
        elif kind == "key":
            self.adb("shell", "input", "keyevent", *(["--longpress"] if step.get("long") else []), "KEYCODE_" + step["code"])
        elif kind == "wait":
            time.sleep(float(step["seconds"]))
        elif kind == "assert-default":
            expected = self.target if step["target"] == "self" else self.before["default_input_method"]
            actual = self.setting("default_input_method")
            self.check("actual-default-ime", expected not in (None, "", "null") and actual == expected, expected, actual)
        elif kind == "assert-probe":
            self.probe_assertion(step)
        elif kind == "probe-focus":
            self.adb("shell", "am", "start", "--activity-single-top", "-n", f"{PROBE}/.MainActivity",
                     "--es", "op", "focus", "--es", "field", step.get("field", "A"))
        elif kind == "assert-node":
            nodes = [node for node in self.nodes() if node.get("description") == step["id"]]
            found = bool(nodes)
            matches = found == step.get("present", True)
            if found and "text" in step:
                matches = matches and nodes[0].get("text") == step["text"]
            if found and "selected" in step:
                matches = matches and nodes[0].get("selected") == step["selected"]
            self.check("accessibility-node", matches,
                       {"id": step["id"], "present": step.get("present", True),
                        "text": fingerprint(step["text"]) if "text" in step else None, "selected": step.get("selected")},
                       {"present": found, "text": fingerprint(nodes[0].get("text", "")) if found else None,
                        "selected": nodes[0].get("selected") if found else None})
        elif kind == "assert-candidates":
            nodes = self.nodes()
            bounds = [list(map(int, re.findall(r"-?\d+", node["bounds"]))) for node in nodes
                      if node.get("description", "").startswith("tv:candidate:")]
            rows = {(b[1], b[3]) for b in bounds if len(b) == 4}
            old_buttons = any(node.get("description") in ("tv:previous", "tv:next") for node in nodes)
            valid = bool(bounds) and len(rows) == 1 and all(len(b) == 4 and b[2] > b[0] for b in bounds) and not old_buttons
            self.check("visible-candidates-single-row-no-page-buttons", valid,
                       {"rows": 1, "oldButtons": False, "nonempty": True},
                       {"rows": len(rows), "oldButtons": old_buttons, "cellBounds": bounds})
        elif kind in ("forward", "reverse"):
            self.mapping(kind, step["local"], step["remote"])
        elif kind == "resources":
            self.resources()
        elif kind == "file-snapshot":
            if step["label"] in self.file_snapshots:
                raise AssertionError("file-snapshot-label-already-exists")
            hashes = self.file_hashes(step["files"])
            self.file_snapshots[step["label"]] = (step["files"], hashes)
            self.actual.setdefault("fileSnapshots", {})[step["label"]] = hashes
        elif kind == "assert-files-unchanged":
            entries, expected = self.file_snapshots[step["label"]]
            actual = self.file_hashes(entries)
            self.check("file-sha256-preserved", actual == expected, expected, actual)

    def perform(self):
        if self.args.scenario == "fresh":
            installed = self.adb("shell", "pm", "path", self.args.package, check=False)
            self.check("fresh-package-absent", not installed, "absent (never clear existing data)", "installed" if installed else "absent")
            if self.args.apk and self.args.aapt2:
                self.verify_install_package(self.args.apk, self.args.package)
                self.adb("install", str(Path(self.args.apk).resolve()))
            else:
                self.pending.append("fresh installation requires --apk and --aapt2; no install attempted")
                return
        # --apk is provenance only outside fresh: upgrades require a real backup first.
        if self.args.probe_apk:
            self.verify_install_package(self.args.probe_apk, PROBE)
            self.adb("install", "-r", str(Path(self.args.probe_apk).resolve()))
        if self.args.scenario == "recovery" and not self.steps:
            original = self.before["default_input_method"]
            if original in ("", "null") or original.split("/")[0] == self.args.package:
                self.pending.append("non-self readable baseline required for ADB round trip")
                return
            self.select_target()
            self.step({"type": "assert-default", "target": "self"})
            self.adb("shell", "ime", "set", original)
            self.step({"type": "assert-default", "target": "baseline"})
        if self.args.scenario == "resources":
            self.resources()
        for step in self.steps:
            self.step(step)
        if not self.steps and self.args.scenario not in ("resources", "recovery"):
            self.pending.append("no synthetic recipe supplied; no product behavior asserted")

    def verify_install_package(self, apk, expected):
        result = subprocess.run([self.args.aapt2, "dump", "badging", str(Path(apk).resolve())],
                                capture_output=True, timeout=30, check=True)
        match = re.search(rb"package: name='([^']+)'", result.stdout)
        self.check("install-apk-package", bool(match) and match[1].decode() == expected,
                   expected, match[1].decode() if match else None)

    def restore(self, before, target):
        errors = []
        def attempt(call):
            try:
                return call()
            except (Exception, KeyboardInterrupt) as error:
                errors.append(type(error).__name__)
                return None
        if target is None:
            # A system page or physical remote can enable/select self without the
            # select-target recipe action. Resolve again; never infer a system ID.
            attempt(lambda: self.resolve_target(required=False))
            target = self.target
        original = before["default_input_method"]
        current_default = attempt(lambda: self.setting("default_input_method"))
        if target and current_default == target:
            attempt(lambda: self.adb("shell", "input", "keyevent", "KEYCODE_BACK"))
        if current_default != original:
            if original == "null":
                attempt(lambda: self.adb("shell", "settings", "delete", "secure", "default_input_method"))
            elif original:
                attempt(lambda: self.adb("shell", "ime", "set", original))
            else:
                attempt(lambda: self.adb("shell", "settings", "put", "secure", "default_input_method", "''"))
        current = attempt(lambda: self.setting("enabled_input_methods"))
        if current is not None and current != before["enabled_input_methods"]:
            if target and foreign_enabled_entries(current, target) == foreign_enabled_entries(before["enabled_input_methods"], target):
                if before["enabled_input_methods"] == "null":
                    attempt(lambda: self.adb("shell", "settings", "delete", "secure", "enabled_input_methods"))
                else:
                    attempt(lambda: self.adb("shell", "settings", "put", "secure", "enabled_input_methods", before["enabled_input_methods"]))
            else:
                errors.append("foreign-enabled-change-not-overwritten")
                if target:
                    # Undo only our target's enabled/subtype delta, retaining all
                    # concurrently changed foreign entries in their current order.
                    foreign = [entry for entry in current.split(":") if entry and entry != "null" and entry.split(";")[0] != target]
                    baseline_target = [entry for entry in before["enabled_input_methods"].split(":") if entry.split(";")[0] == target]
                    merged = ":".join(foreign + baseline_target)
                    if merged != current:
                        attempt(lambda: self.adb("shell", "settings", "put", "secure", "enabled_input_methods", merged or "''"))
        hard = before["show_ime_with_hard_keyboard"]
        current_hard = attempt(lambda: self.setting("show_ime_with_hard_keyboard"))
        if current_hard != hard:
            if hard == "null":
                attempt(lambda: self.adb("shell", "settings", "delete", "secure", "show_ime_with_hard_keyboard"))
            else:
                attempt(lambda: self.adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", hard))
        for kind, local, remote in reversed(self.owned):
            listing = attempt(lambda: self.adb(kind, "--list"))
            if listing is None:
                continue
            values = [line.split()[-1] for line in listing.splitlines() if line.split()[-2:-1] == [local]]
            if values == [remote]:
                attempt(lambda: self.adb(kind, "--remove", local))
            elif values:
                errors.append("owned-mapping-rebound-not-removed")
        if self.helper:
            attempt(lambda: self.adb("shell", "rm", "-f", self.helper))
        if before.get("activity"):
            attempt(lambda: self.adb("shell", "am", "start", "-n", before["activity"]))
        after = attempt(self.snapshot)
        differences = {}
        if after:
            for key in ("default_input_method", "enabled_input_methods", "show_ime_with_hard_keyboard"):
                if before[key] != after[key]:
                    differences[key] = {"expected": before[key], "actual": after[key]}
            for kind, local, _ in self.owned:
                if any(line.split()[-2:-1] == [local] for line in after[kind].splitlines()):
                    errors.append("owned-mapping-still-present")
            for kind, local, _ in self.uncertain_mappings:
                if any(line.split()[-2:-1] == [local] for line in after[kind].splitlines()):
                    errors.append("mapping-creation-outcome-unknown")
        else:
            errors.append("actual-state-unavailable")
        restored = {"result": "pass" if not errors and not differences else "fail",
                    "errors": errors, "differences": differences, "actual": after,
                    "forwardingAfter": {key: after[key] for key in ("forward", "reverse")} if after else None}
        self.save("restore.json", restored)
        return restored

    def provenance(self):
        result = {"sourceSha": None, "sourceDirty": None, "apkSha": None, "dictionaryVersion": None}
        try:
            sha = subprocess.run(["git", "rev-parse", "HEAD"], cwd=ROOT, capture_output=True, timeout=10, check=True)
            result["sourceSha"] = sha.stdout.decode().strip()
            dirty = subprocess.run(["git", "status", "--porcelain"], cwd=ROOT, capture_output=True, timeout=10, check=True)
            result["sourceDirty"] = bool(dirty.stdout)
        except (OSError, subprocess.SubprocessError):
            pass
        manifest = ROOT / "app/data/rime/tv-pinyin/UPSTREAM.json"
        if manifest.exists():
            data = json.loads(manifest.read_text(encoding="utf-8"))
            result["dictionaryVersion"] = data.get("commit")
            result["dictionaryManifestSha"] = hashlib.sha256(manifest.read_bytes()).hexdigest()
            result["dictionaryFiles"] = []
            for item in data.get("files", []):
                if item["path"].endswith(".dict.yaml"):
                    path = (manifest.parent / item["path"]).resolve()
                    if not path.is_relative_to(manifest.parent.resolve()):
                        raise ValueError("Dictionary path outside source root")
                    content = path.read_bytes()
                    result["dictionaryFiles"].append({"path": item["path"], "bytes": len(content),
                                                       "sha256": hashlib.sha256(content).hexdigest()})
            result["dictionarySourceBytes"] = sum(item["bytes"] for item in result["dictionaryFiles"])
        if self.args.apk:
            apk = Path(self.args.apk)
            result["apkSha"] = hashlib.sha256(apk.read_bytes()).hexdigest()
            try:
                with zipfile.ZipFile(apk) as archive:
                    tables = [item for item in archive.infolist() if item.filename.startswith("assets/shared/cn_dicts/") and item.filename.endswith(".dict.yaml")]
                    result["apkDictionaryBytes"] = {"compressed": sum(item.compress_size for item in tables),
                                                    "uncompressed": sum(item.file_size for item in tables), "tables": len(tables)}
            except zipfile.BadZipFile:
                result["apkDictionaryBytes"] = None
        if self.args.probe_apk:
            result["probeApkSha"] = hashlib.sha256(Path(self.args.probe_apk).read_bytes()).hexdigest()
        return result

    def run(self):
        record = {"scenario": self.args.scenario, "inputSource": self.args.input_source,
                  "inputSourceEvidence": "ADB commands; keys only when recipe requests injection" if self.args.input_source == "adb-keycode" else "operator declaration; independent confirmation required",
                  "device": {"serial": self.args.serial}, "expected": PENDING[self.args.scenario],
                  "snapshotBefore": None, "observedDefaultAfter": None, "forwarding": {"owned": []},
                  "sourceSha": None, "apkSha": None, "dictionaryVersion": None}
        outcome = "unmeasured"
        try:
            record.update(self.provenance())
            self.before = self.snapshot()
            record["snapshotBefore"] = self.before
            record["device"].update({key: self.before[key] for key in ("model", "api", "abi", "size", "density")})
            self.save("before.json", self.before)
            self.perform()
        except KeyboardInterrupt:
            outcome = "cancelled"
        except AssertionError:
            outcome = "fail"
        except Exception as error:
            outcome = "error"
            record["errorType"] = type(error).__name__
        finally:
            if self.before is not None:
                restoration = self.restore(self.before, self.target)
            else:
                restoration = {"result": "unmeasured", "actual": None, "errors": ["snapshot-unavailable-no-actions-started"]}
            record["restoration"] = restoration
            record["scenarioResult"] = outcome
            record["result"] = "restore-failed" if restoration["result"] == "fail" else outcome
            after = restoration.get("actual")
            record["observedDefaultAfter"] = after.get("default_input_method") if after else None
            record["forwarding"] = {"owned": [{"kind": k, "local": l, "remote": r} for k, l, r in self.owned],
                                    "uncertain": [{"kind": k, "local": l, "remote": r} for k, l, r in self.uncertain_mappings],
                                    "before": {key: self.before[key] for key in ("forward", "reverse")} if self.before else None,
                                    "after": {key: after[key] for key in ("forward", "reverse")} if after else None}
            record["actual"] = {"checks": self.checks, **self.actual}
            record["unmeasured"] = self.pending
            record["artifactPaths"] = [str(self.out / name) for name in ("before.json", "commands.jsonl", "restore.json", "probe-events-redacted.json", "result.json")
                                       if name == "result.json" or (self.out / name).exists()]
            self.save("result.json", record)
        return 2 if record["result"] == "unmeasured" else 1


def main(argv=None):
    args = parse_args(argv)
    try:
        lab = M4Lab(args)
        code = lab.run()
        print(json.dumps({"resultPath": str(lab.out / "result.json"), "exitCode": code}))
        return code
    except (Exception, KeyboardInterrupt) as error:
        print(type(error).__name__ + ": could not start or write evidence", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
