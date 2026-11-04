#!/usr/bin/env python3
"""无答案挑战集校验（R76 / P5 一轮）。

逐条断言 `absentTerms` 在 22 篇语料中 **0 次出现**。任何一个词出现，
说明该条"无答案"的前提失效（语料其实提到了它），必须重写该条。

用法：
    python tools/eval/verify-challenge-set.py
    python tools/eval/verify-challenge-set.py --json docs/test/eval/challenge-verify.json

退出码：0 = 全部通过；1 = 存在失效条目（打印具体条目与命中位置）。
"""
import argparse
import glob
import json
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


def load_corpus() -> str:
    files = sorted(glob.glob(os.path.join(ROOT, "docs/eval/kb-corpus/*.md")))
    if not files:
        print("[FAIL] 未找到语料 docs/eval/kb-corpus/*.md", file=sys.stderr)
        sys.exit(2)
    return "\n".join(open(f, encoding="utf-8").read() for f in files)


def main() -> int:
    parser = argparse.ArgumentParser(description="校验无答案挑战集")
    parser.add_argument("--json", help="把结果写入 JSON 文件（可选）")
    args = parser.parse_args()

    path = os.path.join(ROOT, "docs/eval/kb-challenge-queries.json")
    data = json.load(open(path, encoding="utf-8"))
    corpus = load_corpus()

    failures = []
    for item in data["queries"]:
        for term in item.get("absentTerms", []):
            count = corpus.count(term)
            if count > 0:
                failures.append({"id": item["id"], "term": term, "count": count})

    total_terms = sum(len(item.get("absentTerms", [])) for item in data["queries"])
    result = {
        "challengeVersion": data.get("version"),
        "queries": len(data["queries"]),
        "termsChecked": total_terms,
        "failures": failures,
        "passed": not failures,
    }
    print(f"挑战集条目：{len(data['queries'])}；检查词：{total_terms}；失效：{len(failures)}")
    for f in failures:
        print(f"  [FAIL] {f['id']} 词 '{f['term']}' 在语料中出现 {f['count']} 次")

    if args.json:
        out = os.path.join(ROOT, args.json)
        os.makedirs(os.path.dirname(out), exist_ok=True)
        json.dump(result, open(out, "w", encoding="utf-8"), ensure_ascii=False, indent=2)
        print(f"结果已写入 {args.json}")

    if failures:
        print("[FAIL] 存在失效条目：该条不再属于'无答案'，请重写。", file=sys.stderr)
        return 1
    print("[OK] 全部 absentTerms 在语料中 0 次出现：挑战集成立。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
