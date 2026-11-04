#!/usr/bin/env python3
"""R74 规模压测：生成隔离 schema 的合成知识库数据（**只用于测性能，不用于证明语义准确率**）。

为什么用合成数据：
  · 真实知识库只有 22 篇 / 136 个可检索块，1k/10k/50k 无法用真实语料堆出来；
  · 本脚本只搬运"行数、BLOB 体积、正文长度、模型标识"这几个对**性能**有影响的维度，
    向量方向是构造出来的，**不具备任何语义含义**。任何"检索准不准"的结论都不得引用本数据。

构造方式（全部在 MySQL 内完成，不落中间文件）：
  · 每篇文档固定 chunk 数，正文约 600 汉字（接近 max-chars=900 的真实分块上限）；
  · 向量 = 4096 字节合法 float32（不是随机字节，避免 NaN/Inf 污染余弦比较），
    通过 8 字节窗口旋转产生 1024 种不同方向，norm 由常量给出；
  · embedding_model / embedding_dim 与当前线上配置一致（ollama:bge-m3 / 1024），
    否则会被检索 SQL 的模型一致性条件直接过滤掉，测不到真实负载。

用法：
    python tools/perf/r74_gen_data.py --chunks-per-doc 50 --out _logs/r74/seed-50k.sql
"""

import argparse
import os

HEADER = """-- 自动生成，请勿手工编辑（tools/perf/r74_gen_data.py）
SET NAMES utf8mb4;
SET SESSION cte_max_recursion_depth = 100000;
"""


def doc_block(docs, tag):
    return f"""
-- ---- 文档 {docs} 篇（合成，标签 {tag}）----
INSERT INTO kb_document
  (title, doc_type, brand, device_model, brand_norm, device_model_norm, doc_version, source,
   file_name, mime_type, size_bytes,
   file_hash, storage_key, status, parse_error, chunk_count, embedding_model, embedding_dim,
   parsed_at, indexed_at, enabled, created_by, updated_by)
SELECT CONCAT('R74合成手册-', n, '（性能测试用）'),
       1 + (n % 6),
       ELT(1 + (n % 4), '苹果', '华为', '小米', '联想'),
       CONCAT('MODEL-', LPAD(n % 40, 3, '0')),
       ELT(1 + (n % 4), '苹果', '华为', '小米', '联想'),
       LOWER(CONCAT('MODEL-', LPAD(n % 40, 3, '0'))),
       'v1',
       'R74 合成数据（无版权，仅用于性能测量）',
       CONCAT('r74-', n, '.pdf'),
       'application/pdf',
       1024 * 1024,
       SHA2(CONCAT('r74-doc-', n), 256),
       CONCAT('kb/r74/', n, '.pdf'),
       2, NULL, 0, 'ollama:bge-m3', 1024,
       NOW(3), NOW(3), 1, 'r74', 'r74'
  FROM (WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < {docs})
        SELECT n FROM seq) t;
"""


def chunk_block(chunks_per_doc, tag):
    # 4096 字节 = 1024 个 float32（小端）；前 512 个是 0.001，后 512 个是 1.0。
    # 注意：hex 必须按**小端**写。0.001f 的位模式是 0x3A83126F，落盘字节是 6F 12 83 3A；
    # 写成 '3A83126F' 会被解释成 6.9e28，dot 溢出成 Infinity（本轮实测踩过）。
    return f"""
-- ---- 片段：{chunks_per_doc} 块/篇（合成，标签 {tag}）----
SET @pat := CONCAT(REPEAT('6F12833A', 512), REPEAT('0000803F', 512));  -- 8192 hex 字符
INSERT INTO kb_chunk
  (document_id, parent_id, chunk_no, block_type, heading, section_path, content, content_hash,
   char_start, char_end, page_no, token_estimate, embedding_model, embedding_dim,
   embedding, embedding_norm)
WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < {chunks_per_doc})
SELECT d.id,
       NULL,
       s.n,
       1,
       CONCAT('第', s.n, '节 故障排查'),
       CONCAT(d.title, ' > 第', s.n, '节 故障排查'),
       REPEAT('屏幕显示异常排查步骤：先检查排线连接是否松动，再测量供电电压与背光升压电路，最后替换屏幕总成验证。', 15),
       SHA2(CONCAT(d.id, '-', s.n), 256),
       (s.n - 1) * 600,
       s.n * 600,
       s.n,
       300,
       'ollama:bge-m3',
       1024,
       UNHEX(CONCAT(SUBSTRING(@pat, 1 + 8 * (s.n % 1024)), SUBSTRING(@pat, 1, 8 * (s.n % 1024)))),
       22.627417
  FROM kb_document d
  JOIN seq s
 WHERE d.created_by = 'r74';
"""


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--docs", type=int, default=1000)
    parser.add_argument("--chunks-per-doc", type=int, required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--tag", default="")
    args = parser.parse_args()

    tag = args.tag or f"{args.docs}x{args.chunks_per_doc}"
    sql = HEADER + doc_block(args.docs, tag) + chunk_block(args.chunks_per_doc, tag)
    sql += """
UPDATE kb_document d
   SET chunk_count = (SELECT COUNT(*) FROM kb_chunk c WHERE c.document_id = d.id)
 WHERE d.created_by = 'r74';

SELECT COUNT(*) AS docs, (SELECT COUNT(*) FROM kb_chunk) AS chunks FROM kb_document;
"""
    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as handle:
        handle.write(sql)
    print("生成 %s（docs=%d chunks/doc=%d 预计 %d 块）"
          % (args.out, args.docs, args.chunks_per_doc, args.docs * args.chunks_per_doc))


if __name__ == "__main__":
    main()
