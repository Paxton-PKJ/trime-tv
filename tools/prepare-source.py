#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Prepare upstream's required Lua patch and repair Windows symlink stubs safely."""
from pathlib import Path
import os
import subprocess

ROOT = Path(__file__).resolve().parents[1]


def git(*args, check=True):
    return subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True, check=check)


def main():
    links = 0
    # Current asset tree is authoritative: new nested links need no Git staging,
    # and deleted legacy links must not be recreated from HEAD.
    asset_root = ROOT / "app/src/main/assets"
    indexed_links = set()
    for entry in git("ls-files", "-s").stdout.splitlines():
        mode, _, relative = entry.partition("\t")
        if not mode.startswith("120000 "):
            continue
        path = ROOT / relative
        if path.is_relative_to(asset_root):
            indexed_links.add(path)
            continue
        target = git("show", f"HEAD:{relative}").stdout.strip()
        resolved = (path.parent / target).resolve()
        if not resolved.is_relative_to(ROOT) or not resolved.is_file():
            raise RuntimeError(f"Initialize pinned submodules first: {relative} -> {resolved}")
        needs_link = not path.is_symlink()
        if path.is_symlink():
            if path.resolve() != resolved:
                raise RuntimeError(f"Refusing to replace modified symlink: {relative}")
            # Win32 symlink reparse targets need native separators; Python can
            # resolve a slash-form target that java.io.File cannot open.
            needs_link = os.name == "nt" and os.readlink(path) != os.path.normpath(target)
        else:
            if not path.is_file() or path.read_text(encoding="utf-8").strip() != target:
                raise RuntimeError(f"Refusing to replace modified link stub: {relative}")
        if needs_link:
            temporary = path.with_name(path.name + ".tv-link")
            # Create the link before replacing the untouched Git stub. If Windows
            # disallows symlinks, the original remains intact and the build stops.
            try:
                os.symlink(os.path.normpath(target), temporary)
                os.replace(temporary, path)
            finally:
                if temporary.is_symlink():
                    temporary.unlink()
            print(f"Restored native symlink: {relative}")
        links += 1
    for path in sorted(set(asset_root.rglob("*")) | indexed_links):
        if not path.exists() and not path.is_symlink():
            continue  # Intentional working-tree deletion.
        if path.is_dir():
            continue
        if path.is_symlink():
            target = os.readlink(path)
        elif path in indexed_links:
            target = path.read_text(encoding="utf-8").strip()
            if "\n" in target or not target.startswith(("../", "..\\")):
                raise RuntimeError(f"Refusing to replace modified link stub: {path.relative_to(ROOT)}")
        else:
            continue
        resolved = (path.parent / target).resolve()
        if not resolved.is_relative_to(ROOT) or not resolved.is_file():
            raise RuntimeError(f"Missing asset dependency: {path.relative_to(ROOT)} -> {resolved}")
        if not path.is_symlink() or (os.name == "nt" and target != os.path.normpath(target)):
            temporary = path.with_name(path.name + ".tv-link")
            try:
                os.symlink(os.path.normpath(target), temporary)
                os.replace(temporary, path)
            finally:
                if temporary.is_symlink():
                    temporary.unlink()
            print(f"Restored native symlink: {path.relative_to(ROOT)}")
        links += 1
    if not links:
        raise RuntimeError("No pinned Rime asset links found")
    git("config", "core.symlinks", "true")
    patch = ("--directory=app/src/main/jni/librime-lua-deps", "patches/lua.patch")
    if git("apply", "--check", *patch, check=False).returncode == 0:
        git("apply", *patch)
        print("Applied upstream patches/lua.patch (also required by make debug)")
    elif git("apply", "--reverse", "--check", *patch, check=False).returncode == 0:
        print("Upstream Lua patch already applied")
    else:
        raise RuntimeError("Lua dependency differs from pinned source plus upstream patch")
    print(f"Source ready: {links} source symlinks verified")


if __name__ == "__main__":
    main()
