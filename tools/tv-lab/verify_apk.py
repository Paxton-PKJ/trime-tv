#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Check package isolation, real ARMv7 ELF and bundled source dictionaries."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import subprocess
import zipfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--aapt2", required=True)
    parser.add_argument("--package", default="io.github.paxtonpkj.trime.tv.debug")
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[2]
    badging = subprocess.check_output([args.aapt2, "dump", "badging", str(args.apk)], text=True, encoding="utf-8")
    package = re.search(r"package: name='([^']+)'", badging).group(1)
    if package != args.package:
        raise AssertionError(f"Unexpected package: {package}")
    manifest = subprocess.check_output([args.aapt2, "dump", "xmltree", str(args.apk), "--file", "AndroidManifest.xml"], text=True, encoding="utf-8")
    for expected in [f"{package}.provider", f"{package}.fileprovider", "com.osfans.trime.ime.core.TrimeInputMethodService"]:
        if f'"{expected}"' not in manifest:
            raise AssertionError(f"Missing isolated manifest entry: {expected}")
    if '"com.osfans.trime.provider"' in manifest or '"com.osfans.trime.fileprovider"' in manifest:
        raise AssertionError("Official provider authority leaked into TV APK")
    for permission in ("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE"):
        if permission not in manifest:
            raise AssertionError(f"Missing LAN permission: {permission}")
    checked_assets = []
    web_assets = []
    with zipfile.ZipFile(args.apk) as archive:
        libraries = [name for name in archive.namelist() if name.startswith("lib/") and name.endswith(".so")]
        if not libraries or any(not name.startswith("lib/armeabi-v7a/") for name in libraries):
            raise AssertionError(f"Expected ARMv7-only JNI libraries: {libraries}")
        if "lib/armeabi-v7a/librime_jni.so" not in libraries:
            raise AssertionError("Rime JNI is absent")
        for name in libraries:
            header = archive.read(name)[:20]
            if header[:5] != b"\x7fELF\x01" or struct.unpack_from("<H", header, 18)[0] != 40:
                raise AssertionError(f"Not a 32-bit ARM ELF: {name}")
        entries = subprocess.check_output(["git", "ls-files", "-s", "app/src/main/assets"], cwd=root, text=True).splitlines()
        for entry in entries:
            mode, _, path = entry.partition("\t")
            if not mode.startswith("120000 "):
                continue
            link = subprocess.check_output(["git", "show", f"HEAD:{path}"], cwd=root, text=True).strip()
            source = ((root / path).parent / link).resolve()
            if not source.is_relative_to(root) or not source.is_file():
                raise AssertionError(f"Missing checked-in asset dependency: {path} -> {source}")
            asset = "assets/" + path.removeprefix("app/src/main/assets/")
            if archive.read(asset) != source.read_bytes():
                raise AssertionError(f"APK contains wrong asset bytes (check Git symlinks): {asset}")
            checked_assets.append(asset)
        for filename in ("index.html", "app.js", "queue.js", "style.css"):
            asset = f"assets/tv-web/{filename}"
            if archive.read(asset) != (root / "app/src/main/assets/tv-web" / filename).read_bytes():
                raise AssertionError(f"APK contains wrong web asset: {asset}")
            web_assets.append(asset)
        if "assets/shared/luna_pinyin.dict.yaml" not in checked_assets or "assets/shared/essay.txt" not in checked_assets:
            raise AssertionError("Expected pinned Rime dictionary links are absent from source index")
    print(json.dumps({
        "apk": str(args.apk.resolve()), "package": package,
        "sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(),
        "libraries": libraries, "verified_source_assets": checked_assets, "verified_web_assets": web_assets,
    }, indent=2))


if __name__ == "__main__":
    main()
