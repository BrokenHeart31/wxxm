"""Tessellate the pinned Framework Laptop 13 CC BY STEP assets with Open CASCADE."""

import argparse
import hashlib
import json
import math
from pathlib import Path

from OCP.Bnd import Bnd_Box
from OCP.BRep import BRep_Tool
from OCP.BRepBndLib import BRepBndLib
from OCP.BRepMesh import BRepMesh_IncrementalMesh
from OCP.IFSelect import IFSelect_RetDone
from OCP.STEPCAFControl import STEPCAFControl_Reader
from OCP.TCollection import TCollection_ExtendedString
from OCP.TDataStd import TDataStd_Name
from OCP.TDF import TDF_Label
from OCP.collections import Sequence_TDF_Label
from OCP.TDocStd import TDocStd_Document
from OCP.TopAbs import TopAbs_FACE, TopAbs_REVERSED
from OCP.TopExp import TopExp_Explorer
from OCP.TopLoc import TopLoc_Location
from OCP.TopoDS import TopoDS
from OCP.XCAFDoc import XCAFDoc_DocumentTool, XCAFDoc_ShapeTool

CHASSIS_SHA = "19778e9a7c8f229451922b42717647c7cf9f4a7ef05a09a36c368d4480127f31"
BATTERY_SHA = "1c8ae3b3026c64a1473c2c2662f0746a3734c47cd318c80a08695ccbb065f1c9"


def load_step(path, expected):
    actual = hashlib.file_digest(path.open("rb"), "sha256").hexdigest()
    if actual != expected:
        raise ValueError(f"Unexpected STEP checksum {actual} for {path}")
    document = TDocStd_Document(TCollection_ExtendedString("Framework XCAF"))
    reader = STEPCAFControl_Reader()
    reader.SetNameMode(True)
    if reader.ReadFile(str(path.resolve())) != IFSelect_RetDone or not reader.Transfer(document):
        raise ValueError(f"STEP import failed: {path}")
    return document


def label_name(label):
    attr = TDataStd_Name()
    if label.FindAttribute(TDataStd_Name.GetID_s(), attr):
        return attr.Get().ToExtString()
    return ""


def occurrences(document):
    tool = XCAFDoc_DocumentTool.ShapeTool_s(document.Main())
    roots = Sequence_TDF_Label()
    tool.GetFreeShapes(roots)

    def collect(instance, placement, ancestors):
        label = TDF_Label()
        placement *= XCAFDoc_ShapeTool.GetLocation_s(instance)
        if not XCAFDoc_ShapeTool.GetReferredShape_s(instance, label):
            label = instance
        path = (*ancestors, label_name(label))
        children = Sequence_TDF_Label()
        XCAFDoc_ShapeTool.GetComponents_s(label, children)
        if children.IsEmpty():
            original = XCAFDoc_ShapeTool.GetShape_s(label)
            if not original.IsNull():
                yield path, original.Located(placement)
        else:
            for i in range(1, children.Length() + 1):
                yield from collect(children.Value(i), placement, path)

    for i in range(1, roots.Length() + 1):
        yield from collect(roots.Value(i), TopLoc_Location(), ())


def bounds(shape):
    box = Bnd_Box()
    BRepBndLib.Add_s(shape, box)
    lo, hi = box.CornerMin(), box.CornerMax()
    return lo.X(), lo.Y(), lo.Z(), hi.X(), hi.Y(), hi.Z()


def tessellate(shape, transform, deflection):
    BRepMesh_IncrementalMesh(shape, deflection, False, 0.38, True)
    vertices, faces = [], []
    explorer = TopExp_Explorer(shape, TopAbs_FACE)
    while explorer.More():
        face = TopoDS.Face(explorer.Current())
        place = TopLoc_Location()
        mesh = BRep_Tool.Triangulation_s(face, place)
        if mesh is not None:
            position = place.Transformation()
            start = len(vertices) - 1
            for i in range(1, mesh.NbNodes() + 1):
                point = mesh.Node(i).Transformed(position)
                vertices.append(tuple(round(value, 4) for value in transform(point.X(), point.Y(), point.Z())))
            for i in range(1, mesh.NbTriangles() + 1):
                triangle = mesh.Triangle(i)
                a, b, c = (triangle.Value(index) for index in (1, 2, 3))
                if face.Orientation() == TopAbs_REVERSED:
                    b, c = c, b
                faces.append((start + a, start + b, start + c))
        explorer.Next()
    return vertices, faces


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("chassis", type=Path)
    parser.add_argument("battery", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--inspect", action="store_true")
    return parser.parse_args()


def base_coordinates(x, y, z):
    return x, z - 114.5, y + 13.4


def display_coordinates(x, y, z):
    # Tilt the display backwards 14 degrees around the hinge axis.
    angle = math.radians(14)
    return x, -114.5 - y * math.cos(angle) - z * math.sin(angle), 13.4 + z * math.cos(angle) - y * math.sin(angle)


def identify_chassis(names):
    name = names[-1]
    if any("NB_ID_LCD_ASM" in item for item in names):
        if "COVER_LOGO" in name:
            return None
        if "CAM_LENS" in name:
            return "webcam", "optic", display_coordinates
        if any(item in name for item in ("MIC_SWITCH", "MIC_BRK", "CAM_SWITCH", "CAM_BRK", "ALS_LENS", "BEZEL_LED")):
            return "webcam", "bezel", display_coordinates
        material = "glass" if name.endswith("BEZEL_1_1") else "bezel"
        if any(item in name for item in ("COVER_A", "HINGE_PLATE")):
            material = "silver"
        return "laptop-display", material, display_coordinates
    if "KEYBOARD_ANSI" in name:
        return "keyboard", "key", base_coordinates
    if "C_COVER_REFER" in name:
        if name.endswith("_3"):
            return "trackpad", "touch", base_coordinates
        if name.endswith("_4"):
            return "power-button", "steel", base_coordinates
        return "keyboard", "silver", base_coordinates
    if "D_COVER_REFER" in name or name.endswith("ID_FRAME_1"):
        return "chassis-bottom", "silver" if name.endswith("REFER_2") else "inner", base_coordinates
    if any(item in name for item in ("USBA_CARD", "USBC_CARD", "HDMI_CARD", "SD_CARD", "CARD_LED_LENS")):
        return "io-ports", "steel", base_coordinates
    return None


def identify_battery(names):
    name = names[-1]
    if name in {"E01", "E03", "TAPE", "PCB"} or any("20201111_ASM" in value for value in names):
        # Leave the opaque release films off the visual assembly so the cells are discernible.
        return None
    material = "foil" if name == "CELL" else "polymer"
    if any("20210309_ASM" in value for value in names):
        material = "mem"
    if "SCREW" in name:
        material = "steel"
    return "laptop-battery", material, base_coordinates


def main():
    args = parse_args()
    exported = []
    for path, sha, identify in ((args.chassis, CHASSIS_SHA, identify_chassis),
                                (args.battery, BATTERY_SHA, identify_battery)):
        document = load_step(path, sha)
        for names, shape in occurrences(document):
            if args.inspect:
                print(" / ".join(names), [round(value, 2) for value in bounds(shape)], flush=True)
                continue
            selection = identify(names)
            if selection is None:
                continue
            part, surface, transform = selection
            points, triangles = tessellate(shape, transform, .33 if part == "keyboard" else .27)
            if not triangles:
                raise ValueError(f"STEP tessellation has no triangles for {names[-1]}")
            exported.append({"source": names[-1], "part": part, "material": surface,
                             "vertices": points, "faces": triangles})
        print(f"Inspected {path.name}", flush=True)
    if not args.inspect:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(exported, separators=(",", ":")), encoding="utf-8")
        print(f"Tessellated {len(exported)} CAD modules to {args.output}", flush=True)


if __name__ == "__main__":
    main()
