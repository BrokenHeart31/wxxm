# Round-4 · 浏览器能力核查与实测问题记录

> 工具：**ego lite 0.6.3.12**（Chromium 156 / Node 24）。本节只写**实测到的事实**，
> 不用"应该是这样"推断能力；不支持的能力直接标注"不支持"，并用替代方案补足。

## 1. 能力矩阵（逐项实测）

| 能力 | 结论 | 证据/做法 |
|---|---|---|
| 多独立空间 | **支持** | `taskSpace(name)` 创建独立上下文；本轮 8 个空间（见 `accounts-and-spaces.md`），`listTaskSpaces()` 可见各自 ownership |
| 多账户独立登录 | **支持** | 8 个账号分别登录，JWT `sub`/`jti` 全不同 |
| 独立 Cookie | **不适用** | 本应用不用 Cookie（`document.cookie` 为空，令牌在 `sessionStorage`，`ADR-0048`） |
| 独立 LocalStorage / SessionStorage | **支持** | 每个空间 `sessionStorage` 各自一套 `wxxm.access_token` / `wxxm.refresh_token` |
| 独立浏览器上下文 | **支持** | 空间之间互不可见；空间 H 登录 `cs02` 不影响空间 B 的 `cs01` |
| 真实鼠标点击 | **支持** | `page.click` 走 CDP `Input.dispatchMouseEvent`；本轮所有点击均为元素坐标点击（含 `mouse.click(x,y)` 兜底） |
| 真实键盘输入 | **支持** | `keyboard.type/press`；`fill()` 对自定义输入组件不触发 `v-model`，已改用"点击 + 键盘" |
| 桌面端浏览器 | **支持（有取景限制）** | Chromium 桌面窗口；但 ego 把多空间托管在**一个** "Spaces" 面板窗口里，OS 级桌面录屏只能拍到面板与缩略图（见 §3.1） |
| 页面截图 | **支持** | `page.screenshot({path})`，支持 CDP `Emulation.setDeviceMetricsOverride` 指定视口（1920×1080 等） |
| 浏览器控制台 | **支持** | `Runtime.enable` + `Log.enable` 后读 `page.events()`；三个页面错误数均为 0（`_logs/r4/console.json`） |
| 网络请求监控 | **支持** | `page.fetch()` 直接发请求并读状态/响应体；权限对抗的 9 项都靠它取证 |
| 文件上传 | **支持** | `setInputFiles('input[aria-label="选择要上传的附件（故障证据）"]', [png])` 成功 |
| 对话框/抽屉 | **支持** | 快照里能读到 `dialog` 角色；`Escape` 关闭 |
| **页面录像** | **不支持（无录制 API）** | `help()` 只有 `screenshot`，没有 `video`/`screencast` 的公开接口 |
| OS 级桌面录像 | **部分（拍不到目标页）** | `ffmpeg -f gdigrab` 可录桌面，但见 §3.1 |

## 2. 录像方案（为什么不是直接录屏）

1. 先用 `ffmpeg -f gdigrab -draw_mouse 1` 录桌面 → 抽帧发现画面是 ego 的 **"N Spaces" 面板**，
   目标空间只是其中一个小缩略图（`_logs/r4/test-capture.mp4`、`screenshots/` 中的桌面抽帧）。
   原因：ego 0.6.3.12 把多空间托管在一个面板窗口里，被驱动页面渲染在面板的缩略图表面，
   `Browser.setWindowBounds` 与 `Page.bringToFront` 都只能改窗口几何/激活 target，**不会**把该空间铺满窗口。
2. `Page.startScreencast` 实测只有 ~1 fps（离屏表面被合成器降频），不可用。
3. 最终方案：`lib.startRecorder()` 按固定间隔对**该 Page 真实渲染结果**截帧（默认 3~4 fps），
   再用 ffmpeg 按"实际帧数/实际耗时"编码成 mp4。帧来自浏览器真实输出、时间轴是真实操作时间，
   **不是后期合成，也不是把静态图拼成假操作**。
4. 局限（必须写明）：
   - 帧率 1~4 fps，鼠标指针不落在画面里（ego 的 agent cursor 不在页面合成层，截图不带它）；
   - 因此"鼠标操作"的证据是**动作日志 + 元素级截图（焦点态/输入值）+ 状态变化**，而不是光标轨迹。
   - 登录页有 3D 开场动画，抓帧降到 ~0.8 fps（`01a/01b-login-*.mp4` 只有 10~11 帧），已如实标注。

## 3. 实测踩到的问题（按影响排序）

### 3.1 空间窗口不可铺满（工具限制）
`listTaskSpaces()` 显示 8 个空间，但 `EnumWindows` 只枚举到 1 个 ego 窗口（标题=当前空间名）。
结论：**无法用 OS 录屏证明"这个画面来自哪个空间"**，改用"每段录像只驱动一个空间 + 画面里的账号名/角色"来对应。

### 3.2 登录按钮初始 disabled
口令框是自定义组件，`fill()` 不触发 `v-model` → 按钮保持 disabled。改为 `click + keyboard.type` 后正常。
（`lib.typeInto` 的注释里记了原因）

### 3.3 粘性头部拦截点击
页面滚动后点头部按钮会报 `<header> intercepts pointer events`；已统一先 `window.scrollTo(0,0)`。

### 3.4 选择器歧义
`text=登录` 命中 4 个元素、`loc=href:/orders/9991262` 命中 2 个（表格里的单号 + "查看"）。
改用 `loc=role:button[name="..."]`、`>> nth=0`、或坐标点击解决。

### 3.5 空间被系统回收
中途 `taskSpace()` 返回 `ownership=user`，再操作报 "task has ended"。处置：新建空间重新登录（`wxxm-r4-final`），
不绕过、不假装还在原空间。

### 3.6 页面横向溢出 19px
1440/1366/1600 三档出现 19px 溢出，来源 `canvas.star-border__light`（比按钮大 96px）。
已修（`base.css` 的 `overflow-x: clip`），四档复测 0px。

## 4. 控制台与性能

| 页面 | 控制台错误 | DOMContentLoaded | Load |
|---|---:|---:|---:|
| `/orders` | 0 | 33 ms | 35 ms |
| `/orders/9991262` | 0 | 26 ms | 28 ms |
| `/lab/models` | 0 | 47 ms | 72 ms |

（`_logs/r4/console.json`；由 `Runtime.enable` + `Log.enable` 采集，非"没看到就算没有"）
