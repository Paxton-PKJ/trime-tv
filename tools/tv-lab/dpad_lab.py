#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""M3 acceptance: observed TV focus -> DPAD only -> real Rime -> probe InputConnection."""
import argparse
from collections import deque
import hashlib
import json
from pathlib import Path
import re
import sys
import time
from urllib.request import build_opener, ProxyHandler

from lab import Lab, PROBE, SERVICE
from remote_lab import RemoteLab


class DpadLab(Lab):
    def __init__(self, args):
        super().__init__(args)
        self.helper = f"/data/local/tmp/trime-tv-m3-{int(time.time())}.apk"
        self.last_key = "q"
        self.results = []
        self.http = build_opener(ProxyHandler({}))

    def nodes(self):
        raw = self.adb("shell", f"CLASSPATH={self.helper}", "app_process", "/", f"{PROBE}.WindowDump")
        return json.loads(next(line for line in raw.splitlines() if line.startswith("[")))

    def wait_for_keyboard(self, target):
        # ARMv7 Debug cold startup can exceed the M0 probe's 45 second observation window.
        started = time.monotonic()
        while time.monotonic() - started < 180:
            state = self.adb("shell", "dumpsys", "input_method")
            if f"mCurId={target}" in state and re.search(r"\bmInputShown=true\b", state):
                self.save("keyboard-ready.json", {"ime": target, "wait_ms": round((time.monotonic()-started)*1000)})
                return
            time.sleep(.5)
        self.capture("keyboard-unavailable")
        raise AssertionError("TV IME did not show within 180 seconds")

    def keys(self):
        return {n["description"][3:]: n for n in self.nodes() if n.get("description", "").startswith("tv:")}

    def press(self, *codes, long=False):
        if not codes:
            return
        allowed = {"UP", "DOWN", "LEFT", "RIGHT", "CENTER", "BACK", "DEL", "ENTER"}
        if any(code not in allowed for code in codes):
            raise ValueError("Only remote keys may produce test input")
        names = [f"KEYCODE_{'DPAD_' if c in {'UP','DOWN','LEFT','RIGHT','CENTER'} else ''}{c}" for c in codes]
        args = ["shell", "input", "keyevent"] + (["--longpress"] if long else []) + names
        self.adb(*args)
        time.sleep(.18)

    @staticmethod
    def center(node):
        x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", node["bounds"]))
        return ((x1 + x2) / 2, (y1 + y2) / 2)

    def focus(self, target):
        nodes = self.keys()
        if target not in nodes:
            raise AssertionError(f"Key {target} missing: {list(nodes)}")
        current = next((key for key, node in nodes.items() if node["selected"]), None)
        if current is None:
            raise AssertionError("TV keyboard has no selected key")
        left_ids = {"phone", "language", "symbols", "settings"}
        right_ids = {"backspace", "space", "cursor_left", "cursor_right", "editor"}
        action_ids = left_ids | right_ids
        candidates = [key for key in nodes if key.startswith("candidate:")]
        # Accessibility may omit offscreen candidates. Navigation is only attempted to visible targets.
        candidates.sort(key=lambda k: self.center(nodes[k])[0])
        letters = [key for key in nodes if key not in action_ids and key not in candidates and not key.startswith("choice:")]

        def group_rows(keys):
            grouped = []
            for key in sorted(keys, key=lambda k: self.center(nodes[k])[1]):
                y = self.center(nodes[key])[1]
                if not grouped or abs(self.center(nodes[grouped[-1][0]])[1] - y) > 4:
                    grouped.append([key])
                else:
                    grouped[-1].append(key)
            for row in grouped:
                row.sort(key=lambda k: self.center(nodes[k])[0])
            return grouped

        rows = group_rows(letters)
        left_rows = group_rows([k for k in nodes if k in left_ids])
        right_rows = group_rows([k for k in nodes if k in right_ids])
        if current in letters:
            self.last_key = current

        def row_center(index, count):
            return (index + 0.5) / count

        def nearest_row(target_rows, y_norm):
            return min(range(len(target_rows)), key=lambda i: abs(row_center(i, len(target_rows)) - y_norm))

        columns = max(len(r) for r in rows)

        def key_center(row, index):
            return ((columns - len(row)) / 2.0 + index + 0.5) / columns

        def nearest(target_row, source_row, key):
            x = key_center(source_row, source_row.index(key))
            return min(target_row, key=lambda k: abs(key_center(target_row, target_row.index(k)) - x))

        def move(key, last, direction):
            horizontal = direction in {"LEFT", "RIGHT"}
            delta = -1 if direction in {"LEFT", "UP"} else 1
            if key in candidates:
                if horizontal:
                    return candidates[max(0, min(len(candidates) - 1, candidates.index(key) + delta))], last
                return (last if direction == "DOWN" else key), last
            if key in action_ids:
                is_left = key in left_ids
                flank = left_rows if is_left else right_rows
                r = next(i for i, row in enumerate(flank) if key in row)
                c = flank[r].index(key)
                if horizontal and 0 <= c + delta < len(flank[r]):
                    return flank[r][c + delta], last
                if direction == "RIGHT" and is_left:
                    new = rows[nearest_row(rows, row_center(r, len(flank)))][0]
                    return new, new
                if direction == "LEFT" and not is_left:
                    new = rows[nearest_row(rows, row_center(r, len(flank)))][-1]
                    return new, new
                if not horizontal and 0 <= r + delta < len(flank):
                    target_row = flank[r + delta]
                    x_norm = (c + 0.5) / len(flank[r])
                    new = min(target_row, key=lambda k: abs((target_row.index(k) + 0.5) / len(target_row) - x_norm))
                    return new, last
                if direction == "UP" and r == 0 and candidates:
                    return candidates[0], last
                return key, last
            row_index = next(i for i, row in enumerate(rows) if key in row)
            row = rows[row_index]
            col = row.index(key)
            if direction == "LEFT" and col == 0:
                return left_rows[nearest_row(left_rows, row_center(row_index, len(rows)))][-1], last
            if direction == "RIGHT" and col == len(row) - 1:
                return right_rows[nearest_row(right_rows, row_center(row_index, len(rows)))][0], last
            if horizontal:
                new = row[col + delta]
                return new, new
            if 0 <= row_index + delta < len(rows):
                new = nearest(rows[row_index + delta], row, key)
                return new, new
            if direction == "UP" and candidates:
                return candidates[0], last
            return key, last
        queue = deque([(current, self.last_key, [])])
        seen = set()
        path = None
        while queue:
            key, last, route = queue.popleft()
            if key == target:
                path = route
                self.last_key = last
                break
            if (key, last) in seen:
                continue
            seen.add((key, last))
            for direction in ("UP", "DOWN", "LEFT", "RIGHT"):
                new, remembered = move(key, last, direction)
                queue.append((new, remembered, route + [direction]))
        if path is None:
            raise AssertionError(f"No DPAD route from {current} to {target}")
        self.press(*path)
        actual = self.keys()
        if not actual.get(target, {}).get("selected"):
            self.save("navigation-failure.json", actual)
            raise AssertionError(f"Expected focus {target}, path {path}")

    def activate(self, key, long=False):
        self.focus(key)
        self.press("CENTER", long=long)

    def events(self):
        raw = self.adb("exec-out", "run-as", PROBE, "cat", "files/events.jsonl")
        return [json.loads(line) for line in raw.splitlines() if line.strip()]

    def text(self, field="A"):
        return next((e["value"] for e in reversed(self.events()) if e["event"] == "text" and e["field"] == field), "")

    def check(self, name, condition, **evidence):
        self.results.append({"name": name, "passed": bool(condition), **evidence})
        self.save("result.json", {"completed": False, "passed": False, "source": "ADB DPAD only", "checks": self.results})
        print(f"{name}: {'PASS' if condition else 'FAIL'}", flush=True)
        if not condition:
            self.capture("failure")
            raise AssertionError(name)

    def control(self, field, op="focus"):
        self.adb("shell", "am", "start", "--activity-single-top", "-n", f"{PROBE}/.MainActivity", "--es", "op", op, "--es", "field", field)
        time.sleep(.7)
        self.last_key = "q"

    def core_input(self):
        for char in "nihao":
            self.activate(char)
        self.capture("nihao-candidates")
        keys = self.keys()
        chosen = next((key for key, node in keys.items() if key.startswith("candidate:") and node["text"] == "你好"), None)
        self.check("nihao has 你好 candidate", chosen is not None)
        self.activate(chosen, long=True)
        self.check("long confirm commits candidate once without search", self.text() == "你好" and not any(e["event"] == "editorAction" for e in self.events()), actual=self.text())
        self.activate("backspace")
        self.check("backspace deletes one code point", self.text() == "你")
        self.activate("language")
        for char in "abc":
            self.activate(char)
        for char in "123":
            self.activate(char)
        self.check("English and numeric input", self.text() == "你abc123", actual=self.text())
        self.activate("editor", long=True)
        self.check("explicit search happens once", sum(e["event"] == "editorAction" and e["value"] == "3" for e in self.events()) == 1)
        # The host moves to B after SEARCH; explicitly return to A for the remaining checks.
        self.control("A")
        self.activate("symbols")
        self.activate("symbol:!")
        self.check("symbol input", self.text() == "你abc123!")
        self.press("BACK")
        self.check("back closes symbols panel", "q" in self.keys())
        if self.keys()["language"]["text"].startswith("中文"):
            self.activate("language")
        self.activate("cursor_left")
        self.activate("x")
        self.check("cursor button moves editor directly", self.text() == "你abc123x!")
        self.activate("cursor_right")

    def complete(self):
        self.save("result.json", {"completed": True, "passed": True, "scenario": self.args.scenario,
                                 "source": "ADB DPAD; LAN regression separately labelled", "checks": self.results})

    def run(self):
        before = self.snapshot()
        self.save("before.json", before)
        target = None
        try:
            if self.args.apk:
                apk = Path(self.args.apk).resolve()
                self.save("apk.json", {"path": str(apk), "sha256": hashlib.sha256(apk.read_bytes()).hexdigest()})
                self.adb("install", "-r", str(apk))
            self.adb("install", "-r", str(Path(self.args.probe_apk).resolve()))
            self.adb("push", str(Path(self.args.probe_apk).resolve()), self.helper)
            matches = [line.strip() for line in self.adb("shell", "ime", "list", "-a", "-s").splitlines() if line.split("/")[0] == self.args.package]
            if len(matches) != 1 or matches[0].split("/")[1] not in (SERVICE, ".ime.core.TrimeInputMethodService"):
                raise AssertionError(f"Unexpected IME: {matches}")
            target = matches[0]
            self.adb("shell", "ime", "enable", target)
            self.adb("shell", "ime", "set", target)
            self.adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
            self.adb("shell", "am", "force-stop", PROBE)
            self.adb("shell", "am", "start", "-n", f"{PROBE}/.MainActivity")
            self.wait_for_keyboard(target)
            for _ in range(30):
                if any(n["description"] == "tv:q" for n in self.nodes()) and not any("词库正在准备" in n["text"] for n in self.nodes()):
                    break
                time.sleep(1)
            self.capture("keyboard-initial")
            if self.args.scenario in ("all", "core"):
                self.core_input()
            if self.args.scenario == "core":
                self.complete()
                return
            if self.keys()["language"]["text"].startswith("英文"):
                self.activate("language")
            self.activate("n")
            self.activate("phone")
            self.check("phone composition choice", "choice:0" in self.keys())
            self.press("RIGHT", "CENTER")
            self.capture("phone-panel")
            phone_text = "\n".join(n["text"] for n in self.nodes())
            self.check("cancel composition opens phone panel", "等待手机连接" in phone_text)
            match = re.search(r"(http://[0-9.]+:\d+)/#pair=([A-Za-z0-9_-]{32})", phone_text)
            if match is None:
                raise AssertionError("Missing pairing address")
            origin, token = match.groups()
            code, client = RemoteLab.request(self, origin, "/api/pair", token, {})
            self.check("LAN pair from TV remote entry", code == 200)
            command = RemoteLab.command(client, 1, text="手机")
            code, ack = RemoteLab.request(self, origin, "/api/command", client["clientToken"], command)
            self.check("LAN submission after cancelling local composition", code == 200 and ack.get("status") == "COMMITTED" and self.text().count("手机") == 1)
            self.press("BACK")
            self.check("back closes phone and restores keyboard", "q" in self.keys())
            code, _ = RemoteLab.request(self, origin, "/api/command", client["clientToken"], RemoteLab.command(client, 2, text="SHOULD_NOT_APPEAR"))
            self.check("back revokes old phone session", code in (0, 401, 409) and "SHOULD_NOT_APPEAR" not in self.text())
            before_commit_choice = self.text()
            self.activate("n")
            candidate = self.keys()["candidate:0"]["text"]
            self.activate("phone")
            self.press("CENTER")
            self.check("submit composition opens phone without losing candidate",
                       any("等待手机连接" in n["text"] for n in self.nodes()) and
                       len(self.text()) == len(before_commit_choice) + len(candidate))
            self.press("BACK")
            self.activate("n")
            self.press("BACK")
            self.check("back cancels composition before hiding", "q" in self.keys() and not any(k.startswith("candidate:") for k in self.keys()))
            # Candidate pagination: pressing RIGHT at the end of the line advances automatically.
            self.activate("n")
            self.focus("candidate:0")
            first_page = self.keys()["candidate:0"]["text"]
            for _ in range(40):
                self.press("RIGHT")
                keys = self.keys()
                if "candidate:0" not in keys:
                    break
            second_page = self.keys()
            second_selected = next((k for k, n in second_page.items() if k.startswith("candidate:") and n.get("selected")), None)
            self.check("page change focuses next page candidate", "candidate:0" not in second_page and second_selected is not None)
            self.capture("candidate-page-two")
            self.press("LEFT")
            previous_page = self.keys()
            self.check("previous page returns to first page", previous_page.get("candidate:0", {}).get("text") == first_page)
            self.press("BACK", "BACK")
            self.check("second back hides keyboard", not self.keys())
            before_direction = len(self.events())
            self.press("DOWN")
            self.check("hidden keyboard lets host handle direction", any(e["event"] == "focus" and e["field"] == "B" and e["value"] == "true" for e in self.events()[before_direction:]))
            self.control("B")
            self.activate("language")
            self.activate("a")
            self.activate("editor")
            self.activate("b")
            self.check("multiline action inserts newline", self.text("B") == "a\nb", actual=self.text("B"))
            self.control("P")
            self.check("password has no phone entry", "phone" not in self.keys())
            self.activate("a")
            self.check("password local ASCII", self.text("P") == "a")
            self.capture("password-local")
            self.control("A")
            self.activate("settings")
            self.check("settings entry opens app", self.args.package in self.adb("shell", "dumpsys", "activity", "activities").split("mResumedActivity:")[-1].splitlines()[0])
            self.save("probe-events.json", self.events())
            self.complete()
        except Exception as error:
            self.save("result.json", {"completed": False, "passed": False, "error": str(error), "source": "ADB DPAD only", "checks": self.results})
            raise
        finally:
            try:
                try:
                    self.save("probe-events.json", self.events())
                finally:
                    self.restore(before, target)
            finally:
                self.adb("shell", "rm", "-f", self.helper, check=False)
                print(self.out, flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--package", default="io.github.paxtonpkj.trime.tv.debug")
    parser.add_argument("--out", required=True)
    parser.add_argument("--apk")
    parser.add_argument("--probe-apk", required=True)
    parser.add_argument("--scenario", choices=("all", "core", "edges"), default="all")
    args = parser.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_.]+", args.package):
        parser.error("Invalid package")
    DpadLab(args).run()


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print(f"ERROR: {error}", file=sys.stderr)
        sys.exit(1)
