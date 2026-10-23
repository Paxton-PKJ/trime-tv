#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""M2 desktop Chromium/WebKit -> actual TV HTTP -> real InputConnection, without forwarding."""
import argparse
import json
from pathlib import Path
import subprocess
import time
from remote_lab import RemoteLab, PROBE


class BrowserLab(RemoteLab):
    def browser(self, op, **kwargs):
        self.bridge.stdin.write(json.dumps(dict(op=op, **kwargs), ensure_ascii=False) + "\n")
        self.bridge.stdin.flush()
        result = json.loads(self.bridge.stdout.readline())
        assert result["ok"], (op, result)

    def run(self):
        before = self.snapshot()
        self.save("before.json", before)
        target = None
        self.bridge = None
        try:
            if self.args.apk:
                self.adb("install", "-r", str(Path(self.args.apk).resolve()))
            if self.args.probe_apk:
                self.adb("install", "-r", str(Path(self.args.probe_apk).resolve()))
            helper = Path(self.args.probe_apk or "tools/tv-lab/probe/build/outputs/apk/debug/trime-tv-probe-debug.apk").resolve()
            self.adb("push", str(helper), "/data/local/tmp/trime-tv-m1-probe.apk")
            matches = [i.strip() for i in self.adb("shell", "ime", "list", "-a", "-s").splitlines()
                       if i.split("/")[0] == self.args.package]
            assert len(matches) == 1
            target = matches[0]
            self.adb("shell", "ime", "enable", target)
            self.adb("shell", "ime", "set", target)
            self.adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
            self.adb("shell", "am", "force-stop", PROBE)
            self.adb("shell", "am", "start", "-n", f"{PROBE}/.MainActivity")
            self.wait_for_keyboard(target)
            time.sleep(8)
            self.bridge = subprocess.Popen(
                [self.args.node, "tests/tv-web/device-bridge.mjs", self.args.browser],
                stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                text=True, encoding="utf-8", bufsize=1)
            url = self.pairing_url()
            self.capture("qr-waiting")
            self.browser("qr", path=str(self.out / "qr-waiting.png"), url=url)
            self.results.append({"scenario": "TV_screenshot_QR_decodes_to_actual_URL", "passed": True})
            self.browser("open", url=url)
            self.capture("phone-connected")
            self.browser("screenshot", path=str(self.out / "phone-page.png"))
            expected = ""
            for text in ["你好", "abc XYZ", "123456", "你好 A😀", "字" * 1000]:
                self.browser("send", text=text)
                expected += text
                self.assert_text("A", expected)
            self.control("select", start=0, end=len(expected) + 1)  # emoji adds one UTF-16 unit
            self.browser("send", text="你好 A😀")
            self.assert_text("A", "你好 A😀")
            self.browser("backspace")
            self.assert_text("A", "你好 A")
            self.control("select", start=0, end=2)
            self.browser("send", text="测试")
            self.assert_text("A", "测试 A")
            self.browser("action")
            self.browser("draft", text="旧页面草稿")
            self.control("focus", "B")
            self.browser("ended", draft="旧页面草稿")
            self.assert_text("B", "")
            self.browser("open", url=self.pairing_url())
            self.browser("send", text="第一行\nsecond 😀")
            self.assert_text("B", "第一行\nsecond 😀")
            self.browser("backspace")
            self.assert_text("B", "第一行\nsecond ")
            self.browser("draft", text="隐藏后草稿")
            self.control("hide", "B")
            self.browser("ended", draft="隐藏后草稿")
            events = self.events()
            assert sum(e["event"] == "editorAction" and e["field"] == "A" for e in events) == 1
            assert sum(e["event"] == "commitText" and e["value"] == "字" * 1000 for e in events) == 1
            self.results.append({"scenario": "search_once_and_long_text_once", "passed": True})
            self.results.append({"scenario": "A_to_B_and_hide_disable_old_page_preserve_draft", "passed": True})
            self.save("result.json", {"passed": True, "source": "desktop_browser_direct_LAN",
                "browser": self.args.browser, "real_phone_verified": False, "results": self.results})
        except Exception as error:
            self.save("result.json", {"passed": False, "error": str(error), "results": self.results})
            raise
        finally:
            if self.bridge:
                try:
                    self.browser("close")
                except (BrokenPipeError, ValueError):
                    pass
                try:
                    self.bridge.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    self.bridge.kill()
            try:
                self.events()
            finally:
                self.adb("shell", "rm", "/data/local/tmp/trime-tv-m1-probe.apk", check=False)
                self.restore(before, target)
        print(self.out)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--node", default="node")
    parser.add_argument("--browser", choices=["chromium", "webkit"], default="chromium")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--package", default="io.github.paxtonpkj.trime.tv.debug")
    parser.add_argument("--out", required=True)
    parser.add_argument("--apk")
    parser.add_argument("--probe-apk")
    BrowserLab(parser.parse_args()).run()
