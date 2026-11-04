#!/usr/bin/env python3
"""R74：端到端 HTTP 检索压测（P4 第三轮审测）。

与 `R74Bench.java` 的分工：
  · Java 夹具拆开 SQL / BLOB / BM25 / 余弦 / RRF，回答"时间花在哪"；
  · 本脚本走**真实 HTTP**（含鉴权、索引状态查询、查询向量化、JSON 序列化），回答"技师等多久"。

注意：本脚本测量的是**完整检索请求**，其中嵌入了一条 `GET /knowledge/index-status` 之外的
两次 COUNT（见 `KnowledgeSearchService` 每次检索都会调 `indexStatusService.brief()`），
这部分开销在结果里单列（`indexStatusOnlyMs`），避免把它误算成检索本身的成本。
"""

import argparse
import json
import statistics
import time
import urllib.error
import urllib.request

ENVELOPE_OK = 0

# 本机存在 http_proxy 时，urllib 会把 127.0.0.1 的请求也代理出去（得到 502），
# 压测必须直连，否则量到的是代理而不是应用。
_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def call(method, url, token=None, payload=None, timeout=300):
    data = None
    headers = {}
    if payload is not None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = "Bearer " + token
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    started = time.perf_counter()
    try:
        with _OPENER.open(req, timeout=timeout) as resp:
            body = resp.read().decode("utf-8")
            status = resp.status
    except urllib.error.HTTPError as ex:
        body = ex.read().decode("utf-8", "replace")
        status = ex.code
    elapsed = (time.perf_counter() - started) * 1000
    envelope = json.loads(body) if body else {}
    if status >= 400 or envelope.get("code") != ENVELOPE_OK:
        raise RuntimeError("HTTP %s code=%s msg=%s" % (status, envelope.get("code"),
                                                       envelope.get("msg")))
    return envelope.get("data"), elapsed


def pct(values, q):
    if not values:
        return 0.0
    ordered = sorted(values)
    index = max(0, min(len(ordered) - 1, int(round(q * len(ordered) + 0.5)) - 1))
    return round(ordered[index], 2)


def summarize(values):
    if not values:
        return {}
    return {"n": len(values), "p50": pct(values, 0.50), "p95": pct(values, 0.95),
            "p99": pct(values, 0.99), "max": round(max(values), 2),
            "mean": round(statistics.fmean(values), 2)}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--user", required=True)
    parser.add_argument("--password", required=True)
    parser.add_argument("--queries", default="docs/eval/kb-queries.json")
    parser.add_argument("--limit", type=int, default=10, help="取前 N 条查询轮转")
    parser.add_argument("--rounds", type=int, default=5)
    parser.add_argument("--warmup", type=int, default=5)
    parser.add_argument("--label", default="")
    parser.add_argument("--out", required=True)
    args = parser.parse_args()

    base = args.base_url.rstrip("/")
    login, _ = call("POST", base + "/api/auth/login",
                    payload={"username": args.user, "password": args.password})
    token = login["accessToken"]

    with open(args.queries, encoding="utf-8") as handle:
        spec = json.load(handle)
    queries = spec["queries"][:args.limit]

    def one(entry):
        payload = {"query": entry["query"], "topK": 10}
        filters = entry.get("filters") or {}
        if filters.get("brand"):
            payload["brand"] = filters["brand"]
        if filters.get("deviceModel"):
            payload["deviceModel"] = filters["deviceModel"]
        return call("POST", base + "/api/knowledge/search", token=token, payload=payload)

    for entry in queries[:args.warmup]:
        one(entry)

    latencies = []
    hits = []
    candidates = []
    for _ in range(args.rounds):
        for entry in queries:
            data, elapsed = one(entry)
            latencies.append(elapsed)
            hits.append(len(data.get("hits") or []))
            candidates.append(data.get("candidates"))

    # 索引状态单独计时（每次检索都会顺带查一次，这里量它自己的成本）
    status_ms = []
    for _ in range(20):
        _, elapsed = call("GET", base + "/api/knowledge/index-status", token=token)
        status_ms.append(elapsed)

    # 查询向量化单独计时（直接打 Ollama，量的是模型侧成本）
    embed_ms = []
    for entry in queries:
        payload = {"model": "bge-m3", "input": entry["query"]}
        started = time.perf_counter()
        req = urllib.request.Request("http://127.0.0.1:11434/api/embed",
                                     data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
                                     headers={"Content-Type": "application/json"}, method="POST")
        try:
            with urllib.request.urlopen(req, timeout=120) as resp:
                resp.read()
        except Exception:  # noqa: BLE001  Ollama 不可用时如实记录为“未测”
            embed_ms.append(None)
            continue
        embed_ms.append((time.perf_counter() - started) * 1000)

    index_status = call("GET", base + "/api/knowledge/index-status", token=token)[0]
    report = {
        "label": args.label,
        "baseUrl": base,
        "queriesUsed": len(queries),
        "rounds": args.rounds,
        "requests": len(latencies),
        "searchMs": summarize(latencies),
        "indexStatusOnlyMs": summarize(status_ms),
        "embedOnlyMs": summarize([v for v in embed_ms if v is not None]),
        "qpsSequential": round(1000.0 / statistics.fmean(latencies), 3) if latencies else 0,
        "candidates": sorted({c for c in candidates if c is not None}),
        "hitsPerQuery": {"min": min(hits) if hits else 0, "max": max(hits) if hits else 0,
                         "mean": round(statistics.fmean(hits), 2) if hits else 0},
        "indexStatus": {k: v for k, v in index_status.items() if not isinstance(v, (list, dict))},
    }
    with open(args.out, "w", encoding="utf-8") as handle:
        json.dump(report, handle, ensure_ascii=False, indent=2)
        handle.write("\n")
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
