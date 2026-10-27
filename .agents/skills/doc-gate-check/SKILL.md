---
name: doc-gate-check
description: 提交前对治理与设计文档做机械门禁检查：引用路径是否存在、任务编号是否互相对得上、文件是否超出规模预算、是否出现明文凭据、STATUS/HANDOFF/TODO/DECISIONS 是否互相矛盾。当一轮工作收尾、要提交文档、或怀疑"文档写得很完整但指向的文件不存在"时使用。
agent_created: true
---

# 文档门禁：让"看起来完整"变成"确实可用"

## 触发场景

- 一轮工作收尾，准备 commit
- 交接给下一个 Agent/模型之前
- 发现文档引用了不存在的文件（常见于"先写规范、后补落地"）
- 治理文件越写越长，需要判断是否该归档

## 一键检查脚本

```bash
cd <repo-root>
echo "== 1. 治理文件是否存在 =="
for f in AGENTS.md STATUS.md TODO.md HANDOFF.md DECISIONS.md \
         .workbuddy-ai/memory/INDEX.md; do
  [ -f "$f" ] && echo "OK   $f ($(wc -l < "$f") 行)" || echo "MISS $f"
done

echo "== 2. 规模预算 =="
check(){ n=$(wc -l < "$1" 2>/dev/null || echo 0); [ "$n" -le "$2" ] \
  && echo "OK   $1=$n/$2" || echo "OVER $1=$n/$2"; }
check AGENTS.md 400; check STATUS.md 150; check TODO.md 250
check HANDOFF.md 150; check DECISIONS.md 300; check .workbuddy-ai/memory/INDEX.md 120

echo "== 3. 引用路径是否存在（反引号内的仓库相对路径）=="
grep -rhoE '`(docs|scripts|db|backend|frontend|\.agents|\.workbuddy-ai)/[^`]+`' \
  --include='*.md' . | tr -d '`' | sort -u | while read -r p; do
  [ -e "$p" ] || echo "DANGLING $p"
done

echo "== 4. 任务编号一致性 =="
grep -oE 'T-P[0-9]{3}' TODO.md | sort -u > /tmp/todo_ids
grep -rhoE 'T-P[0-9]{3}' --include='*.md' . | sort -u > /tmp/all_ids
comm -13 /tmp/todo_ids /tmp/all_ids | sed 's/^/NOT_IN_TODO /'

echo "== 5. 敏感信息 =="
grep -rniE '(password|passwd|secret|api[_-]?key|token)\s*[:=]\s*[^ <]{6,}' \
  --include='*.md' --include='*.yml' --include='*.sql' \
  --exclude-dir=_reference --exclude-dir=node_modules . || echo "OK 未发现明文凭据"
```

> 仓库若有 `scripts/preflight.sh`，先跑它，再用上面的 3/4/5 补位（preflight 不检查悬空链接与编号）。

## 人工判断项（脚本查不出）

| 检查 | 判据 |
|---|---|
| 同一事实是否两处写法不同 | 搜关键数字（测试数、表数、端口），看是否一致 |
| STATUS 是否混入历史流水 | 出现"上一轮/昨日/追加"等叙事 → 该进 journal |
| HANDOFF 是否堆叠多份 | 出现第 2 个 `## <日期>` 大节 → 归档旧的 |
| DECISIONS 是否有被取代但未标记 | 同一主题出现两条相反结论且都写"已定" → 给 `Superseded` |
| TODO 是否只有任务名没有验收 | 缺"依赖/涉及文件/验收标准" → 不得开工 |
| 结论是否都带证据前缀 | 出现"已验证""确认"但无命令 → 降级为【推断】 |

## 提交前最后三步

```bash
git status --short          # 每个文件都能解释；无意外文件
git diff --stat             # 确认没有误改别人的文件
git log --oneline -1        # 记下提交号，写进 STATUS/HANDOFF
```

## 反例（真实踩过）

- `AGENTS.md` 引用了 `STATUS.md`/`docs/design/04-knowledge-assistant-plan.md` 等 10+ 个文件，**全都不存在**——下一个人会以为体系已就绪，实际无从读起。
- `02-frontend-audit.md` 指向 `03-ai-rag-audit.md`，真实文件是 `04-...`——链接错误比缺失更隐蔽。
- `STATUS.md` 顶部写"261 项通过"、底部写"113 项通过"——两个数字都来自不同时间的快照。

> 门禁的价值不在于"检查通过"，而在于**把"以为完成了"变成"能证明完成了"**。
