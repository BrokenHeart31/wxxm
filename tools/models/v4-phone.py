"""Upgrade the editable v3 generic handset with original manufactured-surface detail.

No manufacturer's PCB artwork, photos or unlicensed CAD are used.  The raster PCB
art is visually designed around the *actual* existing package centres; it is not a
functional electrical netlist.  All physical nodes and inherited provenance survive.

Blender -b phone-generic-v3.blend --python-exit-code 1 --python tools/models/v4-phone.py -- --output-dir ...
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import math
import random
import struct
import sys
import zlib
from pathlib import Path

import bpy
import numpy as np
from mathutils import Vector

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('handset_v3', HERE / 'v3-phone.py')
v3 = importlib.util.module_from_spec(spec)
spec.loader.exec_module(v3)

OUTLINE_TAIL = [(-28,-72.8),(28,-72.8),(28,-71.2),(14,-71.2),(12.2,-69.2),
                (12.2,-56.5),(4,-55.3),(-9,-55.3),(-12.5,-59),(-12.5,-68),
                (-16,-70.9),(-28,-70.9)]
SHIELD = [(-7,38),(-7,43),(-3,43),(-3,50),(11,50),(11,47),
          (16,47),(16,39),(13,36.7),(-4,36.7)]


def write_png(path, pixels):
    """Small dependency-free RGB PNG.  Store explicit sRGB artwork (not source imagery)."""
    h, w, _ = pixels.shape
    def chunk(tag, data):
        return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data) & 0xffffffff)
    body = b''.join(b'\x00' + pixels[row].tobytes() for row in range(h))
    path.write_bytes(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>2I5B', w, h, 8, 2, 0, 0, 0)) +
                     chunk(b'IDAT', zlib.compress(body, 9)) + chunk(b'IEND', b''))


class Artwork:
    """Raster strokes in board-space millimetres, no dependence on proprietary textures."""
    def __init__(self, bounds, width, height, seed):
        self.x0,self.x1,self.z0,self.z1 = bounds
        self.w,self.h = width,height
        self.rng = random.Random(seed)
        rng = np.random.default_rng(seed)
        # Mild mottled mask colour, not a noisy photographic overlay.
        tex = np.zeros((height,width,3), np.int16) + (18,61,60)
        tex += rng.integers(-1,2,(height,width,1),dtype=np.int16)
        self.tex = tex.astype(np.uint8)

    def pix(self,x,z):
        return ((x-self.x0)/(self.x1-self.x0)*(self.w-1), (self.z1-z)/(self.z1-self.z0)*(self.h-1))

    def line(self, path, colour, thickness=.10):
        rr = max(.55, thickness * self.w / (self.x1-self.x0)*.5)
        for p0,p1 in zip(path,path[1:]):
            x0,y0=self.pix(*p0); x1,y1=self.pix(*p1)
            lx=max(0,int(math.floor(min(x0,x1)-rr-1)));rx=min(self.w,int(math.ceil(max(x0,x1)+rr+1)))
            ly=max(0,int(math.floor(min(y0,y1)-rr-1)));ry=min(self.h,int(math.ceil(max(y0,y1)+rr+1)))
            if lx>=rx or ly>=ry: continue
            yy,xx=np.ogrid[ly:ry,lx:rx]
            dx,dy=x1-x0,y1-y0
            t=np.clip(((xx-x0)*dx+(yy-y0)*dy)/max(.0001,dx*dx+dy*dy),0,1)
            dist2=(xx-(x0+t*dx))**2+(yy-(y0+t*dy))**2
            sub=self.tex[ly:ry,lx:rx]
            sub[dist2<=rr*rr]=colour

    def dot(self,x,z,r,colour):
        self.line([(x,z),(x,z)],colour,2*r)

    def rect(self,x,z,w,d,colour):
        a,b=self.pix(x-w/2,z+d/2); c,e=self.pix(x+w/2,z-d/2)
        lx=max(0,int(a));rx=min(self.w,int(math.ceil(c)));ly=max(0,int(b));ry=min(self.h,int(math.ceil(e)))
        if lx<rx and ly<ry:self.tex[ly:ry,lx:rx]=colour

    def border(self,x,z,w,d,colour,thickness=.08):
        p=[(x-w/2,z-d/2),(x+w/2,z-d/2),(x+w/2,z+d/2),(x-w/2,z+d/2)]
        self.line(p+[p[0]],colour,thickness)

    def via(self,x,z,r=.13):
        self.dot(x,z,r,(151,111,47)); self.dot(x,z,r*.45,(15,35,35))


def body_islands(part):
    """Locate real KiCad moulded bodies on the source board, grouped by vertex connectivity.

    V3 batches meshes by material; islands are recovered without an invented footprint list.
    """
    result=[]
    for obj in part.children_recursive:
        if obj.type!='MESH' or not obj.data.materials:continue
        mat=obj.data.materials[0].name
        if not mat.startswith(('KiCad IC-BODY','KiCad CAP-CERAMIC','KiCad RES-SMD','KiCad PLASTIC')):continue
        v=obj.data.vertices
        parents=list(range(len(v)))
        def get(i):
            while parents[i]!=i:
                parents[i]=parents[parents[i]];i=parents[i]
            return i
        for e in obj.data.edges:
            a,b=(get(i) for i in e.vertices)
            if a!=b:parents[b]=a
        groups={}
        for i,p in enumerate(v):
            world=obj.matrix_world@p.co; key=get(i);x,z=world.x*1000,world.z*1000
            b=groups.setdefault(key,[x,x,z,z,0]);b[0]=min(x,b[0]);b[1]=max(x,b[1]);b[2]=min(z,b[2]);b[3]=max(z,b[3]);b[4]+=1
        for lo,hi,b,t,n in groups.values():
            if n<8 or hi-lo<.18 or t-b<.12:continue
            result.append(((lo+hi)*.5,(b+t)*.5,hi-lo,t-b,mat))
    return sorted(result)


def board_artwork(out, label, part, board, outline, bounds, resolution):
    art=Artwork(bounds,*resolution,361 if label=='logic' else 731)
    actual=body_islands(part)
    used=[]
    trace=(32,91,78); trace2=(65,130,105); gold=(191,148,70); silk=(169,175,150)
    def interior(x,z):
        return all(v3.in_polygon(x+dx,z+dz,outline) for dx,dz in [(.15,.15),(-.15,.15),(.15,-.15),(-.15,-.15)])
    def free(x,z,extra=.1):
        return interior(x,z) and not any(abs(x-u)<w/2+extra and abs(z-v)<h/2+extra for u,v,w,h,_ in actual)
    # Short board-level fan-out groups anchored to real packages; deliberately no netlist claim.
    for idx,(x,z,w,d,kind) in enumerate(actual):
        if not interior(x,z) or (label=='logic' and v3.in_polygon(x,z,SHIELD)):continue
        if any(abs(x-u)<.15 and abs(z-v)<.15 for u,v in used):continue
        used.append((x,z))
        if w>.8 and d>.8:
            art.border(x,z,w+.28,d+.28,silk,.055)
        # Fine-pitch copper lands and staggered escapes surrounding chip bodies.
        if kind.startswith(('KiCad IC-BODY','KiCad PLASTIC')):
            for axis,dim,cross in [(0,w,d),(1,d,w)]:
                n=max(2,min(14,int(dim/.47)))
                for side in (-1,1):
                    for j in range(n):
                        shift=(j-(n-1)*.5)*.43
                        if axis==0:
                            p0=(x+shift,z+side*(cross/2+.07));p1=(x+shift,z+side*(cross/2+.56));p2=(p1[0]+.25*((j%3)-1),p1[1]+side*.28);p3=(p2[0],p2[1]+side*.48)
                        else:
                            p0=(x+side*(cross/2+.07),z+shift);p1=(x+side*(cross/2+.56),z+shift);p2=(p1[0]+side*.28,p1[1]+.25*((j%3)-1));p3=(p2[0]+side*.48,p2[1])
                        if interior(*p0) and free(*p1,.02):
                            art.line([p0,p1],gold,.15)
                            if free(*p2) and free(*p3):
                                art.line([p1,p2,p3],trace2,.072);art.via(*p3,.12)
        else:
            direction=(1,0) if w>=d else (0,1)
            span=(w if w>=d else d)/2
            for sign in (-1,1):
                p0=(x+direction[0]*span*sign,z+direction[1]*span*sign)
                p1=(p0[0]+direction[0]*.43*sign,p0[1]+direction[1]*.43*sign)
                p2=(p1[0]+direction[0]*.28*sign+direction[1]*.29,p1[1]+direction[1]*.28*sign+direction[0]*.29)
                if free(*p1,.028):
                    art.line([p0,p1],gold,.22)
                    if free(*p2):art.line([p1,p2],trace2,.077);art.via(*p2,.11)
        # White pin-one and reference marker, kept small and subordinate to geometry.
        if idx%4==0 and free(x-w/2-.22,z-d/2-.20):art.dot(x-w/2-.22,z-d/2-.20,.10,silk)

    # A handful of coherent parallel tracks routed in clear lanes rather than random decoration.
    lanes=[[(8,58.4),(8.0,57.6),(9.7,55.9),(9.7,53.0)],[(17.8,55),(16.8,54),(16.8,51.7)],
           [(-29.4,46),(-28.3,44.9),(-22.3,44.9)],[(31,64),(31,49.9),(30.1,49)]] if label=='logic' else \
          [[(-11.8,-62),(-10.7,-63.1),(-10.7,-67)],[(10.8,-57.3),(10.8,-66.8),(9,-68.6)],
           [(-10,-55.8),(-7.8,-55.8),(-7.1,-56.5)]]
    for path in lanes:
        for j in range(4):
            lane=[(a+j*.14,b+j*.18) for a,b in path]
            # Drop any segment whose mid-point intersects a physical package.
            for a,b in zip(lane,lane[1:]):
                if free(*a) and free(*b) and free((a[0]+b[0])/2,(a[1]+b[1])/2):art.line([a,b],trace,.065)

    # Test-pad rows and paired plated blind vias placed only in uncovered solder mask.
    candidates=[(-28.4,44),(-19,34.2),(-3.8,55.8),(7.3,52.2),(19,58.4),(29.9,47),
                (30.4,61), (27,32.8)] if label=='logic' else [(-10.8,-57.8),(-9.8,-69.8),(6.5,-69.0),(10.5,-57.3)]
    for x,z in candidates:
        for i in range(5):
            xx=x+(i-2)*.42
            if free(xx,z,.21):art.rect(xx,z,.23,.5,(190,148,59));art.via(xx,z-.43,.12)
    art.line(outline+[outline[0]],(112,101,64),.08)
    path=out/(label+'-original-mask.png');write_png(path,art.tex)

    mat=bpy.data.materials.get('Deep petrol green solder mask').copy()
    mat.name='V4 '+label+' original routed-mask artwork';mat['source']='Original deterministic visual PCB artwork from v3 KiCad package islands; not a functional electrical schematic'
    shader=next(n for n in mat.node_tree.nodes if n.type=='BSDF_PRINCIPLED')
    shader.inputs['Roughness'].default_value=.49;shader.inputs['Metallic'].default_value=.04
    tex=mat.node_tree.nodes.new('ShaderNodeTexImage');tex.image=bpy.data.images.load(str(path));tex.image.pack();tex.extension='CLIP';tex.interpolation='Linear'
    mat.node_tree.links.new(tex.outputs['Color'],shader.inputs['Base Color'])
    slot=len(board.data.materials);board.data.materials.append(mat)
    uv=board.data.uv_layers.new(name='Board XZ visual mask')
    # Boolean machining left a default UVMap on the logic board. Blender and
    # glTF must both use this physical XZ layout, not the old default UV.
    board.data.uv_layers.active=uv
    uv.active_render=True
    uv_node=mat.node_tree.nodes.new('ShaderNodeUVMap');uv_node.uv_map=uv.name
    mat.node_tree.links.new(uv_node.outputs['UV'],tex.inputs['Vector'])
    for p in board.data.polygons:
        n=board.matrix_world.to_3x3()@p.normal;n.normalize()
        if n.y<-.72:p.material_index=slot
        for li in p.loop_indices:
            world=board.matrix_world@board.data.vertices[board.data.loops[li].vertex_index].co
            uv.data[li].uv=((world.x*1000-art.x0)/(art.x1-art.x0),(world.z*1000-art.z0)/(art.z1-art.z0))
    print(label,'KiCad body islands',len(actual),'visual fanout groups',len(used),flush=True)
    return len(actual),len(used)


def existing_mats():
    mats={k:(bpy.data.materials.get(v[0]) or v3.mobile.material(*v)) for k,v in v3.FINISH.items()}
    assert all(m is not None for m in mats.values())
    for key,colour,rough,metal in [('pcb',(.008,.036,.032),.47,.04),('foil',(.29,.31,.33),.43,.75),
                                 ('graphite',(.008,.011,.016),.60,.11),('black',(.0028,.0038,.0046),.51,.035),
                                 ('flex',(.20,.057,.008),.48,.10),('copper',(.49,.17,.045),.34,.82),
                                 ('steel',(.31,.34,.36),.34,.87),('machined',(.38,.42,.45),.27,.89),
                                 ('cast',(.046,.052,.060),.50,.68),('optics',(.002,.009,.016),.10,.10)]:
        sh=next(n for n in mats[key].node_tree.nodes if n.type=='BSDF_PRINCIPLED')
        sh.inputs['Base Color'].default_value=(*colour,1);sh.inputs['Roughness'].default_value=rough;sh.inputs['Metallic'].default_value=metal
    mats['heatpad']=v3.mobile.material('Muted thermal transfer silicone',(.19,.071,.044),.7,.02)
    return mats


def shield_detail(mats):
    group=bpy.data.objects['Stamped RF cans and heat spreader']
    for child in list(group.children):
        # Remove the oversize smooth patch and high-contrast logo-like label, retain actual cans.
        if child.type=='FONT' or (child.type=='MESH' and child.data.materials and child.data.materials[0]==mats['graphite']):
            bpy.data.objects.remove(child,do_unlink=True)
    a=v3.assembly('mainboard','V4 stamped RF cover flange, formed edge and reliefs',mats)
    cx,cz=4.5,43.2
    inner=[(cx+(x-cx)*.89,cz+(z-cz)*.89) for x,z in SHIELD]
    middle=[(cx+(x-cx)*.935,cz+(z-cz)*.935) for x,z in SHIELD]
    # The small raised seam sits on the lid and follows its irregular perimeter.
    a.ring('machined',middle,inner,.39,.47)
    for x,z in ((-2.2,44.1),(1.6,46.7),(6.5,46.3),(11.3,43.3),(9.5,39.4)):
        v3.ring(a,'cast',x,z,.35,.20,.411,.49,20)
        a.slab('graphite',v3.circle(x,z,.19,20),.42,.475)
    # Low-profile thermal transfer tape and small readable reference engravings.
    a.panel('graphite',-.8,40.0,5.4,4.9,.40,.405,.49,.035)
    a.panel('heatpad',-.8,40.0,3.6,3.2,.32,.49,.54,.025)
    a.label('EMI 01',5.7,40.2,.405,.57,'graphite')
    a.label('LOGIC / RF',1.5,37.9,.405,.67,'graphite')
    for x,z in [(-6.4,39.5),(-2.2,49.8),(10.3,49.7),(15.5,44),(12.2,37.1),(-1.4,36.9)]:
        a.panel('steel',x,z,1.2,.53,.17,-.32,-.16,.03)
    a.finish()


def chassis_detail(mats):
    a=v3.assembly('chassis-middle','V4 spring clips, retention screw heads and moulded recess lips',mats)
    # Stamped edge fingers sit on the chassis ledge, clear of the battery envelope.
    for side in (-1,1):
        for z in (-57,-47,-28,-5,18,31,48,61):
            x=side*31.8
            a.panel('black',x,z,1.40,3.35,.25,-1.01,-.67,.07)
            a.panel('steel',x-side*.18,z,1.16,2.70,.19,-.68,-.45,.065)
            a.panel('machined',x+side*.17,z,0.47,1.55,.19,-.44,-.22,.05)
    for x,z in [(-30,-64),(30,-64),(-31,-48),(31,-48),(-30,36),(30,36)]:
        v3.screw(a,x,z,.93,-1.18)
    # Corner locating features and small vibration isolation at the outer cavity.
    for side in (-1,1):
        for z in (-67.5,67.1):
            a.panel('rubber',side*30.3,z,3.0,4.7,.77,-2.71,-1.26,.20)
            a.panel('steel',side*30.1,z,2.56,2.70,.55,-1.26,-1.08,.055)
        for z in (-53,26):
            a.panel('graphite',side*29.2,z,1.54,6.6,.42,-2.50,-1.33,.18)
    a.finish()


def optical_detail(mats):
    # Physical curved sensor cover rather than a flat blue disk; modest Fresnel reflection.
    a=v3.assembly('rear-camera','V4 optical convex lens surfaces and circular shoulder',mats)
    for idx,(x,z,r) in enumerate(((-24.5,64,4.4),(-24.5,54.6,4.2),(-14.5,60,4.35))):
        rr=r*.365; profile=[(rr*(1-i/8),2.109+.10*(i/8)**1.7) for i in range(8)]
        count=40;vs=[(x+rad*math.cos(t*math.tau/count),z+rad*math.sin(t*math.tau/count),lev) for rad,lev in profile for t in range(count)]
        fs=[]
        for a0 in range(len(profile)-1):
            for j in range(count):fs.append((a0*count+j,a0*count+(j+1)%count,(a0+1)*count+(j+1)%count,(a0+1)*count+j))
        fs.append(tuple(range((len(profile)-1)*count,len(profile)*count)))
        a.mesh('optics',vs,fs)
        v3.ring(a,'graphite',x,z,r*.70,r*.65,2.18,2.23,40)
        for dx in (-r-.30,r+.30):
            a.panel('steel',x+dx,z,.41,r*1.42,.16,-.32,-.07,.045)
    a.finish()
    for o in a.node.children:
        if o.type=='MESH' and o.data.materials and o.data.materials[0]==mats['optics']:
            for p in o.data.polygons:p.use_smooth=True


def cable_detail(mats):
    # Original folded shields and tiny clamp shoulders on existing seated interconnect ends.
    a=v3.assembly('charging-port','V4 FPC reinforcement and over-travel relief stops',mats)
    for x,z,h,w in [(-8.8,-56,.33,6.9),(8.7,-55,.33,6.2),(-10,33.6,.77,6.9),(10,35,.85,6.2)]:
        a.panel('graphite',x,z,w-.30,1.66,.24,h+.05,h+.18,.04)
        for dx in (-w*.44,w*.44):
            a.panel('steel',x+dx,z,.57,2.33,.19,h,h+.32,.045)
        for i in range(6):
            a.panel('gold',x+(i-2.5)*.57,z-1.06,.26,.40,.04,h+.18,h+.22)
    a.finish()


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--output-dir',type=Path,required=True);p.add_argument('--no-render',action='store_true')
    p.add_argument('--render-only',action='store_true');args=p.parse_args(sys.argv[sys.argv.index('--')+1:]);out=args.output_dir.resolve();out.mkdir(parents=True,exist_ok=True)
    bpy.context.view_layer.update()
    if args.render_only:
        v3.studio(out,bpy.data.objects['phone-generic-v4'],'candidate');return
    root=bpy.data.objects['phone-generic-v3'];mats=existing_mats()
    main=bpy.data.objects['mainboard'];tail=bpy.data.objects['charging-port']
    board=next(o for o in main.children_recursive if o.type=='MESH' and o.name.startswith('Multilayer logic PCB'))
    sub=next(o for o in tail.children_recursive if o.type=='MESH' and o.data.materials and o.data.materials[0].name=='Deep petrol green solder mask')
    logic_count=board_artwork(out,'logic',main,board,v3.BOARD,(-32,33,27,71),(1024,704))
    tail_count=board_artwork(out,'port',tail,sub,OUTLINE_TAIL,(-29,29,-74,-54),(896,320))
    shield_detail(mats);chassis_detail(mats);optical_detail(mats);cable_detail(mats)
    root.name='phone-generic-v4';root['productionRevision']='phone-generic-v4';root['visualPCB']='Original raster solder mask artwork based on real v3 package locations; not a routed or manufacturer PCB';root['sourceV3']='a28272d29043d6d593dd414a3d7ed186fea44d4164155f3c09d80f2fcf450790'
    assert set(o.name for o in root.children)==set(v3.parts_ids)
    bpy.context.view_layer.update()
    bpy.ops.wm.save_as_mainfile(filepath=str(out/'phone-generic-v4.blend'))
    # UVs are required for the two boards; do not export unused UV channels on old material-only meshes.
    for obj in root.children_recursive:
        if obj.type=='MESH' and obj not in (board,sub):
            for layer in list(obj.data.uv_layers):obj.data.uv_layers.remove(layer)
    bpy.ops.export_scene.gltf(filepath=str(out/'phone-generic-v4-raw.glb'),export_format='GLB',export_extras=True,
                              export_texcoords=True,export_cameras=False,export_lights=False)
    (out/'production-evidence.json').write_text(json.dumps({'sourceV3':root['sourceV3'],'logicBodyIslands':logic_count,'tailBodyIslands':tail_count,'stableParts':list(v3.parts_ids),'visualArtworkNotNetlist':True},indent=2),encoding='utf-8')
    if not args.no_render:
        v3.studio(out,root,'candidate')


if __name__=='__main__':main()
