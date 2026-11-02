# 已落地 ADR 正文归档：ADR-0020、ADR-0025

> 归档日期：2026-11-02（`DECISIONS.md` 触及 300 行预算，按 `AGENTS.md §3.4` 归档**已完全落地**的决策正文）
> 现行约束摘要仍保留在 `DECISIONS.md`，本文件只保存原文以便追溯。

---

## ADR-0020 · 后端基线升级到 Spring Boot 4.1.2（取代 ADR-0001）

- **Status**: **Accepted**（2026-10-27 `T-P109` 实测通过，证据见 `docs/test/2026-10-27-t-p109-spike.md`）· **Date**: 2026-10-27
- **Context**: 官方支持矩阵显示 3.3.x 的 OSS 支持于 **2025-06 结束**，3.5.x 于 **2026-06 结束**；当前受支持分支为 4.1.x（至 2027-07）。新项目从零开始不应选 EOL 分支。
- **Decision**: 采用 Spring Boot **4.1.x** + JDK 21 + MyBatis-Plus **3.5.17**（`mybatis-plus-spring-boot4-starter`，自 3.5.13 提供、3.5.15+ 稳定）+ `mybatis-plus-jsqlparser`（分页自 3.5.9 拆出）。
- **Consequences**: 安全支持覆盖答辩期；代价是第三方库（EasyExcel 等）兼容性需逐个验证。
- **排除**: 3.3.2（EOL 16 个月）、3.5.16（亦已 EOL，仅作 fallback）。
- **回退条件**: spike 半天内任一项不过（启动/分页/`@PreAuthorize`/事务）→ 切 3.5.16 + `spring-boot3-starter`，并回写本条为 Rejected。
- **验证结果（2026-10-27）**: 13/13 测试通过——启动（Tomcat 11.0.27 真实监听 + HTTP 200）、MP 分页（7 条/每页 3 条，总页 3）、`@PreAuthorize`（无权限抛 `AccessDeniedException`）、`@Transactional`（插入后抛异常，复查 0 行）；另验证 jjwt 0.12.6、EasyExcel 3.3.4、Jsoup 1.18.3、MySQL 驱动 9.7.0、springdoc 3.2.0。**回退条件未触发。**
- **已知限制（必须带入 P1）**: ① `jjwt-jackson` 带入 Jackson **2.21.7**，与 Boot 4 的 Jackson **3.1.7** 并存——业务 JSON 只用 Boot 注入的 Jackson 3，禁止共用同一个 `ObjectMapper`；② MySQL 驱动由 8.3.0 升为 **9.7.0**，需用真实 DDL 复验；③ Lombok 未在 spike 中验证。
- **参考**: `spring.io/projects/spring-boot`、`baomidou.com/getting-started/install/`。

> **后续事实**：实际落地版本为 Spring Boot **4.1.2** + MyBatis-Plus **3.5.18**（`jsqlparser` 随附），见 `AGENTS.md §1` 与 `backend/pom.xml`。本条 ADR 的"3.5.17"是 spike 当时的版本，已被 3.5.18 取代。

---

## ADR-0025 · 测试策略：单测离线 + 集成连本地 `wxxm_test`

- **Status**: Accepted · **Date**: 2026-10-27
- **Context**: 本机无 Docker（`which docker` 失败），Testcontainers 不可执行；上游 261 项全是纯单测，零集成。
- **Decision**: 默认 `mvn -o test` 只跑纯单测（不碰 DB，保持离线）；集成测试走 `-Pit` profile，连本地 MySQL 的独立库 `wxxm_test`，`@Transactional` 回滚；无 DB 时**跳过并打印原因**，标 `⏸ 未执行`。
- **Consequences**: 本地开发不被 DB 阻塞；代价是"默认门禁不覆盖 SQL/事务"，必须显式跑 `-Pit`。
