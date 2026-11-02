package com.wxxm.service.staff;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 审计主体的**显示名**解析（`ADR-0065` / `T-P315`）。
 *
 * <p>核心约束（不得违反）：
 * <ol>
 *   <li><b>只读</b>：只 `SELECT sys_user`，不写任何表，不改历史审计值；</li>
 *   <li><b>不改写主体</b>：`created_by/operator/uploaded_by` 落库的仍是 `ptype:id`，
 *       姓名只在**读取时**拼给前端，不参与持久化；</li>
 *   <li><b>不 N+1</b>：一批 id 只发**一条** `IN (...)` 查询；</li>
 *   <li><b>姓名是"当前名称"</b>，不是"操作时名称"。若将来需要后者，按 `ADR-0065` 另加快照列，
 *       不得把当前姓名伪装成历史事实。</li>
 * </ol>
 *
 * <p>软删/停用的处理：`sys_user.deleted_at IS NOT NULL` → `active=false`，
 * 姓名仍返回（便于识别"是谁离职的"），由前端决定如何标注。
 */
@Component
public class StaffDirectory {

    /** 稳定主体：`STAFF:{id}`。只认这一种前缀，其余（CUSTOMER/system/未知）一律不查库。 */
    private static final Pattern STAFF_ID = Pattern.compile("^STAFF:(\\d+)$");

    private final JdbcTemplate jdbcTemplate;

    public StaffDirectory(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * 员工的显示信息。
     *
     * @param id           `sys_user.id`
     * @param displayName  `real_name` 优先，缺失回落 `username`
     * @param active       `status=1` 且未软删
     */
    public record StaffRef(long id, String displayName, boolean active) {
    }

    /**
     * 批量解析显示名。**一次 SQL**，不会按行发查询。
     *
     * @param actorValues 审计字段原值集合（如 `STAFF:3`）；非 `STAFF:{id}` 的会被忽略
     * @return id → 显示信息；查不到的 id 不出现在结果里（调用方自行回退到 `员工 #id`）
     */
    public Map<Long, StaffRef> resolveByActors(Collection<String> actorValues) {
        Set<Long> ids = new LinkedHashSet<>();
        if (actorValues != null) {
            for (String raw : actorValues) {
                Long id = parseStaffId(raw);
                if (id != null) {
                    ids.add(id);
                }
            }
        }
        return byIds(ids);
    }

    /**
     * 按 id 批量取显示名（一次查询）。
     *
     * @param ids 员工 id；空集合直接返回空 Map，不发 SQL
     */
    public Map<Long, StaffRef> byIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        String sql = "SELECT id, username, real_name, status, deleted_at FROM sys_user WHERE id IN (" + placeholders + ")";
        Map<Long, StaffRef> result = new HashMap<>();
        jdbcTemplate.query(sql, rs -> {
            long id = rs.getLong("id");
            String realName = rs.getString("real_name");
            String username = rs.getString("username");
            String name = (realName != null && !realName.isBlank()) ? realName : username;
            boolean active = rs.getInt("status") == 1 && rs.getTimestamp("deleted_at") == null;
            result.put(id, new StaffRef(id, name, active));
        }, ids.toArray());
        return result;
    }

    /** 解析 `STAFF:{id}`；不是该形态返回 `null`（调用方不得据此臆造员工）。 */
    public static Long parseStaffId(String raw) {
        if (raw == null) {
            return null;
        }
        Matcher m = STAFF_ID.matcher(raw.trim());
        return m.matches() ? Long.valueOf(m.group(1)) : null;
    }
}
