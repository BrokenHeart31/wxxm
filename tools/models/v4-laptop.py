"""Laptop RC1 v4. Augment the verified v3 CAD assembly; no proprietary commercial meshes.
Input remains immutable. KiCad packages are real library meshes; layout is an original
illustrative functional population, NOT a manufacturer schematic, BOM or routed PCB.
Blender 4.5 CLI; output local candidate for independent QA.
"""
from __future__ import annotations
import argparse
import importlib.util
import json
import math
import random
import sys
from collections import Counter
from pathlib import Path

import bpy
import bmesh
from mathutils import Vector
from mathutils.bvhtree import BVHTree

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("v3_laptop", HERE / "v3-laptop.py")
v3 = importlib.util.module_from_spec(spec)
spec.loader.exec_module(v3)
R = random.Random(1207)


def tree_for(objects):
    verts, polygons = [], []
    for obj in objects:
        if obj.type != "MESH": continue
        shift = len(verts)
        verts.extend(tuple(obj.matrix_world @ v.co * 1000) for v in obj.data.vertices)
        polygons.extend(tuple(shift + i for i in poly.vertices) for poly in obj.data.polygons)
    return BVHTree.FromPolygons(verts, polygons, all_triangles=False)


def set_pbr(name, color, metal, roughness):
    m = bpy.data.materials.get(name)
    if m is None: return
    p = next(n for n in m.node_tree.nodes if n.type == "BSDF_PRINCIPLED")
    p.inputs["Base Color"].default_value = (*color, 1)
    p.inputs["Metallic"].default_value = metal
    p.inputs["Roughness"].default_value = roughness
    m.diffuse_color = (*color, 1)


def finishes():
    m = v3.create_finishes()
    m["pcb_ink"] = v3.material("Muted solder-mask registration print", (.22,.25,.21), .7)
    m["edge_dark"] = v3.material("Dark laminate / shield seams", (.011,.012,.013), .55)
    m["stainless"] = v3.material("Satin formed stainless steel", (.24,.26,.28), .40,.80)
    m["polyimide"] = v3.material("Translucent amber polyimide insulation", (.13,.071,.017), .46,.18)
    m["graphite"] = v3.material("Graphite thermal insulating film", (.012,.014,.017), .73,.08)
    m["cell_print"] = v3.material("Battery fine safety print", (.27,.29,.29), .70)
    for mat, color, metal, rough in [
        ("Graphite FR4 solder mask",(.005,.012,.009),.02,.51),
        ("Traces below solder mask",(.022,.048,.025),.04,.52),
        ("Trace lacquer",(.019,.040,.024),.06,.55),
        ("PCB white silk screen",(.31,.35,.32),.0,.72),
        ("Nickel shields",(.26,.27,.28),.80,.43),
        ("Nickel shields.001",(.23,.25,.27),.80,.46),
        ("Battery foil",(.12,.13,.14),.65,.48),
        ("Dark battery PET insulation",(.013,.015,.018),.10,.55),
        ("Battery label white synthetic stock",(.24,.26,.26),.0,.64),
        ("Cast frame",(.10,.11,.12),.67,.50),
        ("Copper heat pipe.001",(.44,.16,.055),.81,.31),
        ("Copper coldplate brushed",(.44,.16,.055),.81,.33),
        ("ENIG plated terminals",(.38,.24,.062),.82,.38),
        ("Edge contacts",(.40,.25,.073),.82,.36),
        ("KiCad IC-BODY-EPOXY-04",(.024,.025,.026),.02,.50),
        ("KiCad CAP-CERAMIC-06",(.25,.17,.10),.02,.62),
        ("KiCad PIN-01",(.43,.45,.45),.71,.33),
    ]: set_pbr(mat,color,metal,rough)
    return m


def population(m, packages):
    """Use rays on actual v3 board and population; no objects on voids or old packages."""
    board = bpy.data.objects["laptop-mainboard pcb"]
    children = [o for o in bpy.data.objects["laptop-mainboard"].children_recursive if o.type=="MESH" and o!=board]
    base, objects = tree_for([board]), tree_for(children)
    z=4.40
    keepouts = []
    count = Counter()
    by_cluster = {}
    placement_log = []
    a = v3.assembly("laptop-mainboard","RC1 board assembly – KiCad functional circuit banks",m)
    # Package geometry remains separate by source finish, retaining all actual leads.
    def surface(x,d):
        p=base.ray_cast(Vector((x,-d,20)),Vector((0,0,-1)),19)[0]
        return p is not None and abs(p.z-z)<.08
    def free(x,d,w,h,margin=.24):
        wx, hy=w/2+margin,h/2+margin
        for xx in (-wx,0,wx):
            for yy in (-hy,0,hy):
                px,pd=x+xx,d+yy
                if not surface(px,pd):return False
                p=objects.ray_cast(Vector((px,-pd,20)),Vector((0,0,-1)),16)[0]
                # Fine existing routing / silk can run under a component, not hardware.
                if p is not None and p.z>z+.13:return False
        return not any(abs(x-u)<wx+uw and abs(d-v)<hy+vh for u,v,uw,vh in keepouts)
    def place(name,x,d,rot,cluster):
        b=packages.package_bounds(name)
        w,h=b[0][1]-b[0][0],b[1][1]-b[1][0]
        if rot%180==90:w,h=h,w
        if not free(x,d,w,h):return False
        packages.add_to_assembly(a,name,x,d,z+.04,rot,1)
        keepouts.append((x,d,w/2+.25,h/2+.25))
        count[name]+=1
        by_cluster[cluster]=by_cluster.get(cluster,0)+1
        placement_log.append({"package":name,"xMm":round(x,3),"depthMm":round(d,3),"rotation":rot,"functionalArea":cluster})
        return True
    # The zones deliberately follow the existing heat/power/I/O locations, not a generic lattice.
    zones=[
        ("left IO / ESD",-105,-65,38,40),
        ("left regulator and fan drive",-59,-72,42,30),
        ("main DC rails",-12,-44,64,24),
        ("DDR termination",-16,-25,64,16),
        ("right controller / radio",57,-66,35,44),
        ("right IO / ESD",105,-62,38,44),
        ("auxiliary charging",-74,-35,45,25),
        ("right lower logic",76,-30,40,19),
    ]
    # Main active packages, then grouped decoupling and nearby passive networks.
    for cluster,xc,dc,w,h in zones:
        active=[]
        for pkg,goal in [("QFN32",2),("SOT23",4),("INDUCTOR",1)]:
            made=0
            for _ in range(80):
                if made==goal:break
                x=round(xc+R.uniform(-w*.43,w*.43),2);d=round(dc+R.uniform(-h*.43,h*.43),2)
                if place(pkg,x,d,R.choice((0,90,180,270)),cluster):
                    active.append((x,d));made+=1
        for x,d in active:
            for side in (-1,1):
                for i in range(6):
                    place("C0402" if i%3 else "R0402",x+(i-2.5)*1.26,d+side*3.8,90,cluster)
        for bank in range(11):
            x=xc+R.uniform(-w*.43,w*.43);d=dc+R.uniform(-h*.43,h*.43)
            rot=R.choice((0,90))
            for i in range(R.randint(3,6)):
                ex=(i-2.5)*1.84
                place(R.choice(("C0603","R0603","C0402","R0402")),x+(ex if rot==0 else 0),d+(ex if rot else 0),rot,cluster)
    v3.finish(a)
    # Add small vias and registration strokes only on confirmed free board surface.
    a=v3.assembly("laptop-mainboard","RC1 solder mask registration, test pads and return vias",m)
    vias=0;tracks=0
    for cluster,xc,dc,w,h in zones:
        for _ in range(30):
            x=xc+R.uniform(-w*.48,w*.48);d=dc+R.uniform(-h*.48,h*.48)
            if free(x,d,.48,.48,.10):
                v3.plated(a,x,d,4.415,.22);vias+=1
        for _ in range(12):
            x=xc+R.uniform(-w*.47,w*.47);d=dc+R.uniform(-h*.47,h*.47)
            sign=R.choice((-1,1))
            pts=[(x,d),(x+sign*1.3,d),(x+sign*2.6,d-1.3),(x+sign*4.5,d-1.3)]
            if all(free(px,pd,.22,.22,.05) for px,pd in pts):
                a.hatch("trace",pts,.14,4.413);tracks+=1
    v3.finish(a)
    return {"newKicadPlacements":sum(count.values()),"packageCounts":dict(count),"functionalAreas":by_cluster,"placements":placement_log,"newTestVias":vias,"newShortTraces":tracks}


def shield_detail(m):
    a=v3.assembly("laptop-mainboard","RC1 formed RF shield lips and solder seams",m)
    shields=[(-79,-48,19,11),(-48,-57,12,13),(49,-53,17,15),(78,-66,16,18),(102,-47,11,20),(78,-33,15,9)]
    for x,d,w,h in shields:
        # Existing plate remains. Perimeter tack tabs, dark fold seam and shoulder on its surface.
        for side in (-1,1):
            v3.rect(a,"edge_dark",x,d+side*(h/2-.42),w-.85,.16,5.62,.045,.035)
            v3.rect(a,"stainless",x+side*(w/2-.42),d,.43,h-1.25,5.61,.14,.13)
            for i in range(3):
                v3.rect(a,"stainless",x+(i-1)*(w*.28),d+side*(h/2+.20),.82,.78,4.46,.11,.12)
                v3.rect(a,"gold",x+(i-1)*(w*.28),d+side*(h/2+.58),.95,.30,4.43,.06,.06)
        v3.rect(a,"stainless",x,d+h*.23,w*.62,.49,5.70,.065,.09)
    v3.finish(a)


def capsule(center,w,h,steps=12):
    # Rounded rectangle in depth/height plane, terminals have open cross-section.
    d,z=center;r=h/2;dx=w/2-r
    return [(d+sgn*dx+r*math.cos(t),z+r*math.sin(t)) for sgn,t0 in ((1,-math.pi/2),(-1,math.pi/2)) for i in range(steps+1) for t in (t0+math.pi*i/steps,)]


def io_detail(m):
    # Retain licensed CAD module shells; remove v3 floating upward-facing daughterboard.
    parent=bpy.data.objects["io-ports"]
    for child in list(parent.children):
        if child.name.startswith("Port module housings"):
            for obj in list(child.children_recursive):bpy.data.objects.remove(obj,do_unlink=True)
            bpy.data.objects.remove(child,do_unlink=True)
    shell=bpy.data.objects["io-ports steel"]
    tree=tree_for([shell])
    a=v3.assembly("io-ports","RC1 seated port interfaces / card lid retention",m)
    apertures=[]
    for side,d in ((-1,-32),(-1,-73),(1,-32),(1,-73)):
        # Probe the actual licensed shell in depth-height before modeling a receptacle.
        # If the CAD exterior is uncut, preserve blank module; do not fake an opening.
        def clear(dd,z):
            p=tree.ray_cast(Vector((side*155,-dd,z)),Vector((-side,0,0)),8.5)[0]
            return p is None
        openings=[off for off in (-.8,0,.8) if all(clear(d+off+i,6.35) for i in (-3.5,0,3.5))]
        if openings:
            d=d+min(openings,key=abs)
            outer=capsule((d,6.35),8.2,2.75)
            inner=capsule((d,6.35),7.45,2.05)
            n=len(outer);face_x=side*147.8;back_x=side*143.15
            vs=[(x,dd,z) for x in (face_x,back_x) for loop in (outer,inner) for dd,z in loop]
            fs=[]
            for i in range(n):
                j=(i+1)%n
                fs.extend([(i,j,n+j,n+i),(2*n+i,3*n+i,3*n+j,2*n+j),(i,2*n+i,2*n+j,j),(n+i,n+j,3*n+j,3*n+i)])
            a.mesh("stainless",vs,fs)
            # Recessed polymer tongue bridges a real air cavity, with exposed edge contacts.
            v3.rect(a,"mask",side*145.05,d,3.55,6.4,6.06,.56,.18)
            for i in range(12):
                v3.rect(a,"gold",side*145.6,d+(i-5.5)*.49,1.8,.24,6.63,.035,.03)
            v3.rect(a,"mask",side*142.95,d,1.15,7.7,5.04,2.6,.28)
        apertures.append({"side":side,"depth":d,"existingCadAperture":bool(openings)})
        # Removable expansion-card lid with folded edge, stamped seam, recessed fasteners.
        x=side*136.3
        v3.rect(a,"stainless",x,d,18.2,16.2,9.61,.23,.65)
        v3.rect(a,"graphite",x-side*.4,d,15.8,13.7,9.84,.12,.75)
        for dd in (-5.7,5.7):
            v3.screw(a,x+side*6.3,d+dd,9.98,.65)
        for j in range(6):
            v3.rect(a,"gold",x-side*7.75,d+(j-2.5)*1.0,1.65,.52,9.91,.07,.04)
        v3.text(a,"I/O" if openings else "COVER",x-3.25,d+1.1,9.98,1.12,"pcb_ink")
    v3.finish(a)
    return apertures


def mechanical(m):
    a=v3.assembly("chassis-bottom","RC1 screw seats and stamped board retention clips",m)
    for x,d in ((-120,-88),(-75,-88),(-118,-29),(-53,-27),(46,-30),(114,-29),(120,-88),(66,-88)):
        v3.laptop.annular(a,"stainless",(x,d),.92,2.15,2.06,3.04)
        v3.laptop.annular(a,"edge_dark",(x,d),.82,1.18,3.04,3.10)
    # Cable routing clips at side margin, folded raised bridge over a routed cable path.
    for side in (-1,1):
        x=side*119.3
        for d in (9,34,53):
            v3.rect(a,"stainless",x-2.3,d,2.3,2.6,2.65,.44,.28)
            v3.rect(a,"stainless",x+2.3,d,2.3,2.6,2.65,.44,.28)
            v3.rect(a,"stainless",x,d,5.2,2.2,3.52,.38,.30)
            for xx in (-1.65,1.65):v3.rect(a,"stainless",x+xx,d,.65,2.2,3.03,.50,.09)
    v3.finish(a)
    a=v3.assembly("heatsink","RC1 heat-exchanger seams, clamps and thermal isolators",m)
    # Keep the actual separate fin stacks, add thin endplates and patterned solder joints.
    for side in (-1,1):
        for d in (-91.8,-100.1):
            v3.rect(a,"stainless",side*87,d,40.1,.34,8.93,.31,.12)
        for x in (side*69,side*105):
            v3.rect(a,"graphite",x,-96,1.2,7.8,9.2,.14,.10)
        for i in range(12):
            x=side*(69+i*3.18)
            v3.rect(a,"copper",x,-95.6,.83,1.8,9.20,.14,.19)
    for x in (-24,15):
        for d in (-84,-59):
            v3.laptop.annular(a,"stainless",(x,d),1.12,2.0,7.23,7.43)
            v3.laptop.annular(a,"graphite",(x,d),1.75,2.14,7.20,7.24)
    v3.finish(a)
    a=v3.assembly("laptop-battery","RC1 battery pouch seams and reinforced service terminal",m)
    for x in (-78.6,0,78.6):
        for s in (-1,1):
            v3.rect(a,"edge_dark",x+s*34.9,64.2,.37,67.6,9.825,.08,.04)
            v3.rect(a,"polyimide",x,64.2+s*32.7,69.7,.82,9.83,.075,.08)
        # Heat-sealed laminated pouch ribs remain local thin details.
        for idx in range(10):
            v3.rect(a,"polyimide",x-32+idx*7.1,29.5,2.2,.75,9.99,.045,.07)
        for i in range(3):
            v3.text(a,("Li-ion pouch","SERVICE DIAGRAM","Recycle electronics")[i],x-28,83.7+i*2.65,9.962,1.22,"cell_print")
    for x in (-5.2,13.2):
        v3.rect(a,"stainless",x,4.3,4.1,4.6,7.12,.28,.6)
        v3.screw(a,x,4.3,7.41,.81)
    v3.finish(a)


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("input",type=Path);p.add_argument("out",type=Path)
    p.add_argument("--no-render",action="store_true")
    p.add_argument("--render-only",action="store_true")
    args=p.parse_args(sys.argv[sys.argv.index("--")+1:])
    out=args.out.resolve();out.mkdir(parents=True,exist_ok=True)
    bpy.ops.wm.open_mainfile(filepath=str(args.input.resolve()))
    if args.render_only:
        v3.studio_render(out,bpy.data.objects["laptop-generic-v4"]);return
    root=bpy.data.objects["laptop-generic-v3"]
    before=v3.assembly_stats(root);m=finishes()
    packages=v3.load_packages()
    assert packages is not None and packages.packages()
    data=population(m,packages)
    shield_detail(m)
    data["ioCadApertures"]=io_detail(m)
    mechanical(m)
    root.name="laptop-generic-v4";root["productionRevision"]="laptop-generic-v4"
    root["description"]="Generic illustrative repair assembly; original Framework licensed CAD and KiCad component library; original board populations are not manufacturer circuit designs."
    root["visualPCB"]="Original generic functional layout populated with real KiCad library packages; not an actual schematic or netlist."
    bpy.context.view_layer.update()
    after=v3.assembly_stats(root)
    assert set(x["id"] for x in before)==set(x["id"] for x in after)==set(v3.laptop.PARTS)
    data["before"]=before;data["after"]=after
    (out/"production-evidence.json").write_text(json.dumps(data,indent=2),encoding="utf-8")
    bpy.ops.wm.save_as_mainfile(filepath=str(out/"laptop-generic-v4.blend"))
    bpy.ops.export_scene.gltf(filepath=str(out/"laptop-generic-v4-full.glb"),export_format="GLB",export_yup=True,export_extras=True,export_texcoords=False,export_cameras=False,export_lights=False)
    print("LAPTOP_RC1", {k:v for k,v in data.items() if k not in ("placements","before","after")})
    if not args.no_render:v3.studio_render(out,root)

if __name__=="__main__":main()
