#!/usr/bin/env python3
"""FIN 最小必要权限验证（P6 第四轮 / `T-P621` / P1-4）。

覆盖任务书 §4.1 要求的场景：
  · FIN 下载允许的财务附件（交付签收 / 售后凭证）；
  · FIN 下载诊断照片 → 拒绝；
  · FIN 下载 QC 证据 → 拒绝；
  · FIN 下载跨网点附件 → 按类型判定（财务类允许、维修类拒绝）；
  · FIN 查看订单详情 → 只保留财务字段；
  · TECH / QC / CS / MGR / ADMIN 原有访问不回归；
  · 伪造附件 ID（不存在）→ 404；
  · 伪造订单归属（拿别的工单的附件 id 当本单）→ 服务端按真实归属判定。

全部走真实 HTTP + 真实文件存储；唯一例外是 QC 证据：造一条 `qc_check` + `attachment`
夹具行（说明见 `seed_qc_evidence()`），因为"能下载的 QC 证据"需要走完整维修链，
而本用例只验证**拒绝**路径（403 在读取存储之前就返回）。

环境变量：WXXM_QA_BASE_A、WXXM_DEV_PASSWORD、WXXM_DB_NAME/USER/PASSWORD、MYSQL_BIN
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

BASE = os.environ.get("WXXM_QA_BASE_A", "http://127.0.0.1:18196/api")
ADMIN_PW = os.environ["WXXM_DEV_PASSWORD"]
USER_PW = "Fin4Round#2026x"
DB_NAME = os.environ["WXXM_DB_NAME"]
DB_USER = os.environ["WXXM_DB_USER"]
DB_PW = os.environ["WXXM_DB_PASSWORD"]
MYSQL_BIN = os.environ.get("MYSQL_BIN", "/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe")

OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
RESULTS = []
STAMP = str(int(time.time()))[-6:]
SEQ = [0]


def nxt():
    SEQ[0] += 1
    return SEQ[0]


def call(method, path, token=None, body=None, headers=None, timeout=90):
    url = BASE + urllib.parse.quote(path, safe="/?=&%")
    hdrs = dict(headers or {})
    if token:
        hdrs["Authorization"] = "Bearer " + token
    data = None
    if body is not None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        hdrs["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=hdrs, method=method)
    try:
        with OPENER.open(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8") or "{}"), dict(resp.headers)
    except urllib.error.HTTPError as ex:
        text = ex.read().decode("utf-8", "replace")
        try:
            return ex.code, json.loads(text), dict(ex.headers)
        except Exception:
            return ex.code, {"__raw": text}, dict(ex.headers)
    except Exception as ex:
        return 0, {"__error": str(ex)}, {}


def sql(query):
    env = dict(os.environ)
    env["MYSQL_PWD"] = DB_PW
    out = subprocess.run([MYSQL_BIN, "-h", "127.0.0.1", "-u", DB_USER, "-N", "-B", DB_NAME, "-e", query],
                         capture_output=True, text=True, env=env, timeout=60)
    if out.returncode != 0:
        raise RuntimeError("SQL 失败: " + out.stderr.strip()[:300])
    return out.stdout.strip()


def record(case, ok, detail):
    RESULTS.append({"case": case, "pass": bool(ok), "detail": detail})
    print("%-58s %s  %s" % (case[:58], "PASS" if ok else "FAIL", str(detail)[:160]))


def login(username, password=USER_PW):
    status, body, _ = call("POST", "/auth/login", body={"username": username, "password": password})
    if status == 200 and body.get("code") == 0:
        return body["data"]["accessToken"], body["data"]["user"]
    raise RuntimeError("登录失败 %s: HTTP %s %s" % (username, status, body.get("msg")))


def create_user(admin, username, roles, branch_id=1):
    status, body, _ = call("POST", "/admin/users", admin, {
        "username": username, "realName": "FIN验证" + username[-5:], "branchId": branch_id,
        "roleCodes": roles, "password": USER_PW,
    })
    if status == 200 and body.get("code") == 0:
        return body["data"]["id"]
    raise RuntimeError("创建用户失败 %s: %s %s" % (username, status, body.get("msg")))


def upload(token, biz_type, biz_id, content=b"\xff\xd8\xff\xe0P6R4-EVIDENCE"):
    boundary = "----wxxm" + uuid.uuid4().hex
    parts = [
        '--%s\r\nContent-Disposition: form-data; name="bizType"\r\n\r\n%d\r\n' % (boundary, biz_type),
        '--%s\r\nContent-Disposition: form-data; name="bizId"\r\n\r\n%d\r\n' % (boundary, biz_id),
        '--%s\r\nContent-Disposition: form-data; name="file"; filename="e%d.jpg"\r\n'
        'Content-Type: image/jpeg\r\n\r\n' % (boundary, biz_type),
    ]
    body = "".join(parts).encode("utf-8") + content + ("\r\n--%s--\r\n" % boundary).encode("utf-8")
    req = urllib.request.Request(BASE + "/attachments", data=body, method="POST")
    req.add_header("Content-Type", "multipart/form-data; boundary=" + boundary)
    req.add_header("Authorization", "Bearer " + token)
    try:
        with OPENER.open(req, timeout=60) as resp:
            return resp.status, json.loads(resp.read().decode() or "{}")
    except urllib.error.HTTPError as ex:
        text = ex.read().decode("utf-8", "replace")
        try:
            return ex.code, json.loads(text)
        except Exception:
            return ex.code, {"__raw": text}


def download(token, aid):
    req = urllib.request.Request(BASE + "/attachments/%s" % aid, method="GET")
    req.add_header("Authorization", "Bearer " + token)
    try:
        with OPENER.open(req, timeout=30) as resp:
            return resp.status, len(resp.read())
    except urllib.error.HTTPError as ex:
        return ex.code, 0
    except Exception:
        return 0, 0


def create_order(token, tag, brand="Apple", model="iPhone 13"):
    # 手机号必须唯一（uk_customer_phone）：用时间戳 + 序号生成 8 位尾号
    phone = "137%08d" % ((int(STAMP) * 10 + nxt()) % 100000000)
    status, body, _ = call("POST", "/orders", token, {
        "requestId": "req-fin-%s-%s" % (STAMP, tag),
        "customer": {"name": "权限客户%s%s" % (STAMP, tag), "phone": phone},
        "device": {"brand": brand, "model": model, "sn": "SN-FIN-%s-%s" % (STAMP, tag),
                   "purchaseDate": "2026-05-01", "purchaseChannel": "JD", "warrantyMonths": 12},
        "faultDesc": "屏幕摔裂，触控局部失灵；电池掉电快。",
    }, headers={"Idempotency-Key": "idem-fin-%s-%s" % (STAMP, tag)})
    if status == 200 and body.get("code") == 0:
        return body["data"]["orderId"]
    raise RuntimeError("建单失败 %s: %s %s" % (tag, status, body.get("msg")))


def seed_after_sales_case(order_id):
    """造一条"交付后售后事件"夹具（type=1 返修），用于挂 type=4 附件。

    真实路径要求原单已交付/已取消（`requireTerminalOrder`），而本用例的工单停在 S10；
    这里只造**事件行**，附件仍走真实上传接口（`resolveTargetBizId` 会反查事件→原单→写权限）。
    """
    no = "SH%s%06d" % (time.strftime("%Y%m%d"), (int(STAMP) * 10 + nxt()) % 1000000)
    sql("""INSERT INTO after_sales_case (case_no, order_id, type, status, reason, opened_at, created_by, updated_by)
           VALUES ('%s', %d, 1, 1, '权限验证夹具：返修事件', NOW(3), 'p6r4', 'p6r4')""" % (no, order_id))
    return int(sql("SELECT id FROM after_sales_case WHERE case_no='%s'" % no))


def seed_qc_evidence(order_id):
    """造一条 QC 证据附件夹具（仅用于验证**拒绝**路径）。

    真实 QC 证据需要走完整维修链（S30→S40→QC），对"FIN 不能读"这个断言没有增量信息；
    而下载鉴权在触碰存储之前就会拒绝，因此这里只需要一条数据库行。
    """
    sql("""INSERT INTO qc_check (order_id, round_no, inspector, checked_at, created_by, updated_by)
           VALUES (%d, 99, 'qc01', NOW(3), 'p6r4', 'p6r4')""" % order_id)
    qc_id = int(sql("SELECT id FROM qc_check WHERE order_id=%d AND round_no=99" % order_id))
    sql("""INSERT INTO attachment (biz_type, biz_id, file_name, content_type, size_bytes, sha256,
                                   storage_key, uploaded_by, created_by, updated_by)
           VALUES (2, %d, 'qc-fixture.jpg', 'image/jpeg', 8,
                   REPEAT('a',64), 'fixture/not-stored.jpg', 'qc01', 'p6r4', 'p6r4')""" % qc_id)
    return int(sql("SELECT id FROM attachment WHERE biz_type=2 AND biz_id=%d" % qc_id))


def main():
    admin, admin_user = login("admin", ADMIN_PW)
    branch_code = "BR" + STAMP[-5:]
    st, body, _ = call("POST", "/admin/branches", admin, {"code": branch_code, "name": "权限验证网点" + STAMP})
    if st != 200 or body.get("code") != 0:
        raise RuntimeError("建网点失败: %s %s" % (st, body.get("msg")))
    branch2 = body["data"]["id"]

    fin_name = "fin%s" % STAMP
    cs2_name = "cs2%s" % STAMP
    create_user(admin, fin_name, ["FIN"], 1)
    create_user(admin, cs2_name, ["CS"], branch2)

    fin_tok, _ = login(fin_name)
    cs2_tok, _ = login(cs2_name)
    cs_tok, _ = login("cs01", ADMIN_PW)
    tech_tok, _ = login("tech01", ADMIN_PW)
    qc_tok, _ = login("qc01", ADMIN_PW)
    mgr_tok, _ = login("manager", ADMIN_PW)

    # ---------------------------------------------------------------- 数据准备
    o1 = create_order(cs_tok, "a")            # 网点 1
    o2 = create_order(cs2_tok, "b")           # 网点 2（跨网点用）
    d1 = call("GET", "/orders/%d" % o1, tech_tok)[1]["data"]
    branch_o1 = sql("SELECT branch_id FROM repair_order WHERE id=%d" % o1)
    branch_o2 = sql("SELECT branch_id FROM repair_order WHERE id=%d" % o2)
    record("前置：两个网点各一张工单", branch_o1 != branch_o2,
           "o1=%d branch=%s / o2=%d branch=%s" % (o1, branch_o1, o2, branch_o2))

    aids = {}

    def upload_or_fail(token, biz_type, biz_id, label):
        status, body = upload(token, biz_type, biz_id)
        data = body.get("data") or {}
        if status != 200 or not data.get("attachmentId"):
            raise RuntimeError("上传失败 %s: HTTP %s code=%s msg=%s"
                               % (label, status, body.get("code"), body.get("msg")))
        return data["attachmentId"]

    aids[("o1", 1)] = upload_or_fail(tech_tok, 1, o1, "o1 诊断照片")
    aids[("o1", 3)] = upload_or_fail(tech_tok, 3, o1, "o1 交付签收")
    aids[("o2", 1)] = upload_or_fail(cs2_tok, 1, o2, "o2 诊断照片")
    aids[("o2", 3)] = upload_or_fail(cs2_tok, 3, o2, "o2 交付签收")
    customer_id = d1["customer"]["customerId"]
    aids[("o1", 5)] = upload_or_fail(admin, 5, customer_id, "o1 客户证件")
    # 售后凭证（type=4）：原单未交付，无法走"开售后事件"的真实前置，故只造事件行（见函数注释）
    case_id = seed_after_sales_case(o1)
    aids[("o1", 4)] = upload_or_fail(tech_tok, 4, case_id, "o1 售后凭证")
    aids[("o1", 2)] = seed_qc_evidence(o1)
    record("前置：附件夹具齐备（1/2/3/4/5 五类 + 跨网点）", len(aids) == 7,
           "ids=" + str({"%s-%s" % k: v for k, v in aids.items()}))

    # ---------------------------------------------------------------- FIN 下载矩阵
    expectations = [
        ("o1", 1, 403, "诊断照片：非财务必要"),
        ("o1", 2, 403, "QC 证据：非财务必要"),
        ("o1", 5, 403, "客户证件：隐私，非财务必要"),
        ("o1", 3, 200, "交付签收：收款依据，允许"),
        ("o1", 4, 200, "售后凭证：退款依据，允许"),
        ("o2", 1, 403, "跨网点诊断照片：类型闸门先拒"),
        ("o2", 3, 200, "跨网点交付签收：财务核账需要，允许"),
    ]
    def aid_of(order_key, biz_type):
        return aids.get((order_key, biz_type))

    for order_key, biz_type, expected, why in expectations:
        aid = aid_of(order_key, biz_type)
        code, size = download(fin_tok, aid)
        record("FIN 下载 %s 类型%d（%s）" % (order_key, biz_type, why), code == expected,
               "attachmentId=%s -> HTTP %s size=%s 期望 %s" % (aid, code, size, expected))

    # 伪造 ID：不存在
    code, _ = download(fin_tok, 99999999)
    record("FIN 下载不存在的附件 ID（伪造）", code == 404, "HTTP %s 期望 404" % code)
    # 伪造归属：拿 o2 的诊断照片当 o1 的
    code, _ = download(fin_tok, aid_of("o2", 1))
    record("FIN 拿另一工单的附件 ID 冒充本单", code == 403, "HTTP %s 期望 403（按真实归属判定）" % code)

    # ---------------------------------------------------------------- 订单详情投影
    _, d_fin, _ = call("GET", "/orders/%d" % o1, fin_tok)
    fin = d_fin["data"]
    allowed_attachment_types = sorted({a["bizType"] for a in (fin.get("attachments") or [])})
    # 工单详情的附件列表本来就只含 biz_type 1（诊断）与 3（交付签收）（ADR-0061）；
    # 售后凭证挂在售后事件上、QC 证据挂在轮次上，不在这张列表里。
    # 因此 FIN 看到的列表 = {3}（1 被财务白名单滤掉）就是"最小必要"的正确结果。
    projection_ok = (
        fin.get("faultDesc") is None
        and fin.get("currentDiagnosis") is None
        and (fin.get("qcRounds") or []) == []
        and (fin.get("reports") or []) == []
        and fin.get("nffApproval") is None
        and fin.get("blockedReason") is None
        and (fin.get("allowedActions") or []) == []
        and fin.get("inspectionFee") is not None
        and fin.get("receivableAmount") is not None
        and allowed_attachment_types == [3]
    )
    record("FIN 订单详情：财务字段保留、维修细节裁剪", projection_ok,
           "faultDesc=%s diagnosis=%s qcRounds=%s attachments=%s fee=%s receivable=%s actions=%s"
           % (fin.get("faultDesc"), fin.get("currentDiagnosis"), len(fin.get("qcRounds") or []),
              allowed_attachment_types, fin.get("inspectionFee"), fin.get("receivableAmount"),
              fin.get("allowedActions")))

    _, d_tech, _ = call("GET", "/orders/%d" % o1, tech_tok)
    tech = d_tech["data"]
    tech_types = sorted({a["bizType"] for a in (tech.get("attachments") or [])})
    record("TECH 订单详情不回归（仍可见诊断字段与全部附件）",
           tech.get("faultDesc") is not None and 1 in tech_types and tech.get("allowedActions"),
           "faultDesc=%s attachments=%s actions=%s"
           % (tech.get("faultDesc") is not None, tech_types, len(tech.get("allowedActions") or [])))

    # ---------------------------------------------------------------- 其他角色回归
    for role, tok, aid, expected in [
        ("TECH", tech_tok, aid_of("o1", 1), 200),
        ("QC", qc_tok, aid_of("o1", 1), 200),
        ("CS", cs_tok, aid_of("o1", 1), 200),
        ("MGR", mgr_tok, aid_of("o1", 1), 200),
        ("ADMIN", admin, aid_of("o1", 1), 200),
        ("CS(异网点)", cs2_tok, aid_of("o1", 1), 403),
    ]:
        code, size = download(tok, aid)
        record("%s 下载本单诊断照片（回归）" % role, code == expected,
               "HTTP %s size=%s 期望 %s" % (code, size, expected))

    out = os.environ.get("WXXM_QA_OUT", "_logs/p6r4/fin-access.json")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "w", encoding="utf-8") as fh:
        json.dump({"results": RESULTS, "orderIds": [o1, o2], "attachments": {"%s-%s" % k: v for k, v in aids.items()}},
                  fh, ensure_ascii=False, indent=2)
    failed = [r for r in RESULTS if not r["pass"]]
    print("\n合计 %d 项，失败 %d 项。证据：%s" % (len(RESULTS), len(failed), out))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
