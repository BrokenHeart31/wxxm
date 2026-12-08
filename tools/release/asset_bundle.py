#!/usr/bin/env python3
"""Create/verify/restore deterministic, independently locked WXXM runtime GLB bundles."""

import argparse
import hashlib
import json
import os
import re
import stat
import struct
import sys
import zipfile
from pathlib import Path

KINDS = ("phone", "tablet", "laptop")
PARTS = {
    "phone": "battery buttons charging-port chassis-middle display front-camera haptic mainboard rear-camera speaker speaker-module".split(),
    "tablet": "back-cover battery charging-port chassis-middle display mainboard rear-camera tablet-speakers".split(),
    "laptop": "chassis-bottom fan-left fan-right heatsink io-ports keyboard laptop-battery laptop-display laptop-mainboard laptop-speakers memory power-button ssd trackpad webcam".split(),
}
PROVENANCE = ("ASSET-LICENSES.md", "KiCad-LICENSE.md", "source-lock.json")
SCHEMA = "wxxm.asset-bundle/v1"
MANIFEST = "ASSET-MANIFEST.json"
MAX_GLB = 8_000_000
MAX_TEXT = 262_144
MAX_LOCK = 131_072
MAX_ZIP = 3 * MAX_GLB + 5 * MAX_TEXT
HASH = re.compile(r"^[0-9a-f]{64}$")
ROOT = Path(__file__).resolve().parents[2]


def require(test, message):
    if not test:
        raise ValueError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def unique_dict(pairs):
    out = {}
    for key, value in pairs:
        require(key not in out, f"Duplicate JSON key: {key}")
        out[key] = value
    return out


def json_read(data):
    def reject_constant(value):
        raise ValueError(f"Non-finite JSON value: {value}")
    return json.loads(data.decode("utf-8"), object_pairs_hook=unique_dict, parse_constant=reject_constant)


def canonical(obj):
    return (json.dumps(obj, ensure_ascii=False, sort_keys=True, indent=2) + "\n").encode("utf-8")


def no_links(path):
    """Never follow filesystem symlinks, junctions or other Windows reparse points."""
    absolute = Path(os.path.abspath(path))
    for item in (*reversed(absolute.parents), absolute):
        try:
            info = item.lstat()
        except FileNotFoundError:
            continue
        require(not stat.S_ISLNK(info.st_mode) and not
                (getattr(info, "st_file_attributes", 0) & 0x400), f"Link/reparse point rejected: {item}")
    return absolute


def regular_file(path, max_bytes):
    path = no_links(path)
    require(path.is_file(), f"Missing/nonregular file: {path}")
    require(path.stat().st_size <= max_bytes, f"Budget exceeded: {path}")
    with path.open("rb") as source:
        data = source.read(max_bytes + 1)
    require(len(data) <= max_bytes, f"Size changed/budget exceeded: {path}")
    return data


def glb_metadata(data, kind, revision, compatibility, file_revision):
    require(20 <= len(data) <= MAX_GLB, f"{kind}: GLB byte budget")
    magic, version, total, json_size, json_type = struct.unpack_from("<4sIIII", data)
    require((magic, version, total, json_type) == (b"glTF", 2, len(data), 0x4E4F534A)
            and json_size % 4 == 0 and json_size <= len(data) - 20, f"{kind}: bad GLB header")
    j = json_read(data[20:20 + json_size])
    a = j["asset"]
    e = a["extras"]
    name = f"{kind}-generic-v{compatibility}"
    expected_revision = f"{kind}-generic-v{revision}"
    require(a["version"] == "2.0" and e["productionRevision"] == expected_revision and
            e["compatibilityName"] == name and e["distributionNotice"] == f"NOTICE-v{revision}.txt",
            f"{kind}: actual revision/compatibility/notice mismatch")
    require(isinstance(e["sourceSha256"], str) and HASH.fullmatch(e["sourceSha256"]),
            f"{kind}: source SHA-256 missing")
    require(a.get("copyright") and e.get("attribution") and e.get("componentLibrary") and e.get("componentLicense")
            and e.get("modelPurpose"), f"{kind}: missing source attribution")
    require(not any("uri" in item for item in j.get("buffers", []) + j.get("images", [])),
            f"{kind}: external asset URI forbidden")
    require(kind != "phone" or "EXT_meshopt_compression" not in j.get("extensionsRequired", []),
            "Phone viewer does not decode required meshopt")
    tail = 20 + json_size
    require(tail + 8 <= len(data), f"{kind}: missing binary chunk")
    bin_size, bin_type = struct.unpack_from("<II", data, tail)
    require(bin_type == 0x004E4942 and bin_size % 4 == 0 and tail + 8 + bin_size == len(data),
            f"{kind}: bad binary chunk length/type")
    nodes = j["nodes"]
    roots = [n for n in nodes if n.get("name") == name]
    require(len(roots) == 1 and isinstance(roots[0].get("children"), list), f"{kind}: missing/duplicate root")

    def check_node(index, ancestry):
        require(type(index) is int and 0 <= index < len(nodes) and index not in ancestry,
                f"{kind}: invalid node/cyclic hierarchy")
        node = nodes[index]
        return node, ancestry | {index}

    def has_mesh(index, ancestry):
        node, ancestry = check_node(index, ancestry)
        if "mesh" in node:
            mesh_index = node["mesh"]
            require(type(mesh_index) is int and 0 <= mesh_index < len(j.get("meshes", [])),
                    f"{kind}: invalid mesh reference")
            if j["meshes"][mesh_index].get("primitives"):
                return True
        return any(has_mesh(child, ancestry) for child in node.get("children", []))

    children = roots[0]["children"]
    part_ids = sorted(check_node(index, set())[0]["name"] for index in children)
    require(part_ids == sorted(PARTS[kind]), f"{kind}: exact stable part IDs mismatch")
    require(all(has_mesh(index, set()) for index in children), f"{kind}: empty assembly part")
    return {
        "kind": kind, "fileName": f"{kind}-generic-v{file_revision}.glb", "rootName": name,
        "revision": expected_revision, "bytes": len(data), "sha256": sha(data),
        "sourceSha256": e["sourceSha256"], "parts": part_ids,
        "attribution": e["attribution"], "copyright": a["copyright"],
    }


def file_record(name, data):
    return {"name": name, "bytes": len(data), "sha256": sha(data)}


def provenance_path(root, revision, name):
    # Frozen per-version distribution records. Future edits to the authoritative
    # asset register must not invalidate the reproducibility of an older pack.
    require(name in PROVENANCE, f"Unknown provenance filename: {name}")
    return root / "tools" / "release" / "provenance" / f"v{revision}" / name


def provenance_record(name, root, revision):
    return file_record(name, regular_file(provenance_path(root, revision, name), MAX_TEXT))


def draft(args):
    root, directory = Path(args.root), Path(args.asset_dir)
    revision, compatibility, file_revision = args.revision, args.compatibility, args.file_revision
    source_revision = args.source_file_revision or file_revision
    require(revision >= 3 and all(2 <= v <= revision for v in (compatibility, file_revision, source_revision)),
            "Invalid revision/compatibility/file revision")
    notice = f"NOTICE-v{revision}.txt"
    manifest = {
        "schema": SCHEMA, "revision": revision, "compatibility": compatibility, "fileRevision": file_revision,
        "review": {"distribution": "draft", "quality": "not-claimed", "evidence": ""},
        "assets": [glb_metadata(regular_file(directory / f"{kind}-generic-v{source_revision}.glb", MAX_GLB),
                                 kind, revision, compatibility, file_revision) for kind in KINDS],
        "notice": file_record(notice, regular_file(directory / notice, MAX_TEXT)),
        "provenance": [provenance_record(name, root, revision) for name in PROVENANCE],
    }
    write_new(args.output, canonical(manifest))
    print(f"DRAFT only: review provenance and quality before changing the lock: {args.output}")


def read_lock(path):
    lock = json_read(regular_file(path, MAX_LOCK))
    require(set(lock) == {"schema", "revision", "compatibility", "fileRevision", "review", "assets", "notice", "provenance"}
            and lock["schema"] == SCHEMA, "Invalid lock schema")
    revision, compatibility, file_revision = lock["revision"], lock["compatibility"], lock["fileRevision"]
    require(all(type(v) is int for v in (revision, compatibility, file_revision)) and revision >= 3 and
            all(2 <= v <= revision for v in (compatibility, file_revision)),
            "Invalid lock revision/compatibility")
    review = lock["review"]
    require(set(review) == {"distribution", "quality", "evidence"} and
            review["distribution"] == "reviewed-source-provenance" and review["evidence"].strip()
            and review["quality"] in ("relative-only", "absolute-passed"), "Lock not reviewed for distribution")
    require([a["kind"] for a in lock["assets"]] == list(KINDS), "Expected all three model kinds")
    for asset in lock["assets"]:
        require(set(asset) == {"kind", "fileName", "rootName", "revision", "bytes", "sha256",
                               "sourceSha256", "parts", "attribution", "copyright"}, "Unexpected asset lock fields")
        kind = asset["kind"]
        require(asset["fileName"] == f"{kind}-generic-v{file_revision}.glb" and
                asset["rootName"] == f"{kind}-generic-v{compatibility}" and
                asset["revision"] == f"{kind}-generic-v{revision}" and
                asset["parts"] == sorted(PARTS[kind]) and HASH.fullmatch(asset["sourceSha256"]),
                "Model lock mismatch")
        require(type(asset["bytes"]) is int and 20 <= asset["bytes"] <= MAX_GLB and
                HASH.fullmatch(asset["sha256"]), "Invalid GLB record")
    notice = lock["notice"]
    require(notice["name"] == f"NOTICE-v{revision}.txt", "Notice revision mismatch")
    require([entry["name"] for entry in lock["provenance"]] == list(PROVENANCE), "Unexpected provenance names")
    for item in [notice, *lock["provenance"]]:
        require(set(item) == {"name", "bytes", "sha256"} and
                type(item["bytes"]) is int and 0 < item["bytes"] <= MAX_TEXT and
                HASH.fullmatch(item["sha256"]), "Invalid notice/provenance record")
    return lock


def file_name(record):
    return record.get("fileName", record.get("name"))


def check_bytes(record, data):
    require(len(data) == record["bytes"] and sha(data) == record["sha256"], f"Byte/hash mismatch: {file_name(record)}")


def records(lock):
    return [*lock["assets"], lock["notice"], *lock["provenance"]]


def check_payload(lock, content, require_provenance=True):
    for record in lock["assets"]:
        data = content[record["fileName"]]
        check_bytes(record, data)
        require(glb_metadata(data, record["kind"], lock["revision"], lock["compatibility"], lock["fileRevision"]) == record,
                f"Metadata/lock mismatch: {record['fileName']}")
    notice = lock["notice"]
    check_bytes(notice, content[notice["name"]])
    require(bool(content[notice["name"]].decode("utf-8").strip()), "Empty notice")
    if require_provenance:
        for record in lock["provenance"]:
            check_bytes(record, content[record["name"]])


def load_assets(directory, lock, source_revision=None):
    directory = Path(directory)
    source_revision = source_revision or lock["fileRevision"]
    require(2 <= source_revision <= lock["revision"], "Invalid source filename revision")
    payload = {record["fileName"]: regular_file(directory / f"{record['kind']}-generic-v{source_revision}.glb", MAX_GLB)
               for record in lock["assets"]}
    notice = lock["notice"]["name"]
    payload[notice] = regular_file(directory / notice, MAX_TEXT)
    return payload


def write_new(path, data):
    path = no_links(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    no_links(path)
    created = False
    try:
        with path.open("xb") as out:
            created = True
            out.write(data)
        require(regular_file(path, len(data)) == data, f"Write verification failed: {path}")
    except BaseException:
        if created:
            path.unlink(missing_ok=True)
        raise


def pack(args):
    lock = read_lock(args.lock)
    payload = load_assets(args.asset_dir, lock, args.source_file_revision)
    for name in PROVENANCE:
        payload[name] = regular_file(provenance_path(Path(args.root), lock["revision"], name), MAX_TEXT)
    check_payload(lock, payload)
    payload[MANIFEST] = canonical(lock)
    # ZIP_STORED avoids compressor-version dependence and zip-bomb extraction.
    path = no_links(args.output)
    path.parent.mkdir(parents=True, exist_ok=True)
    no_links(path)
    created = False
    try:
        with path.open("xb") as output:
            created = True
            with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_STORED) as archive:
                for name in sorted(payload):
                    entry = zipfile.ZipInfo(name, (2000, 1, 1, 0, 0, 0))
                    entry.create_system = 3
                    entry.external_attr = (stat.S_IFREG | 0o644) << 16
                    archive.writestr(entry, payload[name])
        verify_archive(path, lock)
    except BaseException:
        if created:
            path.unlink(missing_ok=True)
        raise
    print(f"PACK OK: {path} SHA-256={sha(regular_file(path, MAX_ZIP))} quality={lock['review']['quality']}")


def verify_archive(path, lock):
    path = no_links(path)
    require(path.is_file() and path.stat().st_size <= MAX_ZIP, "ZIP missing/over byte budget")
    expected = {file_name(record): record["bytes"] for record in records(lock)}
    expected[MANIFEST] = len(canonical(lock))
    with zipfile.ZipFile(path, "r") as archive:
        members = archive.infolist()
        require(len(members) == len(expected) and {m.filename for m in members} == set(expected),
                "Unexpected, missing, duplicate or traversal ZIP members")
        for entry in members:
            require(entry.orig_filename == entry.filename and not entry.is_dir()
                    and stat.S_IFMT(entry.external_attr >> 16) in (0, stat.S_IFREG)
                    and entry.compress_type == zipfile.ZIP_STORED and not (entry.flag_bits & 1)
                    and entry.file_size == entry.compress_size == expected[entry.filename],
                    f"Invalid ZIP member: {entry.filename}")
        require(archive.read(MANIFEST) == canonical(lock), "Archive manifest differs from independent trusted lock")
        payload = {name: archive.read(name) for name in expected if name != MANIFEST}
    check_payload(lock, payload)
    return payload


def verify(args):
    lock = read_lock(args.lock)
    verify_archive(args.bundle, lock)
    print(f"VERIFY OK: revision=v{lock['revision']} quality={lock['review']['quality']}")


def verify_installed(args):
    lock = read_lock(args.lock)
    check_payload(lock, load_assets(args.asset_dir, lock), require_provenance=False)
    print(f"INSTALLED OK: {args.asset_dir} revision=v{lock['revision']}")


def install(args):
    lock = read_lock(args.lock)
    payload = verify_archive(args.bundle, lock)
    directory = no_links(args.dest)
    require(directory != Path(directory.anchor) and (not directory.exists() or directory.is_dir()), "Invalid destination")
    files = [file_name(record) for record in [*lock["assets"], lock["notice"]]]
    missing = []
    # Validate every existing target before touching any file; replacement needs a separate explicit rollback procedure.
    for name in files:
        target = no_links(directory / name)
        if target.exists():
            require(regular_file(target, MAX_GLB if name.endswith(".glb") else MAX_TEXT) == payload[name],
                    f"Destination conflict, no overwrite performed: {target}")
        else:
            missing.append(name)
    directory.mkdir(parents=True, exist_ok=True)
    no_links(directory)
    created = []
    try:
        for name in missing:
            write_new(directory / name, payload[name])
            created.append(name)
        check_payload(lock, load_assets(directory, lock), require_provenance=False)
    except BaseException:
        for name in created:
            (directory / name).unlink(missing_ok=True)
        raise
    print(f"INSTALL OK: {directory}; created={len(created)}, unchanged={len(files) - len(created)}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_subparsers(dest="action", required=True)
    p = actions.add_parser("draft", help="Inventory candidate bytes (not approval)")
    p.add_argument("--root", default=str(ROOT))
    p.add_argument("--asset-dir", required=True)
    p.add_argument("--revision", required=True, type=int)
    p.add_argument("--compatibility", required=True, type=int)
    p.add_argument("--file-revision", required=True, type=int)
    p.add_argument("--source-file-revision", type=int, help="Read a different legacy filename without changing GLB bytes")
    p.add_argument("--output", required=True)
    p.set_defaults(run=draft)
    p = actions.add_parser("pack")
    p.add_argument("--root", default=str(ROOT))
    p.add_argument("--asset-dir", required=True)
    p.add_argument("--source-file-revision", type=int, help="Read a different legacy filename without changing GLB bytes")
    p.add_argument("--lock", required=True)
    p.add_argument("--output", required=True)
    p.set_defaults(run=pack)
    for name, function in [("verify", verify), ("install", install)]:
        p = actions.add_parser(name)
        p.add_argument("--bundle", required=True)
        p.add_argument("--lock", required=True)
        if name == "install":
            p.add_argument("--dest", required=True)
        p.set_defaults(run=function)
    p = actions.add_parser("verify-installed")
    p.add_argument("--asset-dir", required=True)
    p.add_argument("--lock", required=True)
    p.set_defaults(run=verify_installed)
    args = parser.parse_args()
    try:
        args.run(args)
    except (ValueError, OSError, KeyError, TypeError, OverflowError, struct.error, zipfile.BadZipFile) as exc:
        print(f"ASSET BUNDLE REJECTED: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
