/**
 * 设备 3D 场景（一个页面一个实例；设备类型可切换）。
 *
 * <p>职责边界：
 * - 只负责 three.js（相机、光照、拆解、拾取、聚焦、投影），不碰业务数据与 DOM 结构；
 * - 业务侧通过 `onSelect` / `onFrame` 拿到部件 ID 与屏幕坐标，用于右侧信息面板与热点；
 * - 所有资源在 `dispose()` 中释放，路由离开即调用（验收要求：无重复注册、无明显泄漏）。
 */
import * as THREE from "three";
import { OrbitControls } from "three/addons/controls/OrbitControls.js";
import { RoomEnvironment } from "three/addons/environments/RoomEnvironment.js";
import { DEVICE_BUILDERS } from "./builders";
import type { DeviceBuild, DeviceKind } from "./types";
import { setDimmed, setHighlight } from "./materials";
import { ensureGsap, prefersReducedMotion } from "@/motion/gsap";

export interface ScreenPoint {
  x: number;
  y: number;
  visible: boolean;
}

export interface DeviceSceneCallbacks {
  onSelect?: (partId: string | null) => void;
  onProgress?: (progress: number) => void;
  onReady?: () => void;
  onError?: (message: string) => void;
  onFrame?: (parts: Record<string, ScreenPoint>) => void;
}

const STAGE_WINDOWS: Record<number, [number, number]> = {
  1: [0, 0.34],
  2: [0.26, 0.6],
  3: [0.52, 0.86],
  4: [0.78, 1]
};

function smoothstep(value: number): number {
  const x = Math.min(1, Math.max(0, value));
  return x * x * (3 - 2 * x);
}

export class DeviceScene {
  private container: HTMLElement;
  private callbacks: DeviceSceneCallbacks;
  private renderer: THREE.WebGLRenderer;
  private scene = new THREE.Scene();
  private camera: THREE.PerspectiveCamera;
  private controls: OrbitControls;
  private raycaster = new THREE.Raycaster();
  private pointer = new THREE.Vector2();
  private clock = new THREE.Clock();
  private pmrem: THREE.PMREMGenerator;
  private envTexture: THREE.Texture | null = null;
  private modelRoot = new THREE.Group();
  private build: DeviceBuild | null = null;
  private basePositions = new Map<string, THREE.Vector3>();
  private stageOf = new Map<string, number>();
  private currentKind: DeviceKind;
  private explodeProgress = 0;
  private explodeTween: { kill: () => void } | null = null;
  private selectedId: string | null = null;
  private hidden = new Set<string>();
  private frameId = 0;
  private resizeObserver: ResizeObserver | null = null;
  private intersectionObserver: IntersectionObserver | null = null;
  private visible = true;
  private lastFrameEmit = 0;
  private pointerDown: { x: number; y: number } | null = null;
  private disposed = false;
  private lowPower: boolean;
  private shadowPlane: THREE.Mesh | null = null;
  private isOrtho = false;
  private orthoCamera: THREE.OrthographicCamera;
  private contextLost = false;
  private cameraTweens: Array<{ kill: () => void }> = [];

  /** 渲染、拾取、聚焦、投影必须同用一个相机：正交模式不能继续用透视相机做射线。 */
  private get activeCamera(): THREE.PerspectiveCamera | THREE.OrthographicCamera {
    return this.isOrtho ? this.orthoCamera : this.camera;
  }

  constructor(container: HTMLElement, kind: DeviceKind, lowPower: boolean, callbacks: DeviceSceneCallbacks = {}) {
    this.container = container;
    this.callbacks = callbacks;
    this.currentKind = kind;
    this.lowPower = lowPower;

    const canvas = document.createElement("canvas");
    canvas.className = "device-canvas";
    canvas.setAttribute("aria-label", "设备三维结构视图（可用鼠标拖拽旋转、滚轮缩放）");
    container.appendChild(canvas);

    this.renderer = new THREE.WebGLRenderer({
      canvas,
      antialias: !lowPower,
      alpha: true,
      powerPreference: "high-performance"
    });
    this.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, lowPower ? 1.25 : 2));
    this.renderer.toneMapping = THREE.ACESFilmicToneMapping;
    this.renderer.toneMappingExposure = 1.02;
    this.renderer.shadowMap.enabled = !lowPower;
    this.renderer.shadowMap.type = THREE.PCFSoftShadowMap;

    this.scene.background = null;

    const rect = container.getBoundingClientRect();
    const aspect = Math.max(0.4, rect.width / Math.max(1, rect.height));
    this.camera = new THREE.PerspectiveCamera(34, aspect, 0.1, 400);
    this.orthoCamera = new THREE.OrthographicCamera(-10, 10, 10, -10, 0.1, 400);

    this.controls = new OrbitControls(this.camera, canvas);
    this.controls.enableDamping = true;
    this.controls.dampingFactor = 0.075;
    this.controls.enablePan = false;
    this.controls.minPolarAngle = 0.18;
    this.controls.maxPolarAngle = Math.PI * 0.92;
    this.controls.rotateSpeed = 0.72;
    this.controls.zoomSpeed = 0.8;

    this.pmrem = new THREE.PMREMGenerator(this.renderer);
    this.setupLights();
    this.setupEnvironment();

    this.scene.add(this.modelRoot);
    this.load(kind);

    canvas.addEventListener("pointerdown", this.onPointerDown);
    canvas.addEventListener("pointerup", this.onPointerUp);
    canvas.addEventListener("webglcontextlost", this.onContextLost, false);
    canvas.addEventListener("webglcontextrestored", this.onContextRestored, false);

    this.resizeObserver = new ResizeObserver(() => this.resize());
    this.resizeObserver.observe(container);
    this.intersectionObserver = new IntersectionObserver(
      (entries) => {
        this.visible = entries.some((entry) => entry.isIntersecting);
      },
      { threshold: 0.05 }
    );
    this.intersectionObserver.observe(container);

    this.resize();
    this.loop();
  }

  /* ----------------------------- 初始化 ----------------------------- */

  private setupLights(): void {
    const hemi = new THREE.HemisphereLight(0xbfe9e2, 0x0a1214, 0.65);
    this.scene.add(hemi);

    const key = new THREE.DirectionalLight(0xffffff, 2.1);
    key.position.set(18, 26, 18);
    key.castShadow = !this.lowPower;
    if (key.shadow) {
      key.shadow.mapSize.set(1024, 1024);
      key.shadow.camera.near = 1;
      key.shadow.camera.far = 120;
      key.shadow.camera.left = -30;
      key.shadow.camera.right = 30;
      key.shadow.camera.top = 30;
      key.shadow.camera.bottom = -30;
      key.shadow.bias = -0.0006;
    }
    this.scene.add(key);

    const rim = new THREE.DirectionalLight(0x9fe6da, 2.0);
    rim.position.set(-16, 10, -14);
    this.scene.add(rim);

    const fill = new THREE.DirectionalLight(0xffffff, 0.55);
    fill.position.set(4, -8, 12);
    this.scene.add(fill);
  }

  private setupEnvironment(): void {
    try {
      const room = new RoomEnvironment();
      this.envTexture = this.pmrem.fromScene(room, 0.04).texture;
      this.scene.environment = this.envTexture;
      this.scene.environmentIntensity = 0.55;
      room.dispose();
    } catch {
      // 环境贴图失败不影响可用性：还有方向光
    }
  }

  private load(kind: DeviceKind): void {
    this.clearModel();
    const builder = DEVICE_BUILDERS[kind];
    const build = builder.build();
    this.build = build;
    this.basePositions.clear();
    this.stageOf.clear();
    // 每个部件克隆一份材质：隔离/高亮只影响当前部件，不会串色到同材质的其他件。
    build.parts.forEach((object) => {
      object.traverse((child) => {
        if (!(child instanceof THREE.Mesh)) {
          return;
        }
        const clone = (material: THREE.Material): THREE.Material => {
          const copy = material.clone();
          this.partMaterials.push(copy);
          return copy;
        };
        child.material = Array.isArray(child.material) ? child.material.map(clone) : clone(child.material);
      });
    });
    build.parts.forEach((object, id) => {
      object.userData.partId = id;
      this.basePositions.set(id, object.position.clone());
      this.stageOf.set(id, Number(object.userData.stage ?? 1));
      object.visible = object.userData.visibleAtRest !== false;
    });
    this.modelRoot.add(build.root);
    this.modelRoot.position.set(0, 0, 0);
    this.modelRoot.rotation.set(0, 0, 0);

    // 地面阴影：让模型"落在桌面上"，而不是悬空
    const box = new THREE.Box3().setFromObject(build.root);
    const minY = box.min.y;
    const geo = new THREE.PlaneGeometry(160, 160);
    const mat = new THREE.ShadowMaterial({ color: 0x05100f, opacity: 0.26 });
    this.shadowPlane = new THREE.Mesh(geo, mat);
    this.shadowPlane.rotation.x = -Math.PI / 2;
    this.shadowPlane.position.y = minY - 0.35;
    this.shadowPlane.receiveShadow = true;
    this.scene.add(this.shadowPlane);

    this.frameModel(true);
    this.resize();
    this.applyExplode();
    this.callbacks.onReady?.();
    this.callbacks.onProgress?.(1);
  }

  private partMaterials: THREE.Material[] = [];

  private clearModel(): void {
    this.explodeTween?.kill();
    this.explodeTween = null;
    this.killCameraTweens();
    this.modelRoot.traverse((child) => {
      if (child instanceof THREE.Mesh) {
        child.geometry.dispose();
      }
    });
    for (const material of this.partMaterials) {
      material.dispose();
    }
    this.partMaterials = [];
    this.modelRoot.clear();
    if (this.shadowPlane) {
      this.scene.remove(this.shadowPlane);
      this.shadowPlane.geometry.dispose();
      (this.shadowPlane.material as THREE.Material).dispose();
      this.shadowPlane = null;
    }
    this.selectedId = null;
    this.hidden.clear();
    this.explodeProgress = 0;
  }

  /* ----------------------------- 相机 ----------------------------- */

  private frameModel(immediate = false): void {
    if (!this.build) {
      return;
    }
    const box = new THREE.Box3().setFromObject(this.build.root);
    const size = box.getSize(new THREE.Vector3());
    const center = box.getCenter(new THREE.Vector3());
    const maxDim = Math.max(size.x, size.y, size.z);
    const fov = THREE.MathUtils.degToRad(this.camera.fov);
    const distance = (maxDim / (2 * Math.tan(fov / 2))) * 1.62;

    const target = center.clone();
    target.y = Math.max(center.y * 0.55, center.y - size.y * 0.12);
    this.controls.target.copy(target);
    this.controls.minDistance = maxDim * 0.55;
    this.controls.maxDistance = maxDim * 5;

    this.camera.position.set(
      target.x + distance * 0.78,
      target.y + distance * 0.52,
      target.z + distance * 0.95
    );
    this.camera.near = Math.max(0.1, distance / 120);
    this.camera.far = distance * 12;
    this.camera.updateProjectionMatrix();

    this.orthoCamera.left = -maxDim * 0.75;
    this.orthoCamera.right = maxDim * 0.75;
    this.orthoCamera.top = maxDim * 0.75;
    this.orthoCamera.bottom = -maxDim * 0.75;
    this.orthoCamera.position.copy(this.camera.position);
    this.orthoCamera.lookAt(target);
    this.orthoCamera.updateProjectionMatrix();

    if (!immediate) {
      const gsap = ensureGsap();
      this.cameraTweens.push(
        gsap.to(this.controls.target, { x: target.x, y: target.y, z: target.z, duration: 0.6, ease: "power2.out" })
      );
    }
    this.controls.update();
  }

  resetView(preset: "iso" | "front" | "back" | "top" = "iso"): void {
    if (!this.build) {
      return;
    }
    const box = new THREE.Box3().setFromObject(this.build.root);
    const size = box.getSize(new THREE.Vector3());
    const center = box.getCenter(new THREE.Vector3());
    const maxDim = Math.max(size.x, size.y, size.z);
    const distance = (maxDim / (2 * Math.tan(THREE.MathUtils.degToRad(this.camera.fov) / 2))) * 1.66;
    const dir = {
      iso: new THREE.Vector3(0.8, 0.55, 1),
      front: new THREE.Vector3(0, 0.12, 1.6),
      back: new THREE.Vector3(0, 0.12, -1.6),
      top: new THREE.Vector3(0.001, 1.6, 0.08)
    }[preset].normalize();

    const target = center.clone();
    target.y = Math.max(center.y * 0.55, center.y - size.y * 0.1);
    const destination = target.clone().add(dir.multiplyScalar(distance));
    this.applyCamera(target, destination);
  }

  focus(partId: string): void {
    const part = this.build?.parts.get(partId);
    if (!part) {
      return;
    }
    const box = new THREE.Box3().setFromObject(part);
    // 空部件 / 未挂到场景的部件不得产生 NaN 相机坐标。
    if (!box.isEmpty() && Number.isFinite(box.min.x + box.max.x + box.min.y + box.max.y + box.min.z + box.max.z)) {
      const center = box.getCenter(new THREE.Vector3());
      const size = box.getSize(new THREE.Vector3());
      const maxDim = Math.max(size.x, size.y, size.z, 2.2);
      const distance = (maxDim / (2 * Math.tan(THREE.MathUtils.degToRad(this.camera.fov) / 2))) * 2.6;
      const direction = this.activeCamera.position.clone().sub(this.controls.target).normalize();
      const destination = center.clone().add(direction.multiplyScalar(distance));
      this.applyCamera(center, destination);
    }
  }

  /** 统一相机运动：透视移动 position，正交移动 position + zoom；tween 全部登记可回收。 */
  private applyCamera(target: THREE.Vector3, destination: THREE.Vector3): void {
    const gsap = ensureGsap();
    const active = this.activeCamera;
    if (prefersReducedMotion()) {
      this.killCameraTweens();
      this.controls.target.copy(target);
      active.position.copy(destination);
      if (this.isOrtho) {
        this.orthoCamera.zoom = 1;
        this.orthoCamera.updateProjectionMatrix();
      }
      this.controls.update();
      return;
    }
    this.cameraTweens.push(
      gsap.to(active.position, {
        x: destination.x,
        y: destination.y,
        z: destination.z,
        duration: 0.7,
        ease: "power3.inOut"
      })
    );
    this.cameraTweens.push(
      gsap.to(this.controls.target, {
        x: target.x,
        y: target.y,
        z: target.z,
        duration: 0.7,
        ease: "power3.inOut",
        onUpdate: () => {
          this.controls.update();
        }
      })
    );
  }

  private killCameraTweens(): void {
    for (const tween of this.cameraTweens) {
      tween.kill();
    }
    this.cameraTweens = [];
  }

  /* ----------------------------- 拆解 ----------------------------- */

  setExplode(target: number, animate = true): void {
    const clamped = Math.min(1, Math.max(0, target));
    this.explodeTween?.kill();
    if (!animate || prefersReducedMotion()) {
      this.explodeProgress = clamped;
      this.applyExplode();
      this.callbacks.onProgress?.(clamped);
      return;
    }
    const state = { value: this.explodeProgress };
    const gsap = ensureGsap();
    const tween = gsap.to(state, {
      value: clamped,
      duration: 0.55 + Math.abs(clamped - this.explodeProgress) * 0.5,
      ease: "power2.inOut",
      onUpdate: () => {
        this.explodeProgress = state.value;
        this.applyExplode();
        this.callbacks.onProgress?.(state.value);
      }
    });
    this.explodeTween = tween;
  }

  getExplode(): number {
    return this.explodeProgress;
  }

  private applyExplode(): void {
    if (!this.build) {
      return;
    }
    const p = this.explodeProgress;
    this.build.parts.forEach((object, id) => {
      const base = this.basePositions.get(id);
      if (!base) {
        return;
      }
      const stage = this.stageOf.get(id) ?? 1;
      const [start, end] = STAGE_WINDOWS[stage] ?? [0, 1];
      const t = smoothstep((p - start) / Math.max(0.001, end - start));
      const explode = (object.userData.explode as [number, number, number] | undefined) ?? [0, 0, 0];
      object.position.set(
        base.x + explode[0] * t,
        base.y + explode[1] * t,
        base.z + explode[2] * t
      );
      if (object.userData.dynamic !== true) {
        object.visible = !this.hidden.has(id) && (p < 0.02 ? object.userData.visibleAtRest !== false : true);
      }
    });
  }

  setPartVisible(partId: string, visible: boolean): void {
    if (visible) {
      this.hidden.delete(partId);
    } else {
      this.hidden.add(partId);
    }
    const part = this.build?.parts.get(partId);
    if (part) {
      part.visible = visible;
    }
  }

  isPartVisible(partId: string): boolean {
    return !this.hidden.has(partId);
  }

  isolate(partId: string | null): void {
    if (!this.build) {
      return;
    }
    this.build.parts.forEach((object, id) => {
      setDimmed(object, partId !== null && id !== partId);
    });
  }

  /* ----------------------------- 选中 ----------------------------- */

  select(partId: string | null, notify = true): void {
    if (this.selectedId === partId) {
      if (notify) {
        this.callbacks.onSelect?.(partId);
      }
      return;
    }
    const previous = this.selectedId ? this.build?.parts.get(this.selectedId) : null;
    if (previous) {
      setHighlight(previous, false);
    }
    this.selectedId = partId;
    const next = partId ? this.build?.parts.get(partId) : null;
    if (next) {
      setHighlight(next, true);
    }
    if (notify) {
      this.callbacks.onSelect?.(partId);
    }
  }

  /* ----------------------------- 交互 ----------------------------- */

  private onPointerDown = (event: PointerEvent): void => {
    this.pointerDown = { x: event.clientX, y: event.clientY };
  };

  private onPointerUp = (event: PointerEvent): void => {
    if (!this.pointerDown) {
      return;
    }
    const moved = Math.hypot(event.clientX - this.pointerDown.x, event.clientY - this.pointerDown.y);
    this.pointerDown = null;
    if (moved > 6) {
      return; // 拖拽旋转，不当作点击
    }
    const rect = this.renderer.domElement.getBoundingClientRect();
    this.pointer.set(
      ((event.clientX - rect.left) / rect.width) * 2 - 1,
      -((event.clientY - rect.top) / rect.height) * 2 + 1
    );
    this.raycaster.setFromCamera(this.pointer, this.activeCamera);
    const hits = this.raycaster.intersectObject(this.modelRoot, true);
    for (const hit of hits) {
      let node: THREE.Object3D | null = hit.object;
      while (node && !node.userData.partId) {
        node = node.parent;
      }
      if (node?.userData.partId) {
        this.select(String(node.userData.partId));
        return;
      }
    }
    this.select(null);
  };

  private onContextLost = (event: Event): void => {
    event.preventDefault();
    this.contextLost = true;
    this.controls.autoRotate = false;
    this.callbacks.onError?.("图形上下文丢失，已暂停 3D 渲染；下方部件清单仍可查看。");
  };

  private onContextRestored = (): void => {
    this.contextLost = false;
    this.resize();
    this.callbacks.onError?.("");
  };

  /* ----------------------------- 渲染循环 ----------------------------- */

  private loop = (): void => {
    if (this.disposed) {
      return;
    }
    this.frameId = requestAnimationFrame(this.loop);
    if (!this.visible || document.hidden || this.contextLost) {
      return;
    }
    const delta = this.clock.getDelta();
    this.controls.update(delta);
    this.renderer.render(this.scene, this.activeCamera);

    const now = performance.now();
    if (this.callbacks.onFrame && now - this.lastFrameEmit > 64) {
      this.lastFrameEmit = now;
      this.callbacks.onFrame(this.projectAll());
    }
  };

  private projectAll(): Record<string, ScreenPoint> {
    const result: Record<string, ScreenPoint> = {};
    if (!this.build) {
      return result;
    }
    const rect = this.renderer.domElement.getBoundingClientRect();
    const camera = this.activeCamera;
    const point = new THREE.Vector3();
    this.build.parts.forEach((object, id) => {
      if (!object.visible) {
        return;
      }
      new THREE.Box3().setFromObject(object).getCenter(point);
      point.y += 1.2;
      const projected = point.clone().project(camera);
      result[id] = {
        x: ((projected.x + 1) / 2) * rect.width,
        y: ((-projected.y + 1) / 2) * rect.height,
        visible: projected.z < 1 && projected.z > -1
      };
    });
    return result;
  }

  /* ----------------------------- 尺寸 / 生命周期 ----------------------------- */

  resize(): void {
    const rect = this.container.getBoundingClientRect();
    const width = Math.max(1, Math.floor(rect.width));
    const height = Math.max(1, Math.floor(rect.height));
    this.renderer.setSize(width, height, false);
    this.camera.aspect = width / height;
    this.camera.updateProjectionMatrix();
    // 正交取景按“模型真实包围盒”计算，而不是沿用透视相机距离；
    // 否则切换设备后（尤其平板放大装配）画面会突然缩成很小一块。
    let halfH = Math.max(8, this.controls.target.distanceTo(this.camera.position) * 0.42);
    if (this.build) {
      const size = new THREE.Box3().setFromObject(this.build.root).getSize(new THREE.Vector3());
      halfH = Math.max(6, Math.max(size.y, size.x / (width / height)) * 0.68);
    }
    this.orthoCamera.left = -halfH * (width / height);
    this.orthoCamera.right = halfH * (width / height);
    this.orthoCamera.top = halfH;
    this.orthoCamera.bottom = -halfH;
    this.orthoCamera.updateProjectionMatrix();
  }

  /** 正交/透视切换：讲解结构时正交更容易判断"是否对齐"。 */
  toggleProjection(): boolean {
    this.isOrtho = !this.isOrtho;
    const active = this.isOrtho ? this.orthoCamera : this.camera;
    active.position.copy(this.camera.position);
    active.lookAt(this.controls.target);
    this.controls.object = active;
    this.controls.update();
    this.resize();
    return this.isOrtho;
  }

  setAutoRotate(enabled: boolean): void {
    this.controls.autoRotate = enabled;
    this.controls.autoRotateSpeed = 1.1;
  }

  setKind(kind: DeviceKind): void {
    if (this.currentKind === kind) {
      return;
    }
    // 先停旧动画再换模型：避免旧 tween 继续改新模型的 explodeProgress / 相机。
    this.explodeTween?.kill();
    this.explodeTween = null;
    this.killCameraTweens();
    this.currentKind = kind;
    this.callbacks.onProgress?.(0.15);
    this.load(kind);
    this.callbacks.onProgress?.(1);
  }

  /** 模型规模统计（实验台用）：网格数 / 三角面数，用来判断"到底是结构模型还是几个盒子"。 */
  getMeshStats(): { meshes: number; triangles: number } {
    let meshes = 0;
    let triangles = 0;
    this.modelRoot.traverse((node) => {
      const mesh = node as THREE.Mesh;
      if (!mesh.isMesh) {
        return;
      }
      meshes += 1;
      const geometry = mesh.geometry as THREE.BufferGeometry;
      const index = geometry.getIndex();
      const position = geometry.getAttribute("position");
      triangles += index ? index.count / 3 : position ? position.count / 3 : 0;
    });
    return { meshes, triangles: Math.round(triangles) };
  }

  getKind(): DeviceKind {
    return this.currentKind;
  }

  dispose(): void {
    if (this.disposed) {
      return;
    }
    this.disposed = true;
    cancelAnimationFrame(this.frameId);
    this.explodeTween?.kill();
    this.killCameraTweens();
    this.resizeObserver?.disconnect();
    this.intersectionObserver?.disconnect();
    const canvas = this.renderer.domElement;
    canvas.removeEventListener("pointerdown", this.onPointerDown);
    canvas.removeEventListener("pointerup", this.onPointerUp);
    canvas.removeEventListener("webglcontextlost", this.onContextLost);
    canvas.removeEventListener("webglcontextrestored", this.onContextRestored);
    this.controls.dispose();
    this.clearModel();
    this.envTexture?.dispose();
    this.pmrem.dispose();
    this.renderer.dispose();
    canvas.remove();
  }
}
