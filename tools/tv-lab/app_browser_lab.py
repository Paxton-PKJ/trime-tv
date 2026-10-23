#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""M2 TCL/XMBOX host compatibility. Only the static TCL fixture uses a dedicated ADB reverse."""
import argparse
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import re
import subprocess
import threading
import time
from browser_lab import BrowserLab


class QuietFiles(SimpleHTTPRequestHandler):
    def log_message(self, *args):
        pass


class AppLab(BrowserLab):
    def tap(self, node):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node["bounds"]))
        self.adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
        time.sleep(1)

    def host_nodes(self, package):
        return [n for n in self.nodes() if n["package"] == package]

    def editors(self, package, minimum=1):
        # WebView exposes its virtual accessibility nodes asynchronously after automation connects.
        for _ in range(10):
            nodes = self.host_nodes(package)
            editors = [n for n in nodes if "EditText" in n["class"]]
            if len(editors) >= minimum:
                return editors
            time.sleep(.3)
        self.save("editor-nodes-failure.json", nodes)
        raise AssertionError("No standard editor found")

    def assert_host_text(self, package, expected):
        for _ in range(10):
            nodes = self.host_nodes(package)
            if any(n["text"] == expected and "EditText" in n["class"] for n in nodes):
                return
            time.sleep(.3)
        self.save("host-nodes-failure.json", nodes)
        raise AssertionError("Host editor final value did not match")

    def run(self):
        before = self.snapshot()
        self.save("before.json", before)
        target, fixture, mapped = None, None, False
        self.bridge = None
        try:
            self.adb("push", str(Path("tools/tv-lab/probe/build/outputs/apk/debug/trime-tv-probe-debug.apk").resolve()), "/data/local/tmp/trime-tv-m1-probe.apk")
            target = next(i.strip() for i in before["ime_list"].splitlines() if i.split("/")[0] == self.args.package)
            self.adb("shell", "ime", "enable", target)
            self.adb("shell", "ime", "set", target)
            self.adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
            self.bridge = subprocess.Popen([self.args.node, "tests/tv-web/device-bridge.mjs", "chromium"],
                stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                text=True, encoding="utf-8", bufsize=1)
            if self.args.host == "tcl":
                assert "tcp:18767" not in before["reverse"], "Fixture port already mapped"
                fixture = ThreadingHTTPServer(("127.0.0.1", 18767), partial(QuietFiles, directory="tools/tv-lab/web"))
                threading.Thread(target=fixture.serve_forever, daemon=True).start()
                self.adb("reverse", "tcp:18767", "tcp:18767"); mapped = True
                package = "com.tcl.browser"
                self.adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "http://127.0.0.1:18767/",
                         "-n", "com.tcl.browser/.portal.browse.activity.BrowsePageActivity")
                time.sleep(5)
            else:
                package = "com.fongmi.android.tv"
                self.adb("shell", "am", "start", "-n", package + "/.ui.activity.HomeActivity")
                time.sleep(3)
                nodes = self.host_nodes(package)
                self.save("home-nodes.json", nodes)
                search = next(n for n in nodes if n["text"] == "搜索")
                self.tap(search)
                self.adb("shell", "input", "keyevent", "KEYCODE_DPAD_CENTER")
                time.sleep(1)
            nodes = self.host_nodes(package)
            self.save("initial-host-nodes.json", nodes)
            editors = self.editors(package)
            self.tap(editors[0]); self.wait_for_keyboard(target); time.sleep(5)
            self.browser("open", url=self.pairing_url())
            self.browser("send", text="你好 A😀123")
            self.assert_host_text(package, "你好 A😀123")
            self.browser("backspace")
            self.assert_host_text(package, "你好 A😀12")
            self.capture("host-input")
            self.results.append({"scenario": self.args.host + "_single_insert_backspace", "passed": True})
            self.adb("shell", "input", "keyevent", "KEYCODE_BACK")
            if self.args.host == "tcl":
                # End phone mode, then hide the restored local keyboard before measuring host bounds.
                time.sleep(.6)
                self.adb("shell", "input", "keyevent", "KEYCODE_BACK")
                time.sleep(.6)
                editors = self.editors(package, 2)
                self.tap(editors[1]); self.wait_for_keyboard(target)
                self.browser("open", url=self.pairing_url())
                self.browser("send", text="第一行\nsecond 😀")
                self.assert_host_text(package, "第一行\nsecond 😀")
                self.capture("host-multiline")
                self.results.append({"scenario": "tcl_textarea_multiline", "passed": True})
            self.save("result.json", {"passed": True, "source": "desktop_browser_direct_LAN", "host": self.args.host,
                "fixture_only_reverse": mapped, "phone_input_port_forwarded": False, "results": self.results})
        except Exception as error:
            self.capture("failure")
            self.save("result.json", {"passed": False, "error": type(error).__name__ + ": " + str(error), "results": self.results})
            raise
        finally:
            if self.bridge:
                try:
                    self.browser("close")
                    self.bridge.wait(timeout=10)
                except (BrokenPipeError, ValueError, subprocess.TimeoutExpired):
                    self.bridge.kill()
            if mapped:
                self.adb("reverse", "--remove", "tcp:18767")
            if fixture:
                fixture.shutdown(); fixture.server_close()
            self.adb("shell", "rm", "/data/local/tmp/trime-tv-m1-probe.apk", check=False)
            self.restore(before, target)
        print(self.out)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--node", default="node")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--package", default="io.github.paxtonpkj.trime.tv.debug")
    parser.add_argument("--out", required=True)
    parser.add_argument("--host", choices=["tcl", "xmbox"], required=True)
    AppLab(parser.parse_args()).run()
