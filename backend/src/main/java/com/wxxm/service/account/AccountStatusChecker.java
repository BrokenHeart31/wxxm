package com.wxxm.service.account;

import com.wxxm.mapper.AdminQueryMapper;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 员工授权代次与可用性判定（ADR-0097）。
 * 认证边界通过 freshState 实时读库，不经过旧缓存窗口；
 * 已绑定角色代次之和避免 MAX 掩盖低代次角色的变化。
 * 缓存仅保留给非认证调用方，写操作可主动失效。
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
        return freshState(userId).version();
    }

    /** 认证安全边界实时读库，不使用缓存窗口。 */
    public State freshState(Long userId) {
        if (userId == null) return State.MISSING;
        return load(userId);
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
