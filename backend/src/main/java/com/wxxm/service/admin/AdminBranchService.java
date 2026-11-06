package com.wxxm.service.admin;

import com.wxxm.mapper.AdminQueryMapper;
import com.wxxm.vo.admin.AdminViews;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 网点管理（`P6` 第一轮 / 4.4）。
 *
 * <p><b>只读 + 归属调整</b>：网点本身不做增删（业务规则未定：网点编码进单号序列、
 * 停用会影响在途工单与库存归属）。本轮提供：
 * <ul>
 *   <li>网点清单 + 在用员工数 + 各角色人数；</li>
 *   <li>网点内员工清单（复用账户列表的视图与脱敏口径）；</li>
 *   <li>员工改网点走 {@link AdminUserService#update}，改的是**归属**，不回写历史单据。</li>
 * </ul>
 * 历史工单/审批/质检的网点与操作人是**快照**，员工调动不得改写它们——这是审计的基本要求，
 * 也是本模块刻意**不提供**"批量调整历史数据"入口的原因。
 */
@Service
public class AdminBranchService {

    private final AdminQueryMapper query;

    public AdminBranchService(AdminQueryMapper query) {
        this.query = query;
    }

    /** 网点清单 + 角色分布。 */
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
                    Map.copyOf(roleCounts.getOrDefault(id, Map.of()))));
        }
        return out;
    }
}
