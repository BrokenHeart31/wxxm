#!/usr/bin/env python3
"""独立复算 T-P404 检索指标（P4 第三轮审测；不改动标注与既有报告）。

设计原则：
  1. **不复用 kb_eval.py 的评分函数**，用独立实现重算，以便发现口径漂移；
  2. 只读 `docs/test/eval/*.json` 里已存档的 top-k 列表 + `docs/eval/kb-queries.json` 的标注；
     不重新调用 API（复算的是"报告里那份数据"是否算对）；
  3. 同时给出多种口径（macro/micro、是否把无答案计入分母、strict/loose 章节匹配），
     让口径差异显式可见，而不是选一个好看的。

用法：
    python tools/eval/recompute_metrics.py \
        --report docs/test/eval/kb-eval-bge-m3.json \
        --queries docs/eval/kb-queries.json \
        --corpus docs/eval/kb-corpus/manifest.json \
        --out docs/test/eval/recompute-bge-m3.json
"""

import argparse
import json
import math
import os
import sys
from collections import defaultdict

GRADE_MIN_RELEVANT = 2  # Recall / Hit / MRR 的"相关"门槛（与标注说明一致：3 直接答案 / 2 相关补充 / 1 弱相关）


# ---------------------------------------------------------------- 数据装载

def load_json(path):
    with open(path, encoding="utf-8") as handle:
        return json.load(handle)


def title_map(manifest):
    return {d["key"]: d["title"] for d in manifest["documents"]}


def normalize(text):
    return (text or "").replace("\u3000", " ").strip()


# ---------------------------------------------------------------- 打分

def grade_of(hit, gold_entries, strict_section=False):
    """独立实现：按 (文档标题, 章节) 判定该命中片段的标注等级。

    hit 里的章节信息是 `sectionPath`（形如「文档标题 > 第3章 > 3.2 屏幕」）。
    loose  = 标注章节是 sectionPath 的子串（与既有脚本口径一致）
    strict = 标注章节与 sectionPath 的某一「层」完全相等（更保守，用于检验子串匹配是否虚高）
    """
    section = normalize((hit.get("section") or ""))
    layers = [normalize(p) for p in section.split(">")]
    best = 0
    for entry in gold_entries:
        target = normalize(entry["section"])
        if not target:
            continue
        if strict_section:
            ok = any(layer == target for layer in layers)
        else:
            ok = target in section
        if ok:
            best = max(best, entry["grade"])
    return best


def dcg(grades):
    return sum((2 ** g - 1) / math.log2(i + 2) for i, g in enumerate(grades))


def evaluate_query(query, hits, gold_by_doc, k_recall=5, k_ndcg=10, strict_section=False):
    gold_all = query["gold"]
    gold_rel = [g for g in gold_all if g["grade"] >= GRADE_MIN_RELEVANT]

    grades = []
    for hit in hits[:k_ndcg]:
        entries = gold_by_doc.get(hit.get("title")) or []
        grades.append(grade_of(hit, entries, strict_section))
    while len(grades) < k_ndcg:
        grades.append(0)

    # Recall@k：前 k 条覆盖了哪些"应命中的章节"（以 (doc, section) 去重）
    covered = set()
    for hit in hits[:k_recall]:
        entries = gold_by_doc.get(hit.get("title")) or []
        section = normalize(hit.get("section"))
        for entry in gold_rel:
            if entry["section"] and normalize(entry["section"]) in section:
                covered.add((entry["doc"], entry["section"]))
    recall = len(covered) / len(gold_rel) if gold_rel else None

    ideal = sorted([g["grade"] for g in gold_all if g["grade"] > 0], reverse=True)[:k_ndcg]
    idcg = dcg(ideal)
    ndcg = dcg(grades) / idcg if idcg > 0 else 0.0

    hit5 = 1.0 if any(g >= GRADE_MIN_RELEVANT for g in grades[:k_recall]) else 0.0
    mrr = 0.0
    for index, grade in enumerate(grades[:k_ndcg]):
        if grade >= GRADE_MIN_RELEVANT:
            mrr = 1.0 / (index + 1)
            break

    # 诊断：正确文档是否进过前 10（区分"召回不到"与"排序靠后"）
    first_relevant_rank = None
    for index, grade in enumerate(grades):
        if grade >= GRADE_MIN_RELEVANT:
            first_relevant_rank = index + 1
            break

    return {
        "recall5": recall,
        "ndcg10": ndcg,
        "hit5": hit5,
        "mrr10": mrr,
        "grades": grades,
        "firstRelevantRank": first_relevant_rank,
        "goldRelevant": len(gold_rel),
        "recallAnyRank": 1.0 if first_relevant_rank else 0.0,
    }


# ---------------------------------------------------------------- 聚合

def macro(rows, key):
    values = [r[key] for r in rows if r.get(key) is not None]
    return sum(values) / len(values) if values else None


def micro(rows):
    """池化口径：把每条查询的标注章节合并统计（长查询/多标注查询权重更高）。"""
    covered = sum(r["_covered"] for r in rows)
    total = sum(r["goldRelevant"] for r in rows)
    return covered / total if total else None


def agg(rows):
    return {
        "n": len(rows),
        "recall5": macro(rows, "recall5"),
        "ndcg10": macro(rows, "ndcg10"),
        "hit5": macro(rows, "hit5"),
        "mrr10": macro(rows, "mrr10"),
        "recallAnyRank": macro(rows, "recallAnyRank"),
    }


def r4(value):
    return None if value is None else round(value, 4)


# ---------------------------------------------------------------- 主流程

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--report", required=True)
    parser.add_argument("--queries", default="docs/eval/kb-queries.json")
    parser.add_argument("--corpus", default="docs/eval/kb-corpus/manifest.json")
    parser.add_argument("--out", default="")
    args = parser.parse_args()

    report = load_json(args.report)
    spec = load_json(args.queries)
    titles = title_map(load_json(args.corpus))

    gold_by_id = {q["id"]: q for q in spec["queries"]}
    hits_by_id = {q["id"]: q for q in report["queries"]}

    missing = [qid for qid in gold_by_id if qid not in hits_by_id]
    if missing:
        print("!! 报告缺少查询：%s" % missing, file=sys.stderr)
        return 2

    rows_loose = []
    rows_strict = []
    per_query = []

    for qid, gold in gold_by_id.items():
        stored = hits_by_id[qid]
        hits = stored.get("top") or []
        gold_by_doc = defaultdict(list)
        for entry in gold["gold"]:
            gold_by_doc[titles.get(entry["doc"], entry["doc"])].append(entry)

        row_l = evaluate_query(gold, hits, gold_by_doc, strict_section=False)
        row_s = evaluate_query(gold, hits, gold_by_doc, strict_section=True)

        # 微聚合需要 covered 计数
        gold_rel = [g for g in gold["gold"] if g["grade"] >= GRADE_MIN_RELEVANT]
        covered = 0
        covered_keys = set()
        for hit in hits[:5]:
            entries = gold_by_doc.get(hit.get("title")) or []
            section = normalize(hit.get("section"))
            for entry in gold_rel:
                if entry["section"] and normalize(entry["section"]) in section:
                    covered_keys.add((entry["doc"], entry["section"]))
        covered = len(covered_keys)
        row_l["_covered"] = covered

        row_l.update({"id": qid, "split": gold["split"], "category": gold["category"],
                      "query": gold["query"], "noAnswer": gold.get("noAnswer", False),
                      "matched": stored.get("matched"), "returned": len(hits),
                      "filters": stored.get("filters"),
                      "top3": [{"rank": h.get("rank"), "title": h.get("title"),
                                "section": h.get("section"), "grade": h.get("grade"),
                                "sim": h.get("similarity"), "cov": h.get("coverage")}
                               for h in hits[:3]]})
        row_s.update({"id": qid})
        rows_loose.append(row_l)
        rows_strict.append(row_s)

        per_query.append({
            "id": qid, "split": gold["split"], "category": gold["category"],
            "noAnswer": gold.get("noAnswer", False), "matched": stored.get("matched"),
            "returned": len(hits),
            "goldRelevant": len(gold_rel),
            "covered": covered,
            "recall5": r4(row_l["recall5"]), "ndcg10": r4(row_l["ndcg10"]),
            "ndcg10Strict": r4(row_s["ndcg10"]),
            "hit5": row_l["hit5"], "mrr10": r4(row_l["mrr10"]),
            "firstRelevantRank": row_l["firstRelevantRank"],
            "top3": [{"rank": h.get("rank"), "title": (h.get("title") or "")[:28],
                      "section": (h.get("section") or "")[-24:], "grade": h.get("grade"),
                      "sim": h.get("similarity"), "cov": h.get("coverage")} for h in hits[:3]],
        })

    answerable = [r for r in rows_loose if not r["noAnswer"]]
    noanswer = [r for r in rows_loose if r["noAnswer"]]
    answerable_s = [r for r in rows_strict if any(x["id"] == r["id"] and not x["noAnswer"]
                                                 for x in rows_loose)]

    # ---- 1) 复算 vs 报告
    reported = report["metrics"]
    recomputed_all = agg(answerable)
    comparison = {}
    for key in ("recall5", "ndcg10", "hit5", "mrr10"):
        comparison[key] = {
            "reported": reported["all"].get(key),
            "recomputed": r4(recomputed_all.get(key)),
            "delta": None if recomputed_all.get(key) is None or reported["all"].get(key) is None
                     else round(recomputed_all[key] - reported["all"][key], 4),
        }

    # ---- 2) 口径敏感性
    sensitivity = {
        "macro_answerable_only": {k: r4(v) for k, v in recomputed_all.items() if k != "n"},
        "macro_include_noanswer_as_zero": {
            "recall5": r4(sum(r["recall5"] or 0 for r in rows_loose) / len(rows_loose)),
            "ndcg10": r4(sum(r["ndcg10"] for r in rows_loose) / len(rows_loose)),
            "hit5": r4(sum(r["hit5"] for r in rows_loose) / len(rows_loose)),
            "note": "6 条无答案按 0 计入（会把拒答能力混进排序指标，不建议作为主指标）",
        },
        "micro_pooled_recall5": r4(micro(answerable)),
        "strict_section_match_ndcg10": r4(agg(answerable_s)["ndcg10"]),
    }

    # ---- 3) 分集
    by_split = {}
    for split in ("tune", "heldout"):
        rows = [r for r in answerable if r["split"] == split]
        by_split[split] = {k: r4(v) for k, v in agg(rows).items()}

    # ---- 4) 分类型
    by_cat = {}
    cats = sorted({r["category"] for r in rows_loose})
    for cat in cats:
        rows = [r for r in answerable if r["category"] == cat]
        entry = {k: r4(v) for k, v in agg(rows).items()}
        entry["noAnswerCount"] = sum(1 for r in rows_loose if r["category"] == cat and r["noAnswer"])
        by_cat[cat] = entry

    # ---- 5) 拒答混淆矩阵
    confusion = {
        "noAnswer_total": len(noanswer),
        "noAnswer_refused": sum(1 for r in noanswer if r["returned"] == 0 or not r["matched"]),
        "noAnswer_leaked": sum(1 for r in noanswer if r["returned"] > 0 and r["matched"]),
        "answerable_total": len(answerable),
        "answerable_refused": sum(1 for r in answerable if r["returned"] == 0 or not r["matched"]),
        "answerable_answered": sum(1 for r in answerable if r["returned"] > 0 and r["matched"]),
    }
    confusion["leaked_detail"] = [
        {"id": r["id"], "query": r["query"],
         "top1": (r["top3"][0]["title"] if r["top3"] else None),
         "sim": (r["top3"][0]["sim"] if r["top3"] else None)}
        for r in noanswer if r["returned"] > 0 and r["matched"]
    ]
    confusion["false_refusal_detail"] = [
        {"id": r["id"], "query": r["query"]} for r in answerable if r["returned"] == 0
    ]

    # ---- 6) 失败诊断
    diagnosis = {"totalAnswerable": len(answerable),
                 "fullRecall": sum(1 for r in answerable if (r["recall5"] or 0) == 1.0),
                 "partialRecall": sum(1 for r in answerable if 0 < (r["recall5"] or 0) < 1.0),
                 "zeroRecall": sum(1 for r in answerable if (r["recall5"] or 0) == 0.0),
                 "foundButRankedLow": [], "notFoundAtAll": [], "partialCoverage": []}
    for r in answerable:
        if (r["recall5"] or 0) == 1.0:
            continue
        item = {"id": r["id"], "split": r["split"], "category": r["category"], "query": r["query"],
                "covered": r["_covered"], "goldRelevant": r["goldRelevant"],
                "firstRelevantRank": r["firstRelevantRank"], "ndcg10": r4(r["ndcg10"]),
                "top3": r["top3"]}
        if r["firstRelevantRank"] is None:
            diagnosis["notFoundAtAll"].append(item)
        elif r["firstRelevantRank"] > 3:
            diagnosis["foundButRankedLow"].append(item)
        else:
            diagnosis["partialCoverage"].append(item)

    out = {
        "sourceReport": args.report,
        "reportLabel": report.get("label"),
        "reportModel": report.get("model"),
        "reportIndexStatus": {k: v for k, v in report.get("indexStatus", {}).items()
                              if not isinstance(v, (list, dict))},
        "reportRetrieval": report.get("retrieval"),
        "denominators": {
            "queriesInFile": len(gold_by_id),
            "answerable": len(answerable),
            "noAnswer": len(noanswer),
            "reportClaims": reported["all"].get("queries"),
            "tuneAnswerable": sum(1 for r in answerable if r["split"] == "tune"),
            "heldoutAnswerable": sum(1 for r in answerable if r["split"] == "heldout"),
            "tuneAll": sum(1 for r in rows_loose if r["split"] == "tune"),
            "heldoutAll": sum(1 for r in rows_loose if r["split"] == "heldout"),
        },
        "comparison": comparison,
        "sensitivity": sensitivity,
        "bySplit": by_split,
        "byCategory": by_cat,
        "abstention": confusion,
        "diagnosis": diagnosis,
        "perQuery": per_query,
    }

    text = json.dumps(out, ensure_ascii=False, indent=2)
    if args.out:
        os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
        with open(args.out, "w", encoding="utf-8") as handle:
            handle.write(text + "\n")

    print("== 分母 ==")
    for key, value in out["denominators"].items():
        print("  %-20s %s" % (key, value))
    print("== 复算 vs 报告 ==")
    for key, value in comparison.items():
        print("  %-10s 报告=%s 复算=%s 差=%s" % (key, value["reported"], value["recomputed"],
                                                value["delta"]))
    print("== 口径敏感性 ==")
    for key, value in sensitivity.items():
        print("  %-34s %s" % (key, value))
    print("== 分集 ==")
    for key, value in by_split.items():
        print("  %-8s %s" % (key, value))
    print("== 拒答 ==")
    print("  %s" % {k: v for k, v in confusion.items() if not k.endswith("_detail")})
    print("== 失败诊断 ==")
    print("  满分=%s 部分=%s 全空=%s 找不到=%s 找到但排后=%s 部分覆盖=%s"
          % (diagnosis["fullRecall"], diagnosis["partialRecall"], diagnosis["zeroRecall"],
             len(diagnosis["notFoundAtAll"]), len(diagnosis["foundButRankedLow"]),
             len(diagnosis["partialCoverage"])))
    return 0


if __name__ == "__main__":
    sys.exit(main())
