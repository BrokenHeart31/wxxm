package com.wxxm.service.account;

import com.wxxm.mapper.AdminQueryMapper;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 账号可用性 + **授权代次**判定（`P6` 一轮 4.1；二轮 `T-P615` 扩展）。
 *
 * <p><b>为什么需要它</b>：JWT 是无状态的，令牌里的 perms 最长 30 分钟才过期（`ADR-0048`）。
 * 只依赖令牌会有两个真实问题：
 * <ol>
 *   <li>管理员停用某人后，对方仍能继续操作最多 30 分钟；</li>
 *   <li>管理员改了角色授权（或调了某人的角色/网点）后，对方仍拿着**旧权限**操作——
 *       这是"看着改了其实没生效"的假象，也是提权/降权事故的常见来源。</li>
 * </ol>
 *
 * <p><b>做法</b>：每个请求校验一次账号状态与授权代次，结果缓存 {@value #TTL_MS} 毫秒。
 * 代次 = `u{sys_user.auth_version}r{max(sys_role.auth_version)}`：
 * <ul>
 *   <li>改某角色授权 → 该角色代次 +1 → 只影响持有该角色的人；</li>
 *   <li>调某人角色/网点/口令/状态 → 该用户代次 +1 → 只影响这一个人；</li>
 *   <li>多实例：所有实例都读同一张表，最坏 {@value #TTL_MS} 毫秒后收敛，
 *       **不依赖**进程内广播（本项目无 Redis / 消息队列，`ADR-0035`）。</li>
 * </ul>
 *
 * <p>生效延迟因此是**秒级（≤3s）**，不是瞬时——这一点必须如实写进文档，不能宣称"立即失效"。
 * 本进程内的写操作会主动 {@link #invalidate}，所以本实例是即时的。
 *
 * <p>成本：每个活跃账号每 3 秒最多一次主键 + 角色聚合查询。
 */
@Component
public class AccountStatusChecker {

    /** 缓存有效期（毫秒）。3 秒是"撤销及时性"与"每请求一次 DB"的折中。 */
    static final long TTL_MS = 3_000L;

    /** 请求属性：令牌本身有效但授权代次已过期（由 EntryPoint 翻成 401 + 明确原因）。 */
    public static final String ATTR_STALE = "wxxm.auth.stale";

    private final AdminQueryMapper query;
    private final Map<Long, Entry> cache = new ConcurrentHashMap<>();

    public AccountStatusChecker(AdminQueryMapper query) {
        this.query = query;
    }

    /**
     * 账号是否仍然可用（存在、未软删、status=1）。
     *
     * @param userId sys_user.id
     * @return true = 可用
     */
    public boolean isActive(Long userId) {
        return state(userId).active();
    }

    /**
     * 账号状态 + 当前授权代次。
     *
     * @param userId sys_user.id
     * @return 不可变状态；用户不存在时返回 {@link State#MISSING}
     */
    public State state(Long userId) {
        if (userId == null) {
            return State.MISSING;
        }
        long now = System.currentTimeMillis();
        Entry cached = cache.get(userId);
        if (cached != null && cached.expiresAt > now) {
            return cached.state;
        }
        State loaded = load(userId);
        cache.put(userId, new Entry(loaded, now + TTL_MS));
        return loaded;
    }

    /** 状态/授权变更后主动失效（本进程立即生效）。 */
    public void invalidate(Long userId) {
        if (userId != null) {
            cache.remove(userId);
        }
    }

    /**
     * 绕过缓存读取最新代次（签发令牌时使用）。
     *
     * <p>登录/续期必须拿**签发时刻**的真实代次，否则刚改完权限就登录会拿到缓存里的旧值，
     * 新令牌下一次请求立刻被判过期。
     *
     * @param userId sys_user.id
     * @return 代次字符串；用户不存在时 {@code null}
     */
    public String freshVersion(Long userId) {
        if (userId == null) {
            return null;
        }
        State loaded = load(userId);
        cache.put(userId, new Entry(loaded, System.currentTimeMillis() + TTL_MS));
        return loaded.version();
    }

    /**
     * 角色级授权变更后清空全部缓存。
     *
     * <p>改一个角色会影响"N 个用户"，逐个失效需要先查成员列表；直接清空这张小表更简单，
     * 代价只是下一次请求多一次查询。
     */
    public void invalidateAll() {
        cache.clear();
    }

    /** 测试用：清空缓存，避免用例之间互相影响。 */
    public void clear() {
        cache.clear();
    }

    private State load(Long userId) {
        Map<String, Object> row = query.findAuthFacts(userId);
        if (row == null || row.isEmpty()) {
            return State.MISSING;
        }
        Integer status = intOf(row, "status");
        Object deletedAt = row.get("deleted_at") != null ? row.get("deleted_at") : row.get("deletedAt");
        boolean active = deletedAt == null && status != null && status == 1;
        long userVersion = longOf(row, "auth_version", "authVersion");
        long roleVersion = longOf(row, "role_version", "roleVersion");
        return new State(active, "u" + userVersion + "r" + roleVersion);
    }

    private static Integer intOf(Map<String, Object> row, String key) {
        Object value = row.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        return Integer.valueOf(String.valueOf(value));
    }

    private static long longOf(Map<String, Object> row, String snake, String camel) {
        Object value = row.get(snake);
        if (value == null) {
            value = row.get(camel);
        }
        if (value == null) {
            return 0L;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.parseLong(String.valueOf(value));
    }

    /**
     * 账号的可用性与授权代次。
     *
     * @param active  是否存在且启用
     * @param version 授权代次（`u{userVer}r{roleVer}`）；账号不存在时为 {@code null}
     */
    public record State(boolean active, String version) {

        /** 用户不存在 / 已软删。 */
        public static final State MISSING = new State(false, null);
    }

    private record Entry(State state, long expiresAt) {
    }
}
