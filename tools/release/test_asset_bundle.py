"""Offline regression tests for the release transport and lock boundary.

The synthetic GLBs below are structural fixtures, not rendering/asset QA.
The production bundle is validated separately using actual approved bytes.
"""

import argparse
import json
import stat
import struct
import tempfile
import unittest
import warnings
import zipfile
from pathlib import Path

import asset_bundle as bundle


def synthetic_glb(kind, revision, compatibility, *, parts=None, external_uri=False):
    name = f"{kind}-generic-v{compatibility}"
    parts = bundle.PARTS[kind] if parts is None else parts
    data = {
        "asset": {"version": "2.0", "copyright": "Synthetic unit fixture", "extras": {
            "productionRevision": f"{kind}-generic-v{revision}", "compatibilityName": name,
            "distributionNotice": f"NOTICE-v{revision}.txt", "sourceSha256": "a" * 64,
            "attribution": "Fixture", "componentLibrary": "Fixture", "componentLicense": "Fixture",
            "modelPurpose": "Structural test only",
        }},
        "nodes": [{"name": name, "children": list(range(1, len(parts) + 1))},
                  *[{"name": p, "mesh": 0} for p in parts]],
        "meshes": [{"primitives": [{}]}],
        "buffers": [{"byteLength": 4}],
    }
    if external_uri:
        data["buffers"][0]["uri"] = "../external.bin"
    encoded = json.dumps(data).encode()
    encoded += b" " * (-len(encoded) % 4)
    return (struct.pack("<4sIIII", b"glTF", 2, len(encoded) + 32, len(encoded), 0x4E4F534A)
            + encoded + struct.pack("<II", 4, 0x004E4942) + b"\0" * 4)


class AssetBundleTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="wxxm-release-test-")
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.source = self.root / "source"
        self.source.mkdir()
        self.lock_file = self.root / "lock.json"
        self.archive = self.root / "bundle.zip"
        self.dest = self.root / "destination"
        self.fixture(3, 2, 2)

    def fixture(self, revision, compatibility, input_revision):
        provenance = self.root / "tools" / "release" / "provenance" / f"v{revision}"
        provenance.mkdir(parents=True, exist_ok=True)
        for name in bundle.PROVENANCE:
            (provenance / name).write_bytes(b"Synthetic attribution fixture\n")
        for kind in bundle.KINDS:
            (self.source / f"{kind}-generic-v{input_revision}.glb").write_bytes(
                synthetic_glb(kind, revision, compatibility))
        (self.source / f"NOTICE-v{revision}.txt").write_bytes(b"Synthetic notice fixture\n")
        draft_file = self.root / f"draft-v{revision}.json"
        bundle.draft(argparse.Namespace(root=self.root, asset_dir=self.source, revision=revision,
            compatibility=compatibility, file_revision=revision, source_file_revision=input_revision,
            output=draft_file))
        self.lock = bundle.json_read(draft_file.read_bytes())
        self.lock["review"] = {"distribution": "reviewed-source-provenance", "quality": "relative-only",
                               "evidence": "Synthetic reviewed fixture only"}
        self.lock_file.write_bytes(bundle.canonical(self.lock))
        self.input_revision = input_revision

    def pack(self, path=None):
        bundle.pack(argparse.Namespace(root=self.root, asset_dir=self.source, source_file_revision=self.input_revision,
                                      lock=self.lock_file, output=path or self.archive))

    def install(self, path=None):
        bundle.install(argparse.Namespace(bundle=path or self.archive, lock=self.lock_file, dest=self.dest))

    def mutate_archive(self, transform):
        with zipfile.ZipFile(self.archive) as archive:
            entries = [(item, archive.read(item)) for item in archive.infolist()]
        changed = self.root / "changed.zip"
        with warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)
            with zipfile.ZipFile(changed, "w") as archive:
                for item, payload in transform(entries):
                    archive.writestr(item, payload)
        return changed

    def test_v3_canonical_filename_with_v2_compatibility_root(self):
        self.pack()
        self.assertEqual(self.lock["assets"][0]["rootName"], "phone-generic-v2")
        self.assertEqual(self.lock["assets"][0]["fileName"], "phone-generic-v3.glb")
        self.install()
        self.install()
        bundle.verify_installed(argparse.Namespace(asset_dir=self.dest, lock=self.lock_file))
        self.assertEqual(len(list(self.dest.iterdir())), 4)
        self.assertEqual((self.dest / "phone-generic-v3.glb").read_bytes(),
                         (self.source / "phone-generic-v2.glb").read_bytes())
        other = self.root / "repacked.zip"
        self.pack(other)
        self.assertEqual(self.archive.read_bytes(), other.read_bytes())

    def test_v4_real_root_version_supported(self):
        self.fixture(4, 4, 4)
        self.pack()
        self.install()
        self.assertEqual(self.lock["assets"][0]["rootName"], "phone-generic-v4")
        self.assertTrue((self.dest / "phone-generic-v4.glb").is_file())

    def test_traversal_extra_member_rejected_before_install(self):
        self.pack()
        p = self.mutate_archive(lambda entries: entries + [("../escaped.txt", b"x")])
        with self.assertRaisesRegex(ValueError, "traversal"):
            self.install(p)
        self.assertFalse(self.dest.exists())
        self.assertFalse((self.root / "escaped.txt").exists())

    def test_missing_member_rejected(self):
        self.pack()
        p = self.mutate_archive(lambda entries: entries[:-1])
        with self.assertRaisesRegex(ValueError, "missing"):
            self.install(p)
        self.assertFalse(self.dest.exists())

    def test_duplicate_member_rejected(self):
        self.pack()
        p = self.mutate_archive(lambda entries: entries + [entries[0]])
        with self.assertRaisesRegex(ValueError, "duplicate"):
            self.install(p)
        self.assertFalse(self.dest.exists())

    def test_zip_symlink_rejected(self):
        self.pack()
        def replace(entries):
            entry, payload = entries[0]
            entry.external_attr = (stat.S_IFLNK | 0o777) << 16
            return [(entry, payload), *entries[1:]]
        p = self.mutate_archive(replace)
        with self.assertRaisesRegex(ValueError, "Invalid ZIP member"):
            self.install(p)
        self.assertFalse(self.dest.exists())

    def test_deflate_rejected(self):
        self.pack()
        def replace(entries):
            entry, payload = entries[0]
            entry.compress_type = zipfile.ZIP_DEFLATED
            return [(entry, payload), *entries[1:]]
        p = self.mutate_archive(replace)
        with self.assertRaisesRegex(ValueError, "Invalid ZIP member"):
            self.install(p)

    def test_hash_changed_same_size_valid_crc_rejected(self):
        self.pack()
        def replace(entries):
            return [(i, d[:-1] + bytes([d[-1] ^ 1]) if i.filename.endswith(".glb") else d)
                    for i, d in entries]
        p = self.mutate_archive(replace)
        with self.assertRaisesRegex(ValueError, "Byte/hash mismatch"):
            self.install(p)
        self.assertFalse(self.dest.exists())

    def test_corrupted_crc_rejected(self):
        self.pack()
        with zipfile.ZipFile(self.archive) as archive:
            entry = archive.getinfo("phone-generic-v3.glb")
        data = bytearray(self.archive.read_bytes())
        filename_size, extra_size = struct.unpack_from("<HH", data, entry.header_offset + 26)
        data[entry.header_offset + 30 + filename_size + extra_size + 20] ^= 1
        corrupted = self.root / "corrupted.zip"
        corrupted.write_bytes(data)
        with self.assertRaises(zipfile.BadZipFile):
            self.install(corrupted)
        self.assertFalse(self.dest.exists())

    def test_embedded_manifest_cannot_replace_trusted_lock(self):
        self.pack()
        p = self.mutate_archive(lambda entries: [(i, d.replace(b"relative-only", b"absolute-pass")
                    if i.filename == bundle.MANIFEST else d) for i, d in entries])
        with self.assertRaisesRegex(ValueError, "independent trusted lock"):
            self.install(p)
        self.assertFalse(self.dest.exists())

    def test_existing_destination_conflict_never_overwritten(self):
        self.pack()
        self.dest.mkdir()
        existing = self.dest / "tablet-generic-v3.glb"
        existing.write_bytes(b"old local data")
        with self.assertRaisesRegex(ValueError, "Destination conflict"):
            self.install()
        self.assertEqual(existing.read_bytes(), b"old local data")
        self.assertEqual(list(self.dest.iterdir()), [existing])

    def test_pack_refuses_changed_source_hash(self):
        f = self.source / "phone-generic-v2.glb"
        f.write_bytes(f.read_bytes()[:-1] + b"\x01")
        with self.assertRaisesRegex(ValueError, "Byte/hash mismatch"):
            self.pack()
        self.assertFalse(self.archive.exists())

    def test_pack_refuses_changed_provenance_hash(self):
        p = bundle.provenance_path(self.root, 3, "ASSET-LICENSES.md")
        p.write_bytes(b"Modified source provenance")
        with self.assertRaisesRegex(ValueError, "Byte/hash mismatch"):
            self.pack()

    def test_unreviewed_draft_rejected(self):
        self.lock_file.write_bytes((self.root / "draft-v3.json").read_bytes())
        with self.assertRaisesRegex(ValueError, "not reviewed"):
            self.pack()

    def test_stable_part_ids_and_external_uri(self):
        with self.assertRaisesRegex(ValueError, "part IDs mismatch"):
            bundle.glb_metadata(synthetic_glb("phone", 3, 2, parts=["fake"]), "phone", 3, 2, 3)
        with self.assertRaisesRegex(ValueError, "external asset URI"):
            bundle.glb_metadata(synthetic_glb("phone", 3, 2, external_uri=True), "phone", 3, 2, 3)

    def test_duplicate_json_and_nonfinite_values_rejected(self):
        with self.assertRaisesRegex(ValueError, "Duplicate JSON key"):
            bundle.json_read(b'{"a": 1, "a": 2}')
        with self.assertRaisesRegex(ValueError, "Non-finite JSON value"):
            bundle.json_read(b'{"a": NaN}')


if __name__ == "__main__":
    unittest.main()
