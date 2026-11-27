"""Build a generic repair assembly from the verified Tevy exterior."""

import argparse
import math
import sys
from collections import defaultdict
from pathlib import Path

import bmesh
import bpy
from mathutils import Matrix, Vector


def material(name, rgb, roughness, metal=0):
    result = bpy.data.materials.new(name)
    result.use_nodes = True
    shader = result.node_tree.nodes.get("Principled BSDF")
    shader.inputs["Base Color"].default_value = (*rgb, 1)
    shader.inputs["Roughness"].default_value = roughness
    shader.inputs["Metallic"].default_value = metal
    return result


def rounded_rectangle(x, z, width, height, radius):
    vertices = []
    for sx, sz, rotation in ((1, 1, 0), (-1, 1, 90), (-1, -1, 180), (1, -1, 270)):
        cx, cz = x + sx * (width / 2 - radius), z + sz * (height / 2 - radius)
        for step in range(7):
            angle = math.radians(rotation + 90 * step / 6)
            vertices.append((cx + math.cos(angle) * radius, cz + math.sin(angle) * radius))
    return vertices


def circle(x, z, radius):
    return [(x + radius * math.cos(i * math.tau / 32), z + radius * math.sin(i * math.tau / 32))
            for i in range(32)]


def group(name, parent=None):
    obj = bpy.data.objects.new(name, None)
    bpy.context.collection.objects.link(obj)
    obj.parent = parent
    return obj


class Assembly:
    """Collect same-material surfaces per selectable part to keep draw calls bounded."""

    def __init__(self, name, parent, materials):
        self.node = group(name, parent)
        self.materials = materials
        self.data = defaultdict(lambda: ([], []))

    def mesh(self, material_id, vertices, faces):
        dest_vertices, dest_faces = self.data[material_id]
        offset = len(dest_vertices)
        dest_vertices.extend((x / 1000, -y / 1000, z / 1000) for x, z, y in vertices)
        dest_faces.extend(tuple(index + offset for index in face) for face in faces)

    def slab(self, material_id, outline, back, front, bevel=0):
        count = len(outline)
        if bevel:
            center_x = sum(x for x, _ in outline) / count
            center_z = sum(z for _, z in outline) / count
            inner = []
            for x, z in outline:
                ratio = 1 - min(0.25, bevel / max(0.01, math.hypot(x - center_x, z - center_z)))
                inner.append((center_x + (x - center_x) * ratio, center_z + (z - center_z) * ratio))
            profiles = [(inner, back), (outline, back + bevel), (outline, front - bevel), (inner, front)]
        else:
            profiles = [(outline, back), (outline, front)]
        vertices = [(x, z, y) for points, y in profiles for x, z in points]
        faces = [tuple(reversed(range(count)))]
        for layer in range(len(profiles) - 1):
            low, high = layer * count, (layer + 1) * count
            for index in range(count):
                end = (index + 1) % count
                faces.append((low + index, low + end, high + end, high + index))
        faces.append(tuple(range((len(profiles) - 1) * count, len(profiles) * count)))
        self.mesh(material_id, vertices, faces)

    def panel(self, material_id, x, z, w, h, radius, back, front, bevel=0):
        self.slab(material_id, rounded_rectangle(x, z, w, h, radius), back, front, bevel)

    def ring(self, material_id, outer, inner, back, front):
        count = len(outer)
        vertices = [(x, z, y) for points, y in ((outer, back), (outer, front), (inner, front), (inner, back))
                    for x, z in points]
        faces = []
        for layer in range(4):
            a, b = layer * count, ((layer + 1) % 4) * count
            for index in range(count):
                end = (index + 1) % count
                faces.append((a + index, a + end, b + end, b + index))
        self.mesh(material_id, vertices, faces)

    def hatch(self, material_id, points, width, y):
        for (x1, z1), (x2, z2) in zip(points, points[1:]):
            length = math.hypot(x2 - x1, z2 - z1)
            ox, oz = -(z2 - z1) * width / (2 * length), (x2 - x1) * width / (2 * length)
            self.slab(material_id, [(x1 - ox, z1 - oz), (x2 - ox, z2 - oz),
                                    (x2 + ox, z2 + oz), (x1 + ox, z1 + oz)], y, y + 0.025)

    def label(self, value, x, z, y, size, material_id):
        curve = bpy.data.curves.new(value, "FONT")
        curve.body = value
        curve.size = size / 1000
        obj = bpy.data.objects.new(value, curve)
        bpy.context.collection.objects.link(obj)
        obj.parent = self.node
        obj.location = (x / 1000, -y / 1000, z / 1000)
        obj.rotation_euler.x = math.pi / 2
        obj.data.materials.append(self.materials[material_id])

    def finish(self):
        for material_id, (vertices, faces) in self.data.items():
            name = f"{self.node.name} {material_id}"
            mesh = bpy.data.meshes.new(name)
            mesh.from_pydata(vertices, [], faces)
            mesh.update()
            obj = bpy.data.objects.new(name, mesh)
            bpy.context.collection.objects.link(obj)
            obj.parent = self.node
            mesh.materials.append(self.materials[material_id])


def attach_source(obj, parent, anchored_transform, materials, back_panel=False):
    obj.data.transform(anchored_transform @ obj.matrix_world)
    obj.parent = parent
    obj.matrix_basis = Matrix.Identity(4)
    obj.data.materials.clear()
    for key in (("graphite", "titanium", "lens") if back_panel else ("glass",)):
        obj.data.materials.append(materials[key])
    obj.name = "Exterior shell" if back_panel else "Cover glass"
    if not back_panel:
        return
    y_values = [vertex.co.y for vertex in obj.data.vertices]
    back_limit = max(y_values)
    for polygon in obj.data.polygons:
        center = polygon.center
        if center.y > back_limit - 0.0012:
            polygon.material_index = 2
        elif abs(polygon.normal.y) < 0.62:
            polygon.material_index = 1


def open_tablet_shell(shell, materials):
    mesh = shell.data
    geometry = bmesh.new()
    geometry.from_mesh(mesh)
    front = [face for face in geometry.faces if face.calc_center_median().y < -0.0032
             and face.normal.y < -0.80]
    bmesh.ops.delete(geometry, geom=front, context="FACES")
    geometry.to_mesh(mesh)
    geometry.free()
    mesh.materials.clear()
    for key in ("titanium", "dull-metal", "lens"):
        mesh.materials.append(materials[key])
    mesh.update()
    for face in mesh.polygons:
        center = face.center
        camera_bump = center.x > 0.102 and center.z > 0.066 and center.y > 0.0032
        face.material_index = 2 if camera_bump else int(abs(face.normal.y) < 0.59)


def pose_source(kind, root, materials, parts):
    if kind == "phone":
        shell = bpy.data.objects["body"]
        screen = bpy.data.objects["screen"]
        anchor = Matrix.Translation(Vector((0, 0, -0.075)))
    else:
        shell = next(child for child in bpy.data.objects["tablet"].children if child.name != "screen")
        screen = bpy.data.objects["screen"]
        tablet = bpy.data.objects["tablet"]
        anchor = (Matrix.Translation(Vector((0, 0.00235, 0)))
                  @ Matrix.Rotation(math.pi / 2, 4, "X") @ tablet.matrix_world.inverted())
    shell_key = "chassis-middle" if kind == "phone" else "back-cover"
    attach_source(shell, parts[shell_key].node, anchor, materials, True)
    attach_source(screen, parts["display"].node, anchor, materials)
    if kind == "tablet":
        open_tablet_shell(shell, materials)
    for obj in tuple(bpy.context.scene.objects):
        if obj in (root, shell, screen) or obj.parent == root:
            continue
        bpy.data.objects.remove(obj, do_unlink=True)


def phone(root, materials):
    ids = ("chassis-middle", "display", "rear-camera", "mainboard", "battery", "charging-port",
           "speaker-module", "haptic", "buttons", "front-camera", "speaker")
    parts = {name: Assembly(name, root, materials) for name in ids}
    pose_source("phone", root, materials, parts)
    shell = parts["chassis-middle"]
    shell.ring("gasket", rounded_rectangle(0, 0, 68.8, 146.2, 9),
               rounded_rectangle(0, 0, 65.8, 143.1, 8), -2.75, -1.05)
    shell.panel("inner", 0, -1, 64.5, 141, 7.8, -3.43, -3.02)
    for x, z in ((-28, 57), (26, 47), (-28, -57), (28, -54), (-25, -30), (28, 25)):
        shell.ring("titanium", circle(x, z, 1.47), circle(x, z, 0.76), -2.8, -1.9)

    screen = parts["display"]
    screen.panel("gasket", 0, 0, 69.5, 147.0, 9.8, 2.56, 3.67, 0.22)
    screen.panel("shield", 0, 0, 65.1, 142.4, 8.1, 2.14, 2.54, 0.13)
    screen.panel("ink", 0, 0, 65.2, 143.2, 8.4, 3.78, 3.90, 0.03)
    screen.panel("glass", 0, 2, 62.7, 138, 7.8, 3.90, 4.02, 0.04)
    screen.panel("gasket", 0, 66.2, 16.8, 4.9, 2.1, 4.02, 4.09)
    screen.panel("lens", 5.8, 66.2, 2.4, 2.4, 1.05, 4.09, 4.13)
    screen.panel("flex", 9, 14, 12, 7.5, 1.1, 1.58, 2.16, 0.12)

    board = parts["mainboard"]
    board.slab("pcb", [(-32, 16), (-18, 16), (-18, 38), (6, 38), (6, 24),
                       (31, 24), (31, 67), (27, 70), (6, 70), (6, 53),
                       (-24, 53), (-28, 50), (-28, 28), (-32, 28)], -0.7, 0.50, 0.12)
    for cfg in ((17.5, 55, 18, 19), (17.4, 36.5, 18, 12), (-4.9, 46.1, 11, 9), (-23.6, 34, 6.9, 16)):
        x, z, width, height = cfg
        board.panel("shield", x, z, width, height, 0.9, 0.48, 1.13, 0.2)
        board.panel("dull-metal", x, z, width - 1.35, height - 1.35, 0.65, 1.13, 1.29, 0.06)
    for index in range(8):
        x = -16.8 + index * 2.8
        board.panel("ceramic", x, 50.6, 1.6, 0.9, 0.18, 0.5, 0.84)
        board.hatch("trace", [(x, 49.9), (x, 48.7), (x + 0.9, 47.8)], 0.115, 0.51)
    for x, z, length in ((12, 27, 6), (24, 27, 6), (26, 64, 4), (-26, 20, 6)):
        board.panel("gasket", x, z, length + 1.1, 2.0, 0.4, 0.48, 0.94)
        for pin in range(int(length / 0.35)):
            px = x - length / 2 + 0.38 + pin * 0.35
            board.panel("gold", px, z, 0.16, 1.45, 0.07, 0.95, 0.99)
    for index in range(12):
        x, z = 10 + (index % 6) * 2.05, 30.8 + (index // 6) * 1.6
        board.panel("ceramic", x, z, 0.65, 1.09, 0.12, 0.47, 0.66)
    board.label("LOGIC", 13.5, 53.8, 1.31, 1.8, "etch")

    battery = parts["battery"]
    battery.panel("foil", 1, -10.8, 47, 84, 4.1, -1.55, 1.58, 0.42)
    battery.panel("cell", 1, -11, 45.2, 81.9, 3.5, -1.29, 1.76, 0.39)
    battery.panel("ink", 1, -11.7, 41.6, 69.1, 2.4, 1.71, 1.83, 0.04)
    battery.panel("shield", 1, 28.0, 44, 4, 0.9, 1.51, 1.91, 0.13)
    battery.slab("flex", [(12, 28), (18, 28), (18, 33), (21.3, 33), (21.3, 36),
                          (15.6, 36), (12, 31)], 1.58, 1.84)
    battery.panel("gold", 19, 35, 3.5, 2.1, 0.24, 1.84, 2.04)
    for x in (-10, 12):
        battery.panel("etch", x, -53.1, 8, 4.2, 0.75, 0.12, 0.95, 0.11)
    battery.label("LI-ION", -16.5, -3, 1.86, 4.0, "etch")
    battery.label("BATTERY PACK", -16.5, -8, 1.86, 2.2, "etch")
    battery.hatch("etch", [(-16.5, -9.9), (15, -9.9)], 0.2, 1.863)
    for index in range(19):
        x = -16.5 + index * 0.73
        battery.hatch("etch", [(x, -19), (x, -15)], 0.12 if index % 3 else 0.24, 1.86)

    camera = parts["rear-camera"]
    camera.panel("cast", -19.7, 59.5, 24.2, 22.6, 3.2, -1.6, 1.25, 0.35)
    for x, z in ((-24.5, 64), (-24.5, 55), (-15, 60)):
        camera.ring("titanium", circle(x, z, 4.15), circle(x, z, 3.55), 0.56, 2.5)
        camera.slab("lens", circle(x, z, 3.43), 1.33, 2.26, 0.17)
        camera.slab("optic", circle(x, z, 1.24), 2.23, 2.33, 0.035)
    camera.panel("flex", -11, 50, 8.2, 5, 0.71, 0.11, 0.55, 0.1)

    port = parts["charging-port"]
    port.slab("flex", [(-12, -69), (12, -69), (12, -63), (8, -63), (8, -58),
                      (5, -55), (-4, -55), (-4, -61), (-11, -61)], -0.72, -0.30)
    port.panel("titanium", 0, -70.4, 10.9, 5.8, 1.25, -1.60, 1.1, 0.27)
    port.panel("gasket", 0, -69.2, 8.6, 2.9, 0.62, 1.07, 1.31, 0.07)
    for index in range(12):
        x = -3.55 + index * 0.65
        port.hatch("gold", [(x, -70.15), (x, -68.55)], 0.26, 1.31)

    speaker = parts["speaker-module"]
    speaker.slab("cast", [(13, -71), (27, -71), (30, -67), (30, -55), (17, -55),
                         (17, -60), (13, -62)], -1.62, 1.13, 0.48)
    speaker.panel("shield", 23.4, -62.2, 9.0, 10.9, 2.0, 1.01, 1.28, 0.13)
    for index in range(6):
        z = -67 + index * 1.83
        speaker.hatch("gasket", [(20.3, z), (26.2, z)], 0.54, 1.28)

    motor = parts["haptic"]
    motor.panel("titanium", -21.1, -62.9, 17.1, 10.6, 1.8, -1.1, 1.58, 0.45)
    motor.panel("cast", -21.1, -63.2, 15.2, 8.3, 1.6, 1.31, 1.64, 0.09)
    motor.panel("flex", -18, -56.6, 6.9, 5.1, 0.9, -0.1, 0.42, 0.1)
    motor.label("HAPTIC", -26.6, -63.2, 1.67, 1.45, "etch")

    buttons = parts["buttons"]
    for x, z, height in ((-35.7, 28, 12), (-35.7, 42, 12), (35.7, 31, 18)):
        buttons.panel("titanium", x, z, 1.24, height, 0.61, -1.55, 1.45, 0.31)

    front = parts["front-camera"]
    front.panel("cast", 10.8, 66.1, 11.2, 7.0, 1.6, -0.01, 1.34, 0.25)
    front.ring("titanium", circle(12, 66.4, 2.39), circle(12, 66.4, 1.8), 1.15, 1.56)
    front.slab("optic", circle(12, 66.4, 1.69), 1.21, 1.53, 0.11)
    front.panel("flex", 8.6, 62.1, 5.6, 4.1, 0.6, 0.05, 0.39)

    top_speaker = parts["speaker"]
    top_speaker.panel("cast", -4, 67.6, 15, 5.4, 1.1, -0.75, 1.08, 0.3)
    top_speaker.panel("titanium", -4, 67.7, 12, 2.9, 0.77, 1.05, 1.24, 0.08)
    for index in range(13):
        x = -9.3 + index * 0.82
        top_speaker.hatch("gasket", [(x, 67), (x, 68.3)], 0.25, 1.24)
    return parts


def tablet(root, materials):
    ids = ("back-cover", "chassis-middle", "display", "mainboard", "battery",
           "tablet-speakers", "charging-port", "rear-camera")
    parts = {name: Assembly(name, root, materials) for name in ids}
    pose_source("tablet", root, materials, parts)

    shell = parts["back-cover"]
    shell.panel("inner", 0, 0, 243, 169, 10, -3.63, -3.30, 0.10)
    for x in (-106, 106):
        shell.hatch("dull-metal", [(x, -66), (x, 64)], 0.52, -3.26)
    for z in (-75, 75):
        shell.hatch("dull-metal", [(-105, z), (105, z)], 0.42, -3.25)

    frame = parts["chassis-middle"]
    frame.ring("titanium", rounded_rectangle(0, 0, 247, 173, 12),
               rounded_rectangle(0, 0, 236, 161, 8.9), -2.85, 2.42)
    frame.ring("gasket", rounded_rectangle(0, 0, 245, 171, 11),
               rounded_rectangle(0, 0, 241, 167, 10), 2.42, 2.70)
    frame.hatch("dull-metal", [(62, -75), (62, 75)], 0.66, -2.73)
    for x in (-112, -61, 0, 61, 112):
        for z in (-81, 81):
            frame.ring("titanium", circle(x, z, 1.47), circle(x, z, 0.71), -2.58, -1.2)
    for x in (-120.2, 120.2):
        for z in (-63.0, 63.0):
            frame.panel("graphite", x, z, 1.1, 11.5, 0.5, 1.74, 2.50, 0.08)
            for pin in range(8):
                frame.hatch("inner", [(x + 0.30, z - 4.9 + pin * 1.4),
                                      (x - 0.30, z - 4.9 + pin * 1.4)], 0.26, 2.51)

    screen = parts["display"]
    screen.panel("ink", 0, 0, 245.4, 172.3, 11.7, 3.35, 3.71, 0.11)
    screen.panel("gasket", 0, 0, 241, 168, 11, 2.70, 3.33, 0.18)
    screen.panel("shield", 0, 0, 234, 159, 7.5, 2.51, 2.72, 0.06)
    for x in (-69, 32):
        screen.slab("flex", [(x - 5, 8), (x + 6, 8), (x + 6, 14),
                              (x + 16, 20), (x + 16, 26), (x + 8, 26), (x - 5, 16)],
                    2.31, 2.48)
        screen.panel("gold", x + 12, 24.4, 7, 2.7, 0.38, 2.28, 2.46, 0.04)
    screen.slab("lens", circle(0, 83.4, 1.55), 3.69, 3.77, 0.026)
    screen.slab("optic", circle(0, 83.4, 0.74), 3.76, 3.81, 0.014)

    battery = parts["battery"]
    for x in (-56, 5):
        for z in (-34, 35):
            battery.panel("foil", x, z, 59, 65, 5.1, -2.73, 0.84, 0.51)
            battery.panel("cell", x, z, 57.2, 63.2, 4.5, -2.42, 1.12, 0.43)
            battery.panel("ink", x, z - 1, 52.2, 57.6, 2.9, 1.07, 1.27, 0.056)
            battery.panel("foil", x, z + 31.5, 50, 1.1, 0.46, 0.84, 1.16, 0.05)
            battery.panel("flex", x + 14, z - 29, 5.7, 5.9, 0.7, 1.15, 1.32, 0.05)
            battery.label("LI-ION", x - 17, z + 6, 1.30, 4.25, "etch")
            battery.label("CELL " + str(1 + (x > 0) + 2 * (z > 0)), x - 17, z - 0.5, 1.30, 2.55, "etch")
            for pin in range(19):
                px = x - 16.5 + pin * 0.92
                battery.hatch("etch", [(px, z - 16), (px, z - 10)], 0.16 if pin % 3 else 0.31, 1.31)
    battery.panel("shield", -25, -1, 112, 3.4, 0.9, -1.50, -0.56, 0.17)
    battery.slab("flex", [(33, -11), (48, -11), (48, -4), (60, -4), (60, 1),
                           (45, 1), (40, -5), (33, -5)], -0.58, -0.31)
    for x in (-60, -40, -4, 20):
        battery.panel("gold", x, -0.5, 4.2, 1.8, 0.30, -0.57, -0.40, 0.04)

    board = parts["mainboard"]
    board.slab("pcb", [(39, -65), (70, -65), (77, -58), (77, -28), (107, -28),
                       (110, -24), (110, 28), (90, 28), (90, 54), (82, 61),
                       (40, 61), (40, 48), (46, 43), (46, 17), (38, 10), (38, -22),
                       (45, -28), (45, -51), (39, -54)], -2.78, -1.42, 0.17)
    for x, z, width, height in ((60, 43, 28, 24), (62, 10, 29, 26), (91, 0, 25, 39), (62, -41, 22, 27)):
        board.panel("shield", x, z, width, height, 1.2, -1.46, -0.24, 0.24)
        board.panel("dull-metal", x, z, width - 2.2, height - 2.2, 0.95, -0.27, -0.06, 0.057)
        for delta in (-1, 1):
            board.panel("lens", x + delta * (width / 2 - 1.1), z, 0.73, height * 0.62, 0.28, -0.30, -0.04, 0.03)
    for x, z, width in ((52, -16, 12), (60, 58, 17), (64, -59, 13), (80, 20, 10)):
        board.panel("gasket", x, z, width + 1.1, 3.0, 0.54, -1.46, -0.38, 0.11)
        for pin in range(round(width / 0.56)):
            px = x - width / 2 + 0.5 + pin * 0.56
            board.panel("gold", px, z, 0.25, 1.92, 0.09, -0.39, -0.27, 0.028)
    for row in range(3):
        for pin in range(12):
            x = 47 + pin * 2.0
            z = 27.5 - row * 2.2
            board.panel("ceramic", x, z, 0.92, 1.05, 0.15, -1.42, -1.05, 0.055)
            board.hatch("trace", [(x, z + 0.45), (x, z + 1), (x + 0.86, z + 1.35)], 0.14, -1.41)
    board.label("LOGIC BOARD", 50, 43, -0.050, 2.5, "etch")
    board.label("RF SHIELD", 82.8, -3, -0.050, 2.5, "etch")

    speakers = parts["tablet-speakers"]
    for side in (-1, 1):
        for edge in (-1, 1):
            x, z = side * 91.5, edge * 59.5
            boundary = [(x - 14, z - 4), (x - 7, z - 10), (x + 15.6, z - 10),
                        (x + 22.2, z - 5), (x + 22.2, z + 7.5), (x + 16, z + 9.3),
                        (x - 10.4, z + 9.3), (x - 14, z + 5)]
            speakers.slab("cast", boundary, -2.54, 0.35, 0.60)
            speakers.panel("gasket", x + 3.3, z, 30.2, 15.2, 2.9, 0.30, 0.71, 0.13)
            speakers.panel("shield", x + 3.3, z, 23, 10.6, 2.1, 0.68, 0.89, 0.047)
            for slot in range(10):
                px = x - 4.1 + slot * 1.96
                speakers.hatch("inner", [(px, z - 3.8), (px, z + 3.8)], 0.62, 0.90)
            px = x + 21 if side < 0 else x - 15
            speakers.panel("flex", px, z - edge * 4, 6.8, 2.4, 0.65, -1.34, -0.48, 0.11)

    port = parts["charging-port"]
    port.slab("flex", [(37, -76), (65, -76), (69, -79), (69, -82), (36, -82), (31, -78),
                      (23, -78), (23, -73), (32, -73)], -1.82, -1.32, 0.09)
    port.panel("titanium", 49.1, -82.8, 11.3, 5.75, 1.49, -2.75, 0.76, 0.24)
    port.panel("gasket", 49.1, -83.3, 9.12, 2.87, 0.71, 0.68, 0.91, 0.06)
    for pin in range(14):
        px = 45.5 + pin * 0.55
        port.hatch("gold", [(px, -84.1), (px, -82.55)], 0.18, 0.92)

    camera = parts["rear-camera"]
    camera.panel("cast", 108.4, 73.7, 16.9, 13.1, 2.78, -2.24, 0.84, 0.25)
    camera.ring("titanium", circle(110.0, 73, 4.62), circle(110.0, 73, 3.67), 0.72, 1.53)
    camera.slab("lens", circle(110.0, 73, 3.57), 0.90, 1.47, 0.06)
    camera.slab("optic", circle(110.0, 73, 1.43), 1.43, 1.55, 0.037)
    camera.panel("flex", 101.6, 72.8, 7.2, 4.3, 0.82, -1.87, -1.27, 0.11)
    return parts


def parser():
    args = argparse.ArgumentParser()
    args.add_argument("--input", required=True, type=Path)
    args.add_argument("--output", required=True, type=Path)
    args.add_argument("--kind", choices=("phone", "tablet"), default="phone")
    args.add_argument("--blend", type=Path)
    return args.parse_args(sys.argv[sys.argv.index("--") + 1:])


def main():
    args = parser()
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.context.scene.unit_settings.system = "METRIC"
    bpy.ops.import_scene.gltf(filepath=str(args.input.resolve()))
    materials = {
        "graphite": material("Satin graphite", (0.084, 0.112, 0.137), 0.38, 0.62),
        "titanium": material("Bead blasted alloy", (0.3, 0.34, 0.41), 0.29, 0.79),
        "lens": material("Optical black", (0.021, 0.034, 0.053), 0.16, 0.43),
        "glass": material("Cover glass", (0.005, 0.011, 0.025), 0.2, 0.22),
        "ink": material("Black film", (0.028, 0.036, 0.042), 0.64),
        "gasket": material("Graphite elastomer", (0.017, 0.022, 0.027), 0.65),
        "inner": material("Inner stamping", (0.19, 0.232, 0.242), 0.42, 0.62),
        "pcb": material("Solder mask", (0.025, 0.15, 0.113), 0.44, 0.2),
        "shield": material("Stamped RF shield", (0.4, 0.46, 0.51), 0.39, 0.7),
        "dull-metal": material("Satin shield insert", (0.16, 0.21, 0.25), 0.49, 0.66),
        "trace": material("Board traces", (0.25, 0.37, 0.18), 0.48, 0.18),
        "gold": material("Gold plated contact", (0.71, 0.43, 0.11), 0.35, 0.68),
        "ceramic": material("Ceramic package", (0.46, 0.38, 0.25), 0.42),
        "foil": material("Battery foil seal", (0.49, 0.51, 0.57), 0.46, 0.64),
        "cell": material("Cell wrap", (0.12, 0.135, 0.151), 0.58, 0.24),
        "flex": material("Polyimide flex", (0.46, 0.16, 0.044), 0.42, 0.28),
        "cast": material("Molded module", (0.046, 0.058, 0.068), 0.56),
        "optic": material("Coated optic", (0.068, 0.12, 0.21), 0.12, 0.32),
        "etch": material("Label and etch", (0.62, 0.67, 0.65), 0.66),
    }
    root = group(f"{args.kind}-generic-v1")
    parts = (phone if args.kind == "phone" else tablet)(root, materials)
    for part in parts.values():
        part.finish()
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
