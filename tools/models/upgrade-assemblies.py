"""Export the three repair assemblies with stable selectable nodes and detailed submeshes."""

import argparse
import importlib.util
import json
import math
import sys
from pathlib import Path

import bmesh
import bpy
from mathutils import Vector


def load_script(filename):
    source = Path(__file__).with_name(filename)
    spec = importlib.util.spec_from_file_location(source.stem, source)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


laptop = load_script("build-laptop.py")
mobile = laptop.mobile
FINISHES = {
    **laptop.FINISHES,
    "pcb": ("Graphite solder mask", (.024, .046, .060), .45, .1),
    "mem": ("Blue-black solder mask", (.022, .050, .093), .49, .11),
    "trace": ("Exposed copper pads", (.24, .15, .063), .46, .39),
    "shield": ("Brushed shielding", (.37, .44, .50), .43, .7),
    "flex": ("Amber polyimide", (.53, .21, .047), .42, .32),
    "optic": ("Coated optical glass", (.045, .12, .21), .12, .46),
    "foil": ("Pouch foil", (.36, .41, .47), .48, .58),
}


def clear(part):
    for child in part.children_recursive:
        bpy.data.objects.remove(child, do_unlink=True)


def apply_cad(pieces, materials):
    for piece in pieces:
        name = piece["name"]
        assembly = finish_assembly(bpy.data.objects[piece["part"]], name, materials)
        assembly.node["sourceOccurrence"] = piece["source"]
        assembly.mesh(piece["material"], piece["vertices"], piece["faces"])
        assembly.finish()
        mesh = assembly.node.children[0].data
        topology = bmesh.new()
        topology.from_mesh(mesh)
        if name == "Display pack":
            bmesh.ops.bisect_plane(topology, geom=list(topology.verts) + list(topology.edges) + list(topology.faces),
                                  dist=.00001, plane_co=Vector((.1004, 0, 0)), plane_no=Vector((1, 0, 0)),
                                  clear_outer=True)
        elif "impeller" in name:
            # Section the closed upper annulus so the swept profile is visible through the intake.
            bmesh.ops.bisect_plane(topology, geom=list(topology.verts) + list(topology.edges) + list(topology.faces),
                                  dist=.00001, plane_co=Vector((0, 0, .00788)), plane_no=Vector((0, 0, 1)),
                                  clear_outer=True)
        bmesh.ops.remove_doubles(topology, verts=list(topology.verts), dist=.00001)
        topology.to_mesh(mesh)
        topology.free()


def finish_assembly(parent, name, materials, flat=False):
    builder = laptop.LaptopPart if flat else mobile.Assembly
    assembly = builder(name, parent, materials)
    # The previous GLB stores quantized meshes under translated part nodes.
    assembly.node.matrix_parent_inverse = parent.matrix_world.inverted()
    return assembly


def pads(part, x, z, width, depth, height, number):
    spacing = width / number
    for i in range(number):
        pin = x - width / 2 + spacing * (i + .5)
        part.panel("gold", pin, z, spacing * .57, depth, .035, height, height + .09)


def ribbon(part, path, width, thickness=.16):
    vertices = []
    for i, (x, z, level) in enumerate(path):
        before, after = path[max(i - 1, 0)], path[min(i + 1, len(path) - 1)]
        dx, dz = after[0] - before[0], after[1] - before[1]
        scale = width / (2 * math.hypot(dx, dz))
        vertices.extend([(x - dz * scale, z + dx * scale, level + thickness),
                         (x + dz * scale, z - dx * scale, level + thickness),
                         (x + dz * scale, z - dx * scale, level),
                         (x - dz * scale, z + dx * scale, level)])
    faces = [(0, 3, 2, 1)]
    for i in range(0, len(vertices) - 4, 4):
        faces.extend((i + j, i + (j + 1) % 4, i + 4 + (j + 1) % 4, i + 4 + j) for j in range(4))
    faces.append(tuple(range(len(vertices) - 4, len(vertices))))
    part.mesh("flex", vertices, faces)


def upgrade_laptop(pieces, materials):
    for name in ("fan-left", "fan-right", "heatsink"):
        clear(bpy.data.objects[name])
    apply_cad(pieces, materials)
    for side, part in ((-1, "fan-left"), (1, "fan-right")):
        fan = bpy.data.objects[part]
        rotor = finish_assembly(fan, "Swept blade profile exposed at intake", materials, flat=True)
        x, d = side * 89.96, -67.01
        rotor.slab("polymer", mobile.circle(x, d, 7.9), 6.58, 8.45, .35)
        rotor.slab("steel", mobile.circle(x, d, 3.2), 8.44, 8.52, .10)
        for blade in range(23):
            theta = blade * math.tau / 23
            profile = [(7.45, -.07), (9.2, -.035), (11.5, .025), (14.1, .115), (16.6, .225), (18.35, .322),
                       (18.6, .265), (16.8, .153), (14.3, .044), (11.7, -.048), (9.3, -.107), (7.55, -.131)]
            bottom = [(x + r * math.cos(theta + side * angle), d + r * math.sin(theta + side * angle), 5.71)
                      for r, angle in profile]
            top = [(x + r * math.cos(theta + side * (angle + .026)),
                    d + r * math.sin(theta + side * (angle + .026)), 8.56 - r * .019)
                   for r, angle in profile]
            count = len(profile)
            faces = [tuple(reversed(range(count))), tuple(range(count, 2 * count))]
            for i in range(count):
                nxt = (i + 1) % count
                faces.append((i, nxt, nxt + count, i + count))
            points = bottom + top
            rotor.mesh("polymer", points, [tuple(reversed(face)) for face in faces] if side > 0 else faces)
        rotor.finish()
    heatsink = bpy.data.objects["heatsink"]
    plate = finish_assembly(heatsink, "Cold plate and sprung fasteners", materials, flat=True)
    laptop.at(plate, "copper", -4, -72, 43, 28, 5.72, .74, 3.2)
    laptop.at(plate, "steel", -4, -72, 33, 21, 6.45, .26, 1.6)
    for x in (-26, 18):
        for d in (-83, -61):
            laptop.annular(plate, "steel", (x, d), 1.23, 3.17, 6.2, 7.0)
            plate.slab("steel", mobile.circle(x, d, 1.22), 6.05, 7.21, .13)
            plate.hatch("polymer", [(x - .86, d), (x + .86, d)], .22, 7.22)
    plate.finish()
    for side in (-1, 1):
        tubes = finish_assembly(heatsink, f"Heat pipes {side:+}", materials, flat=True)
        for shift in (-2.5, 2.5):
            route = [(-4, -70 + shift, 7.0), (side * 20, -70 + shift, 7.0),
                     (side * 32, -71 + shift, 7.0), (side * 46, -76 + shift, 7.0),
                     (side * 57, -86 + shift, 7.0), (side * 66, -93.5 + shift, 7.0),
                     (side * 86, -98.5 + shift, 7.0), (side * 107, -98.5 + shift, 7.0)]
            laptop.pipe(tubes, route, 1.47, "copper")
        tubes.finish()
        fins = finish_assembly(heatsink, f"Outlet fin stack {side:+}", materials, flat=True)
        for fin in range(34):
            x = side * 87 + (fin - 16.5) * 1.18
            laptop.at(fins, "steel", x, -96, .32, 8.1, 4.1, 5.1, .12)
        for edge in (4.08, 9.2):
            laptop.at(fins, "polymer", side * 87, -96, 41.5, 8.5, edge, .23, .75)
        fins.finish()

    board_parent = bpy.data.objects["laptop-mainboard"]
    io = finish_assembly(board_parent, "Locking ribbon connectors and anchors", materials, flat=True)
    for x, d, width, contacts in ((-39, -24, 19, 20), (58, -83, 14, 18), (91, -32, 12, 14), (3, -25, 16, 24)):
        outer = mobile.rounded_rectangle(x, d, width, 4.1, .45)
        inner = mobile.rounded_rectangle(x, d, width - 1.4, 2.63, .27)
        io.ring("label", outer, inner, 5.7, 6.76)
        io.panel("polymer", x, d + .97, width - .65, .65, .23, 6.56, 6.97, .09)
        pads(io, x, d - .28, width - 2.5, 1.34, 6.49, contacts)
        for offset in (-width / 2, width / 2):
            io.panel("steel", x + offset, d, 1.03, 3.74, .21, 5.72, 6.24)
    io.finish()
    bpy.context.view_layer.update()
    chassis = planar_bounds(bpy.data.objects["chassis-bottom"])
    for name in ("fan-left", "fan-right", "heatsink", "laptop-mainboard"):
        for (low, high), (edge_low, edge_high) in zip(planar_bounds(bpy.data.objects[name]), chassis):
            if low < edge_low - .001 or high > edge_high + .001:
                raise ValueError(f"{name} exceeds the laptop chassis footprint")


def planar_bounds(part):
    corners = [obj.matrix_world @ Vector(corner) for obj in part.children_recursive if obj.type == "MESH"
               for corner in obj.bound_box]
    return [(min(point[axis] for point in corners), max(point[axis] for point in corners)) for axis in (0, 1)]


def upgrade_phone(materials):
    for name in ("mainboard", "rear-camera", "charging-port"):
        clear(bpy.data.objects[name])
    board = finish_assembly(bpy.data.objects["mainboard"], "Logic PCB and plated terminals", materials)
    board.slab("pcb", [(-29, 66), (-19, 70), (28, 70), (31, 67), (31, 48),
                       (24, 48), (24, 30), (30, 30), (30, 17), (25, 13), (12, 13),
                       (12, 31), (-7, 31), (-7, 23), (-25, 23), (-29, 27)], -.73, .42, .17)
    for x, z in ((-24.3, 62.8), (26, 64.2), (27, 23), (-24, 28.5), (8, 34)):
        board.ring("gold", mobile.circle(x, z, 1.75), mobile.circle(x, z, .94), .41, .66)
    for x, z, length, count in ((-17, 25.5, 7.4, 16), (4.2, 33, 11, 24), (24, 17.4, 8, 16), (5.4, 67, 7.5, 16)):
        outer = mobile.rounded_rectangle(x, z, length + 1.1, 2.8, .37)
        inner = mobile.rounded_rectangle(x, z, length - .45, 1.65, .23)
        board.ring("polymer", outer, inner, .42, 1.11)
        pads(board, x, z, length - .75, 1.17, .77, count)
    for index in range(29):
        column, row = index % 12, index // 12
        x = -26 + column * 3.85
        z = 52.2 + row * 1.62
        board.panel("ceramic", x, z, 1.1, .82, .18, .42, .71)
        for dx in (-.59, .59):
            board.panel("steel", x + dx, z, .29, .85, .08, .47, .72)
        board.hatch("trace", [(x, z - .55), (x + .60, z - .88), (x + 2.25, z - .88)], .11, .435)
    for block_x, block_z in ((-24, 37), (-1, 41), (20, 38), (12, 55), (26, 58)):
        for pin in range(4):
            x = block_x + pin * 1.18
            board.panel("trace", x, block_z, .76, 2.1, .16, .42, .49)
            board.panel("ceramic", x, block_z, .63, 1.43, .13, .48, .87)
            board.panel("steel", x, block_z + .68, .68, .28, .075, .51, .85)
            board.panel("steel", x, block_z - .68, .68, .28, .075, .51, .85)
    for index in range(7):
        x = 14.3 + index * 1.16
        board.hatch("trace", [(x, 32.8), (x, 35.25), (x + .48, 35.76), (x + 2, 35.76)], .12, .45)
    board.finish()

    shields = finish_assembly(bpy.data.objects["mainboard"], "RF shields with rolled seams", materials)
    for x, z, width, height in ((-14, 40.2, 20, 17), (11.6, 45.5, 19.5, 10),
                                (16, 61.6, 22, 9.3), (-10, 61.5, 16, 11.4), (19.5, 24.7, 8.6, 7.6)):
        shields.panel("steel", x, z, width, height, 1.1, .43, .72, .10)
        shields.panel("shield", x, z, width - .64, height - .64, .85, .72, 1.23, .24)
        shields.panel("inner", x, z, width - 2.1, height - 2.3, .59, 1.23, 1.27, .03)
        for shift in (-width / 2 + 1, width / 2 - 1):
            shields.panel("steel", x + shift, z, .37, height * .55, .15, 1.22, 1.36)
    shields.finish()

    camera = finish_assembly(bpy.data.objects["rear-camera"], "Camera barrels and flex tail", materials)
    camera.panel("polymer", -20, 59.5, 25.5, 22.1, 3.9, -1.63, .51, .35)
    for x, z, radius in ((-24.5, 63.8, 4.4), (-24.1, 54.4, 4.13), (-14.3, 60.4, 4.31)):
        for inner, outer, bottom, top, finish in ((radius - .68, radius, .55, 1.14, "steel"),
                                                  (radius - .96, radius - .49, 1.14, 2.57, "polymer"),
                                                  (radius - 1.18, radius - .63, 2.39, 2.74, "steel")):
            camera.ring(finish, mobile.circle(x, z, outer), mobile.circle(x, z, inner), bottom, top)
        camera.slab("optic", mobile.circle(x, z, radius - 1.24), 2.35, 2.66, .16)
        camera.slab("glass", mobile.circle(x, z, radius * .37), 2.65, 2.75, .05)
    ribbon(camera, [(-13.6, 53, .1), (-12, 49, .16), (-9.5, 47.4, .29), (-5.8, 47.4, .8), (-3.9, 46, .94)], 4.5)
    pads(camera, -4.4, 46.2, 3.8, 1.45, 1.12, 10)
    camera.finish()

    charge = finish_assembly(bpy.data.objects["charging-port"], "USB-C socket, daughterboard and flex", materials)
    charge.slab("pcb", [(-23, -69), (-21, -72), (19, -72), (23, -69), (23, -64), (13, -63),
                        (10, -59), (-10, -59), (-14, -62), (-23, -62)], -.91, -.19, .11)
    socket_tongue(charge, 0, -72.5, 8.8, 3.9, .21)
    for x in (-19, 19):
        charge.ring("gold", mobile.circle(x, -66.5, 1.8), mobile.circle(x, -66.5, .87), -.2, -.04)
    ribbon(charge, [(9, -63, .02), (9, -59, .24), (5, -55, .74), (5, -50, .86), (8, -47, .96)], 4.9)
    pads(charge, 8, -47.4, 4.45, 1.8, 1.14, 14)
    charge.finish()

    screen = finish_assembly(bpy.data.objects["display"], "Display folded flex", materials)
    ribbon(screen, [(7, 13, 2.09), (7, 7, 1.98), (11, 4, 1.48), (14, 5, .97), (14, 10, .86)], 7)
    pads(screen, 14, 9.5, 6, 2.5, 1.01, 21)
    screen.finish()


def socket_tongue(part, x, z, width, length, level):
    part.panel("steel", x, z + length * .48, width + 1.15, length, .78, level, level + 1.26, .16)
    part.panel("polymer", x, z, width - .53, 1.08, .46, level + .12, level + .95, .11)
    part.panel("ceramic", x, z - .3, width * .66, .93, .26, level + .38, level + .71, .10)
    pads(part, x, z - .43, width * .61, .44, level + .73, 12)


def upgrade_tablet(root, pieces, materials):
    for part in root.children:
        clear(part)
    apply_cad(pieces, materials)

    board = finish_assembly(bpy.data.objects["mainboard"], "Carrier board mounted components and plated pads", materials)
    for x, z, width, height in ((-37, -34, 8, 5), (-35, -19, 8.2, 6.8), (-22, 7, 6.3, 6.3),
                                (-58, 34, 12, 11), (-61, 48, 13, 7.6), (-82, 16, 6.1, 5.1), (-24, 20, 7, 8.6)):
        board.panel("polymer", x, z, width, height, .72, -4.12, -3.18, .18)
        for side in (-1, 1):
            pads(board, x, z + side * height * .48, width * .84, 1.12, -3.29, 8)
    for x, z in ((-18, -13), (-34, 37), (-91, 9), (-86, -32), (-44, 15), (-26, 30)):
        for index in range(5):
            p = x - index * 1.25
            board.panel("trace", p, z, .86, 2.0, .15, -3.29, -3.19)
            board.panel("ceramic", p, z, .67, 1.1, .13, -3.75, -3.20)
            board.hatch("trace", [(p, z + .92), (p, z + 1.65), (p - .48, z + 2.2)], .12, -3.3)
    board.finish()

    display = finish_assembly(bpy.data.objects["display"], "Cover glass and display flex", materials)
    display.panel("bezel", 0, 6.4, 200.4, 118, 6.2, 6.98, 7.37, .13)
    display.panel("glass", 0, 6.4, 192, 110.3, 4.4, 7.37, 7.51, .055)
    ribbon(display, [(-57, -4, 2.7), (-57, 2, 2.46), (-54, 7, 1.75), (-48, 7, 1.01), (-42, 7, .62)], 8.6)
    pads(display, -43, 7, 2.6, 6.6, .80, 12)
    display.finish()

    charge = finish_assembly(bpy.data.objects["charging-port"], "USB-C service carrier and interconnect", materials)
    charge.slab("pcb", [(-100, -8.1), (-98, -10.6), (-91, -10.6), (-88, -8.8),
                        (-88, -2), (-91, .2), (-100, .2)], .8, 1.55, .13)
    ribbon(charge, [(-92, -5, 1.54), (-88, -5, 1.65), (-85, -3, 1.76), (-81, -3, 1.14)], 3.7)
    pads(charge, -82.3, -3, 2.5, 2.2, 1.36, 10)
    charge.finish()

    battery = finish_assembly(bpy.data.objects["battery"], "Pouch wrap and battery lead", materials)
    battery.panel("polymer", 28, 5.7, 52, 99, 3.4, 1.1, 1.32, .06)
    battery.label("LI-ION PACK", 9, 13, 1.38, 4.2, "label")
    ribbon(battery, [(0, 44, .80), (-5, 44, .85), (-9, 47, .94), (-12, 47, .4)], 3.3)
    battery.finish()

    speaker = finish_assembly(bpy.data.objects["tablet-speakers"], "Speaker diaphragm and connector", materials)
    for width, height, radius, depth, key in ((29, 9.5, 4.6, -1.38, "steel"),
                                               (26.4, 7.5, 3.65, -1.21, "polymer"),
                                               (19.7, 4.1, 1.9, -1.05, "inner")):
        speaker.panel(key, 66, -39.4, width, height, radius, depth - .21, depth, .10)
    ribbon(speaker, [(46, -39, -1.9), (43, -39, -1.6), (38, -34, -1.13), (34, -34, -.83)], 1.9)
    speaker.finish()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("kind", choices=("laptop", "phone", "tablet"))
    parser.add_argument("previous", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--cad", type=Path)
    parser.add_argument("--blend", type=Path)
    args = parser.parse_args(sys.argv[sys.argv.index("--") + 1:])
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=str(args.previous.resolve()))
    bpy.context.view_layer.update()
    root = bpy.data.objects[f"{args.kind}-generic-v1"]
    root.name = f"{args.kind}-generic-v2"
    materials = {key: mobile.material(*finish) for key, finish in FINISHES.items()}
    if args.kind == "phone":
        upgrade_phone(materials)
        root["source"] = "Tevy Smartphone CC0; original internal geometry informed by Purism Librem 5 disassembly"
    elif args.kind == "laptop":
        upgrade_laptop(json.loads(args.cad.read_text(encoding="utf-8")), materials)
        root["source"] = "Framework Computer Inc. Laptop 13 and Expansion Bay reference CAD, CC BY 4.0; remeshed, aligned and adapted"
        root["license"] = "https://creativecommons.org/licenses/by/4.0/"
    else:
        upgrade_tablet(root, json.loads(args.cad.read_text(encoding="utf-8")), materials)
        root["source"] = "Penk Chen, CutiePi enclosure; remeshed and adapted from pinned enclosure STEP"
        root["sourceUrl"] = "https://github.com/cutiepi-io/cutiepi-enclosure/tree/33b5b9ca5defda585becf66d2e1f2cc026b413a5"
        root["license"] = "https://creativecommons.org/licenses/by-sa/4.0/"
    if args.blend:
        bpy.ops.wm.save_as_mainfile(filepath=str(args.blend.resolve()))
    bpy.ops.export_scene.gltf(filepath=str(args.output.resolve()), export_format="GLB", export_extras=True,
                              export_texcoords=False, export_cameras=False, export_lights=False)


if __name__ == "__main__":
    main()
