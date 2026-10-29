#!/usr/bin/env python3
"""
T-P207 演示数据生成器（输出即交付物：db/seed/demo/demo-data.sql）。

为什么用生成器而不是手写 SQL：
- 报价/报告快照的 content_hash 必须与 Java 端 JsonCanonicalizer 逐字节一致，
  手写 64 位哈希无法复核；生成器复刻同一套规范化规则（key 按 UTF-8 字节序、空值省略、
  金额字符串、时间 ISO、NFC），并同时产出 snapshot_json 与哈希。
- 数据固定（不依赖当前时间），连续运行两次结果逐行相同。

运行：python db/seed/demo/generate_demo_data.py
产物：db/seed/demo/demo-data.sql（幂等 INSERT ... SELECT ... WHERE NOT EXISTS）
"""
from __future__ import annotations

import hashlib
import json
import os
import unicodedata

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "demo-data.sql")
BRANCH = 1
DEMO_TAG = "DEMO:DM-SEED"


def canonical(obj):
    """复刻 JsonCanonicalizer：key 按 UTF-8 字节序、空值省略、字符串 NFC。"""
    if obj is None:
        return None
    if isinstance(obj, dict):
        items = []
        for k, v in obj.items():
            if v is None:
                continue
            items.append((k, canonical(v)))
        items.sort(key=lambda kv: kv[0].encode("utf-8"))
        return {k: v for k, v in items}
    if isinstance(obj, list):
        return [canonical(v) for v in obj]
    if isinstance(obj, str):
        return unicodedata.normalize("NFC", obj)
    return obj


def canonical_json(obj) -> str:
    return json.dumps(canonical(obj), ensure_ascii=False, separators=(",", ":"))


def sha256_hex(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def sql_str(value) -> str:
    if value is None:
        return "NULL"
    if isinstance(value, (int, float)):
        return str(value)
    text = str(value).replace("'", "''")
    return f"'{text}'"


def insert(table: str, columns: list, values: list, guard: str) -> str:
    cols = ", ".join(columns)
    vals = ", ".join(sql_str(v) for v in values)
    return (
        f"INSERT INTO {table} ({cols})\n"
        f"SELECT {vals}\n"
        f"WHERE NOT EXISTS ({guard});\n"
    )


def dt(day: str, hm: str = "09:00:00") -> str:
    return f"2026-{day} {hm}.000"


CUSTOMERS = [
    (8000001, "张伟", "15500000001", "屏幕碎裂，需更换总成"),
    (8000002, "李娜", "15500000002", "电池鼓包，续航异常"),
    (8000003, "王强", "15500000003", "进水后无法开机"),
    (8000004, "陈静", "15500000004", "屏幕闪烁并出现竖线"),
    (8000005, "刘洋", "15500000005", "键盘部分按键失效"),
    (8000006, "赵敏", "15500000006", "电池续航骤降"),
    (8000007, "孙浩", "15500000007", "充电口接触不良"),
    (8000008, "周雨", "15500000008", "主板进液，客户拒绝维修"),
]

DEVICES = [
    (8100001, 8000001, "Apple", "iPhone 15 Pro", "DM-SN-0001", "2025-03-12", 12, "京东自营"),
    (8100002, 8000002, "HUAWEI", "Mate 60 Pro", "DM-SN-0002", "2025-11-01", 12, "天猫旗舰店"),
    (8100003, 8000003, "Xiaomi", "Xiaomi 14", "DM-SN-0003", "2024-06-18", 12, "线下门店"),
    (8100004, 8000004, "Apple", "iPad Air 11", "DM-SN-0004", "2026-01-05", 24, "Apple 官网"),
    (8100005, 8000005, "Apple", "MacBook Pro 14", "DM-SN-0005", "2023-09-20", 24, "直营店"),
    (8100006, 8000006, "DELL", "XPS 13 Plus", "DM-SN-0006", "2024-12-11", 12, "企业采购"),
    (8100007, 8000007, "Apple", "iPhone 13", "DM-SN-0007", "2023-02-14", 12, "京东自营"),
    (8100008, 8000008, "OPPO", "Find X7 Ultra", "DM-SN-0008", "2024-08-08", 12, "线下门店"),
]

ORDERS = [
    dict(id=8200001, no="DM20261020000001", cust=8000001, dev=8100001, status=10, war=2, qs=0,
         nff=0, cancel=None, fee="0.00", diag=None, quote=None, report=None, version=0,
         created=dt("10-20", "09:15:00"), updated=dt("10-20", "09:15:00"),
         fault="屏幕右上角碎裂，触控间歇失灵，外屏玻璃有裂纹。", note=None),
    dict(id=8200002, no="DM20261020000002", cust=8000002, dev=8100002, status=20, war=1, qs=0,
         nff=0, cancel=None, fee="0.00", diag=8300002, quote=None, report=None, version=1,
         created=dt("10-20", "10:20:00"), updated=dt("10-20", "14:05:00"),
         fault="电池鼓包，机身发烫，充满电后两小时耗尽。", note=None),
    dict(id=8200003, no="DM20261021000003", cust=8000003, dev=8100003, status=30, war=2, qs=2,
         nff=0, cancel=None, fee="0.00", diag=8300003, quote=8400003, report=None, version=2,
         created=dt("10-21", "09:00:00"), updated=dt("10-21", "16:20:00"),
         fault="进水后无法开机，充电无反应，客户希望先检测再决定是否维修。", note=None),
    dict(id=8200004, no="DM20261021000004", cust=8000004, dev=8100004, status=40, war=1, qs=3,
         nff=0, cancel=None, fee="0.00", diag=8300004, quote=8400004, report=None, version=3,
         created=dt("10-21", "14:30:00"), updated=dt("10-22", "10:10:00"),
         fault="屏幕闪烁并出现竖线，外屏无破损，疑似排线或显示模组故障。", note=None),
    dict(id=8200005, no="DM20261022000005", cust=8000005, dev=8100005, status=50, war=2, qs=3,
         nff=0, cancel=None, fee="0.00", diag=8300005, quote=8400005, report=None, version=4,
         created=dt("10-22", "08:40:00"), updated=dt("10-23", "11:40:00"),
         fault="键盘部分按键失效，外接键盘正常，怀疑键盘排线或主板接口问题。",
         note="更换键盘排线并清理接口，按键与背光测试正常。"),
    dict(id=8200006, no="DM20261022000006", cust=8000006, dev=8100006, status=60, war=1, qs=3,
         nff=0, cancel=None, fee="0.00", diag=8300006, quote=8400006, report=None, version=5,
         created=dt("10-22", "11:05:00"), updated=dt("10-24", "09:30:00"),
         fault="电池续航骤降，满电仅能使用约一小时，电池健康度显示 61%。",
         note="更换电池组，充放电循环与温控测试通过。"),
    dict(id=8200007, no="DM20261018000007", cust=8000007, dev=8100007, status=70, war=2, qs=3,
         nff=0, cancel=None, fee="0.00", diag=8300007, quote=8400007, report=8600007, version=6,
         created=dt("10-18", "09:10:00"), updated=dt("10-20", "16:30:00"),
         delivered=dt("10-20", "16:30:00"), receiver="孙浩", receiverPhone="15500000007",
         paid="236.17", warrantyMonths=3, warrantyEnd="2027-01-20",
         fault="充电口接触不良，充电时断时续，数据线轻微晃动即断开。",
         note="更换尾插排线，清理接口氧化层，充电与数据传输测试通过。"),
    dict(id=8200008, no="DM20261019000008", cust=8000008, dev=8100008, status=80, war=2, qs=0,
         nff=0, cancel=3, fee="50.00", diag=8300008, quote=8400008, report=None, version=3,
         created=dt("10-19", "15:20:00"), updated=dt("10-19", "17:05:00"),
         fault="主板进液，客户拒绝维修，要求支付检测费后取回设备。", note=None),
    dict(id=8200009, no="DM20261021000009", cust=8000003, dev=8100003, status=30, war=2, qs=4,
         nff=0, cancel=None, fee="0.00", diag=8300009, quote=8400009, report=None, version=2,
         created=dt("10-21", "11:10:00"), updated=dt("10-21", "15:00:00"),
         fault="摄像头拍照有异响，对焦偶尔失败，客户已拒绝本次报价。", note=None),
    dict(id=8200010, no="DM20261023000010", cust=8000005, dev=8100005, status=60, war=2, qs=0,
         nff=1, cancel=None, fee="0.00", diag=8300010, quote=None, report=None, version=3,
         created=dt("10-23", "09:30:00"), updated=dt("10-23", "15:10:00"),
         fault="客户反馈间歇性重启，送检后连续 48 小时压力测试未复现。", note=None),
]

DIAGNOSES = {
    8300002: dict(order=8200002, fault="BATTERY", result=1, symptom="电池鼓包、机身发烫",
                  root="电池电芯老化，内阻升高", action="更换电池组并做充放电循环测试",
                  qc=1, plan='{"parts":[{"partId":2,"qty":1}]}'),
    8300003: dict(order=8200003, fault="LIQUID", result=1, symptom="进水后无法开机",
                  root="主板电源管理区域轻微氧化，未短路", action="超声波清洗主板并更换受潮排线",
                  qc=1, plan='{"parts":[{"partId":1,"qty":1}]}'),
    8300004: dict(order=8200004, fault="DISPLAY", result=1, symptom="屏幕闪烁并出现竖线",
                  root="显示排线接触不良，屏幕模组本身正常", action="更换屏幕总成并复测触控",
                  qc=1, plan='{"parts":[{"partId":1,"qty":1}]}'),
    8300005: dict(order=8200005, fault="KEYBOARD", result=1, symptom="部分按键失效",
                  root="键盘排线折损", action="更换键盘排线并清理接口",
                  qc=1, plan=None),
    8300006: dict(order=8200006, fault="BATTERY", result=1, symptom="续航骤降",
                  root="电池循环次数过高，健康度 61%", action="更换电池组",
                  qc=1, plan='{"parts":[{"partId":2,"qty":1}]}'),
    8300007: dict(order=8200007, fault="PORT", result=1, symptom="充电口接触不良",
                  root="尾插排线氧化、针脚磨损", action="更换尾插排线并清理接口",
                  qc=1, plan='{"parts":[{"partId":3,"qty":1}]}'),
    8300008: dict(order=8200008, fault="MAINBOARD", result=3, symptom="主板进液",
                  root="主板多处腐蚀，维修成本高于设备残值", action="建议报废或更换主板，客户拒绝维修",
                  qc=1, plan=None),
    8300009: dict(order=8200009, fault="CAMERA", result=1, symptom="拍照异响、对焦失败",
                  root="摄像头模组防抖组件磨损", action="更换后置摄像头模组",
                  qc=1, plan=None),
    8300010: dict(order=8200010, fault="NFF", result=2, symptom="间歇性重启",
                  root="未复现故障，压力测试与日志分析均正常", action="建议客户继续观察，保留复检通道",
                  qc=0, plan=None),
}

QUOTES = [
    dict(id=8400003, order=8200003, status=2, vno=1, net="1019.00", tax="132.47", gross="1151.47",
         sent=dt("10-21", "16:20:00"), confirmed=None, void=None, supersedes=None),
    dict(id=8400004, order=8200004, status=3, vno=1, net="999.00", tax="129.87", gross="1128.87",
         sent=dt("10-21", "18:00:00"), confirmed=dt("10-22", "10:10:00"), void=None, supersedes=None),
    dict(id=8400005, order=8200005, status=3, vno=1, net="379.00", tax="49.27", gross="428.27",
         sent=dt("10-22", "10:30:00"), confirmed=dt("10-22", "15:00:00"), void=None, supersedes=None),
    dict(id=8400006, order=8200006, status=3, vno=1, net="419.00", tax="54.47", gross="473.47",
         sent=dt("10-22", "14:00:00"), confirmed=dt("10-22", "17:20:00"), void=None, supersedes=None),
    dict(id=8400007, order=8200007, status=3, vno=1, net="209.00", tax="27.17", gross="236.17",
         sent=dt("10-18", "11:30:00"), confirmed=dt("10-18", "14:10:00"), void=None, supersedes=None),
    dict(id=8400008, order=8200008, status=5, vno=1, net="949.00", tax="123.37", gross="1072.37",
         sent=dt("10-19", "16:40:00"), confirmed=None, void=3, supersedes=None),
    dict(id=8400009, order=8200009, status=4, vno=1, net="359.00", tax="46.67", gross="405.67",
         sent=dt("10-21", "13:30:00"), confirmed=None, void=None, supersedes=None),
]

QUOTE_ITEMS = {
    8400003: [(1, 1, None, "进水检修工时", "小时", "120.00", "1.00", "120.00"),
              (2, 2, 1, "屏幕总成", "件", "899.00", "1.00", "899.00")],
    8400004: [(1, 1, None, "屏幕更换工时", "小时", "100.00", "1.00", "100.00"),
              (2, 2, 1, "屏幕总成", "件", "899.00", "1.00", "899.00")],
    8400005: [(1, 1, None, "键盘检修工时", "小时", "80.00", "1.00", "80.00"),
              (2, 2, 2, "电池", "件", "299.00", "1.00", "299.00")],
    8400006: [(1, 1, None, "电池更换工时", "小时", "120.00", "1.00", "120.00"),
              (2, 2, 2, "电池", "件", "299.00", "1.00", "299.00")],
    8400007: [(1, 1, None, "尾插更换工时", "小时", "80.00", "1.00", "80.00"),
              (2, 2, 3, "尾插排线", "件", "129.00", "1.00", "129.00")],
    8400008: [(1, 1, None, "主板检测工时", "小时", "50.00", "1.00", "50.00"),
              (2, 2, 1, "屏幕总成", "件", "899.00", "1.00", "899.00")],
    8400009: [(1, 1, None, "摄像头检测工时", "小时", "60.00", "1.00", "60.00"),
              (2, 2, 2, "电池", "件", "299.00", "1.00", "299.00")],
}

QC = {
    8500006: dict(order=8200006, at=dt("10-24", "09:10:00")),
    8500007: dict(order=8200007, at=dt("10-20", "15:40:00")),
}

QC_ITEMS = [
    ("APPEARANCE", "外观检查", "无划痕、无变形", "正常"),
    ("FUNCTION", "功能检查", "按键/接口功能正常", "正常"),
    ("BATTERY", "电池检查", "健康度 ≥ 80%", "93%"),
    ("SCREEN", "屏幕检查", "无坏点、无漏液", "正常"),
]

PATHS = {
    8200001: [("ORDER_CREATE", None, 10, 1, None, "cs01")],
    8200002: [("ORDER_CREATE", None, 10, 1, None, "cs01"),
              ("START_DIAGNOSIS", 10, 20, 1, None, "tech01")],
    8200003: [("ORDER_CREATE", None, 10, 1, None, "cs01"),
              ("START_DIAGNOSIS", 10, 20, 1, None, "tech01"),
              ("SUBMIT_DIAGNOSIS", 20, 30, 1, None, "tech01")],
    8200004: [("ORDER_CREATE", None, 10, 1, None, "cs01"),
              ("START_DIAGNOSIS", 10, 20, 1, None, "tech01"),
              ("SUBMIT_DIAGNOSIS", 20, 30, 1, None, "tech01"),
              ("CONFIRM_QUOTE", 30, 40, 1, None, "cs01")],
    8200005: [("ORDER_CREATE", None, 10, 1, None, "cs01"),
              ("START_DIAGNOSIS", 10, 20, 1, None, "tech01"),
              ("SUBMIT_DIAGNOSIS", 20, 30, 1, None, "tech01"),
              ("CONFIRM_QUOTE", 30, 40, 1, None, "cs01"),
              ("COMPLETE_REPAIR", 40, 50, 1, None, "tech01")],
    8200006: [("ORDER_CREATE", None, 10, 1, None, "cs01"),
              ("START_DIAGNOSIS", 10, 20, 1, None, "tech01"),
              ("SUBMIT_DIAGNOSIS", 20, 30, 1, None, "tech01"),
              ("CONFIRM_QUOTE", 30, 40, 1, None, "cs01"),
              ("COMPLETE_REPAIR", 40, 50, 1, None, "tech01"),
              ("PASS_QC", 50, 60, 1, None, "qc01")],
    8200007: [("ORDER_CREATE", None, 10, 1, None, "cs01"),
              ("START_DIAGNOSIS", 10, 20, 1, None, "tech01"),
              ("SUBMIT_DIAGNOSIS", 20, 30, 1, None, "tech01"),
              ("CONFIRM_QUOTE", 30, 40, 1, None, "cs01"),
              ("COMPLETE_REPAIR", 40, 50, 1, None, "tech01"),
              ("PASS_QC", 50, 60, 1, None, "qc01"),
              ("DELIVER", 60, 70, 1, None, "cs01")],
    8200008: [("ORDER_CREATE", None, 10, 1, None, "cs01"),
              ("START_DIAGNOSIS", 10, 20, 1, None, "tech01"),
              ("SUBMIT_DIAGNOSIS", 20, 30, 1, None, "tech01"),
              ("REFUSE_REPAIR", 30, 80, 4, "客户拒绝维修，已支付检测费", "cs01")],
    8200009: [("ORDER_CREATE", None, 10, 1, None, "cs01"),
              ("START_DIAGNOSIS", 10, 20, 1, None, "tech01"),
              ("SUBMIT_DIAGNOSIS", 20, 30, 1, None, "tech01")],
    8200010: [("ORDER_CREATE", None, 10, 1, None, "cs01"),
              ("START_DIAGNOSIS", 10, 20, 1, None, "tech01"),
              ("SUBMIT_DIAGNOSIS", 20, 30, 1, None, "tech01"),
              ("NFF_CLOSE", 30, 60, 4, "NFF_CLOSE: 压力测试未复现故障，经主管审批结案", "manager")],
}

LOG_TIMES = {
    8200001: [dt("10-20", "09:15:00")],
    8200002: [dt("10-20", "10:20:00"), dt("10-20", "14:05:00")],
    8200003: [dt("10-21", "09:00:00"), dt("10-21", "11:30:00"), dt("10-21", "16:00:00"),
              dt("10-21", "16:20:00")],
    8200004: [dt("10-21", "14:30:00"), dt("10-21", "15:10:00"), dt("10-21", "17:20:00"),
              dt("10-22", "10:10:00")],
    8200005: [dt("10-22", "08:40:00"), dt("10-22", "09:20:00"), dt("10-22", "10:10:00"),
              dt("10-22", "15:00:00"), dt("10-23", "11:40:00")],
    8200006: [dt("10-22", "11:05:00"), dt("10-22", "11:40:00"), dt("10-22", "13:20:00"),
              dt("10-22", "17:20:00"), dt("10-23", "18:10:00"), dt("10-24", "09:30:00")],
    8200007: [dt("10-18", "09:10:00"), dt("10-18", "09:50:00"), dt("10-18", "11:00:00"),
              dt("10-18", "14:10:00"), dt("10-20", "11:20:00"), dt("10-20", "15:40:00"),
              dt("10-20", "16:30:00")],
    8200008: [dt("10-19", "15:20:00"), dt("10-19", "15:50:00"), dt("10-19", "16:30:00"),
              dt("10-19", "17:05:00")],
    8200009: [dt("10-21", "11:10:00"), dt("10-21", "11:40:00"), dt("10-21", "12:30:00"),
              dt("10-21", "13:30:00"), dt("10-21", "15:00:00")],
    8200010: [dt("10-23", "09:30:00"), dt("10-23", "10:00:00"), dt("10-23", "11:30:00"),
              dt("10-23", "15:10:00")],
}


def build_quote_snapshot(quote) -> dict:
    order = next(o for o in ORDERS if o["id"] == quote["order"])
    device = next(d for d in DEVICES if d[0] == order["dev"])
    items = []
    for line in QUOTE_ITEMS[quote["id"]]:
        entry = {"lineNo": line[0], "itemType": line[1], "name": line[3], "unit": line[4],
                 "unitPrice": line[5], "qty": line[6], "amount": line[7]}
        if line[2] is not None:
            entry["partId"] = line[2]
        items.append(entry)
    return {
        "specVersion": "1", "orderId": order["id"], "orderNo": order["no"],
        "customerId": order["cust"], "deviceId": order["dev"], "deviceSn": device[4],
        "diagnosisRevisionId": order["diag"], "diagnosisRevisionNo": 1,
        "warrantyStatus": order["war"], "versionNo": quote["vno"],
        "taxRate": "0.1300", "discountPct": "0.00", "discountAmount": "0.00",
        "amountNet": quote["net"], "taxAmount": quote["tax"], "amountGross": quote["gross"],
        "items": items, "generatedBy": "cs01", "generatedAt": quote["sent"],
    }


def build_report_snapshot() -> dict:
    order = next(o for o in ORDERS if o["id"] == 8200007)
    device = next(d for d in DEVICES if d[0] == order["dev"])
    diag = DIAGNOSES[8300007]
    quote = next(q for q in QUOTES if q["id"] == 8400007)
    parts = []
    for line in QUOTE_ITEMS[8400007]:
        if line[2] is not None:
            parts.append({"partId": line[2], "name": line[3], "unit": line[4],
                          "qty": line[6], "unitPrice": line[5]})
    qc_items = [{"checkCode": c, "checkName": n, "expected": e, "actual": a, "conclusion": "PASS"}
                for c, n, e, a in QC_ITEMS]
    return {
        "specVersion": "1", "reportNo": "WG20261020000001", "versionNo": 1,
        "templateCode": "NORMAL", "templateVersion": "v1",
        "orderId": order["id"], "orderNo": order["no"], "customerId": order["cust"],
        "deviceId": order["dev"], "deviceBrand": device[2], "deviceModel": device[3],
        "deviceSn": device[4],
        "diagnosis": {"revisionId": 8300007, "revisionNo": 1, "faultType": diag["fault"],
                      "result": "REPAIRABLE", "symptom": diag["symptom"],
                      "rootCause": diag["root"], "suggestedAction": diag["action"]},
        "quote": {"versionId": quote["id"], "versionNo": 1, "amountNet": quote["net"],
                  "taxAmount": quote["tax"], "amountGross": quote["gross"]},
        "repairNote": order["note"], "parts": parts,
        "qc": {"checkId": 8500007, "roundNo": 1, "result": "PASSED", "items": qc_items},
        "delivery": {"deliveredAt": order["delivered"], "receiverName": order["receiver"],
                     "inspectionFee": "50.00", "paidAmount": order["paid"],
                     "warrantyMonths": order["warrantyMonths"],
                     "warrantyEndAt": order["warrantyEnd"]},
        "generatedBy": "qc01", "generatedAt": dt("10-20", "17:05:00"),
    }


def rows() -> list:
    out = []
    out.append("-- ============================================================================\n")
    out.append("-- T-P207 可重复演示数据（由 generate_demo_data.py 生成，勿手改）\n")
    out.append("-- 目标库：wxxm_test；运行身份：wxxm_demo@localhost（逐表授权）\n")
    out.append("-- 幂等：全部为 INSERT ... SELECT ... WHERE NOT EXISTS；二跑 0 行写入。\n")
    out.append("-- 范围：客户/设备/工单/诊断/报价/质检/报告草稿/配件流水；使用种子件 1~3。\n")
    out.append("-- 禁止：UPDATE 工单状态、DELETE 非演示行、TRUNCATE、DDL。\n")
    out.append("-- ============================================================================\n\n")
    out.append("SET NAMES utf8mb4;\n\nSTART TRANSACTION;\n\n")

    for cid, name, phone, remark in CUSTOMERS:
        out.append(insert("customer",
                          ["id", "name", "phone", "type", "remark", "deleted_at", "created_by",
                           "updated_by", "created_at", "updated_at"],
                          [cid, name, phone, 1, f"{DEMO_TAG} {remark}", None, "cs01", "cs01",
                           dt("10-18", "08:00:00"), dt("10-18", "08:00:00")],
                          f"SELECT 1 FROM customer WHERE phone = {sql_str(phone)}"))

    for did, cid, brand, model, sn, purchase, months, channel in DEVICES:
        out.append(insert("device",
                          ["id", "customer_id", "brand", "model", "sn", "purchase_date",
                           "purchase_channel", "warranty_months", "deleted_at", "created_by",
                           "updated_by", "created_at", "updated_at"],
                          [did, cid, brand, model, sn, purchase, channel, months, None, "cs01",
                           "cs01", dt("10-18", "08:05:00"), dt("10-18", "08:05:00")],
                          f"SELECT 1 FROM device WHERE sn = {sql_str(sn)}"))

    for diag_id, d in DIAGNOSES.items():
        order = next(o for o in ORDERS if o["id"] == d["order"])
        out.append(insert("diagnosis_revision",
                          ["id", "order_id", "revision_no", "fault_type", "result", "symptom",
                           "root_cause", "suggested_action", "parts_plan_json", "qc_required",
                           "material_change", "change_summary", "supersedes_id", "created_by",
                           "updated_by", "created_at", "updated_at"],
                          [diag_id, d["order"], 1, d["fault"], d["result"], d["symptom"], d["root"],
                           d["action"], d["plan"], d["qc"], 0, None, None, "tech01", "tech01",
                           order["created"], order["updated"]],
                          f"SELECT 1 FROM diagnosis_revision WHERE order_id = {d['order']} AND revision_no = 1"))

    for q in QUOTES:
        snap_json = canonical_json(build_quote_snapshot(q))
        snap_hash = sha256_hex(snap_json)
        order = next(o for o in ORDERS if o["id"] == q["order"])
        out.append(insert("quote_version",
                          ["id", "order_id", "version_no", "status", "amount_net", "tax_amount",
                           "amount_gross", "tax_rate", "discount_pct", "discount_amount",
                           "approval_id", "snapshot_json", "snapshot_hash", "supersedes_version_id",
                           "void_reason", "void_note", "sent_at", "confirmed_by", "confirmed_at",
                           "created_by", "updated_by", "created_at", "updated_at"],
                          [q["id"], q["order"], q["vno"], q["status"], q["net"], q["tax"],
                           q["gross"], "0.1300", "0.00", "0.00", None, snap_json, snap_hash,
                           q["supersedes"], q["void"], None, q["sent"],
                           "cs01" if q["confirmed"] else None, q["confirmed"],
                           "cs01", "cs01", order["created"], order["updated"]],
                          f"SELECT 1 FROM quote_version WHERE order_id = {q['order']} AND version_no = {q['vno']}"))
        for line in QUOTE_ITEMS[q["id"]]:
            out.append(insert("quote_item",
                              ["id", "quote_version_id", "line_no", "item_type", "part_id",
                               "name_snapshot", "unit_snapshot", "unit_price", "qty", "amount",
                               "created_by", "updated_by", "created_at", "updated_at"],
                              [8410000 + (q["id"] % 1000) * 10 + line[0], q["id"], line[0], line[1],
                               line[2], line[3], line[4], line[5], line[6], line[7], "cs01",
                               "cs01", order["created"], order["updated"]],
                              f"SELECT 1 FROM quote_item WHERE quote_version_id = {q['id']} AND line_no = {line[0]}"))

    for qc_id, qc in QC.items():
        out.append(insert("qc_check",
                          ["id", "order_id", "round_no", "result", "inspector", "checked_at", "remark",
                           "created_by", "updated_by", "created_at", "updated_at"],
                          [qc_id, qc["order"], 1, 1, "qc01", qc["at"], "四类必检项全部合格",
                           "qc01", "qc01", qc["at"], qc["at"]],
                          f"SELECT 1 FROM qc_check WHERE order_id = {qc['order']} AND round_no = 1"))
        for idx, (code, name, expected, actual) in enumerate(QC_ITEMS, start=1):
            out.append(insert("qc_item",
                              ["id", "qc_check_id", "check_code", "check_name", "expected", "actual",
                               "conclusion", "remark", "created_by", "updated_by", "created_at",
                               "updated_at"],
                              [qc_id * 10 + idx, qc_id, code, name, expected, actual, 1, None,
                               "qc01", "qc01", qc["at"], qc["at"]],
                              f"SELECT 1 FROM qc_item WHERE qc_check_id = {qc_id} AND check_code = {sql_str(code)}"))

    report_json = canonical_json(build_report_snapshot())
    report_hash = sha256_hex(report_json)
    out.append(insert("report_version",
                      ["id", "report_no", "order_id", "version_no", "status",
                       "diagnosis_revision_id", "quote_version_id", "qc_check_id", "template_code",
                       "template_version", "snapshot_json", "content_hash", "supersedes_version_id",
                       "generated_by", "generated_at", "issued_by", "issued_at", "void_reason",
                       "created_by", "updated_by", "created_at", "updated_at"],
                      [8600007, "WG20261020000001", 8200007, 1, 1, 8300007, 8400007, 8500007,
                       "NORMAL", "v1", report_json, report_hash, None, "qc01",
                       dt("10-20", "17:05:00"), None, None, None, "qc01", "qc01",
                       dt("10-20", "17:05:00"), dt("10-20", "17:05:00")],
                      "SELECT 1 FROM report_version WHERE report_no = 'WG20261020000001'"))

    out.append(insert("approval_record",
                      ["id", "biz_type", "biz_id", "requested_by", "approver", "decision", "comment",
                       "approved_at", "created_by", "updated_by", "created_at", "updated_at"],
                      [8700010, 1, 8200010, "tech01", "manager", 1, "检测无故障，客户同意 NFF 结案",
                       dt("10-23", "15:00:00"), "manager", "manager", dt("10-23", "15:00:00"),
                       dt("10-23", "15:00:00")],
                      "SELECT 1 FROM approval_record WHERE biz_type = 1 AND biz_id = 8200010 AND decision = 1"))
    out.append(insert("attachment",
                      ["id", "biz_type", "biz_id", "file_name", "content_type", "size_bytes",
                       "sha256", "storage_key", "uploaded_by", "created_by", "updated_by",
                       "created_at", "updated_at"],
                      [8800007, 3, 8200007, "signature-dm-0007.png", "image/png", 20480,
                       sha256_hex("demo-signature-0007"), "demo/2026/10/8800007.png", "cs01",
                       "cs01", "cs01", dt("10-20", "16:29:00"), dt("10-20", "16:29:00")],
                      "SELECT 1 FROM attachment WHERE id = 8800007"))
    out.append(insert("attachment",
                      ["id", "biz_type", "biz_id", "file_name", "content_type", "size_bytes",
                       "sha256", "storage_key", "uploaded_by", "created_by", "updated_by",
                       "created_at", "updated_at"],
                      [8800010, 1, 8300010, "nff-evidence-dm-0010.jpg", "image/jpeg", 40960,
                       sha256_hex("demo-nff-evidence-0010"), "demo/2026/10/8800010.jpg", "tech01",
                       "tech01", "tech01", dt("10-23", "11:20:00"), dt("10-23", "11:20:00")],
                      "SELECT 1 FROM attachment WHERE id = 8800010"))

    for o in ORDERS:
        out.append(insert("repair_order",
                          ["id", "order_no", "customer_id", "device_id", "branch_id", "status",
                           "fault_desc", "current_diagnosis_revision_id", "current_quote_version_id",
                           "current_report_version_id", "warranty_status", "warranty_rule_code",
                           "warranty_basis", "warranty_decided_by", "warranty_decided_at",
                           "warranty_original_value", "warranty_months", "warranty_end_at",
                           "quote_status", "nff", "repair_note", "inspection_fee", "paid_amount",
                           "receiver_name", "receiver_phone", "signature_attachment_id",
                           "delivered_at", "cancel_reason_code", "version",
                           "created_by", "updated_by", "created_at", "updated_at"],
                          [o["id"], o["no"], o["cust"], o["dev"], BRANCH, o["status"], o["fault"],
                           o["diag"], o["quote"], o["report"], o["war"],
                           "W-01" if o["war"] == 1 else "W-03",
                           "购买凭证与保修月数齐备，按购机日期 + 保修月数判定",
                           "cs01", o["created"], o["war"], o.get("warrantyMonths"),
                           o.get("warrantyEnd"), o["qs"], o["nff"], o["note"], o["fee"],
                           o.get("paid"), o.get("receiver"), o.get("receiverPhone"),
                           8800007 if o["id"] == 8200007 else None, o.get("delivered"),
                           o["cancel"], o["version"], "cs01", "cs01", o["created"], o["updated"]],
                          f"SELECT 1 FROM repair_order WHERE order_no = {sql_str(o['no'])}"))

    for order_id, path in PATHS.items():
        times = LOG_TIMES[order_id]
        for i, (action, frm, to, event, reason, operator) in enumerate(path):
            at = times[i]
            out.append(insert("order_status_log",
                              ["order_id", "event_type", "action", "from_status", "to_status",
                               "reason", "field_diff", "operator", "operated_at", "request_id",
                               "created_by", "updated_by", "created_at", "updated_at"],
                              [order_id, event, action, frm, to, reason, None, operator, at,
                               f"DMREQ{order_id}{i + 1:02d}", operator, operator, at, at],
                              f"SELECT 1 FROM order_status_log WHERE order_id = {order_id} "
                              f"AND action = {sql_str(action)} AND to_status = {to}"))

    extra_logs = [
        (8200003, "QUOTE_SEND", 6, 30, 30, dt("10-21", "16:20:00"), "cs01",
         '{"quoteStatus":{"from":1,"to":2}}', "DMREQ820000304"),
        (8200009, "QUOTE_SEND", 6, 30, 30, dt("10-21", "13:30:00"), "cs01",
         '{"quoteStatus":{"from":1,"to":2}}', "DMREQ820000904"),
        (8200009, "QUOTE_REJECT", 6, 30, 30, dt("10-21", "15:00:00"), "cs01",
         '{"quoteStatus":{"from":2,"to":4}}', "DMREQ820000905"),
    ]
    for order_id, action, event, frm, to, at, operator, diff, req in extra_logs:
        out.append(insert("order_status_log",
                          ["order_id", "event_type", "action", "from_status", "to_status", "reason",
                           "field_diff", "operator", "operated_at", "request_id", "created_by",
                           "updated_by", "created_at", "updated_at"],
                          [order_id, event, action, frm, to, None, diff, operator, at, req,
                           operator, operator, at, at],
                          f"SELECT 1 FROM order_status_log WHERE order_id = {order_id} "
                          f"AND action = {sql_str(action)}"))

    txns = [
        (8200004, 1, 2, "1.00", "10.00", "10.00", "0.00", "1.00", None, None, dt("10-22", "10:10:00")),
        (8200009, 1, 2, "1.00", "10.00", "10.00", "1.00", "2.00", None, None, dt("10-21", "12:40:00")),
        (8200009, 1, 3, "1.00", "10.00", "10.00", "2.00", "1.00", 1, None, dt("10-21", "15:00:00")),
        (8200005, 2, 2, "1.00", "10.00", "10.00", "0.00", "1.00", None, None, dt("10-22", "15:00:00")),
        (8200005, 2, 4, "1.00", "10.00", "9.00", "1.00", "0.00", None, None, dt("10-23", "11:40:00")),
        (8200007, 3, 2, "1.00", "10.00", "10.00", "0.00", "1.00", None, None, dt("10-18", "14:10:00")),
        (8200007, 3, 4, "1.00", "10.00", "9.00", "1.00", "0.00", None, None, dt("10-20", "11:20:00")),
    ]
    for idx, (order_id, part_id, ttype, qty, b_on, a_on, b_res, a_res, reason, note, at) in enumerate(txns, start=1):
        biz = f"{order_id}:{part_id}:{ttype}:DMSEED{idx:04d}"
        out.append(insert("part_stock_txn",
                          ["part_id", "branch_id", "order_id", "txn_type", "qty", "before_on_hand",
                           "after_on_hand", "before_reserved", "after_reserved", "reason_code",
                           "reason_note", "biz_key", "operator", "operated_at", "created_by",
                           "updated_by", "created_at", "updated_at"],
                          [part_id, BRANCH, order_id, ttype, qty, b_on, a_on, b_res, a_res, reason,
                           note, biz, "cs01", at, "cs01", "cs01", at, at],
                          f"SELECT 1 FROM part_stock_txn WHERE biz_key = {sql_str(biz)}"))

    usage = [
        (8200004, 1, "1.00", "0.00", "0.00", "899.00"),
        (8200009, 1, "1.00", "0.00", "0.00", "899.00"),
        (8200005, 2, "1.00", "1.00", "0.00", "299.00"),
        (8200007, 3, "1.00", "1.00", "0.00", "129.00"),
    ]
    for order_id, part_id, reserved, consumed, returned, price in usage:
        at = dt("10-20", "12:00:00")
        out.append(insert("part_usage",
                          ["order_id", "part_id", "branch_id", "reserved_qty", "consumed_qty",
                           "returned_qty", "unit_price_snapshot", "created_by", "updated_by",
                           "created_at", "updated_at"],
                          [order_id, part_id, BRANCH, reserved, consumed, returned, price, "cs01",
                           "cs01", at, at],
                          f"SELECT 1 FROM part_usage WHERE order_id = {order_id} AND part_id = {part_id}"))

    out.append("\n-- 余额推进：仅当当前仍是种子基线时执行（避免覆盖他人的库存写入）\n")
    out.append("UPDATE part_stock SET qty_on_hand = 10.00, qty_reserved = 1.00, version = version + 3,\n")
    out.append("       updated_by = 'cs01', updated_at = '2026-10-22 10:10:00.000'\n")
    out.append(" WHERE part_id = 1 AND branch_id = 1 AND qty_on_hand = 10.00 AND qty_reserved = 0.00;\n")
    out.append("UPDATE part_stock SET qty_on_hand = 9.00, qty_reserved = 0.00, version = version + 2,\n")
    out.append("       updated_by = 'cs01', updated_at = '2026-10-23 11:40:00.000'\n")
    out.append(" WHERE part_id = 2 AND branch_id = 1 AND qty_on_hand = 10.00 AND qty_reserved = 0.00;\n")
    out.append("UPDATE part_stock SET qty_on_hand = 9.00, qty_reserved = 0.00, version = version + 2,\n")
    out.append("       updated_by = 'cs01', updated_at = '2026-10-20 11:20:00.000'\n")
    out.append(" WHERE part_id = 3 AND branch_id = 1 AND qty_on_hand = 10.00 AND qty_reserved = 0.00;\n\n")
    out.append("COMMIT;\n")
    return out


def main():
    with open(OUT, "w", encoding="utf-8", newline="\n") as fh:
        fh.write("".join(rows()))
    print(f"written {OUT}")


if __name__ == "__main__":
    main()
