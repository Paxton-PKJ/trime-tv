#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""M1 synthetic desktop-to-TV LAN evidence. Does not count as real-phone acceptance."""
import argparse
import json
import re
import socket
import time
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import Request, build_opener, ProxyHandler

from lab import Lab, PROBE


class RemoteLab(Lab):
    def __init__(self, args):
        super().__init__(args)
        self.http = build_opener(ProxyHandler({}))
        self.results = []

    def control(self, op, field="A", start=None, end=None):
        argv = ["shell", "am", "start", "--activity-single-top", "-n", f"{PROBE}/.MainActivity",
                "--es", "op", op, "--es", "field", field]
        if start is not None:
            argv += ["--ei", "start", str(start), "--ei", "end", str(end)]
        self.adb(*argv)
        time.sleep(.6)

    def nodes(self):
        # Stock uiautomator dumps only the host. Retrieve all interactive windows via shell helper.
        raw = self.adb("shell", "CLASSPATH=/data/local/tmp/trime-tv-m1-probe.apk", "app_process", "/",
                       f"{PROBE}.WindowDump")
        return json.loads(next(line for line in raw.splitlines() if line.startswith("[")))

    def pairing_url(self):
        nodes = self.nodes()
        button = next((n for n in nodes if n.get("text") == "手机输入"), None)
        if button is None:
            self.capture("phone-entry-unavailable")
            self.save("visible-labels.json", [{k: n.get(k) for k in ("text", "class", "bounds", "package")} for n in nodes])
            raise AssertionError("Phone entry not found in current IME")
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", button.get("bounds")))
        self.adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
        time.sleep(.8)
        text = "\n".join(n.get("text", "") for n in self.nodes())
        match = re.search(r"(http://[0-9.]+:\d+)/#pair=([A-Za-z0-9_-]{32})", text)
        if not match:
            raise AssertionError("Phone mode did not expose a LAN address")
        origin, pair = match.groups()
        host = urlsplit(origin).hostname
        # This is the TV interface address, reached from the desktop via LAN, never loopback/forward.
        if host in ("127.0.0.1", "localhost"):
            raise AssertionError("Loopback is not LAN evidence")
        return origin + "/#pair=" + pair

    def open_mode(self):
        origin, pair = self.pairing_url().split("/#pair=")
        code, client = self.request(origin, "/api/pair", pair, {})
        assert code == 200, ("pair", code)
        self.results.append({"scenario": "desktop_LAN_pair", "origin": origin, "code": code})
        return origin, client

    def request(self, origin, path, token, body=None):
        headers = {"Origin": origin, "Authorization": "Bearer " + token}
        data = None
        if body is not None:
            headers["Content-Type"] = "application/json"
            data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        request = Request(origin + path, data=data, headers=headers)
        try:
            with self.http.open(request, timeout=7) as response:
                return response.status, json.loads(response.read())
        except HTTPError as error:
            return error.code, json.loads(error.read())
        except (URLError, OSError):
            return 0, {"error": "LISTENER_CLOSED"}

    @staticmethod
    def command(client, seq, kind="insert", text=None):
        body = {k: client[k] for k in ("sessionId", "generation")}
        body.update(seq=seq, type=kind)
        if text is not None:
            body["text"] = text
        return body

    def submit(self, origin, client, body, expected="COMMITTED", code=200):
        actual, result = self.request(origin, "/api/command", client["clientToken"], body)
        assert actual == code and result.get("status") == expected, (actual, result)
        self.results.append({"scenario": body["type"], "seq": body["seq"], "code": actual, "status": result["status"]})

    def lost_ack(self, origin, client, body):
        url = urlsplit(origin)
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        header = (f"POST /api/command HTTP/1.1\r\nHost: {url.netloc}\r\nOrigin: {origin}\r\n"
                  f"Authorization: Bearer {client['clientToken']}\r\nContent-Type: application/json\r\n"
                  f"Content-Length: {len(data)}\r\n\r\n").encode()
        with socket.create_connection((url.hostname, url.port), timeout=7) as connection:
            connection.sendall(header + data)
            # Deliberately discard the response; confirm via state, then retry the same seq.
        for _ in range(20):
            code, state = self.request(origin, "/api/state", client["clientToken"])
            if code == 200 and state["lastSeq"] == body["seq"]:
                break
            time.sleep(.1)
        else:
            raise AssertionError("Dropped-ACK command did not reach editor")
        self.submit(origin, client, body, "DUPLICATE")
        self.results.append({"scenario": "lost_ACK_retry", "passed": True})

    def events(self):
        raw = self.adb("exec-out", "run-as", PROBE, "cat", "files/events.jsonl")
        (self.out / "probe-events.jsonl").write_text(raw + "\n", encoding="utf-8")
        return [json.loads(line) for line in raw.splitlines() if line]

    def assert_text(self, field, expected):
        # A successful IPC ACK precedes the host's TextWatcher and file flush.
        deadline = time.monotonic() + 5
        while True:
            events = self.events()
            values = [e["value"] for e in events if e["event"] == "text" and e["field"] == field]
            actual = values[-1] if values else ""
            if actual == expected or time.monotonic() >= deadline:
                break
            time.sleep(.2)
        assert actual == expected, (field, actual, expected)
        self.results.append({"scenario": "final_text", "field": field, "value": actual})

    def revoked(self, origin, client, seq, scenario):
        code, _ = self.request(origin, "/api/command", client["clientToken"], self.command(client, seq, text="SHOULD_NOT_APPEAR"))
        assert code in (0, 401, 409), (scenario, code)
        self.results.append({"scenario": scenario, "code": code, "passed": True})

    def run(self):
        before = self.snapshot()
        self.save("before.json", before)
        target = None
        try:
            if self.args.apk:
                self.adb("install", "-r", str(Path(self.args.apk).resolve()))
            if self.args.probe_apk:
                self.adb("install", "-r", str(Path(self.args.probe_apk).resolve()))
            helper = Path(self.args.probe_apk or "tools/tv-lab/probe/build/outputs/apk/debug/trime-tv-probe-debug.apk").resolve()
            self.adb("push", str(helper), "/data/local/tmp/trime-tv-m1-probe.apk")
            for _ in range(20):
                matches = [i.strip() for i in self.adb("shell", "ime", "list", "-a", "-s").splitlines()
                           if i.split("/")[0] == self.args.package]
                if len(matches) == 1:
                    break
                time.sleep(.5)
            assert len(matches) == 1, "TV IME not uniquely registered"
            target = matches[0]
            self.adb("shell", "ime", "enable", target)
            self.adb("shell", "ime", "set", target)
            self.adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
            self.adb("shell", "am", "force-stop", PROBE)
            self.adb("shell", "am", "start", "-n", f"{PROBE}/.MainActivity")
            self.wait_for_keyboard(target)
            time.sleep(8)  # M0 engine startup; M4 will expose explicit initialization progress.
            origin, client = self.open_mode()
            self.capture("phone-mode-paired")
            self.submit(origin, client, self.command(client, 2, text="skip"), "OUT_OF_ORDER", 409)
            self.submit(origin, client, self.command(client, 1, text="你好"))
            self.lost_ack(origin, client, self.command(client, 2, text="A😀"))
            self.assert_text("A", "你好A😀")
            self.submit(origin, client, self.command(client, 3, "backspace"))
            self.assert_text("A", "你好A")
            self.control("select", start=2, end=3)
            self.submit(origin, client, self.command(client, 4, text="B😀"))
            self.assert_text("A", "你好B😀")
            self.control("select", start=2, end=5)
            self.submit(origin, client, self.command(client, 5, "backspace"))
            self.assert_text("A", "你好")
            self.submit(origin, client, self.command(client, 6, "editor_action"))
            self.control("focus", "B")
            self.revoked(origin, client, 7, "A_to_B")
            self.assert_text("B", "")
            new_origin, second = self.open_mode()
            self.revoked(new_origin, client, 7, "old_token_on_new_listener")
            self.submit(new_origin, second, self.command(second, 1, text="B\n😀"))
            self.assert_text("B", "B\n😀")
            self.control("restart", "B")
            self.revoked(new_origin, second, 2, "restart_input")
            self.control("focus", "P")
            assert not any(n.get("text") in ("手机输入", "结束手机输入") for n in self.nodes())
            self.results.append({"scenario": "password_entry_hidden", "passed": True})
            self.control("focus", "B")
            hide_origin, hide_client = self.open_mode()
            self.control("hide", "B")
            self.revoked(hide_origin, hide_client, 1, "hidden_view")
            self.assert_text("A", "你好")
            self.assert_text("B", "B\n😀")
            self.assert_text("P", "")
            events = self.events()
            assert sum(e["event"] == "commitText" and e["value"] == "A😀" for e in events) == 1
            assert any(e["event"] == "deleteCodePoints" for e in events)
            assert any(e["event"] == "editorAction" for e in events)
            self.save("result.json", {"passed": True, "source": "desktop_direct_LAN", "real_phone_verified": False, "results": self.results})
        except Exception as error:
            self.save("result.json", {"passed": False, "error": str(error), "results": self.results})
            self.events()
            raise
        finally:
            self.adb("shell", "rm", "/data/local/tmp/trime-tv-m1-probe.apk", check=False)
            self.restore(before, target)
        print(self.out)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--package", default="io.github.paxtonpkj.trime.tv.debug")
    parser.add_argument("--out", required=True)
    parser.add_argument("--apk")
    parser.add_argument("--probe-apk")
    RemoteLab(parser.parse_args()).run()


if __name__ == "__main__":
    main()
