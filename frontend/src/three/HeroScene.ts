/**
 * 登录页 3D 主视觉（轻量场景）。
 *
 * <p><b>当前状态</b>：登录页已改用 `MoltenMetal`（WebGL2 熔融金属背景），本类不再被引用。
 * 保留原因：它是一套可复用的"无交互产品舞台"（镜头窗口 + 呼吸感 + 可 kill 的 timeline），
 * 后续做产品页/发布会页可直接复用；若确认无此需求再删除（git 历史可取回）。
 *
 * <p>与 `DeviceScene` 的区别：这里没有拾取、拆解滑杆与业务面板，
 * 只负责"产品发布会"式的镜头与呼吸感。独立实现避免把交互逻辑带进登录页。
 *
 * <p>生命周期：路由离开必须 `dispose()`；页面隐藏时暂停渲染；reduced-motion 下不播放镜头。
 */
import * as THREE from "three";
import { RoomEnvironment } from "three/addons/environments/RoomEnvironment.js";
import { DEVICE_BUILDERS } from "./builders";
import { ensureGsap, prefersReducedMotion } from "@/motion/gsap";

const STAGE_WINDOWS: Record<number, [number, number]> = {
  1: [0, 0.34],
  2: [0.26, 0.6],
  3: [0.52, 0.86],
  4: [0.78, 1]
};

function smooth(value: number): number {
  const x = Math.min(1, Math.max(0, value));
  return x * x * (3 - 2 * x);
}

export class HeroScene {
  private container: HTMLElement;
  private renderer: THREE.WebGLRenderer;
  private scene = new THREE.Scene();
  private camera: THREE.PerspectiveCamera;
  private root = new THREE.Group();
  private model: THREE.Object3D;
  private basePositions = new Map<string, THREE.Vector3>();
  private stageOf = new Map<string, number>();
  private pmrem: THREE.PMREMGenerator;
  private envTexture: THREE.Texture | null = null;
  private frameId = 0;
  private disposed = false;
  private pointer = { x: 0, y: 0 };
  private targetPointer = { x: 0, y: 0 };
  private gsap = ensureGsap();
  private timelines: gsap.core.Timeline[] = [];
  private resizeObserver: ResizeObserver | null = null;
  private explodeValue = 0;

  constructor(container: HTMLElement) {
    this.container = container;
    const canvas = document.createElement("canvas");
    canvas.className = "hero-canvas";
    canvas.setAttribute("aria-hidden", "true");
    container.appendChild(canvas);

    this.renderer = new THREE.WebGLRenderer({ canvas, antialias: true, alpha: true, powerPreference: "high-performance" });
    this.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 1.8));
    this.renderer.toneMapping = THREE.ACESFilmicToneMapping;
    this.renderer.toneMappingExposure = 1.68;
    this.renderer.shadowMap.enabled = true;
    this.renderer.shadowMap.type = THREE.PCFSoftShadowMap;

    const rect = container.getBoundingClientRect();
    this.camera = new THREE.PerspectiveCamera(30, Math.max(0.4, rect.width / Math.max(1, rect.height)), 0.1, 300);

    this.pmrem = new THREE.PMREMGenerator(this.renderer);

    this.setupLights();
    try {
      const room = new RoomEnvironment();
      this.envTexture = this.pmrem.fromScene(room, 0.05).texture;
      this.scene.environment = this.envTexture;
      this.scene.environmentIntensity = 0.5;
      room.dispose();
    } catch {
      /* 有方向光即可用 */
    }

    const build = DEVICE_BUILDERS.LAPTOP.build();
    this.model = build.root;
    // 构图：设备放在画面中右侧、卡片下方，左侧留给标题（避免与登录卡互相遮挡）
    this.model.position.set(1.2, -2.4, 0);
    this.model.scale.setScalar(1.0);
    this.model.rotation.y = -0.24;
    this.model.rotation.x = 0.04;
    this.model.traverse((child) => {
      if (child instanceof THREE.Mesh) {
        child.castShadow = true;
        child.receiveShadow = true;
      }
    });
    build.parts.forEach((object, id) => {
      object.userData.partId = id;
      this.basePositions.set(id, object.position.clone());
      this.stageOf.set(id, Number(object.userData.stage ?? 1));
    });
    this.root.add(this.model);
    this.scene.add(this.root);

    const box = new THREE.Box3().setFromObject(this.model);
    const size = box.getSize(new THREE.Vector3());
    const center = box.getCenter(new THREE.Vector3());
    const maxDim = Math.max(size.x, size.y, size.z);
    const distance = (maxDim / (2 * Math.tan(THREE.MathUtils.degToRad(this.camera.fov) / 2))) * 1.22;
    this.camera.position.set(center.x + distance * 0.2, center.y + distance * 0.12, center.z + distance * 0.96);
    this.camera.lookAt(center.x + 1.6, center.y * 0.5, center.z);
    this.scene.add(this.camera);

    // 地面阴影
    const shadow = new THREE.Mesh(
      new THREE.PlaneGeometry(220, 220),
      new THREE.ShadowMaterial({ color: 0x02090a, opacity: 0.35 })
    );
    shadow.rotation.x = -Math.PI / 2;
    shadow.position.y = box.min.y - 0.5;
    shadow.receiveShadow = true;
    this.scene.add(shadow);

    this.animate(distance);

    window.addEventListener("pointermove", this.onPointerMove, { passive: true });
    this.resizeObserver = new ResizeObserver(() => this.resize());
    this.resizeObserver.observe(container);
    this.resize();
    this.loop();
  }

  private setupLights(): void {
    this.scene.add(new THREE.HemisphereLight(0xbfe9e2, 0x04090a, 0.5));
    const key = new THREE.DirectionalLight(0xffffff, 4.2);
    key.position.set(22, 30, 20);
    key.castShadow = true;
    key.shadow.mapSize.set(1024, 1024);
    key.shadow.camera.left = -40;
    key.shadow.camera.right = 40;
    key.shadow.camera.top = 40;
    key.shadow.camera.bottom = -40;
    key.shadow.bias = -0.0007;
    this.scene.add(key);

    const rim = new THREE.DirectionalLight(0x9fe6da, 3.4);
    rim.position.set(-20, 8, -18);
    this.scene.add(rim);

    const fill = new THREE.DirectionalLight(0x9fc6ff, 0.8);
    fill.position.set(10, -6, 18);
    this.scene.add(fill);

    // 屏幕溢出的柔光：让"设备"在深色背景里有明确的发光面
    const screenGlow = new THREE.PointLight(0x2fd0b2, 30, 70, 2);
    screenGlow.position.set(0, 10, 12);
    this.scene.add(screenGlow);
  }

  private animate(distance: number): void {
    if (prefersReducedMotion()) {
      return;
    }
    const startZ = distance * 1.55;
    const endZ = distance * 0.94;

    const timeline = this.gsap.timeline();
    // ① 镜头推进 ② 模型轻微展开 ③ 复位为"待机呼吸"
    timeline.fromTo(
      this.camera.position,
      { z: startZ, y: this.camera.position.y + distance * 0.16 },
      { z: endZ, y: this.camera.position.y, duration: 2.6, ease: "power2.inOut" },
      0
    );
    timeline.fromTo(
      this.root.rotation,
      { y: -0.5 },
      { y: 0, duration: 2.8, ease: "power2.out" },
      0
    );
    timeline.to(
      { value: 0 },
      {
        value: 0.16,
        duration: 2.2,
        ease: "power2.inOut",
        onUpdate: () => {
          this.applyExplode(0.16);
        }
      },
      0.5
    );
    this.timelines.push(timeline);

    const float = this.gsap.to(this.root.position, {
      y: 0.55,
      duration: 5.2,
      ease: "sine.inOut",
      yoyo: true,
      repeat: -1
    });
    this.timelines.push(float as unknown as gsap.core.Timeline);
  }

  /** 登录成功的"收束"：模型退远、镜头下压，给页面转场一个方向感。 */
  playExit(): Promise<void> {
    if (prefersReducedMotion()) {
      return Promise.resolve();
    }
    return new Promise((resolve) => {
      this.gsap.to(this.camera.position, {
        z: this.camera.position.z * 1.35,
        y: this.camera.position.y - 2.5,
        duration: 0.55,
        ease: "power2.in",
        onComplete: () => resolve()
      });
      this.gsap.to(this.root.rotation, { y: 0.55, duration: 0.55, ease: "power2.in" });
      this.gsap.to(this.container, { opacity: 0, duration: 0.5, ease: "power2.in" });
    });
  }

  private applyExplode(progress: number): void {
    this.explodeValue = progress;
    this.model.traverse((object) => {
      const id = object.userData.partId as string | undefined;
      if (!id) {
        return;
      }
      const base = this.basePositions.get(id);
      if (!base) {
        return;
      }
      const stage = this.stageOf.get(id) ?? 1;
      const [start, end] = STAGE_WINDOWS[stage] ?? [0, 1];
      const t = smooth((progress - start) / Math.max(0.001, end - start));
      const explode = (object.userData.explode as [number, number, number] | undefined) ?? [0, 0, 0];
      object.position.set(base.x + explode[0] * t * 0.55, base.y + explode[1] * t * 0.55, base.z + explode[2] * t * 0.55);
    });
  }

  private onPointerMove = (event: PointerEvent): void => {
    if (prefersReducedMotion()) {
      return;
    }
    this.targetPointer.x = (event.clientX / window.innerWidth - 0.5) * 2;
    this.targetPointer.y = (event.clientY / window.innerHeight - 0.5) * 2;
  };

  private loop = (): void => {
    if (this.disposed) {
      return;
    }
    this.frameId = requestAnimationFrame(this.loop);
    if (document.hidden) {
      return;
    }
    this.pointer.x += (this.targetPointer.x - this.pointer.x) * 0.045;
    this.pointer.y += (this.targetPointer.y - this.pointer.y) * 0.045;

    this.root.rotation.y += 0.0016;
    this.camera.position.x += (this.pointer.x * 1.6 - (this.camera.position.x - this.baseCameraX)) * 0.04;
    this.camera.position.y += (-this.pointer.y * 1.1 - (this.camera.position.y - this.baseCameraY)) * 0.04;
    this.camera.lookAt(1.6, 5.4, 0);
    this.renderer.render(this.scene, this.camera);
  };

  private baseCameraX = 0;
  private baseCameraY = 0;

  resize(): void {
    const rect = this.container.getBoundingClientRect();
    const width = Math.max(1, Math.floor(rect.width));
    const height = Math.max(1, Math.floor(rect.height));
    this.renderer.setSize(width, height, false);
    this.camera.aspect = width / height;
    this.camera.updateProjectionMatrix();
    if (!this.baseCameraX) {
      this.baseCameraX = this.camera.position.x;
      this.baseCameraY = this.camera.position.y;
    }
  }

  dispose(): void {
    if (this.disposed) {
      return;
    }
    this.disposed = true;
    cancelAnimationFrame(this.frameId);
    for (const timeline of this.timelines) {
      timeline.kill();
    }
    this.timelines = [];
    this.resizeObserver?.disconnect();
    window.removeEventListener("pointermove", this.onPointerMove);
    this.scene.traverse((child) => {
      if (child instanceof THREE.Mesh) {
        child.geometry.dispose();
      }
    });
    this.envTexture?.dispose();
    this.pmrem.dispose();
    this.renderer.dispose();
    this.renderer.domElement.remove();
  }

  getExplode(): number {
    return this.explodeValue;
  }
}
