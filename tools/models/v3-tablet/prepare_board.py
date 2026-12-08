"""Acquire the pinned CutiePi carrier-board manufacturing data and prepare its artwork.

Run with regular Python plus Pillow, not Blender. The generated data remains local.
The CAD and placement coordinate relationship is checked against three known ports.
"""
from __future__ import annotations

import argparse
from collections import Counter
from hashlib import sha256
import json
import math
from pathlib import Path
import re
import urllib.request
import zipfile

from PIL import Image, ImageDraw


COMMIT = "1c5492733812fe1ae23d3b046f65bc3c73a0dd2f"
SOURCE = f"https://codeload.github.com/cutiepi-io/cutiepi-board/zip/{COMMIT}"
WIDTH_MM, HEIGHT_MM = 90, 115
SCALE = 20
SIZE = (WIDTH_MM * SCALE, HEIGHT_MM * SCALE)


def render_gerber(source: str):
    """Render the fabrication photoplot's flashes, regions, strokes, and circular arcs.

    CutiePi's files use absolute 5:5 inch coordinates and C/R/O apertures. This is
    intentionally a bounded reader for that dataset, not a universal CAM parser.
    """
    if "%FSAX55Y55*MOIN*%" not in source:
        raise ValueError("Unexpected coordinate format")
    image = Image.new("L", SIZE, 0)
    draw = ImageDraw.Draw(image)
    apertures = {}
    macros = {}
    current = (0., 0.)
    aperture = 0
    mode, operation = 1, 2
    ink = 255
    region = None
    stats = Counter()

    def px(p):
        return p[0] * SCALE, (HEIGHT_MM - p[1]) * SCALE

    def flash(point, definition):
        if definition[0] == "macro":
            draw.polygon([px((point[0]+x, point[1]+y)) for x,y in definition[1]], fill=ink)
            return
        kind, w, h = definition
        x, y = px(point)
        a, b = w * SCALE / 2, h * SCALE / 2
        rect = (x - a, y - b, x + a, y + b)
        if kind == "R":
            draw.rectangle(rect, fill=ink)
        elif kind == "O":
            draw.rounded_rectangle(rect, radius=min(a, b), fill=ink)
        else:
            draw.ellipse(rect, fill=ink)

    def stroke(points):
        if aperture not in apertures:
            raise ValueError(f"Missing aperture D{aperture}")
        definition = apertures[aperture]
        if definition[0] == "macro":
            raise ValueError("Outline macro used as stroke aperture")
        # Draw the standard circular line aperture. Rectangular/oval flashes are exact.
        width = max(1, round(min(definition[1:]) * SCALE))
        draw.line([px(p) for p in points], fill=ink, width=width, joint="curve")
        for p in (points[0], points[-1]):
            flash(p, definition)

    def arc(start, end, di, dj):
        center = (start[0] + di, start[1] + dj)
        radius = math.dist(start, center)
        if radius < 1e-8:
            return [start, end]
        a = math.atan2(start[1] - center[1], start[0] - center[0])
        b = math.atan2(end[1] - center[1], end[0] - center[0])
        delta = (b - a) % math.tau if mode == 3 else -((a - b) % math.tau)
        if abs(delta) < 1e-7:
            delta = math.tau if mode == 3 else -math.tau
        count = max(3, min(512, math.ceil(abs(delta) * radius * SCALE / 2)))
        return [start, *[(center[0]+radius*math.cos(a+delta*i/count),
                          center[1]+radius*math.sin(a+delta*i/count))
                         for i in range(1, count)], end]

    for raw in re.findall(r"%[^%]*%|[^*%]+\*", source):
        cmd = raw.strip().strip("*").strip()
        if not cmd or cmd.startswith("G04"):
            continue
        if cmd.startswith("%"):
            cmd = cmd.replace("\r", "").replace("\n", "")
            macro = re.match(r"%AM(\w+)\*4,1,(\d+),([^*]+)\*%", cmd)
            if macro:
                name, count, coords = macro.groups()
                vals = list(map(float, coords.strip(",").split(",")))
                corners = [(x*25.4, y*25.4) for x,y in zip(vals[:-1:2], vals[1:-1:2])]
                if len(corners) != int(count)+1 or vals[-1] != 0:
                    raise ValueError("Unexpected aperture outline")
                macros[name] = ("macro", corners)
                continue
            match = re.match(r"%ADD(\d+)([CRO]),([\d.]+)(?:X([\d.]+))?", cmd)
            if match:
                d, kind, a, b = match.groups()
                apertures[int(d)] = (kind, float(a)*25.4, float(b or a)*25.4)
            elif cmd.startswith("%ADD"):
                alias = re.fullmatch(r"%ADD(\d+)(\w+)\*%", cmd)
                if not alias or alias[2] not in macros:
                    raise ValueError(f"Unsupported aperture: {cmd}")
                apertures[int(alias[1])] = macros[alias[2]]
            elif "%LPC" in cmd:
                ink = 0
            elif "%LPD" in cmd:
                ink = 255
            continue
        if cmd == "G36":
            region = []
            continue
        if cmd == "G37":
            if region and len(region) >= 3:
                draw.polygon([px(p) for p in region], fill=ink)
                stats["regions"] += 1
            region = None
            continue
        g = re.search(r"G0?([123])(?!\d)", cmd)
        if g:
            mode = int(g.group(1))
        d = re.search(r"D(\d+)", cmd)
        if d:
            number = int(d.group(1))
            if number >= 10:
                aperture = number
                continue
            operation = number
        values = {axis: int(value)*25.4/100000 for axis, value in re.findall(r"([XYIJ])([+-]?\d+)", cmd)}
        if "X" not in values and "Y" not in values:
            continue
        end = (values.get("X", current[0]), values.get("Y", current[1]))
        path = arc(current, end, values.get("I", 0), values.get("J", 0)) if mode in (2, 3) and operation == 1 else [current, end]
        if operation == 2:
            if region is not None:
                if len(region) >= 3:
                    draw.polygon([px(p) for p in region], fill=ink)
                region = [end]
        elif operation == 3:
            flash(end, apertures[aperture])
            stats["flashes"] += 1
        elif operation == 1:
            if region is None:
                stroke(path)
                stats["strokes"] += 1
            else:
                region.extend(path[1:])
        current = end
    return image, dict(stats)


def placements(contents):
    rows = []
    for line in contents.splitlines():
        if "!" not in line or line.startswith("#"):
            continue
        ref, x, y, rotation, mirror, footprint, _ = [s.strip() for s in line.split("!")]
        if mirror:
            raise ValueError(f"Unexpected mirrored placement {ref}")
        # Physical match of CAD's left edge and top edge. The manufacturing view is
        # mirrored in the tablet's local Z direction because its top is rear-facing.
        rows.append({"ref": ref, "x": -101.47 + float(x)*.0254,
                     "z": 65.11 - float(y)*.0254, "rotation": -float(rotation),
                     "footprint": footprint})
    # These centers are verified against the known CAD port occurrences, to <0.2 mm.
    for ref, expected_z in (("J2", -2.84), ("J13", -19.64), ("J14", 17.67)):
        actual = next(r for r in rows if r["ref"] == ref)["z"]
        if abs(actual-expected_z) > .2:
            raise ValueError(f"Board registration error {ref}: {actual} vs {expected_z}")
    if len(rows) != 296:
        raise ValueError(f"Expected 296 placements, got {len(rows)}")
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--archive", type=Path)
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    archive = args.archive or args.out / "cutiepi-board.zip"
    if not archive.exists():
        with urllib.request.urlopen(SOURCE, timeout=45) as response:
            archive.write_bytes(response.read())
    z = zipfile.ZipFile(archive)
    if z.comment.decode() != COMMIT:
        raise ValueError("Unexpected board source commit")
    def read(suffix):
        matches = [n for n in z.namelist() if n.endswith(suffix)]
        if len(matches) != 1:
            raise ValueError(f"Not unique: {suffix}")
        return z.read(matches[0]).decode("utf-8")
    rows = placements(read("comp_xy.txt"))
    (args.out / "placements.json").write_text(json.dumps(rows, indent=2))
    (args.out / "cutiepi-board-LICENSE.txt").write_text(read("LICENSE.txt"), encoding="utf-8")
    manifest = {"commit": COMMIT, "source": SOURCE,
                "sha256": sha256(archive.read_bytes()).hexdigest(), "placements": len(rows), "layers": {}}
    for side in ("top", "bottom"):
        art, stat = render_gerber(read(f"/{side}.art"))
        silk, silstat = render_gerber(read(f"/silk_{'top' if side == 'top' else 'bot'}.art"))
        solder, soldstat = render_gerber(read(f"/solder_{'top' if side == 'top' else 'bot'}.art"))
        # Black solder mask over copper produces a subtle trace relief; exposed pads
        # and silkscreen, not decoration or a reference photograph, supply real detail.
        board = Image.new("RGB", SIZE, (29, 35, 34))
        board.paste((45, 50, 43), (0, 0, *SIZE), art)
        board.paste((167, 148, 104), (0, 0, *SIZE), solder)
        board.paste((195, 201, 189), (0, 0, *SIZE), silk)
        board.save(args.out / f"carrier-{side}.png", optimize=True)
        manifest["layers"][side] = {"copper": stat, "silk": silstat, "solder": soldstat}
    (args.out / "board-data.json").write_text(json.dumps(manifest, indent=2))
    print(json.dumps(manifest, indent=2))


if __name__ == "__main__":
    main()
