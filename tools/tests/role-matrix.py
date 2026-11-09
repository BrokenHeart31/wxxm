#!/usr/bin/env python3
"""七角色权限矩阵验收（P6 第一轮）。

设计原则：
  · 期望值**来自数据库真实授权**（/admin/roles 返回的 permissions），不是硬编码在本文件里；
  · 每个角色都打真实 HTTP：允许的接口必须 200，缺少权限码的必须 403（后端拒绝，不是前端隐藏）；
  · 跨网点：分支受限角色访问网点 2 的工单必须 403，MGR/ADMIN 必须 200；
  · 停用：停用后旧令牌在 5 秒级窗口后必须失效（401），且不能重新登录。

环境变量：
  WXXM_QA_BASE      默认 http://127.0.0.1:18095/api
  WXXM_DEV_PASSWORD 管理员（admin）口令
  WXXM_ROLE_MATRIX_PASSWORD 七个测试账号的统一口令（不写进仓库）
"""
import json
import os
import sys
import time
import urllib.error
import urllib.request

BASE = os.environ.get("WXXM_QA_BASE", "http://127.0.0.1:18095/api")
ADMIN_PW = os.environ["WXXM_DEV_PASSWORD"]
ROLE_PW = os.environ["WXXM_ROLE_MATRIX_PASSWORD"]
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))

ROLES = [
    ("ADMIN", "role_admin", "系统管理员"),
    ("MGR", "role_mgr", "网点经理"),
    ("CS", "role_cs", "客服"),
    ("TECH", "role_tech", "技师"),
    ("QC", "role_qc", "质检"),
    ("FIN", "role_fin", "财务"),
    ("WH", "role_wh", "仓管"),
]

# 接口 -> 需要的权限码（与后端 @PreAuthorize 一致）
ENDPOINTS = [
    ("GET", "/orders?current=1&size=1", "order:read"),
    ("GET", "/customers?current=1&size=1", "customer:read"),
    ("GET", "/parts?current=1&size=1", "part:read"),
    ("GET", "/knowledge/documents?current=1&size=1", "kb:read"),
    ("GET", "/admin/users?current=1&size=1", "sys:user:read"),
    ("GET", "/assistant/admin/stats", "assistant:admin"),
]

RESULTS = []


def user_version(user_id, token):
    """读取账号当前 row_version（V18 起改角色/资料必须带 expectedVersion）。"""
    status, body = call("GET", f"/admin/users/{user_id}", token)
    if status != 200 or body.get("code") != 0:
        raise RuntimeError(f"读账号版本失败 {user_id}: {body.get('msg')}")
    return body["data"]["version"]


def call(method, path, token=None, body=None, timeout=60):
    url = BASE + path
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = json.dumps(body, ensure_ascii=False).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with OPENER.open(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8") or "{}")
    except urllib.error.HTTPError as ex:
        raw = ex.read().decode("utf-8", "replace")
        try:
            return ex.code, json.loads(raw)
        except Exception:
            return ex.code, {"__raw": raw}
    except Exception as ex:  # 连接失败
        return 0, {"__error": str(ex)}


def record(rid, name, ok, detail):
    RESULTS.append({"id": rid, "name": name, "pass": bool(ok), "detail": detail})
    print("%-10s %-42s %s  %s" % (rid, name[:42], "PASS" if ok else "FAIL", detail))


def login(username, password):
    status, body = call("POST", "/auth/login", body={"username": username, "password": password})
    if status == 200 and body.get("code") == 0:
        return body["data"]["accessToken"], body["data"]
    return None, body


def main():
    admin_token, _ = login("admin", ADMIN_PW)
    if not admin_token:
        print("管理员登录失败，终止")
        return 1

    # ---- 1) 角色权限矩阵（来自数据库真实授权）
    status, body = call("GET", "/admin/roles", admin_token)
    if status != 200 or body.get("code") != 0:
        print("读取角色矩阵失败：", status, body)
        return 1
    role_perms = {r["code"]: set(r["permissions"]) for r in body["data"]}
    role_ids = {r["code"]: r for r in body["data"]}

    # ---- 2) 七个测试账号（幂等创建）
    status, page = call("GET", "/admin/users?size=100", admin_token)
    existing = {u["username"]: u for u in (page.get("data", {}).get("records") or [])}
    branch_id = 1
    accounts = {}
    for code, username, real_name in ROLES:
        if username in existing:
            accounts[code] = existing[username]
            continue
        status, created = call("POST", "/admin/users", admin_token, {
            "username": username, "realName": real_name, "phone": None,
            "branchId": branch_id, "roleCodes": [code], "password": ROLE_PW,
        })
        if status != 200 or created.get("code") != 0:
            record("ACC-" + code, "创建测试账号 " + username, False, f"{status} {created}")
            continue
        accounts[code] = created["data"]
        record("ACC-" + code, "创建测试账号 " + username, True, f"id={created['data']['id']}")

    # ---- 3) 逐角色：登录 / 菜单权限 / 允许接口 / 拒绝接口
    for code, username, _ in ROLES:
        token, payload = login(username, ROLE_PW)
        record(f"LOGIN-{code}", f"{code} 登录", token is not None, "200" if token else str(payload))
        if not token:
            continue

        status, me = call("GET", "/auth/me", token)
        me_data = me.get("data") or {}
        perms = set(me_data.get("perms") or me_data.get("permissions") or [])
        expected = role_perms.get(code, set())
        record(f"ME-{code}", f"{code} /auth/me 权限与角色一致", status == 200 and perms == expected,
               f"http={status} perms={len(perms)} expected={len(expected)}")

        for method, path, perm in ENDPOINTS:
            status, _ = call(method, path, token)
            allowed = perm in expected
            want = 200 if allowed else 403
            record(f"API-{code}-{perm}", f"{code} {'允许' if allowed else '拒绝'} {permit_short(path)}",
                   status == want, f"http={status} want={want} perm={'有' if allowed else '无'}")

    # ---- 4) 跨网点（网点 2 的工单 9991099；分支受限角色 403，MGR/ADMIN 200）
    for code in ("ADMIN", "MGR", "TECH", "CS", "QC", "WH", "FIN"):
        token, _ = login(dict((c, u) for c, u, _ in ROLES)[code], ROLE_PW)
        if not token:
            continue
        status, body = call("GET", "/orders/9991099", token)
        # FIN 是"全网点只读"（OrderAccessGuard 的显式口径），可跨网点读、不可写
        wide = code in ("ADMIN", "MGR", "FIN")
        want = 200 if wide else 403
        record(f"XBR-{code}", f"{code} 跨网点读工单", status == want, f"http={status} want={want}")

    # ---- 5) 管理员守卫
    admin_row = next((u for u in (page.get("data", {}).get("records") or []) if u["username"] == "admin"), None)
    if admin_row:
        status, body = call("PUT", f"/admin/users/{admin_row['id']}/status", admin_token, {"enabled": False})
        record("GUARD-self-off", "不能停用自己", body.get("code") == 400, f"{status} {body.get('msg')}")
        status, body = call("PUT", f"/admin/users/{admin_row['id']}/roles", admin_token,
                            {"roleCodes": ["TECH"], "expectedVersion": user_version(admin_row["id"], admin_token)})
        record("GUARD-self-role", "不能改自己的角色", body.get("code") in (400, 403), f"{status} {body.get('msg')}")

    status, body = call("POST", "/admin/users", admin_token, {
        "username": "role_tech", "realName": "重复", "phone": None,
        "branchId": 1, "roleCodes": ["TECH"], "password": ROLE_PW})
    record("GUARD-dup", "登录名重复被拒绝", body.get("code") == 400, f"{status} {body.get('msg')}")

    status, body = call("POST", "/admin/users", admin_token, {
        "username": "role_bad_pwd", "realName": "弱口令", "phone": None,
        "branchId": 1, "roleCodes": ["TECH"], "password": "12345678"})
    record("GUARD-pwd", "弱口令被拒绝", body.get("code") == 400, f"{status} {body.get('msg')}")

    # ---- 6) 停用 → 旧令牌失效（5 秒级窗口）
    wh = accounts.get("WH")
    if wh:
        token, _ = login("role_wh", ROLE_PW)
        status, body = call("PUT", f"/admin/users/{wh['id']}/status", admin_token, {"enabled": False})
        record("OFF-1", "停用仓管账号", body.get("code") == 0, f"{status} {body.get('msg')}")
        time.sleep(6)
        status, _ = call("GET", "/orders?current=1&size=1", token)
        record("OFF-2", "停用后旧令牌失效（≤5s 窗口）", status == 401, f"http={status}")
        token2, body = login("role_wh", ROLE_PW)
        record("OFF-3", "停用后不能重新登录", token2 is None, str(body.get("code")))
        # 恢复启用，避免影响后续轮次
        call("PUT", f"/admin/users/{wh['id']}/status", admin_token, {"enabled": True})

    # ---- 7) 重置口令 → 新口令可登录、旧口令失效
    cs = accounts.get("CS")
    if cs:
        new_pw = ROLE_PW + "x9"
        status, body = call("POST", f"/admin/users/{cs['id']}/password-reset", admin_token, {"newPassword": new_pw})
        record("PWD-1", "重置口令成功", body.get("code") == 0, f"{status}")
        token_old, _ = login("role_cs", ROLE_PW)
        record("PWD-2", "旧口令失效", token_old is None, "denied")
        token_new, _ = login("role_cs", new_pw)
        record("PWD-3", "新口令可登录", token_new is not None, "ok")
        call("POST", f"/admin/users/{cs['id']}/password-reset", admin_token, {"newPassword": ROLE_PW})

    # ---- 8) 审计与系统状态
    status, body = call("GET", "/admin/audit-logs?size=50", admin_token)
    actions = {r["action"] for r in (body.get("data", {}).get("records") or [])}
    expected_actions = {"sys.user.create", "sys.user.status", "sys.user.password_reset"}
    record("AUD-1", "管理动作已落审计", expected_actions.issubset(actions), f"actions={sorted(actions)[:6]}")

    status, body = call("GET", "/admin/system/status", admin_token)
    data = body.get("data") or {}
    runtime = data.get("runtime") or {}
    config = data.get("config") or []
    leaked = [c for c in config if c.get("sensitive") and c.get("value") not in ("已配置", "未配置")]
    record("SYS-1", "系统状态可读且不含密钥", status == 200 and not leaked,
           f"http={status} items={len(config)} leaked={len(leaked)}")
    record("SYS-2", "运行状态来自真实连接", bool(runtime.get("dbSchema")) and bool(runtime.get("schemaVersion")),
           f"schema={runtime.get('dbSchema')} v={runtime.get('schemaVersion')}")

    # ---- 9) 角色分配（给 MGR 加 QC，再还原）验证角色即时生效
    mgr = accounts.get("MGR")
    if mgr:
        status, body = call("PUT", f"/admin/users/{mgr['id']}/roles", admin_token,
                            {"roleCodes": ["MGR", "QC"], "expectedVersion": user_version(mgr["id"], admin_token)})
        ok = body.get("code") == 0 and set(body["data"]["roles"]) == {"MGR", "QC"}
        record("ROLE-1", "角色整体替换生效", ok, f"{status} roles={body.get('data', {}).get('roles')}")
        status, body = call("PUT", f"/admin/users/{mgr['id']}/roles", admin_token,
                            {"roleCodes": ["MGR"], "expectedVersion": user_version(mgr["id"], admin_token)})
        record("ROLE-2", "角色还原", body.get("code") == 0, str(body.get("data", {}).get("roles")))

    failed = [r for r in RESULTS if not r["pass"]]
    print("\n%d checks, %d failed" % (len(RESULTS), len(failed)))
    for r in failed:
        print("  FAIL", r["id"], r["name"], "::", r["detail"])
    out_dir = os.environ.get("WXXM_QA_OUT", "_logs/p6r1")
    os.makedirs(out_dir, exist_ok=True)
    with open(os.path.join(out_dir, "role-matrix-result.json"), "w", encoding="utf-8") as fh:
        json.dump(RESULTS, fh, ensure_ascii=False, indent=2)
    return 0 if not failed else 2


def permit_short(path):
    return path.split("?")[0]


if __name__ == "__main__":
    sys.exit(main())
