"""Shared KiCad mesh placement API for the device v3 Blender assembly builders."""
from __future__ import annotations

import json
import math
from functools import lru_cache
from pathlib import Path

MESH_DATA = Path(__file__).resolve().parents[3] / "_logs/model-v3/components/meshes.json"


@lru_cache(maxsize=1)
def library():
    return json.loads(MESH_DATA.read_text(encoding="utf-8"))


def packages():
    return tuple(sorted(library()["packages"]))


def mesh_geometry(package):
    """Raw local mm xyz, at KiCad footprint origin, grouped by source material."""
    return library()["packages"][package]["groups"]


def package_bounds(package):
    """[[xmin,xmax],[ymin,ymax],[zmin,zmax]], before centering or scaling."""
    return library()["packages"][package]["bounds_mm"]


def _material(name, rgb):
    import bpy
    tag = f"KiCad {name}"
    mat = bpy.data.materials.get(tag)
    if mat is not None:
        return mat
    mat = bpy.data.materials.new(tag)
    mat.use_nodes = True
    shader = next(n for n in mat.node_tree.nodes if n.type == "BSDF_PRINCIPLED")
    # Use source diffuse colour with a tuned PBR response; contacts and shielding are conductive.
    conductive = name.startswith(("PIN", "MET", "SOLDER", "COPPER", "GOLD"))
    linear = [v / 12.92 if v <= .04045 else ((v + .055) / 1.055) ** 2.4 for v in rgb]
    shader.inputs["Base Color"].default_value = (*linear, 1)
    shader.inputs["Metallic"].default_value = .55 if conductive else .02
    shader.inputs["Roughness"].default_value = .34 if conductive else .55
    mat.diffuse_color = (*linear, 1)
    mat["source"] = "KiCad 3D model library, CC BY-SA 4.0 (electronic-design exception)"
    return mat


def add_to_assembly(assembly, package, x, depth, height, rotation=0, scale=1.0, *, origin="center"):
    """Place in mm on assembly's x/depth plane at height; rotation in CCW degrees.

    Center origin makes manual generic-board layouts practical. For a genuine PCB use
    origin='footprint' and preserve the package model's native offset. Material/geometry
    batches are combined by the existing Assembly.mesh()/finish() path.
    """
    if scale <= 0 or origin not in {"center", "footprint"}:
        raise ValueError("invalid scale or origin")
    bounds = package_bounds(package)
    ox, oy = [(b[0] + b[1]) / 2 for b in bounds[:2]] if origin == "center" else (0, 0)
    oz = bounds[2][0] if origin == "center" else 0
    theta = math.radians(rotation)
    c, s = math.cos(theta), math.sin(theta)
    for mesh in mesh_geometry(package):
        # Ensure mesh colour keys don't collide with the assembly's own named materials.
        mat_id = "kicad:" + mesh["material"]
        if mat_id not in assembly.materials:
            assembly.materials[mat_id] = _material(mesh["material"], mesh["rgb"])
        coords = []
        for a, b, z in mesh["vertices"]:
            a, b = scale * (a - ox), scale * (b - oy)
            coords.append((x + c * a - s * b, depth + s * a + c * b, height + scale * (z - oz)))
        assembly.mesh(mat_id, coords, mesh["faces"])
