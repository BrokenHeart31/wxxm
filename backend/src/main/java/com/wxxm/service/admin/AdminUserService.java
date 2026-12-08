package com.wxxm.service.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.wxxm.vo.PageResult;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.audit.AuditEvent;
import com.wxxm.common.audit.AuditRecorder;
import com.wxxm.common.exception.ApiException;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.dto.admin.AdminRequests;
import com.wxxm.entity.Branch;
import com.wxxm.entity.SysUser;
import com.wxxm.mapper.AdminQueryMapper;
import com.wxxm.mapper.BranchMapper;
import com.wxxm.mapper.SysUserMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.account.AccountStatusChecker;
import com.wxxm.vo.admin.AdminViews;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 员工账户管理（`P6` 第一轮 / 4.1）。
 *
 * <p><b>安全纪律</b>（每条都有对应测试）：
 * <ol>
 *   <li>口令只以 BCrypt 落库；接口最多返回"已重置"，**从不回显**新口令；</li>
 *   <li>编辑接口**不接受** username / status / roles / passwordHash —— 想改走专用端点，
 *       每个专用端点有自己的守卫与审计动作码；</li>
 *   <li>不能停用自己；不能改自己的角色（防自我提权）；</li>
 *   <li>不能停用"最后一个在用管理员"，也不能把最后一个管理员降级；</li>
 *   <li>停用后：刷新令牌立即失效（AuthService 已校验状态），访问令牌由
 *       {@link AccountStatusChecker} 在下次受保护请求实时切断（已在执行的请求不回撤）。</li>
 * </ol>
 *
 * <p><b>并发纪律（`T-P620` / P0-1）</b>：会改变"有效 ADMIN 数量"的写操作
 * （停用、降级、提权、新建管理员）一律先取 {@link LastAdminGuard} 的数据库行锁，
 * 再用**当前读**复核数量，判断与写入在同一事务内完成。详见该类的注释。
 * 刻意**不**用 `synchronized` / 本地锁：应用是多实例部署，进程内锁挡不住另一个实例。
 *
 * <p>数据范围：账户管理是**全局**能力（ADMIN），不按网点过滤；列表里的网点只是归属信息。
 */
@Service
public class AdminUserService {

    private static final Pattern USERNAME = Pattern.compile("^[a-z][a-z0-9_]{2,31}$");
    private static final Pattern PHONE = Pattern.compile("^1[3-9]\\d{9}$");
    private static final int PASSWORD_MIN = 10;
    private static final int PASSWORD_MAX = 64;
    private static final long MAX_PAGE_SIZE = 100;

    /**
     * 锁竞争的重试次数。
     *
     * <p>正常路径下所有"改管理员数量"的事务都在同一行上串行，等待时间是一次事务的长度
     * （毫秒级）。重试只为覆盖两种情况：死锁被 InnoDB 选中回滚、`innodb_lock_wait_timeout`。
     * 两者都是**可安全重放**的（事务已完整回滚），所以重试不会产生半写状态。
     */
    private static final int MAX_LOCK_ATTEMPTS = 3;

    private final SysUserMapper userMapper;
    private final AdminQueryMapper query;
    private final BranchMapper branchMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuditRecorder audit;
    private final AccountStatusChecker statusChecker;
    private final TransactionTemplate txTemplate;
    private final LastAdminGuard lastAdminGuard;
    private final com.wxxm.mapper.AuthSessionMapper sessions;

    public AdminUserService(SysUserMapper userMapper, AdminQueryMapper query, BranchMapper branchMapper,
                            PasswordEncoder passwordEncoder, AuditRecorder audit,
                            AccountStatusChecker statusChecker, PlatformTransactionManager txManager,
                            com.wxxm.mapper.AuthSessionMapper sessions) {
        this.userMapper = userMapper;
        this.query = query;
        this.branchMapper = branchMapper;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
        this.statusChecker = statusChecker;
        this.sessions = sessions;
        this.lastAdminGuard = new LastAdminGuard(query);
        this.txTemplate = new TransactionTemplate(txManager);
    }

    // ------------------------------------------------------------------ 查询

    /**
     * 账户列表。
     *
     * @param keyword  匹配 username / realName / phone（任意一个包含即命中）
     * @param roleCode 角色码（空 = 不限）；不存在的角色码返回空页而不是 400 —— 筛选条件不该报错
     * @param branchId 网点（空 = 不限）
     * @param status   1 启用 / 0 停用 / null 全部
     */
    public PageResult<AdminViews.UserView> list(String keyword, String roleCode, Long branchId, Integer status,
                                                long current, long size, AuthPrincipal me) {
        long pageNo = Math.max(1, current);
        long pageSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);

        Long roleId = null;
        if (roleCode != null && !roleCode.isBlank()) {
            roleId = query.findEnabledRoleId(roleCode.trim());
            if (roleId == null) {
                return PageResult.of(List.of(), 0L, pageNo, pageSize);
            }
        }

        LambdaQueryWrapper<SysUser> qw = Wrappers.lambdaQuery();
        qw.isNull(SysUser::getDeletedAt);
        String kw = keyword == null ? "" : keyword.trim();
        if (!kw.isEmpty()) {
            qw.and(w -> w.like(SysUser::getUsername, kw)
                    .or().like(SysUser::getRealName, kw)
                    .or().like(SysUser::getPhone, kw));
        }
        if (status != null) {
            qw.eq(SysUser::getStatus, status);
        }
        if (branchId != null) {
            qw.eq(SysUser::getBranchId, branchId);
        }
        if (roleId != null) {
            // roleId 来自数据库，非用户输入，拼接安全
            qw.inSql(SysUser::getId, "SELECT user_id FROM sys_user_role WHERE role_id = " + roleId);
        }
        qw.orderByDesc(SysUser::getId);

        Page<SysUser> page = userMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        List<AdminViews.UserView> rows = toViews(page.getRecords(), me);
        return PageResult.of(rows, page.getTotal(), pageNo, pageSize);
    }

    public AdminViews.UserView detail(Long id, AuthPrincipal me) {
        SysUser user = requireUser(id);
        List<AdminViews.UserView> views = toViews(List.of(user), me);
        return views.get(0);
    }

    // ------------------------------------------------------------------ 写

    @Transactional
    public AdminViews.UserView create(AdminRequests.UserCreate req, AuthPrincipal me) {
        if (req == null) {
            throw new BadRequestException("请求体必填");
        }
        String username = req.username() == null ? "" : req.username().trim().toLowerCase(Locale.ROOT);
        if (!USERNAME.matcher(username).matches()) {
            throw new BadRequestException("登录名需为 3~32 位小写字母/数字/下划线，且以字母开头");
        }
        if (query.countActiveUsername(username) > 0) {
            throw new BadRequestException("登录名已存在：" + username);
        }
        String realName = requireText(req.realName(), "姓名", 2, 32);
        String phone = optionalPhone(req.phone());
        Branch branch = requireBranch(req.branchId());
        List<Long> roleIds = resolveRoles(req.roleCodes());
        String password = validatePassword(req.password(), username);

        // 新建管理员会**增加**有效管理员数量，本身不破坏不变量；
        // 仍然先取同一把锁，是为了让"所有改管理员数量的事务"共享同一加锁顺序（避免将来引入死锁）。
        if (containsAdmin(req.roleCodes())) {
            lastAdminGuard.lockAndLoadActiveAdminIds();
        }

        SysUser user = new SysUser();
        user.setUsername(username);
        user.setRealName(realName);
        user.setPhone(phone);
        user.setBranchId(branch.getId());
        user.setStatus(1);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setCreatedBy(AuditActor.current());
        user.setUpdatedBy(AuditActor.current());
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(LocalDateTime.now());
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException ex) {
            // 并发创建同名账号：唯一键 uk_sys_user_username 挡下第二个写。
            // 这是**业务冲突**（登录名已被占用），不是系统异常——不能让客户端看到 500。
            throw new BadRequestException("登录名已存在：" + username);
        }

        replaceRoles(user.getId(), roleIds);
        audit.record(new AuditEvent(AuditActor.current(), "sys.user.create", username,
                Map.of("userId", user.getId(), "branchId", branch.getId(), "roles", req.roleCodes())));
        return detail(user.getId(), me);
    }

    /**
     * 编辑员工资料（`P1-3`：必须带 `expectedVersion`）。
     *
     * <p><b>原实现的问题</b>：直接 `updateById`，两个管理员同时 PATCH 同一员工时后写静默覆盖，
     * 谁都不会收到冲突提示。现在版本比对进入 `WHERE`，0 行受影响即 409。
     *
     * <p>版本与"授权代次"分开（`ADR-0085`）：只有**网点变化**才换代次（因为网点进了令牌 claims），
     * 改姓名/手机号不踢人下线——但两者都会推进 `row_version`，所以并发编辑仍会被拦住。
     */
    @Transactional
    public AdminViews.UserView update(Long id, AdminRequests.UserUpdate req, AuthPrincipal me) {
        if (req == null) {
            throw new BadRequestException("请求体必填");
        }
        long expected = requireExpectedVersion(req.expectedVersion());
        SysUser user = requireUser(id);
        String realName = requireText(req.realName(), "姓名", 2, 32);
        String phone = optionalPhone(req.phone());
        Branch branch = requireBranch(req.branchId());

        Map<String, Object> changes = new LinkedHashMap<>();
        changes.put("realName", realName);
        boolean branchChanged = !java.util.Objects.equals(user.getBranchId(), branch.getId());
        if (branchChanged) {
            changes.put("branchFrom", user.getBranchId());
            changes.put("branchTo", branch.getId());
        }
        int affected = query.updateProfileIfVersionMatches(user.getId(), realName, phone, branch.getId(),
                expected, AuditActor.current());
        if (affected != 1) {
            throw conflictOnUser(user.getId(), expected);
        }
        if (branchChanged) {
            // 网点是数据范围维度且进了令牌 claims：不换代次，对方会继续按旧网点读数据（ADR-0081）。
            bumpAuthVersion(user.getId());
            changes.put("authVersionBumped", true);
        }
        changes.put("version", expected + 1);
        audit.record(new AuditEvent(AuditActor.current(), "sys.user.update", user.getUsername(), changes));
        return detail(id, me);
    }

    /**
     * 版本冲突的统一出口（409 + `currentVersion`）。
     *
     * <p>返回 409 而不是 400：这是**并发语义**，不是参数错误（`ADR-0052`）。
     * 前端据此提示"已被他人修改，已刷新"，而不是让用户以为是表单填错。
     */
    private ConflictException conflictOnUser(Long userId, long expected) {
        Long current = query.findRowVersion(userId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("currentVersion", current == null ? 0L : current);
        data.put("expectedVersion", expected);
        return new ConflictException("该账号已被其他管理员修改，请刷新后重试", data);
    }

    private static long requireExpectedVersion(Long expected) {
        if (expected == null) {
            throw new BadRequestException("expectedVersion 必填（先读取当前版本再提交）");
        }
        if (expected < 0) {
            throw new BadRequestException("expectedVersion 非法");
        }
        return expected;
    }

    /**
     * 启用 / 停用账号。
     *
     * <p>**P0-1 的修复点**：判断"是不是最后一个管理员"与写入状态必须在同一事务内，
     * 且判断必须在 {@link LastAdminGuard} 的数据库行锁之后、用当前读完成。
     * 否则两个管理员并发互停时，两个事务都会读到 `count=2` 而各自通过检查。
     *
     * <p>审计在**事务提交之后**写：回滚或重试的尝试不会留下 `OK` 记录，
     * 被拒绝的请求留 `DENIED` 记录，因此"账户状态"与"审计结论"始终一致。
     */
    public AdminViews.UserView setStatus(Long id, boolean enabled, AuthPrincipal me) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("enabled", enabled);
        return runAdminMutation("sys.user.status", id, request, () -> doSetStatus(id, enabled, me));
    }

    /**
     * 整体替换角色集合。
     *
     * <p>降级（移除 ADMIN）与停用共用同一把锁与同一条不变量；
     * 只给 {@code setStatus} 加锁而放过本方法，会让"把最后一个管理员降级"成为绕过口子。
     */
    public AdminViews.UserView setRoles(Long id, List<String> roleCodes, Long expectedVersion, AuthPrincipal me) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("roleCodes", roleCodes);
        request.put("expectedVersion", expectedVersion);
        return runAdminMutation("sys.user.roles", id, request,
                () -> doSetRoles(id, roleCodes, expectedVersion, me));
    }

    // ------------------------------------------------------------------ 受锁保护的管理变更（P0-1）

    /**
     * 停用的真实实现：**必须在事务内、且已持有全局锁**。
     *
     * <p>顺序不可交换：先锁 → 再当前读 → 再判断 → 再写。
     */
    private Outcome doSetStatus(Long id, boolean enabled, AuthPrincipal me) {
        SysUser user = requireUser(id);
        boolean isSelf = me != null && me.id() != null && me.id().equals(user.getId());
        if (isSelf && !enabled) {
            throw new BadRequestException("不能停用当前登录账号");
        }
        int target = enabled ? 1 : 0;
        if (user.getStatus() != null && user.getStatus() == target) {
            // 幂等：已经是目标状态，不改变有效管理员数量，也不写审计噪音
            return new Outcome(detail(id, me), user.getUsername(),
                    Map.of("enabled", enabled, "noop", true));
        }

        // 统一加锁：即使本次只会"增加"管理员，也走同一把锁，保证全仓只有一种加锁顺序。
        List<Long> activeAdmins = lastAdminGuard.lockAndLoadActiveAdminIds();
        if (!enabled && activeAdmins.contains(user.getId())) {
            lastAdminGuard.requireAnotherAdminRemains(activeAdmins, user.getId(),
                    "这是最后一个在用管理员账号，停用后将无人可管理系统");
        }

        user.setStatus(target);
        user.setUpdatedBy(AuditActor.current());
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
        query.bumpRowVersion(user.getId());
        bumpAuthVersion(user.getId());
        statusChecker.invalidate(user.getId());

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("enabled", enabled);
        detail.put("activeAdminsBefore", activeAdmins.size());
        detail.put("activeAdminsAfter", enabled ? activeAdmins.size() + 1 : activeAdmins.size() - 1);
        return new Outcome(detail(id, me), user.getUsername(), detail);
    }

    /** 角色整体替换的真实实现（同样必须在事务内、且已持有全局锁）。 */
    private Outcome doSetRoles(Long id, List<String> roleCodes, Long rawExpectedVersion, AuthPrincipal me) {
        long expected = requireExpectedVersion(rawExpectedVersion);
        SysUser user = requireUser(id);
        if (me != null && me.id() != null && me.id().equals(user.getId())) {
            throw new ForbiddenException("不能修改自己的角色（防自我提权）；请由其他管理员操作");
        }
        List<Long> roleIds = resolveRoles(roleCodes);
        boolean stillAdmin = containsAdmin(roleCodes);

        List<Long> activeAdmins = lastAdminGuard.lockAndLoadActiveAdminIds();
        // 当前读判定"现在是不是有效管理员"，而不是用事务快照里的角色表：
        // 并发场景下快照可能已经过期（对方刚被提权/降级）。
        boolean wasAdmin = activeAdmins.contains(user.getId());
        if (wasAdmin && !stillAdmin) {
            lastAdminGuard.requireAnotherAdminRemains(activeAdmins, user.getId(),
                    "这是最后一个在用管理员，不能移除管理员角色");
        }

        // 先推进账号行版本（CAS）：拿不到写权就整笔放弃，避免"角色已被别人改过还继续覆盖"。
        if (query.bumpRowVersionIfMatches(user.getId(), expected, AuditActor.current()) != 1) {
            throw conflictOnUser(user.getId(), expected);
        }

        List<String> before = query.findUserRoles(List.of(user.getId())).stream()
                .map(row -> str(row, "role_code", "roleCode"))
                .filter(java.util.Objects::nonNull)
                .toList();
        replaceRoles(user.getId(), roleIds);
        // 角色变了：令牌里的 perms 是旧的。换代次 → 该用户下一次请求即 401（≤3s），
        // 前端据此清会话并要求重新登录（ADR-0081），而不是继续用旧权限操作。
        bumpAuthVersion(user.getId());

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("before", before);
        detail.put("after", roleCodes);
        detail.put("activeAdminsBefore", activeAdmins.size());
        detail.put("activeAdminsAfter", stillAdmin ? activeAdmins.size() + (wasAdmin ? 0 : 1)
                : activeAdmins.size() - 1);
        detail.put("version", expected + 1);
        return new Outcome(detail(id, me), user.getUsername(), detail);
    }

    /**
     * 事务 + 锁竞争重试 + 提交后审计的统一外壳。
     *
     * <p><b>为什么审计要放在事务外</b>：{@code DbAuditRecorder} 用 `REQUIRES_NEW` 独立提交。
     * 如果它在业务事务内被调用，业务事务随后回滚/重试时，那条 `OK` 审计已经落库，
     * 于是"审计说成功、账户状态没变"——正是本轮要消除的不一致。放到提交之后，
     * 审计只反映**真实提交**的结果；被拒绝的路径单独记 `DENIED`。
     *
     * <p><b>为什么重试是安全的</b>：只对死锁/锁等待超时重试，此时事务已被 InnoDB 完整回滚，
     * 重放不会产生半写状态；审计尚未写入，也不会重复。
     */
    private AdminViews.UserView runAdminMutation(String action, Long userId, Map<String, Object> requested,
                                                 TransactionalAdminAction body) {
        Outcome outcome;
        try {
            outcome = executeWithLockRetry(body);
        } catch (ApiException ex) {
            Map<String, Object> denied = new LinkedHashMap<>(requested);
            denied.put("result", "DENIED");
            denied.put("reason", ex.getMessage());
            denied.put("targetUserId", userId);
            audit.record(new AuditEvent(AuditActor.current(), action, String.valueOf(userId), denied));
            throw ex;
        }
        Map<String, Object> detail = new LinkedHashMap<>(outcome.detail());
        detail.put("result", "OK");
        audit.record(new AuditEvent(AuditActor.current(), action, outcome.target(), detail));
        return outcome.view();
    }

    private Outcome executeWithLockRetry(TransactionalAdminAction body) {
        TransientDataAccessException last = null;
        for (int attempt = 1; attempt <= MAX_LOCK_ATTEMPTS; attempt++) {
            try {
                return txTemplate.execute(status -> body.run());
            } catch (TransientDataAccessException ex) {
                last = ex;
                if (attempt == MAX_LOCK_ATTEMPTS) {
                    break;
                }
                try {
                    Thread.sleep(20L * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("retryable", true);
        data.put("attempts", MAX_LOCK_ATTEMPTS);
        data.put("reason", last == null ? "unknown" : last.getClass().getSimpleName());
        throw new ConflictException("并发冲突：管理员变更存在锁竞争，请稍后重试", data);
    }

    /** 事务内的一次管理变更结果（审计目标与明细由实现给出）。 */
    private record Outcome(AdminViews.UserView view, String target, Map<String, Object> detail) {
    }

    @FunctionalInterface
    private interface TransactionalAdminAction {
        Outcome run();
    }

    private static boolean containsAdmin(List<String> roleCodes) {
        return roleCodes != null && roleCodes.stream().anyMatch("ADMIN"::equalsIgnoreCase);
    }

    /**
     * 强制某账号下线（`P6` 二轮 / 4.3）。
     *
     * <p>用于"账号疑似泄露 / 员工离岗但暂不停用"等场景：只换代次，不改状态、不改角色，
     * 对方的下一个请求即 401，必须重新登录。管理员不能对自己执行（会把自己踢出当前会话，
     * 属于自伤操作，且无法在同一个请求里给出有意义的反馈）。
     */
    @Transactional
    public void revokeSessions(Long id, AuthPrincipal me) {
        SysUser user = requireUser(id);
        if (me != null && me.id() != null && me.id().equals(user.getId())) {
            throw new BadRequestException("不能强制自己下线；如需退出请使用登出");
        }
        bumpAuthVersion(user.getId());
        sessions.revokeAll(user.getId(), AuditActor.current());
        audit.record(new AuditEvent(AuditActor.current(), "sys.user.revoke_sessions", user.getUsername(),
                Map.of("userId", user.getId())));
    }

    @Transactional
    public void resetPassword(Long id, String newPassword) {
        SysUser user = requireUser(id);
        String password = validatePassword(newPassword, user.getUsername());
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setUpdatedBy(AuditActor.current());
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
        query.bumpRowVersion(user.getId());
        // 口令变了：旧令牌必须失效（否则"改了口令但对方还能用"是安全漏洞）。
        bumpAuthVersion(user.getId());
        // 只记"发生过重置"，绝不记录口令或其哈希
        audit.record(new AuditEvent(AuditActor.current(), "sys.user.password_reset", user.getUsername(),
                Map.of("userId", user.getId())));
    }

    /** 换代次 + 本进程立即失效缓存；多实例由 3s 缓存窗口收敛。 */
    private void bumpAuthVersion(Long userId) {
        query.bumpUserAuthVersion(userId, AuditActor.current());
        statusChecker.invalidate(userId);
    }

    // ------------------------------------------------------------------ 内部

    private List<AdminViews.UserView> toViews(List<SysUser> users, AuthPrincipal me) {
        if (users == null || users.isEmpty()) {
            return List.of();
        }
        List<Long> ids = users.stream().map(SysUser::getId).toList();
        Map<Long, List<String>> roles = new LinkedHashMap<>();
        Map<Long, List<String>> roleNames = new LinkedHashMap<>();
        for (Map<String, Object> row : query.findUserRoles(ids)) {
            Long userId = longOf(row, "user_id", "userId");
            if (userId == null) {
                continue;
            }
            roles.computeIfAbsent(userId, k -> new ArrayList<>()).add(str(row, "role_code", "roleCode"));
            roleNames.computeIfAbsent(userId, k -> new ArrayList<>()).add(str(row, "role_name", "roleName"));
        }
        Set<Long> branchIds = new LinkedHashSet<>();
        for (SysUser u : users) {
            if (u.getBranchId() != null) {
                branchIds.add(u.getBranchId());
            }
        }
        Map<Long, String> branchNames = new LinkedHashMap<>();
        if (!branchIds.isEmpty()) {
            for (Branch b : branchMapper.selectBatchIds(branchIds)) {
                branchNames.put(b.getId(), b.getName());
            }
        }
        Long selfId = me == null ? null : me.id();
        List<AdminViews.UserView> out = new ArrayList<>(users.size());
        for (SysUser u : users) {
            List<String> codes = roles.getOrDefault(u.getId(), List.of());
            List<String> names = roleNames.getOrDefault(u.getId(), List.of());
            out.add(new AdminViews.UserView(
                    u.getId(), u.getUsername(), u.getRealName(), maskPhone(u.getPhone()),
                    u.getBranchId(), branchNames.getOrDefault(u.getBranchId(), "—"),
                    u.getStatus(), u.getStatus() != null && u.getStatus() == 1 ? "启用" : "停用",
                    List.copyOf(codes), List.copyOf(names),
                    u.getLastLoginAt(), u.getLastLoginIp(), u.getCreatedAt(), u.getUpdatedAt(),
                    selfId != null && selfId.equals(u.getId()),
                    u.getRowVersion() == null ? 0L : u.getRowVersion()));
        }
        return out;
    }

    private SysUser requireUser(Long id) {
        SysUser user = id == null ? null : userMapper.selectById(id);
        if (user == null || user.getDeletedAt() != null) {
            throw new NotFoundException("账号不存在");
        }
        return user;
    }

    private Branch requireBranch(Long branchId) {
        Branch branch = branchId == null ? null : branchMapper.selectById(branchId);
        if (branch == null || branch.getStatus() == null || branch.getStatus() != 1) {
            throw new BadRequestException("所属网点不存在或已停用");
        }
        return branch;
    }

    private List<Long> resolveRoles(List<String> roleCodes) {
        if (roleCodes == null || roleCodes.isEmpty()) {
            throw new BadRequestException("至少选择一个角色");
        }
        Set<String> distinct = new LinkedHashSet<>();
        for (String code : roleCodes) {
            if (code != null && !code.isBlank()) {
                distinct.add(code.trim().toUpperCase(Locale.ROOT));
            }
        }
        if (distinct.isEmpty()) {
            throw new BadRequestException("至少选择一个角色");
        }
        List<Long> ids = new ArrayList<>(distinct.size());
        for (String code : distinct) {
            Long id = query.findEnabledRoleId(code);
            if (id == null) {
                throw new BadRequestException("角色不存在或已停用：" + code);
            }
            ids.add(id);
        }
        return ids;
    }

    private void replaceRoles(Long userId, List<Long> roleIds) {
        query.deleteUserRoles(userId);
        String actor = AuditActor.current();
        for (Long roleId : roleIds) {
            query.insertUserRole(userId, roleId, actor);
        }
    }

    private boolean hasRole(Long userId, String roleCode) {
        return query.countUserRole(userId, roleCode) > 0;
    }

    private static String validatePassword(String raw, String username) {
        String password = raw == null ? "" : raw;
        if (password.length() < PASSWORD_MIN || password.length() > PASSWORD_MAX) {
            throw new BadRequestException("口令长度需为 " + PASSWORD_MIN + "~" + PASSWORD_MAX + " 位");
        }
        boolean hasLetter = password.chars().anyMatch(Character::isLetter);
        boolean hasDigit = password.chars().anyMatch(Character::isDigit);
        if (!hasLetter || !hasDigit) {
            throw new BadRequestException("口令必须同时包含字母和数字");
        }
        if (username != null && password.toLowerCase(Locale.ROOT).contains(username.toLowerCase(Locale.ROOT))) {
            throw new BadRequestException("口令不能包含登录名");
        }
        return password;
    }

    private static String requireText(String value, String label, int min, int max) {
        String text = value == null ? "" : value.trim();
        if (text.length() < min || text.length() > max) {
            throw new BadRequestException(label + "长度需为 " + min + "~" + max + " 位");
        }
        return text;
    }

    private static String optionalPhone(String value) {
        String phone = value == null ? "" : value.trim();
        if (phone.isEmpty()) {
            return null;
        }
        if (!PHONE.matcher(phone).matches()) {
            throw new BadRequestException("手机号格式不正确");
        }
        return phone;
    }

    /** 列表与详情都不返回完整手机号（管理页面只需要识别，不需要拨打）。 */
    static String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return phone;
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    static String str(Map<String, Object> row, String snake, String camel) {
        Object value = row.get(snake);
        if (value == null) {
            value = row.get(camel);
        }
        return value == null ? null : String.valueOf(value);
    }

    static Long longOf(Map<String, Object> row, String snake, String camel) {
        Object value = row.get(snake);
        if (value == null) {
            value = row.get(camel);
        }
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.valueOf(String.valueOf(value));
    }

    static int intOf(Map<String, Object> row, String snake, String camel) {
        Object value = row.get(snake);
        if (value == null) {
            value = row.get(camel);
        }
        if (value == null) {
            return 0;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        return Integer.parseInt(String.valueOf(value));
    }
}
