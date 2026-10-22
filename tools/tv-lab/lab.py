#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Trime TV contributors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Synthetic-input lab. Every modifying run captures and restores its own IME state."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import time

PROBE = "io.github.paxtonpkj.trime.tv.probe"
SERVICE = "com.osfans.trime.ime.core.TrimeInputMethodService"


class Lab:
    def __init__(self, args):
        self.args = args
        self.out = Path(args.out).resolve()
        self.out.mkdir(parents=True, exist_ok=False)

    def save(self, name, value):
        (self.out / name).write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    def adb(self, *argv, check=True, binary=False):
        command = [self.args.adb, "-s", self.args.serial, *argv]
        result = subprocess.run(command, capture_output=True, timeout=90)
        with (self.out / "commands.jsonl").open("a", encoding="utf-8") as stream:
            stream.write(json.dumps({"time": time.time(), "argv": command, "returncode": result.returncode}) + "\n")
        if check and result.returncode:
            raise RuntimeError(f"ADB failed ({result.returncode}): {argv}: {result.stderr.decode('utf-8', 'replace')}")
        return result.stdout if binary else result.stdout.decode("utf-8", "replace").strip()

    def setting(self, name):
        return self.adb("shell", "settings", "get", "secure", name)

    def snapshot(self):
        activity = self.adb("shell", "dumpsys", "activity", "activities")
        match = re.search(r"(?:mResumedActivity|topResumedActivity):.*?\s([\w.]+/[\w.$]+)\s", activity)
        return {
            "serial": self.args.serial,
            "default_input_method": self.setting("default_input_method"),
            "enabled_input_methods": self.setting("enabled_input_methods"),
            "show_ime_with_hard_keyboard": self.setting("show_ime_with_hard_keyboard"),
            "forward": self.adb("forward", "--list"),
            "reverse": self.adb("reverse", "--list"),
            "activity": match.group(1) if match else None,
            "ime_list": self.adb("shell", "ime", "list", "-a", "-s"),
            "model": self.adb("shell", "getprop", "ro.product.model"),
            "api": self.adb("shell", "getprop", "ro.build.version.sdk"),
            "abi": self.adb("shell", "getprop", "ro.product.cpu.abilist"),
            "size": self.adb("shell", "wm", "size"),
            "density": self.adb("shell", "wm", "density"),
        }

    def capture(self, name):
        if not re.fullmatch(r"[\w-]+", name):
            raise ValueError("Invalid capture name")
        (self.out / f"{name}.png").write_bytes(self.adb("exec-out", "screencap", "-p", binary=True))
        state = self.adb("shell", "dumpsys", "input_method")
        (self.out / f"{name}-ime.txt").write_text(state, encoding="utf-8")

    def steps(self, steps):
        for step in steps:
            kind = step["type"]
            if kind == "wait":
                seconds = float(step["seconds"])
                if not 0 <= seconds <= 60:
                    raise ValueError("Wait must be between 0 and 60 seconds")
                time.sleep(seconds)
            elif kind == "tap":
                self.adb("shell", "input", "tap", str(int(step["x"])), str(int(step["y"])))
                time.sleep(0.25)
            elif kind == "keyevent":
                code = step["code"]
                if not re.fullmatch(r"KEYCODE_[A-Z_0-9]+|[0-9]+", str(code)):
                    raise ValueError("Invalid key code")
                self.adb("shell", "input", "keyevent", str(code))
            elif kind == "capture":
                self.capture(step["name"])
            else:
                raise ValueError(f"Unknown action: {kind}")

    def wait_for_keyboard(self, target):
        started = time.monotonic()
        while time.monotonic() - started < 45:
            state = self.adb("shell", "dumpsys", "input_method")
            if f"mCurId={target}" in state and re.search(r"\bmInputShown=true\b", state):
                self.save("keyboard-ready.json", {"ime": target, "wait_ms": round((time.monotonic() - started) * 1000)})
                return
            time.sleep(0.5)
        self.capture("keyboard-unavailable")
        raise AssertionError("Selected TV IME did not show its keyboard within 45 seconds")

    def wait_for_deployment(self):
        # First-time Debug deployment on ARMv7 can outlive a short UI observation.
        # Keep the app in front until both built-in pinyin indexes are present.
        directory = f"/sdcard/Android/data/{self.args.package}/files/rime/build"
        required = {"luna_pinyin.table.bin", "luna_pinyin.prism.bin", "luna_pinyin_simp.prism.bin"}
        started = time.monotonic()
        for attempt in range(120):
            files = set(self.adb("exec-out", "run-as", self.args.package, "ls", "-1", directory).splitlines())
            if required <= files:
                time.sleep(3)
                self.save("deployment.json", {"indexes": sorted(required), "wait_ms": round((time.monotonic() - started) * 1000)})
                return
            if attempt % 12 == 0:
                self.capture(f"deployment-{attempt // 12}")
            time.sleep(5)
        raise AssertionError("Built-in pinyin deployment did not finish within 10 minutes")

    def restore(self, before, target):
        errors = []
        def attempt(*args):
            try:
                self.adb(*args)
            except Exception as error:
                errors.append(str(error))
        # Hide the test keyboard before switching back; leave shared ADB connections alone.
        if target:
            attempt("shell", "input", "keyevent", "KEYCODE_BACK")
        original = before["default_input_method"]
        if original == "null":
            attempt("shell", "settings", "delete", "secure", "default_input_method")
        elif original == "":
            attempt("shell", "settings", "put", "secure", "default_input_method", "''")
        else:
            attempt("shell", "ime", "set", original)
        enabled = before["enabled_input_methods"].split(":")
        if target and not any(item.split(";")[0] == target for item in enabled):
            attempt("shell", "ime", "disable", target)
        hard = before["show_ime_with_hard_keyboard"]
        if hard == "null":
            attempt("shell", "settings", "delete", "secure", "show_ime_with_hard_keyboard")
        else:
            attempt("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", hard)
        if before["activity"]:
            attempt("shell", "am", "start", "-n", before["activity"])
        differences = {}
        try:
            after = self.snapshot()
            self.save("after.json", after)
            keys = ["default_input_method", "enabled_input_methods", "show_ime_with_hard_keyboard", "forward", "reverse"]
            differences = {key: {"before": before[key], "after": after[key]} for key in keys if before[key] != after[key]}
        except Exception as error:
            errors.append(f"Cannot verify restoration: {error}")
        self.save("restore.json", {"passed": not errors and not differences, "errors": errors, "differences": differences})
        if errors or differences:
            raise RuntimeError("Restoration differs from snapshot; inspect restore.json")

    def run(self):
        before = self.snapshot()
        self.save("before.json", before)
        if self.args.command == "snapshot":
            print(self.out)
            return
        target = None
        try:
            if self.args.apk:
                apk = Path(self.args.apk).resolve()
                self.save("apk.json", {"path": str(apk), "sha256": hashlib.sha256(apk.read_bytes()).hexdigest()})
                self.adb("install", "-r", str(apk))
            if self.args.probe_apk:
                self.adb("install", "-r", str(Path(self.args.probe_apk).resolve()))
            # Package installation can finish before IMMS handles PACKAGE_ADDED.
            # Wait for the service to be registered instead of guessing its ID.
            matches = []
            for _ in range(20):
                imes = self.adb("shell", "ime", "list", "-a", "-s").splitlines()
                matches = [ime.strip() for ime in imes if ime.split("/")[0] == self.args.package]
                if matches:
                    break
                time.sleep(0.5)
            if len(matches) != 1 or matches[0].split("/")[1] not in (SERVICE, ".ime.core.TrimeInputMethodService"):
                raise RuntimeError(f"Expected exactly one Trime service in {self.args.package}; found {matches}")
            target = matches[0]
            self.save("target.json", {"package": self.args.package, "ime": target})
            if self.args.initialize:
                # Upstream suppresses repeat setup in the same process, even if
                # a previous observation backed out of its unfinished wizard.
                self.adb("shell", "am", "force-stop", self.args.package)
            self.adb("shell", "ime", "enable", target)
            self.adb("shell", "ime", "set", target)
            self.adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
            actions = json.loads(Path(self.args.actions).read_text(encoding="utf-8")) if self.args.actions else {}
            self.save("actions.json", actions)
            if self.args.initialize:
                self.adb("shell", "am", "start", "-a", "android.intent.action.MAIN", "-n", f"{self.args.package}/com.osfans.trime.ui.main.MainActivity")
                time.sleep(4)
                self.steps(actions.get("initialize", []))
                if self.args.wait_for_deployment:
                    self.wait_for_deployment()
                self.capture("initialized")
            else:
                self.adb("shell", "am", "force-stop", PROBE)
                self.adb("shell", "am", "start", "-n", f"{PROBE}/.MainActivity")
                time.sleep(4)
                if self.args.require_keyboard or self.args.command == "smoke":
                    self.wait_for_keyboard(target)
                self.capture("keyboard-before")
                self.steps(actions.get("input", []))
                time.sleep(1)
                self.capture("keyboard-after")
                events = self.adb("exec-out", "run-as", PROBE, "cat", "files/events.jsonl")
                (self.out / "probe-events.jsonl").write_text(events + "\n", encoding="utf-8")
                if self.args.require_keyboard:
                    state = (self.out / "keyboard-after-ime.txt").read_text(encoding="utf-8")
                    if not re.search(r"\bmInputShown=true\b", state):
                        raise AssertionError("System reports mInputShown=false for selected TV IME")
                if self.args.command == "smoke":
                    records = [json.loads(line) for line in events.splitlines() if line.strip()]
                    commits = [item for item in records if item["event"] == "commitText" and item["field"] == "A"]
                    texts = [item["value"] for item in records if item["event"] == "text" and item["field"] == "A"]
                    passed = any(item["value"] == "你好" for item in commits) and bool(texts) and texts[-1] == "你好"
                    self.save("result.json", {"passed": passed, "expected": "你好", "actual": texts[-1] if texts else None, "source": "ADB touch -> Trime keyboard -> Rime -> InputConnection"})
                    if not passed:
                        raise AssertionError("No Rime commitText(你好) and matching final EditText value")
        finally:
            self.restore(before, target)
            print(self.out)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=["snapshot", "observe", "smoke"])
    parser.add_argument("--serial", required=True)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--package", default="io.github.paxtonpkj.trime.tv.debug")
    parser.add_argument("--out", required=True, help="New local evidence directory (never reuse an old snapshot)")
    parser.add_argument("--apk")
    parser.add_argument("--probe-apk")
    parser.add_argument("--initialize", action="store_true", help="Observe app setup instead of starting the probe")
    parser.add_argument("--actions", help="JSON actions measured from this build's screen; no bundled touch coordinates")
    parser.add_argument("--require-keyboard", action="store_true", help="Fail if IMMS reports the keyboard is hidden after actions")
    parser.add_argument("--wait-for-deployment", action="store_true", help="Keep initialization open until both bundled pinyin indexes exist")
    args = parser.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_.]+", args.package):
        parser.error("Invalid package")
    if args.command == "smoke" and (not args.actions or args.initialize):
        parser.error("smoke requires --actions and cannot use --initialize")
    if args.wait_for_deployment and not args.initialize:
        parser.error("--wait-for-deployment requires --initialize")
    Lab(args).run()


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print(f"ERROR: {error}", file=sys.stderr)
        sys.exit(1)
