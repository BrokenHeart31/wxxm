package com.wxxm.service.admin;

import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.audit.AuditEvent;
import com.wxxm.common.audit.AuditRecorder;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.dto.admin.AdminRequests;
import com.wxxm.entity.Branch;
import com.wxxm.mapper.AdminQueryMapper;
import com.wxxm.mapper.BranchMapper;
import com.wxxm.vo.admin.AdminViews;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 网点管理（`P6` 一轮只读；二轮 `T-P616` 增加创建/改名/启停）。
 *
 * <p><b>为什么没有"删除网点"</b>：网点是工单/库存/审计的历史归属维度。
 * 删除会让历史单据指向一个不存在的组织（而本项目无物理外键，数据库不会拦），
 * 等于制造一批无法解释的孤儿数据。因此只提供"停用"，且停用本身也有前置：
 * <ul>
 *   <li>不能停用最后一个启用网点（否则新单无处归属、发号器无人可用）；</li>
 *   <li>不能有未结束工单（状态不在 70/80）；</li>
 *   <li>不能有在用员工（先把人调走，否则他们的数据范围会指向一个停用网点）。</li>
 * </ul>
 *
 * <p><b>编码纪律</b>：`code` 一经分配不可修改、不可复用——它进单号序列的语义
 * （单号由全局计数器发号，不含网点编码，`ADR-0084`），复用编码会让"历史单号属于哪个网点"产生歧义。
 * 停用的网点仍占用编码（`uk_branch_code` 是硬唯一键，不是活跃唯一）。
 *
 * <p><b>改名不影响历史</b>：工单只存 `branch_id`，名称是读取时关联的当前值。
 * 因此改名后历史单会显示新名称——这是"组织改名"的正常语义，不是数据被改写。
 */
@Service
public class AdminBranchService {

    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,15}$");

    private final AdminQueryMapper query;
    private final BranchMapper branchMapper;
    private final AuditRecorder audit;

    public AdminBranchService(AdminQueryMapper query, BranchMapper branchMapper, AuditRecorder audit) {
        this.query = query;
        this.branchMapper = branchMapper;
        this.audit = audit;
    }

    /** 网点清单 + 角色分布 + 生命周期计数。 */
    public List<AdminViews.BranchView> branches() {
        Map<Long, Map<String, Integer>> roleCounts = new LinkedHashMap<>();
        for (Map<String, Object> row : query.findBranchRoleCounts()) {
            Long branchId = AdminUserService.longOf(row, "branch_id", "branchId");
            String role = AdminUserService.str(row, "role_code", "roleCode");
            if (branchId == null || role == null) {
                continue;
            }
            roleCounts.computeIfAbsent(branchId, k -> new LinkedHashMap<>())
                    .merge(role, AdminUserService.intOf(row, "staff_count", "staffCount"), Integer::sum);
        }
        List<AdminViews.BranchView> out = new ArrayList<>();
        for (Map<String, Object> row : query.findBranchStats()) {
            Long id = AdminUserService.longOf(row, "branch_id", "branchId");
            out.add(new AdminViews.BranchView(
                    id,
                    AdminUserService.str(row, "branch_code", "branchCode"),
                    AdminUserService.str(row, "branch_name", "branchName"),
                    AdminUserService.intOf(row, "branch_status", "branchStatus"),
                    AdminUserService.intOf(row, "staff_count", "staffCount"),
                    Map.copyOf(roleCounts.getOrDefault(id, Map.of())),
                    id == null ? 0 : query.countPendingOrdersByBranch(id),
                    id == null ? 0 : query.countOrdersByBranch(id)));
        }
        return out;
    }

    /**
     * 新建网点。
     *
     * <p>编码规则 `^[A-Z][A-Z0-9_]{1,15}$`：大写字母开头，便于在单号与日志里肉眼识别；
     * 一旦与历史编码重复（含已停用网点）→ 400，**不允许复用**。
     */
    @Transactional
    public AdminViews.BranchView create(AdminRequests.BranchCreate req) {
        if (req == null) {
            throw new BadRequestException("请求体必填");
        }
        String code = req.code() == null ? "" : req.code().trim().toUpperCase(Locale.ROOT);
        if (!CODE.matcher(code).matches()) {
            throw new BadRequestException("网点编码需为 2~16 位大写字母/数字/下划线，且以字母开头");
        }
        String name = requireName(req.name());
        if (query.countBranchCode(code) > 0) {
            throw new BadRequestException("网点编码已被占用（含已停用网点，编码不可复用）：" + code);
        }
        Branch branch = new Branch();
        branch.setCode(code);
        branch.setName(name);
        branch.setStatus(1);
        branch.setSeqValue(0L);
        branch.setCreatedBy(AuditActor.current());
        branch.setUpdatedBy(AuditActor.current());
        branch.setCreatedAt(LocalDateTime.now());
        branch.setUpdatedAt(LocalDateTime.now());
        branchMapper.insert(branch);
        audit.record(new AuditEvent(AuditActor.current(), "sys.branch.create", code,
                Map.of("branchId", branch.getId(), "name", name)));
        return viewOf(branch.getId());
    }

    /** 改名（编码不可改）。 */
    @Transactional
    public AdminViews.BranchView rename(Long id, AdminRequests.BranchUpdate req) {
        if (req == null) {
            throw new BadRequestException("请求体必填");
        }
        Branch branch = requireBranch(id);
        String name = requireName(req.name());
        String before = branch.getName();
        if (name.equals(before)) {
            return viewOf(id);
        }
        branch.setName(name);
        branch.setUpdatedBy(AuditActor.current());
        branch.setUpdatedAt(LocalDateTime.now());
        branchMapper.updateById(branch);
        audit.record(new AuditEvent(AuditActor.current(), "sys.branch.rename", branch.getCode(),
                Map.of("branchId", id, "before", before, "after", name)));
        return viewOf(id);
    }

    /**
     * 启用 / 停用。
     *
     * <p>停用的三道前置是**业务不变量**，不是"建议"：任一不满足都拒绝，并给出具体计数，
     * 让管理员知道"还差什么"，而不是收到一句"不能停用"。
     */
    @Transactional
    public AdminViews.BranchView setStatus(Long id, AdminRequests.BranchStatus req) {
        if (req == null) {
            throw new BadRequestException("请求体必填");
        }
        Branch branch = requireBranch(id);
        boolean enabled = req.enabled();
        if (enabled) {
            if (branch.getStatus() != null && branch.getStatus() == 1) {
                return viewOf(id);
            }
            branch.setStatus(1);
            branch.setUpdatedBy(AuditActor.current());
            branch.setUpdatedAt(LocalDateTime.now());
            branchMapper.updateById(branch);
            audit.record(new AuditEvent(AuditActor.current(), "sys.branch.status", branch.getCode(),
                    Map.of("branchId", id, "enabled", true)));
            return viewOf(id);
        }

        String reason = req.reason() == null ? "" : req.reason().trim();
        if (reason.length() < 2 || reason.length() > 200) {
            throw new BadRequestException("停用必须填写 2~200 字原因（写审计）");
        }
        int pending = query.countPendingOrdersByBranch(id);
        if (pending > 0) {
            throw new BadRequestException("该网点还有 " + pending + " 张未结束工单，不能停用（先交付或取消）");
        }
        int staff = query.countActiveStaffByBranch(id);
        if (staff > 0) {
            throw new BadRequestException("该网点还有 " + staff + " 名在用员工，请先把员工调到其它网点");
        }
        if (query.countEnabledBranches() <= 1) {
            throw new BadRequestException("这是最后一个启用中的网点，停用后新工单将无处归属");
        }
        branch.setStatus(0);
        branch.setUpdatedBy(AuditActor.current());
        branch.setUpdatedAt(LocalDateTime.now());
        branchMapper.updateById(branch);
        audit.record(new AuditEvent(AuditActor.current(), "sys.branch.status", branch.getCode(),
                Map.of("branchId", id, "enabled", false, "reason", reason,
                        "pendingOrders", pending, "activeStaff", staff)));
        return viewOf(id);
    }

    // ------------------------------------------------------------------ 内部

    private AdminViews.BranchView viewOf(Long id) {
        for (AdminViews.BranchView view : branches()) {
            if (id.equals(view.id())) {
                return view;
            }
        }
        throw new NotFoundException("网点不存在");
    }

    private Branch requireBranch(Long id) {
        Branch branch = id == null ? null : branchMapper.selectById(id);
        if (branch == null) {
            throw new NotFoundException("网点不存在");
        }
        return branch;
    }

    private static String requireName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.length() < 2 || name.length() > 32) {
            throw new BadRequestException("网点名称需为 2~32 个字符");
        }
        return name;
    }
}
