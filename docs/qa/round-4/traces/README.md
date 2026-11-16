# traces/

本目录为空，原因必须写清楚，避免"看起来漏交了"。

- 本轮桌面端验收用的是 **ego lite 0.6.3.12**，不是 Playwright：
  它没有 `trace.zip` / `network.har` 这类录制产物，只有 `page.screenshot()`、`page.events()`（CDP 事件缓冲）与 `page.fetch()`。
- 等价证据放在姊妹目录：
  - 动作与断言：`workflow-results.md`、`permission-matrix-results.md` 与 `tools/qa/round4/*.mjs` 里的 `STEP` 日志；
  - 视觉：`screenshots/`（110+ 张，含焦点态与表单值）；
  - 时序：`videos/`（11 段，页面真实渲染帧）；
  - 网络结果：权限对抗 9 项直接记录 HTTP 状态码与响应体（脚本原样输出）。
- 如果后续引入 Playwright 做补充回归，trace 应放这里，并在此文件登记每份 trace 对应的用例名。
