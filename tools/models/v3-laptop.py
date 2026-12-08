"""Laptop v3: augment the approved Framework-derived v2 CAD assembly with service-scale details.

All dimensions in millimetres; existing root and 15 component pivots retained.
Run with Blender 4.5, "-- input.blend output-directory".
"""
import argparse
import importlib.util
import json
import math
import sys
from pathlib import Path

import bpy
from mathutils import Vector

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("assembly_upgrade", HERE / "upgrade-assemblies.py")
upgrade = importlib.util.module_from_spec(spec)
spec.loader.exec_module(upgrade)
laptop = upgrade.laptop
mobile = laptop.mobile
pi = math.pi

def material(name, color, roughness, metal=0):
    existing = bpy.data.materials.get(name)
    return existing or mobile.material(name, color, roughness, metal)

def create_finishes():
    m = {key: material(*values) for key, values in upgrade.FINISHES.items()}
    m.update({
        "mask_dark": material("Graphite FR4 solder mask", (.006,.018,.012), .62,.00),
        "substrate": material("Exposed FR4 edge", (.22,.16,.073), .64),
        "trace": material("Traces below solder mask", (.075,.135,.073), .46,.18),
        "gold": material("ENIG plated terminals", (.56,.38,.125), .30,.79),
        "solder": material("Silver solder fillets", (.44,.49,.51), .30,.76),
        "cream": material("MLCC ceramic", (.44,.34,.22), .62),
        "die": material("Silicon package", (.045,.045,.047), .40),
        "ink": material("PCB white silk screen", (.53,.61,.58), .65),
        "mask": material("Matte insulation black", (.018,.021,.025), .63),
        "flex": material("Amber flex substrate", (.48,.19,.045), .40,.23),
        "cellwrap": material("Dark battery PET insulation", (.038,.046,.056), .47,.1),
        "paper": material("Battery label white synthetic stock", (.68,.72,.74), .63),
        "copper": material("Copper coldplate brushed", (.62,.25,.088), .29,.77),
        "red": material("Red insulated wire", (.42,.025,.018), .49),
        "blue": material("Blue insulated wire", (.025,.10,.26), .44),
        "white": material("White insulated wire", (.65,.67,.68), .48),
    })
    return m

def assembly(parent, name, materials):
    return upgrade.finish_assembly(bpy.data.objects[parent], name, materials, flat=True)

def rect(a,key,x,d,w,h,z,t,r=.15):
    r=min(r,w/3,h/3)
    outline=[(x-w/2+r,d-h/2),(x+w/2-r,d-h/2),(x+w/2,d-h/2+r),(x+w/2,d+h/2-r),(x+w/2-r,d+h/2),(x-w/2+r,d+h/2),(x-w/2,d+h/2-r),(x-w/2,d-h/2+r)]
    a.slab(key,outline,z,z+t,min(t*.18,.04))

def text(a,value,x,d,z,size,key="ink"):
    a.label(value,x,d,z,size,key)

def finish(a):
    bpy.context.view_layer.update()
    laptop.merge_marks(a)
    a.finish()

def package(a,x,d,w,h,z,lead_count=8):
    # Solder pads and exposed gullwing leads, epoxy body, pin-one mark.
    rect(a,"die",x,d,w,h,z+.10,.70,.35)
    for i in range(lead_count):
        offset=(i-(lead_count-1)/2)*w*.81/lead_count
        for side in (-1,1):
            rect(a,"gold",x+offset,d+side*(h/2+.28),.35,1.1,z,.05,.04)
            rect(a,"solder",x+offset,d+side*(h/2+.15),.23,.60,z+.06,.13,.04)
    a.slab("ink",mobile.circle(x-w*.36,d-h*.33,.23),z+.805,z+.826)

def passive(a,x,d,z,vertical=False,ceramic=True,scale=1):
    w,h=(1.6*scale,.83*scale) if not vertical else (.83*scale,1.6*scale)
    rect(a,"cream" if ceramic else "die",x,d,w,h,z+.03,.36*scale,.095)
    for side in (-1,1):
        off=(w if not vertical else h)*.39*side
        rect(a,"solder",x+(off if not vertical else 0),d+(off if vertical else 0),
             w*.24 if not vertical else w+.04,h*.24 if vertical else h+.04,
             z+.022,.40*scale,.05)

def plated(a,x,d,z,r=.34):
    laptop.annular(a,"gold",(x,d),r*.47,r,z,z+.04)
    a.slab("mask_dark",mobile.circle(x,d,r*.44),z,z+.045)

def screw(a,x,d,z,r=1.5):
    laptop.annular(a,"steel",(x,d),r*.7,r*1.2,z-.20,z+.08)
    a.slab("steel",mobile.circle(x,d,r),z,z+.48,.09)
    a.hatch("mask",[(x-r*.57,d),(x+r*.57,d)],.28,z+.484)
    a.hatch("mask",[(x,d-r*.57),(x,d+r*.57)],.28,z+.484)

def load_packages():
    path=HERE/"v3-components"/"pcb_components.py"
    if not path.exists():
        return None
    spec=importlib.util.spec_from_file_location("pcb_components",path)
    mod=importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod

def board_detail(m, components):
    parent="laptop-mainboard"
    # The base board was reconstructed in v2. Keep its outline and existing connector layout.
    pcb=bpy.data.objects["laptop-mainboard pcb"]
    pcb.data.materials.clear()
    pcb.data.materials.append(m["mask_dark"])
    shader=next(n for n in m["mask_dark"].node_tree.nodes if n.type=="BSDF_PRINCIPLED")
    shader.inputs["Specular IOR Level"].default_value=.09
    a=assembly(parent,"Laminated PCB / etched copper routing",m)
    z=4.413
    # No arbitrary full-board lattice: individual routed bus groups terminate at plated vias.
    for bank,center in enumerate((-35,19,52)):
        for i in range(11):
            x=center + i*.93
            d=-35.5-i*.62
            sz=-58+bank*4
            points=[(x,d),(x,d-8),(x+4,d-12),(x+4,sz)]
            a.hatch("trace",points,.23,z)
            plated(a,x,d,z,.31)
            plated(a,x+4,sz,z,.29)
    for sign in (-1,1):
        # Differential traces, bent in 45-degree runs from input pads to control circuits.
        for i in range(8):
            x=sign*(61+i*1.2)
            d=-79+i*.8
            points=[(x,d),(x+sign*8,d),(x+sign*13,d+5),(x+sign*22,d+5)]
            a.hatch("trace",points,.22,z)
            plated(a,*points[-1],z,.29)
    for x,d in ((-120,-88),(-75,-88),(-118,-29),(-53,-27),(46,-30),(114,-29),(120,-88),(66,-88)):
        screw(a,x,d,4.6,1.22)
        # Printed annular alignment mark around mounting points.
        laptop.annular(a,"ink",(x,d),2.38,2.52,4.43,4.46)
    for i in range(21):
        x=-112+i*10.5
        plated(a,x,-94,4.42,.32)
    finish(a)

    a=assembly(parent,"VRM regulators / power inductors / decoupling",m)
    placements=[]
    # Place major QFN packages in unoccupied board areas, then component clusters.
    for x,d,w,h in ((-25,-43,7,6),(0,-39,9,7),(24,-41,8,7),(-105,-57,7,8),
                    (110,-65,7,6),(-18,-86,6,5),(21,-87,6,5)):
        if components:
            placements.append(("QFN48",x,d,4.44,0,1.0))
        else:
            package(a,x,d,w,h,4.44,8)
        text(a,"U"+str(len(placements)+int(abs(x))),x-w/2,d-h/2-.7,4.46,.91)
        for j in range(5):
            for side in (-1,1):
                passive(a,x-3+j*1.45,d+side*(h/2+2),4.44,j%3==0,j%4!=0,.70)
    for i,x in enumerate((-37,-23,-9,5,19,33)):
        d=-50
        if components:
            placements.append(("INDUCTOR",x,d,4.44,0,.88))
        else:
            rect(a,"steel",x,d,7,6,4.45,1.4,.45)
            rect(a,"die",x,d,6.2,5.3,5.85,.55,.3)
        text(a,"R22",x-2,d+.7,6.4,1.0)
        for k in range(3):
            rect(a,"gold",x-2+k*2,d+4,1.0,.75,4.44,.05,.04)
            passive(a,x-2+k*2,d+4,4.48,True,True,1.0)
    for i in range(13):
        x=-110+i*2.15
        d=-38
        passive(a,x,d,4.45,i%2==0,i%4!=0)
    for i in range(17):
        x=42+i*2.0
        d=-20.5
        if x<82:
            passive(a,x,d,4.45,i%2==0,i%3!=0,.85)
    for i in range(7):
        x=-113+i*2.5
        if components:
            placements.append(("C0603",x,-72.0,4.45,90,1))
            placements.append(("R0603",x,-74.4,4.45,0,1))
        else:
            passive(a,x,-72,4.45,True,True)
            passive(a,x,-74.4,4.45,False,False)
    # Preserve CPU package and coldplate; add perimeter substrate/alignment details, not on its die.
    for x in (-25.8,17.8):
        for i in range(8):
            passive(a,x,-81+i*2.7,4.45,False,True,.75)
    if components:
        # Component population mirrors functional circuits, not a generic repeating grid.
        for x,d,rot in ((-113,-78,0),(-62,-83,90),(-38,-84,90),(31,-84,0),(48,-69,90),
                        (47,-34,0),(112,-82,90),(-106,-42,90)):
            placements.append(("BGA100",x,d,4.44,rot,1.15))
            for i in range(6):
                for sign in (-1,1):
                    placements.append(("C0402" if i%3 else "R0402",x-3.3+i*1.24,d+sign*4.5,4.44,90,1))
            placements.append(("SOT23",x+5.8,d-.9,4.44,90,1))
        # Power rail capacitors and MOSFETs line up next to each stage.
        for x in (-37,-23,-9,5,19,33):
            for i in range(4):
                placements.append(("C0603" if i<3 else "R0603",x-3+i*1.72,-56.0,4.44,90,1))
            placements.append(("SOT23",x+4.5,-49,4.44,0,1))
        # I/O and memory controller decoupling areas.
        for xc,dc in ((-98,-58),(-99,-35),(58,-31),(103,-30),(-62,-29),(38,-21)):
            for i in range(5):
                for j in range(2):
                    placements.append(("R0603" if (i+j)%3==0 else "C0603",
                                       xc+(i-2)*2.0,dc+j*2.1,4.44,0 if j else 90,1))
        for x,d,r in ((-98,-86,0),(98,-86,180),(-33,-29,0),(31,-28,0)):
            placements.append(("FPC20",x,d,4.46,r,.81))
        for item in placements:
            components.add_to_assembly(a,*item)
    finish(a)

    a=assembly(parent,"PCB reference graphics / component outlines",m)
    for x,d,w,h,label in ((-26,-43,12,10,"PWR"),(0,-39,13,10,"U31"),(24,-41,13,10,"U32"),
                          (-105,-57,13,13,"I/O"),(110,-65,12,10,"U85")):
        points=[(x-w/2,d-h/2),(x+w/2,d-h/2),(x+w/2,d+h/2),(x-w/2,d+h/2),(x-w/2,d-h/2)]
        a.hatch("ink",points,.15,4.455)
        text(a,label,x-w/2,d+h/2+1.4,4.48,1.4)
    text(a,"SYSTEM BOARD  /  SERVICE ASSEMBLY",-118,-86,4.46,1.9)
    text(a,"MB-01  REV 3",75,-85,4.46,1.5)
    text(a,"DISCONNECT BATTERY",-32,-21.4,4.46,1.35)
    # 2D coordinate data pattern, decorative service index not a claimed serial number.
    for i in range(14):
        rect(a,"ink",-112+i*.62,-83.6,.28 if i%3 else .43,1.6,4.46,.01,.02)
    # Subtle stamped markings on the large EMI cans preserve their physical outline.
    for x,d,w,h in ((-79,-48,19,11),(-48,-57,12,13),(49,-53,17,15),
                    (78,-66,16,18),(102,-47,11,20),(78,-33,15,9)):
        top=5.60
        for side in (-1,1):
            for i in range(7):
                rect(a,"mask",x-w/2+2+i*(w-4)/6,d+side*(h/2-1.6),.52,.36,top,.025,.03)
        a.hatch("ink",[(x-w/2+2,d-h/2+3),(x+w/2-2,d-h/2+3)],.12,top+.03)
        text(a,"RF" if x<0 else "EMI",x-w/2+2,d+.9,top+.035,1.7,"mask")
    finish(a)
    return len(placements)

def cable(a, route, key="mask", radius=.48):
    # Existing round swept path helper; mm, terminal bend profiles sampled.
    laptop.pipe(a,route,radius,key)

def flex_strip(a,route,width,z=7.8):
    # Original flat flex ribbon with continuous bends and edge conductor indication.
    vertices=[]
    for i,(x,d,h) in enumerate(route):
        p=route[max(0,i-1)]; n=route[min(len(route)-1,i+1)]
        dx,dd=n[0]-p[0],n[1]-p[1]
        dist=math.hypot(dx,dd)
        ox,od=-dd*width*.5/dist,dx*width*.5/dist
        vertices.extend([(x+ox,d+od,h),(x-ox,d-od,h),(x-ox,d-od,h+.22),(x+ox,d+od,h+.22)])
    faces=[(0,3,2,1)]
    for i in range(0,len(vertices)-4,4):
        faces.extend((i+j,i+(j+1)%4,i+4+(j+1)%4,i+4+j) for j in range(4))
    faces.append(tuple(range(len(vertices)-4,len(vertices))))
    a.mesh("flex",vertices,faces)

def io_detail(m,components):
    a=assembly("io-ports","Port module housings and PCB contacts",m)
    # Original Framework expansion card shells retained. Detailed daughterboard on inner edge;
    # female USB-C housings have open apertures from the actual KiCad connector geometry.
    for side in (-1,1):
        for idx,d in enumerate((-75,-28)):
            x=side*135.8
            rect(a,"mask",x,d,18,16.2,9.60,.27,.8)
            rect(a,"substrate",x-side*6,d,10.4,11.2,9.87,.35,.5)
            rect(a,"mask_dark",x-side*6,d,10.1,10.7,10.21,.13,.5)
            if components:
                components.add_to_assembly(a,"USBC",x-side*6,d-1,10.34,90 if side<0 else -90,.8)
                components.add_to_assembly(a,"SOT23",x-side*8,d+3.8,10.34,90,1)
                for i in range(4):
                    components.add_to_assembly(a,"C0603",x-side*(4.8+i*1.4),d+5.1,10.34,0,.75)
            for i in range(7):
                rect(a,"gold",x-side*1.4,d-4.1+i*1.27,1.0,.69,10.36,.08,.05)
            text(a,"I/O"+str(idx+1),x-4.3,d+7,9.91,1.25)
            for dd in (-6.3,6.3):
                screw(a,x+side*6.2,d+dd,9.87,.78)
    finish(a)

def cables_and_small_parts(m):
    for side,n in ((-1,"fan-left"),(1,"fan-right")):
        a=assembly(n,"Fan motor harness and hub identification",m)
        x=side*89.96
        z=8.60
        # center label below intakes, well inside rotor footprint.
        a.slab("mask",mobile.circle(x,-67.0,6.7),z,z+.08)
        laptop.annular(a,"steel",(x,-67),5.6,6.42,z+.075,z+.12)
        text(a,"BLOWER",x-4.7,-66,8.73,1.25)
        text(a,"5V DC",x-3.5,-64.3,8.73,1.05)
        rect(a,"mask",x-side*22,-58,6.4,3.9,5.6,1.32,.5)
        for i,key in enumerate(("red","blue","mask","white")):
            p=(i-1.5)*.7
            cable(a,[(x-side*19,-58+p,6.7),(x-side*23,-57+p,6.8),
                     (x-side*27,-52+p,6.8),(x-side*31,-52+p,6.2)],key,.31)
        finish(a)
    a=assembly("heatsink","Heat pipe embossed markings and screw tabs",m)
    for side in (-1,1):
        for d in (-83,-60):
            x=-4+side*23
            screw(a,x,d,7.3,1.4)
            text(a,"T"+("1" if side<0 else "2"),x+3,d+.7,7.33,1.2)
        # thermal-foil sealing collars near pipe stack
        rect(a,"mask",side*77,-94,14,10,8.8,.18,1.7)
        rect(a,"steel",side*93,-94,8.2,9.3,9.15,.10,.65)
    finish(a)
    # Keyboard module underside retains CAD ANSI keys and exterior sheet. Show its fastening, FPC.
    a=assembly("keyboard","Keyboard backplate grounding and flex cable",m)
    rect(a,"mask",0,-26,253,90,10.8,.19,2.1)
    for x,d in ((-121,-67),(121,-67),(-121,10),(121,10),(-68,-67),(68,-67),(0,-67)):
        screw(a,x,d,11.0,1.2)
    flex_strip(a,[(28,8,10.7),(28,18,10.7),(23,24,9.6),(16,24,9.0),(9,19,8.6)],8.1)
    rect(a,"steel",9,19,10.2,5.3,8.73,.44,.45)
    for i in range(17):
        rect(a,"gold",5.0+i*.50,19,.28,3.8,9.186,.05,.03)
    finish(a)
    a=assembly("trackpad","Haptic trackpad sensor interconnect",m)
    flex_strip(a,[(3,24,8.4),(3,16,8.4),(5,12,7.5),(15,12,6.7)],5.0)
    rect(a,"mask",17,12,6.3,4.3,6.74,1.0,.55)
    for i in range(8):
        rect(a,"gold",14.6+i*.63,12,.35,3.1,7.77,.08,.02)
    for x in (-43,43):
        screw(a,x,44,8.71,1.25)
    finish(a)
    # Complement the existing speaker chambers with radiating diaphragms, no fake holes.
    a=assembly("laptop-speakers","Twin speaker diaphragm & strain relief",m)
    for side in (-1,1):
        x=side*126
        outer=mobile.rounded_rectangle(x,64,11.2,24.7,5)
        inner=mobile.rounded_rectangle(x,64,8.9,21.7,4)
        a.ring("mask",outer,inner,7.54,7.78)
        rect(a,"steel",x,64,8.7,21.3,7.78,.13,3.7)
        rect(a,"mask",x,64,5.9,17.5,7.91,.07,2.6)
        for i in (-.44,.44):
            cable(a,[(x+i,35,3.7),(x+i,22,3.7),(side*115+i,4,3.7),
                     (side*100+i,-22,3.7)],"white" if i>0 else "red",.25)
    finish(a)

def storage_and_power(m,components):
    a=assembly("laptop-battery","Battery cell insulating wraps and identification",m)
    # Foil cells from CAD remain; visible individual shrink wraps and service labels are original.
    for x in (-78.6,0,78.6):
        rect(a,"cellwrap",x,64.2,76.4,70.2,9.61,.19,2.1)
        rect(a,"flex",x,29.4,75.1,2.8,9.82,.15,.4)
        rect(a,"flex",x,99.0,73.0,2.1,9.82,.10,.35)
        for edge in (-1,1):
            rect(a,"mask",x+edge*36.6,64,2.2,68.0,9.82,.09,.6)
        text(a,"Li-ion / CELL "+str(1+int((x+80)//78)),x-29,91.5,9.94,2.3)
    # Large readable generic warning label, no fabricated real specifications/serial.
    rect(a,"paper",0,61,61.0,39.0,9.81,.12,1.8)
    text(a,"LI-ION  BATTERY PACK",-27,50,9.95,3.4,"mask")
    text(a,"SERVICE ILLUSTRATION",-27,55,9.95,2.1,"mask")
    text(a,"Disconnect before service.",-27,61,9.95,2.0,"mask")
    text(a,"Do not puncture or bend.",-27,65,9.95,2.0,"mask")
    text(a,"RECYCLE / E-WASTE",-27,73,9.95,2.2,"mask")
    for i in range(39):
        rect(a,"mask",-26+i*1.32,77,.41 if i%3 else .80,3.5,9.95,.018,.03)
    # PCB-protection circuit terminals and four-wire harness.
    for i,key in enumerate(("red","red","mask","blue","white","mask")):
        x=(i-2.5)*.95
        cable(a,[(x,17,7.3),(x,10,7.3),(x+4,6,7.0),(x+4,2,6.8)],key,.37)
    rect(a,"mask",4,2,10.2,4.8,6.5,1.4,.6)
    for i in range(6):
        rect(a,"gold",1.6+i*.96,1.8,.68,2.7,7.9,.14,.07)
    finish(a)
    a=assembly("ssd","NVMe controller label and service fastener",m)
    # Keep existing SSD mesh; make metallic label a matte manufacturer-neutral sticker.
    o=bpy.data.objects["ssd silver"]
    o.data.materials.clear();o.data.materials.append(m["paper"])
    text(a,"NVMe",-115,31,5.982,2.0,"mask")
    text(a,"M.2 / SSD",-115,35,5.982,1.55,"mask")
    for i in range(18):
        rect(a,"mask",-115+i*.78,39.3,.25 if i%3 else .48,3.2,5.987,.018,.03)
    text(a,"SERVICE",-115,45,5.982,1.45,"mask")
    screw(a,-108,56,5.14,1.18)
    for i in range(5):
        passive(a,-114.4+i*2.3,4.1,4.88,i%2==0,i%3!=0,.65)
    finish(a)
    a=assembly("memory","Memory DRAM identification / bus pads",m)
    for center in (-36,34):
        for i in range(4):
            x=center-21+i*14
            text(a,"DRAM",x-3.5,-10.2,6.43,1.6)
            for j in range(4):
                passive(a,x-3.8+j*2.25,-18.7,5.57,False,j%2==0,.65)
        for x in (center-27,center+28):
            rect(a,"steel",x,-17,3.5,4.5,5.62,.29,.36)
        text(a,"DDR / SO-DIMM",center-26,-3.8,5.58,1.4)
    finish(a)

def assembly_stats(root):
    rows=[]
    for p in root.children:
        objs=[o for o in p.children_recursive if o.type=="MESH"]
        for o in objs:
            o.data.calc_loop_triangles()
        rows.append({"id":p.name,"meshes":len(objs),"triangles":sum(len(o.data.loop_triangles) for o in objs)})
    return rows

def studio_render(out,root):
    scene=bpy.context.scene
    scene.render.engine="CYCLES"
    scene.cycles.samples=16
    scene.cycles.use_denoising=True
    scene.render.resolution_x=1080
    scene.render.resolution_y=900
    scene.render.resolution_percentage=100
    scene.render.image_settings.file_format="PNG"
    scene.world=bpy.data.worlds.new("Studio soft fill")
    scene.world.use_nodes=True
    scene.world.node_tree.nodes.get("Background").inputs["Color"].default_value=(.22,.24,.28,1)
    scene.world.node_tree.nodes.get("Background").inputs["Strength"].default_value=.42
    scene.view_settings.view_transform="AgX"
    scene.view_settings.exposure=-1.35
    def aim(o,position,target):
        o.location=position;o.rotation_euler=(Vector(target)-o.location).to_track_quat("-Z","Y").to_euler()
    def area(name,position,energy,size,colour):
        data=bpy.data.lights.new(name,"AREA");data.energy=energy;data.shape="DISK";data.size=size;data.color=colour
        obj=bpy.data.objects.new(name,data);scene.collection.objects.link(obj);aim(obj,position,(0,0,.04))
    area("Key",(.3,-.4,.6),16,.65,(1,.90,.78))
    area("Fill",(-.4,-.12,.38),10,.55,(.78,.88,1))
    area("Upper rim",(0,.35,.6),24,.53,(1,1,1))
    data=bpy.data.cameras.new("Studio camera"); data.type="ORTHO"
    camera=bpy.data.objects.new("Studio camera",data);scene.collection.objects.link(camera);scene.camera=camera
    def render(name,position,target,scale):
        aim(camera,position,target);bpy.context.view_layer.update()
        inv=camera.matrix_world.inverted()
        corners=[inv @ o.matrix_world @ Vector(c) for o in root.children_recursive if o.type=="MESH" and not o.hide_render for c in o.bound_box]
        if corners:
            low=Vector([min(v[i] for v in corners) for i in range(3)]); high=Vector([max(v[i] for v in corners) for i in range(3)])
            center=(low+high)/2; camera.location+=camera.matrix_world.to_3x3() @ Vector((center.x,center.y,0))
            data.ortho_scale=max(high.x-low.x,(high.y-low.y)*scene.render.resolution_x/scene.render.resolution_y)*1.12
        else:data.ortho_scale=scale
        scene.render.filepath=str(out/f"{name}.png"); bpy.ops.render.render(write_still=True)
    # Compare same camera for assembled and exploded side view. The isolated captures do not enter GLB.
    render("assembled",(.42,-.65,.42),(0,.018,.106),.47)
    orig={p.name:p.location.copy() for p in root.children}
    offsets={"chassis-bottom":(0,0,-.085),"keyboard":(0,-.095,.16),"laptop-battery":(0,0,-.025),
             "laptop-display":(0,.045,.185),"trackpad":(0,-.015,.088),"laptop-mainboard":(0,0,.025),
             "fan-left":(-.012,.005,.075),"fan-right":(.012,.005,.075),"heatsink":(0,.005,.095),
             "memory":(.03,-.03,.059),"ssd":(-.05,-.025,.055),"laptop-speakers":(0,-.012,.003),
             "io-ports":(0,0,.006),"power-button":(.016,0,.15),"webcam":(0,.065,.245)}
    for p in root.children:p.location=orig[p.name]+Vector(offsets[p.name])
    render("exploded",(.48,-.70,.82),(0,.015,.20),.69)
    for p in root.children:
        p.location=orig[p.name]
        for obj in p.children_recursive:obj.hide_render=p.name!="laptop-mainboard"
    render("mainboard-detail",(.05,-.16,.27),(0,.05,.009),.31)
    for p in root.children:
        for obj in p.children_recursive:obj.hide_render=p.name in {"laptop-display","keyboard","trackpad","webcam","power-button"}
    render("internal-detail",(.12,-.25,.46),(0,0,.006),.38)
    for p in root.children:
        for obj in p.children_recursive:obj.hide_render=False

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input",type=Path)
    parser.add_argument("out",type=Path)
    parser.add_argument("--no-render",action="store_true")
    parser.add_argument("--allow-no-kicad",action="store_true",help="Only use for preview, never release.")
    args=parser.parse_args(sys.argv[sys.argv.index("--")+1:])
    args.out=args.out.resolve();args.out.mkdir(parents=True,exist_ok=True)
    bpy.ops.wm.open_mainfile(filepath=str(args.input.resolve()))
    root=bpy.data.objects["laptop-generic-v2"]
    assert set(o.name for o in root.children)==set(laptop.PARTS)
    before=assembly_stats(root)
    root.name="laptop-generic-v3"
    m=create_finishes()
    surface_colors={"Anodized shell":((.075,.087,.105,1),.33,.68),"PBT key cap":((.014,.017,.021,1),.58,.0),"Display bezel":((.013,.016,.021,1),.50,.0),"Anti-glare display":((.006,.012,.024,1),.30,.10),"Etched touch surface":((.105,.12,.14,1),.41,.45),"Molded polymer":((.016,.018,.021,1),.6,0),"Battery foil":((.22,.24,.27,1),.43,.58)}
    for name,(color,roughness,metal) in surface_colors.items():
        mat=bpy.data.materials.get(name)
        if not mat:continue
        node=next(n for n in mat.node_tree.nodes if n.type=="BSDF_PRINCIPLED")
        node.inputs["Base Color"].default_value=color; node.inputs["Roughness"].default_value=roughness; node.inputs["Metallic"].default_value=metal
        mat.diffuse_color=color
    packages=load_packages() if not args.allow_no_kicad else None
    if not packages and not args.allow_no_kicad: raise RuntimeError("Verified KiCad meshes required")
    count=board_detail(m, packages)
    io_detail(m,packages)
    cables_and_small_parts(m)
    storage_and_power(m, packages)
    root["description"]="Generic laptop repair assembly; CAD exterior and fan housing retained, detailed original board and service modules."
    root["source"]="Framework Computer Inc. Laptop 13 & Expansion Bay CAD CC BY 4.0; original reconstruction; KiCad package meshes where listed."
    root["sourceUrl"]="https://github.com/FrameworkComputer/Framework-Laptop-13/tree/9680262347b80efe2314673bf1f26eb955165fca"
    root["license"]="https://creativecommons.org/licenses/by/4.0/"
    bpy.context.view_layer.update()
    after=assembly_stats(root)
    assert set(r["id"] for r in before)==set(r["id"] for r in after)
    (args.out/"geometry-report.json").write_text(json.dumps({"before":before,"after":after,"kicad_placements":count},indent=2))
    bpy.ops.wm.save_as_mainfile(filepath=str(args.out/"laptop-generic-v3.blend"))
    bpy.ops.export_scene.gltf(filepath=str(args.out/"laptop-generic-v3-full.glb"),export_format="GLB",
        export_yup=True,export_extras=True,export_texcoords=False,export_cameras=False,export_lights=False)
    if not args.no_render:studio_render(args.out,root)
    print("Laptop v3 complete. KiCad placements:",count)
if __name__=="__main__":main()
