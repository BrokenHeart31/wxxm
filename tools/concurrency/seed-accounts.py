#!/usr/bin/env python
# =============================================================================
# seed-accounts.py —— Round-4 验收账号置备（走**真实管理接口**，不直接改库）
#
# 为什么要走接口：账号/网点/角色是系统能力，用 SQL 塞进去等于跳过被验收的对象本身。
# 这里用 admin 登录 → POST /admin/branches → POST /admin/users，失败即报错（不静默）。
#
# 用法：
#   python tools/concurrency/seed-accounts.py --base http://127.0.0.1:8091
#     依赖环境变量 WXXM_DEV_PASSWORD（admin 口令）与 WXXM_DEV_NEW_PASSWORD（新建账号口令）
# =============================================================================
import argparse
import json
import os
import sys
import urllib.error
import urllib.request

def call(base, path, method="GET", body=None, token=None):
    data = None if body is None else json.dumps(body).encode("utf-8")
    req = urllib.request.Request(base + path, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8") or "{}")
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw}

def rows(body):
    """列表接口两种形态都兼容：data 直接是数组，或 data={records:[...]}。"""
    data = body.get("data")
    if isinstance(data, list):
        return data
    if isinstance(data, dict):
        return data.get("records") or data.get("list") or []
    return []

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://127.0.0.1:8091")
    args = ap.parse_args()
    base = args.base

    admin_pw = os.environ.get("WXXM_DEV_PASSWORD")
    new_pw = os.environ.get("WXXM_DEV_NEW_PASSWORD") or admin_pw
    if not admin_pw or not new_pw:
        print("[FAIL] 缺少 WXXM_DEV_PASSWORD / WXXM_DEV_NEW_PASSWORD", file=sys.stderr)
        return 2

    status, body = call(base, "/api/auth/login", "POST", {"username": "admin", "password": admin_pw})
    if status != 200 or body.get("code") != 0:
        print(f"[FAIL] admin 登录失败 {status} {body}", file=sys.stderr)
        return 1
    token = body["data"]["accessToken"]
    print(f"[OK] admin 登录成功 branchId={body['data']['user']['branchId']}")

    # --- 网点 ---
    branches = {}
    status, body = call(base, "/api/admin/branches?current=1&size=50", token=token)
    if status == 200:
        branches = {r["code"]: r["id"] for r in rows(body)}
    if "BR2" not in branches:
        status, body = call(base, "/api/admin/branches", "POST", {"code": "BR2", "name": "城东网点"}, token)
        if status != 200 or body.get("code") != 0:
            print(f"[FAIL] 建网点失败 {status} {body}", file=sys.stderr)
            return 1
        branches["BR2"] = body["data"]["id"]
        print(f"[OK] 新建网点 BR2 id={branches['BR2']}")
    else:
        print(f"[SKIP] 网点 BR2 已存在 id={branches['BR2']}")

    status, body = call(base, "/api/admin/branches?current=1&size=50", token=token)
    branches = {r["code"]: r["id"] for r in rows(body)}
    if "MAIN" not in branches:
        print("[FAIL] 找不到 MAIN 网点", file=sys.stderr)
        return 1
    print(f"[OK] 网点清单 {branches}")

    # --- 账号 ---
    wanted = [
        ("cs02", "城东客服", "CS", "BR2"),
        ("mgr02", "城东经理", "MGR", "BR2"),
        ("fin01", "财务专员", "FIN", "MAIN"),
        ("wh01", "仓管专员", "WH", "MAIN"),
    ]
    created = {}
    for username, real_name, role, branch in wanted:
        status, body = call(base, f"/api/admin/users?current=1&size=50", token=token)
        exists = any(u["username"] == username for u in rows(body)) if status == 200 else False
        if exists:
            print(f"[SKIP] 账号 {username} 已存在")
            continue
        status, body = call(base, "/api/admin/users", "POST", {
            "username": username,
            "realName": real_name,
            "phone": None,
            "branchId": branches[branch],
            "roleCodes": [role],
            "password": new_pw,
        }, token)
        if status != 200 or body.get("code") != 0:
            print(f"[FAIL] 建账号 {username} 失败 {status} {body}", file=sys.stderr)
            return 1
        created[username] = body["data"]["id"]
        print(f"[OK] 新建账号 {username} role={role} branch={branch} id={body['data']['id']}")

    print(json.dumps({"branches": branches, "created": created}, ensure_ascii=False))
    return 0

if __name__ == "__main__":
    sys.exit(main())
