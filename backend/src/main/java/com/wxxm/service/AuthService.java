package com.wxxm.service;

import com.wxxm.common.audit.AuditEvent;
import com.wxxm.common.audit.AuditRecorder;
import com.wxxm.common.exception.UnauthorizedException;
import com.wxxm.dto.LoginRequest;
import com.wxxm.entity.SysUser;
import com.wxxm.mapper.CustomerMapper;
import com.wxxm.mapper.SysUserMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.security.JwtService;
import com.wxxm.vo.CustomerRow;
import com.wxxm.vo.LoginResponse;
import com.wxxm.vo.MeCustomerResponse;
import com.wxxm.vo.MeStaffResponse;
import com.wxxm.vo.RoleItem;
import com.wxxm.vo.TokenPairResponse;
import io.jsonwebtoken.JwtException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 认证与上下文（api-spec 第 2 节 / 第 2.1 节）。
 *
 * <p>安全纪律：
 * <ul>
 *   <li>口令只比对、不落库、不进日志；用户不存在 / 口令错 / 停用一律同一文案 401（不泄露存在性）；</li>
 *   <li>password_hash 不是合法 BCrypt（如种子占位 CHANGE_ME）时**直接 401**，绝不跳过校验；</li>
 *   <li>/auth/me 的 perms **每次实时查库**（不信任令牌内 claims），权限变更立即生效；</li>
 *   <li>端点鉴权用令牌 claims 中的 perms（无状态 JWT 既定口径，最坏 30 分钟延迟，ADR-0048）。</li>
 * </ul>
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    /** BCrypt 密文形态（$2a$10$ + 53 字符）。不匹配即视为占位/损坏，直接拒绝。 */
    private static final Pattern BCRYPT_PATTERN = Pattern.compile("^\\$2[aby]\\$\\d{2}\\$[./A-Za-z0-9]{53}$");

    /** CUSTOMER 主体的令牌 scope（不进 sys_menu，api-spec 第 4.1 节注册表 35 - 32）。 */
    public static final List<String> CUSTOMER_SCOPES = List.of("order:read:self", "order:create:self");

    private final SysUserMapper sysUserMapper;
    private final CustomerMapper customerMapper;
    private final PermissionService permissionService;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditRecorder auditRecorder;
    private final com.wxxm.service.account.AccountStatusChecker statusChecker;

    public AuthService(SysUserMapper sysUserMapper,
                       CustomerMapper customerMapper,
                       PermissionService permissionService,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService,
                       AuditRecorder auditRecorder,
                       com.wxxm.service.account.AccountStatusChecker statusChecker) {
        this.sysUserMapper = sysUserMapper;
        this.customerMapper = customerMapper;
        this.permissionService = permissionService;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.auditRecorder = auditRecorder;
        this.statusChecker = statusChecker;
    }

    public LoginResponse login(LoginRequest request, String ip) {
        String username = request.getUsername() == null ? "" : request.getUsername().trim();
        SysUser user = sysUserMapper.findActiveByUsername(username);

        if (user == null) {
            throw denied(username, "USER_NOT_FOUND", ip);
        }
        if (user.getStatus() == null || user.getStatus() != 1) {
            throw denied(username, "DISABLED", ip);
        }
        boolean bcrypt = user.getPasswordHash() != null && BCRYPT_PATTERN.matcher(user.getPasswordHash()).matches();
        if (!bcrypt) {
            // 种子占位 CHANGE_ME 走这里：不是合法 BCrypt，绝不能进入 matches（更不得跳过校验）
            throw denied(username, "PLACEHOLDER_PASSWORD", ip);
        }
        if (!passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw denied(username, "BAD_CREDENTIAL", ip);
        }

        List<RoleItem> roles = permissionService.loadRoles(user.getUsername());
        List<String> perms = permissionService.loadPermCodes(user.getUsername());
        List<String> roleCodes = roles.stream().map(RoleItem::getCode).toList();

        AuthPrincipal principal = new AuthPrincipal(AuthPrincipal.PTYPE_STAFF, user.getId(), user.getUsername(),
                user.getRealName(), user.getBranchId(), roleCodes, new java.util.LinkedHashSet<>(perms), null,
                statusChecker.freshVersion(user.getId()));
        String access = jwtService.issueAccess(principal);
        String refresh = jwtService.issueRefresh(principal);

        // 最后登录痕迹（V16）：失败不影响登录本身，仅记录
        try {
            sysUserMapper.touchLogin(user.getId(), ip);
        } catch (RuntimeException ex) {
            log.warn("记录最后登录信息失败 userId={} err={}", user.getId(), ex.getMessage());
        }

        auditRecorder.record(new AuditEvent(user.getUsername(), "auth.login", user.getUsername(),
                Map.of("result", "OK", "ip", nullToDash(ip), "roles", roleCodes)));
        log.info("login success username={} roles={} ip={}", user.getUsername(), roleCodes, ip);

        return new LoginResponse(access, refresh, jwtService.accessExpiresInSeconds(),
                new LoginResponse.LoginUser(user.getId(), user.getUsername(), user.getRealName(),
                        user.getBranchId(), roleCodes, new ArrayList<>(perms)));
    }

    public TokenPairResponse refresh(String refreshToken, String ip) {
        AuthPrincipal parsed;
        try {
            parsed = jwtService.parse(refreshToken, JwtService.TYP_REFRESH);
        } catch (JwtException | IllegalArgumentException ex) {
            auditRecorder.record(new AuditEvent("anonymous", "auth.refresh", null, Map.of("result", "BAD_TOKEN")));
            throw new UnauthorizedException("刷新令牌无效或已过期");
        }
        if (!parsed.isStaff()) {
            // CUSTOMER 的刷新属 POST /api/mini/auth/*（T-P701），骨架期不提供
            throw new UnauthorizedException("刷新令牌无效或已过期");
        }
        SysUser user = sysUserMapper.selectById(parsed.id());
        if (user == null || user.getDeletedAt() != null || user.getStatus() == null || user.getStatus() != 1) {
            throw new UnauthorizedException("刷新令牌无效或已过期");
        }
        List<RoleItem> roles = permissionService.loadRoles(user.getUsername());
        List<String> perms = permissionService.loadPermCodes(user.getUsername());
        AuthPrincipal principal = new AuthPrincipal(AuthPrincipal.PTYPE_STAFF, user.getId(), user.getUsername(),
                user.getRealName(), user.getBranchId(), roles.stream().map(RoleItem::getCode).toList(),
                new java.util.LinkedHashSet<>(perms), null, statusChecker.freshVersion(user.getId()));
        String access = jwtService.issueAccess(principal);
        String refresh = jwtService.issueRefresh(principal);
        auditRecorder.record(new AuditEvent(user.getUsername(), "auth.refresh", user.getUsername(),
                Map.of("userId", orDash(user.getId()),
                        "oldJti", nullToDash(parsed.jti()),
                        "newJti", jtiOf(refresh),
                        "ip", nullToDash(ip))));
        return new TokenPairResponse(access, refresh, jwtService.accessExpiresInSeconds());
    }

    /** 当前主体 + 角色 + 权限（perms 实时查库）。 */
    public Object me(AuthPrincipal principal) {
        if (principal == null) {
            throw new UnauthorizedException();
        }
        if (AuthPrincipal.PTYPE_CUSTOMER.equals(principal.ptype())) {
            CustomerRow customer = customerMapper.findActiveById(principal.id());
            if (customer == null) {
                throw new UnauthorizedException("客户身份无效");
            }
            return new MeCustomerResponse(AuthPrincipal.PTYPE_CUSTOMER, customer.getId(), customer.getName(),
                    maskPhone(customer.getPhone()), CUSTOMER_SCOPES);
        }
        SysUser user = sysUserMapper.selectById(principal.id());
        if (user == null || user.getDeletedAt() != null || user.getStatus() == null || user.getStatus() != 1) {
            throw new UnauthorizedException("登录状态无效");
        }
        return new MeStaffResponse(AuthPrincipal.PTYPE_STAFF, user.getId(), user.getUsername(), user.getRealName(),
                user.getBranchId(), permissionService.loadRoles(user.getUsername()),
                permissionService.loadPermCodes(user.getUsername()));
    }

    /**
     * 登出只记审计，服务端不吊销（api-spec 第 2 节已知限制 3）。
     *
     * <p>审计口径按 api-spec §2.1 logout ⑫ 逐字落实：`userId`、`jti`、`ip`。
     * `actor` 必须可识别主体 —— 令牌 claims 不含 username（`ADR-0048`），因此用
     * `STAFF:<userId>` / `CUSTOMER:<id>` 作为主体标识（QA115-D01 的修复，**不**改 JwtService 的 claims 结构）。
     */
    public void logout(AuthPrincipal principal, String ip) {
        if (principal == null) {
            return;
        }
        String actor = subjectLabel(principal);
        auditRecorder.record(new AuditEvent(actor, "auth.logout", actor,
                Map.of("userId", orDash(principal.id()),
                        "jti", nullToDash(principal.jti()),
                        "ip", nullToDash(ip))));
    }

    /**
     * 主体标识串：`STAFF:<sys_user.id>` / `CUSTOMER:<customer.id>`。
     *
     * <p>用 id 而不是 username：令牌 claims 只带 `sub`（=id），username 不在 claims 表里（`ADR-0048`），
     * 审计路径不应为拿 username 而额外查库（logout 契约要求"零读取"）。
     */
    private static String subjectLabel(AuthPrincipal principal) {
        return (principal.isStaff() ? AuthPrincipal.PTYPE_STAFF : AuthPrincipal.PTYPE_CUSTOMER) + ":"
                + orDash(principal.id());
    }

    private UnauthorizedException denied(String username, String reason, String ip) {
        auditRecorder.record(new AuditEvent(username == null || username.isBlank() ? "anonymous" : username,
                "auth.login", username, Map.of("result", reason, "ip", nullToDash(ip))));
        log.warn("login rejected username={} reason={} ip={}", username, reason, ip);
        return new UnauthorizedException();
    }

    static String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return phone;
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    private static String nullToDash(String s) {
        return s == null ? "-" : s;
    }

    /** 审计 detail 里的 userId：Map.of 不收 null 值，缺值时退化为 `-`（正常路径不会为空）。 */
    private static Object orDash(Object value) {
        return value == null ? "-" : value;
    }

    /**
     * 读回刚签发的 refresh 的 jti（契约 §2.1 refresh ⑫ 要求记 `newJti`）。
     *
     * <p>claims 结构未变（`ADR-0048` 口径表不加字段），所以只能从令牌自身读回；
     * 解析失败在正常路径不可达（令牌是本方法刚签发的），此时退化为 `-`，绝不因审计失败影响刷新成功。
     */
    private String jtiOf(String token) {
        try {
            return nullToDash(jwtService.parse(token, JwtService.TYP_REFRESH).jti());
        } catch (JwtException | IllegalArgumentException ex) {
            return "-";
        }
    }
}
