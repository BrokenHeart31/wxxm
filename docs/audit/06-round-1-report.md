# 06 · 第一轮完成报告（P0 收尾）与审计结论修正

- **日期**：2026-10-27 09:10 ~ 10:05 (GMT+8)
- **执行者**：主理人 齐活林（交付总监）
- **本轮性质**：只读审计 + 文档治理 + 一次**环境结论纠错**。**未修改任何业务代码、DDL、前端页面、API 契约；参考仓库零改动。**
- **对应任务**：`T-P001`~`T-P015`

> **路径约定**：本文出现的 `backend/...`、`db/...`、`frontend/...` 均相对 **`_reference/lims/`**（只读上游），不是 wxxm 自身目录。
> **与既有审计的关系**：本文不重复 `00`~`05` 的正文，只记录**交叉核对结果**与**被推翻的结论**；冲突时以本文 §3.2 的实测为准。

---

## 1. 结论摘要（五句话）

1. **上游 LIMS 真正值钱的不是业务，而是四套机制**：三张白名单状态机、纯函数判定引擎、"未录入/待判定/不合格"三态分离、动态路由与菜单同源。
2. **上游的 AI 不是 RAG**：只有 MySQL ngram 关键词召回，**无 embedding、无向量、无重排、无评测**；表述必须诚实。
3. **上游的治理体系不适合直接继承**：376KB 治理文件、24 份交接堆叠、233 条无状态决策、明文凭据——必须"继承纪律、重写结构"。
4. **本轮最重要的事实修正**：机器上存在 `D:\lims-tools\jdk-21.0.12.1+1` 与运行中的 MySQL 8.0.44，**后端可编译、261 项单测全部通过**——此前"不可编译/不可验证"的结论作废。
5. **下一轮可直接开工**：`T-P101` 领域模型与状态机设计，无需再读 244MB 参考仓库。

## 2. 本轮做了什么 / 没做什么

| 做了 | 证据 |
|---|---|
| 核实环境与 Git 状态（含 3 个此前未发现的运行时事实） | §3、§4 |
| 通读 6 份既有审计并**逐条核对关键代码事实** | §5 |
| 实跑 4 个门禁（后端编译/后端单测/前端类型检查/前端构建） | §4 |
| 补齐记忆体系（`STATUS`/`TODO`/`HANDOFF`/`DECISIONS`/`INDEX`/journal/knowledge/skills） | 根目录 + `.workbuddy-ai/` |
| 产出 6 份设计文档（复用矩阵/业务模型/路线图/AI/UI/小程序） | `docs/design/01~06` |
| 建立"文档冲突裁决"机制并留下台账 | §3.2 |

| 没做 | 原因 |
|---|---|
| 业务代码 / DDL / 页面 / 契约 | 本轮边界明令禁止 |
| 领域改名、批量替换、重构 | 禁止；且许可与语义风险未知 |
| 任何 SQL 执行（含建库、迁移） | 无凭据；**禁止猜密码** |
| push 到远程 | GitHub 504 + 分支治理 |
| 上下游端到端联调 | 8080 被另一实例占用；且不应干扰用户正在运行的环境 |
| 给"复用率 %""工期" | 无法诚实给出，见 `03-roadmap.md` 开头说明 |

## 3. 环境结论修正（本轮最大增量）

### 3.1 三个此前未被发现的事实【已核实】

| # | 事实 | 发现方式 | 影响 |
|---|---|---|---|
| E1 | **JDK 21.0.12.1 (Temurin) 存在于 `D:\lims-tools\jdk-21.0.12.1+1`**，但**不在 PATH**，`JAVA_HOME` 指向 jdk-8 | 从 8080 进程命令行 `D:\lims-tools\jdk-21...\bin\java.exe` 反查 | "后端不可编译"结论**作废**；P1 可直接验证 |
| E2 | **MySQL 8.0.44 正在运行**（`D:\lims-tools\mysql-8.0.44-winx64`，**监听 `0.0.0.0:3306`**，PID 3060） | `Get-Process mysqld` + `netstat -ano \| grep :3306` + 实连测试 | 库可用；`preflight` 曾在 09:33 报"3306 空闲"，与实况矛盾（原因未定位）→ 端口检查只作线索 |
| E3 | **8080 上跑着一个 LIMS 实例**（`com.lims.LimsApplication`，PID 25996，`/` 返回 404 说明服务正常） | 端口→PID→命令行 | 新后端不能默认 8080；**严禁 kill** |

> 教训：**"PATH 里没有"≠"机器上没有"**；**"127.0.0.1 没监听"≠"端口空闲"**。这两条已写入 `docs/knowledge/2026-10-27-build-env.md`。

### 3.2 文档冲突逐条裁决【已核实】

| # | A 方说法 | B 方说法 | 本轮实测 | 裁决 |
|---|---|---|---|---|
| C1 | `00 §3`：Maven 未安装 | `03 §3.1`：Maven 3.8.8 可用 | `mvn -v` → 3.8.8 | **B 对**，`00` 过期 |
| C2 | `00 §3`：JDK 未安装，`C:\Program Files\Java` 不存在 | `03 §3.1`：jdk-8/11 在 `D:\Program Files\Java` | 该目录确有 8/11；**另有 JDK21 在 `D:\lims-tools`** | 两者都不完整，**以本轮为准** |
| C3 | `00 §6` / `03 §3`：后端不可编译 | —（本轮） | `mvn -o -DskipTests compile` → **BUILD SUCCESS**（JDK21，303 文件，12.8s） | **推翻旧结论** |
| C4 | `00 §6`：261 项通过不可验证 | —（本轮） | `mvn -o test` → **261/261，0 失败 0 错误**（23.5s；离线复跑同） | 升级为 **【已核实】** |
| C5 | `01 §11 Q1`：`application.yml` 读取被安全策略阻断，内容未知 | `03 §1.4`、`04 §2.1` 引用了它的具体行号 | 本轮成功读取（8,436 字节，`lims.ai.*` 在 `:103-132`） | **Q1 已不成立**；`01` 的其余结论不受影响 |
| C6 | `03 §1.1`：28 张表 | —（本轮） | `grep -c "CREATE TABLE"` → **30**（含 2 处注释噪声）；`grep "CREATE TABLE \`"` → **27**（漏计无反引号的 `sys_operation_log`） | **28 为真**；口径差异已记入知识库 |
| C7 | `02` 末尾指"AI 侧见 `03-ai-rag-audit.md`" | 实际文件是 `04-knowledge-module-audit.md`（2026-10-27 `T-P110` 前的文件名 `04-ai-rag-audit.md`） | `ls docs/audit/` | **链接错误**，已在 `02` 仅改文件名（不改内容），此处登记 |
| C8 | `00 §4`：8080 未监听 | —（本轮） | 8080 有 java 进程 | **环境已变**（用户另起了 LIMS 实例），非文档错误 |
| C9 | `00 §4`：5173 为 PID 42644 | —（本轮） | 5173 为 PID 26856 | 进程重启，**仍被他人占用**的结论不变 |
| C10 | `00 §3`：Git 身份未配置 | —（本轮） | 已设 local 身份 | 已处置（`ADR-0013`，待用户确认） |
| C11 | `00 §4`：3306 未监听（隐含"无 MySQL"） | —（本轮） | `netstat` → `0.0.0.0:3306 LISTENING`（PID 3060）；`127.0.0.1` / `localhost` 均实连成功 | **`00` 结论不成立**；但 `preflight` 曾报"空闲"，说明单靠端口脚本不可靠（见 §3.1 E2） |

### 3.3 六份审计文档的采信结论（下一轮照此引用）

| 文档 | 采信度 | 需注意 |
|---|---|---|
| `00-environment-baseline` | ⚠️ **部分过期** | §3 工具链、§4 端口、§6 基线结论均以本报告 §3 为准；§6.1 前端构建数字**与实测完全一致**（可采信） |
| `01-backend-audit` | ✅ **高** | 除 Q1（`application.yml` 已可读）外，抽查的状态机/判定引擎/安全配置/基类均与代码一致 |
| `02-frontend-audit` | ✅ **高** | 抽查 `routeRegistry.ts`/`tokens.css`/`package.json` 存在性与描述一致；末尾链接已修正 |
| `03-data-and-test-audit` | ✅ **高**（结论），⚠️ §3 环境段作废 | 28 表、261 `@Test`、D-1 缺陷均复核成立；"不可编译"结论作废 |
| `04-knowledge-module-audit` | ✅ **高** | "无 embedding/无向量"复核成立（全仓仅 1 处注释提及） |
| `05-memory-system-audit` | ✅ **高** | 10 项缺陷的判断与本轮观察一致（上游交接/决策确无状态与索引） |

## 4. 本轮实际执行的命令与结果（可复现）

```bash
# 1) 仓库与环境
cd /d/wxxm && git remote -v && git branch -a && git status --porcelain -b
#   → origin=BrokenHeart31/wxxm.git；分支 main；4 组未跟踪文件（本轮前）
git -C _reference/lims log --oneline -1 && git -C _reference/lims status --porcelain | wc -l
#   → f557e0c；0

# 2) 规模核对
grep -c "CREATE TABLE" db/init/*.sql | awk -F: '{s+=$2} END {print s}'   # 30（含 2 注释）→ 实际 28 表
find backend/src/main/java -name "*.java" | wc -l                        # 303
find backend/src/test -name "*.java" | wc -l && grep -r "@Test" --include=*.java backend/src/test | wc -l
#   → 27 / 261

# 3) 门禁（关键：必须显式指定 JDK21）
JAVA_HOME="/d/lims-tools/jdk-21.0.12.1+1" mvn -o -DskipTests compile    # BUILD SUCCESS 12.8s
JAVA_HOME="/d/lims-tools/jdk-21.0.12.1+1" mvn -o test                   # Tests run: 261, Failures: 0, Errors: 0
cd frontend && npx vue-tsc --noEmit                                     # exit 0，无输出
npx vite build                                                          # ✓ built in 12.49s
#   index-DX_VVeBs.js 1,277.93 kB │ gzip 413.13 kB
#   analysis-C-9sQZxx.js 544.38 kB │ gzip 183.89 kB

# 4) 清理与洁净性
rm -rf backend/target frontend/dist-1793064504137
git -C _reference/lims status --porcelain | wc -l                       # 0
```

**`scripts/preflight.sh` 输出摘要（09:33）**：

| 检查 | 结果 |
|---|---|
| 仓库/远程 | OK（`BrokenHeart31/wxxm.git`） |
| 分支 | ⚠️ `main`（受保护，禁止直接提交）→ 本轮已切 `docs/p0-archaeology` |
| 参考仓库 | OK `f557e0c` + 干净 |
| 工具链 | git/node/npm/python/java/maven 全 OK；mysql ⚠️（PATH 中无 CLI，但服务在跑） |
| Git 身份 | ❌ 未配置 → 已按 `ADR-0013` 设 local |
| 端口 | ⚠️ 8080（java/LIMS）、5173（node）、11434（ollama）；3306 显示"空闲"是 IPv4 误判 |
| 治理规模 | AGENTS 287 / STATUS 82 / TODO 121 / HANDOFF 94 / DECISIONS 113 / INDEX 72 —— 全部在预算内 |
| 敏感信息 | OK，未发现明文凭据 |

## 5. 代码考古证据摘要（抽查复核，非全文重述）

| 结论 | 证据（相对 `_reference/lims`） |
|---|---|
| 状态机确为三张独立 `EnumMap` 白名单 + 三个独立断言 | `backend/.../common/enums/SampleStatusTransition.java:48,56,73`（声明）、`:76-94`（边集）、`:122/:166/:212`（三个断言，业务码 400/400/4101） |
| 判定引擎确为无注入的纯函数 | `service/judge/JudgeEngine.java`：`grep @Autowired/private final/@Resource` **零命中**；`compareTo` 出现 5 次 |
| 数据权限确无通用框架 | `deptId` 仅出现在用户/部门域；唯一行级范围是 `QueryServiceImpl.resolveTesterScope()` |
| 28 张表且 `void_status` 只在 V8/enable | `grep -rn "void_status" db/` → 仅 `V8:19-26`、`enable:269-276`，`db/init/05` 无 |
| AI 无向量能力 | `grep -rni "embedding\|vector\|cosine\|faiss\|chroma\|milvus\|pgvector"` → 仅 `OllamaClient.java:30` 一句注释 |
| 前端动态路由为显式注册表三文件 | `frontend/src/router/{routeRegistry,dynamicRoutes,index}.ts` 均存在 |
| 前端设计令牌体系真实存在 | `frontend/src/styles/{tokens,base,element-override,report-print}.css` 四件套 |

## 6. 复用与重写矩阵（摘要，详见 `docs/design/01-reuse-matrix.md`）

| 评级 | 数量 | 代表项 |
|---|---:|---|
| 直接复用 | 14 | 统一响应/全局异常/分页/乐观条件 UPDATE/状态流水/三态语义/动态路由/请求封装/令牌/ECharts/下载工具 |
| 保留机制·重写领域 | 6 | JWT 认证链、RBAC 模型、状态机白名单结构、知识表结构、AI 组件族、数据权限（改为自建） |
| 扩展增强 | 8 | 操作日志、回退边策略、判定引擎、导入导出、领域护栏、组件库、权限指令、报告作废 |
| 重新设计 | 9 | 数据权限、配置分离、报告快照、报告编号、检索器、切块器、布局外壳、工程配置、失效留档 |
| 移除/停用 | 4 | 食品领域实体、`overview.md`、`prompts/`、`db/enable/` |

## 7. 未决事项与风险

| # | 事项 | 影响 | 谁来解决 |
|---|---|---|---|
| U1 | MySQL 凭据未知 | 无法建库/集成测试 | **用户提供** |
| U2 | 是否允许停掉 8080 的 LIMS 实例（或让新后端用 8081） | 影响 P1 联调 | **用户决定** |
| U3 | Git 身份是否用 `BrokenHeart31` | 提交作者 | 用户确认 |
| U4 | 知识素材版权（P4 前置） | RAG 能否启动 | 用户确认 |
| U5 | 亮色主题 / 品牌 VI / 3D 模型来源 | UI 与 3D 方案 | 用户确认 |
| U6 | 质保月数口径、免确认额度、跨网点可见性 | 领域建模 | `T-P101` 定稿 |
| U7 | 向量存储选型 | P4 | 需先测知识块规模（`04-knowledge-assistant-plan.md §3`） |

## 8. 第一轮验收标准逐条自检

| # | 验收条件 | 结果 |
|---|---|---|
| 1 | 主要架构/业务链路/AI/状态机用真实代码证据解释清楚 | ✅ 6 份审计 + §5 抽查复核 |
| 2 | 已记录直接复用/需改造/必须重写/暂无法判断的模块 | ✅ `design/01` 29 项 + 4 项移除 |
| 3 | 启动/记忆读取/任务执行/测试/收尾闭环已检查并完善 | ✅ 清单 + `preflight.sh` + 本轮实跑 |
| 4 | 未破坏业务代码/数据库/用户改动/分支治理 | ✅ 参考仓库 0 改动；未执行 SQL；未 push |
| 5 | 新系统领域/AI/UI/3D/移动端/路线图已落档 | ✅ `design/02~06` + `03-roadmap` |
| 6 | 文档、引用、任务状态、交接入口相互一致 | ✅ 冲突已裁决（§3.2）；链接错误已修 |
| 7 | 所有测试有真实记录，失败与未验证未被掩盖 | ✅ §4 含失败项（JDK11）与未执行项（SQL/AI） |
| 8 | `HANDOFF.md` 能让下一轮明确从哪开始 | ✅ 唯一任务号 `T-P101` + 必读清单 + 完成定义 |
| 9 | 下一轮不必重读整个仓库即可完成第一个任务 | ✅ `02-domain-model.md` + `01-reuse-matrix.md` 已足够开工 |

## 9. 下一轮入口

> **任务 `T-P101`**：读 `HANDOFF.md §6` → 写 `docs/design/07-domain-arch.md` + `docs/api/api-spec.md` → 先写状态机测试再写实现。
> **不要**再读 `_reference/lims` 全文；需要时按 `01-reuse-matrix.md` 的路径定点打开。
