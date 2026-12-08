"""Build an editable detailed tablet assembly on the verified CutiePi engineering base.

Source board placement data, six CAM artwork layers and extra STEP occurrences are
prepared offline. No reference photographs are distributed as textures. Unavailable
package geometry is original, footprint-sized and explicitly documented as schematic.
"""
from collections import Counter
import argparse
import importlib.util
import json
import math
from pathlib import Path
import sys

import bpy
from mathutils import Vector

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "v3-components"))
import pcb_components as components

spec = importlib.util.spec_from_file_location("upgrade", HERE.parent / "upgrade-assemblies.py")
upgrade = importlib.util.module_from_spec(spec)
spec.loader.exec_module(upgrade)
mobile = upgrade.mobile


FINISHES = {
    **upgrade.FINISHES,
    "silver": ("Graphite structural alloy", (.11, .13, .15), .36, .65),
    "inner": ("Brushed dark display plate", (.095, .11, .125), .40, .61),
    "pcb": ("Black carrier solder mask", (.019, .025, .022), .46, .06),
    "mem": ("Compute module solder mask", (.037, .095, .057), .46, .08),
    "shield": ("Bead blasted EMI aluminum", (.43, .48, .51), .35, .71),
    "polymer": ("Carbon black engineering polymer", (.024, .027, .029), .48, .03),
    "ceramic": ("IC epoxy molding compound", (.018, .019, .018), .51, .03),
    "gold": ("Plated contacts", (.52, .35, .12), .28, .75),
    "trace": ("Copper test contacts", (.32, .16, .065), .4, .64),
    "label": ("Warm grey printed legends", (.66, .67, .61), .7, .02),
    "foil": ("Plated lithium foil seal", (.41, .42, .43), .31, .74),
    "wrap": ("Graphite battery laminate", (.023, .025, .028), .37, .08),
    "amber": ("Amber Kapton coverlay", (.56, .23, .07), .36, .19),
    "sand": ("Ceramic dielectric", (.25, .15, .09), .43, .02),
    "connector": ("Ivory LCP housing", (.49, .49, .41), .46, .02),
    "rubber": ("Dark compression foam", (.025, .03, .03), .88, 0),
    "flex": ("Flexible circuit coverlay", (.4, .16, .035), .45, .32),
    "optic": ("Coated lens glass", (.008, .018, .026), .065, .45),
    "blue": ("Optical anti-reflection edge", (.012, .045, .065), .12, .51),
    "glass": ("Off-state black panel glass", (.008, .012, .018), .15, .34),
}


class RearAssembly(mobile.Assembly):
    """Shape utilities measured from rear/up-facing PCB surface, still in mm."""
    def mesh(self, material_id, vertices, faces):
        super().mesh(material_id, [(x, z, -h) for x,z,h in vertices],
                     [tuple(reversed(f)) for f in faces])

    def label(self, value, x, z, h, size, material_id):
        curve = bpy.data.curves.new(value, "FONT")
        curve.body, curve.size = value, size/1000
        obj = bpy.data.objects.new(value, curve)
        bpy.context.collection.objects.link(obj)
        obj.parent = self.node
        obj.location = (x/1000, h/1000, z/1000)
        obj.rotation_euler = (math.pi/2, 0, math.pi)
        obj.data.materials.append(self.materials[material_id])


class Footprint(mobile.Assembly):
    """Accumulate original package geometry in a material batch at its SMT placement."""
    def __init__(self, target, row):
        self.target = target
        self.materials = target.materials
        a = math.radians(row["rotation"])
        self.x, self.z, self.c, self.s = row["x"], row["z"], math.cos(a), math.sin(a)

    def mesh(self, material_id, vertices, faces):
        self.target.mesh(material_id, [(self.x+self.c*x-self.s*z,
                                        self.z+self.s*x+self.c*z,h) for x,z,h in vertices], faces)


def board_material(name, texture):
    mat = mobile.material(name, (.025,.028,.024), .51,.08)
    tex = mat.node_tree.nodes.new("ShaderNodeTexImage")
    tex.image = bpy.data.images.load(str(texture.resolve()), check_existing=True)
    tex.image.pack()
    tex.interpolation = "Linear"
    shader = next(n for n in mat.node_tree.nodes if n.type == "BSDF_PRINCIPLED")
    mat.node_tree.links.new(tex.outputs["Color"], shader.inputs["Base Color"])
    return mat


def carrier_uv(work, materials):
    obj = bpy.data.objects["Carrier PCB pcb"]
    mesh = obj.data
    mesh.materials.clear()
    for mat in (materials["pcb"], board_material("CutiePi top fabricated artwork", work/"carrier-top.png"),
                board_material("CutiePi bottom fabricated artwork", work/"carrier-bottom.png")):
        mesh.materials.append(mat)
    uv = mesh.uv_layers.new(name="Manufacturing artwork registration")
    for poly in mesh.polygons:
        h = poly.center.y*1000
        poly.material_index = 1 if poly.normal.y>.95 and abs(h-.03)<.055 else 2 if poly.normal.y<-.95 and abs(h+1.17)<.055 else 0
        for i in poly.loop_indices:
            p = mesh.vertices[mesh.loops[i].vertex_index].co
            uv.data[i].uv = (min(1,max(0,(p.x*1000+101.47)/90)), min(1,max(0,(65.11-p.z*1000)/115)))


def chip(p, width, length, h=.65, ceramic=True):
    p.panel("sand" if ceramic else "ceramic",0,0,width*.72,length,.12,.08,h,.04)
    for x in (-width*.405,width*.405):
        p.panel("steel",x,0,width*.19,length,.08,.04,h+.02,.035)


def pin_ic(p, w, length, pins, pitch, h=.8, sides=2, span=.65):
    p.panel("ceramic",0,0,w,length,.16,.12,h,.07)
    p.slab("label", mobile.circle(-w*.34,-length*.36,min(w,length)*.065), h,h+.025)
    pins_side = pins // sides
    for s in (-1,1):
        for i in range(pins_side):
            z=(i-(pins_side-1)/2)*pitch
            # Gull-wing packages: bent lead body and exposed solder toe.
            p.panel("steel", s*(w/2+span*.32),z,span*.7,pitch*.51,.04,.15,.36,.025)
            p.panel("steel", s*(w/2+span*.70),z,span*.65,pitch*.61,.035,.025,.12,.025)
            if sides==4:
                p.panel("steel",z,s*(length/2+span*.32),pitch*.51,span*.7,.04,.025,.16,.025)


def fpc(p,n,pitch):
    w=n*pitch+2.7
    p.panel("connector",0,0,w,3.5,.26,.015,1.17,.10)
    p.panel("polymer",0,.6,w-.55,1.5,.13,.8,1.36,.07)
    p.panel("polymer",0,-1.49,w-1.15,.28,.06,.46,.95)
    for i in range(n):
        x=(i-(n-1)/2)*pitch
        p.panel("gold",x,-1.38,pitch*.48,.44,.025,.12,.50,.02)
        p.panel("steel",x,1.75,pitch*.45,.6,.025,.025,.13,.02)
    for x in (-w/2+.4,w/2-.4):
        p.panel("steel",x,0,.7,2.55,.1,.025,.24)


def socket(p,n,pitch):
    w=n*pitch+2.0
    p.ring("connector",mobile.rounded_rectangle(0,0,w,3.6,.28),
           mobile.rounded_rectangle(0,0,w-1,2.5,.18),.04,2.1)
    for i in range(n):
        x=(i-(n-1)/2)*pitch
        p.panel("gold",x,0,.28,2.2,.06,.1,1.25)


def populate(work, materials):
    board = RearAssembly("Exact V2.3 SMT placement; KiCad package meshes",bpy.data.objects["mainboard"],materials)
    # These connectors already exist in verified mechanical CAD and must not be duplicated.
    covered = {"J2","J13","J14","J16","J24","J25","J9","J23","J27","SW2"}
    counts=Counter()
    for r in json.loads((work/"placements.json").read_text()):
        ref, pkg, x, z, angle = (r[k] for k in ("ref","footprint","x","z","rotation"))
        if ref in covered:
            counts["existing CAD occurrences"] += 1
            continue
        if pkg=="TESTPOINT_20MIL":
            counts["CAM artwork testpoints"] += 1
            continue
        mapping={"R0402":("R0402",1),"C0402":("C0402",1),"C0603":("C0603",1),
                 "R0603":("R0603",1),"SL0603":("R0603",1),"SHC0402":("R0402",1),
                 "LED0603":("SMD_LED",1),"SOT50P160X90-3N":("SOT23",.56),
                 "QFN48_05MM_0707MMLTS":("QFN48",1),"SOT23_6B":("SOT23",1),"SOT23_5":("SOT23",1)}
        if pkg in mapping:
            package,scale=mapping[pkg]
            components.add_to_assembly(board,package,x,z,.03,angle,scale)
            counts["KiCad package placements"] += 1
            continue
        # For unavailable catalog packages, build accurate-sized original package outlines
        # and lead arrays rather than inventing their board locations or using flat cubes.
        p=Footprint(board,r)
        if pkg.startswith("C08"): chip(p,2,1.25,.8)
        elif pkg in ("C1206","1206"): chip(p,3.2,1.6,.85,pkg.startswith("C"))
        elif pkg=="C1210": chip(p,3.2,2.5,1.2)
        elif pkg=="R2512": chip(p,6.3,3.1,.7,False)
        elif pkg.endswith("SOD323") or pkg=="SOD323": chip(p,2.3,1.6,.75,False)
        elif pkg=="DO-214AC": chip(p,5.25,2.8,1.8,False)
        elif pkg=="TSOP6": pin_ic(p,1.6,2.9,6,.95,.9)
        elif pkg=="SOP16_1P27_HS8836A": pin_ic(p,3.9,10,16,1.27,1.45)
        elif pkg=="SOP10_20_120A": pin_ic(p,3.9,6.5,10,1.27,1.3)
        elif pkg.startswith("SOIC8"): pin_ic(p,3.9,4.9,8,1.27,1.15)
        elif pkg=="TSSOP20_0D65MM": pin_ic(p,4.4,6.5,20,.65,1.0)
        elif pkg=="QFN24_05MM_0404MML": pin_ic(p,4,4,24,.5,.7,4,.24)
        elif pkg=="QFN-30": pin_ic(p,5,5,28,.5,.7,4,.24)
        elif pkg=="LGA5_CAV_4P1X3P1MM":
            p.panel("steel",0,0,4.1,3.1,.25,.05,1.0,.10)
            p.slab("polymer",mobile.circle(0,0,.32),1,1.03)
        elif pkg=="XTAL_3225_25M_A":
            p.panel("ceramic",0,0,3.2,2.5,.12,.04,.35)
            p.panel("steel",0,0,3.12,2.4,.1,.35,.7,.08)
        elif pkg.startswith("CONFPC22"): fpc(p,22,.5)
        elif pkg.startswith("CONFPC31"): fpc(p,31,.3)
        elif pkg.startswith("CONFPC6"): fpc(p,6,.5)
        elif pkg.startswith("SH1_0_4"): socket(p,4,1)
        else:
            raise ValueError(f"Unhandled package {pkg} {ref}")
        counts["original footprint-size packages"] += 1
    board.finish()
    board.node["placementSource"]="CutiePi board V2.3 comp_xy.txt; pinned 1c5492733812fe1ae23d3b046f65bc3c73a0dd2f"
    board.node["placementCount"]=sum(counts.values())
    return dict(counts)


def cm4_details(materials):
    board=RearAssembly("CM4 supplementary passives and contacts, schematic",bpy.data.objects["mainboard"],materials)
    for x in (-79.2,-43.1):
        for i in range(27):
            z=-46.4+i*1.78
            components.add_to_assembly(board,"C0402" if i%3 else "R0402",x,z,2.73,90)
    for x in (-74.3,-47.7):
        for z in (-41.3,-27.1,-5.1,2.7):
            components.add_to_assembly(board,"R0603",x,z,2.73,0)
            board.hatch("trace",[(x,z),(x-1,z+1),(x-2,z+1)],.13,2.76)
    # The module itself is mechanical CAD rather than a matching manufacturing
    # PCB. Add original passives in documented clear regions, visibly distinct
    # from the precisely placed carrier-board packages.
    for cx,cz,sx,sz,cols,rows in ((-74.7,-34.5,.92,1.35,3,5),(-74.3,-9.5,.95,1.3,3,4),
                                   (-65.7,-45.1,1.05,1.45,4,3),(-61.5,-27.8,1.28,.85,5,2),
                                   (-49.9,-26.0,1.08,1.3,4,5),(-53.1,-3.35,1.1,1.35,3,3),
                                   (-73.8,1.4,1.1,1.32,4,2)):
        for i in range(cols):
            for j in range(rows):
                if (i+j)%4==3:continue
                x,z=cx+i*sx,cz+j*sz
                components.add_to_assembly(board,"C0402" if (i+2*j)%3 else "R0402",x,z,2.73,90 if i%2 else 0)
                board.hatch("trace",[(x,z),(x+.6,z-.4),(x+.85,z-.4)],.09,2.755)
    for x,z,size in ((-72.7,-39.4,1.8),(-53.9,-26.4,2.0),(-75,-12.2,1.65)):
        p=Footprint(board,{"x":x,"z":z,"rotation":0})
        p.panel("ceramic",0,0,size,size,.11,2.73,3.25,.07)
        for i in range(4):
            for s in (-1,1):
                p.panel("steel", s*(size/2+.06), (i-1.5)*.38,.27,.18,.045,2.73,2.85)
    for x,z in ((-78.4,-47.1),(-43.1,-47.1),(-78.4,3.3),(-43.1,3.3)):
        board.ring("gold",mobile.circle(x,z,1.6),mobile.circle(x,z,.83),2.72,2.78)
    board.label("CM4",-74,1.7,2.79,1.65,"label")
    board.finish()


def wire(parent, name, points, radius, material):
    curve=bpy.data.curves.new(name,"CURVE"); curve.dimensions="3D";curve.resolution_u=8
    curve.bevel_depth=radius/1000;curve.bevel_resolution=3
    sp=curve.splines.new("BEZIER");sp.bezier_points.add(len(points)-1)
    for node,(x,z,h) in zip(sp.bezier_points,points):
        node.co=(x/1000,h/1000,z/1000);node.handle_left_type="AUTO";node.handle_right_type="AUTO"
    obj=bpy.data.objects.new(name,curve);bpy.context.collection.objects.link(obj);obj.parent=parent
    curve.materials.append(material)


def improve_mechanics(materials):
    # Preserve verified enclosure, camera PCB, speaker and display geometry. Replace
    # only the old twelve-triangle box-shaped battery with a rounded laminate pouch.
    battery=bpy.data.objects["battery"]
    for old in list(battery.children_recursive):
        bpy.data.objects.remove(old,do_unlink=True)
    cell=RearAssembly("Rolled pouch seal, laminate wrap and folded tabs",battery,materials)
    cell.panel("foil",28,5.7,58.9,111.8,3.1,-1.17,3.63,.28)
    cell.panel("wrap",28,5.7,55.9,107.0,3.0,-.98,4.05,.4)
    for side in (-1,1):
        x=28+side*28.2
        cell.panel("foil",x,5.7,1.8,103,.65,-.7,3.63,.22)
        cell.panel("amber",x-side*.8,5.7,1.7,101,.55,3.62,3.82,.05)
    cell.panel("polymer",28,56.8,48,4.8,1.5,3.65,4.15,.12)
    cell.panel("amber",19,56.3,16,4.2,.6,4.17,4.23,.02)
    cell.label("LI-ION",42,32,4.20,4.2,"label")
    cell.label("RECHARGEABLE BATTERY",49,25,4.20,2.2,"label")
    cell.label("Do not puncture or disassemble",51,18.8,4.20,1.8,"label")
    cell.label("Service pack / structural illustration",50,13.5,4.20,1.5,"label")
    for x in (16.,25.,34.):
        cell.panel("amber",x,-43,5.5,10,.8,4.11,4.19,.04)
    cell.finish()
    for i,mat in enumerate(("inner","copper","polymer")):
        wire(battery,"Battery lead "+str(i), [(13+i*.8,61.5,2.5),(10+i*.8,63,2.5),(-4,62.0-i*.6,2.1),(-10.5,49-i*.5,1.1)],.32,materials[mat])

    camera=RearAssembly("Optics, black barrel, flex socket",bpy.data.objects["rear-camera"],materials)
    # The CAD window is an opaque proxy; replace with a true layered barrel and
    # glass aperture at the specified center and outer depth, not an opaque disk.
    window=bpy.data.objects.get("Lens window")
    if window:
        for obj in list(window.children_recursive):bpy.data.objects.remove(obj,do_unlink=True)
        bpy.data.objects.remove(window,do_unlink=True)
    for outer,inner,h0,h1,mat in ((5.68,4.63,5.32,8.40,"polymer"),(4.65,3.85,7.5,8.43,"steel"),(3.84,3.1,8.1,8.46,"polymer"),(3.12,2.6,8.23,8.48,"blue")):
        camera.ring(mat,mobile.circle(77.5,49.5,outer),mobile.circle(77.5,49.5,inner),h0,h1)
    camera.slab("optic",mobile.circle(77.5,49.5,2.63),8.12,8.38,.12)
    camera.slab("blue",mobile.circle(77.5,49.5,1.15),8.38,8.46,.055)
    camera.panel("ceramic",85,45,4,3,.5,3.2,4.0,.12)
    camera.panel("connector",79,38.9,11.6,2.2,.3,1.8,2.8,.07)
    for i in range(16):
        camera.panel("gold",74.9+i*.52,39.2,.27,1.1,.04,2.72,2.91)
    upgrade.ribbon(camera,[(79,38.9,2.8),(79,34,2.8),(74,30,2.1),(71,27,1.7)],6)
    camera.finish()

    speaker_parent=bpy.data.objects["tablet-speakers"]
    old_speaker=bpy.data.objects.get("Speaker diaphragm and connector")
    if old_speaker:
        for obj in list(old_speaker.children_recursive):bpy.data.objects.remove(obj,do_unlink=True)
        bpy.data.objects.remove(old_speaker,do_unlink=True)
    speaker=RearAssembly("Speaker terminal, gasket and acoustic surround",speaker_parent,materials)
    x,z=76.0,-39.4
    for w,h,r,mat,h0,h1 in ((21.4,9.5,4.6,"rubber",1.29,1.40),(19.4,7.9,3.85,"steel",1.22,1.29),(16.6,5.5,2.65,"polymer",1.17,1.22)):
        speaker.ring(mat,mobile.rounded_rectangle(x,z,w,h,r),mobile.rounded_rectangle(x,z,w-1.1,h-1.1,r-.4),h0,h1)
    for contact_x in (66.5,68.75):
        speaker.panel("gold",contact_x,-43.5,1.6,2.6,.26,2.11,2.25)
    # Exposed rear acoustic cover has a recessed surround and stamped grille.
    # The original cover has just 5 mm of internal height here. Keep the very
    # thin stamped surround inside that datum rather than penetrating the cover.
    for w,h,r,mat,h0,h1 in ((21.4,10.5,5.1,"steel",4.801,4.86),(19.2,9.0,4.4,"rubber",4.86,4.97),
                              (16.5,6.7,3.25,"polymer",4.95,4.99)):
        speaker.ring(mat,mobile.rounded_rectangle(x,z,w,h,r),mobile.rounded_rectangle(x,z,w-1.15,h-1.15,r-.45),h0,h1)
    speaker.panel("rubber",x,z,15.3,5.3,2.55,4.81,4.925,.04)
    for i in range(9):
        speaker.panel("steel",x-6.1+i*1.52,z,.22,4.2,.09,4.93,4.98,.015)
    speaker.finish()
    wire(speaker_parent,"Speaker lead black",[(67,-43,2.15),(62,-49,2.5),(60,-54,2.5),(4,-54,2.1),(-6,-49,2.0),(-10.5,-33,1.2)],.32,materials["polymer"])
    wire(speaker_parent,"Speaker lead copper",[(69,-43.8,2.15),(63,-50,2.5),(60,-55,2.5),(4,-55,2.1),(-7,-49,2.0),(-10.5,-34,1.2)],.28,materials["copper"])

    display=RearAssembly("Display rear EMI foil, tabs and seam",bpy.data.objects["display"],materials)
    # The real LCD rear substrate is at y=-2.37 mm (the v2 bbox's -.57 mm
    # protrusion is the flex connector). Put films on that face, not in mid-air.
    display.panel("inner",2,7,186,105,2.5,-2.366,-2.28,.02)
    display.panel("polymer",-12,7,149,90,2.2,-2.275,-2.20,.02)
    for x in (-88,92):
        display.panel("shield",x,7,4,99,1.1,-2.275,-2.20,.02)
    display.panel("amber",-48,11,21,8,1.2,-2.195,-2.13,.015)
    display.panel("amber",25,-30,32,6,1.2,-2.195,-2.13,.015)
    display.finish()


def render_scene(root, work):
    scene=bpy.context.scene
    scene.render.engine="BLENDER_EEVEE_NEXT"
    scene.render.resolution_percentage=100
    scene.render.resolution_x,scene.render.resolution_y=1350,950
    scene.render.image_settings.file_format="PNG"
    scene.world=bpy.data.worlds.new("Soft studio") if not scene.world else scene.world
    scene.world.use_nodes=True
    bg=next(n for n in scene.world.node_tree.nodes if n.type=="BACKGROUND")
    bg.inputs[0].default_value=(.22,.25,.28,1);bg.inputs[1].default_value=.30
    scene.view_settings.view_transform="AgX"
    scene.view_settings.look="AgX - Medium High Contrast"
    scene.render.film_transparent=False
    def aim(obj,point):obj.rotation_euler=(Vector(point)-obj.location).to_track_quat("-Z","Y").to_euler()
    for name,loc,power,size in (("Key",(-.16,.23,.28),3.5,.26),("Fill",(.23,.15,.09),1.15,.22),("Rim",(.06,-.20,.25),2.4,.20)):
        data=bpy.data.lights.new(name,"AREA");data.energy=power;data.shape="DISK";data.size=size
        light=bpy.data.objects.new(name,data);scene.collection.objects.link(light);light.location=loc;aim(light,(0,0,0))
    data=bpy.data.cameras.new("Studio camera");cam=bpy.data.objects.new("Studio camera",data);scene.collection.objects.link(cam);scene.camera=cam;data.type="ORTHO"
    def shot(name,loc,target,scale,width=1350,height=950,auto=False):
        cam.location=loc;aim(cam,target);data.ortho_scale=scale
        scene.render.resolution_x=width;scene.render.resolution_y=height
        if auto:
            bpy.context.view_layer.update()
            inverse=cam.matrix_world.inverted()
            points=[inverse@(obj.matrix_world@Vector(p)) for obj in root.children_recursive
                    if obj.type in ("MESH","CURVE","FONT") and not obj.hide_render for p in obj.bound_box]
            low=[min(p[i] for p in points) for i in range(2)];high=[max(p[i] for p in points) for i in range(2)]
            cam.location+=cam.rotation_euler.to_matrix()@Vector(((low[0]+high[0])/2,(low[1]+high[1])/2,0))
            data.ortho_scale=max(high[0]-low[0],(high[1]-low[1])*width/height)*1.13
        scene.render.filepath=str(work/name);bpy.ops.render.render(write_still=True)
    shot("assembled.png",(.20,-.45,.20),(0,0,0),.28)
    back=bpy.data.objects["back-cover"];display=bpy.data.objects["display"]
    back.hide_render=True;display.hide_render=True
    # hide_render is object-local; explicitly hide the full cover subtree.
    def hide(part,value):
        for o in [part,*part.children_recursive]:o.hide_render=value
    hide(back,True);hide(display,True)
    shot("internals.png",(.025,.46,.025),(0,0,0),.265)
    for o in root.children:
        if o.name!="mainboard":hide(o,True)
    shot("mainboard.png",(.01,.25,.07),(-.056,.006,.007),.151,1150,1450)
    for o in root.children:hide(o,False)
    offsets={"display":(-.02,-.16,.07),"chassis-middle":(-.015,-.075,.025),"mainboard":(0,0,0),
             "battery":(.015,.000,-.027),"rear-camera":(.036,.015,.027),"tablet-speakers":(.035,.03,-.035),
             "charging-port":(-.022,.02,-.032),"back-cover":(.02,.10,-.04)}
    for o in root.children:o.location+=Vector(offsets[o.name])
    shot("exploded.png",(.26,.35,.37),(0,-.01,.02),.53,1536,1100,auto=True)
    for o in root.children:o.location-=Vector(offsets[o.name])
    bpy.context.view_layer.update()


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work",type=Path,required=True)
    parser.add_argument("--render",action="store_true")
    args=parser.parse_args(sys.argv[sys.argv.index("--")+1:]);work=args.work.resolve()
    root=bpy.data.objects["tablet-generic-v2"];root.name="tablet-generic-v3"
    materials={key:mobile.material(*finish) for key,finish in FINISHES.items()}
    # Retain all original engineered solids; retune their physical finishes by source role.
    for obj in root.children_recursive:
        if obj.type!="MESH":continue
        for i,mat in enumerate(obj.data.materials):
            if not mat:continue
            matches=[key for key,finish in upgrade.FINISHES.items() if mat.name.startswith(finish[0])]
            if matches:obj.data.materials[i]=materials[matches[0]]
    old=bpy.data.objects.get("Carrier board mounted components and plated pads")
    if old:
        for child in list(old.children_recursive):bpy.data.objects.remove(child,do_unlink=True)
        bpy.data.objects.remove(old,do_unlink=True)
    upgrade.apply_cad(json.loads((work/"extra-cad.json").read_text()),materials)
    carrier_uv(work,materials)
    for obj_name,key in (("Compute module PCB mem","mem"),("Rear camera board pcb","pcb")):
        obj=bpy.data.objects[obj_name]
        obj.data.materials.clear();obj.data.materials.append(materials[key])
        if obj_name=="Rear camera board pcb":
            obj.data.materials.append(materials["polymer"])
            for face in obj.data.polygons:
                if face.center.y>.0021:face.material_index=1
    # The genuine CutiePi USB-C connector is soldered directly to carrier PCB;
    # remove v2's fictional separate service board while keeping selectable ID.
    service=bpy.data.objects.get("USB-C service carrier and interconnect")
    if service:
        for child in list(service.children_recursive):bpy.data.objects.remove(child,do_unlink=True)
        bpy.data.objects.remove(service,do_unlink=True)
    counts=populate(work,materials)
    cm4_details(materials)
    improve_mechanics(materials)
    # The existing CAD import carries redundant UV layers on geometry-only
    # surfaces. Only the two fabrication artwork surfaces need TEXCOORD_0.
    for obj in root.children_recursive:
        if obj.type=="MESH" and obj.name!="Carrier PCB pcb":
            for uv in list(obj.data.uv_layers):obj.data.uv_layers.remove(uv)
    root["source"]="Penk Chen, CutiePi enclosure CAD; Zhang Hogan/Raspberry Pi modified BSD carrier board CAM and placement data; KiCad 9.0.0 library packages; original detail meshes"
    root["license"]="https://creativecommons.org/licenses/by-sa/4.0/"
    root["boardSource"]="https://github.com/cutiepi-io/cutiepi-board/tree/1c5492733812fe1ae23d3b046f65bc3c73a0dd2f"
    root["boardLicense"]=(work/"cutiepi-board-LICENSE.txt").read_text(encoding="utf-8")
    root["packageLicense"]="https://www.kicad.org/libraries/license/"
    root["revision"]="generic-v3"
    root["sourceType"]="Generic repair structure; true CutiePi carrier coordinates, schematic CM4 passives, battery laminate/cable/optical detail"
    bpy.context.view_layer.update()
    report={"placementCounts":counts,"children":[p.name for p in root.children],
            "meshObjects":sum(o.type=="MESH" for o in root.children_recursive),
            "meshFaces":sum(len(o.data.polygons) for o in root.children_recursive if o.type=="MESH")}
    (work/"build-report.json").write_text(json.dumps(report,indent=2));print(json.dumps(report),flush=True)
    bpy.ops.wm.save_as_mainfile(filepath=str(work/"tablet-generic-v3.blend"))
    bpy.ops.export_scene.gltf(filepath=str(work/"tablet-uncompressed.glb"),export_format="GLB",export_extras=True,
                              export_texcoords=True,export_cameras=False,export_lights=False)
    if args.render:render_scene(root,work)


if __name__=="__main__":main()
