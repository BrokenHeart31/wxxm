# 34 · MySQL 容量与检索部署基线（P4 四轮）

> 依据：`docs/review/10-p4-round3-independent-audit.md` §C、`ADR-0072`
> 结论一句话：**5 万片段的检索能不能用，第一决定因素是 `innodb_buffer_pool_size`，不是"要不要上向量数据库"。**

---

## 1. 为什么单独立这份基线

三轮审测用同一份代码、同一份数据测出两个完全不同的结论：

| 条件 | 50k 检索 P50 | 说明 |
|---|---|---|
| 默认 `innodb_buffer_pool_size = 128 MB` | 2.04 s（P95 3.07 s） | 工作集 398 MB，热点页反复换入换出 |
| 调到 2 GB（`SET GLOBAL`，不重启） | **1.49 s（P95 1.69 s）** | 工作集全部驻留 |

差别只在一行配置。如果部署时没人写这一行，"知识库慢"会被误判成"架构不行"，进而引入一整套向量数据库——
这是典型的**用架构解决配置问题**。

## 2. 容量公式

```text
innodb_buffer_pool_size = clamp(1.5 × 知识库表体积, 512 MB, 机器内存 × 0.6)
知识库表体积 = kb_chunk.data_length + kb_chunk.index_length + kb_document 同项之和
```

实测参考（1024 维 float32，正文约 600 汉字/块）：

| 片段数 | `kb_chunk` 体积 | 推荐缓冲池 |
|---|---|---|
| 1,000 | 约 8 MB | 512 MB（下限） |
| 10,000 | 约 80 MB | 512 MB |
| 50,000 | **398 MB** | **1 GB 起，实测取 2 GB** |
| 200,000 | 约 1.6 GB | 4 GB（并开始评估 ANN） |

`db/scripts/check-db-capacity.sh <schema>` 直接把这个公式做成断言（PASS/WARN/FAIL + 建议值）。

## 3. 配置落点

| 产物 | 用途 |
|---|---|
| `db/mysql/my.ini.example` | 可复制的配置模板（缓冲池/临时表/慢查询），**不写死 2 GB**，附公式 |
| `db/scripts/check-db-capacity.sh` | 部署后核对：缓冲池 vs 工作集，退出码 0/1/2 |
| 本文 §2 | 容量规划依据 |

**纪律**：应用**不得**在启动时 `SET GLOBAL` 改 MySQL 参数——那是 DBA 的权限边界，且无法审计。
应用只读 `@@innodb_buffer_pool_size` 用于说明性日志（不做自动调优）。

## 4. 检索侧的性能结构（改版后）

50k / 2 GB / 热缓存下的一次检索（P50 1.49 s）大致构成：

| 环节 | 量级 | 性质 |
|---|---|---|
| 扫描 5 万块（正文 + 向量） | ~1.1 s | **固有成本**：精确检索要读 50k × 4 KB ≈ 205 MB |
| BM25（零分配词元键） | ~0.2 s | 已从"每次分配 190 MiB"降到可忽略的 GC 压力 |
| 余弦（直接读 BLOB，不 decode 成 float[]） | ~0.05 s | 只占 2~3%，**不值得优化** |
| 查询向量化（bge-m3，CPU） | ~0.15 s | 固定成本 |

**边际结论**：想再快只能减少"要读的向量字节数"（半精度存储 / 量化预筛 / ANN 索引），
调余弦实现或换 512 维模型收益都很小。

## 5. 何时才需要 ANN（升级触发条件）

同时满足两条才考虑，否则不引入：

1. 可检索片段 **> 10 万**（此时 205 MB → 400 MB+，单次检索 > 3 s）；
2. 或 P95 已经无法通过"加大缓冲池"改善（即工作集远超内存）。

到那一步再评估 HNSW/IVF（另立 ADR），并保留现在的 SQL 通道作为"精确回退"。

## 6. 复现命令

```bash
# 1) 容量核对
bash db/scripts/check-db-capacity.sh wxxm_test

# 2) 观察缓冲池是否生效（重启后也要看）
mysql -e "SELECT @@innodb_buffer_pool_size/1024/1024 AS mb"

# 3) 压测（隔离 schema，见 tools/perf/README 与 docs/test/perf/r74/summary.json）
python tools/perf/r74_gen_data.py --docs 1000 --chunks-per-doc 50 --out _logs/r74/seed-50k.sql
```
