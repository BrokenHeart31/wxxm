#!/usr/bin/env python3
"""R76：排序策略与拒答门控的离线比较（P4 第三轮审测）。

数据来源：`docs/test/eval/kb-eval-bge-m3-open.json`——一次 **关掉门控**（minSimilarity=0）
的完整运行，因此每条查询都留下了 RRF 排序后的前 10 条及其
`similarity / lexical / coverage / grade`。有了它，就能在不改代码的前提下回答两个问题：

  1. **门控**：把阈值从 (0.55, 0.18) 挪到别处，拒答与误拒如何此消彼长；
  2. **排序**：同一批候选换个融合方式，nDCG 会不会变好。

三条必须写进结论的限制（不写就是误导）：
  · 只能在**已经召回的 top-10 内部**重排，无法把第 11 名提上来——所以它量化的是"排序头部的
    空间"，不是"召回的空间"；
  · 无答案问题只有 6 条（tune 3 / heldout 3），任何比例的置信区间都极宽，**不能**当作
    真实拒答率；
  · 没有真实 Cross-Encoder，本脚本**不评估** reranker 模型本身，只给出它的成本门槛。

用法：
    python tools/eval/rerank_ab.py --report docs/test/eval/kb-eval-bge-m3-open.json \
        --queries docs/eval/kb-queries.json --out docs/test/eval/r76-ab.json
"""

import argparse
import json
import math
import os

SIM_GRID = [0.40, 0.45, 0.50, 0.55, 0.60, 0.65, 0.70]
COV_GRID = [0.10, 0.15, 0.18, 0.25, 0.30]


def load(path):
    with open(path, encoding="utf-8") as handle:
        return json.load(handle)


def dcg(grades):
    return sum((2 ** g - 1) / math.log2(i + 2) for i, g in enumerate(grades))


def metrics(hits, ideal):
    grades = [h["grade"] for h in hits[:10]]
    while len(grades) < 10:
        grades.append(0)
    idcg = dcg(ideal)
    ndcg = dcg(grades) / idcg if idcg > 0 else 0.0
    mrr = 0.0
    for index, grade in enumerate(grades):
        if grade >= 2:
            mrr = 1.0 / (index + 1)
            break
    hit5 = 1.0 if any(g >= 2 for g in grades[:5]) else 0.0
    return ndcg, mrr, hit5


def ideal_grades(query):
    return sorted([g["grade"] for g in query["gold"] if g["grade"] > 0], reverse=True)[:10]


def rerank(hits, strategy):
    if strategy == "rrf":
        return list(hits)
    if strategy == "similarity":
        return sorted(hits, key=lambda h: -(h["similarity"] or 0))
    if strategy == "lexical":
        return sorted(hits, key=lambda h: -(h["lexical"] or 0))
    if strategy == "coverage":
        return sorted(hits, key=lambda h: (-(h["coverage"] or 0), -(h["similarity"] or 0)))
    if strategy.startswith("weighted"):
        weight = float(strategy.split(":")[1])
        return sorted(hits, key=lambda h: -(weight * (h["similarity"] or 0)
                                            + (1 - weight) * (h["lexical"] or 0)))
    raise ValueError(strategy)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--report", required=True)
    parser.add_argument("--queries", default="docs/eval/kb-queries.json")
    parser.add_argument("--out", required=True)
    args = parser.parse_args()

    report = load(args.report)
    spec = load(args.queries)
    gold = {q["id"]: q for q in spec["queries"]}
    rows = report["queries"]

    # ---------------- 1) 排序策略比较
    strategies = ["rrf", "similarity", "lexical", "coverage", "weighted:0.7", "weighted:0.5"]
    ranking = {}
    for name in strategies:
        per_split = {"tune": [], "heldout": []}
        for row in rows:
            query = gold[row["id"]]
            if query.get("noAnswer"):
                continue
            hits = rerank(row["top"], name)
            ndcg, mrr, hit5 = metrics(hits, ideal_grades(query))
            per_split[row["split"]].append((ndcg, mrr, hit5))
        ranking[name] = {}
        for split, values in per_split.items():
            if values:
                ranking[name][split] = {
                    "n": len(values),
                    "ndcg10": round(sum(v[0] for v in values) / len(values), 4),
                    "mrr10": round(sum(v[1] for v in values) / len(values), 4),
                    "hit5": round(sum(v[2] for v in values) / len(values), 4),
                }

    # ---------------- 2) 门控网格（拒答 vs 误拒）
    grid = []
    for sim_t in SIM_GRID:
        for cov_t in COV_GRID:
            kept_answer = {"tune": [], "heldout": []}
            refused_answer = {"tune": 0, "heldout": 0}
            refused_noanswer = {"tune": 0, "heldout": 0}
            total_noanswer = {"tune": 0, "heldout": 0}
            ndcg = {"tune": [], "heldout": []}
            for row in rows:
                query = gold[row["id"]]
                split = row["split"]
                kept = [h for h in row["top"]
                        if (h["similarity"] or 0) >= sim_t or (h["coverage"] or 0) >= cov_t]
                if query.get("noAnswer"):
                    total_noanswer[split] += 1
                    if not kept:
                        refused_noanswer[split] += 1
                    continue
                if not kept:
                    refused_answer[split] += 1
                    kept_answer[split].append(0.0)
                else:
                    kept_answer[split].append(1.0)
                    ndcg[split].append(metrics(kept, ideal_grades(query))[0])
            grid.append({
                "minSimilarity": sim_t, "minCoverage": cov_t,
                "refusedNoAnswer": refused_noanswer, "noAnswerTotal": total_noanswer,
                "falseRefusal": refused_answer,
                "answeredRecallProxy": {k: (round(sum(v) / len(v), 4) if v else None)
                                        for k, v in kept_answer.items()},
                "ndcg10WhenAnswered": {k: (round(sum(v) / len(v), 4) if v else None)
                                       for k, v in ndcg.items()},
            })

    # ---------------- 3) 汇总
    out = {
        "sourceReport": args.report,
        "note": "top-10 内部重排；无答案样本仅 6 条，比例不可外推为真实拒答率",
        "ranking": ranking,
        "gateGrid": grid,
        "baseline": next(g for g in grid if g["minSimilarity"] == 0.55 and g["minCoverage"] == 0.18)
        if any(g["minSimilarity"] == 0.55 and g["minCoverage"] == 0.18 for g in grid) else None,
    }
    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as handle:
        json.dump(out, handle, ensure_ascii=False, indent=2)
        handle.write("\n")

    print("== 排序策略（仅在 top-10 内重排）==")
    print("  %-14s %-10s %-10s %-10s %-10s" % ("strategy", "split", "nDCG@10", "MRR@10", "Hit@5"))
    for name, splits in ranking.items():
        for split, value in splits.items():
            print("  %-14s %-10s %-10s %-10s %-10s"
                  % (name, split, value["ndcg10"], value["mrr10"], value["hit5"]))
    print("== 门控网格（拒答 / 误拒）==")
    print("  %-6s %-6s %-14s %-12s %-10s" % ("sim", "cov", "拒答(无答案)", "误拒(有答案)", "nDCG@10"))
    for g in grid:
        print("  %-6s %-6s %-14s %-12s %-10s"
              % (g["minSimilarity"], g["minCoverage"],
                 "%d/%d" % (g["refusedNoAnswer"]["tune"] + g["refusedNoAnswer"]["heldout"],
                            g["noAnswerTotal"]["tune"] + g["noAnswerTotal"]["heldout"]),
                 "%d+%d" % (g["falseRefusal"]["tune"], g["falseRefusal"]["heldout"]),
                 g["ndcg10WhenAnswered"]["tune"]))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
