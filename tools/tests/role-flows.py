#!/usr/bin/env python3
"""七角色真实业务闭环（P6 第二轮 / T-P613）。

与 `role-matrix.py` 的区别：
  · 矩阵脚本证明"权限码 → 接口放行/拒绝"；
  · 本脚本证明"每个岗位能把手上的活干完"：一张工单从受理走到交付，
    中间由 MGR 裁决保修、审批折扣，WH 预留/释放，TECH 诊断/维修，QC 质检/签发，
    CS 受理/确认报价/交付，FIN 审批退款，ADMIN 管账户并强制下线。

纪律：
  · 全部走真实 HTTP，**不直接写业务表**；
  · 每个动作后读工单详情/时间线核对状态与流水；
  · 反例必须由**后端**拒绝（403/400），不是前端隐藏；
  · 输出 `_logs/p6r2/role-flows-result.json`，逐条含请求、期望、实际。

环境变量：
  WXXM_QA_BASE               默认 http://127.0.0.1:18095/api
  WXXM_DEV_PASSWORD          管理员 admin 口令
  WXXM_ROLE_MATRIX_PASSWORD  七个岗位账号的统一口令
"""
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = os.environ.get("WXXM_QA_BASE", "http://127.0.0.1:18095/api")
ADMIN_PW = os.environ["WXXM_DEV_PASSWORD"]
ROLE_PW = os.environ["WXXM_ROLE_MATRIX_PASSWORD"]
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))

RESULTS = []
TOKENS = {}
STAMP = str(int(time.time()))[-6:]
SEQ = [0]


def nxt():
    SEQ[0] += 1
    return SEQ[0]


def rid(prefix="flow"):
    """requestId：8~32 位 [A-Za-z0-9_-]。"""
    return ("%s-%s-%d" % (prefix, STAMP, nxt()))[:32]


def idem():
    return ("idem%s%d" % (STAMP, nxt()))[:32]


def call(method, path, token=None, body=None, headers=None, raw_body=None, content_type="application/json"):
    url = BASE + urllib.parse.quote(path, safe="/?=&%")
    hdrs = {}
    if token:
        hdrs["Authorization"] = "Bearer " + token
    if headers:
        hdrs.update(headers)
    data = None
    if raw_body is not None:
        data = raw_body
    elif body is not None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        hdrs["Content-Type"] = content_type
    req = urllib.request.Request(url, data=data, headers=hdrs, method=method)
    try:
        with OPENER.open(req, timeout=90) as resp:
            text = resp.read().decode("utf-8") or "{}"
            return resp.status, json.loads(text), dict(resp.headers)
    except urllib.error.HTTPError as ex:
        text = ex.read().decode("utf-8", "replace")
        try:
            return ex.code, json.loads(text), dict(ex.headers)
        except Exception:
            return ex.code, {"__raw": text}, dict(ex.headers)
    except Exception as ex:
        return 0, {"__error": str(ex)}, {}


def record(role, name, ok, detail):
    RESULTS.append({"role": role, "name": name, "pass": bool(ok), "detail": detail})
    print("%-6s %-46s %s  %s" % (role, name[:46], "PASS" if ok else "FAIL", str(detail)[:150]))
    return ok


def expect(role, name, resp, status=200, code=0):
    actual_status, body, _ = resp
    ok = actual_status == status and body.get("code") == code
    return record(role, name, ok, "HTTP %s code=%s msg=%s" % (actual_status, body.get("code"), body.get("msg")))


def expect_denied(role, name, resp):
    actual_status, body, _ = resp
    ok = actual_status == 403
    return record(role, name, ok, "HTTP %s code=%s msg=%s" % (actual_status, body.get("code"), body.get("msg")))


def data(resp):
    return resp[1].get("data")


def login(username, password):
    status, body, _ = call("POST", "/auth/login", body={"username": username, "password": password})
    if status == 200 and body.get("code") == 0:
        return body["data"]["accessToken"]
    raise RuntimeError("登录失败 %s: HTTP %s %s" % (username, status, body.get("msg")))


def detail(order_id, token):
    status, body, _ = call("GET", "/orders/%s" % order_id, token)
    if status != 200 or body.get("code") != 0:
        raise RuntimeError("读工单失败 %s: %s %s" % (order_id, status, body.get("msg")))
    return body["data"]


def act(order_id, token, action, payload=None, expected_version=None):
    body = {"action": action, "requestId": rid("act")}
    if payload is not None:
        body["payload"] = payload
    if expected_version is not None:
        body["expectedVersion"] = expected_version
    return call("POST", "/orders/%s/actions" % order_id, token, body=body,
                headers={"Idempotency-Key": idem()})


def timeline(order_id, token):
    status, body, _ = call("GET", "/orders/%s/timeline" % order_id, token)
    if status != 200 or body.get("code") != 0:
        raise RuntimeError("读时间线失败: %s %s" % (status, body.get("msg")))
    payload = body["data"]
    return payload["records"] if isinstance(payload, dict) and "records" in payload else payload


def ensure_account(admin, username, role, real_name):
    status, body, _ = call("GET", "/admin/users?keyword=%s&current=1&size=10" % username, admin)
    if status != 200:
        raise RuntimeError("查账号失败 %s" % username)
    rows = [r for r in body["data"]["records"] if r["username"] == username]
    if not rows:
        status, body, _ = call("POST", "/admin/users", admin, body={
            "username": username,
            "realName": real_name,
            "branchId": 1,
            "roleCodes": [role],
            "password": ROLE_PW,
        })
        if status != 200 or body.get("code") != 0:
            raise RuntimeError("建账号失败 %s: %s %s" % (username, status, body.get("msg")))
        user_id = body["data"]["id"]
    else:
        user_id = rows[0]["id"]
        call("PUT", "/admin/users/%s/roles" % user_id, admin,
             body={"roleCodes": [role], "expectedVersion": user_version(user_id, admin)})
        call("POST", "/admin/users/%s/password-reset" % user_id, admin, body={"newPassword": ROLE_PW})
    return user_id


def user_version(user_id, admin):
    """读取账号当前 row_version（V18 起改角色/资料必须带 expectedVersion）。"""
    status, body, _ = call("GET", "/admin/users/%s" % user_id, admin)
    if status != 200 or body.get("code") != 0:
        raise RuntimeError("读账号版本失败 %s: %s" % (user_id, body.get("msg")))
    return body["data"]["version"]


def upload_multipart(token, path, fields, filename, content, content_type):
    boundary = "----wxxmflow%s" % STAMP
    parts = []
    for name, value in fields.items():
        parts.append(("--%s\r\n" % boundary).encode())
        parts.append(('Content-Disposition: form-data; name="%s"\r\n\r\n%s\r\n' % (name, value)).encode())
    parts.append(("--%s\r\n" % boundary).encode())
    parts.append(('Content-Disposition: form-data; name="file"; filename="%s"\r\n' % filename).encode())
    parts.append(("Content-Type: %s\r\n\r\n" % content_type).encode())
    parts.append(content)
    parts.append(b"\r\n")
    parts.append(("--%s--\r\n" % boundary).encode())
    raw = b"".join(parts)
    return call("POST", path, token, raw_body=raw,
                headers={"Content-Type": "multipart/form-data; boundary=%s" % boundary})


def ensure_knowledge_doc(admin):
    """准备一篇可检索的维修手册（真实入库、真实索引；重复运行复用已有文档）。"""
    status, body, _ = call("GET", "/knowledge/documents?keyword=iPhone%20充电异常&current=1&size=5", admin)
    if status == 200 and body.get("data", {}).get("records"):
        return body["data"]["records"][0]["documentId"]
    text = (
        "iPhone 充电异常维修手册\n"
        "第一章 充电接口检查\n"
        "1.1 尾插接触不良：表现为需要晃动数据线才能充电、充电中断。\n"
        "处理步骤：断电，拆开后盖，检查尾插排线是否松动或氧化；必要时更换尾插排线总成。\n"
        "1.2 充电接口进水腐蚀：先做干燥与清洗，再测量 VBUS 对地阻值。\n"
        "第二章 电池与续航\n"
        "2.1 电池鼓包属于高危故障，禁止继续充电，必须更换电池。\n"
        "2.2 掉电快：读取电池健康度与循环次数，低于 80% 建议更换。\n"
        "第三章 交付前验证\n"
        "3.1 验证快充功率、数据传输与无线充电。\n"
        "3.2 复装后检查防水胶与螺丝扭力。\n"
    ).encode("utf-8")
    status, body, _ = upload_multipart(admin, "/knowledge/documents", {
        "title": "iPhone 充电异常维修手册",
        "docType": "1",
        "source": "厂商公开维修手册（P6 流程用例）",
        "brand": "Apple",
        "deviceModel": "iPhone 13",
        "docVersion": "v1",
    }, "iphone-charging.txt", text, "text/plain")
    if status != 200 or body.get("code") != 0:
        raise RuntimeError("导入知识文档失败: %s %s" % (status, body.get("msg")))
    doc_id = body["data"]["documentId"]
    for _ in range(20):
        st, bd, _ = call("GET", "/knowledge/documents/%s?chunks=false" % doc_id, admin)
        if st == 200 and bd["data"]["document"].get("chunkCount", 0) > 0:
            return doc_id
        time.sleep(0.5)
    raise RuntimeError("知识文档索引未完成：%s" % doc_id)


def upload_signature(token, order_id):
    """上传 1x1 PNG 作为交付签名件（bizType=3）。"""
    import base64
    png = base64.b64decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg=="
    )
    boundary = "----wxxmflow%s" % STAMP
    parts = []
    parts.append(("--%s\r\n" % boundary).encode())
    parts.append(b'Content-Disposition: form-data; name="file"; filename="sign.png"\r\n')
    parts.append(b"Content-Type: image/png\r\n\r\n")
    parts.append(png)
    parts.append(b"\r\n")
    parts.append(("--%s\r\n" % boundary).encode())
    parts.append(b'Content-Disposition: form-data; name="bizType"\r\n\r\n3\r\n')
    parts.append(("--%s\r\n" % boundary).encode())
    parts.append(('Content-Disposition: form-data; name="bizId"\r\n\r\n%s\r\n' % order_id).encode())
    parts.append(("--%s--\r\n" % boundary).encode())
    raw = b"".join(parts)
    status, body, _ = call("POST", "/attachments", token, raw_body=raw,
                           headers={"Content-Type": "multipart/form-data; boundary=%s" % boundary})
    if status != 200 or body.get("code") != 0:
        raise RuntimeError("上传签名失败: %s %s" % (status, body.get("msg")))
    return body["data"]["attachmentId"]


def main():
    admin = login("admin", ADMIN_PW)
    TOKENS["ADMIN"] = admin

    # ---------------------------------------------------------------- 账号准备
    for role, username, name in [
        ("MGR", "role_mgr", "网点经理"),
        ("CS", "role_cs", "客服"),
        ("TECH", "role_tech", "技师"),
        ("QC", "role_qc", "质检"),
        ("FIN", "role_fin", "财务"),
        ("WH", "role_wh", "仓管"),
    ]:
        ensure_account(admin, username, role, name)
        TOKENS[role] = login(username, ROLE_PW)
    record("ADMIN", "七个岗位账号就绪（真实登录）", True,
           "accounts=%s" % ",".join(sorted(TOKENS.keys())))

    doc_id = ensure_knowledge_doc(admin)
    record("ADMIN", "维修手册入库并完成索引", bool(doc_id), "documentId=%s" % doc_id)

    # ================================================================ ADMIN 闭环
    status, body, _ = call("POST", "/admin/users", admin, body={
        "username": "flow_emp_%s" % STAMP,
        "realName": "流程测试员工",
        "branchId": 1,
        "roleCodes": ["TECH"],
        "password": ROLE_PW,
    })
    expect("ADMIN", "创建测试员工并授予 TECH", (status, body, {}))
    emp_id = data((status, body, {}))["id"]
    emp_token = login("flow_emp_%s" % STAMP, ROLE_PW)
    status, body, _ = call("GET", "/auth/me", emp_token)
    record("ADMIN", "新员工可登录且权限为 TECH",
           status == 200 and "diagnosis:write" in body["data"]["perms"],
           "perms=%s" % ",".join(body["data"]["perms"]))

    status, body, _ = call("PUT", "/admin/users/%s/roles" % emp_id, admin,
                           body={"roleCodes": ["QC"], "expectedVersion": user_version(emp_id, admin)})
    expect("ADMIN", "调整测试员工角色 TECH→QC", (status, body, {}))

    status, body, headers = call("GET", "/auth/me", emp_token)
    record("ADMIN", "角色调整后旧令牌立即失效（401 + 原因）",
           status == 401 and headers.get("X-Auth-Reason") == "AUTH_VERSION_CHANGED",
           "HTTP %s X-Auth-Reason=%s" % (status, headers.get("X-Auth-Reason")))

    status, body, _ = call("PUT", "/admin/users/%s/status" % emp_id, admin, body={"enabled": False})
    expect("ADMIN", "停用测试员工", (status, body, {}))
    status, body, _ = call("POST", "/auth/login", body={"username": "flow_emp_%s" % STAMP, "password": ROLE_PW})
    record("ADMIN", "停用后不能重新登录", status == 401, "HTTP %s" % status)

    status, body, _ = call("PUT", "/admin/users/1/status", admin, body={"enabled": False})
    record("ADMIN", "反例：不能停用自己", status == 400, "HTTP %s msg=%s" % (status, body.get("msg")))

    status, body, _ = call("POST", "/admin/roles/ADMIN/permissions/preview", admin, body={"permCodes": []})
    record("ADMIN", "反例：不能编辑自己持有的角色", status == 403, "HTTP %s" % status)

    status, body, _ = call("GET", "/admin/audit-logs?action=sys.user&current=1&size=20", admin)
    actions = [row["action"] for row in body["data"]["records"]] if status == 200 else []
    record("ADMIN", "管理动作进入审计（create/roles/status）",
           {"sys.user.create", "sys.user.roles", "sys.user.status"}.issubset(set(actions)),
           "actions=%s" % sorted(set(actions)))

    # ================================================================ CS 受理建单
    status, body, _ = call("POST", "/orders", TOKENS["CS"], body={
        "requestId": rid("cs"),
        "customer": {"name": "流程客户%s" % STAMP, "phone": "139%08d" % int(STAMP)},
        "device": {
            "brand": "Apple",
            "model": "iPhone 13",
            "sn": "SN-FLOW-%s" % STAMP,
            "purchaseDate": "2026-05-01",
            "purchaseChannel": "JD",
            "warrantyMonths": 12,
        },
        "faultDesc": "充电接口接触不良，偶尔不充电；电池掉电快。",
    }, headers={"Idempotency-Key": idem()})
    expect("CS", "创建客户/设备/工单（S10）", (status, body, {}))
    order_id = data((status, body, {}))["orderId"]
    order_no = data((status, body, {}))["orderNo"]
    record("CS", "工单号与初始状态",
           data((status, body, {}))["statusCode"] == 10,
           "orderNo=%s status=%s" % (order_no, data((status, body, {}))["statusCode"]))

    status, body, _ = call("POST", "/orders/%s/diagnoses" % order_id, TOKENS["CS"], body={
        "requestId": rid("csdx"), "faultType": "x", "result": "REPAIRABLE", "suggestedAction": "x"
    }, headers={"Idempotency-Key": idem()})
    record("CS", "反例：客服不能提交诊断", status == 403, "HTTP %s" % status)

    # ================================================================ TECH 接单 + 诊断
    d = detail(order_id, TOKENS["TECH"])
    status, body, _ = act(order_id, TOKENS["TECH"], "START_DIAGNOSIS", expected_version=d["version"])
    expect("TECH", "接单 START_DIAGNOSIS（10→20）", (status, body, {}))
    d = detail(order_id, TOKENS["TECH"])
    record("TECH", "状态推进到 S20", d["statusCode"] == 20, "status=%s version=%s" % (d["statusCode"], d["version"]))

    status, body, _ = call("POST", "/orders/%s/diagnoses" % order_id, TOKENS["TECH"], body={
        "requestId": rid("dx"),
        "faultType": "充电异常",
        "result": "REPAIRABLE",
        "symptom": "尾插松动，需特定角度才能充电；电池健康度偏低。",
        "rootCause": "尾插排线接触不良，电池循环次数偏高。",
        "suggestedAction": "更换尾插排线与电池，交付前验证快充与续航。",
        "qcRequired": True,
        "expectedVersion": d["version"],
    }, headers={"Idempotency-Key": idem()})
    expect("TECH", "创建诊断版本 V1", (status, body, {}))
    revision_id = data((status, body, {}))["revisionId"]

    status, body, _ = call("POST", "/orders/%s/diagnoses" % order_id, TOKENS["TECH"], body={
        "requestId": rid("dxbad"),
        "faultType": "充电异常",
        "result": "REPAIRABLE",
        "suggestedAction": "x",
        "aiConclusion": "AI 判定为保修内",
    }, headers={"Idempotency-Key": idem()})
    record("TECH", "反例：诊断不接受 AI 结论字段（模型不能裁决）", status == 400,
           "HTTP %s msg=%s" % (status, body.get("msg")))

    status, body, _ = call("GET", "/knowledge/orders/%s/suggest?q=%s" % (order_id, "尾插 不充电 接触不良"), TOKENS["TECH"])
    hit = body["data"]["search"]["hits"][0] if status == 200 and body["data"]["search"]["hits"] else None
    record("TECH", "关联维修资料：命中真实文档与章节",
           status == 200 and body["data"]["search"]["matched"] and hit is not None
           and hit.get("documentId") is not None and (hit.get("sectionPath") or hit.get("heading")),
           "matched=%s doc=%s section=%s page=%s" % (
               body["data"]["search"].get("matched") if status == 200 else None,
               hit.get("documentId") if hit else None,
               (hit.get("sectionPath") or hit.get("heading")) if hit else None,
               hit.get("pageNo") if hit else None))

    status, body, _ = call("GET", "/assistant/options", TOKENS["TECH"])
    record("TECH", "智能助手可用（建议需人工确认）", status == 200,
           "modes=%s" % body["data"].get("allowedModes") if status == 200 else "HTTP %s" % status)

    # ================================================================ MGR 审批 + 保修裁决
    d = detail(order_id, TOKENS["MGR"])
    # 反例：WAIVED 必须有特批审批（缺 approvalId → 400）
    status, body, _ = call("POST", "/orders/%s/warranty-decisions" % order_id, TOKENS["MGR"], body={
        "decision": "WAIVED",
        "reason": "缺审批直接特批",
        "requestId": rid("warbad"),
        "expectedVersion": d["version"],
    }, headers={"Idempotency-Key": idem()})
    record("MGR", "反例：无审批不能做保修特批", status == 400,
           "HTTP %s msg=%s" % (status, body.get("msg")))

    status, body, _ = call("POST", "/approvals", TOKENS["MGR"], body={
        "bizType": 4, "bizId": order_id, "decision": 1, "comment": "客户投诉补偿，同意保修特批"
    })
    expect("MGR", "审批保修特批（bizType=4）", (status, body, {}))
    waiver_id = data((status, body, {}))["approvalId"]

    d = detail(order_id, TOKENS["MGR"])
    status, body, _ = call("POST", "/orders/%s/warranty-decisions" % order_id, TOKENS["MGR"], body={
        "decision": "WAIVED",
        "reason": "购买 6 个月，厂保 12 个月；客户投诉补偿，按特批在保处理。",
        "approvalId": waiver_id,
        "requestId": rid("war"),
        "expectedVersion": d["version"],
    }, headers={"Idempotency-Key": idem()})
    expect("MGR", "保修人工裁决 WAIVED（消费特批审批）", (status, body, {}))
    d = detail(order_id, TOKENS["MGR"])
    record("MGR", "保修状态落库且规则码可解释",
           d["warrantyStatus"] == 3 and d["warrantyRuleCode"] == "MANUAL_DECISION",
           "warrantyStatus=%s rule=%s" % (d["warrantyStatus"], d["warrantyRuleCode"]))

    d = detail(order_id, TOKENS["TECH"])
    status, body, _ = act(order_id, TOKENS["TECH"], "SUBMIT_DIAGNOSIS",
                          {"diagnosisRevisionId": revision_id}, d["version"])
    expect("TECH", "提交诊断 SUBMIT_DIAGNOSIS（20→30）", (status, body, {}))

    d = detail(order_id, TOKENS["TECH"])
    status, body, _ = call("POST", "/orders/%s/quotes" % order_id, TOKENS["TECH"], body={
        "requestId": rid("q"),
        "items": [{"itemType": 1, "name": "尾插排线更换工时", "unit": "次", "unitPrice": "200.00", "qty": 1}],
        "taxRate": "0.13",
        "expectedVersion": d["version"],
    }, headers={"Idempotency-Key": idem()})
    expect("TECH", "创建报价（草稿）", (status, body, {}))
    quote_id = data((status, body, {}))["versionId"]
    record("TECH", "无折扣报价不需要审批", data((status, body, {}))["needsApproval"] is False,
           "quoteId=%s needsApproval=%s" % (quote_id, data((status, body, {}))["needsApproval"]))

    d = detail(order_id, TOKENS["MGR"])
    status, body, _ = call("POST", "/orders/%s/quotes/%s/send" % (order_id, quote_id), TOKENS["MGR"], body={
        "expectedVersion": d["version"], "requestId": rid("qsend")
    }, headers={"Idempotency-Key": idem()})
    expect("MGR", "发送报价（草稿→已发送）", (status, body, {}))

    status, body, _ = call("GET", "/admin/users?current=1&size=1", TOKENS["MGR"])
    record("MGR", "反例：网点经理无系统管理权限", status == 403, "HTTP %s" % status)

    # ================================================================ CS 确认报价
    d = detail(order_id, TOKENS["CS"])
    status, body, _ = act(order_id, TOKENS["CS"], "CONFIRM_QUOTE", {
        "quoteVersionId": quote_id,
        "snapshotHash": d["currentQuoteSummary"]["snapshotHash"],
    }, d["version"])
    expect("CS", "客户确认报价 CONFIRM_QUOTE（30→40）", (status, body, {}))

    # ================================================================ WH 配件闭环
    status, body, _ = call("GET", "/parts?current=1&size=10", TOKENS["WH"])
    expect("WH", "查询配件目录", (status, body, {}))
    part_id = body["data"]["records"][0]["partId"] if body["data"]["records"] else 1
    status, body, _ = call("GET", "/parts/%s/stock" % part_id, TOKENS["WH"])
    expect("WH", "查询库存余额", (status, body, {}))
    before_on_hand = body["data"]["qtyOnHand"]

    d = detail(order_id, TOKENS["WH"])
    status, body, _ = call("POST", "/orders/%s/parts/reservations" % order_id, TOKENS["WH"], body={
        "items": [{"partId": part_id, "qty": 2}], "expectedVersion": d["version"], "requestId": rid("rsv")
    }, headers={"Idempotency-Key": idem()})
    expect("WH", "预留配件 qty=2", (status, body, {}))

    status, body, _ = call("POST", "/orders/%s/diagnoses" % order_id, TOKENS["WH"], body={
        "requestId": rid("whdx"), "faultType": "x", "result": "REPAIRABLE", "suggestedAction": "x"
    }, headers={"Idempotency-Key": idem()})
    record("WH", "反例：仓管不能写诊断", status == 403, "HTTP %s" % status)
    status, body, _ = call("POST", "/orders/%s/qc" % order_id, TOKENS["WH"], body={
        "requestId": rid("whqc"), "items": []
    }, headers={"Idempotency-Key": idem()})
    record("WH", "反例：仓管不能做质检", status == 403, "HTTP %s" % status)
    status, body, _ = call("POST", "/approvals", TOKENS["WH"], body={
        "bizType": 3, "bizId": 1, "decision": 1
    })
    record("WH", "反例：仓管不能审批退款", status == 403, "HTTP %s" % status)

    # ================================================================ TECH 消耗 + 退回 + 维修
    status, body, _ = call("POST", "/orders/%s/parts/consumptions" % order_id, TOKENS["TECH"], body={
        "items": [{"partId": part_id, "qty": 1}], "requestId": rid("cons")
    }, headers={"Idempotency-Key": idem()})
    expect("TECH", "消耗配件 qty=1", (status, body, {}))

    status, body, _ = call("POST", "/orders/%s/parts/returns" % order_id, TOKENS["WH"], body={
        "items": [{"partId": part_id, "qty": 1}], "reasonCode": 3, "reasonNote": "错件退回",
        "requestId": rid("ret")
    }, headers={"Idempotency-Key": idem()})
    expect("WH", "退回未用件（入库 +1）", (status, body, {}))

    d = detail(order_id, TOKENS["WH"])
    status, body, _ = call("POST", "/orders/%s/parts/releases" % order_id, TOKENS["WH"], body={
        "items": [{"partId": part_id, "qty": 1}], "reasonCode": 1, "requestId": rid("rel")
    }, headers={"Idempotency-Key": idem()})
    expect("WH", "释放剩余预留（不留未结预留）", (status, body, {}))

    status, body, _ = call("GET", "/parts/%s/stock" % part_id, TOKENS["WH"])
    after_on_hand = body["data"]["qtyOnHand"]
    record("WH", "库存变化可核对（消耗 1 + 退回 1 = 净 0）",
           before_on_hand == after_on_hand and body["data"]["qtyReserved"] == "0.00",
           "before=%s after=%s reserved=%s" % (before_on_hand, after_on_hand, body["data"]["qtyReserved"]))

    d = detail(order_id, TOKENS["TECH"])
    status, body, _ = act(order_id, TOKENS["TECH"], "COMPLETE_REPAIR", {"repairNote": "更换尾插排线并校准"}, d["version"])
    expect("TECH", "维修完成 COMPLETE_REPAIR（40→50）", (status, body, {}))

    status, body, _ = call("POST", "/orders/%s/qc" % order_id, TOKENS["TECH"], body={"requestId": rid("tqc")})
    record("TECH", "反例：技师不能提交质检", status == 403, "HTTP %s" % status)

    # ================================================================ QC 质检
    status, body, _ = call("POST", "/orders/%s/qc" % order_id, TOKENS["QC"], body={
        "requestId": rid("qc"),
        "items": [
            {"checkCode": "APPEARANCE", "checkName": "外观", "expected": "无划痕", "actual": "正常", "conclusion": 1},
            {"checkCode": "FUNCTION", "checkName": "功能", "expected": "充电正常", "actual": "快充正常", "conclusion": 1},
            {"checkCode": "BATTERY", "checkName": "电池", "expected": "健康度>=80%", "actual": "92%", "conclusion": 1},
            {"checkCode": "SCREEN", "checkName": "屏幕", "expected": "无坏点", "actual": "正常", "conclusion": 1},
        ],
    }, headers={"Idempotency-Key": idem()})
    expect("QC", "提交质检（4 项必检齐全）", (status, body, {}))
    qc_id = data((status, body, {}))["qcCheckId"]
    record("QC", "质检结果由服务端派生为 PASSED", data((status, body, {}))["result"] == 1,
           "result=%s label=%s" % (data((status, body, {}))["result"], data((status, body, {}))["resultLabel"]))

    d = detail(order_id, TOKENS["QC"])
    status, body, _ = act(order_id, TOKENS["QC"], "PASS_QC", {"qcCheckId": qc_id}, d["version"])
    expect("QC", "质检通过 PASS_QC（50→60）", (status, body, {}))

    status, body, _ = call("POST", "/orders/%s/diagnoses" % order_id, TOKENS["QC"], body={
        "requestId": rid("qcdx"), "faultType": "x", "result": "REPAIRABLE", "suggestedAction": "x"
    }, headers={"Idempotency-Key": idem()})
    record("QC", "反例：质检不能改诊断", status == 403, "HTTP %s" % status)

    # ================================================================ 报告 + CS 交付
    d = detail(order_id, TOKENS["CS"])
    status, body, _ = call("POST", "/orders/%s/reports" % order_id, TOKENS["CS"], body={
        "requestId": rid("rp"), "expectedVersion": d["version"]
    }, headers={"Idempotency-Key": idem()})
    expect("CS", "生成报告草稿", (status, body, {}))
    report_id = data((status, body, {}))["reportId"]

    status, body, _ = call("POST", "/orders/%s/reports/%s/issue" % (order_id, report_id), TOKENS["QC"],
                           body={}, headers={"Idempotency-Key": idem()})
    expect("QC", "签发报告（快照冻结）", (status, body, {}))

    signature_id = upload_signature(TOKENS["CS"], order_id)
    record("CS", "上传交付签名附件", bool(signature_id), "attachmentId=%s" % signature_id)

    d = detail(order_id, TOKENS["CS"])
    record("CS", "交付前应收为 0（特批在保）", d["receivableAmount"] == "0.00",
           "receivable=%s" % d["receivableAmount"])
    # 客户已预付 226 元；交付时按特批在保确认应收 0，差额 50 元走售后 refund（FIN 审批）。
    status, body, _ = act(order_id, TOKENS["CS"], "DELIVER", {
        "receiverName": "流程客户",
        "receiverPhone": "139%08d" % int(STAMP),
        "signatureAttachmentId": signature_id,
        "paidAmount": "226.00",
    }, d["version"])
    expect("CS", "交付 DELIVER（60→70，记录实收）", (status, body, {}))
    d = detail(order_id, TOKENS["CS"])
    record("CS", "交付后进入终态并写入质保到期",
           d["statusCode"] == 70 and d["warrantyEndAt"] is not None,
           "status=%s warrantyEndAt=%s" % (d["statusCode"], d["warrantyEndAt"]))

    # ================================================================ FIN 退款审批 + 字段边界
    status, body, _ = call("POST", "/after-sales-cases", admin, body={
        "orderId": order_id, "type": "REFUND", "reason": "客户对检测费有异议，申请退款",
        "refundAmount": "50.00", "requestId": rid("case")
    }, headers={"Idempotency-Key": idem()})
    expect("FIN", "创建退款售后事件（ADMIN 发起，需双权限）", (status, body, {}))
    case_id = data((status, body, {}))["caseId"]

    # 售后状态机要求先受理（OPEN → PROCESSING），再关闭
    status, body, _ = call("POST", "/after-sales-cases/%s/actions" % case_id, admin, body={
        "action": "START", "requestId": rid("start")
    }, headers={"Idempotency-Key": idem()})
    expect("FIN", "受理退款事件（OPEN→PROCESSING）", (status, body, {}))

    status, body, _ = call("POST", "/approvals", TOKENS["FIN"], body={
        "bizType": 3, "bizId": case_id, "decision": 1, "comment": "同意退款 50 元"
    })
    expect("FIN", "审批退款（bizType=3）", (status, body, {}))
    refund_approval_id = data((status, body, {}))["approvalId"]

    status, body, _ = call("POST", "/after-sales-cases/%s/actions" % case_id, admin, body={
        "action": "CLOSE", "closeNote": "退款已完成", "approvalId": refund_approval_id, "requestId": rid("close")
    }, headers={"Idempotency-Key": idem()})
    expect("FIN", "退款事件关闭（ADMIN 执行，消费审批）", (status, body, {}))

    status, body, _ = call("GET", "/orders/%s" % order_id, TOKENS["FIN"])
    record("FIN", "财务可见工单，但客户手机号仍脱敏",
           status == 200 and "****" in (body["data"]["customer"]["phoneMasked"] or ""),
           "phoneMasked=%s" % body["data"]["customer"].get("phoneMasked"))

    status, body, _ = call("GET", "/admin/users?current=1&size=1", TOKENS["FIN"])
    record("FIN", "反例：财务不能读员工账户", status == 403, "HTTP %s" % status)
    status, body, _ = call("POST", "/orders/%s/parts/reservations" % order_id, TOKENS["FIN"], body={
        "items": [{"partId": part_id, "qty": 1}], "requestId": rid("finrsv")
    }, headers={"Idempotency-Key": idem()})
    record("FIN", "反例：财务不能动库存", status == 403, "HTTP %s" % status)
    status, body, _ = call("POST", "/orders/%s/diagnoses" % order_id, TOKENS["FIN"], body={
        "requestId": rid("findx"), "faultType": "x", "result": "REPAIRABLE", "suggestedAction": "x"
    }, headers={"Idempotency-Key": idem()})
    record("FIN", "反例：财务不能写诊断", status == 403, "HTTP %s" % status)

    # ================================================================ 时间线（业务审计）
    tl = timeline(order_id, TOKENS["MGR"])
    actions = [item["action"] for item in tl]
    expected_actions = ["ORDER_CREATE", "START_DIAGNOSIS", "SUBMIT_DIAGNOSIS", "CONFIRM_QUOTE",
                        "COMPLETE_REPAIR", "PASS_QC", "DELIVER"]
    record("ALL", "状态流水完整（7 个关键动作）",
           all(code in actions for code in expected_actions),
           "actions=%s" % ",".join(actions))

    status, body, _ = call("GET", "/admin/audit-logs?action=auth.login&current=1&size=50", admin)
    actors = {row["actor"] for row in body["data"]["records"]} if status == 200 else set()
    record("ALL", "登录审计覆盖各岗位",
           {"role_mgr", "role_cs", "role_tech", "role_qc", "role_fin", "role_wh"}.issubset(actors),
           "actors=%s" % sorted(actors))

    # ---------------------------------------------------------------- 汇总
    passed = sum(1 for r in RESULTS if r["pass"])
    total = len(RESULTS)
    os.makedirs("_logs/p6r2", exist_ok=True)
    with open("_logs/p6r2/role-flows-result.json", "w", encoding="utf-8") as fp:
        json.dump({
            "base": BASE,
            "orderId": order_id,
            "orderNo": order_no,
            "passed": passed,
            "total": total,
            "results": RESULTS,
        }, fp, ensure_ascii=False, indent=2)
    print("\n七角色业务闭环：%d/%d" % (passed, total))
    return 0 if passed == total else 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as ex:
        import traceback
        traceback.print_exc()
        print("[ABORT] %s" % ex, file=sys.stderr)
        sys.exit(2)
