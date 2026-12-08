package com.wxxm.security;

import com.wxxm.config.WxxmSecurityProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * JWT（HS256）：签发与校验（api-spec 第 2 节）。
 *
 * <p>claims 口径（ADR-0048）：sub / ptype / roles / perms / branchId / jti / typ / exp / ver / sid。
 * 密钥只来自环境变量 WXXM_JWT_SECRET；未设置或长度不足 32 字节 -> 构造即失败（拒绝以不安全默认值启动）。
 */
@Component
public class JwtService {

    public static final String TYP_ACCESS = "access";
    public static final String TYP_REFRESH = "refresh";

    public static final String CLAIM_PTYPE = "ptype";
    public static final String CLAIM_ROLES = "roles";
    public static final String CLAIM_PERMS = "perms";
    public static final String CLAIM_BRANCH_ID = "branchId";
    public static final String CLAIM_TYP = "typ";
    /** 授权代次（`P6` 二轮 / ADR-0081）：`u{userVer}r{roleVer}`，与库内实时值比对。 */
    public static final String CLAIM_VER = "ver";
    public static final String CLAIM_SID = "sid";

    private final SecretKey key;
    private final Duration accessTtl;
    private final Duration refreshTtl;

    public JwtService(WxxmSecurityProperties props) {
        String secret = props.getJwtSecret();
        byte[] bytes = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException(
                    "WXXM_JWT_SECRET 未设置或长度不足 32 字节（HS256 要求 >= 256 bit）——拒绝以不安全默认值启动。"
                            + "请设置环境变量 WXXM_JWT_SECRET（不得写入仓库、日志或交接文档）。");
        }
        if (props.getAccessTtlSeconds() <= 0 || props.getRefreshTtlSeconds() <= 0) {
            throw new IllegalStateException("令牌有效期配置非法：access/refresh TTL 必须为正数");
        }
        this.key = Keys.hmacShaKeyFor(bytes);
        this.accessTtl = Duration.ofSeconds(props.getAccessTtlSeconds());
        this.refreshTtl = Duration.ofSeconds(props.getRefreshTtlSeconds());
    }

    public long accessExpiresInSeconds() {
        return accessTtl.toSeconds();
    }

    public long refreshExpiresInSeconds() {
        return refreshTtl.toSeconds();
    }

    public String issueAccess(AuthPrincipal principal) {
        return issue(principal, TYP_ACCESS, accessTtl);
    }

    public String issueRefresh(AuthPrincipal principal) {
        return issue(principal, TYP_REFRESH, refreshTtl);
    }

    private String issue(AuthPrincipal principal, String typ, Duration ttl) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(principal.id()))
                .id(UUID.randomUUID().toString())
                .claim(CLAIM_PTYPE, principal.ptype())
                .claim(CLAIM_ROLES, new ArrayList<>(principal.roles() == null ? List.of() : principal.roles()))
                .claim(CLAIM_PERMS, new ArrayList<>(principal.perms() == null ? Set.of() : principal.perms()))
                .claim(CLAIM_BRANCH_ID, principal.branchId())
                .claim(CLAIM_TYP, typ)
                .claim(CLAIM_VER, principal.authVersion())
                .claim(CLAIM_SID, principal.sid())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    /**
     * 校验并解析令牌。
     *
     * @param expectedTyp access / refresh；typ 不符即拒绝（防止拿 access 当 refresh，M-AUTH-06）
     * @throws JwtException 验签失败 / 过期 / typ 不符 / 结构非法
     */
    public AuthPrincipal parse(String token, String expectedTyp) {
        Objects.requireNonNull(token, "token");
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        String typ = claims.get(CLAIM_TYP, String.class);
        if (!expectedTyp.equals(typ)) {
            throw new JwtException("token typ mismatch");
        }
        String ptype = claims.get(CLAIM_PTYPE, String.class);
        Long id;
        try {
            id = Long.valueOf(claims.getSubject());
        } catch (RuntimeException ex) {
            throw new JwtException("token subject invalid");
        }
        return new AuthPrincipal(
                ptype,
                id,
                null,
                null,
                toLong(claims.get(CLAIM_BRANCH_ID)),
                toStringList(claims.get(CLAIM_ROLES)),
                new LinkedHashSet<>(toStringList(claims.get(CLAIM_PERMS))),
                claims.getId(),
                claims.get(CLAIM_VER, String.class),
                claims.get(CLAIM_SID, String.class));
    }

    private static Long toLong(Object raw) {
        if (raw instanceof Number n) {
            return n.longValue();
        }
        if (raw instanceof String s && !s.isBlank()) {
            return Long.valueOf(s);
        }
        return null;
    }

    private static List<String> toStringList(Object raw) {
        if (!(raw instanceof Collection<?> c)) {
            return List.of();
        }
        List<String> out = new ArrayList<>(c.size());
        for (Object o : c) {
            if (o != null) {
                out.add(String.valueOf(o));
            }
        }
        return out;
    }
}
