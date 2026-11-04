#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Verify the pinned five-table TV dictionary sources and the build-time compiled APK artifacts.

The TV never compiles: sources stay in the repository, the APK carries only artifacts
compiled on the build host (tools/tv-dict/generate_prebuilt.py) as lib/<abi>/libtvrime_*.so.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess

REPOSITORY = "https://github.com/iDvel/rime-ice"
COMMIT = "da1fbe602e38f26db846fa10120ee64c2b0324c0"
TABLES = ("8105", "base", "ext", "tencent", "others")
VENDOR = Path("app/data/rime/tv-pinyin")
SHARED = Path("app/src/main/assets/shared")
PREBUILT_MANIFEST = Path("app/build/generated/tv-prebuilt/manifest.json")
ARTIFACTS = {
    "tv_pinyin.table.bin": "libtvrime_table.so",
    "tv_pinyin.prism.bin": "libtvrime_prism.so",
    "tv_pinyin.reverse.bin": "libtvrime_reverse.so",
    "tv_pinyin.schema.yaml": "libtvrime_schema.so",
    "default.yaml": "libtvrime_default.so",
}
SOURCES = ["default.yaml", "tv_pinyin.schema.yaml", "tv_pinyin.dict.yaml"] + [f"cn_dicts/{t}.dict.yaml" for t in ("8105", "base", "ext", "tencent", "others")]
WRAPPER = """# Project-written wrapper; upstream tables are unmodified.
---
name: tv_pinyin
version: "2026-10-27"
sort: by_weight
use_preset_vocabulary: false
import_tables:
  - cn_dicts/8105
  - cn_dicts/base
  - cn_dicts/ext
  - cn_dicts/tencent
  - cn_dicts/others
...
"""
SCHEMA = """# Project-written minimal TV schema; no upstream executable configuration.
schema:
  schema_id: tv_pinyin
  name: TV 拼音
  version: "2026-10-27"
  author: Trime TV contributors
  description: 固定雾凇中文数据，标准拼音基本输入
switches:
  - name: ascii_mode
    reset: 0
    states: [中文, 西文]
engine:
  processors: [ascii_composer, speller, punctuator, selector, navigator, express_editor]
  segmentors: [ascii_segmentor, abc_segmentor, punct_segmentor, fallback_segmentor]
  translators: [script_translator, punct_translator]
  filters: [uniquifier]
speller:
  alphabet: abcdefghijklmnopqrstuvwxyz
  delimiter: " '"
translator:
  dictionary: tv_pinyin
  enable_user_dict: true
punctuator:
  half_shape:
    ",": "，"
    ".": "。"
    "?": "？"
    "!": "！"
    ":": "："
    ";": "；"
  full_shape:
    ",": "，"
    ".": "。"
    "?": "？"
    "!": "！"
    ":": "："
    ";": "；"
"""
DEFAULT = """# Project-owned TV defaults. User patches are maintained separately.
config_version: "2026-10-27"
schema_list:
  - schema: tv_pinyin
menu:
  page_size: 5
switcher:
  caption: 方案选单
  hotkeys: [Control+grave]
  save_options: [ascii_mode]
  fold_options: true
  abbreviate_options: true
ascii_composer:
  good_old_caps_lock: true
  switch_key:
    Caps_Lock: clear
    Shift_L: commit_code
    Shift_R: commit_code
    Control_L: noop
    Control_R: noop
"""


def require(condition, message):
    if not condition:
        raise AssertionError(message)


def normalized(data):
    # These three project-owned files deliberately form a closed minimal config.
    # Comparing non-comment lines also rejects duplicate keys and hidden extensions.
    return [line.rstrip() for line in data.splitlines() if line.strip() and not line.lstrip().startswith("#")]


def reject_legacy(paths):
    for path in paths:
        name = Path(path).name
        require(not (name.startswith(("luna_", "stroke", "rime_ice", "melt_eng", "radical_pinyin"))
                     or name in ("essay.txt", "pinyin.yaml") or name.endswith(".lua")),
                f"Legacy or extension resource is bundled: {path}")
        if name.endswith(".schema.yaml"):
            require(name == "tv_pinyin.schema.yaml", f"Unexpected bundled schema: {path}")


def verify_source(root):
    root = Path(root).resolve()
    vendor, shared = root / VENDOR, root / SHARED
    require((vendor / "UPSTREAM.json").is_file(), "Missing UPSTREAM.json")
    manifest = json.loads((vendor / "UPSTREAM.json").read_text(encoding="utf-8"))
    require(manifest.get("repository") == REPOSITORY and manifest.get("commit") == COMMIT, "Wrong pinned upstream")
    expected = [f"cn_dicts/{name}.dict.yaml" for name in TABLES] + ["README.md", "LICENSE"]
    require([entry["path"] for entry in manifest["files"]] == expected, "Manifest must contain five ordered tables, README and LICENSE")
    require(bool(manifest.get("localChanges")), "Missing local change notice")
    for entry in manifest["files"]:
        path = vendor / entry["path"]
        require(path.is_file(), f"Missing upstream file: {entry['path']}")
        data = path.read_bytes()
        require(len(data) == entry["bytes"] and hashlib.sha256(data).hexdigest() == entry["sha256"], f"Upstream bytes differ: {entry['path']}")
    require((vendor / "NOTICE.sources.md").is_file(), "Missing source attribution notice")
    for name, expected_config in (("tv_pinyin.dict.yaml", WRAPPER), ("tv_pinyin.schema.yaml", SCHEMA), ("default.yaml", DEFAULT)):
        path = vendor / name
        require(path.is_file(), f"Missing project config: {name}")
        require(normalized(path.read_text(encoding="utf-8")) == normalized(expected_config), f"Non-minimal or invalid project config: {name}")
    # Dictionary sources are compiled on the build host and must not be bundled.
    for name in ["tv_pinyin.dict.yaml"] + expected[:5]:
        require(not (shared / name).exists() and not (shared / name).is_symlink(), f"Dictionary source must not be bundled: {name}")
    for name in ["default.yaml", "tv_pinyin.schema.yaml"]:
        path = shared / name
        require(path.is_file(), f"Missing asset or dangling link: {name}")
        require(path.read_bytes() == (vendor / name).read_bytes(), f"Asset bytes differ: {name}")
        if path.is_symlink():
            require(path.resolve() == (vendor / name).resolve(), f"Wrong asset link: {name}")
    paths = list(shared.rglob("*"))
    reject_legacy(p.relative_to(shared).as_posix() for p in paths)
    for path in paths:
        if path.is_symlink():
            require(path.is_file() and path.resolve().is_relative_to(root), f"Dangling/outside asset link: {path}")
        require(not path.name.endswith(".dict.yaml"), f"Dictionary source must not be bundled: {path}")
        if not path.is_file() or path.suffix != ".yaml":
            continue
        text = "\n".join(line for line in path.read_text(encoding="utf-8").splitlines() if not line.lstrip().startswith("#"))
        require(not re.search(r"\b(?:lua_(?:processor|translator|filter)|melt_eng|radical_pinyin|luna_pinyin|essay)\b", text), f"Forbidden config dependency: {path}")
        # A theme may name a stroke keyboard; only schema/dictionary references
        # introduce runtime dependencies on the excluded stroke dictionary.
        for ref in re.findall(r"(?:dictionary|schema|schema_id):[ \t]*['\"]?([\w.-]+)", text):
            require(ref == "tv_pinyin", f"Unexpected schema/dictionary dependency: {path} -> {ref}")
        for ref in re.findall(r"(?:__include|import_preset):\s*['\"]?([\w.-]+)", text):
            require((shared / f"{ref}.yaml").is_file(), f"Dangling config dependency: {path} -> {ref}")
    tables = manifest["files"][:5]
    return {"repository": REPOSITORY, "commit": COMMIT, "schema": "tv_pinyin", "tables": tables,
            "raw_table_bytes": sum(entry["bytes"] for entry in tables), "dependencies": "no dangling or script dependencies"}


def librime_revision(root):
    result = subprocess.run(["git", "-C", str(Path(root) / "app/src/main/jni/librime"), "rev-parse", "HEAD"],
                            capture_output=True, text=True)
    require(result.returncode == 0 and result.stdout.strip(), "Cannot read librime revision")
    return result.stdout.strip()


def verify_prebuilt(archive, root, manifest_path=None):
    """APK artifacts equal the generator manifest, which was built from the current sources."""
    root = Path(root)
    manifest = json.loads(Path(manifest_path or root / PREBUILT_MANIFEST).read_text(encoding="utf-8"))
    for name in SOURCES:
        data = (root / VENDOR / name).read_bytes()
        entry = manifest["sources"].get(name)
        require(entry and entry["bytes"] == len(data) and entry["sha256"] == hashlib.sha256(data).hexdigest(),
                f"Prebuilt artifacts were compiled from different sources: {name}")
    require(sorted(manifest["sources"]) == sorted(SOURCES), "Prebuilt manifest source set differs")
    require(manifest["librime"] == librime_revision(root), "Prebuilt artifacts were compiled by a different librime")
    require({k: v["library"] for k, v in manifest["artifacts"].items()} == ARTIFACTS, "Unexpected prebuilt artifact set")
    properties = dict(line.split("=", 1) for line in archive.read("assets/tv_prebuilt.properties").decode("ascii").splitlines() if line)
    require(properties.get("id") == manifest["id"] and properties.get("librime") == manifest["librime"], "APK prebuilt manifest id differs")
    abis = sorted({name.split("/")[1] for name in archive.namelist() if name.startswith("lib/") and name.endswith(".so")})
    require(abis, "APK has no native library directory")
    for name, entry in manifest["artifacts"].items():
        require(properties.get(name) == f"{entry['library']}:{entry['bytes']}:{entry['sha256']}", f"APK prebuilt manifest differs: {name}")
        for abi in abis:
            data = archive.read(f"lib/{abi}/{entry['library']}")
            require(len(data) == entry["bytes"] and hashlib.sha256(data).hexdigest() == entry["sha256"], f"APK artifact bytes differ: {abi}/{entry['library']}")
    table = archive.getinfo(f"lib/{abis[0]}/{ARTIFACTS['tv_pinyin.table.bin']}")
    return {"id": manifest["id"], "librime": manifest["librime"], "abis": abis,
            "artifacts": {name: {"bytes": e["bytes"], "sha256": e["sha256"]} for name, e in manifest["artifacts"].items()},
            "apk_table_compressed_bytes": table.compress_size}


def verify_archive(archive, root, prebuilt_manifest=None):
    result = verify_source(root)
    prefix = "assets/shared/"
    names = [name for name in archive.namelist() if name.startswith(prefix)]
    reject_legacy(name[len(prefix):] for name in names)
    require(not any(name.endswith(".dict.yaml") for name in archive.namelist()), "APK bundles dictionary sources")
    checked = []
    # Walk the current tree, including new nested links, never stale HEAD links.
    for path in sorted((Path(root) / SHARED).rglob("*")):
        if not path.is_file():
            continue
        name = prefix + path.relative_to(Path(root) / SHARED).as_posix()
        require(name in names, f"APK missing resource: {name}")
        require(archive.read(name) == path.read_bytes(), f"APK resource bytes differ: {name}")
        checked.append(name)
    expected = set(checked)
    require(all(name in expected or name.endswith("/") for name in names), "APK has stale shared assets")
    result.update(verified_source_assets=checked, prebuilt=verify_prebuilt(archive, root, prebuilt_manifest))
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[2])
    args = parser.parse_args()
    print(json.dumps(verify_source(args.root), indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
