package com.wxxm.it;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 集成测试的**隔离库守卫**（`P6` 第一轮 / P5 遗留 3.2）。
 *
 * <p>背景：共享库 `wxxm_test` 里既有演示数据，也有运行实例写入的真实知识文档。
 * 以前 IT 默认连它，导致
 * <ul>
 *   <li>全量重建把不属于测试的 22 篇文档置为失败；</li>
 *   <li>分页用例统计到 542 而不是 520；</li>
 *   <li>这些副作用留在共享库里，下一次跑助手检索直接 <code>searchableChunks=0</code>。</li>
 * </ul>
 *
 * <p>本守卫做三件事：
 * <ol>
 *   <li>开跑前打印 <code>DATABASE()</code> 与 <code>CURRENT_USER()</code>（证据，不靠推断）；</li>
 *   <li>schema 必须以 {@code wxxm_it_} / {@code wxxm_e2e_} / {@code wxxm_qa_} / {@code wxxm_t113} 开头；</li>
 *   <li>否则**立即失败**，并提示如何创建隔离库——绝不"先跑跑看"。</li>
 * </ol>
 * 刻意不提供"允许 wxxm_test 的开关"：一旦留口子，下一次一定有人打开它。
 */
public final class IsolatedSchemaGuard {

    private static final Set<String> PRINTED = ConcurrentHashMap.newKeySet();

    private IsolatedSchemaGuard() {
    }

    /**
     * 校验当前连接指向隔离 schema。
     *
     * @param jdbc      测试数据源
     * @param testClass 测试类名（只用于打印一次身份）
     * @throws IllegalStateException 非隔离 schema
     */
    public static void require(JdbcTemplate jdbc, String testClass) {
        String schema = jdbc.queryForObject("SELECT DATABASE()", String.class);
        String user = jdbc.queryForObject("SELECT CURRENT_USER()", String.class);
        if (PRINTED.add(testClass)) {
            System.out.printf("[IT-ISOLATION] class=%s DATABASE()=%s CURRENT_USER()=%s%n",
                    testClass, schema, user);
        }
        if (schema == null || !isIsolated(schema)) {
            throw new IllegalStateException("""
                    拒绝在非隔离库上运行集成测试：DATABASE()=%s CURRENT_USER()=%s
                    允许的前缀：wxxm_it_* / wxxm_e2e_* / wxxm_qa_* / wxxm_t113
                    请先创建隔离库（克隆 + V1~V16 迁移）并通过 WXXM_DB_NAME 指过去；
                    不要用共享演示库 wxxm_test 跑写测试。
                    """.formatted(schema, user));
        }
    }

    /** schema 是否属于隔离命名空间。 */
    public static boolean isIsolated(String schema) {
        if (schema == null) {
            return false;
        }
        String s = schema.toLowerCase();
        return s.startsWith("wxxm_it_") || s.startsWith("wxxm_e2e_")
                || s.startsWith("wxxm_qa_") || s.equals("wxxm_t113");
    }
}
