"""Cross-check pinned KiCad STEP surfaces against the paired render meshes."""
from __future__ import annotations

import argparse
import hashlib
import importlib.util
import json
from pathlib import Path


def load_extract():
    script = Path(__file__).resolve().parents[1] / "extract-laptop.py"
    spec = importlib.util.spec_from_file_location("engineering_step", script)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("directory", type=Path)
    args = p.parse_args()
    reader = load_extract()
    manifest = json.loads((args.directory / "source-manifest.json").read_text(encoding="utf-8"))
    render_meshes = json.loads((args.directory / "meshes.json").read_text(encoding="utf-8"))["packages"]
    rows = []
    for source in manifest["sources"]:
        if not source.get("file", "").endswith(".step"):
            continue
        key = source["key"]
        model = args.directory / source["file"]
        assert hashlib.file_digest(model.open("rb"), "sha256").hexdigest() == source["sha256"]
        doc = reader.load_step(model, source["sha256"])
        vertices = []
        faces = []
        for _, shape in reader.occurrences(doc):
            v, f = reader.tessellate(shape, lambda x, y, z: (x, y, z), .025)
            start = len(vertices)
            vertices.extend(v)
            faces.extend([[start + ix for ix in face] for face in f])
        if not faces:
            raise ValueError(f"empty STEP tessellation {key}")
        step_bounds = [[min(v[axis] for v in vertices), max(v[axis] for v in vertices)] for axis in range(3)]
        wrl_bounds = render_meshes[key]["bounds_mm"]
        error = max(abs(step_bounds[i][j] - wrl_bounds[i][j]) for i in range(3) for j in range(2))
        row = {"package": key, "step_bounds_mm": step_bounds, "wrl_bounds_mm": wrl_bounds,
               "step_triangles": len(faces), "max_abs_edge_error_mm": round(error, 5), "pass": error < .10}
        print(row, flush=True)
        rows.append(row)
        if key == "USBC":
            (args.directory / "usb-c-step-mesh.json").write_text(json.dumps({"vertices": vertices, "faces": faces}, separators=(",", ":")), encoding="utf-8")
    out = {"results": rows, "complete": sorted(r["package"] for r in rows) == sorted(render_meshes)}
    (args.directory / "step-verification.json").write_text(json.dumps(out, indent=2), encoding="utf-8")
    if not out["complete"] or not all(row["pass"] for row in rows):
        raise ValueError("STEP/WRL bounds gate failed; inspect verification results")


if __name__ == "__main__":
    main()
