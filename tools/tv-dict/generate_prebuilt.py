#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Compile the TV Rime dictionary on the build host and lay it out for the APK.

The TV never compiles dictionaries. A host rime_deployer built from the same
librime submodule as the APK compiles the vendored tv_pinyin sources once; the
results are packaged as lib/<abi>/lib*.so so the installer extracts them, and
the app only symlinks them at cold start.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[2]
VENDOR = ROOT / "app/data/rime/tv-pinyin"
LIBRIME = ROOT / "app/src/main/jni/librime"
HOST_PROJECT = ROOT / "tools/tv-dict/host-deployer"
TABLES = ("8105", "base", "ext", "tencent", "others")
# Runtime file name -> packaged native-library name (installer only extracts lib*.so).
ARTIFACTS = {
    "tv_pinyin.table.bin": "libtvrime_table.so",
    "tv_pinyin.prism.bin": "libtvrime_prism.so",
    "tv_pinyin.reverse.bin": "libtvrime_reverse.so",
    "tv_pinyin.schema.yaml": "libtvrime_schema.so",
    "default.yaml": "libtvrime_default.so",
}
SOURCES = ["default.yaml", "tv_pinyin.schema.yaml", "tv_pinyin.dict.yaml"] + [f"cn_dicts/{t}.dict.yaml" for t in TABLES]
WINDOWS_TOOLCHAINS = ["C:/environments/msys64/ucrt64/bin", "C:/msys64/ucrt64/bin"]


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as stream:
        for chunk in iter(lambda: stream.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def tool_env():
    env = dict(os.environ)
    extra = [p for p in env.get("TRIME_HOST_TOOLCHAIN", "").split(os.pathsep) if p]
    if os.name == "nt" and not extra:
        extra = [p for p in WINDOWS_TOOLCHAINS if Path(p, "g++.exe").is_file()][:1]
    sdk = env.get("ANDROID_HOME") or env.get("ANDROID_SDK_ROOT")
    if sdk:
        cmakes = sorted(Path(sdk, "cmake").glob("*/bin"))
        extra += [str(cmakes[-1])] if cmakes else []
    env["PATH"] = os.pathsep.join(extra + [env.get("PATH", "")])
    return env


def run(args, env, log, cwd=None):
    # Windows resolves the executable from the parent PATH, not env["PATH"].
    executable = shutil.which(str(args[0]), path=env["PATH"]) or str(args[0])
    args = [executable] + list(args[1:])
    with open(log, "ab") as output:
        output.write(("$ " + " ".join(map(str, args)) + "\n").encode())
        output.flush()
        result = subprocess.run(list(map(str, args)), cwd=cwd, env=env, stdout=output, stderr=subprocess.STDOUT)
    if result.returncode:
        raise SystemExit(f"Command failed ({result.returncode}), see {log}: {args[0]}")


def librime_revision():
    head = (LIBRIME / ".git")
    result = subprocess.run(["git", "-C", str(LIBRIME), "rev-parse", "HEAD"], capture_output=True, text=True)
    if result.returncode or not result.stdout.strip():
        raise SystemExit(f"Cannot read librime revision from {head}")
    return result.stdout.strip()


def build_deployer(cache, env):
    cache.mkdir(parents=True, exist_ok=True)
    exe = cache / ("rime_deployer.exe" if os.name == "nt" else "rime_deployer")
    log = cache / "host-build.log"
    if not (cache / "CMakeCache.txt").is_file():
        cxx, cc = shutil.which("g++", path=env["PATH"]), shutil.which("gcc", path=env["PATH"])
        if not cxx or not cc:
            raise SystemExit("Host g++/gcc not found; set TRIME_HOST_TOOLCHAIN to its bin directory")
        run(["cmake", "-S", HOST_PROJECT, "-B", cache, "-G", "Ninja",
             f"-DCMAKE_C_COMPILER={cc}", f"-DCMAKE_CXX_COMPILER={cxx}"], env, log)
    run(["cmake", "--build", cache, "--target", "rime_deployer"], env, log)
    if not exe.is_file():
        raise SystemExit(f"Host deployer missing after build: {exe}")
    return exe


def compile_dictionary(deployer, work, env):
    shared, user, staging = work / "shared", work / "user", work / "staging"
    for directory in (shared / "cn_dicts", user, staging):
        directory.mkdir(parents=True)
    for name in SOURCES:
        shutil.copyfile(VENDOR / name, shared / name)
    run([deployer, "--build", user, shared, staging], env, work / "deployer.log", cwd=work)
    produced = sorted(p.name for p in staging.iterdir())
    if produced != sorted(ARTIFACTS):
        raise SystemExit(f"Unexpected deployer outputs: {produced}")
    return staging


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True, help="generated root; jniLibs/ and assets/ are created")
    parser.add_argument("--abis", required=True, help="comma-separated packaged ABIs")
    parser.add_argument("--cache", type=Path, default=ROOT / "build/tv-dict-host")
    args = parser.parse_args()
    env = tool_env()
    deployer = build_deployer(args.cache.resolve(), env)
    with tempfile.TemporaryDirectory(prefix="tv-dict-") as temporary:
        staging = compile_dictionary(deployer, Path(temporary), env)
        artifacts = {name: {"library": lib, "bytes": (staging / name).stat().st_size, "sha256": sha256(staging / name)}
                     for name, lib in ARTIFACTS.items()}
        sources = {name: {"bytes": (VENDOR / name).stat().st_size, "sha256": sha256(VENDOR / name)} for name in SOURCES}
        revision = librime_revision()
        identity = hashlib.sha256(json.dumps([revision, sources, artifacts], sort_keys=True).encode()).hexdigest()[:16]
        output = args.output.resolve()
        if output.exists():
            shutil.rmtree(output)
        for abi in args.abis.split(","):
            target = output / "jniLibs" / abi
            target.mkdir(parents=True)
            for name, entry in artifacts.items():
                shutil.copyfile(staging / name, target / entry["library"])
        assets = output / "assets"
        assets.mkdir(parents=True)
        lines = [f"id={identity}", f"librime={revision}"] + [
            f"{name}={entry['library']}:{entry['bytes']}:{entry['sha256']}" for name, entry in artifacts.items()]
        (assets / "tv_prebuilt.properties").write_text("\n".join(lines) + "\n", encoding="ascii")
        manifest = {"id": identity, "librime": revision, "deployer": {"sha256": sha256(deployer)},
                    "sources": sources, "artifacts": artifacts, "abis": args.abis.split(",")}
        (output / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"id": identity, "output": str(output)}))


if __name__ == "__main__":
    sys.exit(main())
