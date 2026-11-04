import com.wxxm.config.KnowledgeProperties;
import com.wxxm.mapper.KbChunkMapper;
import com.wxxm.service.knowledge.embed.EmbeddingProvider;
import com.wxxm.service.knowledge.retrieval.KnowledgeRetriever;
import com.wxxm.vo.KbChunkRow;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * R74 规模压测夹具（P4 第三轮审测；**只读生产代码，不改一行**）。
 *
 * <p>为什么要复刻而不是"打个 HTTP 就完事"：完整请求只能给出端到端数字，
 * 无法回答"时间花在 SQL、BLOB 传输、余弦、BM25 还是 RRF"。这里用**真实类**：
 * <ul>
 *   <li>{@link KbChunkMapper} 走 MyBatis 真代理，SQL 就是生产里那条（不是抄一份）；</li>
 *   <li>{@link KnowledgeRetriever#search} 是生产实现，参数来自同一条配置链路；</li>
 *   <li>BM25 / 余弦用反射调用**同一个私有方法**，因此拆分出来的耗时能与总耗时对上；</li>
 *   <li>embedding 用预取向量（桩），把模型耗时排除在"检索计算"之外，另用 HTTP 单测。</li>
 * </ul>
 *
 * <p>输出 UTF-8 JSON 到 stdout，由 `tools/perf/r74_run.py` 收集。
 */
public final class R74Bench {

    private static final String SELECT_NO_BLOB = """
            SELECT c.id AS chunk_id, c.document_id, c.parent_id, c.chunk_no, c.block_type,
                   c.heading, c.section_path, c.content, c.page_no,
                   c.embedding_model, c.embedding_dim, c.embedding_norm,
                   d.title AS doc_title, d.doc_type, d.doc_version, d.brand, d.device_model, d.source
              FROM kb_chunk c
              JOIN kb_document d ON d.id = c.document_id
             WHERE d.status = 2 AND d.enabled = 1 AND d.deleted_at IS NULL
               AND c.block_type IN (1,2)
               AND c.embedding_model = ? AND c.embedding_dim = ?
             ORDER BY c.document_id ASC, c.chunk_no ASC
             LIMIT ?
            """;

    private R74Bench() {
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> opt = parse(args);
        String url = opt.get("url");
        String user = opt.get("user");
        String pass = opt.get("pass");
        String query = opt.getOrDefault("query", "屏幕闪烁怎么排查");
        int warmup = Integer.parseInt(opt.getOrDefault("warmup", "30"));
        int iterations = Integer.parseInt(opt.getOrDefault("iterations", "100"));
        int candidateLimit = Integer.parseInt(opt.getOrDefault("candidate-limit", "2000"));
        int scanLimit = Integer.parseInt(opt.getOrDefault("scan-limit", "0"));
        String brand = opt.get("brand");
        String model = opt.get("device-model");
        float[] queryVector = loadVector(opt.get("vector-file"));

        PooledDataSource ds = new PooledDataSource("com.mysql.cj.jdbc.Driver", url, user, pass);
        ds.setPoolMaximumActiveConnections(4);
        Configuration cfg = new Configuration(new Environment("r74", new JdbcTransactionFactory(), ds));
        cfg.setMapUnderscoreToCamelCase(true);
        cfg.addMapper(KbChunkMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(cfg);

        KnowledgeProperties props = new KnowledgeProperties();
        props.getRetrieval().setCandidateLimit(candidateLimit);
        EmbeddingProvider stub = new StubProvider(queryVector);

        KnowledgeRetriever retriever;
        // 用真实 mapper：SQL 由 MyBatis 从生产注解里解析，不抄写、不改写。
        KbChunkMapper mapper = new SessionMapper(factory);
        retriever = new KnowledgeRetriever(mapper, stub, props);

        Method bm25 = KnowledgeRetriever.class.getDeclaredMethod("bm25", String.class, List.class);
        bm25.setAccessible(true);
        Method cosine = KnowledgeRetriever.class.getDeclaredMethod("cosine", float[].class, double.class,
                List.class);
        cosine.setAccessible(true);
        double queryNorm = 1.0;
        double norm = 0;
        for (float value : queryVector) {
            norm += (double) value * value;
        }
        queryNorm = Math.sqrt(norm);

        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

        // ---------------- 预热
        for (int i = 0; i < warmup; i++) {
            retriever.search(query, brand, model, null, 10);
        }

        List<Double> sqlMs = new ArrayList<>();
        List<Double> sqlNoBlobMs = new ArrayList<>();
        List<Double> totalMs = new ArrayList<>();
        List<Double> bm25Ms = new ArrayList<>();
        List<Double> cosMs = new ArrayList<>();
        List<Double> allocTotal = new ArrayList<>();
        int candidateCount = -1;
        int rowsLoaded = 0;
        long bytesLoaded = 0;
        List<KbChunkRow> lastCandidates = null;

        for (int i = 0; i < iterations; i++) {
            // ---- 1) 纯 SQL + BLOB 加载
            long t0 = System.nanoTime();
            List<KbChunkRow> rows;
            try (SqlSession session = factory.openSession()) {
                rows = session.getMapper(KbChunkMapper.class)
                        .findSearchCandidates(brand, model, null, "ollama:bge-m3", 1024, candidateLimit);
            }
            long t1 = System.nanoTime();
            sqlMs.add((t1 - t0) / 1e6);
            if (lastCandidates == null) {
                rowsLoaded = rows.size();
                long bytes = 0;
                for (KbChunkRow row : rows) {
                    bytes += row.embedding == null ? 0 : row.embedding.length;
                }
                bytesLoaded = bytes;
                lastCandidates = rows;
            }
            // ---- 2) 同条件但不取 embedding 列（隔离 BLOB 传输成本）
            long t2 = System.nanoTime();
            try (Connection conn = ds.getConnection();
                 PreparedStatement ps = conn.prepareStatement(SELECT_NO_BLOB)) {
                ps.setString(1, "ollama:bge-m3");
                ps.setInt(2, 1024);
                ps.setInt(3, candidateLimit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        rs.getLong(1);
                        rs.getString(7);
                    }
                }
            }
            long t3 = System.nanoTime();
            sqlNoBlobMs.add((t3 - t2) / 1e6);

            // ---- 3) BM25
            long t4 = System.nanoTime();
            Object lexical = bm25.invoke(null, query, rows);
            long t5 = System.nanoTime();
            bm25Ms.add((t5 - t4) / 1e6);

            // ---- 4) 余弦
            long t6 = System.nanoTime();
            Object cosineScores = cosine.invoke(retriever, queryVector, queryNorm, rows);
            long t7 = System.nanoTime();
            cosMs.add((t7 - t6) / 1e6);
            if (cosineScores == null || lexical == null) {
                throw new IllegalStateException("反射调用失败");
            }

            // ---- 5) 完整检索（含 SQL + BM25 + 余弦 + RRF + 门控）
            long a0 = threads.getCurrentThreadAllocatedBytes();
            long t8 = System.nanoTime();
            KnowledgeRetriever.Outcome outcome = retriever.search(query, brand, model, null, 10);
            long t9 = System.nanoTime();
            long a1 = threads.getCurrentThreadAllocatedBytes();
            totalMs.add((t9 - t8) / 1e6);
            allocTotal.add((double) (a1 - a0));
            candidateCount = outcome.candidates();
        }

        // ---------------- 全量扫描成本（若不设候选上限）
        Map<String, Object> scan = new LinkedHashMap<>();
        if (scanLimit > 0) {
            long t0 = System.nanoTime();
            int count = 0;
            long bytes = 0;
            try (Connection conn = ds.getConnection();
                 PreparedStatement ps = conn.prepareStatement(
                         SELECT_NO_BLOB.replace("c.embedding_norm,", "c.embedding_norm, c.embedding,")
                                 .replace("LIMIT ?", "LIMIT ?"))) {
                ps.setString(1, "ollama:bge-m3");
                ps.setInt(2, 1024);
                ps.setInt(3, scanLimit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        count++;
                        byte[] blob = rs.getBytes("embedding");
                        bytes += blob == null ? 0 : blob.length;
                    }
                }
            }
            long t1 = System.nanoTime();
            scan.put("limit", scanLimit);
            scan.put("rowsReturned", count);
            scan.put("blobBytes", bytes);
            scan.put("elapsedMs", (t1 - t0) / 1e6);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query", query);
        out.put("brand", brand);
        out.put("deviceModel", model);
        out.put("candidateLimit", candidateLimit);
        out.put("candidatesReturned", candidateCount);
        out.put("rowsLoadedFirstIteration", rowsLoaded);
        out.put("vectorBytesLoaded", bytesLoaded);
        out.put("candidateContentChars", lastCandidates == null ? 0
                : lastCandidates.stream().mapToInt(r -> r.content == null ? 0 : r.content.length()).sum());
        out.put("iterations", iterations);
        out.put("warmup", warmup);
        out.put("sqlWithBlobMs", stat(sqlMs));
        out.put("sqlNoBlobMs", stat(sqlNoBlobMs));
        out.put("blobTransferMsApprox", stat(subtract(sqlMs, sqlNoBlobMs)));
        out.put("bm25Ms", stat(bm25Ms));
        out.put("cosineMs", stat(cosMs));
        out.put("totalSearchMs", stat(totalMs));
        out.put("rrfGateSortMsResidual", stat(subtract(totalMs, add(sqlMs, bm25Ms, cosMs))));
        out.put("allocBytesPerSearch", stat(allocTotal));
        out.put("fullScan", scan);
        out.put("heapUsedAfterMb", (Runtime.getRuntime().totalMemory()
                - Runtime.getRuntime().freeMemory()) / 1024.0 / 1024.0);
        out.put("javaVersion", System.getProperty("java.version"));

        System.out.println("{\"ok\":true,\"data\":" + toJson(out) + "}");
        System.exit(0);
    }

    // ---------------------------------------------------------------- 工具

    private static Map<String, String> parse(String[] args) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String arg : args) {
            int eq = arg.indexOf('=');
            if (eq > 0) {
                map.put(arg.substring(0, eq).replaceFirst("^--", ""), arg.substring(eq + 1));
            }
        }
        return map;
    }

    private static float[] loadVector(String path) throws Exception {
        if (path == null) {
            float[] vec = new float[1024];
            Arrays.fill(vec, 0.03125f);
            return vec;
        }
        String text = new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(path)),
                java.nio.charset.StandardCharsets.UTF_8).trim();
        String[] parts = text.split(",");
        float[] vec = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            vec[i] = Float.parseFloat(parts[i].trim());
        }
        return vec;
    }

    private static List<Double> add(List<Double> a, List<Double> b, List<Double> c) {
        List<Double> out = new ArrayList<>(a.size());
        for (int i = 0; i < a.size(); i++) {
            out.add(a.get(i) + b.get(i) + c.get(i));
        }
        return out;
    }

    private static List<Double> subtract(List<Double> a, List<Double> b) {
        List<Double> out = new ArrayList<>(a.size());
        for (int i = 0; i < a.size(); i++) {
            out.add(a.get(i) - b.get(i));
        }
        return out;
    }

    private static Map<String, Object> stat(List<Double> values) {
        if (values.isEmpty()) {
            return Map.of();
        }
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(Double::compare);
        double sum = 0;
        for (double v : sorted) {
            sum += v;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("n", sorted.size());
        out.put("p50", round(pct(sorted, 0.50)));
        out.put("p95", round(pct(sorted, 0.95)));
        out.put("p99", round(pct(sorted, 0.99)));
        out.put("max", round(sorted.get(sorted.size() - 1)));
        out.put("mean", round(sum / sorted.size()));
        return out;
    }

    private static double pct(List<Double> sorted, double q) {
        if (sorted.isEmpty()) {
            return 0;
        }
        int index = (int) Math.ceil(q * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
    }

    private static double round(double v) {
        return Math.round(v * 1000d) / 1000d;
    }

    private static String toJson(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Map<?, ?> map) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append('"').append(entry.getKey()).append("\":").append(toJson(entry.getValue()));
            }
            return sb.append('}').toString();
        }
        if (value instanceof Number || value instanceof Boolean) {
            return String.valueOf(value);
        }
        return "\"" + String.valueOf(value).replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /** 每次检索开新 session（与 Spring 每请求一个 SqlSession 一致，避免一级缓存命中）。 */
    private static final class SessionMapper implements KbChunkMapper {
        private final SqlSessionFactory factory;

        SessionMapper(SqlSessionFactory factory) {
            this.factory = factory;
        }

        @Override
        public List<KbChunkRow> findSearchCandidates(String brand, String deviceModel, List<Integer> docTypes,
                                                     String modelId, int dimension, int limit) {
            try (SqlSession session = factory.openSession()) {
                return session.getMapper(KbChunkMapper.class)
                        .findSearchCandidates(brand, deviceModel, docTypes, modelId, dimension, limit);
            }
        }

        @Override
        public int insertBatch(List<com.wxxm.entity.KbChunk> chunks) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int insertOne(com.wxxm.entity.KbChunk chunk) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int deleteByDocument(Long documentId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<com.wxxm.entity.KbChunk> findByDocument(Long documentId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long countSearchable(Long documentId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long countSearchableByModel(String modelId, int dimension) {
            throw new UnsupportedOperationException();
        }
    }

    /** 预取向量桩：把模型耗时从"检索计算"里剥离。 */
    private record StubProvider(float[] vector) implements EmbeddingProvider {
        @Override
        public String modelId() {
            return "ollama:bge-m3";
        }

        @Override
        public int dimension() {
            return vector.length;
        }

        @Override
        public boolean semantic() {
            return true;
        }

        @Override
        public float[] embed(String text) {
            return vector;
        }
    }
}
