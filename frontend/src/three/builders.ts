/**
 * 程序化设备装配（演示级结构模型）。
 *
 * <p>**诚实边界**：这些是按公开常识组织的"通用结构示意模型"，不是任何厂商的拆机数据。
 * 页面必须显示"示意模型"，部件位置用于讲解维修思路，不用于指导真实拆机力矩/螺丝顺序。
 *
 * <p>为什么程序化而不是 GLB：仓库不引入来源不明的商业模型；程序化模型体积为 0、
 * 部件天然带 ID、可被 raycast 精确选中，也便于后续替换成真实 GLB（见 DeviceModelAdapter 约定）。
 */
import * as THREE from "three";
import { RoundedBoxGeometry } from "three/addons/geometries/RoundedBoxGeometry.js";
import type { DeviceBuild, DeviceBuilder, DeviceKind, ExplodeStage } from "./types";
import { createMaterials, type MaterialKit } from "./materials";

interface PartOptions {
  id: string;
  name: string;
  explode: [number, number, number];
  stage: ExplodeStage;
  visibleAtRest?: boolean;
}

const kit: MaterialKit = createMaterials();

function markPart(group: THREE.Group, options: PartOptions): THREE.Group {
  group.name = options.id;
  group.userData = {
    partId: options.id,
    partName: options.name,
    explode: options.explode,
    stage: options.stage,
    visibleAtRest: options.visibleAtRest ?? true
  };
  return group;
}

function rounded(
  width: number,
  height: number,
  depth: number,
  radius: number,
  material: THREE.Material
): THREE.Mesh {
  const geometry = new RoundedBoxGeometry(width, height, depth, 2, Math.min(radius, Math.min(width, height, depth) / 2 - 0.001));
  const mesh = new THREE.Mesh(geometry, material);
  mesh.castShadow = true;
  mesh.receiveShadow = true;
  return mesh;
}

function box(width: number, height: number, depth: number, material: THREE.Material): THREE.Mesh {
  const mesh = new THREE.Mesh(new THREE.BoxGeometry(width, height, depth), material);
  mesh.castShadow = true;
  mesh.receiveShadow = true;
  return mesh;
}

function cylinder(radius: number, height: number, material: THREE.Material, segments = 24): THREE.Mesh {
  const mesh = new THREE.Mesh(new THREE.CylinderGeometry(radius, radius, height, segments), material);
  mesh.castShadow = true;
  mesh.receiveShadow = true;
  return mesh;
}

/* -------------------------------------------------------------------------- */
/*                                  笔记本                                     */
/* -------------------------------------------------------------------------- */
function buildLaptop(): DeviceBuild {
  const root = new THREE.Group();
  const parts = new Map<string, THREE.Object3D>();

  const W = 32;
  const D = 22;

  /* ---- 底壳 ---- */
  const bottom = markPart(
    new THREE.Group(),
    { id: "chassis-bottom", name: "底壳（D 面）", explode: [0, -11, 0], stage: 1 }
  );
  const bottomPlate = rounded(W, 0.5, D, 0.22, kit.aluminumDark);
  bottomPlate.position.y = -1.05;
  bottom.add(bottomPlate);
  // 侧壁：静止时包住内部件，拆解到 stage1 时随底壳下移而露出内部结构。
  const shell = rounded(W - 0.5, 1.45, D - 0.5, 0.24, kit.aluminumDark);
  shell.position.y = -0.24;
  bottom.add(shell);
  // 脚垫：细节但让模型"落地"
  for (const [x, z] of [
    [-12, -8],
    [12, -8],
    [-12, 8],
    [12, 8]
  ] as const) {
    const foot = cylinder(0.7, 0.16, kit.rubber, 16);
    foot.position.set(x, -1.38, z);
    bottom.add(foot);
  }
  root.add(bottom);
  parts.set("chassis-bottom", bottom);

  /* ---- 主板 ---- */
  const board = markPart(
    new THREE.Group(),
    { id: "laptop-mainboard", name: "主板", explode: [0, 6.5, -1], stage: 3 }
  );
  const pcb = box(26, 0.18, 10.5, kit.pcb);
  pcb.position.set(0, -0.55, -4.2);
  board.add(pcb);
  for (const [x, z, w, d] of [
    [-7.5, -6.4, 4.2, 3.4],
    [0.5, -5.2, 3.2, 3.2],
    [7.6, -6.2, 3.8, 2.6],
    [-2.4, -1.6, 2.2, 1.6]
  ] as const) {
    const chipMesh = box(w, 0.22, d, kit.chip);
    chipMesh.position.set(x, -0.36, z);
    board.add(chipMesh);
  }
  // 内存插槽与接口针脚
  for (let i = 0; i < 2; i += 1) {
    const slot = box(8.4, 0.16, 0.5, kit.plastic);
    slot.position.set(-6.4, -0.4, -0.2 + i * 1.1);
    board.add(slot);
  }
  const goldEdge = box(5.6, 0.06, 0.5, kit.gold);
  goldEdge.position.set(0, -0.4, -9.2);
  board.add(goldEdge);
  root.add(board);
  parts.set("laptop-mainboard", board);

  /* ---- 散热模组 ---- */
  const cooling = markPart(
    new THREE.Group(),
    { id: "heatsink", name: "散热模组（热管 + 均热板）", explode: [0, 10, -3], stage: 3 }
  );
  const plate = rounded(9.5, 0.22, 7.2, 0.1, kit.copper);
  plate.position.set(0, 0.05, -4.6);
  cooling.add(plate);
  for (let i = 0; i < 3; i += 1) {
    const pipe = cylinder(0.28, 13, kit.copper, 18);
    pipe.rotation.z = Math.PI / 2;
    pipe.position.set(0, 0.12 + i * 0.02, -6 + i * 1.6);
    cooling.add(pipe);
  }
  const finStack = new THREE.Group();
  for (let i = 0; i < 16; i += 1) {
    const fin = box(0.12, 1.5, 4.4, kit.aluminum);
    fin.position.set(-5 + i * 0.66, 0.8, -8.4);
    finStack.add(fin);
  }
  cooling.add(finStack);
  root.add(cooling);
  parts.set("heatsink", cooling);

  /* ---- 双风扇 ---- */
  for (const [id, name, x] of [
    ["fan-left", "左侧风扇", -9.6],
    ["fan-right", "右侧风扇", 9.6]
  ] as const) {
    const fanGroup = markPart(
      new THREE.Group(),
      { id, name, explode: [x > 0 ? 4 : -4, 9, -4], stage: 3 }
    );
    const housing = cylinder(3.1, 0.9, kit.fan, 28);
    housing.position.set(x, 0.1, -7.4);
    fanGroup.add(housing);
    const hub = cylinder(0.9, 1.0, kit.aluminumDark, 20);
    hub.position.set(x, 0.18, -7.4);
    fanGroup.add(hub);
    const blades = new THREE.Group();
    for (let i = 0; i < 9; i += 1) {
      const blade = box(2.1, 0.08, 0.55, kit.fan);
      blade.position.set(1.5, 0.24, 0);
      const pivot = new THREE.Group();
      pivot.rotation.y = (i / 9) * Math.PI * 2;
      pivot.position.set(x, 0.2, -7.4);
      pivot.add(blade);
      blades.add(pivot);
    }
    fanGroup.add(blades);
    root.add(fanGroup);
    parts.set(id, fanGroup);
  }

  /* ---- 电池（三芯） ---- */
  const battery = markPart(
    new THREE.Group(),
    { id: "laptop-battery", name: "电池总成", explode: [0, -5.5, 2.5], stage: 3 }
  );
  for (let i = 0; i < 3; i += 1) {
    const cell = rounded(8.4, 0.75, 12.4, 0.16, kit.battery);
    cell.position.set(-9.2 + i * 9.2, -0.55, 3.2);
    battery.add(cell);
    const stripe = box(7.2, 0.06, 0.5, kit.gold);
    stripe.position.set(-9.2 + i * 9.2, -0.12, 8.6);
    battery.add(stripe);
  }
  root.add(battery);
  parts.set("laptop-battery", battery);

  /* ---- SSD / 内存 ---- */
  const ssd = markPart(new THREE.Group(), { id: "ssd", name: "固态硬盘（M.2）", explode: [3, 12, 1], stage: 4 });
  const ssdBoard = box(6.4, 0.12, 2.0, kit.pcb);
  ssdBoard.position.set(5.6, 0.1, -1.2);
  ssd.add(ssdBoard);
  const ssdChip = box(2.0, 0.16, 1.4, kit.chip);
  ssdChip.position.set(5.6, 0.22, -1.2);
  ssd.add(ssdChip);
  root.add(ssd);
  parts.set("ssd", ssd);

  const memory = markPart(new THREE.Group(), { id: "memory", name: "内存插槽", explode: [-3, 12, 1], stage: 4 });
  for (let i = 0; i < 2; i += 1) {
    const stick = box(8.2, 0.1, 1.4, kit.pcb);
    stick.position.set(-7.4, 0.06, 0.6 + i * 1.4);
    memory.add(stick);
  }
  root.add(memory);
  parts.set("memory", memory);

  /* ---- 键盘 ---- */
  const keyboard = markPart(
    new THREE.Group(),
    { id: "keyboard", name: "键盘", explode: [0, 8.5, 0.5], stage: 2 }
  );
  // C 面：整块上盖（而不是只垫在键盘下面），静止时封住内部结构，
  // 拆解时随键盘一起抬起，内部件才会露出。
  const deck = rounded(31.4, 0.3, 21.2, 0.18, kit.plastic);
  deck.position.set(0, 0.62, 0);
  keyboard.add(deck);
  const keyGeo = new RoundedBoxGeometry(1.62, 0.28, 1.62, 2, 0.16);
  const keyMesh = new THREE.InstancedMesh(keyGeo, kit.plastic, 14 * 5);
  const matrix = new THREE.Matrix4();
  let index = 0;
  for (let row = 0; row < 5; row += 1) {
    for (let col = 0; col < 14; col += 1) {
      matrix.makeTranslation(-10.9 + col * 1.68, 0.98, -6.6 + row * 1.66);
      keyMesh.setMatrixAt(index, matrix);
      index += 1;
    }
  }
  keyMesh.instanceMatrix.needsUpdate = true;
  keyMesh.castShadow = true;
  keyboard.add(keyMesh);
  root.add(keyboard);
  parts.set("keyboard", keyboard);

  /* ---- 触控板 ---- */
  const trackpad = markPart(
    new THREE.Group(),
    { id: "trackpad", name: "触控板", explode: [0, 8.5, 5.5], stage: 2 }
  );
  const pad = rounded(10.2, 0.1, 6.4, 0.2, kit.glass);
  pad.position.set(0, 0.92, 6.8);
  trackpad.add(pad);
  root.add(trackpad);
  parts.set("trackpad", trackpad);

  /* ---- 电源键 / 接口 ---- */
  const power = markPart(
    new THREE.Group(),
    { id: "power-button", name: "电源键", explode: [0, 7, -9], stage: 4 }
  );
  const powerKey = cylinder(0.52, 0.22, kit.aluminum, 20);
  powerKey.position.set(-14.2, 0.95, -9.4);
  power.add(powerKey);
  root.add(power);
  parts.set("power-button", power);

  const ports = markPart(
    new THREE.Group(),
    { id: "io-ports", name: "接口区域", explode: [0, 0, 12], stage: 4 }
  );
  for (const [x, z, w] of [
    [-16, -5.4, 0.24],
    [-16, -3.2, 0.24],
    [16, -5.6, 0.24],
    [16, -3.4, 0.24]
  ] as const) {
    const port = box(w, 0.5, 1.4, kit.plastic);
    port.position.set(x, -0.6, z);
    ports.add(port);
  }
  root.add(ports);
  parts.set("io-ports", ports);

  /* ---- 扬声器 ---- */
  const speakers = markPart(
    new THREE.Group(),
    { id: "laptop-speakers", name: "扬声器", explode: [0, -3, 10], stage: 4 }
  );
  for (const x of [-13.2, 13.2]) {
    const grill = box(5.2, 0.12, 1.5, kit.plastic);
    grill.position.set(x, -0.9, 9.4);
    speakers.add(grill);
  }
  root.add(speakers);
  parts.set("laptop-speakers", speakers);

  /* ---- 屏幕总成（含 A 面与显示模组） ---- */
  const lid = markPart(
    new THREE.Group(),
    { id: "laptop-display", name: "屏幕总成（A/B 面）", explode: [0, 13, -7], stage: 1 }
  );
  const lidShell = rounded(W, 0.55, 21, 0.24, kit.aluminum);
  lidShell.position.set(0, 10.6, 0.2);
  lid.add(lidShell);
  const panel = box(29.4, 18.4, 0.12, kit.screen);
  panel.position.set(0, 10.6, 0.52);
  lid.add(panel);
  const bezel = rounded(30.4, 19.4, 0.2, 0.2, kit.glass);
  bezel.position.set(0, 10.6, 0.42);
  lid.add(bezel);
  // 屏幕内容：极简扫描线，而不是假装显示业务界面
  for (let i = 0; i < 3; i += 1) {
    const line = box(20 - i * 4, 0.06, 0.06, kit.label);
    line.position.set(0, 8.2 + i * 2.4, 0.62);
    lid.add(line);
  }
  lid.position.set(0, 0.7, -11);
  lid.rotation.x = -Math.PI / 2.34;
  root.add(lid);
  parts.set("laptop-display", lid);

  /* ---- 摄像头（挂在屏幕组内，随屏幕一起动） ---- */
  const webcam = markPart(
    new THREE.Group(),
    { id: "webcam", name: "摄像头与麦克风", explode: [0, 3.5, 1.5], stage: 4 }
  );
  const cam = cylinder(0.34, 0.14, kit.glass, 18);
  cam.rotation.x = Math.PI / 2;
  cam.position.set(0, 19.4, 0.62);
  webcam.add(cam);
  lid.add(webcam);
  parts.set("webcam", webcam);

  /* ---- 转轴（随底壳，用于空间参照） ---- */
  const hinge = new THREE.Group();
  for (const x of [-9.5, 9.5]) {
    const joint = cylinder(0.5, 3.4, kit.aluminumDark, 18);
    joint.rotation.z = Math.PI / 2;
    joint.position.set(x, 0.55, -10.8);
    hinge.add(joint);
  }
  root.add(hinge);

  return { root, parts, size: { x: W, y: 22, z: D } };
}

/* -------------------------------------------------------------------------- */
/*                                   手机                                      */
/* -------------------------------------------------------------------------- */
function buildPhone(): DeviceBuild {
  const root = new THREE.Group();
  const parts = new Map<string, THREE.Object3D>();
  const W = 7.2;
  const H = 15.2;

  const body = markPart(new THREE.Group(), { id: "chassis-middle", name: "中框与后盖", explode: [0, 0, -6.5], stage: 1 });
  const frame = rounded(W, H, 0.72, 0.5, kit.aluminum);
  frame.position.z = -0.36;
  body.add(frame);
  const backGlass = rounded(W - 0.24, H - 0.24, 0.1, 0.45, kit.plastic);
  backGlass.position.z = -0.78;
  body.add(backGlass);
  root.add(body);
  parts.set("chassis-middle", body);

  const display = markPart(new THREE.Group(), { id: "display", name: "显示屏总成", explode: [0, 0, 7], stage: 1 });
  const glass = rounded(W - 0.16, H - 0.16, 0.12, 0.45, kit.glass);
  glass.position.z = 0.1;
  display.add(glass);
  const panel = box(W - 0.6, H - 0.6, 0.05, kit.screen);
  panel.position.z = 0.02;
  display.add(panel);
  root.add(display);
  parts.set("display", display);

  const board = markPart(new THREE.Group(), { id: "mainboard", name: "主板", explode: [0, 4.5, -2.4], stage: 3 });
  const pcb = box(3.6, 6.6, 0.12, kit.pcb);
  pcb.position.set(0.2, 2.6, 0.0);
  board.add(pcb);
  for (const [x, y, w, h] of [
    [-0.4, 4.6, 1.6, 1.6],
    [1.0, 3.2, 1.2, 1.0],
    [-0.2, 1.4, 1.0, 0.8]
  ] as const) {
    const chipMesh = box(w, h, 0.16, kit.chip);
    chipMesh.position.set(x, y, 0.12);
    board.add(chipMesh);
  }
  root.add(board);
  parts.set("mainboard", board);

  const camera = markPart(new THREE.Group(), { id: "rear-camera", name: "后置摄像头模组", explode: [0, 6.5, -2.5], stage: 2 });
  const plateau = rounded(2.6, 2.6, 0.36, 0.28, kit.aluminumDark);
  plateau.position.set(-1.9, 5.4, -0.86);
  camera.add(plateau);
  for (const [x, y] of [
    [-2.5, 5.9],
    [-1.3, 5.9],
    [-1.9, 4.8]
  ] as const) {
    const lens = cylinder(0.42, 0.18, kit.glass, 20);
    lens.rotation.x = Math.PI / 2;
    lens.position.set(x, y, -1.02);
    camera.add(lens);
  }
  root.add(camera);
  parts.set("rear-camera", camera);

  const front = markPart(new THREE.Group(), { id: "front-camera", name: "前置摄像头", explode: [0, 8, 3], stage: 4 });
  const dot = cylinder(0.26, 0.08, kit.glass, 18);
  dot.rotation.x = Math.PI / 2;
  dot.position.set(0.9, 6.6, 0.22);
  front.add(dot);
  root.add(front);
  parts.set("front-camera", front);

  const battery = markPart(new THREE.Group(), { id: "battery", name: "电池总成", explode: [0, -3.5, -1.6], stage: 3 });
  const cell = rounded(5.4, 7.8, 0.42, 0.18, kit.battery);
  cell.position.set(0, -2.6, -0.05);
  battery.add(cell);
  const tail = box(3.2, 0.2, 0.3, kit.gold);
  tail.position.set(0, 1.2, 0.0);
  battery.add(tail);
  root.add(battery);
  parts.set("battery", battery);

  const port = markPart(new THREE.Group(), { id: "charging-port", name: "充电接口（尾插）", explode: [0, -7.5, 0], stage: 4 });
  const usb = box(1.5, 0.42, 0.4, kit.aluminumDark);
  usb.position.set(0, -7.5, 0);
  port.add(usb);
  root.add(port);
  parts.set("charging-port", port);

  const speaker = markPart(new THREE.Group(), { id: "speaker-module", name: "扬声器模块", explode: [3, -6.5, 0], stage: 4 });
  const boxSpeaker = box(2.0, 1.2, 0.3, kit.fan);
  boxSpeaker.position.set(1.9, -6.4, -0.1);
  speaker.add(boxSpeaker);
  root.add(speaker);
  parts.set("speaker-module", speaker);

  const haptic = markPart(new THREE.Group(), { id: "haptic", name: "振动马达", explode: [-3, -6.5, 0], stage: 4 });
  const motor = cylinder(0.55, 0.9, kit.aluminumDark, 18);
  motor.rotation.z = Math.PI / 2;
  motor.position.set(-2.0, -6.4, -0.1);
  haptic.add(motor);
  root.add(haptic);
  parts.set("haptic", haptic);

  const buttons = markPart(new THREE.Group(), { id: "buttons", name: "侧边按键", explode: [4, 0, 0], stage: 4 });
  for (const [y, h] of [
    [3.6, 1.8],
    [1.4, 1.2],
    [-4.2, 1.0]
  ] as const) {
    const key = box(0.16, h, 0.34, kit.aluminumDark);
    key.position.set(3.62, y, -0.3);
    buttons.add(key);
  }
  root.add(buttons);
  parts.set("buttons", buttons);

  const speakerTop = markPart(new THREE.Group(), { id: "speaker", name: "听筒与顶部发声", explode: [0, 8.5, 0], stage: 4 });
  const earpiece = box(1.8, 0.12, 0.2, kit.rubber);
  earpiece.position.set(0, 7.28, 0.34);
  speakerTop.add(earpiece);
  root.add(speakerTop);
  parts.set("speaker", speakerTop);

  return { root, parts, size: { x: W, y: H, z: 1.6 } };
}

/* -------------------------------------------------------------------------- */
/*                                   平板                                      */
/* -------------------------------------------------------------------------- */
function buildTablet(): DeviceBuild {
  // 真实比例参考：11 英寸平板（247.6 × 178.5 × 6.1 mm）。场景单位按 cm 计。
  const W = 17.85;
  const H = 24.76;
  const T = 0.61;
  const root = new THREE.Group();
  const parts = new Map<string, THREE.Object3D>();

  /* ① 中框：一体式铝合金，带内腔与天线注塑条 ------------------------------- */
  const chassis = markPart(new THREE.Group(), {
    id: "chassis-middle",
    name: "中框（一体式铝合金）",
    explode: [0, 0, -3.4],
    stage: 1
  });
  chassis.add(rounded(W, H, T, 0.55, kit.aluminum));
  const cavity = rounded(W - 0.72, H - 0.72, T - 0.16, 0.42, kit.aluminumDark);
  cavity.position.z = 0.02;
  chassis.add(cavity);
  // 天线注塑条：四角各一段，不是装饰，是平板金属机身留给信号的开口
  for (const y of [H / 2 - 1.35, -H / 2 + 1.35]) {
    for (const x of [-W / 2 + 1.9, W / 2 - 1.9]) {
      const strip = box(0.34, 2.5, T + 0.015, kit.plastic);
      strip.position.set(x, y, 0);
      chassis.add(strip);
    }
  }
  // 侧边按键开口（凹槽感）：右侧长条电源键 + 音量键
  for (const [y, h] of [[3.2, 2.6], [6.0, 1.3], [7.6, 1.3]] as const) {
    const notch = box(0.06, h, T * 0.55, kit.rubber);
    notch.position.set(W / 2 - 0.01, y, 0);
    chassis.add(notch);
  }
  root.add(chassis);
  parts.set("chassis-middle", chassis);

  /* ② 后盖：与中框同材，轻微内缩形成分模线 --------------------------------- */
  const backCover = markPart(new THREE.Group(), {
    id: "back-cover",
    name: "后盖",
    explode: [0, 0, -6.2],
    stage: 1
  });
  const backShell = rounded(W - 0.18, H - 0.18, 0.12, 0.5, kit.aluminumDark);
  backShell.position.z = -T / 2 + 0.02;
  backCover.add(backShell);
  const brandPlate = box(2.2, 0.5, 0.02, kit.label);
  brandPlate.position.set(0, -H / 2 + 2.2, -T / 2 - 0.045);
  backCover.add(brandPlate);
  root.add(backCover);
  parts.set("back-cover", backCover);

  /* ③ 屏幕总成：玻璃 / 触控 / 显示面板 / 遮光胶，四层不是一个盒子 ----------- */
  const display = markPart(new THREE.Group(), {
    id: "display",
    name: "屏幕总成（玻璃 + 触控 + 面板）",
    explode: [0, 0, 7.2],
    stage: 1
  });
  const glass = rounded(W - 0.42, H - 0.42, 0.085, 0.46, kit.glass);
  glass.position.z = T / 2 + 0.055;
  display.add(glass);
  const touch = rounded(W - 0.62, H - 0.62, 0.035, 0.44, kit.plastic);
  touch.position.z = T / 2 + 0.005;
  display.add(touch);
  const lcd = box(W - 1.12, H - 1.12, 0.05, kit.screen);
  lcd.position.z = T / 2 - 0.045;
  display.add(lcd);
  // 四周遮光胶：一圈深色薄框，让"屏幕不是贴纸"这件事看得出来
  const gasket = rounded(W - 0.78, H - 0.78, 0.03, 0.46, kit.rubber);
  gasket.position.z = T / 2 - 0.012;
  display.add(gasket);
  root.add(display);
  parts.set("display", display);

  /* ④ 主板：右置竖板，含 SoC / 内存 / 电源管理 / 屏蔽罩 / 连接座 -------------- */
  const board = markPart(new THREE.Group(), {
    id: "mainboard",
    name: "主板",
    explode: [5.4, 0, -1.8],
    stage: 3
  });
  const pcbW = 4.6;
  const pcbH = 13.4;
  const pcb = box(pcbW, pcbH, 0.1, kit.pcb);
  pcb.position.set(W / 2 - 3.1, 0.8, -0.1);
  board.add(pcb);
  // 主板缺口：真实主板不是整块矩形，用一块深色挖槽表现避让电池仓
  const notch = box(1.5, 3.2, 0.12, kit.aluminumDark);
  notch.position.set(W / 2 - 5.0, -4.2, -0.1);
  board.add(notch);
  const chips: Array<[number, number, number, number]> = [
    [0, 4.2, 2.0, 2.0],   // SoC + 内存叠层
    [0, 1.6, 1.6, 1.2],
    [-1.3, -0.8, 0.9, 1.6],
    [0.4, -2.6, 1.4, 1.0],
    [0.6, 5.2, 1.2, 0.7]
  ];
  for (const [dx, dy, w, h] of chips) {
    const chipMesh = box(w, h, 0.16, kit.chip);
    chipMesh.position.set(W / 2 - 3.1 + dx, 0.8 + dy, 0.0);
    board.add(chipMesh);
  }
  // 屏蔽罩：金属薄片盖住射频区
  const shield = box(1.8, 2.6, 0.09, kit.aluminum);
  shield.position.set(W / 2 - 3.0, 6.6, 0.06);
  board.add(shield);
  // 电池与屏幕连接座
  for (const [x, y] of [[W / 2 - 4.6, 3.0], [W / 2 - 4.6, -1.2]] as const) {
    const conn = box(0.7, 0.36, 0.14, kit.gold);
    conn.position.set(x, y, 0.05);
    board.add(conn);
  }
  root.add(board);
  parts.set("mainboard", board);

  /* ⑤ 电池：左右双电芯 + 包裹膜 + 标识 + 排线 ------------------------------- */
  const battery = markPart(new THREE.Group(), {
    id: "battery",
    name: "电池（双电芯）",
    explode: [-6.2, 0, -2.0],
    stage: 3
  });
  for (const x of [-4.3, -0.5]) {
    const cell = rounded(3.6, 9.4, 0.4, 0.16, kit.battery);
    cell.position.set(x, -2.4, -0.16);
    battery.add(cell);
  }
  const wrapper = box(8.2, 9.8, 0.06, kit.plastic);
  wrapper.position.set(-2.4, -2.4, -0.36);
  battery.add(wrapper);
  const batteryLabel = box(3.0, 1.6, 0.02, kit.label);
  batteryLabel.position.set(-2.4, -5.6, 0.055);
  battery.add(batteryLabel);
  // 电池排线：从电池上沿弯到主板连接座（真实维修最常见的断开点）
  const flexCurve = new THREE.CatmullRomCurve3([
    new THREE.Vector3(-0.2, 2.6, -0.12),
    new THREE.Vector3(1.6, 3.0, -0.12),
    new THREE.Vector3(3.4, 2.8, -0.06),
    new THREE.Vector3(4.2, 3.0, 0.02)
  ]);
  const batteryFlex = new THREE.Mesh(new THREE.TubeGeometry(flexCurve, 20, 0.045, 6, false), kit.copper);
  batteryFlex.castShadow = true;
  battery.add(batteryFlex);
  root.add(battery);
  parts.set("battery", battery);

  /* ⑥ 后置摄像头：平台 + 双镜头 + 闪光灯 ----------------------------------- */
  const camera = markPart(new THREE.Group(), {
    id: "rear-camera",
    name: "后置摄像头模组",
    explode: [6.4, 0, -1.2],
    stage: 2
  });
  const plateau = rounded(2.5, 2.9, 0.22, 0.22, kit.aluminumDark);
  plateau.position.set(W / 2 - 2.9, 7.4, -T / 2 - 0.06);
  camera.add(plateau);
  for (const [dx, dy] of [[0, 0.55], [0, -0.55]] as const) {
    const ring = cylinder(0.42, 0.12, kit.aluminum, 24);
    ring.rotation.x = Math.PI / 2;
    ring.position.set(W / 2 - 2.9 + dx, 7.4 + dy, -T / 2 - 0.18);
    camera.add(ring);
    const lens = cylinder(0.3, 0.06, kit.glass, 24);
    lens.rotation.x = Math.PI / 2;
    lens.position.set(W / 2 - 2.9 + dx, 7.4 + dy, -T / 2 - 0.23);
    camera.add(lens);
  }
  const flash = cylinder(0.12, 0.05, kit.gold, 12);
  flash.rotation.x = Math.PI / 2;
  flash.position.set(W / 2 - 4.0, 7.4, -T / 2 - 0.2);
  camera.add(flash);
  root.add(camera);
  parts.set("rear-camera", camera);

  /* ⑦ 前置摄像头 + 环境光传感器 -------------------------------------------- */
  const front = markPart(new THREE.Group(), {
    id: "front-camera",
    name: "前置摄像头",
    explode: [0, 0, 2.4],
    stage: 4
  });
  const frontLens = cylinder(0.16, 0.05, kit.glass, 18);
  frontLens.rotation.x = Math.PI / 2;
  frontLens.position.set(0, H / 2 - 0.55, T / 2 + 0.03);
  front.add(frontLens);
  const lightSensor = cylinder(0.07, 0.04, kit.chip, 10);
  lightSensor.rotation.x = Math.PI / 2;
  lightSensor.position.set(-0.6, H / 2 - 0.55, T / 2 + 0.03);
  front.add(lightSensor);
  root.add(front);
  parts.set("front-camera", front);

  /* ⑧ 四扬声器：上下各两组开孔 + 音腔 ------------------------------- */
  const speakers = markPart(new THREE.Group(), {
    id: "tablet-speakers",
    name: "四扬声器",
    explode: [0, -5.6, 2.0],
    stage: 4
  });
  for (const y of [H / 2 - 0.28, -H / 2 + 0.28]) {
    for (const cx of [-5.4, -3.0, 3.0, 5.4]) {
      const slot = rounded(1.5, 0.16, 0.05, 0.08, kit.rubber);
      slot.position.set(cx, y, -0.02);
      speakers.add(slot);
      for (let i = -2; i <= 2; i++) {
        const hole = box(0.06, 0.1, 0.02, kit.aluminumDark);
        hole.position.set(cx + i * 0.26, y, 0.01);
        speakers.add(hole);
      }
    }
  }
  // 音腔：靠边两组长条，是扬声器真正发声的体积
  for (const [x, y] of [[-6.2, 8.4], [6.2, 8.4], [-6.2, -8.4], [6.2, -8.4]] as const) {
    const chamber = rounded(1.1, 3.0, 0.28, 0.12, kit.fan);
    chamber.position.set(x, y, -0.34);
    speakers.add(chamber);
  }
  root.add(speakers);
  parts.set("tablet-speakers", speakers);

  /* ⑨ USB-C 尾插：外壳 + 舌片 + 针脚 + 排线 -------------------------------- */
  const port = markPart(new THREE.Group(), {
    id: "charging-port",
    name: "充电接口（USB-C 尾插）",
    explode: [0, -6.4, -1.2],
    stage: 4
  });
  const portShell = rounded(1.64, 0.52, 0.34, 0.16, kit.aluminumDark);
  portShell.position.set(0, -H / 2 + 0.14, -0.06);
  port.add(portShell);
  const tongue = box(1.16, 0.16, 0.2, kit.plastic);
  tongue.position.set(0, -H / 2 + 0.14, -0.02);
  port.add(tongue);
  for (let i = 0; i < 12; i++) {
    const pin = box(0.045, 0.05, 0.14, kit.gold);
    pin.position.set(-0.46 + i * 0.084, -H / 2 + 0.3, -0.02);
    port.add(pin);
  }
  const portFlex = new THREE.CatmullRomCurve3([
    new THREE.Vector3(0, -H / 2 + 0.4, -0.08),
    new THREE.Vector3(0.8, -H / 2 + 1.2, -0.12),
    new THREE.Vector3(1.6, -H / 2 + 2.6, -0.1)
  ]);
  const pf = new THREE.Mesh(new THREE.TubeGeometry(portFlex, 16, 0.05, 6, false), kit.copper);
  port.add(pf);
  root.add(port);
  parts.set("charging-port", port);

  return { root, parts, size: { x: W, y: H, z: T + 0.6 } };
}

export const DEVICE_BUILDERS: Record<DeviceKind, DeviceBuilder> = {
  LAPTOP: {
    kind: "LAPTOP",
    label: "笔记本电脑",
    note: "通用结构示意模型：用于讲解拆解顺序与部件位置，不代表任何厂商的具体机型。",
    build: buildLaptop
  },
  PHONE: {
    kind: "PHONE",
    label: "智能手机",
    note: "通用结构示意模型：屏幕/电池/主板/摄像头布局为行业常见结构。",
    build: buildPhone
  },
  TABLET: {
    kind: "TABLET",
    label: "平板电脑",
    note: "通用结构示意模型：按 11 英寸平板真实比例独立装配（中框/四层屏幕/双电芯/右置主板/四扬声器/尾插），不是把手机放大。",
    build: buildTablet
  }
};
