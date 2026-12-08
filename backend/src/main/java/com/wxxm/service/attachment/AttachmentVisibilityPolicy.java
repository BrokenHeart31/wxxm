package com.wxxm.service.attachment;

import com.wxxm.security.AuthPrincipal;

import java.util.Set;

/**
 * 附件可见性策略（`T-P621` / P1-4）：**按业务类型 + 岗位**决定能不能读。
 *
 * <p><b>为什么需要这一层</b>：原实现的下载鉴权只做"能不能读这张工单"
 * （`OrderAccessGuard.requireRead`）。`FIN` 是**全网点只读**角色（财务报表需要跨店核对），
 * 于是"能读工单"退化成"能读这张工单上的所有附件"，包括诊断照片与质检证据。
 * 权限码没写错，是**授权粒度**没落到附件类型上。
 *
 * <p><b>口径</b>（最小必要，不是"财务不能用附件"）：
 * <ul>
 *   <li>`1 诊断照片` / `2 质检证据` / `5 客户证件`：属维修过程与客户隐私，
 *       财务岗无业务必要 → 拒绝；</li>
 *   <li>`3 交付签收` / `4 售后凭证`：是**收付款与退款争议的凭据**（证明服务已交付、
 *       售后已受理），财务核对账目确实需要 → 允许；</li>
 *   <li>只有**纯财务岗**（持有 `FIN` 且不持有任何业务岗）才套用上面的白名单。
 *       同时具备 `TECH`/`QC`/`CS`/`WH`/`MGR`/`ADMIN` 的账号有真实的维修业务需要，
 *       继续按原有工单读权限执行——否则会让"兼职做账的技师"看不到自己刚拍的照片。</li>
 * </ul>
 *
 * <p><b>为什么写在服务层而不是控制器</b>：详情投影（`OrderService#detail`）与下载
 * （`AttachmentService#open`）必须用**同一份**白名单，否则会出现"列表里看不到、直接拼 id 能下载"
 * 或反向的假安全。两处共用本类，改口径只改一处。
 */
public final class AttachmentVisibilityPolicy {

    /** `attachment.biz_type` 闭集（`ck_att_type`）。 */
    public static final int TYPE_DIAGNOSIS = 1;
    public static final int TYPE_QC = 2;
    public static final int TYPE_DELIVERY_SIGN = 3;
    public static final int TYPE_AFTER_SALES = 4;
    public static final int TYPE_CUSTOMER_ID = 5;
    public static final int TYPE_WARRANTY = 6;

    /** 纯财务岗可读的附件类型：交付签收（收款依据）与售后凭证（退款依据）。 */
    private static final Set<Integer> FINANCE_READABLE_TYPES = Set.of(TYPE_DELIVERY_SIGN, TYPE_AFTER_SALES);

    /** 具备这些角色中的任意一个，就说明该账号有维修业务职责，不套用财务白名单。 */
    private static final Set<String> OPERATIONAL_ROLES =
            Set.of("ADMIN", "MGR", "CS", "TECH", "QC", "WH");

    private AttachmentVisibilityPolicy() {
    }

    /**
     * 是否为**纯财务岗**（`FIN` 且无任何业务岗）。
     *
     * @param principal 已认证主体（可为 null）
     * @return true 表示按财务最小必要裁剪
     */
    public static boolean isFinanceOnly(AuthPrincipal principal) {
        if (principal == null || principal.roles() == null || principal.roles().isEmpty()) {
            return false;
        }
        java.util.List<String> roles = principal.roles();
        if (!roles.contains("FIN")) {
            return false;
        }
        return roles.stream().noneMatch(OPERATIONAL_ROLES::contains);
    }

    /**
     * 纯财务岗能否读取某类附件。
     *
     * @param bizType 附件业务类型（`1~5`）
     * @return true 表示允许（非财务岗恒为 true，由工单读权限另行把关）
     */
    public static boolean financeMayRead(int bizType) {
        return FINANCE_READABLE_TYPES.contains(bizType);
    }

    /**
     * 面向日志/审计的原因说明（不返回给客户端细节，但要让排障能看懂）。
     *
     * @param bizType 附件业务类型
     * @return 中文短语
     */
    public static String typeLabel(int bizType) {
        return switch (bizType) {
            case TYPE_DIAGNOSIS -> "诊断照片";
            case TYPE_QC -> "质检证据";
            case TYPE_DELIVERY_SIGN -> "交付签收";
            case TYPE_AFTER_SALES -> "售后凭证";
            case TYPE_CUSTOMER_ID -> "客户证件";
            case TYPE_WARRANTY -> "保修证据";
            default -> "未知类型";
        };
    }
}
