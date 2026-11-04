#!/usr/bin/env python3
"""无答案挑战集检索拒答评测（R76 / P5 一轮）。

对 `docs/eval/kb-challenge-queries.json` 的每条问题调用 `POST /api/knowledge/search`，
统计"检索层是否拒答"（`matched=false`）。

口径说明（必须与报告一致）：
- 这是**检索层**拒答指标，不是生成层答案质量。`matched=true` 只表示"检索到了超过门限的资料"，
  不代表资料能回答问题——所以报告里同时列出"误命中"的 top1 标题，供人工判读。
- 不修改任何评测数据；输出独立 JSON。

用法：
    python tools/eval/kb_challenge_eval.py --base-url http://127.0.0.1:18081 \
        --user admin --password *** --out docs/test/eval/kb-challenge-<label>.json --label bge-m3
"""
import argparse
import json
import os
import sys
import urllib.error
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


def post_json(url: str, payload: dict, token: str | None = None, timeout: int = 120) -> dict:
    data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    req = urllib.request.Request(url, data=data, headers=headers, method="POST")
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read())


def main() -> int:
    parser = argparse.ArgumentParser(description="无答案挑战集检索拒答评测")
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--user", required=True)
    parser.add_argument("--password", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--label", default="bge-m3")
    parser.add_argument("--top-k", type=int, default=5)
    args = parser.parse_args()

    base = args.base_url.rstrip("/")
    token = post_json(base + "/api/auth/login",
                      {"username": args.user, "password": args.password})["data"]["accessToken"]

    challenge = json.load(open(os.path.join(ROOT, "docs/eval/kb-challenge-queries.json"), encoding="utf-8"))
    rows = []
    refused = 0
    for item in challenge["queries"]:
        filters = item.get("filters") or {}
        payload = {
            "query": item["query"],
            "brand": filters.get("brand"),
            "deviceModel": filters.get("deviceModel"),
            "topK": args.top_k,
        }
        try:
            result = post_json(base + "/api/knowledge/search", payload, token)["data"]
        except urllib.error.HTTPError as ex:
            body = ex.read().decode("utf-8", "replace")[:200]
            rows.append({"id": item["id"], "category": item["category"], "error": f"HTTP {ex.code}: {body}"})
            continue
        matched = bool(result["matched"])
        if not matched:
            refused += 1
        hits = result.get("hits") or []
        rows.append({
            "id": item["id"],
            "category": item["category"],
            "query": item["query"],
            "matched": matched,
            "hits": len(hits),
            "top1Title": hits[0]["title"] if hits else None,
            "top1Similarity": round(float(hits[0]["similarity"]), 4) if hits else None,
            "top1Coverage": round(float(hits[0].get("lexicalCoverage", 0)), 4) if hits else None,
        })

    total = len(rows)
    by_category = {}
    for row in rows:
        bucket = by_category.setdefault(row["category"], {"total": 0, "refused": 0})
        bucket["total"] += 1
        if row.get("matched") is False:
            bucket["refused"] += 1

    report = {
        "label": args.label,
        "challengeVersion": challenge.get("version"),
        "total": total,
        "refused": refused,
        "refusalRate": round(refused / total, 4) if total else 0,
        "falsePositives": [r for r in rows if r.get("matched") is True],
        "errors": [r for r in rows if r.get("error")],
        "byCategory": by_category,
        "rows": rows,
        "note": "matched=false 记为该条在检索层被拒；matched=true 不等于能回答问题，需结合 top1 标题人工判读。",
    }
    out = os.path.join(ROOT, args.out)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    json.dump(report, open(out, "w", encoding="utf-8"), ensure_ascii=False, indent=2)
    print(f"挑战集 {total} 条；检索层拒答 {refused} 条（{report['refusalRate']:.1%}）；误命中 {len(report['falsePositives'])} 条；错误 {len(report['errors'])} 条")
    for row in report["falsePositives"]:
        print(f"  [误命中] {row['id']} {row['query'][:28]}… → {row['top1Title']} (sim={row['top1Similarity']}, cov={row['top1Coverage']})")
    print(f"报告已写入 {args.out}")
    return 0 if not report["errors"] else 1


if __name__ == "__main__":
    sys.exit(main())
