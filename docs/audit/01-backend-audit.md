# 01 · LIMS 参考后端考古报告（Spring Boot 3.3.2 / MyBatis-Plus / JWT）

> 审计对象：`D:/wxxm/_reference/lims`（食品检验 LIMS，HEAD `f557e0c`，79 提交，工作区干净）
> 审计日期：本机审计会话；本报告为**只读静态审查**，未修改参考仓库任何文件。
> 证据等级定义
> - `【已核实】`＝本次真实读到的方法体 / 真实命令输出（给出 `相对路径:行号`，相对 `_reference/lims`）
> - `【文档记载-未复验】`＝仅见于 lims 自身文档或注释，未由代码/命令复核
> - `【推断】`＝有代码依据但未运行验证
> - `【待确认】`＝需外部条件（JDK17 / MySQL / 可启动环境）才能确证

---

## 1. 范围与方法

### 1.1 已读目录

| 目录 | 覆盖内容 |
|---|---|
| `backend/src/main/java/com/lims` | 全部 5 个分层包 + `common` + `config` + `security`，重点读 30+ 个类的方法体 |
| `backend/src/main/resources` | `application.yml`（**读取被安全策略阻断，见 §11-Q1**）、3 个 Mapper XML |
| `backend/src/test/java/com/lims` | 27 个测试类（目录结构 + 3 个关键测试类的完整装配与方法名） |
| `db/init` `db/migrations` `db/seed` `db/enable` | 28 张表 DDL、12 个迁移脚本 |
| `ai/` `docs/design` `docs/knowledge` | 仅用于交叉印证配置键与设计意图（不作为唯一证据） |

### 1.2 使用的方法与命令

- `find` / `wc -l` 统计代码规模：`backend/src/main/java` 共 **14,423 行**（去重后单文件合计），最大文件 `AuditServiceImpl.java` 664 行。
- `git ls-files` 确认配置文件清单：后端**只有 1 个** `application.yml`，无 `application-*.yml`。
- `git status --porcelain` 输出为空 → 参考仓库未被本次审计污染。
- `grep` / `rg` 定位 `deptId`、`@ConfigurationProperties`、`@SpringBootTest`、`MockitoExtension` 等横切特征。
- 逐文件 `Read` 关键类方法体（**不以类名推断语义**）。

### 1.3 明确的能力边界

本机 **无 JDK 17、无 MySQL、无 Docker**（见 `docs/audit/00-environment-baseline.md`）。因此：

- **未执行 `mvn compile` / `mvn test`**，任何"编译通过/测试通过"的说法在本报告中**一律不成立**。
- 本报告不引用任何测试条数结论（该计数职责在 QA 成员）。
- 一切涉及运行期行为的判断（如 Spring 装配顺序、SQL 实际执行计划）仅标注为 `【推断】`。

---

## 2. 技术栈与启动事实

| 项 | 实测值 | 证据 |
|---|---|---|
| 父 POM | `spring-boot-starter-parent` **3.3.2** | `backend/pom.xml:10` |
| Java 版本 | **17** | `backend/pom.xml:21` |
| MyBatis-Plus | `mybatis-plus-spring-boot3-starter` **3.5.7**（Boot3 专用 starter） | `backend/pom.xml:23,52-55` |
| JWT 库 | `io.jsonwebtoken` **0.12.6**，`jjwt-api` + `-impl` + `-jackson` 三件套 | `backend/pom.xml:24,65-81` |
| Excel 库 | `com.alibaba:easyexcel` **3.3.4**，注释明确"禁 POI 裸 API" | `backend/pom.xml:25,90-96` |
| HTML 解析 | `jsoup` **1.18.3**（AI 知识库正文抽取，唯一"新增"依赖） | `backend/pom.xml:98-107` |
| Lombok | **1.18.34**，且在 `annotationProcessorPaths` 显式声明版本 | `backend/pom.xml:28,145-151` |
| 安全 | `spring-boot-starter-security` | `backend/pom.xml:40-42` |
| 参数校验 | `spring-boot-starter-validation` | `backend/pom.xml:45-48` |
| 测试 | `spring-boot-starter-test` + `spring-security-test` | `backend/pom.xml:110-119` |
| **AOP** | **无 `spring-boot-starter-aop`**，理由写在代码注释里：离线 `.m2` 无该依赖，故操作日志改用 `HandlerInterceptor` | `backend/src/main/java/com/lims/config/OperationLogInterceptor.java:24-29` |
| 启动类 | `@SpringBootApplication` + `@MapperScan("com.lims.mapper")` | `backend/src/main/java/com/lims/LimsApplication.java:13-14` |
| 数据库 | MySQL（`mysql-connector-j`，runtime，版本由 Boot BOM 管理 8.3.0） | `backend/pom.xml:57-62` |

### 2.1 配置组织（关键结论：**无 profile 分离**）

- `git ls-files` 显示后端资源目录**只有** `backend/src/main/resources/application.yml`，没有任何 `application-dev/test/prod.yml`【已核实：命令输出】。
- 配置以**自定义前缀**分组，而非 Spring profile：
  - `lims.jwt.*` → `security/JwtProperties.java:11`（`@ConfigurationProperties(prefix = "lims.jwt")`），字段含 `secret / accessTokenTtl=7200s / refreshTokenTtl=604800s / header / tokenPrefix`（`security/JwtProperties.java:83-95`）。
  - `lims.report.*` → `config/ReportProperties.java:25`，含机构名、CMA/CATL 证书号、地址电话邮编、`environment`、`notes` 列表（`config/ReportProperties.java:29-53`）。
  - `lims.ai.*` → `service/ai/AiProperties.java:23`；字段与本地 Ollama 对齐（`ai/config/ollama.yml:6` 明确"后端侧的 AI 配置在 `application.yml` 的 `lims.ai.*`"）。
- `spring.servlet.multipart.max-file-size` 由 50MB 提高（供知识库文本上传）→ `【文档记载-未复验】`（`docs/design/2026-09-17-arch-ai-assistant-and-rollback.md:815`）。
- **矛盾点**：`JwtProperties.java:12` 注释要求"生产必须经 `application-dev.yml` 覆盖"，但该文件**不存在**【已核实：`git ls-files`】。→ 生产密钥覆盖机制在仓库中是缺失的（见 §10、§11-Q2）。

---

## 3. 认证与权限

### 3.1 真实调用链（Mermaid）

```mermaid
sequenceDiagram
    autonumber
    participant C as Client(axios)
    participant F as JwtAuthenticationFilter
    participant TP as JwtTokenProvider
    participant UD as UserDetailsServiceImpl
    participant PS as SysPermissionServiceImpl
    participant SC as SecurityContext
    participant EP as RestAuthenticationEntryPoint / RestAccessDeniedHandler
    participant CT as Controller(@PreAuthorize)

    C->>F: Authorization: Bearer <access_token>
    F->>TP: parseToken(token) 签名+过期校验
    alt token 合法
        TP-->>F: Claims(sub=username, perms=[...])
        F->>UD: loadUserByUsername(username)
        UD->>PS: getPermissions(userId)  ← 每请求回库取权威权限
        PS-->>UD: List<String> resource:action
        UD-->>F: LoginUser(id,username,deptId,authorities)
        F->>SC: setAuthentication(LoginUser)
    else JwtException / IllegalArgumentException / UsernameNotFound
        F->>SC: clearContext() 保持匿名（不抛异常）
    end
    F->>CT: filterChain.doFilter
    CT->>CT: @PreAuthorize("hasAuthority('xxx')")
    alt 未认证
        CT->>EP: AuthorizationFilter → AuthenticationException
        EP-->>C: HTTP 401 + {code:401,msg,data:null}
    else 已认证但无权限
        CT->>EP: AccessDeniedException
        EP-->>C: HTTP 403 + {code:403,msg,data:null}
    end
```

证据：`security/JwtAuthenticationFilter.java:38-60`（过滤逻辑）、`:54-57`（失败不阻断）、`security/UserDetailsServiceImpl.java:159-177`（每请求回库装配权限）、`config/SecurityConfig.java:75-77`（EntryPoint/DeniedHandler 挂载）。

### 3.2 关键结论

| 问题 | 结论 | 证据 |
|---|---|---|
| JWT 生成 | access 含 `perms` claim（签发时快照）；refresh **不含**权限（刻意设计，避免权限变更后旧 refresh 越权）；HS256 对称密钥由 `secret` 字符串 `hmacShaKeyFor` 派生 | `security/JwtTokenProvider.java:41-51`、`:53-63`、`:35-38` |
| 权限权威源 | **数据库，不是 token**。过滤器每请求 `loadUserByUsername` → `permissionService.getPermissions`。token 内 `perms` 仅供前端菜单速用 | `security/JwtAuthenticationFilter.java:25-27`（类注释）与 `:48`；`security/UserDetailsServiceImpl.java:172-175` |
| 过期与续期 | access 7200s / refresh 604800s；续期靠 `POST /auth/refresh` 换发**新 access + 新 refresh**（refresh 本身不轮转语义，仅重签） | `security/JwtProperties.java:86,89`；`service/impl/AuthServiceImpl.java:54-66` |
| 白名单 | 仅 `/auth/login`、`/auth/refresh`、`/error`；另放行 `DispatcherType.ASYNC/ERROR`（SSE 修复，附 8 行推理） | `config/SecurityConfig.java:38-42`、`:58-72` |
| 401/403 形态 | **真实 HTTP 状态码**，非"HTTP 200 包 body"。`@PreAuthorize` 拒绝也统一为真 403（2026-09-13 修复记录在注释） | `security/RestAuthenticationEntryPoint.java:32-35`；`security/RestAccessDeniedHandler.java:31-34`；`common/handler/GlobalExceptionHandler.java:32-35,79-90` |
| 密码哈希 | `BCryptPasswordEncoder`（默认强度）；创建/重置用户都走 `encode`；登录用 `matches` | `config/SecurityConfig.java:84-86`；`service/impl/SysUserServiceImpl.java:109,164` |
| 防用户枚举 | 用户不存在与密码错误返回同一文案 | `service/impl/AuthServiceImpl.java:43-46` |
| 登出 | 无状态 JWT，服务端**不做强制失效**（仅记日志 + 操作日志留痕） | `service/impl/AuthServiceImpl.java:94-99` |

### 3.3 RBAC 与 `/me`

- 表关系：`sys_user` ⇄ `sys_user_role` ⇄ `sys_role` ⇄ `sys_role_menu` ⇄ `sys_menu`（`sys_menu.permission` 为权限标识、`parent_id` 构树）。`sys_user.dept_id` 只用于归属与展示。
  证据：`db/init/02_rbac_tables.sql:18-37`（sys_user）、`:43-55`（sys_role）、`:61-79`（sys_menu，`uk_sys_menu_permission`）、`:85-92`、`:98-105`。
- 权限码在 `sample_menu` 中维护，代码侧通过 `SysPermissionServiceImpl` 取：
  - 管理员捷径：角色含 `R100` → 直接取**全部**权限/全部可见菜单，绕过关联查询；`ADMIN_ROLE_CODE = "R100"`（`entity/SysRole.java:18`、`service/impl/SysPermissionServiceImpl.java:30-48`）。
  - 普通用户：`selectPermissionsByUserId` / `selectVisibleMenusByUserId`（自定义 SQL）。
- `/me` 返回三件套：`user`（含 deptName）、`permissions`、`menus`（平铺→树，`parent_id=0` 为根）→ `service/impl/AuthServiceImpl.java:69-92`、`service/impl/SysPermissionServiceImpl.java:51-66`。
- 前端菜单/按钮显隐仅为体验层；真正判定在 `@PreAuthorize` + 服务层 `SecurityUtils.hasAuthority`（`security/SecurityUtils.java:237-247`，注释明确"权限判定只在后端"）。

### 3.4 数据权限（重要发现：**不是部门维度**）

- 全量 `grep deptId|dept_id` 命中文件**只有** 用户/部门 CRUD、`LoginUser`、`/me` 相关 VO/VO，**没有任何业务查询按部门或创建人过滤**【已核实：`grep -l` 输出 14 个文件，逐一确认均为用户/部门域】。
- 真实存在的唯一"行级数据范围"是**检验员维度**，实现在 **Service 层**，且用"服务层注入 scope 字段"的方式阻断前端伪造：
  - 任务查询：`resolveTesterScope()` 返回 `null`（R100，查全部）或当前登录工号；写入 `query.setTesterScope(...)`，DTO 里**没有**可被伪造的同名字段 → `service/impl/QueryServiceImpl.java:295-307,344-355`。
  - 任务导出：同逻辑 → `service/impl/ExportServiceImpl.java:61-83`。
- **结论**：本项目**没有通用数据权限框架**（无 `@DataScope` 注解、无 MyBatis 拦截器改写 WHERE、无部门子树递归）。若新产品需要"按网点/门店/服务商隔离工单"，必须**新建**该能力（见 §10）。

---

## 4. 分层与横切关注点

### 4.1 各层真实职责

| 层 | 真实职责 | 代表证据 |
|---|---|---|
| Controller | 只做 `@PreAuthorize` + JSR-303 `@Valid` + `R.ok(service.xxx())`，**零业务判断** | `controller/ResultController.java:43-79`（5 个接口全部单行转发） |
| Service | 编排：状态机断言 → 乐观条件 UPDATE → 流水埋点 → 组装 VO；业务规则下沉到**纯函数策略类**（`JudgeEngine`/`OverallConclusionPolicy`/`ResultEntryPolicy`/`RollbackEdgePolicy`） | `service/impl/ResultServiceImpl.java:48-63`（类注释明确"本类只负责编排，判定语义全部在 JudgeEngine"） |
| Mapper | 90% 走 MyBatis-Plus `BaseMapper` + `LambdaQueryWrapper`；复杂只读 SQL 走 3 个 XML（`QueryMapper/StatMapper/GbClauseMapper`）；**软删/恢复类写操作用原生 `@Update`**（MP 的 `@TableLogic` 无法表达"行自身 id"） | `mapper/SampleItemMapper.java:15-37` |
| Entity | 继承 `BaseEntity`（审计四字段 + `@TableLogic deleted`），业务状态字段用枚举 + `@EnumValue/@JsonValue` | `entity/BaseEntity.java:23-40`；`entity/Sample.java:100-110` |
| DTO / VO | DTO 带 JSR-303；VO 只出网需要字段，且**派生中文一律由枚举新增 `getXxxLabel()`**，前端不维护字典 | `dto/ResultSaveDTO.java`；`entity/Sample.java:167-174` |

### 4.2 一条完整调用链（HTTP → SQL）

以 `PUT /api/result/save`（保存检验结果）为例：

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant F as JwtAuthenticationFilter
    participant I as OperationLogInterceptor
    participant CT as ResultController
    participant S as ResultServiceImpl
    participant J as JudgeEngine(纯函数)
    participant P as OverallConclusionPolicy(纯函数)
    participant DP as SampleDataDisposer
    participant M as SampleMapper/SampleItemMapper/SampleResultMapper
    participant L as SampleStatusLogServiceImpl

    C->>F: PUT /api/result/save + Bearer
    F->>F: 解析 token → LoginUser 入 SecurityContext
    F->>I: preHandle（POST/PUT/DELETE 才记录，记 start/ip/operator）
    I->>CT: 继续
    CT->>CT: @Valid 校验 ResultSaveDTO + @PreAuthorize('result:entry')
    CT->>S: save(dto)
    S->>M: sampleMapper.selectById(sampleId)
    S->>S: requireEntryStatus: 必须在 {S40,S50}
    S->>M: sampleItemMapper.selectList(sample_id) 校验 itemId 归属
    loop 每个待保存单项
        S->>J: judge(JudgeInput(judgeType,stdValue,lowerLimit,testValue,manualConclusion))
        J-->>S: JudgeOutcome(conclusion,source,basis,requiresAttention)
        S->>M: sampleResultMapper.selectOne(sample_item_id)
        alt 已有结果行
            S->>DP: archiveResultRevision(旧行)  → INSERT sample_data_archive(reason=2)
            S->>M: UPDATE sample_result（overwrite upsert）
        else 首次
            S->>M: INSERT sample_result
        end
    end
    S->>S: advanceToInputting(): assertTransition(S40→S50)
    S->>M: UPDATE sample_info SET status=50 WHERE id=? AND status=40
    S->>L: append(FORWARD, S40→S50)  → INSERT sample_status_log
    S->>P: computeOverall(items, results)
    S->>M: UPDATE sample_info SET conclusion=?
    S-->>CT: ResultSaveVO
    CT-->>C: R.ok(...)
    I->>I: afterCompletion → INSERT sys_operation_log（失败仅 WARN）
```

证据：`controller/ResultController.java:68-72`、`service/impl/ResultServiceImpl.java:186-221`、`:323-364`、`:285-311`、`:372-382`、`service/impl/SampleStatusLogServiceImpl.java:34-59`、`config/OperationLogInterceptor.java:134-172`。

### 4.3 横切机制逐项

| 关注点 | 实现方式 | 证据 | 备注 |
|---|---|---|---|
| 统一响应体 | `R<T>{code,msg,data}`；**字段名是 `msg` 不是 `message`**；`0` 成功 | `common/R.java:9-27` | 业务码分段：0/400/401/403/500，回退域 4100–4199，AI 域 4200–4299 |
| 异常处理 | `@RestControllerAdvice` 覆盖 10 类：`BizException`(HTTP 200+body code)、`MethodArgumentNotValid/Bind/ConstraintViolation/MissingParam/NotReadable`(400)、`AccessDenied`(403)、`Authentication`(401)、`NoHandlerFound`+`NoResourceFound`(404)、`Exception`(500) | `common/handler/GlobalExceptionHandler.java:42-120` | **双形态约定**：业务失败 HTTP 200，安全失败真状态码；注释记录了曾经的"同一语义两种形态"缺陷 |
| 参数校验 | JSR-303：Controller 上 `@Validated` + DTO `@Valid`；分页参数用 `@Min/@Max(500)` 双重限制 | `controller/ResultController.java:34,46-47` | 服务层仍做兜底（如 `reason` 非空二次判断） |
| 分页 | `PageResult{records,total,current,size}` + `PaginationInnerInterceptor(DbType.MYSQL)` + **`maxLimit=500`** 防大分页 | `common/PageResult.java:21-43`；`config/MybatisPlusConfig.java:91-99` | MP 自带 `Page` 不直接出网 |
| 逻辑删除 | `@TableLogic` + `@TableField(select=false)`；查询自动追加 `deleted=0`；自定义 XML 手写 `deleted=0` | `entity/BaseEntity.java:37-40`；`resources/mapper/QueryMapper.xml:12`（注释明确"自定义 XML 不受自动追加"） | **但删除语义被扩展**：见 §5.4 |
| 审计字段 | MyBatis-Plus `MetaObjectHandler` 自动填 `created_by/at`、`updated_by/at`；操作人取 `SecurityUtils`，匿名兜底 `system` | `config/AuditMetaObjectHandler.java:56-75` | 对 `null` 字段的"清空"必须显式 `.set(field, null)`（MP 实体式 update 忽略 null），代码里多处踩过坑并有注释 |
| 乐观并发 | **不用** MP 的 `OptimisticLockerInnerInterceptor`（`MybatisPlusConfig` 无此拦截器），一律手写条件 UPDATE：`.eq(id).eq(status, 旧值)`，`updated==0` → 400/4108 | `config/MybatisPlusConfig.java:88-99`（无 locker）；`service/impl/AuditServiceImpl.java:261-266` | 一致性靠"代码纪律 + 单测断言 updated==0 分支" |
| 操作日志 | **MVC `HandlerInterceptor` 而非 AOP**（离线无 AOP 依赖）；只记 POST/PUT/DELETE；**绝不记录请求体**（防密码落库）；失败(4xx/5xx)也记 `result=0`；写库失败仅 WARN 不影响业务 | `config/OperationLogInterceptor.java:31-44,54,61,99-172`；注册于 `config/WebConfig.java:34-36` | 路径→模块/动作靠**有序前缀匹配表**（更长的前缀必须在前，否则 `/ai/kb` 会被记成 `/ai`）`OperationLogInterceptor.java:71-97,201-274` |
| 事务边界 | 写操作统一 `@Transactional(rollbackFor = Exception.class)`；跨级回退用**独立 Bean + `REQUIRES_NEW`**（避免自调用事务失效） | `service/impl/RollbackServiceImpl.java:52-57`；`service/rollback/RollbackExecutor.java:33-43,86` | 这是全仓库里对 Spring 事务代理解释最清楚的一处代码注释 |
| 导入 | EasyExcel + `AnalysisEventListener`；先读 A1 文件标记做**幂等防重**（`ExcelAnalysisStopException` 提前中断） | `service/impl/SampleServiceImpl.java:66-110,199-251` | 输入先 `file.getBytes()` **全量入内存**，无行数上限（见 §11-Q4） |
| 导出 | EasyExcel 直写 `response.getOutputStream()`（不落中间文件），但**数据全部先装入 `List`** | `service/impl/ExportServiceImpl.java:41-53`；`service/excel/ExcelExportUtil.java:17-26,59-62` | 无分页/无行数上限/无流式 ResultHandler |

---

## 5. 业务状态机（核心）

### 5.1 状态枚举真实取值

`common/enums/SampleStatus.java:30-46`，落库 `TINYINT`、JSON 出网为**数字 code**（`@EnumValue` + `@JsonValue`，`SampleStatus.java:49-51`）：

| code | 枚举 | 中文 | 进入条件（谁来推进） |
|---|---|---|---|
| 10 | S10 | 已登记 | 采样单 Excel 导入成功 |
| 20 | S20 | 登记确认 | 登记员确认（`SampleServiceImpl.confirmSamples`） |
| 30 | S30 | 已分解 | 项目分解确认（`ItemServiceImpl.confirm`） |
| 40 | S40 | 已安排 | 任务安排确认（`AssignServiceImpl`） |
| 50 | S50 | 检验中 | 检验员首次录入（`ResultServiceImpl.advanceToInputting`） |
| 60 | S60 | 检验完成 | 全部单项有效录入后提交 |
| 70 | S70 | 已审核 | 领导审核通过（`AuditServiceImpl.approve`） |
| 80 | S80 | 已签发 | 领导签发（`AuditServiceImpl.sign`） |
| 90 | S90 | 已出报告 | 报告生成完成（`ReportGenerateServiceImpl.generate`） |

`of(int)` 对非法 code **抛业务异常**（防脏值静默通过）→ `SampleStatus.java:59-64`。

### 5.2 流转白名单的数据结构（**三张 EnumMap + 三个独立断言**）

文件：`common/enums/SampleStatusTransition.java`

- 结构：`Map<SampleStatus, Set<SampleStatus>>`，具体实现 `new EnumMap<>(SampleStatus.class)`，值 `EnumSet`，O(1) 索引（`SampleStatusTransition.java:48,56,73`）。
- 三张表**刻意不合并**（类注释给了完整论证，`SampleStatusTransition.java:18-37`）：

| 表 | 语义 | 内容（静态块 `:75-95`） | 断言方法 | 非法时业务码 |
|---|---|---|---|---|
| `VALID` | 业务**向前走** | S10→S20、S20→S30、S30→S40、S40→S50、**S50→S50（自环，续录）**、S50→S60、S60→S70、S70→S80、S80→S90、S90→∅ | `assertTransition` (`:122-126`) | **400** |
| `RETURN` | 上一环节**否定**（打回重做） | 仅 S60→S50 | `assertReturn` (`:166-170`) | **400**（文案带"退回"） |
| `ROLLBACK` | 操作失误**纠错** | S20→S10、S30→S20、S40→S30、S50→S40、S60→S50、S70→S60 | `assertRollback` (`:212-217`) | **4101** |

设计要点（可直接复用的思想）：**正向/退回/纠错三者的动机、权限、留痕语义完全不同**，若并入一张表，`assertTransition(S60,S50)` 会变全局合法，任何新代码都可能误用且单测无法区分意图。

### 5.3 非法迁移如何被拒绝（两段式）

1. **白名单断言** → 抛 `BizException`（400 / 4101 / 4102 / 4103 / 4104 / 4105 / 4106），由 `GlobalExceptionHandler.handleBizException` 转成 **HTTP 200 + `body.code`**（`GlobalExceptionHandler.java:42-46`）。
   → 即"状态机拒绝"在前端表现为 **HTTP 200 的非 0 code**，与安全层拒绝（真 401/403）形态不同。
2. **乐观条件 UPDATE** → `WHERE id=? AND status=旧值`，`updated==0` 抛"样品状态已变更，请刷新后重试"（400）或 4108。
   证据：`AuditServiceImpl.java:261-266`、`ResultServiceImpl.java:293-305`、`SampleServiceImpl.java:185-190`、`ItemServiceImpl.java:236-242`、`RollbackExecutor.java:161-166`。

补充：`RollbackEdgePolicy.rejectReason` 是**唯一的"回退可否"裁决点**，返回 `Optional<RollbackReject>`（不抛异常，供预览接口返回 `allowed=false`）→ `RollbackEdgePolicy.java:340-357`。S80 出发 → 4102，S90 出发 → 4103，其余不可达 → 4101。

### 5.4 状态变更与流水是否同事务（**是，且有"双写"历史包袱**）

- 统一写入口：`SampleStatusLogService.append(...)`（`service/SampleStatusLogServiceImpl.java:34-59`），接口层提供 9 参默认重载，使新增回退能力时**既有 9 处调用点零改动**（`service/SampleStatusLogService.java:38-41`）。
- 调用位置全部在 `@Transactional` 方法内**且状态 UPDATE 成功之后**，故与状态变更同事务：
  `ResultServiceImpl.java:262-263`、`AuditServiceImpl.java:273-274,408-409,444-445`、`ReportGenerateServiceImpl.java:173-174`、`SampleServiceImpl.java:192-193`、`ItemServiceImpl.java:247-248`。
- **双写事实**：审核域同时写 `sample_audit_log`（旧表，报告/打印读路径依赖）与 `sample_status_log`（新表，统一事件流）。注释明确"audit 域动作双写，旧表保持不变"→ `entity/SampleStatusLog.java:22-25`、`AuditServiceImpl.java:272-274`。
- 流水表字段（`sample_status_log`）：`sample_id / sample_no(冗余) / event_type / from_status / to_status / action_label / reason / rollback_id / batch_no / data_disposition / source / operated_by / operated_at` + 审计四字段（`entity/SampleStatusLog.java:32-78`）。
  `event_type` 7 值：1 正向 / 2 退回 / 3 签发 / 4 回退 / 5 恢复 / 6 作废召回 / 7 报告生成（`common/enums/StatusEventType.java:31-44`）。
  **注意**：`from/to` 单独不足以区分语义（S60→S50 既是"退回"也可能是"回退"），`event_type` 才是区分维度。
- "只追加、永不改写"是靠**接口不提供 update/delete** 保证的（`service/SampleStatusLogService.java:16-17`），不是靠 DB 权限。

### 5.5 固化非法边的测试方法名（证据）

文件：`backend/src/test/java/com/lims/common/enums/SampleStatusTransitionTest.java`（221 行）

| 测试方法 | 固化的断言 |
|---|---|
| `shouldRejectIllegalTransitions` (`:41`) | 跳态 `S20→S40`、回退 `S20→S10`、倒流 `S60→S50`、越级 `S10→S30`、终态 `S90→S10` 一律 `canTransition=false` |
| `shouldHaveNoOutgoingEdgeAtTerminalState` (`:75`) | S90 无任何出边 |
| `shouldAllowReturnFromS60ToS50ButNotInForwardTable` (`:110`) | **S60→S50 在 RETURN 合法、在 VALID 非法**（两表互不干扰的核心断言） |
| `shouldOnlyAllowReturnFromS60` (`:126`) | 只有 S60 有退回出边 |
| `shouldRejectIllegalRollbacks` (`:176`) | 跨级 `S60→S40`、`S50→S30`、被拒边 `S80→S70`、`S90→S80`、S10/S80/S90 无回退出边、null 安全 |
| `rollbackTableIsIndependentFromForwardAndReturn` (`:195`) | 回退边不得被当成正向/退回；S60→S50 **同时**在 ROLLBACK 与 RETURN 中（语义不同） |

配套：`common/enums/RollbackEdgePolicyTest.java`（跨级链、成环保护、敏感分组、失效范围并集）。

---

## 6. 规则判定引擎（核心）

### 6.1 位置与形态

- 引擎：`service/judge/JudgeEngine.java`（317 行），`@Component` 但**无任何注入依赖、无 IO、无状态** → 类注释自称纯函数（`JudgeEngine.java:11-20`）。
- 输入/输出为 Java `record`：`JudgeInput(Integer judgeType, String stdValue, String lowerLimit, String testValue, Integer manualConclusion)`（`service/judge/JudgeInput.java:15-21`）、`JudgeOutcome(conclusion, source, basis, requiresAttention)`（`service/judge/JudgeOutcome.java:40-43`）。
- **不引入任何规则引擎**（Drools / Easy Rules / LiteFlow / Aviator 全部否决，理由写在 `JudgeEngine.java:14-17`）：判定语义是"代码里的有限状态矩阵"，`std_value` 只被**解析**、从不被执行。这是可复用性最高的一个决策。

### 6.2 闭集白名单矩阵在哪

| 闭集 | 载体 | 证据 |
|---|---|---|
| 标准值 5 形态 + UNKNOWN | `enum StdValueForm{NUMERIC, LE_NUMERIC, NOT_DETECTED, NOT_USED, NONE, UNKNOWN}` | `JudgeEngine.java:62-75` |
| 检验值 2 形态 + UNKNOWN | `enum TestValueForm{NUMERIC, NOT_DETECTED, UNKNOWN}` | `JudgeEngine.java:78-85` |
| 判定类型 3 值 | `JT_LIMIT=1 / JT_NOT_DETECTED=2 / JT_MANUAL=3` | `JudgeEngine.java:50-54` |
| 输出结论 3 值 | `ResultConclusion{QUALIFIED=1, UNQUALIFIED=2, PENDING=3}` | `common/enums/ResultConclusion.java:30-34` |
| 结论来源 2 值 | `ConclusionSource{ENGINE=1, MANUAL=2}` | `common/enums/ConclusionSource.java:24-26` |
| 三个子矩阵 | `judgeLimit`(D1) / `judgeNotDetected`(D2) / `judgeNoBasis`(D4) / 文本人工(规则3) | `JudgeEngine.java:93-150,157-220` |

> **另一处"白名单"性质完全不同**：检验员资质分配（`AssignServiceImpl`）用的是**数据驱动白名单**（`tester_method.qual_status=1` + `user_method` 分类映射 + 兜底常量），不是枚举矩阵；两条规则都未命中时**保持"待指派"并给可读原因，绝不默认指派**（`service/impl/AssignServiceImpl.java:46-60,340-390,421-430`）。这说明本项目对"白名单"有两种实现范式，新产品选型时要注意区分。

### 6.3 数值比较：全部走 BigDecimal#compareTo

`JudgeEngine.java:42-43` 注释与实现一致：`value.compareTo(lower) < 0`、`value.compareTo(limit) <= 0`、`value.compareTo(lower) >= 0`（`:168-176,195-200,214`）。`parseNumber` 用 `new BigDecimal(String)` 且注释明确禁止 `new BigDecimal(double)`（`:276-297`）。单测固化："小数位不同（0.5 vs 0.50）仍判相等"与"0.1+0.2 ≠ 0.3"（`JudgeEngineTest.java:148,467`）。

### 6.4 "未录入 / 待判定 / 不合格"三态如何区分（关键）

**这是全仓库最重要的一条业务不变量**，用"三个不同的载体"区分，不靠单一字段：

| 语义 | 载体 | 判定代码 | 业务处理 |
|---|---|---|---|
| **未录入** | `ResultEntryPolicy.isEntered()` 返回 `false`（无结果行 或 `test_value` 空白且非 jt3 人工已定论） | `service/result/ResultEntryPolicy.java:66-78` | 属**操作缺漏** → `submit` 阻断（400）、审核**硬阻断**（必须退回补录） |
| **待判定** | `sample_result.conclusion = 3`（`ResultConclusion.PENDING`），且 `test_value` 有值 | `JudgeEngine.pending(...)` 出口，`requiresAttention=true` | 属**数据缺口**（缺检出限/缺标准依据）→ 检验员无能为力 → **不阻断 submit**，改由审核人逐条人工裁决 |
| **不合格** | `conclusion = 2` | `judgeLimit/judgeNotDetected` 显式返回 | 正常业务结论 |

对应代码里的显式区分：
- `ResultEntryPolicy.java:22-28` 用整段注释写死"未录入 ≠ 待判定，不可混为一谈"。
- `ResultServiceImpl.submit` 只统计 `!isEntered(...)` 的数量（`ResultServiceImpl.java:238-244`）。
- 审核页把两者放进同一清单但用 `type=BLANK / PENDING` 分类，且**排序固定"未录入在前"**（`AuditServiceImpl.java:471-513`）。
- 查询域在"未录入"时**主动把 conclusion 置 null 不出网**，避免前端显示成"待判定"（`QueryServiceImpl.java:315-330`）。
- 整体结论聚合时"未录齐"直接返回 `PENDING`（`OverallConclusionPolicy.java:55-60`）。

### 6.5 越界/缺数据：fail-loud 而非静默

- 白名单外任意组合 → `pending(basis)` + **`log.warn`**，注释明写"禁止静默判合格"（`JudgeEngine.java:308-316`）。单测对日志做断言。
- 缺检出限且型为"不得检出" → 待判定（D2），**不默判合格**（`JudgeEngine.java:191-194`）。
- `judgeType` 越界（如 9）→ 待判定（`:107-110`）。
- 标准值 `--`（无依据）→ D4 矩阵：只有"未检出"或"数值<检出限"才判合格，其余待判定（`:204-220`）。
- 全参考项样品 → 整体结论强制 `PENDING`（禁止自动判合格，`OverallConclusionPolicy.java:49-52`）。

### 6.6 人工裁决如何留痕（**覆盖派生值，保留原始值**）

`AuditServiceImpl.applyAdjudication`（`:344-370`）：
- 改写 `sample_result.conclusion`（→ 人工结论）、`conclusion_source`（→ MANUAL=2）；
- `judge_basis` **追加**而非替换：`原basis ｜ 【审核人工裁决】不合格：<理由>（<工号> <yyyy-MM-dd HH:mm>）`，并按 250 字截断防溢出（`BASIS_MAX=250`，`:90-91,352-356`）；
- `test_value`（原始值）**不动**——ALCOA+ 的 Original 原则；
- 裁决前必须先校验"逐条裁决齐全、结论∈{1,2}、说明非空、itemId 属于该样品待判定集"，否则 400（`:294-335`）；
- 裁决与状态流转**同事务**，裁决后立即用 `OverallConclusionPolicy` 重算整体结论（`:246-254`）。

### 6.7 纯函数证据（可脱离 Spring 单测）

- `JudgeEngineTest` 直接 `new JudgeEngine()` 构造 + 传 `JudgeInput`，无 Spring 上下文（`backend/src/test/java/com/lims/service/judge/JudgeEngineTest.java`）。
- `OverallConclusionPolicy` 是 `final class` + `private` 构造 + `static` 方法（`service/result/OverallConclusionPolicy.java:32-46`），注释"无副作用：仅读入参，不写库、不查库，可被单测穷举覆盖"（`:30`）。
- `ResultEntryPolicy` 同为 `final`+`static` 工具类（`service/result/ResultEntryPolicy.java:30-47`）。
- `RollbackEdgePolicy` / `SampleStatusTransition` 同为 `final`+`private` 构造（`RollbackEdgePolicy.java:35-46`、`SampleStatusTransition.java:45-98`）。

---

## 7. 报告链路与不可变性

### 7.1 状态与角色

| 阶段 | 状态迁移 | 角色/权限码 | 代码 |
|---|---|---|---|
| 审核 | S60→S70 | `report:audit` | `controller/ReportController.java:75-78`、`AuditServiceImpl.approve:205-278` |
| 审核退回 | S60→S50（RETURN 白名单） | `report:audit` | `ReportController.java:82-85`、`AuditServiceImpl.returnToTester:376-413` |
| 签发 | S70→S80 | `report:sign` | `ReportController.java:89-92`、`AuditServiceImpl.sign:419-449` |
| 生成/归档 | S80→S90（终态） | `report:generate` | `ReportGenerateController.java:53-56`、`ReportGenerateServiceImpl.generate:138-177` |
| 作废/召回 | **不改 status**，只 `sample_info.void_status` 打标记 | `report:void`（推断，Controller 未读） | `ReportVoidServiceImpl.voidReport:56-117` |

### 7.2 已签发报告能否被修改（代码级证据）

**结论：数据写入路径被状态前置校验物理阻断，但"报告内容"没有快照，属"实时聚合"模型。**

1. `ResultServiceImpl.save/submit` 要求样品 ∈ `{S40, S50}`（`ENTRY_STATUSES`，`ResultServiceImpl.java:76-77,470-475`）→ S80/S90 无法改结果。
2. `ItemServiceImpl.saveDecompose/confirm` 要求 S20（`ItemServiceImpl.java:156-159,221-224`）→ S80/S90 无法改明细。
3. `ReportGenerateServiceImpl.generate` 逐项核对"全部单项已有效录入且结论∈{合格,不合格}"，否则 400，保证报告正文永不出现"待判定"行（`:185-216`）。
4. `ReportGenerateServiceImpl.detail` 是**只读**：不校验状态、不改库，可反复重打（`:218-234`）。
5. `ReportDataBuilder` 类注释直接给出设计取舍：**不落报告快照**，理由是"S80 签发后数据天然冻结，落快照会带来两处真相"（`service/report/ReportDataBuilder.java:44-47`）。

> ⚠️ **风险（本报告独立判断）**：第 5 条的正确性依赖"S80 后无任何写路径"这一**代码纪律**，而非数据库约束。当前 `sample_result` 无"仅可写一次"的约束，任何未来新增的直接 SQL / 运维脚本 / 作废后重生成逻辑都可能让历史报告内容漂移。**替代作废/召回路径已经把 `void_status` 加上去，说明"报告已对外生效后仍需治理"，此时"实时聚合"模型与治理动作存在潜在冲突**（见 §11-Q3）。

### 7.3 报告编号 / 快照 / 模板 / 数据关联

| 问题 | 实测结论 | 证据 |
|---|---|---|
| 报告编号生成 | **不存在独立报告编号**。`vo.setReportNo(sample.getSampleNo())` 直接复用样品编号 | `ReportDataBuilder.java:106` |
| 编号生成器 | 全仓库无编号生成器；`sample_no` 由采样单 Excel 导入带入，仅做唯一性校验 | `SampleServiceImpl.java:224-232`（`assertSampleNoUnique`） |
| 快照 | **无报告快照表**；仅回退域有 `sample_data_archive`（行级 pre-image，用途完全不同） | `ReportDataBuilder.java:44-47`；`entity/SampleDataArchive.java:17-42` |
| 导出格式 | 后端**只返回 JSON 渲染模型 `ReportVO`**，不出 PDF/Word；打印与版式在前端 | `ReportVO` 组装全流程见 `ReportDataBuilder.java:81-157` |
| 模板位置 | 机构/资质文案配置化在 `lims.report.*`（`ReportProperties`）；版式为前端 | `config/ReportProperties.java:25-53` |
| 报告↔样品/任务 | `reportNo = sample_no`；`sample.task_no → supervise_task.task_no`；明细 `sample_item.sample_no` 冗余 | `entity/Sample.java:94-98`；`entity/SampleItem.java:37` |
| 签署人 | 批准=`sample_info.sign_by`、审核=`audit_by`、编制=`sample_result` 中 `entered_at` 最早者的 `entered_by` | `ReportDataBuilder.java:93-98,143-152,267-277` |
| 电子签名 | `sys_user.signature_url` 为空时前端渲染**虚线占位框**，绝不伪造签名图 | `docs/PROJECT-INTRO-FOR-AI.md:95`【文档记载-未复验】 |

结论句生成：不合格优先（列出超标项名）→ 否则含待判定则输出"待判定，需人工确认"→ 否则合格（`ReportDataBuilder.java:181-223`），与 `OverallConclusionPolicy` 口径一致但**是第二份实现**（→ §10 风险项）。

---

## 8. 核心表字段级地图（10 张，只覆盖业务链路）

> 全表盘点（28 张）由工程师负责，本节只做链路相关表。所有 `样本表` 均含 `created_by/created_at/updated_by/updated_at`（`BaseEntity`）与 `deleted`。

### 8.1 `sample_info`（样品，业务主键载体）

- 主键：`id BIGINT AUTO_INCREMENT`；唯一键 `uk_sample_no(sample_no)`；索引 `idx_sample_task_no`、`idx_sample_status`、`idx_sample_name`。
- 逻辑外键：`task_no → supervise_task.task_no`（字符串，非 ID）。
- 状态字段：`status TINYINT NOT NULL DEFAULT 10`（S10…S90）。
- 结论字段：`conclusion TINYINT NULL`（1/2/3，派生值）。
- 审核/签发/报告字段：`confirmed_by/at`、`audit_by/at/opinion`、`sign_by/at`、`report_type/report_generated_at/report_generated_by`、`void_status`（0/1/2）。
- 证据：`db/init/05_sample_tables.sql:31-77`；`entity/Sample.java:33-164`。
- **无部门字段、无归属网点/负责人字段**（新产品若要工单归属必须新增）。

### 8.2 `sample_item`（检测单项 = 项目分解结果 + 指派结果）

- 主键 `id`；唯一键 `uk_sample_item_order(sample_id, item_order, deleted)`（**deleted 参与唯一键**，故二次失效不撞键）；索引 `idx_sample_item_sample_id/name/judge_type/tester_no/assign_status`。
- 逻辑外键：`sample_id → sample_info.id`；`lib_item_id → product_lib_item.id`（快照来源）。
- 判定依据字段（**快照下沉，判定引擎只读本表**）：`std_value`、`judge_type`（1/2/3）、`lower_limit`、`is_reference`（0/1）、`basis_code`、`methods`、`unit`、`source_type`。
- 指派字段：`assign_status`、`assign_type`、`tester_no`、`tester_name`、`assigned_at`、`assigned_by`。
- 证据：`db/init/06_item_tables.sql:30-74`；`entity/SampleItem.java:27-100`。

### 8.3 `sample_result`（检测结果：原始值 + 派生结论分层）

- 主键 `id`；唯一键 `uk_result_sample_item(sample_item_id, deleted)`；索引 `idx_result_sample_id`、`idx_result_conclusion`。
- 逻辑外键：`sample_id`、`sample_item_id`（1:1）。
- **原始值**：`test_value VARCHAR(100)`。
- **派生值**：`conclusion TINYINT DEFAULT 3`、`conclusion_source TINYINT DEFAULT 1`、`judge_basis VARCHAR(255)`。
- 录入归属：`entered_by`、`entered_at`（"当前值的录入人"，修订历史靠 `updated_by/at`）。
- 证据：`db/init/07_result_tables.sql:33-58`；`entity/SampleResult.java:34-75`。
- **`deleted` 语义被扩展**：`BIGINT NOT NULL DEFAULT 0`，注释"非0=该行自身id"（`07_result_tables.sql:56`）。

### 8.4 `sample_status_log`（统一状态流水，追加型）

- 主键 `id`；索引 `idx_ssl_sample_id_id(sample_id,id)`（支撑时间线）、`idx_ssl_operated_at`、`idx_ssl_event_type`、`idx_ssl_sample_no`、`idx_ssl_batch_no`。
- 字段：`sample_id`、`sample_no`、`event_type`(1-7)、`from_status`、`to_status`、`action_label`、`reason`、`rollback_id`、`batch_no`、`data_disposition`、`source`、`operated_by`、`operated_at`。
- 证据：`db/init/10_rollback_tables.sql:30-61`；`entity/SampleStatusLog.java:30-78`。

### 8.5 `sample_audit_log`（审核/签发流水，旧表，与新表双写）

- 主键 `id`；索引 `idx_audit_log_sample_id`、`idx_audit_log_action`、`idx_audit_log_operated_at`。
- 字段：`sample_id`、`sample_no`、`action`(1审核通过/2退回/3签发)、`from_status`、`to_status`、`opinion`、`abnormal_confirmed`、`operated_by`、`operated_at`。
- 证据：`db/init/08_audit_tables.sql:24-49`；`entity/SampleAuditLog.java:33-64`。

### 8.6 `sample_rollback`（回退批次，一次用户操作 = 1 行）

- 主键 `id`；索引 `idx_sr_sample_id_id`、`idx_sr_operated_at`、`idx_sr_batch_no`。
- 字段：`batch_no`、`from_status`、`to_status`（起点→最终目标）、`step_count`、`edge_group`(1常规/2敏感)、`reason`、`second_confirmed`、`invalidated_summary`、`affected_item_count`、`affected_result_count`、`restored_sample_json`（sample_info 字段快照）、`can_recover`、`recovered`、`recover_by/at`、`operated_by/at`。
- 证据：`db/init/10_rollback_tables.sql:67-101`；`entity/SampleRollback.java:26-91`。

### 8.7 `sample_data_archive`（行级 pre-image 留档，取证用，只增不删）

- 字段：`sample_id`、`sample_no`、`table_name`（`sample_item`/`sample_result`）、`row_id`、`rollback_id`、`archive_reason`（1回退失效 / 2保存前修订）、`snapshot_json`。
- 证据：`entity/SampleDataArchive.java:17-42`；写入点 `SampleDataDisposer.java:227-238`。

### 8.8 `report_void`（作废/召回治理记录）

- 字段：`sample_id`、`sample_no`、`void_type`(1作废/2召回)、`status_at_void`、`reason`、`second_confirmed`、`operated_by`、`operated_at`。
- 证据：`entity/ReportVoid.java:22-56`；`ReportVoidServiceImpl.java:100-109`。

### 8.9 `sys_operation_log`（MVC 层操作审计）

- 主键 `id`；索引 `idx_oplog_operator_id(operator,id)`、`idx_oplog_created_at`、`idx_oplog_module`。
- 字段：`module`、`http_method`、`uri`、`summary`、`operator`、`operator_name`、`ip`、`result`(1/0)、`status_code`、`duration_ms`。
- 证据：`db/init/09_operation_log.sql:18-38`；`entity/SysOperationLog.java:23-57`。
- **不含请求体/响应体**（设计红线，`OperationLogInterceptor.java:35-37`）。

### 8.10 RBAC 四表 + `dept`

| 表 | 主键 | 唯一键 | 逻辑外键 | 备注 |
|---|---|---|---|---|
| `sys_user` | `id` | `uk_sys_user_username(username)` | `dept_id → dept.id` | 含 `password`(BCrypt)、`status`、`signature_url` |
| `sys_role` | `id` | `uk_sys_role_code(role_code)` | — | 管理员常量 `R100` |
| `sys_menu` | `id` | `uk_sys_menu_permission(permission)` | `parent_id`（自引用） | 菜单+按钮权限同表，`permission`= `resource:action` |
| `sys_user_role` | `id` | `uk_user_role(user_id, role_id)` | `role_id` | — |
| `sys_role_menu` | `id` | `uk_role_menu(role_id, menu_id)` | `menu_id` | — |
| `dept` | `id` | — | `parent_id`（自引用，`idx_dept_parent`） | 仅组织展示，**未用于数据过滤** |

证据：`db/init/02_rbac_tables.sql:18-113`。

---

## 9. 工程化与测试机制

- **测试目录**：`backend/src/test/java/com/lims/**`，27 个 `*Test.java`，分 `common/enums`、`config`、`service/{ai,excel,impl,judge,rollback}`。`src/test/resources` **为空**（只有 `.gitkeep`）。
- **无 `@SpringBootTest`、无 `MockitoExtension`、无 H2**：`grep -rn "SpringBootTest|@ExtendWith|MockitoExtension"` 命中 **0** 条【已核实：命令输出】。
- **服务层测试的真实装配方式**（值得注意的技巧）：
  1. `@BeforeAll` 手动初始化 MP 元模型：`new MybatisConfiguration()` + `MapperBuilderAssistant` + `TableInfoHelper.initTableInfo(assistant, Xxx.class)`，否则 `LambdaQueryWrapper` 取不到列名；
  2. `mock(XxxMapper.class)` 逐接口构造桩；
  3. 通过**反射**把 `ServiceImpl.baseMapper` 塞进被测服务；
  4. 用 `List` 当"内存表替身"验证"只追加"语义。
  证据：`backend/src/test/java/com/lims/service/impl/AuditServiceImplTest.java:79-105`。
- **隔离方式**：靠 Mock，不靠数据库事务回滚 → 每测试类自己定义桩行为，**无共享 DB 状态**。
- **CI**：`git ls-files` 与根目录列表确认**无 `.github/`、无 `.gitlab-ci.yml`、无 Maven Wrapper (`mvnw`)**。构建门禁**不存在**。
- **脚本**：仓库根**无 `scripts/`**；只有 `ai/scripts/*.ps1`（Ollama 部署/启停/标准文件导入）与 `ai/scripts/{ocr_engine,prepare-standards}.py`。
- 结论：**回归能力靠"纯函数 + Mock 单测"，不靠集成测试**。这正是判定引擎/状态机被设计成无状态静态类的原因——两者互为因果。

---

## 10. 复用判断

| # | 机制 | 建议 | 一句理由 | 风险 |
|---|---|---|---|---|
| 1 | 三张独立白名单（VALID/RETURN/ROLLBACK）+ 独立断言 | **直接复用** | "推进/否定/纠错"混表会让非法边全局合法且单测无法区分意图 | 状态值域需整体替换（食品 9 态 → 维修 N 态），但**结构照搬**；必须同步重写 `SampleStatusTransitionTest` 全部断言 |
| 2 | `RollbackEdgePolicy`（边策略集中 + 逐级链推导，不给状态机加直连边） | **保留机制，重写领域** | "用户可选任意目标步，但系统内部逐级执行"是解决"跨级跳态"最干净的做法 | 每源状态只能有**一条**出边（`nextRollbackStep` 多出边即 fail-loud 返回 null）；售后场景若需"退回任意历史节点"必须扩展成多出边+路径选择 |
| 3 | `JudgeEngine`（纯函数 + 闭集矩阵 + 三态 + fail-loud + 不引规则引擎） | **扩展增强** | 判定语义应落在代码而非可热改配置，否则结论不可回归 | 检测项目换成"故障判定/是否在保"后矩阵完全不同；`std_value` 单桶字符串解析（`parseStdValue`）在维修场景几乎无用，需重写解析层 |
| 4 | "未录入 / 待判定 / 不合格"三态分离 + `ResultEntryPolicy` 单一口径 | **直接复用** | 把"操作缺漏"与"数据缺口"分开，是防止静默放行的核心闸门 | 维修场景"待判定"很可能需要第二类子状态（待配件/待检测），枚举需扩 |
| 5 | 统一响应 `R{code,msg,data}` + 业务失败 HTTP 200 / 安全失败真状态码 + 全局异常 10 分支 | **直接复用** | 前端拦截器只需判断 `code`，401/403 又能被 axios 正确分流 | 与新产品约定若写成 `message` 会不一致（本项目是 `msg`）；业务码需重新分段 |
| 6 | 乐观条件 UPDATE（`.eq(status, 旧值)` + `updated==0`）而非 MP 乐观锁插件 | **直接复用** | 无需版本号字段，条件即锁，SQL 可读 | 全仓靠代码纪律统一，缺一层拦截器兜底；新人漏写在并发下会静默覆盖 |
| 7 | 统一状态流水表 + `append()` 唯一写入口 + `event_type` 区分语义 | **直接复用** | `from/to` 无法区分"退回"与"回退"，事件类型是唯一区分维度 | 现有"审核域双写两张表"的历史包袱**不要带过来**，新产品应**单表**（流水一张就够） |
| 8 | `deleted = 行自身 id` 的失效语义 + `sample_data_archive` 留档 + 可撤销 | **扩展增强** | 让"回退不物理删、且可原路恢复"真正成立 | ① 用了 `@TableLogic` 的半兼容做法，必须写原生 `@Update`，绕开 MP 大部分便利；② `BaseEntity.deleted` 是 `Integer` 而 DDL 是 `BIGINT`，`id > 2^31` 时会溢出【推断】；③ 复杂度高，若售后场景不需"撤销回退"应**移除**此机制 |
| 9 | 报告链路"不落快照、实时聚合" | **重新设计** | 维修报告需要对外出具且可能被多次重开/更正，实时聚合会让历史报告内容漂移 | 必须引入"报告版本快照 + 冻结"；同时保留 `void_status` 治理标记的做法（可复用） |
| 10 | 报告编号 = 样品编号 | **重新设计** | 售后报告需要**独立可追溯的报告号**（可能一单多报告：初检/复检/返修） | 需编号生成器 + 并发唯一性（本项目完全没有该能力） |
| 11 | 无 profile 分离的单一 `application.yml` | **重新设计** | 生产密钥覆盖机制在参考项目里是**缺失/自相矛盾**的（注释指向不存在的 `application-dev.yml`） | 拆 `application-{dev,prod}.yml` + 环境变量注入 secret；否则密钥将随仓库分发 |
| 12 | 数据权限（只有"检验员 vs R100"两级，无部门/创建人隔离） | **重新设计** | 售后场景天然按网点/服务商/工程师隔离工单，参考项目**没有可复用的通用数据权限层** | 需自建（注解 + 拦截器改写 WHERE 或 Service 层 scope 对象），并为其写"越权即 403"的回归测试——参考项目连这一层测试都没有 |
| 13 | 操作日志用 `HandlerInterceptor` 而非 AOP | **扩展增强** | 记录粒度到"接口"足够，且**零依赖**是它的最大优势 | 无法记录"业务动作级"字段（如"把工单从 A 派给 B"）；售后若要精确审计需 AOP 或显式埋点 |
| 14 | 导出：EasyExcel 直写 response，但数据全量入内存、无行数上限 | **扩展增强** | 直写 response 省中间文件，方案正确 | 数据量一大即 OOM；需加"分批 `ExcelWriter` + ResultHandler"或行数上限 + 异步导出 |
| 15 | 测试体系（纯函数单测 + 手搓 MP 元模型 + 反射注 baseMapper） | **保留机制，重写领域** | 无需 DB 即可覆盖核心规则，是当前环境（无 MySQL）唯一可行的回归方式 | `TableInfoHelper`/反射属于 MP 内部 API，升级 MP 会断；不适合作为团队长期标准，应改为 `@MybatisTest`+H2 或 Testcontainers |

---

## 11. 未解问题与待确认项

| # | 未确证内容 | 原因 |
|---|---|---|
| Q1 | `application.yml` 的**真实内容**（数据源 URL、MySQL 参数、`spring.servlet.multipart`、日志级别、`logging`、`lims.ai.*` 具体值、是否有 `server.servlet.context-path: /api`） | 读取该文件时被安全审批策略拦截（超时未授权），按策略**未重试、未绕过**。上下文路径 `/api` 仅由注释旁证（`config/SecurityConfig.java:37`、`OperationLogInterceptor.java:57-61`）；`lims.ai.*` 键存在性由 `AiProperties.java:23` 与 `ai/config/ollama.yml:6` 旁证 |
| Q2 | 生产环境 JWT `secret` 如何注入 | `JwtProperties.java:12` 要求 `application-dev.yml` 覆盖，但该文件不存在；可能靠环境变量或启动参数覆盖，仓库内无证据 → 需运维确认 |
| Q3 | "报告不落快照"与"作废/召回"共存时的一致性 | 作废/召回不改 status，S80/S90 下结果表理论无写路径；但仓库中无 DB 级约束保证，且作废后是否允许重新生成报告**代码里没有分支**（`ReportGenerateServiceImpl.generate` 只判 `status == S80`，已被 `void_status != 0` 的样品仍是 S90 → 无法重新生成，也无"更正报告"路径）→ 需产品确认 |
| Q4 | 导入/导出的实际数据量上限 | 导入 `file.getBytes()` 全量入内存、导出全量 `List`，均无行数上限；`multipart.max-file-size` 值（50MB）仅文档记载。真实 OOM 阈值需压测 |
| Q5 | 事务传播与只读路径的真实行为 | `@Transactional` 只在写路径标注；`RollbackServiceImpl.execute` **本身无事务**（依赖 `RollbackExecutor.executeOne` 的 `REQUIRES_NEW`），批量时逐条独立提交。这是否满足"部分成功可接受"的业务预期需产品确认（当前实现明确选择"逐条独立 + 逐条回传失败原因"） |
| Q6 | 单元测试是否真能通过 | 无法执行（无 JDK17）。`AuditServiceImplTest` 用反射注入 `ServiceImpl.baseMapper`，而 `AuditServiceImpl` 的 `baseMapper` 在 `@RequiredArgsConstructor` 中**未列为构造参数**（`AuditServiceImpl.java:75-79` 只有 4 个 mapper，`baseMapper` 来自父类）→ 该反射写法在 MP 3.5.7 下的字段名若变更即失效【推断，需 `mvn test` 复验】 |
| Q7 | `sample_no` 是否存在生成规则 | 代码中只见"导入带入 + 唯一性校验"（`SampleServiceImpl.java:224-232`），未见生成器；`sample_no` 格式如 `JK(2023)-SA-001`，其构造规则未在代码中出现 → 可能完全依赖导入文件 |
| Q8 | 是否存在未在 `db/init` 出现的表 | `db/init` + `db/migrations` 共 28 张 `CREATE TABLE`；`db/enable/2026-09-18-enable-existing-db.sql` 为存量库幂等脚本，未逐句核对与 init 的一致性 → 全表口径以工程师盘查为准 |
