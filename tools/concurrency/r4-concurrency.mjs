#!/usr/bin/env node
// =============================================================================
// r4-concurrency.mjs —— Round-4 双实例并发建单驱动（R118 验收）
//
// 目的：用**两个独立 JVM 实例** + **同一隔离库**，验证 ADR-0090 的"一机一单"在真实并发下成立。
//
// 关键设计（为什么不是"发两个 fetch 就完事"）：
//   ① 每个实例一条**预热过的 keep-alive 连接**，避免 TCP 握手抖动掩盖并发窗口；
//   ② 两个请求在**同一个事件循环 tick** 内发出，并记录发送偏差 sendSkewMs（通常 < 0.1ms）；
//   ③ 每轮独立设备（SN 唯一），轮与轮之间没有"上一轮残留活动单"的干扰；
//   ④ 输出 JSONL，逐轮记录 HTTP 状态、业务码、reason、耗时 —— 结果可被脚本复核。
//
// 用法（先启动 8091/8092 两个实例）：
//   node tools/concurrency/r4-concurrency.mjs --scenario s1 --rounds 30 --prefix R4S1
//   node tools/concurrency/r4-concurrency.mjs --scenario s2 --prefix R4S2
//   ...
//   node tools/concurrency/r4-concurrency.mjs --scenario s4 --rounds 10 --prefix R4S4
// =============================================================================
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';

const args = Object.fromEntries(
  process.argv.slice(2).reduce((acc, cur, i, arr) => {
    if (cur.startsWith('--')) acc.push([cur.slice(2), arr[i + 1] && !arr[i + 1].startsWith('--') ? arr[i + 1] : 'true']);
    return acc;
  }, []),
);

const SCENARIO = args.scenario || 's1';
const ROUNDS = Number(args.rounds || 30);
const PREFIX = args.prefix || 'R4S1';
const OUT = args.out || `_logs/r4/conc-${SCENARIO}-${Date.now()}.jsonl`;
const USER_A = args.userA || 'cs01';
const USER_B = args.userB || 'cs01';
const BASE_A = Number(args.portA || 8091);
const BASE_B = Number(args.portB || 8092);
const GAP_MS = Number(args.gap || 0);

const agentA = new http.Agent({ keepAlive: true, maxSockets: 4 });
const agentB = new http.Agent({ keepAlive: true, maxSockets: 4 });

const now = () => Number(process.hrtime.bigint()) / 1e6;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function request(port, agent, { method = 'POST', path: p, headers = {}, body = '' }) {
  return new Promise((resolve) => {
    const started = now();
    const req = http.request(
      {
        host: '127.0.0.1', port, path: p, method, agent,
        headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(body), ...headers },
      },
      (res) => {
        let raw = '';
        res.setEncoding('utf8');
        res.on('data', (c) => (raw += c));
        res.on('end', () => {
          let json = null;
          try { json = JSON.parse(raw); } catch { /* 保留 raw */ }
          resolve({ status: res.statusCode, json, raw, ms: Math.round((now() - started) * 10) / 10 });
        });
      },
    );
    req.on('error', (e) => resolve({ status: 0, json: null, raw: String(e), ms: Math.round((now() - started) * 10) / 10 }));
    req.end(body);
  });
}

async function login(port, agent, username, password) {
  const res = await request(port, agent, {
    path: '/api/auth/login',
    body: JSON.stringify({ username, password }),
  });
  if (res.status !== 200 || res.json?.code !== 0) throw new Error(`login failed ${username}@${port}: ${res.status} ${res.raw}`);
  return res.json.data.accessToken;
}

// 两个请求在同一 tick 内发出；返回发送偏差（毫秒）
function fireBoth(specA, specB) {
  const tA = now();
  const pA = request(BASE_A, agentA, specA);
  const tB = now();
  const pB = request(BASE_B, agentB, specB);
  return Promise.all([pA, pB]).then(([a, b]) => ({ a, b, sendSkewMs: Math.round((tB - tA) * 1000) / 1000 }));
}

function orderBody({ requestId, sn, faultDesc = '并发验收：屏幕闪烁', brand = 'Apple', model = 'iPad Pro 11' }) {
  return JSON.stringify({
    requestId,
    customer: { name: 'R4客户A', phone: '13900000001', type: 1 },
    device: { brand, model, sn, purchaseChannel: '直营店', warrantyMonths: 24 },
    faultDesc,
  });
}

const idem = (tag, i) => `r4-${SCENARIO}-${tag}-${i}-${Math.random().toString(36).slice(2, 8)}`;

const lines = [];
function record(obj) {
  lines.push(obj);
  fs.appendFileSync(OUT, JSON.stringify(obj) + '\n');
}
function summarize(res) {
  const j = res.json || {};
  return {
    http: res.status,
    code: j.code ?? null,
    msg: j.msg ?? null,
    reason: j.data?.reason ?? null,
    orderId: j.data?.id ?? null,
    orderNo: j.data?.orderNo ?? null,
    ms: res.ms,
    raw: res.status === 0 || !j.code ? String(res.raw).slice(0, 200) : undefined,
  };
}

async function runS1(tokenA, tokenB, opts = {}) {
  // 场景 1：设备已存在且无活动单，A/B 同时建单 → 期望 1 成功 + 1 冲突
  // 场景 1b（opts.freshDevice）：设备不存在（全新 SN），两请求同时"建档 + 建单"
  const fresh = !!opts.freshDevice;
  for (let i = 1; i <= ROUNDS; i++) {
    const sn = `${PREFIX}-${String(i).padStart(3, '0')}`;
    const ridA = `r4-${SCENARIO}-a-${i}`;
    const ridB = `r4-${SCENARIO}-b-${i}`;
    const { a, b, sendSkewMs } = await fireBoth(
      { path: '/api/orders', headers: { Authorization: `Bearer ${tokenA}`, 'Idempotency-Key': idem('a', i) }, body: orderBody({ requestId: ridA, sn }) },
      { path: '/api/orders', headers: { Authorization: `Bearer ${tokenB}`, 'Idempotency-Key': idem('b', i) }, body: orderBody({ requestId: ridB, sn }) },
    );
    const A = summarize(a);
    const B = summarize(b);
    const okCount = [A, B].filter((x) => x.http === 200 && x.code === 0).length;
    const conflictCount = [A, B].filter((x) => x.http === 409).length;
    record({
      scenario: SCENARIO, round: i, sn, freshDevice: fresh, sendSkewMs,
      A, B, okCount, conflictCount,
      verdict: okCount === 1 && conflictCount === 1 ? 'PASS' : 'FAIL',
    });
    process.stdout.write(`[${SCENARIO}] #${String(i).padStart(2, '0')} A=${A.http}/${A.code}/${A.reason ?? '-'} ${A.ms}ms  B=${B.http}/${B.code}/${B.reason ?? '-'} ${B.ms}ms  skew=${sendSkewMs}ms  ${okCount === 1 && conflictCount === 1 ? 'PASS' : 'FAIL'}\n`);
  }
}

async function runS4(tokenA, tokenB) {
  // 场景 4：不同设备并发建单互不阻塞 —— 两个请求都应成功，且耗时不出现"排队"特征
  for (let i = 1; i <= ROUNDS; i++) {
    const snA = `${PREFIX}-A-${String(i).padStart(3, '0')}`;
    const snB = `${PREFIX}-B-${String(i).padStart(3, '0')}`;
    const { a, b, sendSkewMs } = await fireBoth(
      { path: '/api/orders', headers: { Authorization: `Bearer ${tokenA}`, 'Idempotency-Key': idem('a', i) }, body: orderBody({ requestId: `r4-${SCENARIO}-a-${i}`, sn: snA }) },
      { path: '/api/orders', headers: { Authorization: `Bearer ${tokenB}`, 'Idempotency-Key': idem('b', i) }, body: orderBody({ requestId: `r4-${SCENARIO}-b-${i}`, sn: snB }) },
    );
    const A = summarize(a), B = summarize(b);
    const ok = A.http === 200 && B.http === 200 && A.code === 0 && B.code === 0;
    record({ scenario: SCENARIO, round: i, snA, snB, sendSkewMs, A, B, okCount: ok ? 2 : 0, conflictCount: 0, verdict: ok ? 'PASS' : 'FAIL' });
    process.stdout.write(`[${SCENARIO}] #${String(i).padStart(2, '0')} A=${A.http}/${A.code} ${A.ms}ms  B=${B.http}/${B.code} ${B.ms}ms  ${ok ? 'PASS' : 'FAIL'}\n`);
  }
}

async function runS3(tokenA, tokenB) {
  // 场景 3：A 在建单事务内失败并回滚（附件不属于本人 → 403），B 应能正常建单
  for (let i = 1; i <= ROUNDS; i++) {
    const sn = `${PREFIX}-${String(i).padStart(3, '0')}`;
    const badA = JSON.stringify({
      requestId: `r4-${SCENARIO}-a-${i}`,
      customer: { name: 'R4客户A', phone: '13900000001', type: 1 },
      device: { brand: 'Apple', model: 'iPad Pro 11', sn },
      faultDesc: '并发验收：A 事务将回滚',
      attachmentIds: [99999991],
    });
    const { a, b, sendSkewMs } = await fireBoth(
      { path: '/api/orders', headers: { Authorization: `Bearer ${tokenA}`, 'Idempotency-Key': idem('a', i) }, body: badA },
      { path: '/api/orders', headers: { Authorization: `Bearer ${tokenB}`, 'Idempotency-Key': idem('b', i) }, body: orderBody({ requestId: `r4-${SCENARIO}-b-${i}`, sn }) },
    );
    const A = summarize(a), B = summarize(b);
    // A 预期 403（附件认领失败 → 事务整体回滚）；B 预期 200（A 释放设备锁后建单成功）。
    // 若 B 先拿到锁，A 会看到已有活动单而返回 409 —— 同样是"没有产生重复单"的正确行为，
    // 记 rolledBack 标记以便报告区分"真正走回滚路径"与"退化为冲突路径"的轮次。
    const aRolledBack = A.http === 403 || A.http === 400;
    const ok = (aRolledBack || A.http === 409) && B.http === 200 && B.code === 0;
    record({ scenario: SCENARIO, round: i, sn, sendSkewMs, A, B, rolledBack: aRolledBack, okCount: ok ? 1 : 0, conflictCount: A.http === 409 ? 1 : 0, verdict: ok ? 'PASS' : 'FAIL' });
    process.stdout.write(`[${SCENARIO}] #${String(i).padStart(2, '0')} A=${A.http}/${A.code} ${A.ms}ms  B=${B.http}/${B.code} ${B.ms}ms  ${ok ? 'PASS' : 'FAIL'}\n`);
  }
}

async function runS5(tokenA, tokenB, opts) {
  // 场景 5/6：设备已有**终态**工单（70 已交付 / 80 已取消）→ 再次送修应成功，且只能成功一次
  for (let i = 1; i <= ROUNDS; i++) {
    const sn = `${PREFIX}-${String(i).padStart(3, '0')}`;
    const { a, b, sendSkewMs } = await fireBoth(
      { path: '/api/orders', headers: { Authorization: `Bearer ${tokenA}`, 'Idempotency-Key': idem('a', i) }, body: orderBody({ requestId: `r4-${SCENARIO}-a-${i}`, sn }) },
      { path: '/api/orders', headers: { Authorization: `Bearer ${tokenB}`, 'Idempotency-Key': idem('b', i) }, body: orderBody({ requestId: `r4-${SCENARIO}-b-${i}`, sn }) },
    );
    const A = summarize(a), B = summarize(b);
    const okCount = [A, B].filter((x) => x.http === 200 && x.code === 0).length;
    record({
      scenario: SCENARIO, round: i, sn, sendSkewMs, A, B, okCount,
      conflictCount: 0, verdict: okCount === 1 ? 'PASS' : 'FAIL',
      note: opts?.note,
    });
    process.stdout.write(`[${SCENARIO}] #${String(i).padStart(2, '0')} A=${A.http}/${A.code}  B=${B.http}/${B.code}  ok=${okCount}  ${okCount === 1 ? 'PASS' : 'FAIL'}\n`);
  }
}

async function runLockWait(token, sn) {
  // 场景 2：外部会话持有设备行锁 2s，请求必须**阻塞等待**而不是直接穿透
  const t0 = now();
  const res = await request(BASE_B, agentB, {
    path: '/api/orders',
    headers: { Authorization: `Bearer ${token}`, 'Idempotency-Key': idem('lock', 1) },
    body: orderBody({ requestId: `r4-${SCENARIO}-lock`, sn }),
  });
  const S = summarize(res);
  record({ scenario: 's2-lockwait', sn, A: null, B: S, okCount: S.http === 200 ? 1 : 0, verdict: S.http === 200 && S.ms > 1500 ? 'PASS' : 'FAIL', elapsed: Math.round(now() - t0) });
  process.stdout.write(`[s2] ${sn} => ${S.http}/${S.code} ${S.ms}ms (期望 > 1500ms 说明被设备行锁挡住)\n`);
}

async function main() {
  fs.mkdirSync(path.dirname(OUT), { recursive: true });
  const password = process.env.WXXM_DEV_PASSWORD;
  if (!password) throw new Error('缺少 WXXM_DEV_PASSWORD');

  const tokenA = await login(BASE_A, agentA, USER_A, password);
  const tokenB = await login(BASE_B, agentB, USER_B, password);
  // 预热连接（让 TCP 三次握手不落在并发窗口里）
  await request(BASE_A, agentA, { path: '/api/health', method: 'GET' });
  await request(BASE_B, agentB, { path: '/api/health', method: 'GET' });

  if (GAP_MS > 0) await sleep(GAP_MS);

  switch (SCENARIO) {
    case 's1': await runS1(tokenA, tokenB, { freshDevice: false }); break;
    case 's1b': await runS1(tokenA, tokenB, { freshDevice: true }); break;
    case 's3': await runS3(tokenA, tokenB); break;
    case 's4': await runS4(tokenA, tokenB); break;
    case 's5': await runS5(tokenA, tokenB, { note: '前置：设备已有一张 status=70 已交付的工单（夹具直改状态）' }); break;
    case 's6': await runS5(tokenA, tokenB, { note: '前置：设备已有一张 status=80 已取消的工单（夹具直改状态）' }); break;
    case 's7': await runS1(tokenA, tokenB, { freshDevice: false }); break;
    case 's2': await runLockWait(tokenA, args.sn || `${PREFIX}-001`); break;
    default: throw new Error(`未知场景 ${SCENARIO}`);
  }

  const pass = lines.filter((l) => l.verdict === 'PASS').length;
  console.log(`\n== ${SCENARIO} 汇总：${pass}/${lines.length} PASS ==`);
  console.log(`明细：${OUT}`);
  agentA.destroy();
  agentB.destroy();
}

main().catch((e) => { console.error('DRIVER ERROR:', e); process.exit(1); });
