"""Inspect or tessellate selected occurrences from licensed engineering STEP assemblies."""

import argparse
import importlib.util
import json
from collections import Counter
from pathlib import Path

from OCP.Standard import Standard_ConstructionError
from OCP.TopAbs import TopAbs_SOLID
from OCP.TopExp import TopExp_Explorer


loader = importlib.util.spec_from_file_location("laptop_step", Path(__file__).with_name("extract-laptop.py"))
step = importlib.util.module_from_spec(loader)
loader.loader.exec_module(step)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("sha256")
    parser.add_argument("--recipe", type=Path)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--inspect-solids", default="")
    args = parser.parse_args()
    recipe = json.loads(args.recipe.read_text(encoding="utf-8")) if args.recipe else None
    results = []
    used = Counter()
    seen = Counter()
    document = step.load_step(args.source, args.sha256)
    for path, shape in step.occurrences(document):
        name = "/".join(path)
        if not recipe:
            try:
                print(name, [round(value, 2) for value in step.bounds(shape)], flush=True)
            except Standard_ConstructionError:
                continue
            if args.inspect_solids and args.inspect_solids in name:
                for index, solid in enumerate(solids(shape)):
                    print(f"  {index}", [round(value, 2) for value in step.bounds(solid)], flush=True)
            continue
        for index, entry in enumerate(recipe["pieces"]):
            if not name.endswith("/" + entry["occurrence"]):
                continue
            seen[index] += 1
            if entry.get("instance", seen[index]) != seen[index]:
                continue
            selected = list(solids(shape))[entry["solid"]] if "solid" in entry else shape
            transform, mirrored = alignment({**recipe["alignment"], **entry})
            vertices, faces = step.tessellate(selected, transform, entry.get("deflection", .20))
            if not faces:
                raise ValueError(f"No geometry for {name}")
            if mirrored:
                faces = [(a, c, b) for a, b, c in faces]
            results.append({"source": name, "part": entry["part"], "name": entry.get("name", path[-1]),
                            "material": entry["material"], "vertices": vertices, "faces": faces})
            used[index] += 1
    if recipe:
        missing = [entry["occurrence"] for index, entry in enumerate(recipe["pieces"]) if not used[index]]
        if missing or not args.output:
            raise ValueError(f"Missing selected occurrences or output: {missing}")
        args.output.write_text(json.dumps(results, separators=(",", ":")), encoding="utf-8")


def alignment(entry):
    axes = entry["axes"]
    assert sorted(map(abs, axes)) == [1, 2, 3]
    origin = entry.get("origin", (0, 0, 0))
    anchor = entry.get("anchor", (0, 0, 0))
    scale = entry.get("scale", 1)
    axis_order = tuple(map(abs, axes))
    swaps = sum(left > right for i, left in enumerate(axis_order) for right in axis_order[i + 1:])
    mirrored = (swaps + sum(axis < 0 for axis in axes)) % 2 == 1

    def transform(*point):
        centered = [value - offset for value, offset in zip(point, origin)]
        return tuple(target + scale * centered[abs(axis) - 1] * (1 if axis > 0 else -1)
                     for target, axis in zip(anchor, axes))

    return transform, mirrored


def solids(shape):
    explorer = TopExp_Explorer(shape, TopAbs_SOLID)
    while explorer.More():
        yield explorer.Current()
        explorer.Next()


if __name__ == "__main__":
    main()
