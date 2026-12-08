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
import { disposeDeviceModel, loadDeviceAsset } from "./deviceAssets";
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
  onReady?: (source: "asset") => void;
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
  private pmrem: THREE.PMREMGenerator;
  private environment: THREE.WebGLRenderTarget | null = null;
  private modelRoot = new THREE.Group();
  private build: DeviceBuild | null = null;
  private basePositions = new Map<string, THREE.Vector3>();
  private restBounds = new Map<string, THREE.Box3>();
  private localCenters = new Map<string, THREE.Vector3>();
  private partMaterials = new Set<THREE.Material>();
  private pendingAsset: AbortController | null = null;
  private currentKind: DeviceKind;
  private explodeProgress = 0;
  private fittedProgress = 0;
  private explodeTween: { kill: () => void } | null = null;
  private selectedId: string | null = null;
  private hidden = new Set<string>();
  private frameId = 0;
  private resizeObserver: ResizeObserver | null = null;
  private intersectionObserver: IntersectionObserver | null = null;
  private visible = true;
  private lastFrameTime = 0;
  private pointerDown: { x: number; y: number } | null = null;
  private disposed = false;
  private lowPower: boolean;
  private shadowPlane: THREE.Mesh | null = null;
  private isOrtho = false;
  private orthoCamera: THREE.OrthographicCamera;
  private orthoHalfHeight = 10;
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
    this.renderer = new THREE.WebGLRenderer({
      canvas,
      antialias: !lowPower,
      alpha: true,
      powerPreference: "high-performance"
    });
    container.appendChild(canvas);
    this.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, lowPower ? 1.25 : 2));
    this.renderer.toneMapping = THREE.ACESFilmicToneMapping;
    this.renderer.toneMappingExposure = 0.96;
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
    canvas.addEventListener("pointerdown", this.onPointerDown);
    canvas.addEventListener("pointerup", this.onPointerUp);
    canvas.addEventListener("webglcontextlost", this.onContextLost, false);
    canvas.addEventListener("webglcontextrestored", this.onContextRestored, false);
    this.controls.addEventListener("change", this.invalidate);
    document.addEventListener("visibilitychange", this.invalidate);

    this.resizeObserver = new ResizeObserver(() => this.resize());
    this.resizeObserver.observe(container);
    this.intersectionObserver = new IntersectionObserver(
      (entries) => {
        this.visible = entries.some((entry) => entry.isIntersecting);
        this.invalidate();
      },
      { threshold: 0.05 }
    );
    this.intersectionObserver.observe(container);

    this.resize();
    this.load(kind);
  }

  /* ----------------------------- 初始化 ----------------------------- */

  private setupLights(): void {
    const hemi = new THREE.HemisphereLight(0xf5f7fb, 0x858c99, 0.84);
    this.scene.add(hemi);

    const key = new THREE.DirectionalLight(0xfff7eb, 2.35);
    key.position.set(-10, 30, 11);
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
      key.shadow.normalBias = 0.018;
    }
    this.scene.add(key);

    const rim = new THREE.DirectionalLight(0xdce8ff, 1.08);
    rim.position.set(18, 13, -17);
    this.scene.add(rim);

    const fill = new THREE.DirectionalLight(0xffffff, 0.68);
    fill.position.set(9, 2, 18);
    this.scene.add(fill);
  }

  private setupEnvironment(): void {
    try {
      const room = new RoomEnvironment();
      this.environment = this.pmrem.fromScene(room, 0.04);
      this.scene.environment = this.environment.texture;
      this.scene.environmentIntensity = 0.78;
      room.dispose();
    } catch {
      // 环境贴图失败不影响可用性：还有方向光
    }
  }

  private load(kind: DeviceKind): void {
    this.pendingAsset?.abort();
    this.clearModel();
    const controller = new AbortController();
    this.pendingAsset = controller;
    void this.loadAsset(kind, controller);
  }

  private async loadAsset(kind: DeviceKind, controller: AbortController): Promise<void> {
    let asset: DeviceBuild | null = null;
    try {
      asset = await loadDeviceAsset(kind, controller.signal);
    } catch {
      // The component list remains usable if the asset cannot be loaded.
    }
    if (controller.signal.aborted || this.disposed) {
      if (asset) disposeDeviceModel(asset.root);
      return;
    }
    this.pendingAsset = null;
    if (!asset) {
      this.callbacks.onError?.("三维资产暂不可用。可通过部件清单继续查看和记录。");
      return;
    }
    this.callbacks.onError?.("");
    this.setModel(asset);
  }

  private setModel(build: DeviceBuild): void {
    this.build = build;
    // 每个部件克隆一份材质：隔离/高亮只影响当前部件，不会串色到同材质的其他件。
    build.parts.forEach((object) => {
      const copies = new Map<THREE.Material, THREE.Material>();
      const clone = (material: THREE.Material): THREE.Material => {
        this.partMaterials.add(material);
        const existing = copies.get(material);
        if (existing) return existing;
        const copy = material.clone();
        copies.set(material, copy);
        return copy;
      };
      object.traverse((child) => {
        if (!(child instanceof THREE.Mesh)) {
          return;
        }
        child.material = Array.isArray(child.material) ? child.material.map(clone) : clone(child.material);
      });
    });
    this.modelRoot.add(build.root);
    build.parts.forEach((object, id) => {
      object.userData.partId = id;
      this.basePositions.set(id, object.position.clone());
      const bounds = new THREE.Box3().setFromObject(object);
      this.restBounds.set(id, bounds);
      this.localCenters.set(id, object.worldToLocal(bounds.getCenter(new THREE.Vector3())));
      object.visible = object.userData.visibleAtRest !== false;
    });

    // 地面阴影：让模型"落在桌面上"，而不是悬空
    const box = new THREE.Box3().setFromObject(build.root);
    const minY = box.min.y;
    const geo = new THREE.PlaneGeometry(160, 160);
    const mat = new THREE.ShadowMaterial({ color: 0x1a2029, opacity: 0.14 });
    this.shadowPlane = new THREE.Mesh(geo, mat);
    this.shadowPlane.rotation.x = -Math.PI / 2;
    this.shadowPlane.position.y = minY - 0.35;
    this.shadowPlane.receiveShadow = true;
    this.scene.add(this.shadowPlane);

    this.applyExplode();
    this.frame(this.explodeProgress, new THREE.Vector3(0.64, 0.31, 1), false);
    this.resize();
    this.invalidate();
    this.callbacks.onReady?.("asset");
    this.callbacks.onProgress?.(1);
  }

  private clearModel(): void {
    this.explodeTween?.kill();
    this.explodeTween = null;
    this.killCameraTweens();
    disposeDeviceModel(this.modelRoot, this.partMaterials);
    this.partMaterials.clear();
    this.modelRoot.clear();
    this.build = null;
    this.basePositions.clear();
    this.restBounds.clear();
    this.localCenters.clear();
    if (this.shadowPlane) {
      this.scene.remove(this.shadowPlane);
      this.shadowPlane.geometry.dispose();
      (this.shadowPlane.material as THREE.Material).dispose();
      this.shadowPlane = null;
    }
    this.selectedId = null;
    this.hidden.clear();
    this.explodeProgress = 0;
    this.fittedProgress = 0;
  }

  /* ----------------------------- 相机 ----------------------------- */

  private frame(progress: number, direction: THREE.Vector3, animate: boolean): void {
    const bounds = new THREE.Box3();
    const worldTransform = new THREE.Matrix3();
    this.build?.parts.forEach((part, id) => {
      const base = this.restBounds.get(id);
      if (!base || this.hidden.has(id) || (progress < 0.02 && part.userData.visibleAtRest === false)) return;
      const shift = this.explodeOffset(part, progress);
      if (part.parent) shift.applyMatrix3(worldTransform.setFromMatrix4(part.parent.matrixWorld));
      bounds.union(base.clone().translate(shift));
    });
    if (!bounds.isEmpty()) {
      this.fittedProgress = progress;
      this.fitBounds(bounds, direction, animate);
    }
  }

  resetView(preset: "iso" | "front" | "back" | "side" | "top" = "iso"): void {
    const direction = {
      iso: new THREE.Vector3(0.64, 0.31, 1),
      front: new THREE.Vector3(0, 0.02, 1),
      back: new THREE.Vector3(0, 0.02, -1),
      side: new THREE.Vector3(1, 0.04, 0.02),
      top: new THREE.Vector3(0.001, 1.6, 0.3)
    }[preset];
    this.frame(this.explodeProgress, direction, true);
  }

  focus(partId: string): void {
    const part = this.build?.parts.get(partId);
    if (!part) return;
    const box = new THREE.Box3().setFromObject(part);
    if (!box.isEmpty()) {
      const boardDetail = this.currentKind === "LAPTOP" &&
        ["laptop-mainboard", "heatsink", "fan-left", "fan-right", "ssd", "memory"].includes(partId);
      const direction = boardDetail ? new THREE.Vector3(0.26, 1, 0.48) : this.viewDirection();
      this.fitBounds(box.expandByScalar(0.8), direction, true);
    }
  }

  private viewDirection(): THREE.Vector3 {
    return this.activeCamera.position.clone().sub(this.controls.target).normalize();
  }

  private fitBounds(box: THREE.Box3, direction: THREE.Vector3, animate: boolean): void {
    const target = box.getCenter(new THREE.Vector3());
    direction.normalize();
    const right = this.activeCamera.up.clone().cross(direction).normalize();
    const up = direction.clone().cross(right);
    const tangent = Math.tan(THREE.MathUtils.degToRad(this.camera.fov / 2)) / 1.2;
    const point = new THREE.Vector3();
    let distance = 2.2;
    let halfHeight = 0.9;
    for (const x of [box.min.x, box.max.x]) {
      for (const y of [box.min.y, box.max.y]) {
        for (const z of [box.min.z, box.max.z]) {
          point.set(x, y, z).sub(target);
          const projected = Math.max(Math.abs(point.dot(up)), Math.abs(point.dot(right)) / this.camera.aspect);
          halfHeight = Math.max(halfHeight, projected * 1.2);
          distance = Math.max(distance, point.dot(direction) + projected / tangent);
        }
      }
    }
    this.applyCamera(target, target.clone().addScaledVector(direction, distance), halfHeight, animate);
  }

  private applyCamera(target: THREE.Vector3, destination: THREE.Vector3, halfHeight: number, animate: boolean): void {
    const active = this.activeCamera;
    this.killCameraTweens();
    const previousTarget = this.controls.target.clone();
    const previousPosition = active.position.clone();
    const previousHeight = this.orthoHalfHeight / this.orthoCamera.zoom;
    const update = (progress: number) => {
      this.controls.target.lerpVectors(previousTarget, target, progress);
      active.position.lerpVectors(previousPosition, destination, progress);
      if (this.isOrtho) this.orthoCamera.zoom = 1;
      this.orthoHalfHeight = THREE.MathUtils.lerp(previousHeight, halfHeight, progress);
      this.updateOrthographicProjection();
      this.controls.update();
      this.invalidate();
    };
    if (!animate || prefersReducedMotion()) {
      update(1);
      return;
    }
    const state = { progress: 0 };
    this.cameraTweens.push(ensureGsap().to(state, {
      progress: 1, duration: 0.4, ease: "power3.inOut", onUpdate: () => update(state.progress)
    }));
  }

  private killCameraTweens(): void {
    for (const tween of this.cameraTweens) {
      tween.kill();
    }
    this.cameraTweens = [];
  }

  /* ----------------------------- 拆解 ----------------------------- */

  setExplode(target: number, animate = true, frame = true): void {
    const clamped = Math.min(1, Math.max(0, target));
    this.explodeTween?.kill();
    if (frame && clamped !== this.fittedProgress
      && (animate || clamped === 0 || clamped === 1 || Math.abs(clamped - this.fittedProgress) >= 0.18)) {
      this.frame(clamped, this.viewDirection(), animate);
    }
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
      duration: 0.24 + Math.abs(clamped - this.explodeProgress) * 0.18,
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

  private explodeOffset(part: THREE.Object3D, progress: number): THREE.Vector3 {
    const [start, end] = STAGE_WINDOWS[Number(part.userData.stage ?? 1)] ?? [0, 1];
    const offset = part.userData.explode as [number, number, number] | undefined;
    return new THREE.Vector3(...(offset ?? [0, 0, 0])).multiplyScalar(smoothstep((progress - start) / (end - start)));
  }

  private applyExplode(): void {
    if (!this.build) return;
    const progress = this.explodeProgress;
    if (this.shadowPlane) this.shadowPlane.visible = progress < 0.02;
    this.build.parts.forEach((object, id) => {
      const base = this.basePositions.get(id);
      if (!base) return;
      object.position.copy(base).add(this.explodeOffset(object, progress));
      if (object.userData.dynamic !== true) {
        object.visible = !this.hidden.has(id) && (progress >= 0.02 || object.userData.visibleAtRest !== false);
      }
    });
    this.invalidate();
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
    this.invalidate();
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
    this.invalidate();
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
    this.invalidate();
  }

  /* ----------------------------- 交互 ----------------------------- */

  private onPointerDown = (event: PointerEvent): void => {
    if (event.isPrimary && event.button === 0) this.pointerDown = { x: event.clientX, y: event.clientY };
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
      if (node?.visible && node.userData.partId) {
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
    this.invalidate();
  };

  /* ----------------------------- 渲染循环 ----------------------------- */

  private invalidate = (): void => {
    if (this.frameId || this.disposed || !this.visible || document.hidden || this.contextLost) return;
    this.frameId = requestAnimationFrame(this.render);
  };

  private render = (time: number): void => {
    this.frameId = 0;
    if (this.disposed || !this.visible || document.hidden || this.contextLost) return;
    const delta = Math.min(0.05, (time - this.lastFrameTime) / 1000);
    this.lastFrameTime = time;
    this.controls.update(delta);
    this.renderer.render(this.scene, this.activeCamera);
    if (this.callbacks.onFrame) this.callbacks.onFrame(this.projectAll());
    if (this.controls.autoRotate) this.invalidate();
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
      const center = this.localCenters.get(id);
      if (!object.visible || !center) return;
      object.localToWorld(point.copy(center));
      const projected = point.project(camera);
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
    this.updateOrthographicProjection();
    this.invalidate();
  }

  private updateOrthographicProjection(): void {
    const halfWidth = this.orthoHalfHeight * this.camera.aspect;
    this.orthoCamera.left = -halfWidth;
    this.orthoCamera.right = halfWidth;
    this.orthoCamera.top = this.orthoHalfHeight;
    this.orthoCamera.bottom = -this.orthoHalfHeight;
    this.orthoCamera.updateProjectionMatrix();
  }

  /** 正交/透视切换：讲解结构时正交更容易判断"是否对齐"。 */
  toggleProjection(): boolean {
    this.killCameraTweens();
    const position = this.activeCamera.position.clone();
    this.isOrtho = !this.isOrtho;
    const active = this.activeCamera;
    active.position.copy(position);
    active.lookAt(this.controls.target);
    this.controls.object = active;
    this.controls.update();
    this.resize();
    return this.isOrtho;
  }

  setAutoRotate(enabled: boolean): boolean {
    this.controls.autoRotate = enabled && !prefersReducedMotion();
    this.controls.autoRotateSpeed = 1.1;
    this.invalidate();
    return this.controls.autoRotate;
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
    this.pendingAsset?.abort();
    this.pendingAsset = null;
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
    this.controls.removeEventListener("change", this.invalidate);
    document.removeEventListener("visibilitychange", this.invalidate);
    this.controls.dispose();
    this.clearModel();
    this.environment?.dispose();
    this.pmrem.dispose();
    this.renderer.dispose();
    this.renderer.forceContextLoss();
    canvas.remove();
  }
}
