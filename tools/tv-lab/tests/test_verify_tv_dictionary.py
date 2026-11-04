import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest import mock
import zipfile


SCRIPT = Path(__file__).resolve().parents[1] / "verify_tv_dictionary.py"
spec = importlib.util.spec_from_file_location("verify_tv_dictionary", SCRIPT)
verify = importlib.util.module_from_spec(spec)
spec.loader.exec_module(verify)


class DictionaryVerificationTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.vendor = self.root / verify.VENDOR
        self.shared = self.root / verify.SHARED
        self.vendor.mkdir(parents=True)
        self.shared.mkdir(parents=True)
        # Tiny tables are only parser fixtures; real source/APK checks run separately.
        files = []
        for name in verify.TABLES:
            p = self.vendor / f"cn_dicts/{name}.dict.yaml"
            p.parent.mkdir(exist_ok=True)
            p.write_bytes(f"---\nname: {name}\n...\n测试\tce shi\t1\n".encode())
            files.append({"path": f"cn_dicts/{name}.dict.yaml", "sha256": hashlib.sha256(p.read_bytes()).hexdigest(), "bytes": p.stat().st_size})
        for name, data in {
            "tv_pinyin.dict.yaml": verify.WRAPPER,
            "tv_pinyin.schema.yaml": verify.SCHEMA,
            "default.yaml": verify.DEFAULT,
        }.items():
            (self.vendor / name).write_text(data, encoding="utf-8")
        for name in ("README.md", "LICENSE"):
            (self.vendor / name).write_text("fixture upstream license", encoding="utf-8")
            p = self.vendor / name
            files.append({"path": name, "sha256": hashlib.sha256(p.read_bytes()).hexdigest(), "bytes": p.stat().st_size})
        (self.vendor / "NOTICE.sources.md").write_text("fixture", encoding="utf-8")
        self.manifest = {"repository": verify.REPOSITORY, "commit": verify.COMMIT, "files": files, "localChanges": "Project wrappers; upstream files unchanged"}
        self.save_manifest()
        # Only config is bundled; dictionary sources are compiled on the build host.
        for name in ("default.yaml", "tv_pinyin.schema.yaml"):
            (self.shared / name).write_bytes((self.vendor / name).read_bytes())
        self.artifacts = {name: f"compiled {name}".encode() for name in verify.ARTIFACTS}
        self.prebuilt = {
            "id": "0123456789abcdef", "librime": "rev",
            "sources": {name: {"bytes": (self.vendor / name).stat().st_size, "sha256": hashlib.sha256((self.vendor / name).read_bytes()).hexdigest()} for name in verify.SOURCES},
            "artifacts": {name: {"library": lib, "bytes": len(self.artifacts[name]), "sha256": hashlib.sha256(self.artifacts[name]).hexdigest()} for name, lib in verify.ARTIFACTS.items()},
        }
        self.prebuilt_path = self.root / "prebuilt-manifest.json"
        self.save_prebuilt()
        patcher = mock.patch.object(verify, "librime_revision", return_value="rev")
        patcher.start()
        self.addCleanup(patcher.stop)

    def save_prebuilt(self):
        self.prebuilt_path.write_text(json.dumps(self.prebuilt), encoding="utf-8")

    def save_manifest(self):
        (self.vendor / "UPSTREAM.json").write_text(json.dumps(self.manifest), encoding="utf-8")

    def change(self, name, old, new):
        for directory in (self.vendor, self.shared):
            p = directory / name
            if not p.exists():
                continue
            p.write_text(p.read_text(encoding="utf-8").replace(old, new), encoding="utf-8")

    def test_valid_five_tables(self):
        result = verify.verify_source(self.root)
        self.assertEqual(len(result["tables"]), 5)
        self.assertEqual(result["raw_table_bytes"], sum(x["bytes"] for x in self.manifest["files"][:5]))

    def test_missing_tencent(self):
        (self.vendor / "cn_dicts/tencent.dict.yaml").unlink()
        with self.assertRaises(AssertionError):
            verify.verify_source(self.root)

    def test_import_order(self):
        self.change("tv_pinyin.dict.yaml", "cn_dicts/base\n  - cn_dicts/ext", "cn_dicts/ext\n  - cn_dicts/base")
        with self.assertRaises(AssertionError):
            verify.verify_source(self.root)

    def test_preset_vocabulary(self):
        self.change("tv_pinyin.dict.yaml", "use_preset_vocabulary: false", "use_preset_vocabulary: true")
        with self.assertRaises(AssertionError):
            verify.verify_source(self.root)

    def test_lua_filter(self):
        self.change("tv_pinyin.schema.yaml", "[uniquifier]", "[uniquifier, lua_filter@extra]")
        with self.assertRaises(AssertionError):
            verify.verify_source(self.root)

    def test_dangling_stroke_luna(self):
        (self.shared / "stroke.schema.yaml").write_text("translator:\n  dictionary: luna_pinyin\n")
        with self.assertRaises(AssertionError):
            verify.verify_source(self.root)

    def test_manifest_bytes(self):
        self.manifest["files"][0]["bytes"] += 1
        self.save_manifest()
        with self.assertRaises(AssertionError):
            verify.verify_source(self.root)

    def test_same_size_table_corruption(self):
        path = self.vendor / "cn_dicts/base.dict.yaml"
        data = path.read_bytes()
        path.write_bytes(data.replace(b"base", b"fake"))
        with self.assertRaises(AssertionError):
            verify.verify_source(self.root)

    def write_apk(self, *, residue=False, corrupt=False, source=False):
        apk = self.root / "fixture.apk"
        props = [f"id={self.prebuilt['id']}", f"librime={self.prebuilt['librime']}"] + [
            f"{n}={e['library']}:{e['bytes']}:{e['sha256']}" for n, e in self.prebuilt["artifacts"].items()]
        with zipfile.ZipFile(apk, "w") as archive:
            for p in self.shared.rglob("*"):
                if p.is_file():
                    archive.writestr("assets/shared/" + p.relative_to(self.shared).as_posix(), p.read_bytes())
            archive.writestr("assets/tv_prebuilt.properties", "".join(line + "\n" for line in props))
            for name, lib in verify.ARTIFACTS.items():
                data = self.artifacts[name]
                if corrupt and name == "tv_pinyin.table.bin":
                    data = b"x" * len(data)
                archive.writestr(f"lib/armeabi-v7a/{lib}", data)
            if residue:
                archive.writestr("assets/shared/essay.txt", "old data")
            if source:
                archive.writestr("assets/shared/cn_dicts/tencent.dict.yaml", "source")
        return apk

    def verify_apk(self, **kwargs):
        with zipfile.ZipFile(self.write_apk(**kwargs)) as archive:
            return verify.verify_archive(archive, self.root, self.prebuilt_path)

    def test_apk_prebuilt_artifacts(self):
        result = self.verify_apk()
        self.assertEqual(result["prebuilt"]["abis"], ["armeabi-v7a"])
        self.assertEqual(set(result["prebuilt"]["artifacts"]), set(verify.ARTIFACTS))

    def test_apk_wrong_artifact_bytes(self):
        with self.assertRaises(AssertionError):
            self.verify_apk(corrupt=True)

    def test_apk_essay_residue(self):
        with self.assertRaises(AssertionError):
            self.verify_apk(residue=True)

    def test_apk_bundles_dictionary_source(self):
        with self.assertRaises(AssertionError):
            self.verify_apk(source=True)

    def test_shared_dictionary_source_rejected(self):
        (self.shared / "tv_pinyin.dict.yaml").write_bytes((self.vendor / "tv_pinyin.dict.yaml").read_bytes())
        with self.assertRaises(AssertionError):
            verify.verify_source(self.root)

    def test_prebuilt_from_stale_sources(self):
        path = self.vendor / "cn_dicts/base.dict.yaml"
        self.prebuilt["sources"]["cn_dicts/base.dict.yaml"]["sha256"] = "0" * 64
        self.save_prebuilt()
        with self.assertRaises(AssertionError):
            self.verify_apk()

    def test_prebuilt_from_other_librime(self):
        self.prebuilt["librime"] = "other"
        self.save_prebuilt()
        with self.assertRaises(AssertionError):
            self.verify_apk()


if __name__ == "__main__":
    unittest.main()
