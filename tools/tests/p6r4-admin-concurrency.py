#!/usr/bin/env python3
"""最后管理员并发保护验证（P6 第四轮 / `T-P620` / P0-1）。

验证目标（对应任务书 §3.4）：
  1. 两名管理员同时停用对方；
  2. 一名停用、一名降级；
  3. 两名管理员同时被降级；
  4. 停用与角色调整同时发生；
  5. 两个独立应用实例（请求分别打到 A / B）；
  6. 10 次重复并发压力；
  7. 数据库锁等待（第三方会话先占住 ADMIN 行锁，请求必须等待而不是绕过）；
  8. 事务回滚（被拒绝的请求不得留下状态/代次变更）。

不变量：任何时刻 `COUNT(在用 ADMIN) >= 1`；同一轮并发里**最多一个**请求成功；
审计只记真实结果（成功 1 条 OK，拒绝 1 条 DENIED）。

环境变量（全部由 `_logs/env-local.sh` + `_logs/p6r4.env` 提供，口令不落盘、不回显）：
  WXXM_QA_BASE_A / WXXM_QA_BASE_B   两个实例的 /api 根地址
  WXXM_DEV_PASSWORD                 管理员 admin 口令
  WXXM_DB_NAME / WXXM_DB_USER / WXXM_DB_PASSWORD / MYSQL_BIN   只读断言用
"""
import json
import os
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

BASE_A = os.environ.get("WXXM_QA_BASE_A", "http://127.0.0.1:18196/api")
BASE_B = os.environ.get("WXXM_QA_BASE_B", "http://127.0.0.1:18197/api")
ADMIN_PW = os.environ["WXXM_DEV_PASSWORD"]
DB_NAME = os.environ["WXXM_DB_NAME"]
DB_USER = os.environ["WXXM_DB_USER"]
DB_PW = os.environ["WXXM_DB_PASSWORD"]
MYSQL_BIN = os.environ.get("MYSQL_BIN", "/d/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe")
NEW_USER_PW = "P0guard#2026x"

OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
RESULTS = []
STAMP = str(int(time.time()))[-5:]
SEQ = [0]


def nxt():
    SEQ[0] += 1
    return SEQ[0]


def call(base, method, path, token=None, body=None, timeout=120):
    url = base + urllib.parse.quote(path, safe="/?=&%")
    hdrs = {}
    if token:
        hdrs["Authorization"] = "Bearer " + token
    data = None
    if body is not None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        hdrs["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=hdrs, method=method)
    try:
        with OPENER.open(req, timeout=timeout) as resp:
            text = resp.read().decode("utf-8") or "{}"
            return resp.status, json.loads(text)
    except urllib.error.HTTPError as ex:
        text = ex.read().decode("utf-8", "replace")
        try:
            return ex.code, json.loads(text)
        except Exception:
            return ex.code, {"__raw": text}
    except Exception as ex:
        return 0, {"__error": str(ex)}


def sql(query):
    env = dict(os.environ)
    env["MYSQL_PWD"] = DB_PW
    out = subprocess.run(
        [MYSQL_BIN, "-h", "127.0.0.1", "-u", DB_USER, "-N", "-B", DB_NAME, "-e", query],
        capture_output=True, text=True, env=env, timeout=60)
    if out.returncode != 0:
        raise RuntimeError("SQL 失败: %s" % (out.stderr.strip()[:300],))
    return out.stdout.strip()


def active_admins():
    row = sql("""
        SELECT COUNT(DISTINCT u.id)
          FROM sys_user u
          JOIN sys_user_role ur ON ur.user_id = u.id
          JOIN sys_role r ON r.id = ur.role_id AND r.status = 1
         WHERE u.deleted_at IS NULL AND u.status = 1 AND r.code = 'ADMIN'
    """)
    return int(row)


def audit_marker():
    return int(sql("SELECT COALESCE(MAX(id),0) FROM sys_audit_log"))


def audit_since(marker):
    rows = sql("""
        SELECT result, COUNT(*) FROM sys_audit_log
         WHERE id > %d AND action IN ('sys.user.status','sys.user.roles')
         GROUP BY result
    """ % marker)
    out = {}
    for line in rows.splitlines():
        parts = line.split("\t")
        if len(parts) == 2:
            out[parts[0]] = int(parts[1])
    return out


def record(name, ok, detail):
    RESULTS.append({"case": name, "pass": bool(ok), "detail": detail})
    print("%-52s %s  %s" % (name[:52], "PASS" if ok else "FAIL", str(detail)[:170]))
    return ok


def login(username, base, password=None):
    status, body = call(base, "POST", "/auth/login",
                        body={"username": username, "password": password or NEW_USER_PW})
    if status == 200 and body.get("code") == 0:
        return body["data"]["accessToken"], body["data"]["user"]["id"]
    raise RuntimeError("登录失败 %s @%s: HTTP %s %s" % (username, base, status, body.get("msg")))


def ensure_admin(username, base, token_admin):
    """创建一个启用状态的 ADMIN；已存在则复用并确保启用 + 有 ADMIN 角色。"""
    status, body = call(base, "POST", "/admin/users", token_admin, {
        "username": username, "realName": "并发验证" + username[-4:], "branchId": 1,
        "roleCodes": ["ADMIN"], "password": NEW_USER_PW,
    })
    if status == 200 and body.get("code") == 0:
        return body["data"]["id"]
    if body.get("code") == 400 and "已存在" in str(body.get("msg")):
        uid = int(sql("SELECT id FROM sys_user WHERE username='%s'" % username))
        set_roles(base, token_admin, uid, ["ADMIN"])
        set_status(base, token_admin, uid, True)
        return uid
    raise RuntimeError("创建管理员失败 %s: %s %s" % (username, status, body))


def user_version(base, token, uid):
    """读取账号当前 row_version（V18 起改角色必须带 expectedVersion）。"""
    status, body = call(base, "GET", "/admin/users/%d" % uid, token)
    if status != 200 or body.get("code") != 0:
        raise RuntimeError("读账号版本失败 %s: %s" % (uid, body.get("msg")))
    return (body.get("data") or {}).get("version", 0)


def set_roles(base, token, uid, roles):
    return call(base, "PUT", "/admin/users/%d/roles" % uid, token,
                {"roleCodes": roles, "expectedVersion": user_version(base, token, uid)})


def set_status(base, token, uid, enabled):
    return call(base, "PUT", "/admin/users/%d/status" % uid, token, {"enabled": enabled})


def race(fn_a, fn_b):
    """两个请求尽可能同时发出（屏障 + 线程），返回 (resp_a, resp_b)。"""
    barrier = threading.Barrier(2)
    box = {}

    def run(key, fn, base):
        barrier.wait()
        box[key] = fn(base)

    t1 = threading.Thread(target=run, args=("a", fn_a, BASE_A))
    t2 = threading.Thread(target=run, args=("b", fn_b, BASE_B))
    t1.start()
    t2.start()
    t1.join()
    t2.join()
    return box.get("a"), box.get("b")


def ok(resp):
    return resp is not None and resp[0] == 200 and (resp[1] or {}).get("code") == 0


def summarize(resp):
    if resp is None:
        return "no-response"
    return "HTTP %s code=%s msg=%s" % (resp[0], (resp[1] or {}).get("code"), (resp[1] or {}).get("msg"))


def main():
    admin_token, admin_id = login("admin", BASE_A, ADMIN_PW)
    print("primary admin id=%s  active_admins=%d" % (admin_id, active_admins()))
    record("基线：全新库只有 1 名在用管理员", active_admins() == 1, "active=%d" % active_admins())

    failures = 0

    # ---------------------------------------------------------------- 场景组
    for round_no in range(1, 11):
        u2_name = "p0a%s%02d" % (STAMP, round_no)
        u3_name = "p0b%s%02d" % (STAMP, round_no)
        u2 = ensure_admin(u2_name, BASE_A, admin_token)
        u3 = ensure_admin(u3_name, BASE_A, admin_token)
        tok2, _ = login(u2_name, BASE_A)
        tok3, _ = login(u3_name, BASE_B)

        # 降到"恰好两名管理员"：u2 把 primary 降级为 MGR
        st = set_roles(BASE_A, tok2, admin_id, ["MGR"])
        if not ok(st):
            record("轮次%d 前置：primary 降级" % round_no, False, summarize(st))
            failures += 1
            continue

        marker = audit_marker()
        before = active_admins()
        # 场景：u2 停用 u3，u3 停用 u2（跨实例）
        ra, rb = race(lambda b: set_status(b, tok2, u3, False),
                      lambda b: set_status(b, tok3, u2, False))
        after = active_admins()
        successes = int(ok(ra)) + int(ok(rb))
        audit = audit_since(marker)
        passed = (before == 2 and successes == 1 and after >= 1
                  and audit.get("OK", 0) == 1 and audit.get("DENIED", 0) == 1)
        record("轮次%d 互停（跨实例 A/B）" % round_no, passed,
               "before=%d after=%d success=%d audit=%s | %s | %s"
               % (before, after, successes, audit, summarize(ra), summarize(rb)))
        if not passed:
            failures += 1

        # 恢复：幸存者把 primary 升回 ADMIN，再由 primary 停用两个临时账号
        survivor_tok = tok2 if ok(ra) else tok3
        st = set_roles(BASE_A, survivor_tok, admin_id, ["ADMIN"])
        if not ok(st):
            # 幸存者令牌可能因对手操作被换代次，重新登录一次
            survivor_tok = login(u2_name if ok(ra) else u3_name, BASE_A)[0]
            st = set_roles(BASE_A, survivor_tok, admin_id, ["ADMIN"])
        if not ok(st):
            record("轮次%d 恢复：primary 升回 ADMIN" % round_no, False, summarize(st))
            failures += 1
            continue
        admin_token = login("admin", BASE_A, ADMIN_PW)[0]
        set_status(BASE_A, admin_token, u3, False)
        set_status(BASE_A, admin_token, u2, False)
        if active_admins() != 1:
            record("轮次%d 恢复：回到 1 名管理员" % round_no, False, "active=%d" % active_admins())
            failures += 1

    # ---------------------------------------------------------------- 组合场景
    def combo(name, fn2, fn3, expect_roles=True):
        u2_name = "p0c%s" % STAMP
        u3_name = "p0d%s" % STAMP
        tok_admin, _ = login("admin", BASE_A, ADMIN_PW)
        u2 = ensure_admin(u2_name, BASE_A, tok_admin)
        u3 = ensure_admin(u3_name, BASE_A, tok_admin)
        t2, _ = login(u2_name, BASE_A)
        t3, _ = login(u3_name, BASE_B)
        st = set_roles(BASE_A, t2, admin_id, ["MGR"])
        if not ok(st):
            # admin 已被降级则先升回
            return record(name, False, "前置失败：" + summarize(st))
        marker = audit_marker()
        before = active_admins()
        ra, rb = race(lambda b: fn2(b, t2, u3), lambda b: fn3(b, t3, u2))
        after = active_admins()
        successes = int(ok(ra)) + int(ok(rb))
        audit = audit_since(marker)
        passed = before == 2 and successes == 1 and after >= 1 and audit.get("OK", 0) == 1
        record(name, passed, "before=%d after=%d success=%d audit=%s | %s | %s"
               % (before, after, successes, audit, summarize(ra), summarize(rb)))
        # 恢复
        survivor = (u2_name if ok(ra) else u3_name)
        try:
            st_tok = login(survivor, BASE_A)[0]
            set_roles(BASE_A, st_tok, admin_id, ["ADMIN"])
        except Exception as ex:
            record(name + " 恢复", False, str(ex))
        tok_admin, _ = login("admin", BASE_A, ADMIN_PW)
        set_status(BASE_A, tok_admin, u3, False)
        set_status(BASE_A, tok_admin, u2, False)
        return passed

    combo("场景：一名停用 + 一名降级",
          lambda b, tok, other: set_status(b, tok, other, False),
          lambda b, tok, other: set_roles(b, tok, other, ["TECH"]))
    combo("场景：两名管理员同时被降级",
          lambda b, tok, other: set_roles(b, tok, other, ["TECH"]),
          lambda b, tok, other: set_roles(b, tok, other, ["QC"]))
    combo("场景：停用与角色调整同时发生",
          lambda b, tok, other: set_status(b, tok, other, False),
          lambda b, tok, other: set_roles(b, tok, other, ["WH"]))

    # ---------------------------------------------------------------- 锁等待
    # 设计说明：不能构造"唯一的那个管理员去停用自己"来测锁等待——自停用在加锁**之前**
    # 就被拒绝（这是刻意的快速失败），根本到不了锁。因此这里用"两名管理员 + 外部会话
    # 先占住 ADMIN 行锁"来证明：请求会**等待**这把锁，而不是绕过去。
    u2_name = "p0lock%s" % STAMP
    tok_admin, _ = login("admin", BASE_A, ADMIN_PW)
    u2 = ensure_admin(u2_name, BASE_A, tok_admin)
    tok2, _ = login(u2_name, BASE_A)
    holder = {}

    def hold_lock():
        env = dict(os.environ)
        env["MYSQL_PWD"] = DB_PW
        holder["proc"] = subprocess.run(
            [MYSQL_BIN, "-h", "127.0.0.1", "-u", DB_USER, DB_NAME, "-e",
             "BEGIN; SELECT id FROM sys_role WHERE code='ADMIN' FOR UPDATE; SELECT SLEEP(1.5); COMMIT;"],
            capture_output=True, text=True, env=env, timeout=30)

    th = threading.Thread(target=hold_lock)
    th.start()
    time.sleep(0.25)
    started = time.time()
    resp = set_status(BASE_A, tok2, admin_id, False)  # u2 停用 primary（合法：还剩 u2）
    elapsed = time.time() - started
    th.join()
    waited = elapsed >= 1.2
    record("场景：数据库行锁被占用时请求必须等待锁（不得绕过）",
           waited and ok(resp) and active_admins() == 1,
           "elapsed=%.2fs http=%s msg=%s active=%d"
           % (elapsed, resp[0], (resp[1] or {}).get("msg"), active_admins()))
    # 恢复：u2 停用 primary 后自己也停了？没有——primary 被停用，u2 仍启用。
    # 先把 primary 启用（u2 是唯一在用管理员，可启用他人），再把角色交回 primary。
    set_status(BASE_A, tok2, admin_id, True)
    set_roles(BASE_A, tok2, admin_id, ["ADMIN"])
    tok_admin, _ = login("admin", BASE_A, ADMIN_PW)
    set_status(BASE_A, tok_admin, u2, False)

    # ---------------------------------------------------------------- 事务回滚
    # 用"互相降级"制造一个**已经拿到锁、然后被拒绝**的事务：
    # 失败方在 replaceRoles（DELETE + INSERT）之前就被守卫拒绝，
    # 因此断言"目标仍持有原角色、审计只有 DENIED"即证明没有半写状态。
    u2_name = "p0rb%s" % STAMP
    u3_name = "p0rc%s" % STAMP
    tok_admin, _ = login("admin", BASE_A, ADMIN_PW)
    u2 = ensure_admin(u2_name, BASE_A, tok_admin)
    u3 = ensure_admin(u3_name, BASE_A, tok_admin)
    tok2, _ = login(u2_name, BASE_A)
    tok3, _ = login(u3_name, BASE_B)
    set_roles(BASE_A, tok2, admin_id, ["MGR"])  # 只剩 u2 / u3 两名管理员
    before_ver = int(sql("SELECT auth_version FROM sys_user WHERE id=%d" % u3))
    marker = audit_marker()
    ra, rb = race(lambda b: set_roles(b, tok2, u3, ["TECH"]),
                  lambda b: set_roles(b, tok3, u2, ["TECH"]))
    loser_target = u2 if ok(ra) else u3  # 失败请求的目标 = 成功方（它必须仍是 ADMIN）
    loser_roles = sql("""
        SELECT GROUP_CONCAT(r.code ORDER BY r.code) FROM sys_user_role ur
          JOIN sys_role r ON r.id = ur.role_id WHERE ur.user_id = %d
    """ % loser_target)
    admin_rows = int(sql("""
        SELECT COUNT(*) FROM sys_user_role ur JOIN sys_role r ON r.id=ur.role_id
         WHERE r.code='ADMIN' AND ur.user_id IN (%d,%d)
    """ % (u2, u3)))
    audit = audit_since(marker)
    record("场景：事务回滚（被拒方角色未被 DELETE、审计只记 DENIED）",
           int(ok(ra)) + int(ok(rb)) == 1 and admin_rows == 1
           and "ADMIN" in (loser_roles or "") and audit.get("DENIED", 0) == 1
           and audit.get("OK", 0) == 1,
           "roles(失败方目标)=%s admin_rows=%d audit=%s | %s | %s"
           % (loser_roles, admin_rows, audit, summarize(ra), summarize(rb)))
    # 恢复
    best = int(sql("""
        SELECT ur.user_id FROM sys_user_role ur JOIN sys_role r ON r.id=ur.role_id
         WHERE r.code='ADMIN' AND ur.user_id IN (%d,%d) LIMIT 1
    """ % (u2, u3)))
    best_name = u2_name if best == u2 else u3_name
    tok_best = login(best_name, BASE_A)[0]
    set_roles(BASE_A, tok_best, admin_id, ["ADMIN"])
    tok_admin, _ = login("admin", BASE_A, ADMIN_PW)
    set_status(BASE_A, tok_admin, u3, False)
    set_status(BASE_A, tok_admin, u2, False)

    final_active = active_admins()
    record("收尾：有效管理员数回到 1", final_active == 1, "active=%d 失败项=%d" % (final_active, failures))

    out_path = os.environ.get("WXXM_QA_OUT", "_logs/p6r4/admin-concurrency.json")
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    with open(out_path, "w", encoding="utf-8") as fh:
        json.dump({"results": RESULTS, "activeAdmins": final_active}, fh, ensure_ascii=False, indent=2)
    failed = [r for r in RESULTS if not r["pass"]]
    print("\n合计 %d 项，失败 %d 项。证据：%s" % (len(RESULTS), len(failed), out_path))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
