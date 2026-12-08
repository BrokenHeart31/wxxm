"""RC1 tablet v4: non-destructive refinement of verified tablet v3.

Run Blender 4.5 with the v3 blend, then --python this script -- --work <path>.
Gerber texture palette comes from v3-tablet/prepare_board.py. New CM4 markings,
films, seals and connector details are original generic service illustrations;
no reference photographs or unlicensed meshes are incorporated.
"""
import argparse
import importlib.util
import json
import math
from pathlib import Path
import sys

import bpy
import bmesh
import numpy as np

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("v3_tablet", HERE / "v3-tablet" / "build.py")
v3 = importlib.util.module_from_spec(spec)
spec.loader.exec_module(v3)
A = v3.RearAssembly
mobile = v3.mobile


def shader(mat):
    return next(n for n in mat.node_tree.nodes if n.type == "BSDF_PRINCIPLED")


def image_data(name, array, work):
    """Write packed linear-data PNG; no undocumented image dependencies."""
    h, w, _ = array.shape
    im = bpy.data.images.new(name, width=w, height=h, alpha=False, float_buffer=False)
    im.colorspace_settings.name = "Non-Color"
    pixels = np.ones((h, w, 4), dtype=np.float32)
    pixels[:, :, :3] = array
    im.pixels.foreach_set(pixels.ravel())
    im.filepath_raw = str(work / (name + ".png"))
    im.file_format = "PNG"
    im.save()
    im.pack()
    return im


def packed_mr(mat, im):
    ns, links = mat.node_tree.nodes, mat.node_tree.links
    tex = ns.new("ShaderNodeTexImage")
    tex.image, tex.label = im, "Packed linear: G roughness, B metallic"
    split = ns.new("ShaderNodeSeparateColor")
    links.new(tex.outputs["Color"], split.inputs["Color"])
    links.new(split.outputs["Green"], shader(mat).inputs["Roughness"])
    links.new(split.outputs["Blue"], shader(mat).inputs["Metallic"])


def board_pbr(work, report):
    for name, side in (("CutiePi top fabricated artwork", "top"),
                       ("CutiePi bottom fabricated artwork", "bottom")):
        mat = bpy.data.materials[name]
        source = next(n.image for n in mat.node_tree.nodes if n.type == "TEX_IMAGE")
        w, h = source.size
        raw = np.empty(w*h*4, dtype=np.float32)
        source.pixels.foreach_get(raw)
        rgb = raw.reshape(h, w, 4)[:, :, :3]
        r, g, b = [rgb[:, :, i] for i in range(3)]
        # v3 palette: mask 29/35/34; copper-under-mask 45/50/43;
        # solder-mask opening 167/148/104; silk 195/201/189.
        # Ratio tests work for both sRGB storage and decoded linear values.
        pad = (r > 1.08*g) & (g > 1.17*b) & (r > .20)
        silk = (r > .44) & ~pad
        a = np.ones((h, w, 3), dtype=np.float32)
        a[:, :, 1] = np.where(pad, .28, np.where(silk, .76, .52))
        a[:, :, 2] = np.where(pad, .88, np.where(silk, 0., .035))
        packed_mr(mat, image_data("carrier-"+side+"-metal-rough", a, work))
        report[side] = {"size": [w, h], "plated_pixels": int(pad.sum()),
                        "silkscreen_pixels": int(silk.sum())}
        assert pad.any() and silk.any(), "Gerber classification has no pads/silk"


def planar_uv(obj, name):
    # UVs are physical millimeter-scale planar film coordinates, not photographs.
    uv = obj.data.uv_layers.new(name=name)
    for face in obj.data.polygons:
        for i in face.loop_indices:
            p = obj.data.vertices[obj.data.loops[i].vertex_index].co
            # Box projection on the thin side walls avoids degenerate tangent
            # triangles while keeping the primary plane at physical scale.
            axis=max(range(3),key=lambda a:abs(face.normal[a]))
            u,v= ((p.y,p.z) if axis==0 else (p.x,p.z) if axis==1 else (p.x,p.y))
            uv.data[i].uv = (u*24.,v*24.)


def film_finish(obj, mat, work, kind, seed):
    # Low-amplitude, periodic brushed/tooling or laminate grain. PBR normal and
    # roughness channels survive glTF export; no procedural-only Blender nodes.
    rng = np.random.default_rng(seed)
    n = 128
    grid = rng.normal(0, 1, (n,n))
    if kind == "brush":
        grid = .78*rng.normal(0,1,(n,1)) + .22*grid
        rough = .40 + .038*np.tanh(grid)
        metal = .77
        amp = .045
    else:
        grid = .55*grid + .22*np.roll(grid,1,axis=0) + .23*np.roll(grid,1,axis=1)
        rough = .43 + .055*np.tanh(grid)
        metal = .035
        amp = .024
    mr = np.stack((np.ones_like(grid),rough,np.full_like(grid,metal)),axis=2)
    packed_mr(mat, image_data(kind+"-mr",mr,work))
    gx, gy = (np.roll(grid,-1,axis=1)-np.roll(grid,1,axis=1))*amp, (np.roll(grid,-1,axis=0)-np.roll(grid,1,axis=0))*amp
    normal = np.stack((-gx,-gy,np.ones_like(grid)),axis=2)
    normal /= np.linalg.norm(normal,axis=2,keepdims=True)
    tex = mat.node_tree.nodes.new("ShaderNodeTexImage")
    tex.image = image_data(kind+"-normal",normal*.5+.5,work)
    norm = mat.node_tree.nodes.new("ShaderNodeNormalMap")
    norm.inputs["Strength"].default_value = .35
    links=mat.node_tree.links
    links.new(tex.outputs["Color"],norm.inputs["Color"])
    links.new(norm.outputs["Normal"],shader(mat).inputs["Normal"])
    obj.data.materials.clear()
    obj.data.materials.append(mat)
    # Blender's tangent-space export supports tris and quads only. Split only
    # n-gons, retaining the original pouch shape and smooth sidewalls.
    if any(len(face.vertices) > 4 for face in obj.data.polygons):
        bm = bmesh.new()
        bm.from_mesh(obj.data)
        bmesh.ops.triangulate(bm, faces=[face for face in bm.faces if len(face.verts) > 4])
        bm.to_mesh(obj.data)
        bm.free()
        obj.data.update()
    planar_uv(obj,"Film grain coordinates")


def ring(a, mat, x,z,w,h,r,width,low,high):
    a.ring(mat,mobile.rounded_rectangle(x,z,w,h,r),
           mobile.rounded_rectangle(x,z,w-2*width,h-2*width,max(.05,r-width)),
           low,high)


def details(materials):
    # CAD-inspected top planes and component bounding boxes are in mm:
    # processor lid 3.76..5.11; BGA top 3.35; RF top 4.53; QFN top 4.13.
    b=A("CM4 original laser markings and package retaining seams",bpy.data.objects["mainboard"],materials)
    b.label("COMPUTE",-58.2,-16.1,5.145,2.0,"etch")
    b.label("MODULE 4",-58.2,-18.9,5.145,1.8,"etch")
    b.label("SoC / SERVICE",-58.2,-21.0,5.145,1.03,"etch")
    b.panel("etch",-69.8,-12.0,.6,.58,.12,5.11,5.145)
    b.label("MEMORY",-58.7,-2.7,3.395,1.4,"print")
    b.label("BGA",-58.7,-4.6,3.395,1.05,"print")
    b.label("RF MODULE",-47.1,-34.0,4.65,1.3,"etch")
    b.label("SHIELDED",-47.1,-36.0,4.65,1.0,"etch")
    b.label("I/O",-44.3,-8.4,4.175,1.45,"print")
    ring(b,"steel",-52.77,-35.04,13.6,10.9,.6,.24,4.49,4.61)
    b.panel("shield",-52.77,-35.04,12.95,10.25,.55,4.53,4.61,.02)
    # Only known CM4 mounting-hole locations (from v3 CAD inspection).
    for x,z in ((-78.4,-47.1),(-43.1,-47.1),(-78.4,3.3),(-43.1,3.3)):
        b.ring("steel",mobile.circle(x,z,1.38),mobile.circle(x,z,.73),2.78,2.92)
    for x,z in ((-74.9,-24),(-74.9,-23),(-53.9,-44.3),(-52.8,-44.3),(-48.6,-17.8),(-47.4,-17.8)):
        b.ring("gold",mobile.circle(x,z,.27),mobile.circle(x,z,.10),2.735,2.765)
    b.label("CM4 / SERVICE",-62,-43.7,2.795,1.00,"print")
    for x in (-72.5,-70.8,-69.1,-67.4):
        for z in (-25.8,-26.9,-28.0):
            b.ring("gold",mobile.circle(x,z,.21),mobile.circle(x,z,.095),2.735,2.79)
    for x in (-55.4,-53.7,-52.0,-50.3):
        for z in (-20.0,-21.1,-22.2):
            b.ring("trace",mobile.circle(x,z,.19),mobile.circle(x,z,.09),2.735,2.775)
    b.finish()

    # Keep the existing CAD ports, add original stamping details inside their
    # envelopes (the carrier's left edge is x=-101.47mm).
    ions=A("Edge connector original stamping and retention tabs",bpy.data.objects["mainboard"],materials)
    for x,z,w,h,y in ((-96.22,17.66,10.4,14.65,3.84),(-98.65,-19.64,6.65,5.8,3.00),
                      (-79.72,57.3,12.25,13.7,1.93)):
        for dz in (-h*.33,h*.33):
            ions.panel("etch",x,z+dz,w*.46,.18,.06,y+.003,y+.023)
            ions.panel("shield",x+w*.31,z+dz,.94,.75,.11,y+.004,y+.026)
        for dx in (-w*.29,w*.29):
            ions.panel("etch",x+dx,z,.72,1.68,.16,y+.004,y+.021)
    ions.finish()
    port=A("USB-C shell stamped retaining seam",bpy.data.objects["charging-port"],materials)
    for z in (-5.4,-.2):
        port.panel("etch",-98.52,z,4.25,.18,.07,3.19,3.213)
    port.panel("shield",-97.7,-2.84,1.6,2.2,.23,3.19,3.218)
    port.finish()

    battery=A("Battery original laminated seams, protection tabs and markings",bpy.data.objects["battery"],materials)
    # Existing cell matte wrap top y=4.05; rolled foil y=3.63.
    for x in (.45,55.55):
        battery.panel("seal",x,5.7,.8,99,.25,4.05,4.13,.025)
    for z in (-45.8,53.5):
        battery.panel("seal",28,z,52,1.0,.35,4.05,4.13,.025)
    battery.panel("seal",28,-37.7,51.5,.33,.14,4.057,4.13,.018)
    battery.label("PULL TABS  /  SERVICE",45,-36.0,4.20,1.6,"print")
    for x in (16.,25.,34.):
        battery.panel("amber",x,-41.2,4.65,5,.6,4.192,4.23,.012)
        battery.panel("etch",x,-41.2,2.8,.28,.10,4.23,4.244)
    for x in (15,18,21):
        battery.panel("gold",x,57.2,1.0,3.6,.15,4.176,4.22,.012)
    for z in (62.1,):
        battery.panel("seal",12.4,z,4.1,1.7,.35,2.15,3.05,.1)
    battery.finish()
    # Reduce v3 floating printed text to sit physically on the laminate.
    for ob in bpy.data.objects["Rolled pouch seal, laminate wrap and folded tabs"].children:
        if ob.type=="FONT": ob.location.y=.00416

    display=A("Display backfilm edge bond and generic flex traces",bpy.data.objects["display"],materials)
    ring(display,"seal",2,7,184.5,103.5,2.5,.68,-2.275,-2.225)
    for x in (-89.,93.):
        for z in (-35.,-10.,15.,40.):
            display.panel("amber",x,z,4.3,2.1,.38,-2.20,-2.12,.025)
    for z in (-36.,44.):
        display.panel("metalfilm",-12,z,146.,1.2,.3,-2.195,-2.151,.012)
    display.label("DISPLAY MODULE / REAR FILM",46,-15,-2.13,1.75,"print")
    display.label("SERVICE STRUCTURE",46,-18,-2.13,1.25,"print")
    display.panel("amber",-51.8,2.4,13.4,9.0,1.2,-2.12,-2.06,.02)
    for i in range(12):
        display.panel("trace",-57.1+i*.82,2.4,.21,7.7,.055,-2.059,-2.047,.003)
    display.finish()

    # Camera connector geometry was sourced from mechanical CAD; this original
    # illustrative flex follows the v3 socket route to the 31-position port J21.
    # Route along battery rear face on low-profile film, no through-wall cable.
    camera=A("Illustrative camera flex continuation to carrier J21",bpy.data.objects["rear-camera"],materials)
    path=[(71,27,1.72),(65,17,1.74),(59,7,3.8),(54,5,4.14),(40,5,4.15),
          (1,5,4.15),(-4,6,3.0),(-7,24,2.1),(-13.5,28.1,1.38)]
    # A lower-chroma polyimide coverlay is used for the long harness.
    camera.materials=dict(materials)
    camera.materials["flex"]=materials["harness"]
    v3.upgrade.ribbon(camera,path,3.8,.12)
    camera.panel("seal",24,5,5.5,6.3,.6,4.28,4.39,.02)
    camera.finish()


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work",type=Path,required=True)
    parser.add_argument("--render",action="store_true")
    args=parser.parse_args(sys.argv[sys.argv.index("--")+1:])
    work=args.work.resolve()
    work.mkdir(parents=True,exist_ok=True)
    root=bpy.data.objects["tablet-generic-v3"]
    root.name="tablet-generic-v4"
    original_ids=sorted(c.name for c in root.children)
    materials={}
    for key,finish in v3.FINISHES.items():
        matches=[m for m in bpy.data.materials if m.name==finish[0]]
        materials[key]=matches[0] if matches else mobile.material(*finish)
    for key,finish in {
        "etch":("Low-contrast laser etched metal",(.15,.16,.165),.54,.48),
        "print":("Subtle electronics ink legends",(.40,.42,.38),.73,.0),
        "seal":("Bonded dark film and Kapton adhesive seam",(.05,.052,.054),.60,.02),
        "harness":("Dark amber multiconductor ribbon",(.24,.091,.026),.42,.21),
        "metalfilm":("Laminated display shielding edges",(.37,.39,.40),.44,.78)
    }.items():
        materials[key]=mobile.material(*finish)
    report={"GerberPBR":{}}
    board_pbr(work, report["GerberPBR"])
    film_finish(bpy.data.objects["Rolled pouch seal, laminate wrap and folded tabs wrap"],
        mobile.material("Graphite laminate fine grain",(.026,.029,.031),.42,.035),work,"laminate",71)
    film_finish(bpy.data.objects["Thermal spreader removed with cover shield"],
        mobile.material("Fine brushed spreader",(.40,.43,.44),.40,.77),work,"brush",111)

    details(materials)
    root["revision"]="generic-v4"
    root["sourceType"]="Generic repair structure; true CutiePi mechanics and CAM/SMT; original illustrative CM4 markings, flex paths and film finishes"
    root["PBRSource"]="CutiePi v2.3 real mask openings/silk color registration; independent generated laminate and metal grain"
    bpy.context.view_layer.update()
    assert sorted(c.name for c in root.children)==original_ids
    report["children"]=original_ids
    report["meshObjects"]=sum(o.type=="MESH" for o in root.children_recursive)
    report["meshFaces"]=sum(len(o.data.polygons) for o in root.children_recursive if o.type=="MESH")
    for o in bpy.context.scene.objects:
        o.select_set(False)
    root.select_set(True)
    bpy.context.view_layer.objects.active=root
    bpy.ops.wm.save_as_mainfile(filepath=str(work/"tablet-generic-v4.blend"))
    bpy.ops.export_scene.gltf(filepath=str(work/"tablet-uncompressed.glb"),export_format="GLB",
        export_extras=True, export_texcoords=True,export_tangents=True,export_cameras=False,export_lights=False)
    (work/"build-report.json").write_text(json.dumps(report,indent=2))
    print(json.dumps(report),flush=True)
    if args.render:
        v3.render_scene(root,work)


if __name__=="__main__":
    main()
