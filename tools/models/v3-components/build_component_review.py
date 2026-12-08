"""Blender headless proof: PCB placement file -> meshes, PBR render and GLB.

It uses actual package render geometry and a STEP-derived USB-C mesh, not placeholders.
"""
from __future__ import annotations

import argparse
import json
import math
import sys
from collections import defaultdict
from pathlib import Path

import bpy
from mathutils import Vector

sys.path.insert(0, str(Path(__file__).resolve().parent))
from board_layout import board_data
from pcb_components import add_to_assembly, package_bounds, _material


def material(name, rgba, roughness, metal=0):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    p = next(n for n in m.node_tree.nodes if n.type == "BSDF_PRINCIPLED")
    p.inputs["Base Color"].default_value = (*rgba, 1)
    p.inputs["Roughness"].default_value = roughness
    p.inputs["Metallic"].default_value = metal
    return m


class Batch:
    def __init__(self, node):
        self.node = node
        self.materials = {}
        self.meshes = defaultdict(lambda: ([], []))

    def mesh(self, material_id, vertices, faces):
        vv, ff = self.meshes[material_id]
        n = len(vv)
        vv.extend(tuple(v / 1000 for v in vertex) for vertex in vertices)
        ff.extend(tuple(n + i for i in face) for face in faces)

    def finish(self):
        for key, (verts, faces) in self.meshes.items():
            m = bpy.data.meshes.new(self.node.name + " " + key)
            m.from_pydata(verts, [], faces)
            m.update()
            if m.validate(verbose=False):
                raise ValueError("source mesh needed repair: " + m.name)
            obj = bpy.data.objects.new(m.name, m)
            bpy.context.collection.objects.link(obj)
            obj.parent = self.node
            m.materials.append(self.materials[key])


def cube(name, location, dims, mat, bevel=0.0, angle=0):
    bpy.ops.mesh.primitive_cube_add(size=1, location=location)
    o = bpy.context.object
    o.name = name
    o.dimensions = dims
    bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)
    o.rotation_euler.z = angle
    o.data.materials.append(mat)
    if bevel:
        b = o.modifiers.new("Machined edges", "BEVEL")
        b.width = bevel
        b.segments = 3
    return o


def cam_look(camera, target):
    camera.rotation_euler = (Vector(target)-camera.location).to_track_quat('-Z','Y').to_euler()


def area(name, loc, energy, size):
    data = bpy.data.lights.new(name, "AREA")
    data.energy = energy
    data.shape = "DISK"
    data.size = size
    obj = bpy.data.objects.new(name, data)
    bpy.context.collection.objects.link(obj)
    obj.location = loc
    cam_look(obj, (0, 0, 0))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("board", type=Path)
    parser.add_argument("directory", type=Path)
    args = parser.parse_args(sys.argv[sys.argv.index("--")+1:])
    data = board_data(args.board)
    if data["unsupported"]:
        raise ValueError(f"unresolved requested packages: {data['unsupported']}")
    args.directory.mkdir(parents=True, exist_ok=True)
    bpy.ops.object.select_all(action="SELECT")
    bpy.ops.object.delete(use_global=False)
    obj = bpy.data.objects.new("Shared component quality coupon", None)
    bpy.context.collection.objects.link(obj)
    (x1,y1),(x2,y2) = data["outline"]
    w, h = abs(x2-x1)/1000, abs(y2-y1)/1000
    cx, cy = (x1+x2)/2, (y1+y2)/2
    thickness = data["thickness"]/1000
    pcbmat = material("Dark green solder mask", (.014,.077,.041), .48)
    fr4 = material("FR4 glass laminate", (.13,.082,.045), .64)
    padmat = material("Immersion gold / exposed trace", (.49,.29,.08), .32, .72)
    silkscreen = material("White soldermask legend", (.82,.87,.83), .69)
    core = cube("FR4 core", (0,0,-thickness/2), (w,h,thickness-.0001), fr4, .00018)
    mask = cube("Top solder mask", (0,0,-.000025), (w-.0002,h-.0002,.00005), pcbmat, .000018)
    bottom = cube("Bottom solder mask", (0,0,-thickness+.000026), (w-.0002,h-.0002,.00005), pcbmat)
    geometry = [core, mask, bottom]
    reference_nodes = []
    for row in data["footprints"]:
        x,y = row["at_mm"]
        pos = (x-cx, cy-y)
        node = bpy.data.objects.new(f"{row['reference']} · {row['package']}", None)
        bpy.context.collection.objects.link(node)
        batch = Batch(node)
        add_to_assembly(batch,row["package"],*pos,.03,row["rotation"],origin="footprint")
        batch.finish()
        node["component_reference"] = row["reference"]
        node["source_model"] = row["model"]
        reference_nodes.append(node)
        # A small per-placement reference designator; this does not invent a linked circuit.
        bounds = package_bounds(row["package"])
        c = bpy.data.curves.new(row["reference"], "FONT")
        c.body = row["reference"]
        c.size = .00092
        text = bpy.data.objects.new(row["reference"]+" silkscreen", c)
        bpy.context.collection.objects.link(text)
        text.location = (pos[0]/1000-.0004, (pos[1]+bounds[1][1]+.8)/1000, .00007)
        c.materials.append(silkscreen)
        geometry.append(text)
    for i, trace in enumerate(data["top_traces"]):
        a = Vector(((trace["start"][0]-cx)/1000, (cy-trace["start"][1])/1000))
        b = Vector(((trace["end"][0]-cx)/1000, (cy-trace["end"][1])/1000))
        mid = (a+b)/2
        d = b-a
        geometry.append(cube(f"Copper trace {i}", (mid.x,mid.y,.000035), (d.length, trace["width"]/1000,.000025),padmat,.000007,math.atan2(d.y,d.x)))
    # Actual STEP tessellation imported independently in the same .blend, hidden from the hero render.
    step_file = args.directory / "usb-c-step-mesh.json"
    if step_file.exists():
        d = json.loads(step_file.read_text(encoding="utf-8"))
        m = bpy.data.meshes.new("USB-C imported directly from STEP tessellation")
        m.from_pydata([tuple(v/1000 for v in point) for point in d["vertices"]], [], d["faces"])
        m.update()
        step_obj = bpy.data.objects.new(m.name,m)
        bpy.context.collection.objects.link(step_obj)
        step_obj.hide_render = True
        step_obj.hide_set(True)
        step_obj["source_model"] = "KiCad 9.0.0 USB-C STEP, verified XCAF tessellation"
    for item in geometry+reference_nodes:
        item.parent = obj
    obj["license"] = "KiCad contributor 3D geometry: CC BY-SA 4.0 with KiCad electronic-design exception"
    obj["source"] = "https://www.kicad.org/libraries/license/"
    obj["note"] = "Engineering-geometry placement test coupon; not a manufactured device or validated circuit"
    # Export only the circuit model, before adding the presentation environment.
    bpy.ops.object.select_all(action="DESELECT")
    obj.select_set(True)
    for item in obj.children_recursive:
        item.select_set(True)
    bpy.ops.export_scene.gltf(filepath=str((args.directory/"component-review.glb").resolve()), export_format="GLB", use_selection=True, export_extras=True)
    bpy.ops.object.select_all(action="DESELECT")
    # Studio light / neutral background. Units remain metres; a tiny PCB needs close lights.
    ground = material("Warm grey backdrop",(.12,.14,.16),.88)
    cube("Studio floor",(0,0,-thickness-.001),(.5,.5,.001),ground)
    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    scene.cycles.samples = 20
    scene.cycles.use_denoising = True
    scene.world.color = (.13,.13,.13)
    area("Key",(.045,-.045,.075),.075,.065)
    area("Fill",(-.05,-.025,.04),.036,.05)
    area("Rim",(.0,.05,.06),.09,.045)
    bpy.ops.object.camera_add(location=(.043,-.045,.068))
    camera = bpy.context.object
    camera.data.type = "ORTHO"
    camera.data.ortho_scale = max(w,h)*1.44
    camera.data.clip_start = .0001
    cam_look(camera,(0,0,0))
    scene.camera = camera
    scene.render.resolution_x,scene.render.resolution_y = 1100,820
    scene.render.resolution_percentage = 100
    scene.render.filepath = str((args.directory/"component-review.png").resolve())
    scene.view_settings.view_transform = "AgX"
    bpy.ops.wm.save_as_mainfile(filepath=str((args.directory/"component-review.blend").resolve()))
    bpy.ops.render.render(write_still=True)
    report = dict(data)
    report["render_objects"] = len(reference_nodes)
    report["triangles"] = sum(len(p.vertices)-2 for n in reference_nodes for c in n.children if c.type=="MESH" for p in c.data.polygons)
    report["blender_version"] = bpy.app.version_string
    report["actual_step_import_triangles"] = len(d["faces"]) if step_file.exists() else None
    (args.directory/"component-review.json").write_text(json.dumps(report,indent=2),encoding="utf-8")


if __name__ == "__main__":
    main()
