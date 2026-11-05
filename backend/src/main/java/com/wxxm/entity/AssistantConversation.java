package com.wxxm.entity;

import java.time.LocalDateTime;

/**
 * `assistant_conversation` 映射（`V14__assistant_conversation_routing.sql` / `ADR-0075`）。
 *
 * <p>对话永远依附一张工单：`order_id` 非空，且创建时把 `branch_id` 固化为快照。
 * 归属三元组（工单 / 创建人 / 网点）同时落库，任何一个都不能从别的行"推"出来。
 */
public class AssistantConversation {

    public Long id;
    public Long orderId;
    /** 创建人 `sys_user.id`。 */
    public Long ownerStaffId;
    /** 创建时网点快照（人员调岗后仍按当时网点审计）。 */
    public Long branchId;
    /** 创建人姓名（查询时 join `sys_user` 得到；仅展示用，不落本表）。 */
    public String ownerName;
    public String title;
    /** 1 进行中 / 2 已关闭。 */
    public Integer status;
    public Integer messageCount;
    public LocalDateTime lastMessageAt;
    public LocalDateTime deletedAt;
    public String createdBy;
    public LocalDateTime createdAt;
    public String updatedBy;
    public LocalDateTime updatedAt;

    /** 是否已关闭（关闭后只能读，不能继续追问）。 */
    public boolean closed() {
        return status != null && status == 2;
    }
}
