"""Read the small, supported KiCad PCB S-expression subset used by the visual asset pipeline.

The parser is deliberately independent of KiCad/pcbnew: it consumes a file only and
never evaluates nested code. This is a visual assembly converter, not an EDA validator.
"""
from __future__ import annotations

import json
import re
from pathlib import Path

from fetch_kicad import PACKAGES

TOKEN = re.compile(r'"(?:[^"\\]|\\.)*"|\(|\)|[^\s()]+')
BY_MODEL = {path.rsplit("/", 1)[-1]: key for key, path in PACKAGES.items()}


def parse_sexpr(text):
    stack = []
    root = []
    current = root
    for token in TOKEN.findall(text):
        if token == "(":
            child = []
            current.append(child)
            stack.append(current)
            current = child
        elif token == ")":
            if not stack:
                raise ValueError("unmatched close paren")
            current = stack.pop()
        else:
            current.append(json.loads(token) if token.startswith('"') else token)
    if stack or len(root) != 1 or root[0][0] != "kicad_pcb":
        raise ValueError("invalid KiCad PCB root")
    return root[0]


def children(node, name):
    return [child for child in node if isinstance(child, list) and child and child[0] == name]


def child(node, name, default=None):
    items = children(node, name)
    return items[0] if items else default


def xyz(node, name, default):
    item = child(node, name)
    return [float(v) for v in item[1:]] if item else list(default)


def model_key(path):
    return BY_MODEL.get(Path(path.replace("\\", "/")).stem)


def board_data(path):
    root = parse_sexpr(Path(path).read_text(encoding="utf-8"))
    thickness = float(child(child(root, "general", []), "thickness", [None, "1.6"])[1])
    edge = [r for r in children(root, "gr_rect") if child(r, "layer", [None, ""])[1] == "Edge.Cuts"]
    if len(edge) != 1 or any(child(s, "layer", [None, ""])[1] == "Edge.Cuts" for kind in ("gr_line", "gr_arc", "gr_poly", "gr_circle", "gr_curve") for s in children(root, kind)):
        raise ValueError("this converter supports one rectangular Edge.Cuts outline; use verified CAD or dedicated board converter for other shapes")
    start, end = (xyz(edge[0], field, ()) for field in ("start", "end"))
    footprints, unsupported = [], []
    for footprint in children(root, "footprint") + children(root, "module"):
        properties = [p[2] for p in children(footprint, "property") if p[1] == "Reference"]
        ref = properties[0] if properties else footprint[1]
        at = xyz(footprint, "at", (0,0,0))
        # KiCad model offsets/scales/rotations are kept explicit; the renderer below
        # currently uses standard KiCad library models with neutral local transforms.
        layer = child(footprint, "layer", [None, "F.Cu"])[1]
        models = children(footprint, "model")
        if len(models) != 1 or not model_key(models[0][1]) or layer != "F.Cu":
            unsupported.append({"reference": ref, "reason": "unknown or missing model / backside / multiple models", "models": [m[1] for m in models]})
            continue
        model = models[0]
        neutral = all(xyz(child(model, name, []), "xyz", default) == list(default)
                      for name, default in (("offset", (0,0,0)), ("scale", (1,1,1)), ("rotate", (0,0,0))))
        if not neutral:
            unsupported.append({"reference": ref, "reason": "non-neutral model transform", "models": [model[1]]})
            continue
        footprints.append({"reference": ref, "at_mm": at[:2], "rotation": at[2] if len(at) > 2 else 0,
                           "package": model_key(model[1]), "model": model[1]})
    traces = [{"start": xyz(s,"start",()), "end": xyz(s,"end",()), "width": float(child(s,"width")[1])}
              for s in children(root, "segment") if child(s,"layer",[None,""])[1] == "F.Cu"]
    return {"source": str(path), "outline": [start, end], "thickness": thickness, "footprints": footprints,
            "unsupported": unsupported, "top_traces": traces}
