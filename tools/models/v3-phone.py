"""Phone v3: production geometry over verified CC0 Tevy exterior (millimetres).
Original generic internal layouts and real KiCad footprints; no Purism / Pine64 geometry.
Run with Blender: -b --python-exit-code 1 --python tools/models/v3-phone.py -- --input ... --output-dir ...
"""
from __future__ import annotations

import argparse
import importlib.util
import math
import sys
from pathlib import Path
import random

import bpy
import bmesh
from mathutils import Vector

HERE = Path(__file__).resolve().parent

def module(filename, name):
    spec = importlib.util.spec_from_file_location(name, filename)
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m

mobile = module(HERE / "build-mobile.py", "phone_mobile_mesh")
upgrade = module(HERE / "upgrade-assemblies.py", "phone_previous_mesh")
parts_ids = ("chassis-middle", "display", "rear-camera", "mainboard", "battery",
             "charging-port", "speaker-module", "haptic", "buttons", "front-camera", "speaker")

FINISH = {
    "cast": ("Microbead blasted cast aluminium", (.085, .098, .11), .48, .72),
    "steel": ("Satin stainless steel", (.43, .48, .52), .30, .86),
    "machined": ("Machined edge", (.49, .53, .56), .23, .88),
    "black": ("Black PPS / PEEK moulding", (.0045, .006, .0075), .48, .045),
    "rubber": ("Silicone seal", (.025, .028, .031), .69, .0),
    "pcb": ("Deep petrol green solder mask", (.008, .042, .038), .47, .05),
    "substrate": ("PCB glass epoxy", (.15, .123, .075), .6, .05),
    "trace": ("Trace under solder mask", (.039, .116, .072), .48, .16),
    "gold": ("ENIG contact plating", (.64, .42, .12), .27, .78),
    "copper": ("Oxide inhibited copper", (.63, .25, .078), .31, .85),
    "solder": ("Tin silver solder", (.48, .51, .54), .31, .84),
    "ceramic": ("Ceramic MLCC", (.34, .23, .14), .55, .05),
    "chip": ("Epoxy mould compound", (.025, .026, .027), .50, .06),
    "foil": ("Aluminium laminated pouch foil", (.42, .43, .45), .49, .72),
    "graphite": ("Graphite heat spreader", (.013, .018, .024), .62, .19),
    "wrap": ("Satin black insulating laminate", (.007, .009, .011), .61, .035),
    "ink": ("Printed neutral identification", (.57, .61, .62), .72, .0),
    "tinyink": ("White PCB screen-print", (.67, .73, .67), .65, .0),
    "flex": ("Amber polyimide flex coverlay", (.46, .102, .012), .46, .18),
    "optics": ("AR coated optical glass", (.006, .021, .037), .14, .29),
    "optic2": ("Dark optical coating", (.012, .026, .044), .17, .42),
    "darkglass": ("Front glass ceramic black", (.0018, .0028, .0047), .29, .16),
}

def make_materials():
    mats={key: mobile.material(*values) for key, values in FINISH.items()}
    for key in ("pcb","graphite","wrap","black","darkglass"):
        shader=next(n for n in mats[key].node_tree.nodes if n.type=="BSDF_PRINCIPLED")
        shader.inputs["Specular IOR Level"].default_value=.17
    return mats

def assembly(name, title, mats):
    return upgrade.finish_assembly(bpy.data.objects[name], title, mats)

def clear_part(name, keep=()):
    parent = bpy.data.objects[name]
    for child in list(parent.children_recursive):
        if child.name not in keep:
            bpy.data.objects.remove(child, do_unlink=True)

def circle(x, z, radius, n=32):
    return [(x+radius*math.cos(i*math.tau/n), z+radius*math.sin(i*math.tau/n)) for i in range(n)]

def rr(x,z,w,h,r):
    return mobile.rounded_rectangle(x,z,w,h,min(r, w*.49, h*.49))

def ring(a, key,x,z,r, ri,b,t,n=32):
    a.ring(key,circle(x,z,r,n),circle(x,z,ri,n),b,t)

def rectangular_ring(a,key,x,z,w,h,r,wall,b,t):
    a.ring(key,rr(x,z,w,h,r),rr(x,z,w-2*wall,h-2*wall,max(.08,r-wall)),b,t)

def strip(a,key,xz,b,t,thick=.2):
    # Flexible thin film trace with continuous corners, not loose segments.
    upgrade.ribbon(a, [(x,z,b) for x,z in xz], thick, t-b)

def pin_array(a, x,z,w,d,h,count,vertical=False):
    pitch=w/count
    for idx in range(count):
        pos=-w/2+(idx+.5)*pitch
        a.panel("gold",x+(0 if vertical else pos),z+(pos if vertical else 0),
                d if vertical else pitch*.55, pitch*.55 if vertical else d,.025,h,h+.045)

def screw(a,x,z,r,base):
    # Retaining collar and real recessed slot profile, not black painted cylinders.
    ring(a,"cast",x,z,r+.26,r*.83,base-.22,base,24)
    ring(a,"machined",x,z,r,r*.68,base,base+.22,24)
    a.slab("black",circle(x,z,r*.66,24),base+.02,base+.05)
    for j in range(4):
        angle=math.pi/2*j+math.pi/4
        coords=[]
        for lx,lz in ((.10,.08),(.62,.08),(.62,.46),(.46,.62),(.08,.62),(.08,.10)):
            xx,lzz=lx*r,lz*r
            coords.append((x+xx*math.cos(angle)-lzz*math.sin(angle),z+xx*math.sin(angle)+lzz*math.cos(angle)))
        a.slab("steel",coords,base+.05,base+.21,.015)

def coat_sheet(a,key,x,z,w,h,r,level):
    a.panel(key,x,z,w,h,r,level,level+.095,.02)

def laser_label(a,value,x,z,h,size,key="tinyink"):
    a.label(value,x,z,h,size,key)

def wire(a,key,points,radius,n=10):
    # Round coax/cable swept on explicit centreline; circular cross-section.
    verts=[]
    for i,(x,z,h) in enumerate(points):
        p0=points[max(0,i-1)]; p1=points[min(len(points)-1,i+1)]
        dx,dz=p1[0]-p0[0],p1[1]-p0[1]
        mag=math.hypot(dx,dz) or 1
        for k in range(n):
            ang=k*math.tau/n
            verts.append((x-dz/mag*math.cos(ang)*radius,
                          z+dx/mag*math.cos(ang)*radius,h+math.sin(ang)*radius))
    faces=[tuple(reversed(range(n)))]
    for block in range(len(points)-1):
        faces.extend((block*n+j,block*n+(j+1)%n,(block+1)*n+(j+1)%n,(block+1)*n+j) for j in range(n))
    faces.append(tuple(range((len(points)-1)*n,len(points)*n)))
    a.mesh(key,verts,faces)

def open_phone_shell(mats):
    shell=bpy.data.objects["Exterior shell"]
    matrix=shell.matrix_world.copy()
    bm=bmesh.new();bm.from_mesh(shell.data)
    blocked=[]
    for face in bm.faces:
        c=matrix@face.calc_center_median()
        normal=matrix.to_3x3()@face.normal;normal.normalize()
        x,y,z=(v*1000 for v in c)
        # Source has a second screen-shaped, sealed solid sheet at -2.5/-2.7.
        # Open that sheet itself (not the rear cover nor the side frame).
        if -3.00 < y < -2.25 and abs(x)<33.7 and abs(z)<72.1 and abs(normal.y)>.66:
            blocked.append(face)
    bmesh.ops.delete(bm,geom=blocked,context="FACES")
    bm.to_mesh(shell.data);bm.free()
    shell.data.materials[0]=mats["graphite"]
    shell.data.materials[1]=mats["cast"]
    shell.data.materials[2]=mats["optic2"]
    glass=bpy.data.objects["Cover glass"]
    for i in range(len(glass.data.materials)):glass.data.materials[i]=mats["darkglass"]
    print("Opened original shell front faces:",len(blocked),flush=True)

def chassis(mats):
    # Keep only the licensed exterior, recreate the cavity details at the actual seated depth.
    clear_part("chassis-middle",("Exterior shell",))
    open_phone_shell(mats)
    a=assembly("chassis-middle","Midframe cavities, seals and mounting seats",mats)
    rectangular_ring(a,"cast",0,0,69,146,9.4,2.05,-3.02,-1.0)
    rectangular_ring(a,"rubber",0,0,68.1,144.7,8.9,1.0,-1.08,-.83)
    a.panel("graphite",0,0,67.3,144.6,8.6,-3.23,-2.94,.115)
    # Foil / thermal management / ferrite stack sits below battery, under board.
    coat_sheet(a,"graphite",3,-8,58,95,8,-2.84)
    coat_sheet(a,"cast",0,45,66,49,7,-2.91)
    coat_sheet(a,"cast",0,-64,65,16,4,-2.91)
    # Qi coil consists of 11 actual concentric track surfaces plus its ferrite pad.
    a.slab("graphite",circle(0,-11,25.8,96),-2.72,-2.60,.03)
    for i in range(11):
        r=11.2+i*1.1
        ring(a,"copper",0,-11,r+.38,r-.37,-2.58,-2.435,96)
    ring(a,"black",0,-11,25.1,23.7,-2.59,-2.40,96)
    a.panel("graphite",0,-11,15,15,3,-2.59,-2.39,.04)
    # Coax along the side canal; two antenna feeds and contact spring areas.
    wire(a,"black",[(-31,-52,-2.5),(-32,-25,-2.5),(-32,17,-2.5),(-31,29,-2.5),(-28,35,-2.4)],.27)
    wire(a,"flex",[(31,-50,-2.46),(31,-17,-2.46),(31,20,-2.46),(29,35,-2.34)],.21)
    for x,z in ((-30,-64),(30,-64),(-31,-48),(31,-48),(-30,36),(30,36),(-5,58),(29,64)):
        ring(a,"machined",x,z,1.50,.73,-2.83,-1.18,32)
        ring(a,"cast",x,z,.86,.61,-1.20,-1.10,32)
    # Battery locating ledges and board alignment tabs.
    for x,z in ((-28.8,21),(28.8,16),(-28.8,-33),(28.8,-35)):
        a.panel("rubber",x,z,2.0,7.6,.38,-2.60,-1.12,.14)
    for x,z in ((-30,31),(18,31),(26,69),(-24,47)):
        a.panel("machined",x,z,3,1.8,.35,-2.9,-1.55,.2)
    for x,z in ((-30,-26),(31,5)):
        a.panel("rubber",x,z,2.5,17,.65,-2.8,-1.8,.12)
    a.finish()

def display(mats):
    clear_part("display",("Cover glass",))
    a=assembly("display","OLED module rear thermal laminate and tail",mats)
    a.panel("rubber",0,0,69.3,146.7,9.8,2.72,3.72,.16)
    a.panel("darkglass",0,0,67.6,144.7,8.9,3.7,3.95,.08)
    # Bezel lip not a second uniformly thick display slab.
    rectangular_ring(a,"black",0,0,68.5,145.7,9.5,.96,2.60,2.76)
    a.panel("steel",0,-.6,65.1,142.5,8.4,2.34,2.60,.10)
    coat_sheet(a,"graphite",0,-1.2,61.5,138.1,7.7,2.22)
    coat_sheet(a,"copper",0,24,53.4,42,5.1,2.11)
    coat_sheet(a,"graphite",0,-2,61,130.6,8.0,2.09)
    # Distinct fold and exposed pin ends on the inner side.
    upgrade.ribbon(a,[(8,9,2.15),(13,12,1.85),(15,19,1.2),(13,26,.78),(7,31,.55)],6.0,.13)
    for i in range(10):
        offsets=(i-4.5)*.48
        upgrade.ribbon(a,[(8+offsets,10,2.31),(13+offsets,12,2.01),(15+offsets,19,1.36),
                          (13+offsets,26,.94),(7+offsets,31,.71)],.12,.024)
    a.panel("black",7,31,7.2,3.6,.37,.57,.88,.08)
    pin_array(a,7,31,6.2,1.7,.90,18)
    for x,z in ((-28,64),(29,64),(-29,-59),(29,-59)):
        a.panel("cast",x,z,2.4,5.6,.44,2.10,2.38,.06)
    a.finish()

BOARD=[(-31,33),(-31,45),(-28,47),(-9,47),(-8,51),(-8,58),
       (3,58),(5,60),(18,60),(18,70),(28,70),(32,66),(32,35),
       (29,32),(27,32),(27,28),(19,28),(19,33),(1,33),(1,30),(-17,30),(-17,33)]
HOLES=[(-28.3,36),(-7.1,52),(29,63.5),(29,36),(20.7,30.6)]

def in_polygon(x,z,points):
    inside=False
    for (x0,z0),(x1,z1) in zip(points,points[1:]+points[:1]):
        if (z0>z)!=(z1>z) and x<(x1-x0)*(z-z0)/(z1-z0)+x0:
            inside=not inside
    return inside

def drill_holes(obj,holes,radius):
    # Apply exact cylindrical Boolean holes to the actual board solid.
    for x,z in holes:
        bpy.ops.mesh.primitive_cylinder_add(vertices=40,radius=radius/1000,depth=.005,
            location=(x/1000,0,z/1000),rotation=(math.pi/2,0,0))
        cutter=bpy.context.object
        bpy.context.view_layer.objects.active=obj
        mod=obj.modifiers.new("Drilled tooling hole","BOOLEAN")
        mod.operation="DIFFERENCE"; mod.solver="EXACT"; mod.object=cutter
        bpy.ops.object.modifier_apply(modifier=mod.name)
        bpy.data.objects.remove(cutter,do_unlink=True)

def flex(a,key,path,width):
    verts=[]
    for i,(x,z,h) in enumerate(path):
        bef,aft=path[max(i-1,0)],path[min(i+1,len(path)-1)]
        dx,dz=aft[0]-bef[0],aft[1]-bef[1]
        f=width/2/max(.001,math.hypot(dx,dz))
        verts.extend([(x-dz*f,z+dx*f,h+.12),(x+dz*f,z-dx*f,h+.12),
                      (x+dz*f,z-dx*f,h),(x-dz*f,z+dx*f,h)])
    faces=[(0,3,2,1)]
    for i in range(0,len(verts)-4,4):
        faces.extend((i+j,i+(j+1)%4,i+4+(j+1)%4,i+4+j) for j in range(4))
    faces.append(tuple(range(len(verts)-4,len(verts))))
    a.mesh(key,verts,faces)

def get_kicad():
    try:
        return module(HERE/"v3-components"/"pcb_components.py","phone_kicad")
    except (FileNotFoundError,ImportError):
        return None

def packages_usable(k):
    try:
        return set(k.packages()) if k else set()
    except FileNotFoundError:
        return set()

def original_component(a,p,x,z,h,rot=0,scale=1):
    # Generic fallback for rare missing 3D packages; source availability is recorded.
    if p.startswith(("R0","C0")):
        w,d=(1.6,.8) if "0603" in p else (1,.5)
        height=.32 if p.startswith("R") else .48
        a.panel("chip" if p.startswith("R") else "ceramic",x,z,w*scale,d*scale,.1,h,h+height*scale,.04)
        for dx in (-w*.39,w*.39):
            a.panel("solder",x+dx*scale,z,.28*scale,d*scale,.055,h,h+height*scale+.025,.02)
    else:
        size=7 if p in ("QFN48","BGA100") else 5 if p=="QFN32" else 2.8
        a.panel("chip",x,z,size*scale,size*scale,.2,h,h+.64,.10)
        if p!="BGA100":
            for i in range(int(size/.5)-1):
                shift=(i-(int(size/.5)-2)*.5)*.5*scale
                for sign in (-1,1):
                    a.panel("solder",x+shift,z+sign*size*.48*scale,.25*scale,.48*scale,.05,h,h+.14,.02)
                    a.panel("solder",x+sign*size*.48*scale,z+shift,.48*scale,.25*scale,.05,h,h+.14,.02)

def place(a,k,avail,p,x,z,h,rot=0,scale=1):
    if p in avail:
        k.add_to_assembly(a,p,x,z,h,rotation=rot,scale=scale)
        USED[p]=USED.get(p,0)+1
    else:
        original_component(a,p,x,z,h,rot,scale)
        FALLBACK[p]=FALLBACK.get(p,0)+1

USED={}; FALLBACK={}

def shield_shape(a,points,center,level):
    # Stamped perimeter frame, recessed can with tapered shoulder and graphite patch.
    a.slab("machined",points,level,level+.20,.06)
    cx,cz=center
    inner=[(cx+(x-cx)*.945,cz+(z-cz)*.945) for x,z in points]
    a.slab("steel",inner,level+.19,level+.78,.14)
    for x,z in points[::2]:
        a.panel("solder",x,z,.68,.64,.10,level-.04,level+.12,.025)

def mainboard(mats,k,avail):
    clear_part("mainboard")
    board=assembly("mainboard","Multilayer logic PCB and machined tooling holes",mats)
    board.slab("pcb",BOARD,-1.05,-.40,.10)
    board.finish()
    obj=board.node.children[0]
    drill_holes(obj,HOLES,.65)
    obj.data.materials.append(mats["substrate"])
    for p in obj.data.polygons:
        if abs(p.normal.y)<.75:
            p.material_index=1
    a=assembly("mainboard","Logic board plated lands, fine traces and silk",mats)
    for x,z in HOLES:
        ring(a,"gold",x,z,1.2,.65,-.40,-.33)
        ring(a,"gold",x,z,1.2,.65,-1.10,-1.045)
    # Source components sit on actual PCB surface with on-board package shapes.
    for x,z,p,rot,scale in ((-23,40,"QFN32",0,1),(22,48,"BGA100",0,1),
                             (25,58,"QFN48",0,.86),(11,55,"QFN32",90,.76),
                             (24,65,"SOT23",0,.85),(-6,55,"SOT23",90,.78),
                             (-14,41,"SOT23",0,.84),(26,41,"SOT23",90,.85),
                             (19,37,"QFN32",0,.78),(25,34.9,"SOT23",0,.86)):
        place(a,k,avail,p,x,z,-.38,rot,scale)
    # Fine-pitch board-to-board connectors. Actual FPC models too tall at full scale
    # for phone thickness: model scaled uniformly to the miniature generic footprint.
    for x,z,p,rot,scale in ((-10,33.6,"FPC20",0,.65),(10,35.0,"FPC20",0,.65),
                             (1,54.0,"FPC20",90,.55),(20,66.3,"FPC20",0,.40)):
        if p in avail:
            place(a,k,avail,p,x,z,-.38,rot,scale)
        else:
            rectangular_ring(a,"black",x,z,7.5,2.8,.32,.4,-.39,.5)
            pin_array(a,x,z,6.5,1.6,.14,20)
            FALLBACK[p]=FALLBACK.get(p,0)+1
    shieldpoly=[(-7,38),(-7,43),(-3,43),(-3,50),(11,50),(11,47),
                (16,47),(16,39),(13,36.7),(-4,36.7)]
    sh=assembly("mainboard","Stamped RF cans and heat spreader",mats)
    shield_shape(sh,shieldpoly,(5,43),-.39)
    coat_sheet(sh,"graphite",4.5,43.25,13.9,8.7,1,.4)
    laser_label(sh,"RF  /  LOGIC",-.6,42.0,.518,1.1,"ink")
    laser_label(sh,"SHIELD-A",-.5,40.3,.518,.8,"ink")
    shield_shape(sh,[(18.4,62.2),(20,60.8),(29,60.8),(30.2,62.2),
                      (28.0,63.8),(20,63.8)],(24.5,62.3),-.39)
    sh.finish()
    # Populate coherent component clusters, respecting PCB outline, existing packages,
    # shield area and hole clearance. Layout is original and not an electrically routed board.
    rng=random.Random(361)
    exclusions=[(-23,40,3.0,3.0),(22,48,3.8,3.8),(25,58,3.4,3.4),(11,55,2.3,2.3),
                (24,65,1.6,1.4),(-6,55,1.6,1.4),(-14,41,1.6,1.4),(26,41,1.6,1.4),
                (19,37,2.5,2.5),(25,34.9,1.6,1.4),(-10,33.6,4.2,1.5),
                (10,35,4.3,1.5),(1,54,1.5,3.9),(20,66.3,3.1,1.5)]
    occupied=[]
    for x,z in HOLES: exclusions.append((x,z,1.75,1.75))
    for x,z,w,h in ((-23,35.8,6,2.2),(-18,45.0,10,2),(18,53,12,3.5),
                    (23,39.1,12,5),(18,67.0,10,2.5),(4,56.7,16,3.3),
                    (-4.9,47.8,7,2.5),(-19,37,6,2.8),(-6,33,10,2.0),(28.5,49.8,4.5,13),
                    (-28,43.2,5,3.2),(-18.1,43.5,5,3.2),(20.5,42.4,5,3.5),
                    (15,55,3.2,5.2),(6.2,52.5,5.5,4.0),(29.4,55.7,3.7,5.0)):
        for i in range(35):
            xx=x+(rng.random()-.5)*w; zz=z+(rng.random()-.5)*h
            if not all(in_polygon(xx+dx,zz+dz,BOARD) for dx,dz in [(.65,.65),(-.65,.65),(.65,-.65),(-.65,-.65)]):continue
            if in_polygon(xx,zz,shieldpoly):continue
            if any(abs(xx-cx)<rw+.4 and abs(zz-cz)<rh+.4 for cx,cz,rw,rh in exclusions):continue
            if any(abs(xx-ox)<1.25 and abs(zz-oz)<1.0 for ox,oz in occupied):continue
            p=rng.choice(["R0402","C0402","R0603","C0603","C0402"])
            rot=rng.choice((0,90))
            place(a,k,avail,p,xx,zz,-.37,rot,1)
            occupied.append((xx,zz))
            # exposed land and staggered via trace, never drawn through a component.
            side=1 if rng.random()>.5 else -1
            end=(xx+side*.9,zz+.55)
            a.hatch("trace",[(xx+side*.42,zz),(xx+side*.84,zz),(end[0],end[1])],.09,-.38)
            ring(a,"gold",end[0],end[1],.21,.10,-.38,-.365,12)
    # Reference designators, probe-pad rows and copper fanout add actual service detail.
    for idx in range(18):
        x=-29.2+idx*.56
        if in_polygon(x,35.0,BOARD):
            a.panel("gold",x,35,.31,.76,.06,-.40,-.34)
    for idx in range(7):
        x=26+idx*.46
        a.hatch("trace",[(x,46.2),(x,45.3),(x-.8,44.4),(x-.8,43.4)],.098,-.375)
    laser_label(a,"U04",-24.3,39.45,.51,.62,"ink")
    laser_label(a,"CTRL - R3",20,51.8,-.337,.88)
    laser_label(a,"TP 02",22,32.5,-.337,.70)
    laser_label(a,"RF-A",3.4,57.2,-.337,.78)
    laser_label(a,"M03 / CORE",20.1,47.8,.697,.72,"ink")
    for x,z in HOLES:screw(a,x,z,.92,-.30)
    a.finish()

def battery(mats):
    clear_part("battery")
    a=assembly("battery","Li-ion pouch laminate, heat seal, pull tabs and protection tail",mats)
    # Thin perimeter seal with a folded raised pouch body, not a stack of boxes.
    a.panel("foil",0,-10.0,55.4,82.8,3.8,-1.57,-1.34,.055)
    a.panel("foil",0,-9.9,53.6,80.7,3.7,-1.39,1.47,.46)
    coat_sheet(a,"wrap",0,-10,50.9,75.8,2.6,1.45)
    # Sealed seams along long sides and top insulating fold.
    for x in (-26.3,26.3):
        a.panel("foil",x,-10,.56,76.6,.25,1.28,1.48,.05)
    a.panel("black",0,29.1,52.0,3.4,1.0,.85,1.48,.18)
    a.panel("gold",18.2,30.5,4.8,1.45,.23,1.42,1.54)
    flex(a,"flex",[(18.0,29.5,1.1),(18.0,31.5,1.2),(20.9,34,1.05)],4.5)
    pin_array(a,20.9,34,3.5,1.6,1.18,8)
    for x in (-15,15):
        a.panel("foil",x,-52.3,8.0,4.2,.8,-1.2,-.98,.07)
        coat_sheet(a,"wrap",x,-53.3,7.0,1.4,.3,-.98)
    # Generic descriptive label - no copied logos nor fictional capacity/cert marks.
    laser_label(a,"LI-ION", -21.3,7.1,1.57,4.1,"ink")
    laser_label(a,"RECHARGEABLE CELL",-21.2,1.6,1.57,1.65,"ink")
    laser_label(a,"DISCONNECT BEFORE SERVICE",-21.1,-3,1.57,1.3,"ink")
    laser_label(a,"DO NOT PUNCTURE / BEND",-21.1,-6,1.57,1.27,"ink")
    laser_label(a,"GENERIC STRUCTURE",-21.1,-12,1.57,1.25,"ink")
    a.hatch("ink",[(-21,-10),(21,-10)],.14,1.56)
    for i in range(51):
        x=-21.1+i*.54
        width=(.10,.17,.27)[(i*13)%3]
        a.hatch("ink",[(x,-27),(x,-20)],width,1.57)
    laser_label(a,"PACK  /  SERVICE  R3",-21,-31.1,1.57,1.5,"ink")
    # Pull tabs are physically attached to the folded edge; highlighted copper polyimide.
    a.panel("flex",-18,-50.6,11.4,5.2,1.0,1.40,1.57,.045)
    laser_label(a,"PULL",-21.2,-51.9,1.58,1.52,"ink")
    a.finish()

def camera_module(mats):
    clear_part("rear-camera")
    a=assembly("rear-camera","Triplet camera modules: frame, barrel shoulders, retaining rings and flex",mats)
    # Each lens has an individual holder with a screw tab, compact shoulder and concentric
    # AR glass surfaces. Geometry differs by focal class, not repeated identical squares.
    for idx,(x,z,r) in enumerate(((-24.5,64,4.4),(-24.5,54.6,4.2),(-14.5,60,4.35))):
        base=-1.80; top=1.96
        a.panel("cast",x,z,2*r+1.7,2*r+1.8,1.0,base,-.29,.22)
        rectangular_ring(a,"machined",x,z,2*r+1.32,2*r+1.32,.85,.68,-.43,-.08)
        a.panel("black",x,z,2*r+.6,2*r+.6,.62,-.34,.40,.15)
        for level,radius,inner in ((.22,r,r*.86),(.71,r*.94,r*.80),(1.42,r*.89,r*.73)):
            ring(a,"black",x,z,radius,inner,level,level+.60,48)
        ring(a,"machined",x,z,r*.87,r*.81,1.99,2.18,48)
        ring(a,"black",x,z,r*.81,r*.64,2.09,2.23,48)
        for i in range(5):
            rradius=r*.63-i*.25
            ring(a,"optic2",x,z,rradius,rradius-.19,2.16-i*.03,2.20-i*.03,48)
        a.slab("optics",circle(x,z,r*.35,48),1.90,2.04,.07)
        a.slab("optic2",circle(x-.15,z+.12,r*.14,32),2.02,2.11,.04)
        for dx,dz in ((-r-.55,r*.7),(r+.55,-r*.62)):
            a.slab("cast",circle(x+dx,z+dz,.94),-.95,-.35,.12)
            screw(a,x+dx,z+dz,.58,-.31)
        # Compact sensor package on opposite side of lens body.
        a.panel("black",x,z,4.8,4.8,.56,base-.25,base+.03,.06)
    for points,width in (([(-19.4,64,-.25),(-16.9,66,-.1),(-13,66,.11),(-10,63,.16),(-9,58,.18)],3.6),
                         ([(-20,54,-.18),(-18,51,.0),(-13,48,.21),(-9,46,.27),(-4,44,.32)],4.4)):
        flex(a,"flex",points,width)
        end=points[-1]
        pin_array(a,end[0],end[1],width*.81,1.35,end[2]+.15,12)
    a.finish()

def charging(mats,k,avail):
    clear_part("charging-port")
    a=assembly("charging-port","USB-C daughterboard with fine passives and interconnect flex",mats)
    outline=[(-28,-72.8),(28,-72.8),(28,-71.2),(14,-71.2),(12.2,-69.2),
             (12.2,-56.5),(4,-55.3),(-9,-55.3),(-12.5,-59),(-12.5,-68),
             (-16,-70.9),(-28,-70.9)]
    a.slab("pcb",outline,-1.2,-.51,.075)
    for x,z,p,rot,scale in ((-8,-65,"QFN32",0,.66),(7.5,-62.5,"SOT23",0,.90),(8,-67,"SOT23",90,.87)):
        place(a,k,avail,p,x,z,-.50,rot,scale)
    for i in range(8):
        for j in range(2):
            x=-9.7+i*2.46; z=-57-j*1.5
            place(a,k,avail,"R0402" if (i+j)%2 else "C0402",x,z,-.48,0,1)
    for i in range(6):
        x=-11.4+4.53*i
        a.hatch("trace",[(x,-60),(x,-61.3),(x+.8,-62.1)],.10,-.485)
    for x,z in ((-10.6,-68.6),(10.1,-69.8)):
        ring(a,"gold",x,z,1.3,.64,-.50,-.44)
        screw(a,x,z,.88,-.41)
    # Explicit true USB port socket: hollow rounded frame faces bottom along Z
    # (KiCad generic through board model is used only if it fits this thin shell).
    if "USBC" in avail:
        place(a,k,avail,"USBC",0,-70.6,-.50,0,.74)
    else:
        # Swept shape with an open cavity, formed steel wall and tongue.
        outer=rr(0,0,9.5,2.72,1.23); inner=rr(0,0,8.7,1.93,.91)
        verts=[(x,z,h) for ringpts,z in ((outer,-73.2),(outer,-70),(inner,-70),(inner,-73.2)) for x,h in ringpts]
        n=len(outer); faces=[]
        for i in range(4):
            for j in range(n):
                faces.append((i*n+j,i*n+(j+1)%n,((i+1)%4)*n+(j+1)%n,((i+1)%4)*n+j))
        a.mesh("machined",verts,faces)
        a.panel("black",0,-70.4,7.8,2.5,.35,-.4,.48,.08)
        a.panel("black",0,-72.4,7.05,1.45,.15,-.23,.23,.07)
        pin_array(a,0,-72.3,6.2,.92,.23,12)
        FALLBACK["USBC"]=1
    # Two folded FPC connections span battery to mainboard, independent of battery so they
    # can be selected with the daughterboard and the battery remains a real removable part.
    cable_paths=[([(-8.8,-56,.0),(-8.8,-52,.9),(-13.2,-45,1.74),(-13.6,-25,1.74),
                    (-13.6,-9,1.74),(-9.0,2,1.74),(-8.7,20,1.74),(-10,30,1.43),(-10,33.6,.44)],6.9),
                 ([(8.7,-55,.0),(9,-51.8,.9),(13,-45,1.74),(13.5,-18,1.74),
                   (13.5,2,1.74),(11.6,15,1.74),(10,25,1.74),(10,35,.52)],6.2)]
    for points,width in cable_paths:
        flex(a,"flex",points,width)
        flex(a,"black",[(x,z,h+.13) for x,z,h in points],width-.42)
        for idx in range(9):
            delta=(idx-4)*.39
            for seq in (points[:3],points[-3:]):
                flex(a,"copper",[(x+delta,z,h+.145) for x,z,h in seq],.11)
        for x,z,h in (points[0],points[-1]):
            a.panel("steel",x,z,width+1.0,2.8,.38,h+.01,h+.32,.06)
            pin_array(a,x,z,width*.77,1.1,h+.34,16)
    for x,z in ((-15,-23),(10,-20),(-11,13),(10,15)):
        laser_label(a,"MAIN" if z>0 else "SUB",x,z,2.01,1.28,"ink")
        # small arrow geometry
        a.slab("ink",[(x+.35,z+2),(x+1.4,z+3.1),(x+2.45,z+2),
                    (x+1.7,z+2),(x+1.7,z+.7),(x+1.1,z+.7),(x+1.1,z+2)],1.996,2.018)
    laser_label(a,"PORT 03",-10,-68,.05,.83)
    a.finish()

def speakers_motor_buttons(mats):
    clear_part("speaker-module")
    a=assembly("speaker-module","Loudspeaker enclosure and acoustic vent matrix",mats)
    outline=[(14,-71),(27,-71),(30,-68),(30,-57),(24,-55),(18,-55),(18,-60),(14,-61)]
    a.slab("black",outline,-1.57,.76,.30)
    a.panel("cast",23,-62.3,11.6,11.4,2.1,.68,1.06,.14)
    rectangular_ring(a,"black",23,-62.3,9.8,9.2,2.0,1.08,1.02,1.22)
    a.panel("graphite",23,-62.3,7.8,7.2,1.1,1.02,1.18,.08)
    rectangular_ring(a,"steel",23,-62.3,6.6,6.0,1.6,.3,1.17,1.32)
    for idx in range(8):
        for j in range(5):
            ring(a,"black",20.6+idx*.69,-64.2+j*.94,.23,.13,1.30,1.43,12)
    for x,z in ((16,-69.3),(27.7,-57.8)):
        screw(a,x,z,.79,.75)
    a.panel("flex",16.6,-59.9,4.4,2.8,.5,.48,.66,.08)
    pin_array(a,16.6,-59.9,3.5,1.3,.68,6)
    a.finish()
    clear_part("haptic")
    a=assembly("haptic","Linear haptic motor casing, end caps and lead",mats)
    a.panel("machined",-21.5,-63,16.4,10.7,1.8,-1.24,1.3,.32)
    rectangular_ring(a,"steel",-21.5,-63,15.2,9.5,1.5,.57,1.2,1.52)
    a.panel("graphite",-21.5,-63,13.7,7.9,1.18,1.35,1.56,.12)
    for x in (-28.2,-14.8):
        a.panel("cast",x,-63,1.0,7.6,.47,-.8,1.47,.13)
    a.panel("black",-21.5,-63,7.9,3.0,.65,1.54,1.66,.045)
    laser_label(a,"LINEAR",-24.4,-63.45,1.69,1.13,"ink")
    flex(a,"flex",[(-17,-62,.97),(-14.8,-58.8,.76),(-12.8,-56.7,.82)],3.1)
    pin_array(a,-12.8,-56.7,2.7,.91,1.01,8)
    a.finish()
    clear_part("front-camera")
    a=assembly("front-camera","Front sensor optics and module bracket",mats)
    a.panel("cast",10.9,66.0,8.3,7.8,.96,-.7,.67,.16)
    a.panel("black",11.0,66,7.1,6.8,.70,.55,1.22,.17)
    ring(a,"black",11,66,2.55,2.0,1.19,1.70,40)
    ring(a,"steel",11,66,2.18,1.91,1.62,1.79,40)
    a.slab("optics",circle(11,66,1.79,40),1.67,1.76,.04)
    a.slab("optic2",circle(11.1,65.9,.77,32),1.76,1.81,.02)
    flex(a,"flex",[((8.8),63.4,.3),(7.6,60.9,.45),(5,59.5,.52)],3.1)
    pin_array(a,5,59.5,2.8,1.1,.69,10)
    a.finish()
    clear_part("speaker")
    a=assembly("speaker","Earpiece receiver and metal grille",mats)
    a.panel("black",-2.8,67.1,10.8,5.4,1.0,-.71,.74,.16)
    rectangular_ring(a,"machined",-2.8,67.1,9.1,3.65,1.03,.43,.71,.92)
    for i in range(13):
        for j in range(2):
            ring(a,"black",-6.7+i*.65,66.72+j*.7,.18,.10,.89,.97,12)
    a.panel("flex",-2.5,64.1,4,1.5,.3,.28,.46,.06)
    pin_array(a,-2.5,64.1,3.4,.92,.48,7)
    a.finish()
    clear_part("buttons")
    a=assembly("buttons","Side rocker caps, switch domes and routed switch flex",mats)
    for x,z,h in ((-35.7,28,11.5),(-35.7,42,11.5),(35.6,31,17.5)):
        a.panel("steel",x,z,1.16,h,.53,-1.5,1.4,.31)
        local=x*.91
        a.panel("black",local,z,1.75,h+2.8,.50,-1.25,.48,.15)
        for i in (-1,1):
            ring(a,"gold",local,z+i*h*.27,.71,.43,.47,.67,20)
    wire(a,"flex",[(-32.5,21,.0),(-32.5,34,.0),(-32.5,51,.0),(-29.8,53,.2)],.24)
    wire(a,"flex",[(32.3,19,.05),(32.3,32,.05),(32.3,41,.05),(29.5,44,.2)],.22)
    a.finish()

def camera_at(scene,name,target,direction,scale):
    cam=bpy.data.objects.new(name,bpy.data.cameras.new(name)); scene.collection.objects.link(cam)
    aim=Vector(target); direction=Vector(direction).normalized()
    cam.location=aim+direction*.47
    cam.rotation_euler=(aim-cam.location).to_track_quat("-Z","Y").to_euler()
    cam.data.type="ORTHO"; cam.data.ortho_scale=scale
    cam.data.lens=45
    scene.camera=cam
    return cam

def studio(out,root,tag):
    scene=bpy.context.scene
    # Lighting scene never exported. Fixed same comparable setups for candidates.
    scene.render.engine="CYCLES"
    scene.cycles.samples=16
    scene.cycles.use_denoising=True
    scene.render.resolution_x=720;scene.render.resolution_y=900
    scene.render.resolution_percentage=100
    scene.world=bpy.data.worlds.new("Studio neutral world")
    scene.world.use_nodes=True
    bg=next(n for n in scene.world.node_tree.nodes if n.type=="BACKGROUND")
    bg.inputs["Color"].default_value=(.42,.44,.47,1)
    bg.inputs["Strength"].default_value=.26
    for name,loc,power,size in (
        ("Key softbox",(-.14,-.25,.20),5.0,.29),
        ("Right stripbox",(.21,-.11,.09),3.0,.22),
        ("Back edge",(.08,.16,.18),4.0,.22)):
        light=bpy.data.objects.new(name,bpy.data.lights.new(name,"AREA"));scene.collection.objects.link(light)
        light.location=loc;light.data.energy=power;light.data.shape="DISK";light.data.size=size
        light.rotation_euler=(-light.location).to_track_quat("-Z","Y").to_euler()
    scene.view_settings.view_transform="AgX"
    scene.view_settings.look="AgX - Medium High Contrast"
    scene.view_settings.exposure=-.18
    scene.render.image_settings.file_format="PNG"
    def render(label,target,dir,scale):
        camera_at(scene,label,target,dir,scale)
        scene.render.filepath=str(out/(tag+"-"+label+".png"))
        bpy.ops.render.render(write_still=True)
    render("assembled",(0,0,0),(.42,-1,.24),.178)
    display=bpy.data.objects["display"]
    for obj in [display]+list(display.children_recursive):obj.hide_render=True
    render("internals",(0,0,0),(.10,-1,.15),.166)
    isolated=[o for p in root.children if p.name!="mainboard" for o in [p]+list(p.children_recursive)]
    flags=[o.hide_render for o in isolated]
    for o in isolated:o.hide_render=True
    render("mainboard",(0,0,.049),(.14,-1,.16),.103)
    for o,hidden in zip(isolated,flags):o.hide_render=hidden
    for obj in [display]+list(display.children_recursive):obj.hide_render=False
    # Stage parts coherently: front-to-back disassembly retains XY registration.
    offsets={"chassis-middle":(.010,.042,-.04),"display":(-.018,-.076,.042),
             "rear-camera":(-.026,-.030,.018),"mainboard":(.010,-.037,.024),
             "battery":(-.004,-.024,-.009),"charging-port":(.002,-.018,-.019),
             "speaker-module":(.019,-.005,-.016),"haptic":(-.016,-.007,-.014),
             "buttons":(.009,.002,0),"front-camera":(.018,-.017,.025),"speaker":(-.008,-.011,.025)}
    centers=[(p,p.location.copy()) for p in root.children]
    for p,pos in centers:p.location=pos+Vector(offsets[p.name])
    render("exploded",(0,0,.009),(.60,-.65,.76),.267)
    for p,pos in centers:p.location=pos

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--input",type=Path,required=True)
    p.add_argument("--output-dir",type=Path,required=True)
    p.add_argument("--baseline",action="store_true")
    p.add_argument("--no-render",action="store_true")
    p.add_argument("--require-components",action="store_true")
    args=p.parse_args(sys.argv[sys.argv.index("--")+1:])
    out=args.output_dir.resolve();out.mkdir(parents=True,exist_ok=True)
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=str(args.input.resolve()))
    root=bpy.data.objects["phone-generic-v2"]
    bpy.context.view_layer.update()
    if args.baseline:
        studio(out,root,"baseline")
        return
    mats=make_materials()
    k=get_kicad();avail=packages_usable(k)
    print("Real KiCad packages:",sorted(avail),flush=True)
    if args.require_components and not {"R0402","C0402","R0603","C0603"}.issubset(avail):
        raise RuntimeError("KiCad production library not prepared.")
    root.name="phone-generic-v3"
    chassis(mats);display(mats);mainboard(mats,k,avail);battery(mats);camera_module(mats)
    charging(mats,k,avail);speakers_motor_buttons(mats)
    # Dark low-profile polymer FPC housing: retain source geometry, recolour locally.
    for name in ("KiCad PLASTIC-WH","KiCad INLINE-ffe"):
        mat=bpy.data.materials.get(name)
        if mat:
            shader=next(n for n in mat.node_tree.nodes if n.type=="BSDF_PRINCIPLED")
            shader.inputs["Base Color"].default_value=(.083,.068,.048,1)
            shader.inputs["Roughness"].default_value=.55
    root["source"]="Tevy CC0 exterior + original generic internal service structure; KiCad library contributors v9.0.0 package geometry if listed on componentUse"
    root["exteriorLicense"]="https://creativecommons.org/publicdomain/zero/1.0/"
    root["license"]="https://creativecommons.org/licenses/by-sa/4.0/"
    root["componentLibraryLicense"]="https://www.kicad.org/libraries/license/"
    root["componentUse"]=str(USED)
    root["genericStructure"]=True
    bpy.context.view_layer.update()
    assert set(o.name for o in root.children)==set(parts_ids)
    assert all(any(m.type=="MESH" or m.type=="FONT" for m in o.children_recursive) for o in root.children)
    bpy.ops.wm.save_as_mainfile(filepath=str(out/"phone-generic-v3.blend"))
    bpy.ops.export_scene.gltf(filepath=str(out/"phone-generic-v3-raw.glb"),export_format="GLB",
                              export_extras=True,export_texcoords=False,export_cameras=False,export_lights=False)
    print("KiCad placement results",USED,"original replacements",FALLBACK,flush=True)
    if not args.no_render:studio(out,root,"candidate")

if __name__=="__main__":main()
