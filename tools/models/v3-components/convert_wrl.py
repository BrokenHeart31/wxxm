"""Convert KiCad StepUp VRML geometry into millimetre mesh batches.

This narrowly parses the exported Shape/Material/IndexedFaceSet dialect, not general VRML.
It rejects transforms and unsupported nodes rather than silently inventing geometry.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
from collections import defaultdict
from pathlib import Path

# KiCad VRML units are 0.1 inch (2.54 mm), unlike STEP's millimetres.
WRL_TO_MM = 2.54
NUM = r"[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?"


def number_list(source: str) -> list[float]:
    return [float(value) for value in re.findall(NUM, source)]


def parse(source: str) -> list[dict]:
    source = re.sub(r"#.*", "", source)
    if re.search(r"\bTransform\s*\{", source):
        raise ValueError("unsupported VRML Transform; use STEP converter instead")
    materials = {}
    for name, props in re.findall(r"DEF\s+([\w.\-]+)\s+Material\s*\{([^}]+)\}", source):
        color = re.search(r"diffuseColor\s+([^\n\r]+)", props)
        if not color:
            raise ValueError(f"missing diffuseColor for {name}")
        materials[name] = number_list(color[1])[:3]
    merged = defaultdict(lambda: {"vertices": [], "faces": [], "index": {}})
    pattern = r"Shape\s*\{\s*geometry\s+IndexedFaceSet\s*\{(.*?)\}\s*\}\s*appearance\s+Appearance\s*\{\s*material\s+(?:USE\s+([\w.\-]+)\s*\}|Material\s*\{(.*?)\}\s*\})"
    found = 0
    for match in re.finditer(pattern, source, re.S):
        found += 1
        geometry, mat, inline = match.groups()
        if inline:
            color = re.search(r"diffuseColor\s+([^\n\r]+)", inline)
            if not color:
                raise ValueError("missing inline diffuseColor")
            rgb = number_list(color[1])[:3]
            type_name = "MET" if min(rgb) > .65 and max(rgb) - min(rgb) < .09 else "INLINE"
            mat = type_name + "-" + "".join(f"{round(v*255):02x}" for v in rgb)
            materials[mat] = rgb
        indices = re.search(r"coordIndex\s*\[(.*?)\]", geometry, re.S)
        points = re.search(r"\bpoint\s*\[(.*?)\]", geometry, re.S)
        if not indices or not points or mat not in materials:
            raise ValueError("invalid geometry/material reference")
        nums = number_list(points[1])
        verts = [tuple(round(val * WRL_TO_MM, 5) for val in nums[i:i+3]) for i in range(0, len(nums), 3)]
        if any(len(v) != 3 for v in verts):
            raise ValueError("vertex must be xyz")
        group = merged[mat]
        new_indices = []
        for vert in verts:
            if vert not in group["index"]:
                group["index"][vert] = len(group["vertices"])
                group["vertices"].append(vert)
            new_indices.append(group["index"][vert])
        face = []
        for ix in map(int, re.findall(r"-?\d+", indices[1])):
            if ix == -1:
                if len(face) < 3:
                    raise ValueError("nonpolygon")
                for i in range(1, len(face) - 1):
                    tri = [face[0], face[i], face[i + 1]]
                    if len(set(tri)) == 3:
                        group["faces"].append(tri)
                face = []
            else:
                face.append(new_indices[ix])
        if face:
            raise ValueError("unterminated face")
    if not merged:
        raise ValueError("no supported VRML meshes")
    expected = len(re.findall(r"\bIndexedFaceSet\s*\{", source))
    if found != expected:
        raise ValueError(f"partial mesh conversion ({found}/{expected})")
    results = []
    for material, data in sorted(merged.items()):
        data.pop("index")
        # StepUp emits adjacent surfaces with duplicate coordinates/facets. Welding
        # would otherwise produce duplicate polygon records; keep one canonical face.
        unique = set()
        triangles = []
        for tri in data["faces"]:
            key = tuple(sorted(tri))
            if key in unique:
                continue
            unique.add(key)
            a, b, c = [data["vertices"][ix] for ix in tri]
            u = [b[i] - a[i] for i in range(3)]
            v = [c[i] - a[i] for i in range(3)]
            cross = [u[1]*v[2]-u[2]*v[1], u[2]*v[0]-u[0]*v[2], u[0]*v[1]-u[1]*v[0]]
            if sum(x*x for x in cross) > 1e-18:
                triangles.append(tri)
        data["faces"] = triangles
        results.append({"material": material, "rgb": materials[material], **data})
    return results


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("directory", type=Path)
    args = p.parse_args()
    src = json.loads((args.directory / "source-manifest.json").read_text(encoding="utf-8"))
    packages = {}
    for row in src["sources"]:
        if row.get("file", "").endswith(".wrl"):
            data = (args.directory / row["file"]).read_bytes()
            if hashlib.sha256(data).hexdigest() != row["sha256"]:
                raise ValueError(f"checksum mismatch: {row['file']}")
            try:
                groups = parse(data.decode("utf-8"))
                all_verts = [v for g in groups for v in g["vertices"]]
                bounds = [[min(v[i] for v in all_verts), max(v[i] for v in all_verts)] for i in range(3)]
                results = {"source": row, "groups": groups, "bounds_mm": bounds}
                packages[row["key"]] = results
                print(row["key"], "bounds mm", bounds, "triangles", sum(len(g["faces"]) for g in groups), flush=True)
            except ValueError as error:
                print(row["key"], "failed:", error, flush=True)
    result = {"version": src["version"], "license": src["license"], "license_url": src["license_url"], "packages": packages}
    target = args.directory / "meshes.json"
    tmp = target.with_suffix(".tmp")
    tmp.write_text(json.dumps(result, separators=(",", ":")), encoding="utf-8")
    tmp.replace(target)


if __name__ == "__main__":
    main()
