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
/**
 * 14 英寸笔记本（场景单位按 cm：31.2 × 22.0 × 1.5）。
 *
 * <p>坐标约定（与平板一致）：X 宽、Y 深、Z 厚；`z = 0` 是键盘面，内部件都在 `z < 0` 的腔体里。
 * 屏幕以**后缘铰链**为轴打开约 100°，不是一个平放的板。
 *
 * <p>结构分层：底壳（腔体/脚垫/进风/螺柱）→ 键盘（78 个独立键帽 + 背光）→ 触控板（玻璃/支架/排线）
 * → 主板（CPU/GPU/供电/屏蔽罩/连接座）→ 散热（双热管 + 双鳍片 + 冷板）→ 双风扇（各 11 片叶）
 * → 电池（4 芯 + BMS）→ 扬声器 → 接口 → 电源键 → 摄像头 → SSD → 内存 → 屏幕总成。
 *
 * <p>诚实边界：通用结构示意模型，不是任何厂商的拆机图；尺寸按公开的 14 寸机型比例估算。
 */
function buildLaptop(): DeviceBuild {
  const root = new THREE.Group();
  const parts = new Map<string, THREE.Object3D>();

  const W = 31.2;
  const D = 22.0;
  const halfW = W / 2;
  const halfD = D / 2;
  const FLOOR = -1.22; // 底壳内表面
  const DECK = 0; // 键盘面

  /* ---------------- 1. 底壳（腔体 + 脚垫 + 进风 + 螺柱） ---------------- */
  const bottom = markPart(new THREE.Group(), {
    id: "chassis-bottom",
    name: "底壳（CNC 一体）",
    explode: [0, 0, -9],
    stage: 1
  });
  const bottomPlate = rounded(W, D, 0.16, 0.55, kit.aluminum);
  bottomPlate.position.z = FLOOR - 0.08;
  bottom.add(bottomPlate);
  // 四周腔壁（前后左右各一条，围成托盘）
  const wallH = 1.0;
  const walls: Array<[number, number, number, number, number]> = [
    [W - 0.2, 0.12, wallH, 0, halfD - 0.06],
    [W - 0.2, 0.12, wallH, 0, -halfD + 0.06],
    [0.12, D - 0.24, wallH, halfW - 0.06, 0],
    [0.12, D - 0.24, wallH, -halfW + 0.06, 0]
  ];
  for (const [w, d, h, x, y] of walls) {
    const wall = box(w, d, h, kit.aluminumDark);
    wall.position.set(x, y, FLOOR + h / 2);
    bottom.add(wall);
  }
  // 键盘面框（顶盖，中间镂空由键盘/触控板填充）
  const deck = box(W - 0.24, D - 0.24, 0.08, kit.aluminum);
  deck.position.set(0, 0, DECK - 0.04);
  bottom.add(deck);
  // 脚垫 4 个
  for (const [x, y] of [[-halfW + 2.2, -halfD + 1.8], [halfW - 2.2, -halfD + 1.8], [-halfW + 2.2, halfD - 3.6], [halfW - 2.2, halfD - 3.6]] as const) {
    const foot = cylinder(0.42, 0.16, kit.rubber, 20);
    foot.rotation.x = Math.PI / 2;
    foot.position.set(x, y, FLOOR - 0.2);
    bottom.add(foot);
  }
  // 进风格栅（左右两条）
  for (let i = 0; i < 9; i++) {
    for (const side of [-1, 1]) {
      const slat = box(2.6, 0.5, 0.04, kit.rubber);
      slat.position.set(side * 10.6, -7.2 + i * 0.62, FLOOR - 0.02);
      bottom.add(slat);
    }
  }
  // 螺柱 8 个
  for (const [x, y] of [
    [-halfW + 1.6, -halfD + 1.6], [halfW - 1.6, -halfD + 1.6],
    [-halfW + 1.6, halfD - 1.6], [halfW - 1.6, halfD - 1.6],
    [-6.5, -halfD + 1.6], [6.5, -halfD + 1.6], [-6.5, halfD - 1.6], [6.5, halfD - 1.6]
  ] as const) {
    const boss = cylinder(0.2, 0.85, kit.aluminumDark, 12);
    boss.position.set(x, y, FLOOR + 0.42);
    bottom.add(boss);
  }
  root.add(bottom);
  parts.set("chassis-bottom", bottom);

  /* ---------------- 2. 屏幕总成（铰链 + 盖板/面板/背光/边框/天线） ---------------- */
  const lid = markPart(new THREE.Group(), {
    id: "laptop-display",
    name: "屏幕总成",
    explode: [0, 0, 13],
    stage: 1
  });
  const lidInner = new THREE.Group();
  lidInner.position.set(0, -D * 0.465, 0); // 闭合时覆盖机身；铰链在 y=0
  lid.add(lidInner);
  const lidShell = rounded(W, D * 0.93, 0.14, 0.5, kit.aluminum);
  lidShell.position.z = -0.09;
  lidInner.add(lidShell);
  const lidBezel = rounded(W - 0.5, D * 0.93 - 0.5, 0.08, 0.4, kit.plastic);
  lidBezel.position.z = 0.0;
  lidInner.add(lidBezel);
  const lcd = box(W - 1.4, D * 0.93 - 1.5, 0.05, kit.screen);
  lcd.position.z = 0.05;
  lidInner.add(lcd);
  const backlight = box(W - 1.4, D * 0.93 - 1.5, 0.03, kit.glass);
  backlight.position.z = 0.01;
  lidInner.add(backlight);
  const lidGlass = rounded(W - 0.5, D * 0.93 - 0.5, 0.04, 0.4, kit.glass);
  lidGlass.position.z = 0.1;
  lidInner.add(lidGlass);
  // 天线窗（顶部两条，位于屏幕上方边框）
  for (const x of [-9, 9]) {
    const ant = box(6, 0.4, 0.03, kit.rubber);
    ant.position.set(x, D * 0.465 - 0.45, 0.12);
    lidInner.add(ant);
  }
  // 铰链罩 ×2
  for (const x of [-11, 11]) {
    const cover = cylinder(0.4, 2.4, kit.aluminumDark, 16);
    cover.rotation.z = Math.PI / 2;
    cover.position.set(x, -0.2, -0.05);
    lid.add(cover);
  }
  lid.position.set(0, halfD - 0.12, 0.06);
  lid.rotation.x = -1.83; // 打开约 105°：屏幕立起并向后倾（本地 -Y 是用户侧）
  root.add(lid);
  parts.set("laptop-display", lid);

  /* ---------------- 3. 键盘（78 个独立键帽 + 背光层） ---------------- */
  const keyboard = markPart(new THREE.Group(), {
    id: "keyboard",
    name: "键盘（78 键）",
    explode: [0, 0, 3.2],
    stage: 2
  });
  const kbWell = box(26.6, 9.4, 0.06, kit.plastic);
  kbWell.position.set(0, 4.4, DECK - 0.07);
  keyboard.add(kbWell);
  // 背光层做成深色底板：键帽之间露出的应是键盘底板，不是发光面
  const kbBl = box(26.2, 9.0, 0.02, kit.rubber);
  kbBl.position.set(0, 4.4, DECK + 0.01);
  keyboard.add(kbBl);
  const rowY = [8.2, 6.55, 4.9, 3.25, 1.6];
  const rowKeyCount = [14, 14, 13, 12, 8];
  for (let r = 0; r < rowY.length; r++) {
    const count = rowKeyCount[r];
    const keyW = 25.6 / count - 0.12;
    for (let c = 0; c < count; c++) {
      const isSpace = r === 4 && c >= 2 && c <= 5;
      const w = isSpace ? keyW * 4 + 0.36 : keyW;
      const cap = rounded(w, 1.32, 0.1, 0.06, kit.aluminumDark);
      cap.position.set(-12.8 + c * (keyW + 0.12) + w / 2, rowY[r], DECK + 0.06);
      keyboard.add(cap);
    }
  }
  root.add(keyboard);
  parts.set("keyboard", keyboard);

  /* ---------------- 4. 触控板（玻璃 + 支架 + 排线） ---------------- */
  const trackpad = markPart(new THREE.Group(), {
    id: "trackpad",
    name: "触控板",
    explode: [0, 0, -2.2],
    stage: 2
  });
  const tpGlass = rounded(11.6, 6.6, 0.06, 0.28, kit.glass);
  tpGlass.position.set(0, -4.9, DECK + 0.03);
  trackpad.add(tpGlass);
  const tpBracket = rounded(11.2, 6.2, 0.1, 0.2, kit.aluminumDark);
  tpBracket.position.set(0, -4.9, DECK - 0.06);
  trackpad.add(tpBracket);
  const tpFlex = box(4.6, 0.5, 0.03, kit.gold);
  tpFlex.position.set(0, -7.6, DECK - 0.1);
  trackpad.add(tpFlex);
  root.add(trackpad);
  parts.set("trackpad", trackpad);

  /* ---------------- 5. 主板（CPU/GPU/内存槽/供电/屏蔽罩/连接座） ---------------- */
  const board = markPart(new THREE.Group(), {
    id: "laptop-mainboard",
    name: "主板",
    explode: [0, 0, 4.2],
    stage: 3
  });
  const pcb = box(13.2, 9.6, 0.09, kit.pcb);
  pcb.position.set(-4.6, 3.2, FLOOR + 0.42);
  board.add(pcb);
  const cpu = box(2.6, 2.6, 0.1, kit.chip);
  cpu.position.set(-6.2, 5.2, FLOOR + 0.52);
  board.add(cpu);
  const cpuIhs = box(2.0, 2.0, 0.05, kit.copper);
  cpuIhs.position.set(-6.2, 5.2, FLOOR + 0.6);
  board.add(cpuIhs);
  const gpu = box(2.2, 1.8, 0.1, kit.chip);
  gpu.position.set(-3.4, 5.4, FLOOR + 0.52);
  board.add(gpu);
  for (let i = 0; i < 6; i++) {
    const choke = box(0.7, 0.7, 0.14, kit.chip);
    choke.position.set(-9.4 + (i % 3) * 0.9, 3.0 - Math.floor(i / 3) * 0.95, FLOOR + 0.5);
    board.add(choke);
  }
  const shields: Array<[number, number, number, number]> = [
    [-1.2, 6.4, 3.2, 2.0],
    [-1.2, 4.0, 2.6, 1.6],
    [-8.0, 1.2, 3.0, 1.6]
  ];
  for (const [sx, sy, sw, sh] of shields) {
    const shield = box(sw, sh, 0.08, kit.aluminumDark);
    shield.position.set(sx, sy, FLOOR + 0.5);
    board.add(shield);
  }
  for (const [x, y, w] of [[-1.0, 8.2, 1.4], [0.6, 7.4, 1.0], [0.4, 1.6, 0.8], [0.4, 2.6, 0.8]] as const) {
    const conn = box(w, 0.3, 0.12, kit.plastic);
    conn.position.set(x, y, FLOOR + 0.5);
    board.add(conn);
  }
  root.add(board);
  parts.set("laptop-mainboard", board);

  /* ---------------- 6. 散热（双热管 + 双鳍片 + 冷板） ---------------- */
  const cooling = markPart(new THREE.Group(), {
    id: "heatsink",
    name: "散热模组",
    explode: [0, 0, 6.0],
    stage: 3
  });
  for (const y of [5.2, 3.6]) {
    const pipe = cylinder(0.2, 8.6, kit.copper, 14);
    pipe.rotation.z = Math.PI / 2;
    pipe.position.set(-3.8, y, FLOOR + 0.66);
    cooling.add(pipe);
    const bend = cylinder(0.2, 2.6, kit.copper, 14);
    bend.rotation.x = Math.PI / 2;
    bend.position.set(0.6, y, FLOOR + 0.66);
    cooling.add(bend);
  }
  const coldPlate = box(3.4, 2.4, 0.12, kit.copper);
  coldPlate.position.set(-5.2, 4.6, FLOOR + 0.64);
  cooling.add(coldPlate);
  for (const side of [-1, 1]) {
    for (let i = 0; i < 14; i++) {
      const fin = box(0.05, 3.2, 0.8, kit.copper);
      fin.position.set(side * (8.0 + i * 0.13), 3.4, FLOOR + 0.55);
      cooling.add(fin);
    }
  }
  root.add(cooling);
  parts.set("heatsink", cooling);

  /* ---------------- 7. 双风扇（各 11 片叶 + 轮毂 + 外框） ---------------- */
  for (const [id, name, x] of [["fan-left", "左风扇", -11.6], ["fan-right", "右风扇", 9.4]] as const) {
    const fanGroup = markPart(new THREE.Group(), { id, name, explode: [x < 0 ? -7 : 7, 0, 5.4], stage: 3 });
    const housing = cylinder(2.2, 0.42, kit.fan, 28);
    housing.position.set(x, 2.6, FLOOR + 0.42);
    fanGroup.add(housing);
    const rim = cylinder(2.35, 0.12, kit.aluminumDark, 28);
    rim.position.set(x, 2.6, FLOOR + 0.66);
    fanGroup.add(rim);
    const hub = cylinder(0.52, 0.3, kit.aluminumDark, 18);
    hub.position.set(x, 2.6, FLOOR + 0.62);
    fanGroup.add(hub);
    for (let b = 0; b < 11; b++) {
      const blade = box(1.5, 0.45, 0.04, kit.fan);
      const angle = (b / 11) * Math.PI * 2;
      blade.position.set(x + Math.cos(angle) * 1.2, 2.6 + Math.sin(angle) * 1.2, FLOOR + 0.62);
      blade.rotation.z = angle + 0.5;
      fanGroup.add(blade);
    }
    root.add(fanGroup);
    parts.set(id, fanGroup);
  }

  /* ---------------- 8. 电池（4 片电芯 + BMS + 排线） ---------------- */
  const battery = markPart(new THREE.Group(), {
    id: "laptop-battery",
    name: "电池（4 芯）",
    explode: [0, 0, -4.6],
    stage: 3
  });
  const cells: Array<[number, number, number, number]> = [
    [-10.2, -6.6, 8.2, 4.0], [-1.0, -6.6, 8.2, 4.0], [8.2, -6.6, 8.2, 4.0], [15.8, -6.6, 4.8, 4.0]
  ];
  for (const [x, y, w, h] of cells) {
    const cell = rounded(w, h, 0.5, 0.12, kit.battery);
    cell.position.set(x, y, FLOOR + 0.32);
    battery.add(cell);
  }
  const bms = box(3.0, 1.2, 0.08, kit.pcb);
  bms.position.set(11.6, -3.6, FLOOR + 0.34);
  battery.add(bms);
  const bmsFlex = box(6.2, 0.36, 0.03, kit.gold);
  bmsFlex.position.set(2.2, -3.6, FLOOR + 0.36);
  battery.add(bmsFlex);
  root.add(battery);
  parts.set("laptop-battery", battery);

  /* ---------------- 9. 扬声器（左右音腔 + 振膜） ---------------- */
  const speakers = markPart(new THREE.Group(), {
    id: "laptop-speakers",
    name: "扬声器",
    explode: [0, 0, -2.8],
    stage: 4
  });
  for (const side of [-1, 1]) {
    const chamber = rounded(5.2, 2.2, 0.42, 0.1, kit.plastic);
    chamber.position.set(side * 11.2, 0.2, FLOOR + 0.3);
    speakers.add(chamber);
    const diaphragm = cylinder(0.7, 0.14, kit.rubber, 22);
    diaphragm.rotation.x = Math.PI / 2;
    diaphragm.position.set(side * 11.2, 0.2, FLOOR + 0.5);
    speakers.add(diaphragm);
  }
  root.add(speakers);
  parts.set("laptop-speakers", speakers);

  /* ---------------- 10. 接口（USB-C ×2 / HDMI / 音频 / SD） ---------------- */
  const ports = markPart(new THREE.Group(), {
    id: "io-ports",
    name: "接口",
    explode: [0, 0, 0],
    stage: 4
  });
  const portSpecs: Array<[number, number, number, number]> = [
    [-halfW + 0.02, -3.2, 0.5, 0.85],
    [-halfW + 0.02, -5.0, 0.5, 0.85],
    [halfW - 0.02, -3.4, 0.5, 0.7],
    [halfW - 0.02, -5.2, 0.5, 0.45],
    [halfW - 0.02, 6.4, 0.55, 0.3]
  ];
  for (const [x, y, h, d] of portSpecs) {
    const shell = box(0.28, h, d, kit.aluminumDark);
    shell.position.set(x, y, FLOOR + 0.55);
    ports.add(shell);
    const tongue = box(0.16, h * 0.6, d * 0.6, kit.gold);
    tongue.position.set(x - Math.sign(x) * 0.05, y, FLOOR + 0.55);
    ports.add(tongue);
  }
  const jack = cylinder(0.26, 0.28, kit.rubber, 18);
  jack.rotation.z = Math.PI / 2;
  jack.position.set(-halfW + 0.06, 6.6, FLOOR + 0.55);
  ports.add(jack);
  root.add(ports);
  parts.set("io-ports", ports);

  /* ---------------- 11. 电源键（指纹环） ---------------- */
  const power = markPart(new THREE.Group(), {
    id: "power-button",
    name: "电源键",
    explode: [0, 0, 1.6],
    stage: 4
  });
  const powerKey = cylinder(0.48, 0.1, kit.aluminumDark, 20);
  powerKey.position.set(13.6, 9.2, DECK + 0.05);
  power.add(powerKey);
  const ring = cylinder(0.6, 0.03, kit.gold, 24);
  ring.position.set(13.6, 9.2, DECK + 0.01);
  power.add(ring);
  root.add(power);
  parts.set("power-button", power);

  /* ---------------- 12. 摄像头模组 ---------------- */
  const cam = markPart(new THREE.Group(), {
    id: "webcam",
    name: "摄像头",
    explode: [0, 0, 3.0],
    stage: 4
  });
  const camBody = box(1.4, 0.42, 0.14, kit.plastic);
  camBody.position.set(0, D * 0.465 - 0.42, 0.14);
  cam.add(camBody);
  const camLens = cylinder(0.14, 0.05, kit.glass, 16);
  camLens.rotation.x = Math.PI / 2;
  camLens.position.set(0, D * 0.465 - 0.42, 0.22);
  cam.add(camLens);
  lidInner.add(cam);
  parts.set("webcam", cam);

  /* ---------------- 13. SSD（M.2 2280） ---------------- */
  const ssd = markPart(new THREE.Group(), { id: "ssd", name: "固态硬盘（M.2）", explode: [3.0, 0, 2.0], stage: 4 });
  const ssdPcb = box(6.4, 1.9, 0.05, kit.pcb);
  ssdPcb.position.set(-1.2, -1.2, FLOOR + 0.36);
  ssd.add(ssdPcb);
  for (let i = 0; i < 4; i++) {
    const nand = box(1.2, 1.2, 0.09, kit.chip);
    nand.position.set(-3.4 + i * 1.5, -1.2, FLOOR + 0.42);
    ssd.add(nand);
  }
  const fingers = box(0.5, 1.6, 0.03, kit.gold);
  fingers.position.set(-4.8, -1.2, FLOOR + 0.36);
  ssd.add(fingers);
  root.add(ssd);
  parts.set("ssd", ssd);

  /* ---------------- 14. 内存（两条 SO-DIMM） ---------------- */
  const memory = markPart(new THREE.Group(), { id: "memory", name: "内存插槽", explode: [3.0, 0, 3.2], stage: 4 });
  for (let m = 0; m < 2; m++) {
    const dimm = box(6.8, 0.85, 0.05, kit.pcb);
    dimm.position.set(-0.6, 0.9 + m * 1.05, FLOOR + 0.36);
    memory.add(dimm);
    for (let i = 0; i < 8; i++) {
      const pkg = box(0.55, 0.55, 0.07, kit.chip);
      pkg.position.set(-3.4 + i * 0.85, 0.9 + m * 1.05, FLOOR + 0.42);
      memory.add(pkg);
    }
  }
  root.add(memory);
  parts.set("memory", memory);

  // 场景相机固定在 (+X, +Y, +Z) 方向；笔记本的"用户侧"是 -Y，整体转 180° 让屏幕正面朝向相机
  root.rotation.z = Math.PI;

  // 场景是 **Y 轴向上**（阴影平面 `rotation.x = -90°` 落在 XZ 平面），而本文件统一按
  // "X 宽 / Y 深 / Z 厚"建模。这里把整台机器绕 X 轴转 -90°，让"厚"的方向立起来，
  // 机身平放在地面上；同时本地 -Y（用户侧）正好朝 +Z（相机侧），打开屏幕后是正面视角。
  const stage = new THREE.Group();
  stage.add(root);
  stage.rotation.x = -Math.PI / 2;
  stage.position.y = 1.3; // 抬到底面之上，避免与阴影平面穿插

  return { root: stage, parts, size: { x: W, y: D, z: 18 } };
}

/* -------------------------------------------------------------------------- */
/**
 * 6.1 英寸直板旗舰（场景单位 cm：7.15 × 14.76 × 0.79，厚度做了 1.6 倍夸张便于观察）。
 *
 * <p>与平板/笔记本同一套部件纪律：中框是"边框 + 内腔 + 天线断点 + 螺柱"的装配体，
 * 屏幕是玻璃/OCA/触控/发光层四层，主板带 SoC 屏蔽罩与 5 个连接座，电池是双电芯 + BMS + 拉胶。
 */
function buildPhone(): DeviceBuild {
  const root = new THREE.Group();
  const parts = new Map<string, THREE.Object3D>();

  const W = 7.15;
  const H = 14.76;
  const T = 0.79;
  const halfW = W / 2;
  const halfH = H / 2;

  /* ---------------- 1. 中框与后盖 ---------------- */
  const body = markPart(new THREE.Group(), {
    id: "chassis-middle",
    name: "中框与后盖",
    explode: [0, 0, -5.5],
    stage: 1
  });
  // 边框：四条边（真实机型的中框是铣削环）
  for (const [w, h, x, y] of [
    [W, 0.16, 0, halfH - 0.08], [W, 0.16, 0, -halfH + 0.08],
    [0.16, H - 0.32, halfW - 0.08, 0], [0.16, H - 0.32, -halfW + 0.08, 0]
  ] as const) {
    const rail = rounded(w, h, T, 0.07, kit.aluminum);
    rail.position.set(x, y, 0);
    body.add(rail);
  }
  // 内腔底板
  const innerPlate = rounded(W - 0.3, H - 0.3, 0.08, 0.1, kit.aluminumDark);
  innerPlate.position.z = -T / 2 + 0.1;
  body.add(innerPlate);
  // 天线断点（四角注塑条）
  for (const [x, y] of [[-halfW + 0.08, halfH - 0.9], [halfW - 0.08, halfH - 0.9], [-halfW + 0.08, -halfH + 0.9], [halfW - 0.08, -halfH + 0.9]] as const) {
    const strip = box(0.18, 1.2, T * 0.9, kit.rubber);
    strip.position.set(x, y, 0);
    body.add(strip);
  }
  // 螺柱 6 个
  for (const [x, y] of [[-2.6, 5.6], [2.6, 5.6], [-2.6, 0], [2.6, 0], [-2.6, -5.6], [2.6, -5.6]] as const) {
    const boss = cylinder(0.1, 0.28, kit.aluminumDark, 10);
    boss.rotation.x = Math.PI / 2;
    boss.position.set(x, y, -0.1);
    body.add(boss);
  }
  // 后盖玻璃 + 摄像头平台
  const backGlass = rounded(W - 0.14, H - 0.14, 0.1, 0.42, kit.glass);
  backGlass.position.z = -T / 2 - 0.02;
  body.add(backGlass);
  const plateau = rounded(2.5, 2.5, 0.16, 0.3, kit.aluminumDark);
  plateau.position.set(-1.85, halfH - 2.6, -T / 2 - 0.12);
  body.add(plateau);
  // 品牌标识（细长条）
  const logo = box(1.1, 0.12, 0.02, kit.aluminum);
  logo.position.set(0, -0.4, -T / 2 - 0.09);
  body.add(logo);
  root.add(body);
  parts.set("chassis-middle", body);

  /* ---------------- 2. 显示屏总成（玻璃 / OCA / 触控 / 发光层 / 边框） ---------------- */
  const display = markPart(new THREE.Group(), {
    id: "display",
    name: "显示屏总成",
    explode: [0, 0, 6.0],
    stage: 1
  });
  const coverGlass = rounded(W - 0.16, H - 0.16, 0.1, 0.45, kit.glass);
  coverGlass.position.z = T / 2 - 0.05;
  display.add(coverGlass);
  const oca = box(W - 0.5, H - 0.5, 0.03, kit.glass);
  oca.position.z = T / 2 - 0.12;
  display.add(oca);
  const touch = box(W - 0.5, H - 0.5, 0.03, kit.plastic);
  touch.position.z = T / 2 - 0.16;
  display.add(touch);
  const oled = box(W - 0.7, H - 0.7, 0.05, kit.screen);
  oled.position.z = T / 2 - 0.2;
  display.add(oled);
  const bezel = rounded(W - 0.3, H - 0.3, 0.04, 0.4, kit.rubber);
  bezel.position.z = T / 2 - 0.23;
  display.add(bezel);
  // 听筒开孔（细长缝）
  const slot = box(1.0, 0.05, 0.03, kit.rubber);
  slot.position.set(0, halfH - 0.34, T / 2 - 0.02);
  display.add(slot);
  root.add(display);
  parts.set("display", display);

  /* ---------------- 3. 后置三摄（镜环 / 镜筒 / 镜片 / 闪光 / LiDAR） ---------------- */
  const camera = markPart(new THREE.Group(), {
    id: "rear-camera",
    name: "后置摄像头模组",
    explode: [0, 6.0, -2.2],
    stage: 2
  });
  const camPositions: Array<[number, number]> = [[-2.45, halfH - 2.2], [-1.25, halfH - 2.2], [-1.85, halfH - 3.4]];
  for (const [x, y] of camPositions) {
    const ring = cylinder(0.46, 0.1, kit.aluminumDark, 26);
    ring.rotation.x = Math.PI / 2;
    ring.position.set(x, y, -T / 2 - 0.2);
    camera.add(ring);
    const barrel = cylinder(0.34, 0.16, kit.plastic, 22);
    barrel.rotation.x = Math.PI / 2;
    barrel.position.set(x, y, -T / 2 - 0.13);
    camera.add(barrel);
    const lens = cylinder(0.26, 0.05, kit.glass, 22);
    lens.rotation.x = Math.PI / 2;
    lens.position.set(x, y, -T / 2 - 0.24);
    camera.add(lens);
  }
  const flash = cylinder(0.2, 0.06, kit.label, 18);
  flash.rotation.x = Math.PI / 2;
  flash.position.set(-0.7, halfH - 3.4, -T / 2 - 0.16);
  camera.add(flash);
  const lidar = cylinder(0.16, 0.05, kit.rubber, 16);
  lidar.rotation.x = Math.PI / 2;
  lidar.position.set(-2.45, halfH - 3.4, -T / 2 - 0.16);
  camera.add(lidar);
  root.add(camera);
  parts.set("rear-camera", camera);

  /* ---------------- 4. 前置摄像头 ---------------- */
  const front = markPart(new THREE.Group(), {
    id: "front-camera",
    name: "前置摄像头",
    explode: [0, 8, 2.6],
    stage: 4
  });
  const frontModule = box(0.5, 0.5, 0.1, kit.plastic);
  frontModule.position.set(0.55, halfH - 0.42, T / 2 - 0.18);
  front.add(frontModule);
  const frontLens = cylinder(0.14, 0.04, kit.glass, 16);
  frontLens.rotation.x = Math.PI / 2;
  frontLens.position.set(0.55, halfH - 0.42, T / 2 - 0.1);
  front.add(frontLens);
  root.add(front);
  parts.set("front-camera", front);

  /* ---------------- 5. 主板（L 形 PCB + SoC 屏蔽罩 + 连接座 + SIM） ---------------- */
  const board = markPart(new THREE.Group(), {
    id: "mainboard",
    name: "主板",
    explode: [0, 5.2, -1.6],
    stage: 3
  });
  const upperPcb = box(W - 0.6, 4.2, 0.1, kit.pcb);
  upperPcb.position.set(0, halfH - 2.6, 0);
  board.add(upperPcb);
  const lowerPcb = box(3.0, 3.4, 0.1, kit.pcb);
  lowerPcb.position.set(1.5, halfH - 6.2, 0);
  board.add(lowerPcb);
  const soc = box(0.9, 0.9, 0.12, kit.chip);
  soc.position.set(-0.9, halfH - 3.0, 0.1);
  board.add(soc);
  const socShield = box(1.1, 1.1, 0.04, kit.aluminumDark);
  socShield.position.set(-0.9, halfH - 3.0, 0.17);
  board.add(socShield);
  // 屏蔽罩与芯片
  for (const [x, y, w, h] of [[0.5, halfH - 2.6, 0.8, 0.7], [1.5, halfH - 3.4, 0.7, 0.6], [-2.2, halfH - 3.6, 0.9, 0.8], [1.5, halfH - 5.4, 0.8, 0.9]] as const) {
    const shield = box(w, h, 0.08, kit.aluminumDark);
    shield.position.set(x, y, 0.08);
    board.add(shield);
  }
  // 连接座 ×5
  for (const [x, y, w] of [[-2.6, halfH - 4.6, 0.7], [-2.6, halfH - 5.2, 0.5], [2.4, halfH - 4.4, 0.6], [0.2, halfH - 4.6, 0.5], [2.4, halfH - 6.0, 0.4]] as const) {
    const conn = box(w, 0.24, 0.12, kit.plastic);
    conn.position.set(x, y, 0.1);
    board.add(conn);
  }
  // SIM 卡托
  const sim = box(1.0, 0.8, 0.06, kit.gold);
  sim.position.set(-2.6, halfH - 1.2, 0.02);
  board.add(sim);
  // 石墨散热片（贴在主板背面）
  const graphite = box(W - 1.0, 4.0, 0.02, kit.rubber);
  graphite.position.set(0, halfH - 2.6, -0.06);
  board.add(graphite);
  root.add(board);
  parts.set("mainboard", board);

  /* ---------------- 6. 电池（双电芯 + BMS + 拉胶条） ---------------- */
  const battery = markPart(new THREE.Group(), {
    id: "battery",
    name: "电池总成",
    explode: [0, -3.0, -0.8],
    stage: 3
  });
  const cell1 = rounded(W - 0.5, 5.6, 0.34, 0.1, kit.battery);
  cell1.position.set(0, -1.2, 0);
  battery.add(cell1);
  const cell2 = rounded(W - 0.5, 3.6, 0.34, 0.1, kit.battery);
  cell2.position.set(0, -6.0, 0);
  battery.add(cell2);
  const bms = box(1.6, 0.8, 0.06, kit.pcb);
  bms.position.set(-1.8, 1.6, 0.02);
  battery.add(bms);
  const flex = box(2.4, 0.3, 0.03, kit.gold);
  flex.position.set(0.2, 1.6, 0.06);
  battery.add(flex);
  const tab = box(1.2, 0.6, 0.02, kit.label);
  tab.position.set(2.4, -4.2, 0.2);
  battery.add(tab);
  root.add(battery);
  parts.set("battery", battery);

  /* ---------------- 7. 充电接口（USB-C 壳 + 舌片 + 针脚 + 尾插排线） ---------------- */
  const port = markPart(new THREE.Group(), {
    id: "charging-port",
    name: "充电接口（尾插）",
    explode: [0, -7.6, 0],
    stage: 4
  });
  const shell = box(1.5, 0.46, 0.4, kit.aluminumDark);
  shell.position.set(0, -halfH + 0.18, 0);
  port.add(shell);
  const tongue = box(1.2, 0.2, 0.26, kit.plastic);
  tongue.position.set(0, -halfH + 0.18, 0.02);
  port.add(tongue);
  for (let i = 0; i < 12; i++) {
    const pin = box(0.04, 0.1, 0.02, kit.gold);
    pin.position.set(-0.5 + i * 0.09, -halfH + 0.18, 0.16);
    port.add(pin);
  }
  const tailFlex = box(0.7, 1.6, 0.03, kit.gold);
  tailFlex.position.set(0, -halfH + 1.1, -0.02);
  port.add(tailFlex);
  root.add(port);
  parts.set("charging-port", port);

  /* ---------------- 8. 扬声器（底部长条 + 出音孔） ---------------- */
  const speaker = markPart(new THREE.Group(), {
    id: "speaker-module",
    name: "扬声器模块",
    explode: [3, -6.2, 0],
    stage: 4
  });
  const spkBox = rounded(2.6, 1.0, 0.28, 0.08, kit.plastic);
  spkBox.position.set(1.9, -halfH + 1.5, 0);
  speaker.add(spkBox);
  for (let i = 0; i < 6; i++) {
    const hole = cylinder(0.045, 0.06, kit.rubber, 8);
    hole.rotation.x = Math.PI / 2;
    hole.position.set(0.9 + i * 0.16, -halfH + 0.06, 0.06);
    speaker.add(hole);
  }
  root.add(speaker);
  parts.set("speaker-module", speaker);

  /* ---------------- 9. 听筒与顶部发声 ---------------- */
  const earpiece = markPart(new THREE.Group(), {
    id: "speaker",
    name: "听筒与顶部发声",
    explode: [0, 7.6, 0.6],
    stage: 4
  });
  const earBox = box(1.8, 0.24, 0.16, kit.plastic);
  earBox.position.set(0, halfH - 0.34, 0.28);
  earpiece.add(earBox);
  const earMesh = box(1.1, 0.05, 0.02, kit.rubber);
  earMesh.position.set(0, halfH - 0.34, 0.36);
  earpiece.add(earMesh);
  root.add(earpiece);
  parts.set("speaker", earpiece);

  /* ---------------- 10. 振动马达（线性马达） ---------------- */
  const haptic = markPart(new THREE.Group(), {
    id: "haptic",
    name: "振动马达",
    explode: [-3, -6.2, 0],
    stage: 4
  });
  const motorBody = rounded(1.6, 0.9, 0.34, 0.08, kit.aluminumDark);
  motorBody.position.set(-2.0, -halfH + 2.4, 0);
  haptic.add(motorBody);
  const weight = box(0.9, 0.5, 0.2, kit.chip);
  weight.position.set(-2.0, -halfH + 2.4, 0.04);
  haptic.add(weight);
  root.add(haptic);
  parts.set("haptic", haptic);

  /* ---------------- 11. 侧边按键 ---------------- */
  const buttons = markPart(new THREE.Group(), {
    id: "buttons",
    name: "侧边按键",
    explode: [3.6, 0, 0],
    stage: 4
  });
  for (const [y, h] of [[4.2, 1.6], [2.2, 1.4], [-3.4, 1.2]] as const) {
    const key = box(0.12, h, 0.3, kit.aluminumDark);
    key.position.set(halfW - 0.02, y, 0);
    buttons.add(key);
  }
  root.add(buttons);
  parts.set("buttons", buttons);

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
