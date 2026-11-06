package com.wxxm.service.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.wxxm.vo.PageResult;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.audit.AuditEvent;
import com.wxxm.common.audit.AuditRecorder;
import com.wxxm.common.exception.BadRequestException;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
 *       {@link AccountStatusChecker} 在 5 秒内切断——如实说明是"秒级"而非"瞬时"。</li>
 * </ol>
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

    private final SysUserMapper userMapper;
    private final AdminQueryMapper query;
    private final BranchMapper branchMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuditRecorder audit;
    private final AccountStatusChecker statusChecker;

    public AdminUserService(SysUserMapper userMapper, AdminQueryMapper query, BranchMapper branchMapper,
                            PasswordEncoder passwordEncoder, AuditRecorder audit,
                            AccountStatusChecker statusChecker) {
        this.userMapper = userMapper;
        this.query = query;
        this.branchMapper = branchMapper;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
        this.statusChecker = statusChecker;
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
        userMapper.insert(user);

        replaceRoles(user.getId(), roleIds);
        audit.record(new AuditEvent(AuditActor.current(), "sys.user.create", username,
                Map.of("userId", user.getId(), "branchId", branch.getId(), "roles", req.roleCodes())));
        return detail(user.getId(), me);
    }

    @Transactional
    public AdminViews.UserView update(Long id, AdminRequests.UserUpdate req, AuthPrincipal me) {
        if (req == null) {
            throw new BadRequestException("请求体必填");
        }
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
        user.setRealName(realName);
        user.setPhone(phone);
        user.setBranchId(branch.getId());
        user.setUpdatedBy(AuditActor.current());
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
        if (branchChanged) {
            // 网点是数据范围维度且进了令牌 claims：不换代次，对方会继续按旧网点读数据（ADR-0081）。
            bumpAuthVersion(user.getId());
            changes.put("authVersionBumped", true);
        }
        audit.record(new AuditEvent(AuditActor.current(), "sys.user.update", user.getUsername(), changes));
        return detail(id, me);
    }

    @Transactional
    public AdminViews.UserView setStatus(Long id, boolean enabled, AuthPrincipal me) {
        SysUser user = requireUser(id);
        boolean isSelf = me != null && me.id() != null && me.id().equals(user.getId());
        if (isSelf && !enabled) {
            throw new BadRequestException("不能停用当前登录账号");
        }
        if (!enabled && hasRole(user.getId(), "ADMIN") && query.countActiveAdmins() <= 1) {
            throw new BadRequestException("这是最后一个在用管理员账号，停用后将无人可管理系统");
        }
        user.setStatus(enabled ? 1 : 0);
        user.setUpdatedBy(AuditActor.current());
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
        bumpAuthVersion(user.getId());
        statusChecker.invalidate(user.getId());
        audit.record(new AuditEvent(AuditActor.current(), "sys.user.status", user.getUsername(),
                Map.of("enabled", enabled)));
        return detail(id, me);
    }

    @Transactional
    public AdminViews.UserView setRoles(Long id, List<String> roleCodes, AuthPrincipal me) {
        SysUser user = requireUser(id);
        if (me != null && me.id() != null && me.id().equals(user.getId())) {
            throw new ForbiddenException("不能修改自己的角色（防自我提权）；请由其他管理员操作");
        }
        List<Long> roleIds = resolveRoles(roleCodes);
        boolean stillAdmin = roleCodes.stream().anyMatch("ADMIN"::equalsIgnoreCase);
        if (!stillAdmin && hasRole(user.getId(), "ADMIN") && query.countActiveAdmins() <= 1) {
            throw new BadRequestException("这是最后一个在用管理员，不能移除管理员角色");
        }
        List<String> before = query.findUserRoles(List.of(user.getId())).stream()
                .map(row -> str(row, "role_code", "roleCode"))
                .filter(java.util.Objects::nonNull)
                .toList();
        replaceRoles(user.getId(), roleIds);
        // 角色变了：令牌里的 perms 是旧的。换代次 → 该用户下一次请求即 401（≤3s），
        // 前端据此清会话并要求重新登录（ADR-0081），而不是继续用旧权限操作。
        bumpAuthVersion(user.getId());
        audit.record(new AuditEvent(AuditActor.current(), "sys.user.roles", user.getUsername(),
                Map.of("before", before, "after", roleCodes)));
        return detail(id, me);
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
                    selfId != null && selfId.equals(u.getId())));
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
