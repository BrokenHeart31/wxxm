# 2026-11-04 · P4 第三轮独立审测（lead · audit-only）

> 本轮**不改业务实现**，只做审测与取证。报告：`docs/review/10-p4-round3-independent-audit.md`。

## 目标

在 `da5ab96` 上独立回答四件事：① 真实业务链路能不能跑通；② 1k/10k/50k 规模到底什么水平；
③ 60 条评测的指标是不是算对的；④ 排序与拒答该怎么处理（要不要 reranker）。

## 做法（可复现）

| 产物 | 用途 |
|---|---|
| `tools/perf/java/R74Bench.java` | 用**生产类**做分项压测：MyBatis 真代理取候选 + 反射调 `bm25`/`cosine` + 生产 `search`，把 SQL/BLOB/BM25/余弦/RRF 拆开 |
| `tools/perf/r74_gen_data.py` | 在 MySQL 内合成 1k/10k/50k 数据（合法 float32，非随机字节，避免 NaN） |
| `tools/eval/recompute_metrics.py` | 独立实现重算 Recall/nDCG/Hit/MRR，**不复用** `kb_eval.py` 的评分函数 |
| `tools/eval/rerank_ab.py` | 用"关掉门控"的那次运行做门控网格与排序策略比较 |
| `tools/audit/p4_flow_audit.py` | 29 项业务链路断言（导入/失败可见性/检索/停用/版本/重建/权限/工单上下文） |
| `tools/audit/shot.js` | Edge + playwright-core 截知识库与工单维修资料界面 |

隔离库：`wxxm_perf_r74`（压测，50k 档 392 MB）、`wxxm_p4_audit`（功能，893 工单）。
共享 `wxxm_test` **零写入**（前后均 893 单 / 383 附件 / 0 知识文档）。

## 关键判断

1. **50k 慢的根因是 MySQL 的 buffer pool，不是架构**。默认 `innodb_buffer_pool_size=128 MB`，
   而 50k 档 `kb_chunk` 是 392 MB：冷态 8.0 s、热态 2.65 s（HTTP 6.4~19 s）。
   把 buffer pool 动态调到 2 GB（`SET GLOBAL`，不重启）后，**同一份数据 738 ms（HTTP 1.05 s）**。
   在此之上还有两个小头：无意义的 `ORDER BY document_id, chunk_no`（+0.8~1.5 s，因为它让
   `LIMIT 2000` 在 filesort 之后才生效）与每次检索都跑的全表 COUNT（0.1~1.0 s）。
   **"该上向量库"的结论不成立——那是用架构解决配置问题。**
2. **2000 候选截断比性能问题更严重**。它按 doc_id 排序取前 2000，
   等于"越晚导入的文档越搜不到"。用针文档做了决定性验证：无过滤 0 命中、加过滤 1 命中。
3. **指标是对的，论证不严谨**。独立复算与报告逐位一致（0.8148/0.7273/0.9074/0.7006），
   但分母是 54 不是 60、失败案例只写了 6 条（实际 15 条）、阈值标定用到了 heldout。
4. **不要在这台机器上做 reranker**。CPU 上 bge-m3 批量 ≈2.5 条/s，Cross-Encoder 重排 top-50
   保守估计 >20 s（推断），与"秒级返回"直接冲突。排序策略的差异在噪声内（B4 tune 最好 / heldout 最差）。
5. **重建的"单飞"是假的**。三并发全 200、互标"上次中断"、同批文档重复重建；
   崩溃残留 `status=1` 后 STALE 选不中，文档永久不可检索。

## 踩坑（现象 → 根因 → 处理）

| 现象 | 根因 | 处理 |
|---|---|---|
| `run-kb-eval.sh` 直接报 argparse 错 | 二轮把 `--min-lexical` 从 `kb_eval.py` 删了，shell 脚本没跟着改 | 记录为 P1-07，未修（审测轮不改代码） |
| 压测 50k 跑到 11 分钟没结束 | 每次都 materialize + filesort 5 万行，工作集 392 MB > buffer pool 128 MB，无热缓存收益 | 降到 8 次采样；另用 mysql 客户端做单次对照（6.4 s）确认不是夹具问题 |
| `curl -F file=@x.md` 被 400 拒 | curl 对 .md 发 `application/octet-stream`，服务端严格比对 MIME | 显式 `;type=text/markdown`；并把"octet-stream 被拒"登记为 P2-17 |
| 前端 `vite preview` 的 `/` 首次 000 | 启动竞态 | 重试即可，非缺陷 |
| `node shot.js` 找不到 playwright-core | 模块在 `frontend/node_modules` | `NODE_PATH=D:/wxxm/frontend/node_modules` |
| Python urllib 访问 127.0.0.1 得到 502 | 本机 `http_proxy` 生效 | 全局 `ProxyHandler({})`，curl 加 `--noproxy '*'` |

## 验证

- 单测 243/243 复跑通过；jar 与 HEAD 主源码一致。
- 复算四指标与报告零差异；模拟门控在 0.55/0.18 处与生产实测 3/6 吻合（说明模拟口径可信）。
- 三页 PDF 实测：跨页合并块 `pageNo=None`，同页切分块 `pageNo=1` → 页码缺陷坐实。
- 50k 在两组 buffer pool（128 MB / 2 GB）下各测一遍，才看清 6.4 s → 1.05 s 的差别全在配置。
- 截图 5 张，界面上"已索引 + 0 片段""两条同章节重复结果""模型：未知"均可见。

## 可复用结论

- **压测夹具的写法**：用 MyBatis 真代理 + 反射调私有方法，可以做到"不改一行生产代码也能分项计时"，
  比"打个 HTTP 就宣布性能"能定位得多。以后新增检索通道可复用 `R74Bench` 的骨架。
- **针文档法**：验证"截断/过滤是否吃掉某条数据"时，插入一条唯一词文档并对比"加过滤/不加过滤"，
  能一次性排除"门控误杀""分块失败"等竞争解释。比读代码更有说服力。
- **门控评估必须同时报拒答与误拒**，只报拒答率会诱导把阈值一路上调直到全拒。
