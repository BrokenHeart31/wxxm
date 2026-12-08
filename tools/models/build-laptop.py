"""Turn the CAD tessellation into the selectable laptop assembly with Blender 4.5."""

import argparse
import importlib.util
import json
import math
import sys
from pathlib import Path

import bmesh
import bpy

source = Path(__file__).with_name("build-mobile.py")
spec = importlib.util.spec_from_file_location("mobile_mesh", source)
mobile = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mobile)

PARTS = (
    "laptop-display", "chassis-bottom", "keyboard", "trackpad", "laptop-mainboard",
    "heatsink", "fan-left", "fan-right", "laptop-battery", "ssd", "memory", "laptop-speakers",
    "io-ports", "power-button", "webcam",
)

FINISHES = {
    "silver": ("Anodized shell", (.31, .34, .37), .32, .76),
    "inner": ("Cast frame", (.19, .21, .24), .5, .7),
    "key": ("PBT key cap", (.024, .035, .044), .53, .08),
    "bezel": ("Display bezel", (.019, .023, .031), .42, .11),
    "glass": ("Anti-glare display", (.013, .023, .039), .24, .31),
    "touch": ("Etched touch surface", (.26, .29, .32), .37, .38),
    "polymer": ("Molded polymer", (.036, .041, .047), .56, .16),
    "rubber": ("Isolation rubber", (.022, .023, .026), .73, .02),
    "pcb": ("Solder mask", (.025, .12, .083), .52, .18),
    "mem": ("Memory board", (.025, .075, .115), .53, .2),
    "trace": ("Trace lacquer", (.13, .31, .16), .52, .2),
    "ceramic": ("Ceramic carrier", (.07, .078, .091), .56, .24),
    "steel": ("Nickel shields", (.31, .37, .42), .32, .82),
    "copper": ("Copper heat pipe", (.48, .19, .073), .32, .83),
    "gold": ("Edge contacts", (.41, .28, .091), .31, .84),
    "foil": ("Battery foil", (.32, .35, .41), .44, .63),
    "label": ("Label ink", (.6, .65, .69), .74, 0),
    "optic": ("Camera lens", (.035, .086, .125), .13, .24),
}


class LaptopPart(mobile.Assembly):
    """Work in millimetres with the front edge at positive depth and Z up."""

    def mesh(self, material, vertices, faces):
        super().mesh(material, ((x, h, d) for x, d, h in vertices), faces)

    def label(self, value, x, depth, height, size, material):
        curve = bpy.data.curves.new(value, "FONT")
        curve.body = value
        curve.size = size / 1000
        obj = bpy.data.objects.new(value, curve)
        bpy.context.collection.objects.link(obj)
        obj.parent = self.node
        obj.location = (x / 1000, -depth / 1000, height / 1000)
        obj.data.materials.append(self.materials[material])


def at(part, material, x, depth, width, length, bottom, thickness, radius=.6):
    part.panel(material, x, depth, width, length, radius, bottom, bottom + thickness,
               min(thickness * .26, .15))


def annular(part, material, center, inner, outer, bottom, top):
    x, d = center
    part.ring(material, mobile.circle(x, d, outer), mobile.circle(x, d, inner), bottom, top)


def pipe(part, route, radius, material):
    vertices = []
    count = 10
    for index, point in enumerate(route):
        prev = route[max(0, index - 1)]
        next_point = route[min(len(route) - 1, index + 1)]
        angle = math.atan2(next_point[1] - prev[1], next_point[0] - prev[0])
        for side in range(count):
            phase = side * math.tau / count
            cross = radius * math.cos(phase)
            vertices.append((point[0] - math.sin(angle) * cross,
                             point[1] + math.cos(angle) * cross,
                             point[2] + radius * math.sin(phase)))
    faces = [tuple(reversed(range(count)))]
    for index in range(len(route) - 1):
        start, end = index * count, (index + 1) * count
        for side in range(count):
            following = (side + 1) % count
            faces.append((start + side, start + following, end + following, end + side))
    faces.append(tuple(range(len(vertices) - count, len(vertices))))
    part.mesh(material, vertices, faces)


def board(parts):
    pcb = parts["laptop-mainboard"]
    outline = [(-123, -95), (122, -95), (127, -91), (127, -30), (116, -30), (116, -22),
               (81, -22), (80, -11), (44, -11), (40, -20), (-48, -20), (-54, -15),
               (-89, -15), (-89, -24), (-126, -24), (-129, -36), (-129, -88)]
    pcb.slab("pcb", outline, 3.1, 4.4, .13)
    for x, y in ((-120, -88), (-75, -88), (-118, -29), (-53, -27),
                 (46, -30), (114, -29), (120, -88), (66, -88)):
        annular(pcb, "gold", (x, y), 1.1, 2.2, 4.4, 4.62)
    at(pcb, "ceramic", -4, -72, 34, 25, 4.42, .7, 1.7)
    at(pcb, "steel", -4, -72, 15, 11, 5.12, .65, .9)
    for x, y, wide, long in ((-79, -48, 19, 11), (-48, -57, 12, 13), (49, -53, 17, 15),
                             (78, -66, 16, 18), (102, -47, 11, 20), (78, -33, 15, 9)):
        at(pcb, "steel", x, y, wide, long, 4.44, 1.15, .9)
        for screw in (-1, 1):
            at(pcb, "gold", x + screw * (wide / 2 - 1.1), y, 1, long - 2, 4.52, .28)
    for index in range(19):
        at(pcb, "ceramic", -44 + index * 4.6, -89.4, 2.5, 2.6, 4.4, .5, .25)
        at(pcb, "gold", -45 + index * 4.6, -91.5, .65, 1, 4.41, .15, .13)
    for index in range(9):
        yy = -42 + index * 1.6
        pcb.hatch("trace", [(-88, yy), (-71, yy), (-65, yy - 7), (-54, yy - 7)], .26, 4.41)
        pcb.hatch("trace", [(26, yy), (40, yy), (48, yy + 6), (65, yy + 6)], .26, 4.41)
    for x, d, width, length in ((-39, -23, 20, 6), (58, -83, 15, 5), (91, -32, 13, 5), (3, -25, 17, 4)):
        at(pcb, "polymer", x, d, width, length, 4.4, 1.35)
        for i in range(7):
            at(pcb, "gold", x - width * .37 + i * width * .12, d, .65, length * .7, 5.76, .12, .16)
    for x, d in ((-26, -63), (22, -77), (33, -55), (-49, -72)):
        at(pcb, "ceramic", x, d, 5.2, 4.4, 4.4, 1, .6)
    pcb.label("SYSTEM BOARD", -113, -43, 4.43, 2.5, "label")


def cooler(parts):
    heat = parts["heatsink"]
    at(heat, "copper", -4, -72, 41, 28, 5.85, .9, 3)
    at(heat, "steel", -4, -72, 32, 20, 6.75, .28, 2.5)
    for x in (-28, 20):
        for depth in (-84, -61):
            annular(heat, "steel", (x, depth), 1.1, 3.2, 5.8, 6.9)
    for side in (-1, 1):
        # Flattened tubes terminate at the rear fin stacks.
        for offset in (-2.8, 2.8):
            path = [(-4, -71 + offset, 7.5),
                    (side * 29, -71 + offset, 7.5), (side * 47, -73 + offset, 7.5),
                    (side * 62, -84 + offset, 7.5), (side * 76, -88 + offset, 7.5),
                    (side * 102, -91 + offset, 7.5)]
            pipe(heat, path, 1.15, "copper")
        for fin in range(24):
            at(heat, "steel", side * 93 + (fin - 11.5) * 1.25, -92.5, .48, 10, 3.6, 5.0, .15)

        fan = parts["fan-left" if side < 0 else "fan-right"]
        x, d = side * 89, -68
        fan.slab("polymer", [(x-24,d-20),(x+23,d-20),(x+24,d-3),(x+18,d+18),
                             (x+9,d+23),(x-8,d+24),(x-20,d+14),(x-25,d)], 4.35, 5.25, .16)
        annular(fan, "polymer", (x, d), 17.8, 21.2, 5.2, 8.15)
        annular(fan, "steel", (x, d), 18.3, 20, 8.15, 8.55)
        fan.slab("polymer", mobile.circle(x, d, 6.6), 5.4, 7.7, .27)
        fan.slab("label", mobile.circle(x, d, 4.0), 7.7, 7.85)
        for i in range(17):
            angle = i * math.tau / 17
            outline = []
            for radius, shift in ((5.6, .01), (10.4, .08), (14.1, .20), (17.5, .35),
                                  (17.5, .19), (14.1, .058), (10.4, -.035), (5.6, -.13)):
                outline.append((x + radius * math.cos(angle + shift * side),
                                d + radius * math.sin(angle + shift * side)))
            fan.slab("polymer", outline, 5.7, 7.3, .16)
        for xx, dd in ((x-20,d-17),(x+18,d-17),(x,d+20)):
            annular(fan, "steel", (xx, dd), .85, 1.55, 8.16, 8.35)


def cards(parts):
    ssd = parts["ssd"]
    outline = [(-119, -8), (-111, -8), (-111, -5), (-108, -5), (-108, -8),
               (-97, -8), (-97, 56), (-99, 59), (-109, 59), (-109, 56),
               (-114, 56), (-114, 59), (-117, 59), (-119, 56)]
    ssd.slab("mem", outline, 4.1, 4.85, .11)
    for d, length in ((7, 14), (28, 14), (47, 10)):
        at(ssd, "ceramic", -108, d, 13, length, 4.85, .84, .6)
    for n in range(15):
        x = -117.8 + n * 1.4
        if not -111 < x < -108:
            at(ssd, "gold", x, -6.8, .63, 2.1, 4.85, .06, .1)
    at(ssd, "silver", -108, 27.7, 18, 42, 5.78, .16, 1.15)
    ssd.label("NVMe  SSD", -116, 27, 5.94, 2.3, "key")

    memory = parts["memory"]
    for center in (-36, 34):
        memory.slab("mem", [(center-30,-21),(center+31,-21),(center+33,-19),(center+33,-6),
                              (center+26,-6),(center+26,1),(center+3,1),(center+3,-1),
                              (center+1,-1),(center+1,1),(center-28,1),(center-30,-2)], 4.7, 5.55, .11)
        for index in range(4):
            at(memory, "ceramic", center - 21 + index * 14, -11, 10, 9, 5.55, .85)
        for index in range(33):
            x = center - 27.6 + index * 1.68
            if not center + 1 < x < center + 3:
                at(memory, "gold", x, -.1, .73, 1.95, 5.56, .1, .09)
        for x in (center - 28, center + 29):
            at(memory, "steel", x, -5, 3.7, 6.3, 5.62, .34)


def small_parts(parts):
    speakers = parts["laptop-speakers"]
    for side in (-1, 1):
        x = side * 126
        shape = [(x-7,33),(x+7,33),(x+9,37),(x+10,68),(x+4,84),
                 (x-4,84),(x-11,76),(x-11,58),(x-7,54)]
        speakers.slab("polymer", shape, 2.15, 7.0, .44)
        at(speakers, "rubber", x, 64, 13, 27, 7.0, .32, 4)
        at(speakers, "steel", x, 64, 8.5, 22, 7.32, .19, 3)
        for i in range(11):
            at(speakers, "polymer", x, 55.6 + i * 1.64, 5.6, .61, 7.51, .11, .20)
        pipe(speakers, [(x, 35, 3.2), (x, 22, 3.2), (side * 115, 4, 3.2), (side * 99, -22, 3.2)],
             .52, "rubber")

    track = parts["trackpad"]
    at(track, "inner", 0, 66.4, 112, 75, 11.25, 1.15, 4)
    for x in (-41, 41):
        at(track, "steel", x, 44, 18, 8, 7.8, .86, 1.4)
    at(track, "gold", 3, 24, 26, 8, 8.0, .38, 1.1)
    power = parts["power-button"]
    at(power, "polymer", 139, -99, 12, 12, 10.1, 1.45, 2.5)


def key_marks(keyboard, keys):
    legends = [
        ["Esc", *[f"F{i}" for i in range(1, 13)], "Del"],
        ["~", *list("1234567890"), "-", "=", "Backspace"],
        ["Tab", *list("QWERTYUIOP"), "[", "]", "\\"],
        ["Caps", *list("ASDFGHJKL"), ";", "'", "Enter"],
        ["Shift", *list("ZXCVBNM"), ",", ".", "/", "Shift"],
        ["Ctrl", "Fn", "Win", "Alt", "", "Alt", "Ctrl", "<", "", ">"],
    ]
    rows = [[], [], [], [], [], []]
    for key in keys:
        points = key["vertices"]
        center_x = (min(v[0] for v in points) + max(v[0] for v in points)) / 2
        center_d = (min(v[1] for v in points) + max(v[1] for v in points)) / 2
        highest = max(v[2] for v in points)
        base_depth = center_d + 114.5
        row = min(range(6), key=lambda i: abs([33.8, 50, 69, 88, 107, 126][i] - base_depth))
        rows[row].append((center_x, center_d, highest))
    for row, names in zip(rows, legends):
        row.sort()
        if len(row) != len(names) and len(row) != 11:
            raise ValueError(f"Unexpected CAD keyboard row length: {len(row)}")
        # The arrow cluster uses split-height up/down glyphs at the same X coordinate.
        if len(row) == 11 and len(names) == 10:
            names = ["Ctrl", "Fn", "Win", "Alt", "", "Alt", "Ctrl", "<", "^", "v", ">"]
        for (x, depth, height), name in zip(row, names):
            if name:
                keyboard.label(name, x - len(name) * 1.2, depth + 1.0, height + .025, 3.4, "label")


def merge_marks(part):
    graph = bpy.context.evaluated_depsgraph_get()
    for obj in list(part.node.children):
        if obj.type != "FONT":
            continue
        evaluated = obj.evaluated_get(graph)
        glyph = evaluated.to_mesh()
        material = obj.data.materials[0].name
        material_id = next(key for key, value in part.materials.items() if value.name == material)
        transformed = [obj.matrix_local @ vertex.co for vertex in glyph.vertices]
        part.mesh(material_id, [(v.x * 1000, -v.y * 1000, v.z * 1000) for v in transformed],
                  [poly.vertices[:] for poly in glyph.polygons])
        evaluated.to_mesh_clear()
        curve = obj.data
        bpy.data.objects.remove(obj, do_unlink=True)
        bpy.data.curves.remove(curve)


def optimize_mesh(obj):
    # The tessellated CAD includes very small manufacturing fillets. Cap the
    # densest surfaces for the viewer while preserving their part boundaries.
    budgets = {
        "chassis-bottom silver": 22000,
        "keyboard key": 18000,
        "keyboard silver": 9500,
        "laptop-battery polymer": 9500,
        "laptop-battery foil": 4500,
        "laptop-display silver": 8500,
        "laptop-display bezel": 6500,
        "laptop-mainboard gold": 6500,
        "memory gold": 5000,
        "heatsink steel": 5600,
    }
    clean = bmesh.new()
    clean.from_mesh(obj.data)
    bmesh.ops.remove_doubles(clean, verts=clean.verts, dist=0.000008)
    bmesh.ops.recalc_face_normals(clean, faces=clean.faces)
    clean.to_mesh(obj.data)
    clean.free()
    obj.data.calc_loop_triangles()
    triangle_count = len(obj.data.loop_triangles)
    budget = budgets.get(obj.name)
    if budget and triangle_count > budget:
        reducer = obj.modifiers.new("Simplify service-scale detail", "DECIMATE")
        reducer.ratio = budget / triangle_count
        reducer.use_collapse_triangulate = True
        bpy.context.view_layer.objects.active = obj
        bpy.ops.object.modifier_apply(modifier=reducer.name)
    clean = bmesh.new()
    clean.from_mesh(obj.data)
    for face in clean.faces:
        face.smooth = True
    for edge in clean.edges:
        edge.smooth = not edge.is_manifold or edge.calc_face_angle(0) < math.radians(34)
    clean.to_mesh(obj.data)
    clean.free()
    obj.data.update()


def center_part(part):
    points = [v.co for obj in part.node.children for v in obj.data.vertices]
    low = [min(v[axis] for v in points) for axis in range(3)]
    high = [max(v[axis] for v in points) for axis in range(3)]
    part.node.location = tuple((a + b) / 2 for a, b in zip(low, high))
    for obj in part.node.children:
        obj.location = -part.node.location


def parser():
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("--cad", type=Path, required=True)
    args.add_argument("--output", type=Path, required=True)
    args.add_argument("--blend", type=Path)
    return args.parse_args(sys.argv[sys.argv.index("--") + 1:])


def main():
    args = parser()
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.context.scene.unit_settings.system = "METRIC"
    materials = {key: mobile.material(*values) for key, values in FINISHES.items()}
    root = mobile.group("laptop-generic-v1")
    root["description"] = "Generic laptop service diagram. Exterior and exposed battery cells adapted from Framework Laptop 13 CAD."
    root["creator"] = "Framework Computer Inc. and wxxm"
    root["license"] = "https://creativecommons.org/licenses/by/4.0/"
    root["source"] = "https://github.com/FrameworkComputer/Framework-Laptop-13/tree/9680262347b80efe2314673bf1f26eb955165fca"
    parts = {part_id: LaptopPart(part_id, root, materials) for part_id in PARTS}
    source_meshes = json.loads(args.cad.read_text(encoding="utf-8"))
    for source_mesh in source_meshes:
        parts[source_mesh["part"]].mesh(source_mesh["material"], source_mesh["vertices"], source_mesh["faces"])
    key_marks(parts["keyboard"], [mesh for mesh in source_meshes if "KEYBOARD_ANSI" in mesh["source"]])
    board(parts)
    cooler(parts)
    cards(parts)
    small_parts(parts)
    bpy.context.view_layer.update()
    for part in parts.values():
        merge_marks(part)
        part.finish()
        if not part.node.children:
            raise ValueError(f"Part has no exportable geometry: {part.node.name}")
        for obj in part.node.children:
            if obj.type == "MESH":
                optimize_mesh(obj)
        center_part(part)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    if args.blend:
        args.blend.parent.mkdir(parents=True, exist_ok=True)
        bpy.ops.wm.save_as_mainfile(filepath=str(args.blend.resolve()))
    bpy.ops.export_scene.gltf(filepath=str(args.output.resolve()), export_format="GLB",
                              export_yup=True, export_extras=True, export_texcoords=False,
                              export_cameras=False, export_lights=False)
    print(f"Exported {len(parts)} independent repair components to {args.output}")


if __name__ == "__main__":
    main()
