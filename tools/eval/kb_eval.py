#!/usr/bin/env python3
"""知识库检索评测（T-P404）。

只用标准库，直连真实 HTTP API——**不绕过**鉴权、导入、扫描、分块、向量化、检索任何一环。
评测要能证明"系统跑起来是什么样"，而不是"离线算了一遍余弦"。

用法（由 tools/eval/run-kb-eval.sh 调用，也可单独跑）：

    python tools/eval/kb_eval.py --base-url http://127.0.0.1:18080 \
        --user admin --password *** --mode both --out docs/test/eval/xxx.json

指标：
  * Recall@5      ：标注为相关（grade>=2）的章节里，有多少被前 5 条覆盖
  * nDCG@10       ：按标注等级计算增益，考虑排序位置
  * Hit@5 / P@5 / MRR@10 ：辅助指标
  * 无答案拒答率   ：无关问题返回 matched=false 的比例

标签来自 docs/eval/kb-queries.json（人工标注的"文档 + 章节"），
**不读取检索结果生成标签**——否则指标只会证明"检索和它自己一致"。
"""

import argparse
import json
import math
import mimetypes
import os
import sys
import time
import urllib.error
import urllib.request
import uuid

ENVELOPE_OK = 0


class ApiError(RuntimeError):
    def __init__(self, status, code, msg):
        super().__init__("HTTP %s code=%s msg=%s" % (status, code, msg))
        self.status = status
        self.code = code
        self.msg = msg


def request_json(method, url, token=None, payload=None, timeout=180):
    data = None
    headers = {}
    if payload is not None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = "Bearer " + token
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            body = resp.read().decode("utf-8")
            status = resp.status
    except urllib.error.HTTPError as ex:
        body = ex.read().decode("utf-8", "replace")
        status = ex.code
    try:
        envelope = json.loads(body) if body else {}
    except json.JSONDecodeError:
        raise ApiError(status, -1, "响应不是 JSON：" + body[:120])
    if status >= 400 or envelope.get("code") != ENVELOPE_OK:
        raise ApiError(status, envelope.get("code"), envelope.get("msg"))
    return envelope.get("data")


def request_multipart(url, token, fields, file_field, file_path, timeout=600):
    boundary = "----wxxmkb" + uuid.uuid4().hex
    chunks = []
    for key, value in fields.items():
        if value is None:
            continue
        chunks.append(("--%s\r\n" % boundary).encode())
        chunks.append(('Content-Disposition: form-data; name="%s"\r\n\r\n' % key).encode())
        chunks.append(str(value).encode("utf-8"))
        chunks.append(b"\r\n")
    name = os.path.basename(file_path)
    ctype = mimetypes.guess_type(name)[0] or "application/octet-stream"
    chunks.append(("--%s\r\n" % boundary).encode())
    chunks.append(('Content-Disposition: form-data; name="%s"; filename="%s"\r\n'
                   % (file_field, name)).encode())
    chunks.append(("Content-Type: %s\r\n\r\n" % ctype).encode())
    with open(file_path, "rb") as handle:
        chunks.append(handle.read())
    chunks.append(("\r\n--%s--\r\n" % boundary).encode())
    body = b"".join(chunks)

    req = urllib.request.Request(url, data=body, method="POST", headers={
        "Content-Type": "multipart/form-data; boundary=" + boundary,
        "Authorization": "Bearer " + token,
        "Content-Length": str(len(body)),
    })
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            text = resp.read().decode("utf-8")
            status = resp.status
    except urllib.error.HTTPError as ex:
        text = ex.read().decode("utf-8", "replace")
        status = ex.code
    try:
        envelope = json.loads(text) if text else {}
    except json.JSONDecodeError:
        raise ApiError(status, -1, "响应不是 JSON：" + text[:120])
    if status >= 400 or envelope.get("code") != ENVELOPE_OK:
        raise ApiError(status, envelope.get("code"), envelope.get("msg"))
    return envelope.get("data")


# ------------------------------------------------------------------ 语料导入

def load_manifest(corpus_dir):
    with open(os.path.join(corpus_dir, "manifest.json"), encoding="utf-8") as handle:
        return json.load(handle)


def import_corpus(base_url, token, corpus_dir, manifest, verbose=True):
    results = []
    for document in manifest["documents"]:
        path = os.path.join(corpus_dir, document["file"])
        fields = {
            "title": document["title"],
            "docType": document["docType"],
            "source": document["source"],
            "docVersion": document["docVersion"],
            "brand": document.get("brand"),
            "deviceModel": document.get("deviceModel"),
            "desensitized": "true",
        }
        started = time.time()
        try:
            data = request_multipart(base_url + "/api/knowledge/documents", token, fields, "file", path)
            elapsed = int((time.time() - started) * 1000)
            results.append({"key": document["key"], "status": "imported",
                            "documentId": data["documentId"], "docStatus": data["status"],
                            "chunks": data["chunkCount"], "elapsedMs": elapsed,
                            "parseError": data.get("parseError")})
            if verbose:
                print("  + %-28s status=%s chunks=%s %dms" % (document["key"], data["status"],
                                                              data["chunkCount"], elapsed))
        except ApiError as ex:
            # 4601 = 同内容同版本已存在（重复导入是幂等的，不算失败）
            if ex.code == 4601 or ex.status == 409:
                results.append({"key": document["key"], "status": "skipped", "reason": "duplicate"})
                if verbose:
                    print("  = %-28s 已存在（跳过）" % document["key"])
            else:
                results.append({"key": document["key"], "status": "failed",
                                "reason": "%s/%s" % (ex.status, ex.msg)})
                if verbose:
                    print("  ! %-28s 失败：%s %s" % (document["key"], ex.status, ex.msg))
    return results


# ------------------------------------------------------------------ 指标

def hit_grade(hit, gold_by_title):
    """返回该命中对应的标注等级（0 = 不相关）。按"文档标题 + 章节"匹配。"""
    candidates = gold_by_title.get(hit.get("title"))
    if not candidates:
        return 0
    section = (hit.get("sectionPath") or "") + " " + (hit.get("heading") or "")
    best = 0
    for entry in candidates:
        if entry["section"] and entry["section"] in section:
            best = max(best, entry["grade"])
    return best


def dcg(grades):
    total = 0.0
    for index, grade in enumerate(grades):
        total += (2 ** grade - 1) / math.log2(index + 2)
    return total


def score_query(entry, hits, k_recall=5, k_ndcg=10):
    gold = [g for g in entry["gold"] if g["grade"] >= 2]
    gold_all = [g for g in entry["gold"]]
    grades = [0] * k_ndcg
    for index, hit in enumerate(hits[:k_ndcg]):
        grades[index] = hit_grade(hit, entry["_gold_by_title"])

    if entry["noAnswer"]:
        return {"noAnswer": True, "refused": len(hits) == 0 or not entry["_matched"]}

    # Recall@5：前 5 条覆盖了哪些"应命中的章节"（按章节去重）
    covered = set()
    for hit in hits[:k_recall]:
        candidates = entry["_gold_by_title"].get(hit.get("title")) or []
        section = (hit.get("sectionPath") or "") + " " + (hit.get("heading") or "")
        for gold_entry in gold:
            if gold_entry["section"] in section and hit.get("title") == gold_entry["_title"]:
                covered.add((gold_entry["doc"], gold_entry["section"]))
    recall = (len(covered) / len(gold)) if gold else 0.0

    ideal = sorted([g["grade"] for g in gold_all if g["grade"] > 0], reverse=True)[:k_ndcg]
    ndcg = (dcg(grades) / dcg(ideal)) if ideal and dcg(ideal) > 0 else 0.0

    hit5 = 1.0 if any(g >= 2 for g in grades[:k_recall]) else 0.0
    precision5 = sum(1 for g in grades[:k_recall] if g >= 2) / float(k_recall)
    mrr = 0.0
    for index, grade in enumerate(grades):
        if grade >= 2:
            mrr = 1.0 / (index + 1)
            break
    return {"noAnswer": False, "recall5": recall, "ndcg10": ndcg, "hit5": hit5,
            "precision5": precision5, "mrr10": mrr,
            "goldRelevant": len(gold), "covered": len(covered)}


def sha256_of(path):
    """文件指纹：标注集改没改、语料换没换，报告自己说得清。"""
    import hashlib
    try:
        with open(path, "rb") as handle:
            return hashlib.sha256(handle.read()).hexdigest()
    except OSError:
        return None


def denominators(rows):
    """把"分母"写成显式字段——0.8148 是 54 条的均值，不是 60 条。"""
    def split_of(name):
        subset = [r for r in rows if r["split"] == name]
        return {"total": len(subset),
                "answerable": sum(1 for r in subset if not r["noAnswer"]),
                "noAnswer": sum(1 for r in subset if r["noAnswer"])}
    return {"total": len(rows),
            "answerable": sum(1 for r in rows if not r["noAnswer"]),
            "noAnswer": sum(1 for r in rows if r["noAnswer"]),
            "tune": split_of("tune"), "heldout": split_of("heldout")}


def micro_metrics(rows):
    """池化口径：把所有可回答问题的标注章节合并后统计 Recall（长标注查询权重更高）。"""
    answerable = [r for r in rows if not r["noAnswer"] and r.get("recall5") is not None]
    gold = sum(r.get("goldRelevant") or 0 for r in answerable)
    covered = sum(r.get("covered") or 0 for r in answerable)
    return {"recall5": round(covered / gold, 4) if gold else None,
            "goldSections": gold, "coveredSections": covered,
            "note": "micro 与 macro 的差异来自每条查询的标注章节数不同"}


def summarize(rows):
    if not rows:
        return {}
    answered = [r for r in rows if not r["noAnswer"]]
    refused = [r for r in rows if r["noAnswer"]]
    out = {"queries": len(rows), "answerable": len(answered)}
    if answered:
        for key in ("recall5", "ndcg10", "hit5", "precision5", "mrr10"):
            out[key] = round(sum(r[key] for r in answered) / len(answered), 4)
    if refused:
        out["refusalRate"] = round(sum(1 for r in refused if r["refused"]) / len(refused), 4)
        out["refused"] = sum(1 for r in refused if r["refused"])
        out["noAnswerQueries"] = len(refused)
    return out


# ------------------------------------------------------------------ 主流程

def main():
    parser = argparse.ArgumentParser(
        formatter_class=argparse.RawDescriptionHelpFormatter,
        description="知识库检索评测（T-P404）：只读标注集，直连真实 HTTP API",
        epilog="""指标口径：
  Recall@5 / nDCG@10 / Hit@5 / MRR@10 的分母是"可回答问题数"（60 条中有 6 条无答案，故为 54）。
  拒答率的分母是"无答案问题数"（6）。报告里的 metrics.denominators 会显式列出这些数字。
  例：
    python tools/eval/kb_eval.py --base-url http://127.0.0.1:18080 --user admin \
        --password *** --mode eval --label bge-m3 --out docs/test/eval/x.json""")
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--user", required=True)
    parser.add_argument("--password", required=True)
    parser.add_argument("--corpus-dir", default="docs/eval/kb-corpus")
    parser.add_argument("--queries", default="docs/eval/kb-queries.json",
                        help="人工标注文件（只读；脚本绝不修改它）")
    parser.add_argument("--out", required=True)
    parser.add_argument("--mode", choices=["import", "eval", "both"], default="both",
                        help="import=只导入语料；eval=只评测（需已导入）；both=导入后评测")
    parser.add_argument("--split", choices=["all", "tune", "heldout"], default="all",
                        help="只评测某个子集（默认全部；报告始终给出两个子集的分母）")
    parser.add_argument("--top-k", type=int, default=10, help="每条查询取多少条（1~20）")
    parser.add_argument("--label", default="", help="本次运行标签（如 bge-m3 / hashing）")
    parser.add_argument("--expect-min-similarity", type=float, default=None,
                        help="断言服务端 minSimilarity 等于该值（不一致时报告里标 mismatch）")
    parser.add_argument("--expect-min-coverage", type=float, default=None,
                        help="断言服务端 minCoverage 等于该值")
    args = parser.parse_args()

    if not 1 <= args.top_k <= 20:
        parser.error("--top-k 必须在 1~20 之间（服务端 maxTopK=20），当前 %s" % args.top_k)

    base = args.base_url.rstrip("/")
    started_at = time.strftime("%Y-%m-%dT%H:%M:%S")

    login = request_json("POST", base + "/api/auth/login",
                         payload={"username": args.user, "password": args.password})
    token = login["accessToken"]
    print("登录成功：user=%s" % args.user)

    manifest = load_manifest(args.corpus_dir)
    title_by_key = {d["key"]: d["title"] for d in manifest["documents"]}

    import_results = []
    if args.mode in ("import", "both"):
        print("== 导入语料（%d 篇）==" % len(manifest["documents"]))
        import_results = import_corpus(base, token, args.corpus_dir, manifest)

    index_status = request_json("GET", base + "/api/knowledge/index-status", token=token)
    effective = index_status.get("retrieval") or {}
    mismatch = []
    if args.expect_min_similarity is not None and effective.get("minSimilarity") is not None \
            and abs(effective["minSimilarity"] - args.expect_min_similarity) > 1e-9:
        mismatch.append("minSimilarity 期望 %s 实际 %s"
                        % (args.expect_min_similarity, effective["minSimilarity"]))
    if args.expect_min_coverage is not None and effective.get("minCoverage") is not None \
            and abs(effective["minCoverage"] - args.expect_min_coverage) > 1e-9:
        mismatch.append("minCoverage 期望 %s 实际 %s"
                        % (args.expect_min_coverage, effective["minCoverage"]))
    if mismatch:
        print("  [WARN] 服务端检索参数与期望不一致：%s（报告里会记录 effective 值）" % "; ".join(mismatch))
    print("索引状态：model=%s dim=%s semantic=%s docs=%s indexed=%s stale=%s chunks=%s"
          % (index_status.get("modelId"), index_status.get("dimension"), index_status.get("semantic"),
             index_status.get("totalDocs"), index_status.get("indexedDocs"), index_status.get("staleDocs"),
             index_status.get("searchableChunks")))

    rows = []
    details = []
    if args.mode in ("eval", "both"):
        with open(args.queries, encoding="utf-8") as handle:
            spec = json.load(handle)
        queries = [q for q in spec["queries"] if args.split == "all" or q["split"] == args.split]
        print("== 检索评测（%d 条，split=%s）==" % (len(queries), args.split))
        for entry in queries:
            entry["_gold_by_title"] = {}
            for gold in entry["gold"]:
                gold["_title"] = title_by_key.get(gold["doc"], gold["doc"])
                entry["_gold_by_title"].setdefault(gold["_title"], []).append(gold)
            filters = entry.get("filters") or {}
            payload = {"query": entry["query"], "topK": args.top_k}
            if filters.get("brand"):
                payload["brand"] = filters["brand"]
            if filters.get("deviceModel"):
                payload["deviceModel"] = filters["deviceModel"]
            if filters.get("docTypes"):
                payload["docTypes"] = filters["docTypes"]
            started = time.time()
            data = request_json("POST", base + "/api/knowledge/search", token=token, payload=payload)
            latency = int((time.time() - started) * 1000)
            entry["_matched"] = data.get("matched")
            hits = data.get("hits") or []
            scored = score_query(entry, hits)
            scored.update({"id": entry["id"], "split": entry["split"], "category": entry["category"],
                           "query": entry["query"], "matched": data.get("matched"),
                           "latencyMs": latency, "hits": len(hits)})
            rows.append(scored)
            details.append({
                "id": entry["id"], "split": entry["split"], "category": entry["category"],
                "query": entry["query"], "filters": filters, "matched": data.get("matched"),
                "latencyMs": latency,
                "scores": {k: v for k, v in scored.items()
                           if k in ("recall5", "ndcg10", "hit5", "precision5", "mrr10", "refused")},
                "top": [{"rank": i + 1, "title": h.get("title"), "section": h.get("sectionPath"),
                         "grade": hit_grade(h, entry["_gold_by_title"]),
                         "similarity": h.get("similarity"), "lexical": h.get("lexicalScore"),
                         "coverage": h.get("lexicalCoverage")}
                        for i, h in enumerate(hits[:args.top_k])],
            })
            flag = "" if (scored.get("recall5", 1) == 1.0 or scored.get("refused")) else "  <-- 未覆盖全部标注"
            print("  %s %-9s recall@5=%.2f ndcg@10=%.2f %4dms%s"
                  % (entry["id"], entry["category"], scored.get("recall5", 0.0),
                     scored.get("ndcg10", 0.0), latency, flag))

    by_split = {s: summarize([r for r in rows if r["split"] == s]) for s in ("tune", "heldout")}
    by_category = {}
    for row in rows:
        by_category.setdefault(row["category"], []).append(row)
    by_category = {k: summarize(v) for k, v in sorted(by_category.items())}

    failures = [d for d in details
                if (d["scores"].get("recall5", 1) < 1.0 and "recall5" in d["scores"])
                or (d["scores"].get("refused") is False)]

    report = {
        "label": args.label,
        "startedAt": started_at,
        "baseUrl": base,
        "dataset": {
            "queriesFile": args.queries,
            "queriesSha256": sha256_of(args.queries),
            "corpusManifest": os.path.join(args.corpus_dir, "manifest.json"),
            "corpusManifestSha256": sha256_of(os.path.join(args.corpus_dir, "manifest.json")),
            "queryCount": len(rows),
        },
        "model": {"modelId": index_status.get("modelId"), "revision": index_status.get("modelRevision"),
                  "dimension": index_status.get("dimension"), "semantic": index_status.get("semantic")},
        "indexStatus": index_status,
        "retrieval": {
            "topK": args.top_k,
            "effective": effective,
            "mismatch": mismatch,
            "note": "阈值由服务端配置决定，脚本只读取不设置；effective 字段即当次生效值",
        },
        "corpus": {"documents": len(manifest["documents"]),
                   "imported": sum(1 for r in import_results if r["status"] == "imported"),
                   "skipped": sum(1 for r in import_results if r["status"] == "skipped"),
                   "failed": sum(1 for r in import_results if r["status"] == "failed"),
                   "chunks": sum(r.get("chunks") or 0 for r in import_results)},
        "imports": import_results,
        "metrics": {"all": summarize(rows), "bySplit": by_split, "byCategory": by_category,
                    "denominators": denominators(rows),
                    "micro": micro_metrics(rows),
                    "aggregation": "macro（按可回答问题等权平均）；micro 见 metrics.micro"},
        "queries": details,
        "failures": failures,
    }
    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as handle:
        json.dump(report, handle, ensure_ascii=False, indent=2)
        handle.write("\n")

    allm = report["metrics"]["all"]
    print("\n== 汇总（%s）==" % (args.label or "run"))
    print("  Recall@5 = %s   nDCG@10 = %s   Hit@5 = %s   MRR@10 = %s"
          % (allm.get("recall5"), allm.get("ndcg10"), allm.get("hit5"), allm.get("mrr10")))
    if "refusalRate" in allm:
        print("  无答案拒答率 = %s (%s/%s)" % (allm["refusalRate"], allm["refused"],
                                              allm["noAnswerQueries"]))
    for split, metrics in by_split.items():
        if metrics:
            print("  [%s] recall@5=%s ndcg@10=%s n=%s（可回答 %s / 无答案 %s）"
                  % (split, metrics.get("recall5"), metrics.get("ndcg10"), metrics["queries"],
                     metrics.get("answerable"), metrics["queries"] - (metrics.get("answerable") or 0)))
    den = report["metrics"]["denominators"]
    print("  分母：可回答 %d 条 / 无答案 %d 条（tune %d+%d，heldout %d+%d）"
          % (den["answerable"], den["noAnswer"],
             den["tune"]["answerable"], den["tune"]["noAnswer"],
             den["heldout"]["answerable"], den["heldout"]["noAnswer"]))
    print("  口径：排序指标为 macro（分母 = 可回答问题数），拒答指标分母 = 无答案问题数")
    print("  报告：%s" % args.out)


if __name__ == "__main__":
    sys.exit(main())
