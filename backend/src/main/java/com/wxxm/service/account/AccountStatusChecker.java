package com.wxxm.service.account;

import com.wxxm.entity.SysUser;
import com.wxxm.mapper.SysUserMapper;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 账号可用性判定（`P6` 第一轮 / 4.1 "停用账号后的 Token 行为"）。
 *
 * <p><b>为什么需要它</b>：JWT 是无状态的，令牌里的 perms 最长 30 分钟才过期（`ADR-0048`）。
 * 如果只依赖令牌，管理员停用某人后，对方仍能继续操作最多 30 分钟 —— 这不符合
 * "停用账号不能继续正常使用"的验收要求。
 *
 * <p><b>做法</b>：每个请求校验一次账号状态，结果缓存 {@value #TTL_MS} 毫秒。
 * 因此停用/删除的生效延迟是**秒级（≤5s）**，不是瞬时——这一点必须如实写进文档，
 * 不能宣称"立即失效"。账号状态变更时由 {@code AdminUserService} 主动 {@link #invalidate}，
 * 使本进程内立即生效；多实例部署时其它实例仍有 ≤5s 的窗口。
 *
 * <p>成本：每个活跃账号每 5 秒最多一次主键查询；不引入新依赖、不做分布式缓存。
 */
@Component
public class AccountStatusChecker {

    /** 缓存有效期（毫秒）。取 5 秒是"及时性"与"每请求一次 DB"的折中。 */
    static final long TTL_MS = 5_000L;

    private final SysUserMapper userMapper;
    private final Map<Long, Entry> cache = new ConcurrentHashMap<>();

    public AccountStatusChecker(SysUserMapper userMapper) {
        this.userMapper = userMapper;
    }

    /**
     * 账号是否仍然可用（存在、未软删、status=1）。
     *
     * @param userId sys_user.id
     * @return true = 可用
     */
    public boolean isActive(Long userId) {
        if (userId == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        Entry cached = cache.get(userId);
        if (cached != null && cached.expiresAt > now) {
            return cached.active;
        }
        boolean active = load(userId);
        cache.put(userId, new Entry(active, now + TTL_MS));
        return active;
    }

    /** 状态变更后主动失效（本进程立即生效）。 */
    public void invalidate(Long userId) {
        if (userId != null) {
            cache.remove(userId);
        }
    }

    /** 测试用：清空缓存，避免用例之间互相影响。 */
    public void clear() {
        cache.clear();
    }

    private boolean load(Long userId) {
        SysUser user = userMapper.selectById(userId);
        return user != null && user.getDeletedAt() == null
                && user.getStatus() != null && user.getStatus() == 1;
    }

    private record Entry(boolean active, long expiresAt) {
    }
}
