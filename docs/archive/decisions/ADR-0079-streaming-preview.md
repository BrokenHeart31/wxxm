# 归档：ADR-0079（已实施并冻结）

> 归档原因：`DECISIONS.md` 触及 300 行预算；本决策已全量落地（`BoundedLineStream`、SSE 鉴权修复），
> 后续决策不再引用其条款，正文冻结于此，`DECISIONS.md` 保留 ID + 一行索引。

## ADR-0079 · 流式预览只给进度 + 带超时的行读取
- **Status**: Accepted · **Date**: 2026-11-05 · 修复 P5 三审 `P2-3`/`P2-6`，并修掉 SSE 在真实容器 401 的运行时缺陷
- **Context**: ①`generation.delta` 直接把模型正在拼的 JSON 原文推给浏览器，技师等待 40~90 s 看到的是半截 JSON；②流式读取用 `iterator.hasNext()`，`HttpRequest.timeout` 只覆盖到响应头，对端挂起会**永久占用线程**（线程池只有 2 个核心线程）；③运行时实测发现 `/messages/stream` 对**所有**已登录用户返回 401：Spring Security 对 `SseEmitter` 完成后的 ASYNC 分派再次鉴权，而 `SecurityContext` 不在该线程上。
- **Decision**:
  1. `generation.delta` 只发 `receivedChars`（已生成字数），**不发原文**；前端显示阶段提示 + 字数，正式建议与来源只在 schema 校验 + `CitationBinder` 之后展示。
  2. 新增 `BoundedLineStream`：读线程入有界队列，调用方带空闲超时与总时限取行；超时即关闭底层流并中断泵线程，映射 `4702`。
  3. `SecurityConfig` 放行 `DispatcherType.ASYNC/ERROR`（仅同一请求的后续分派，初次 REQUEST 仍要求认证）；`/messages/stream` 去掉 `produces`（`SseEmitter` 自带 `text/event-stream`）；错误响应显式 `Content-Type: application/json`，避免客户端 `Accept: text/event-stream` 时错误体变空。
- **Consequences**: 流式阶段不再有"逐字预览"，但也不再展示未校验内容；Ollama 无 cancel API 的限制保留（不断言推理级中断，只保证服务端线程/连接/队列受控）。
- **排除**: 前端剥离 JSON 语法继续展示（仍可能误导）；调大线程池掩盖阻塞（治标且更吃内存）；为 SSE 单独放开全部鉴权（会削弱安全边界）。
