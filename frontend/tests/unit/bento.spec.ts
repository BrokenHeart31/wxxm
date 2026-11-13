import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { attachBento, type BentoController } from "@/motion/bentoEngine";

/**
 * Bento 引擎的行为约束（不是"截图对不对"，而是"它有没有乱来"）。
 *
 * <p>锁死四条性质：
 * <ol>
 *   <li>动效开启时：只追加两个 `aria-hidden` 图层，不改文案、不加可聚焦元素；</li>
 *   <li>减少动效时：**一个图层都不注入**（否则 CSS 一改就漏出半套效果）；</li>
 *   <li>指针靠近才写 `--bs-near/--bs-hot`，离开后能收回 0；</li>
 *   <li>卸载后 DOM 与自定义属性全部还原，不残留。</li>
 * </ol>
 *
 * <p>jsdom 没有布局，`getBoundingClientRect` 恒为 0，因此这里手动给元素一个矩形；
 * rAF 也换成可手动推进的队列，避免测试依赖真实时间。
 */

const RECT = { left: 100, top: 100, right: 300, bottom: 200, width: 200, height: 100, x: 100, y: 100 };

let frames: FrameRequestCallback[] = [];
let clock = 0;

function stubRect(el: HTMLElement): void {
  el.getBoundingClientRect = () => ({ ...RECT, toJSON: () => ({}) }) as DOMRect;
}

function flush(times = 4): void {
  for (let i = 0; i < times; i++) {
    const next = frames.shift();
    if (!next) {
      return;
    }
    clock += 16;
    next(clock);
  }
}

function move(clientX: number, clientY: number): void {
  window.dispatchEvent(new MouseEvent("pointermove", { clientX, clientY }));
}

const attached: BentoController[] = [];

function mount(): { el: HTMLElement; controller: BentoController } {
  const el = document.createElement("section");
  el.className = "card";
  document.body.append(el);
  stubRect(el);
  const controller = attachBento(el);
  attached.push(controller);
  flush(2);
  return { el, controller };
}

beforeEach(() => {
  frames = [];
  clock = 0;
  vi.stubGlobal("requestAnimationFrame", (cb: FrameRequestCallback) => {
    frames.push(cb);
    return frames.length;
  });
  vi.stubGlobal("cancelAnimationFrame", () => undefined);
  delete document.documentElement.dataset.reducedMotion;
});

afterEach(() => {
  for (const controller of attached.splice(0)) {
    controller.detach();
  }
  document.body.innerHTML = "";
  delete document.documentElement.dataset.reducedMotion;
  vi.unstubAllGlobals();
});

describe("bento 表面引擎", () => {
  it("挂载后只追加两个装饰图层，且对辅助技术不可见", () => {
    const { el } = mount();
    const layers = el.querySelectorAll(".bento__light, .bento__ring");
    expect(el.classList.contains("bento")).toBe(true);
    expect(layers).toHaveLength(2);
    layers.forEach((layer) => {
      expect(layer.getAttribute("aria-hidden")).toBe("true");
      expect(layer.textContent).toBe("");
    });
  });

  it("减少动效时不注入任何图层（降级而不是隐藏）", () => {
    document.documentElement.dataset.reducedMotion = "true";
    const el = document.createElement("section");
    el.className = "card";
    document.body.append(el);
    stubRect(el);
    const controller = attachBento(el);
    attached.push(controller);

    expect(el.classList.contains("bento")).toBe(false);
    expect(el.querySelectorAll(".bento__light, .bento__ring")).toHaveLength(0);
  });

  it("指针靠近时点亮，离开后归零", () => {
    const { el } = mount();

    move(150, 150);
    flush(10);
    expect(Number(el.style.getPropertyValue("--bs-near"))).toBeGreaterThan(0.5);
    expect(Number(el.style.getPropertyValue("--bs-hot"))).toBeGreaterThan(0.5);
    expect(el.style.getPropertyValue("--bs-x")).toBe("50px");

    // 指针移到远处（卡片矩形之外、超出衰减半径）：指数衰减，约 3 秒内收回 0
    move(1200, 1500);
    flush(240);
    expect(Number(el.style.getPropertyValue("--bs-near"))).toBe(0);
    expect(Number(el.style.getPropertyValue("--bs-hot"))).toBe(0);
  });

  it("选项 spot 写入 CSS 变量，卸载后 DOM 与变量全部还原", () => {
    const el = document.createElement("section");
    el.className = "card";
    document.body.append(el);
    stubRect(el);
    const controller = attachBento(el, { spot: 480 });
    attached.push(controller);

    expect(el.style.getPropertyValue("--bento-spot-size")).toBe("480px");

    controller.detach();
    attached.pop();

    expect(el.classList.contains("bento")).toBe(false);
    expect(el.querySelectorAll(".bento__light, .bento__ring")).toHaveLength(0);
    expect(el.style.getPropertyValue("--bento-spot-size")).toBe("");
    expect(el.style.getPropertyValue("--bs-near")).toBe("");
  });
});
