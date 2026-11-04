#!/usr/bin/env python3
"""P4 第三轮 · 真实业务链路审测（隔离 schema，不改生产数据）。

覆盖：导入 → 解析 → 分块 → 向量 → 索引 → 状态 → 检索 → 停用 → 版本 → 重建 → 权限 → 工单上下文。
只用标准库；输出人类可读日志 + JSON 证据。

用法：
    python tools/audit/p4_flow_audit.py --base-url http://127.0.0.1:18082 \
        --admin admin --admin-pass ... --tech tech01 --tech-pass ... --out docs/test/p4r3/flow.json
"""

import argparse
import json
import mimetypes
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
RESULTS = []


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
        with OPENER.open(req, timeout=timeout) as resp:
            body = resp.read().decode("utf-8")
            status = resp.status
    except urllib.error.HTTPError as ex:
        body = ex.read().decode("utf-8", "replace")
        status = ex.code
    elapsed = int((time.perf_counter() - started) * 1000)
    try:
        envelope = json.loads(body) if body else {}
    except json.JSONDecodeError:
        envelope = {"code": -1, "msg": body[:200]}
    return status, envelope, elapsed


def record(step, ok, detail):
    RESULTS.append({"step": step, "ok": ok, "detail": detail})
    print("%s %-38s %s" % ("OK  " if ok else "FAIL", step, detail))


def upload(url, token, fields, file_path, timeout=600):
    boundary = "----p4r3" + uuid.uuid4().hex
    parts = []
    for key, value in fields.items():
        if value is None:
            continue
        parts.append(("--%s\r\n" % boundary).encode())
        parts.append(('Content-Disposition: form-data; name="%s"\r\n\r\n' % key).encode())
        parts.append(str(value).encode("utf-8"))
        parts.append(b"\r\n")
    name = os.path.basename(file_path)
    ctype = mimetypes.guess_type(name)[0] or "application/octet-stream"
    parts.append(("--%s\r\n" % boundary).encode())
    parts.append(('Content-Disposition: form-data; name="file"; filename="%s"\r\n' % name).encode())
    parts.append(("Content-Type: %s\r\n\r\n" % ctype).encode())
    with open(file_path, "rb") as handle:
        parts.append(handle.read())
    parts.append(("\r\n--%s--\r\n" % boundary).encode())
    body = b"".join(parts)
    req = urllib.request.Request(url, data=body, method="POST", headers={
        "Content-Type": "multipart/form-data; boundary=" + boundary,
        "Authorization": "Bearer " + token})
    started = time.perf_counter()
    try:
        with OPENER.open(req, timeout=timeout) as resp:
            text = resp.read().decode("utf-8")
            status = resp.status
    except urllib.error.HTTPError as ex:
        text = ex.read().decode("utf-8", "replace")
        status = ex.code
    elapsed = int((time.perf_counter() - started) * 1000)
    try:
        envelope = json.loads(text) if text else {}
    except json.JSONDecodeError:
        envelope = {"code": -1, "msg": text[:200]}
    return status, envelope, elapsed


def search(base, token, query, **kwargs):
    payload = {"query": query, "topK": kwargs.pop("topK", 5)}
    payload.update(kwargs)
    return call("POST", base + "/api/knowledge/search", token, payload)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--admin", default="admin")
    parser.add_argument("--admin-pass", required=True)
    parser.add_argument("--tech", default="tech01")
    parser.add_argument("--tech-pass", required=True)
    parser.add_argument("--corpus", default="docs/eval/kb-corpus")
    parser.add_argument("--out", required=True)
    args = parser.parse_args()
    base = args.base_url.rstrip("/")

    _, login, _ = call("POST", base + "/api/auth/login",
                       payload={"username": args.admin, "password": args.admin_pass})
    admin = login["data"]["accessToken"]
    _, tlogin, _ = call("POST", base + "/api/auth/login",
                        payload={"username": args.tech, "password": args.tech_pass})
    tech = tlogin["data"]["accessToken"] if tlogin.get("code") == 0 else None

    # ---------------------------------------------------------------- 1 初始状态
    _, env, _ = call("GET", base + "/api/knowledge/index-status", admin)
    st = env["data"]
    record("1.1 空库索引状态", st["totalDocs"] == 0,
           "totalDocs=%s indexed=%s chunks=%s consistent=%s lastRun=%s"
           % (st["totalDocs"], st["indexedDocs"], st["searchableChunks"], st["consistent"],
              (st.get("lastRun") or {}).get("runId")))

    # ---------------------------------------------------------------- 2 导入
    docs = [
        ("xiaomi13-screen-sop.md", dict(title="小米 13 屏幕总成更换 SOP", docType=3,
                                        brand="小米", deviceModel="小米 13", docVersion="v1",
                                        source="内部培训材料（自编）")),
        ("warranty-policy.md", dict(title="质保与售后政策", docType=6, docVersion="v1",
                                    source="内部政策（自编）")),
        ("qc-screen-standard.md", dict(title="屏幕更换质检规范", docType=5, docVersion="v1",
                                       source="内部质检规范（自编）")),
    ]
    imported = {}
    for name, meta in docs:
        fields = dict(meta)
        fields["desensitized"] = "true"
        status, env, elapsed = upload(base + "/api/knowledge/documents", admin, fields,
                                      os.path.join(args.corpus, name))
        ok = status == 200 and env.get("code") == 0 and env["data"]["status"] == 2
        record("2.x 导入 " + name, ok,
               "http=%s code=%s status=%s chunks=%s %dms err=%s"
               % (status, env.get("code"), (env.get("data") or {}).get("status"),
                  (env.get("data") or {}).get("chunkCount"), elapsed,
                  (env.get("data") or {}).get("parseError")))
        if ok:
            imported[name] = env["data"]

    # ---------------------------------------------------------------- 3 失败可见性
    tmp = os.path.join("_logs", "p4r3", "empty.md")
    os.makedirs(os.path.dirname(tmp), exist_ok=True)
    with open(tmp, "w", encoding="utf-8") as handle:
        handle.write("")
    status, env, _ = upload(base + "/api/knowledge/documents", admin,
                            dict(title="空文档（应为失败）", docType=1, source="审测", desensitized="true"), tmp)
    data = env.get("data") or {}
    record("3.1 空文档失败原因可见", status == 200 and data.get("status") == 3
           and bool(data.get("parseError")),
           "status=%s parseError=%s" % (data.get("status"), (data.get("parseError") or "")[:60]))

    fake = os.path.join("_logs", "p4r3", "fake.pdf")
    with open(fake, "wb") as handle:
        handle.write(b"this is not a pdf at all, just plain text pretending")
    status, env, _ = upload(base + "/api/knowledge/documents", admin,
                            dict(title="伪造 PDF", docType=1, source="审测", desensitized="true"), fake)
    record("3.2 伪造 PDF 被拒", status == 400 and env.get("code") in (4100, 4001),
           "http=%s code=%s msg=%s" % (status, env.get("code"), (env.get("msg") or "")[:50]))

    # ---------------------------------------------------------------- 4 检索
    status, env, elapsed = search(base, admin, "小米13 换屏加热温度和预热时间")
    hits = env["data"]["hits"]
    top = hits[0] if hits else {}
    record("4.1 检索命中目标 SOP", hits and "小米" in top.get("title", ""),
           "%dms hits=%d top=%s sec=%s page=%s cov=%s sim=%s"
           % (elapsed, len(hits), (top.get("title") or "")[:22], (top.get("sectionPath") or "")[-18:],
              top.get("pageNo"), top.get("lexicalCoverage"), top.get("similarity")))
    record("4.2 命中带来源与版本", bool(top.get("source")) and bool(top.get("docVersion")),
           "source=%s version=%s" % (top.get("source"), top.get("docVersion")))
    record("4.3 Markdown 无页码（预期）", top.get("pageNo") is None, "pageNo=%s" % top.get("pageNo"))

    status, env, _ = search(base, admin, "投影仪亮度不够怎么办")
    record("4.4 域外问题是否拒答", not env["data"]["matched"],
           "matched=%s hits=%d top=%s" % (env["data"]["matched"], len(env["data"]["hits"]),
                                          (env["data"]["hits"][0]["title"][:20] if env["data"]["hits"] else "-")))

    # ---------------------------------------------------------------- 5 重复 Chunk / 停用
    doc_id = imported["xiaomi13-screen-sop.md"]["documentId"]
    _, detail, _ = call("GET", base + "/api/knowledge/documents/%d?chunks=true" % doc_id, admin)
    chunks = detail["data"]["chunks"]
    contents = [c["content"] for c in chunks]
    record("5.1 同文档无重复正文块", len(contents) == len(set(contents)),
           "chunks=%d distinct=%d" % (len(contents), len(set(contents))))

    call("PATCH", base + "/api/knowledge/documents/%d" % doc_id, admin, {"enabled": False})
    _, env, _ = search(base, admin, "小米13 换屏加热温度和预热时间")
    record("5.2 停用后检索不可见", all(h["documentId"] != doc_id for h in env["data"]["hits"]),
           "hits=%d 仍含停用文档=%s" % (len(env["data"]["hits"]),
                                        any(h["documentId"] == doc_id for h in env["data"]["hits"])))
    _, bypass, _ = call("GET", base + "/api/knowledge/documents/%d?chunks=true" % doc_id, admin)
    record("5.3 停用后仍可按 id 读取正文（审计保留）",
           bypass.get("code") == 0 and len(bypass["data"]["chunks"]) > 0,
           "chunks 可读=%d（不是缺陷，但需明确口径）" % len((bypass.get("data") or {}).get("chunks") or []))
    call("PATCH", base + "/api/knowledge/documents/%d" % doc_id, admin, {"enabled": True})

    # ---------------------------------------------------------------- 6 版本替换
    src = os.path.join(args.corpus, "xiaomi13-screen-sop.md")
    fields = dict(title="小米 13 屏幕总成更换 SOP", docType=3, brand="小米",
                  deviceModel="小米 13", docVersion="v2", source="内部培训材料（自编）",
                  desensitized="true")
    status, env, _ = upload(base + "/api/knowledge/documents", admin, fields, src)
    v2 = env.get("data") or {}
    record("6.1 同标题 v2（同内容）导入", status == 200 and v2.get("status") == 2,
           "http=%s code=%s docId=%s chunks=%s" % (status, env.get("code"),
                                                   v2.get("documentId"), v2.get("chunkCount")))

    # 同标题 v3 + 改内容（模拟"手册改了一节"）
    variant = os.path.join("_logs", "p4r3", "xiaomi13-screen-sop-v3.md")
    os.makedirs(os.path.dirname(variant), exist_ok=True)
    with open(src, encoding="utf-8") as handle:
        text = handle.read()
    with open(variant, "w", encoding="utf-8") as handle:
        handle.write(text + "\n\n## 安全提示（v3 新增）\n\n拆屏前必须断电并释放静电，电池排线先断开。\n")
    fields3 = dict(fields)
    fields3["docVersion"] = "v3"
    status, env, _ = upload(base + "/api/knowledge/documents", admin, fields3, variant)
    v3 = env.get("data") or {}
    record("6.2 同标题 v3（改内容）导入", status == 200 and v3.get("status") == 2,
           "http=%s code=%s docId=%s" % (status, env.get("code"), v3.get("documentId")))

    _, lst, _ = call("GET", base + "/api/knowledge/documents?size=50&keyword="
                     + urllib.parse.quote("屏幕总成更换"), admin)
    rows = lst["data"]["records"]
    enabled = [(r["documentId"], r["docVersion"], r["enabled"]) for r in rows]
    v1_id = imported["xiaomi13-screen-sop.md"]["documentId"]
    v1_row = [r for r in rows if r["documentId"] == v1_id]
    record("6.3 同标题新版本自动停用旧版", v1_row and v1_row[0]["enabled"] is False,
           "v1(enabled)=%s 全部=%s" % (v1_row[0]["enabled"] if v1_row else "缺失", enabled))

    # 改标题的副本：不会被 supersede 命中——用来看"重复内容是否同时可检索"
    fields4 = dict(fields)
    fields4["title"] = "小米 13 屏幕总成更换 SOP（改名副本）"
    fields4["docVersion"] = "v1"
    status, env, _ = upload(base + "/api/knowledge/documents", admin, fields4, variant)
    renamed = env.get("data") or {}
    record("6.4 改标题副本可导入（不同标题=不同文档）", status == 200 and renamed.get("status") == 2,
           "http=%s code=%s docId=%s" % (status, env.get("code"), renamed.get("documentId")))

    _, s6, _ = search(base, admin, "拆屏前要断电释放静电吗", topK=10)
    same = {}
    for hit in s6["data"]["hits"]:
        same.setdefault(hit["title"], []).append(hit["chunkId"])
    dup_titles = {k: len(v) for k, v in same.items() if len(v) > 1}
    record("6.5 同一内容命中多条（旧版/副本残留）", True,
           "命中标题=%s 同标题多条=%s" % (list(same.keys())[:4], dup_titles))


    # ---------------------------------------------------------------- 7 重建
    status, env, _ = call("POST", base + "/api/knowledge/reindex", admin, {"scope": "ALL", "maxDocs": 50})
    run = env.get("data") or {}
    record("7.1 发起全量重建", status == 200 and run.get("runId"),
           "runId=%s totalDocs=%s" % (run.get("runId"), run.get("totalDocs")))
    run_id = run.get("runId")
    status2, env2, _ = call("POST", base + "/api/knowledge/reindex", admin, {"scope": "ALL"})
    record("7.2 重复提交被拒（单飞）", status2 >= 400 or env2.get("code") in (4605, 409),
           "http=%s code=%s msg=%s" % (status2, env2.get("code"), (env2.get("msg") or "")[:40]))

    progress = []
    for _ in range(60):
        _, env3, _ = call("GET", base + "/api/knowledge/reindex/%s" % run_id, admin)
        body = env3["data"]
        progress.append((body["status"], body["succeededDocs"], body["failedDocs"]))
        if body["status"] != 0:
            break
        time.sleep(1)
    final = env3["data"]
    record("7.3 重建完成且计数自洽", final["status"] in (1, 2)
           and final["succeededDocs"] + final["failedDocs"] + final["skippedDocs"] == final["totalDocs"],
           "status=%s ok=%s failed=%s skipped=%s total=%s chunks=%s"
           % (final["status"], final["succeededDocs"], final["failedDocs"], final["skippedDocs"],
              final["totalDocs"], final["chunksIndexed"]))
    record("7.4 进度是逐篇可见的", len(set(progress)) > 1 or final["totalDocs"] <= 1,
           "采样到的进度点=%s" % (sorted(set(progress))[:5],))

    _, env4, _ = call("GET", base + "/api/knowledge/index-status", admin)
    st4 = env4["data"]
    record("7.5 重建后索引数量对齐", st4["staleDocs"] == 0 and st4["failedDocs"] == 0,
           "indexed=%s stale=%s failed=%s pending=%s chunks=%s consistent=%s"
           % (st4["indexedDocs"], st4["staleDocs"], st4["failedDocs"], st4["pendingDocs"],
              st4["searchableChunks"], st4["consistent"]))

    # ---------------------------------------------------------------- 8 权限
    status, env, _ = search(base, tech, "换屏加热温度")
    record("8.1 TECH 可检索", status == 200 and env.get("code") == 0,
           "http=%s hits=%d" % (status, len((env.get("data") or {}).get("hits") or [])))
    status, env, _ = upload(base + "/api/knowledge/documents", tech,
                            dict(title="TECH 越权导入", docType=1, source="x", desensitized="true"),
                            os.path.join(args.corpus, "warranty-policy.md"))
    record("8.2 TECH 不能导入（403）", status == 403,
           "http=%s code=%s" % (status, env.get("code")))
    status, env, _ = call("POST", base + "/api/knowledge/reindex", tech, {"scope": "ALL"})
    record("8.3 TECH 不能重建（403）", status == 403,
           "http=%s code=%s" % (status, env.get("code")))
    status, env, _ = call("GET", base + "/api/knowledge/index-status", None)
    record("8.4 未认证访问被拒（401）", status == 401, "http=%s" % status)

    # ---------------------------------------------------------------- 9 工单上下文
    _, orders, _ = call("GET", base + "/api/orders?current=1&size=5", admin)
    order_ids = [o["orderId"] for o in orders["data"]["records"]]
    found = None
    for oid in order_ids:
        status, env, elapsed = call("GET", base + "/api/knowledge/orders/%s/suggest?topK=5" % oid, admin)
        if status == 200 and env.get("code") == 0:
            found = (oid, env["data"], elapsed)
            break
    if found:
        oid, data, elapsed = found
        record("9.1 工单上下文来自服务端", data["context"] is not None,
               "orderId=%s device=%s faultType=%s 建议词=%s"
               % (oid, data["context"].get("deviceLabel"), data["context"].get("faultType"),
                  (data.get("suggestedQuery") or "")[:40]))
        record("9.2 工单检索返回结果或明确空", True,
               "%dms hits=%d matched=%s" % (elapsed, len(data["search"]["hits"]),
                                            data["search"]["matched"]))
        record("9.3 工单查询参数已脱敏", "@" not in (data.get("query") or ""),
               "query=%s" % (data.get("query") or "")[:60])
    else:
        record("9.1 工单上下文", False, "没有可用工单")

    if tech:
        status, env, _ = call("GET", base + "/api/knowledge/orders/%s/suggest" % (found[0] if found else 1), tech)
        record("9.4 TECH 对同网点工单可检索", status == 200,
               "http=%s code=%s" % (status, env.get("code")))

    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as handle:
        json.dump({"results": RESULTS, "passed": sum(1 for r in RESULTS if r["ok"]),
                   "total": len(RESULTS)}, handle, ensure_ascii=False, indent=2)
        handle.write("\n")
    passed = sum(1 for r in RESULTS if r["ok"])
    print("\n== %d/%d 通过 ==" % (passed, len(RESULTS)))
    return 0 if passed == len(RESULTS) else 1


if __name__ == "__main__":
    sys.exit(main())
