package com.wxxm.mapper;

import com.wxxm.entity.AssistantConversation;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * `assistant_conversation` 访问（`V14` / `ADR-0075`）。
 *
 * <p>没有物理删除：对话是审计证据，本轮只提供"关闭"；保留策略未来由独立任务处理。
 */
@Mapper
public interface AssistantConversationMapper {

    @Insert("""
            INSERT INTO assistant_conversation (order_id, owner_staff_id, branch_id, title, status,
                                                message_count, created_by, updated_by)
            VALUES (#{c.orderId}, #{c.ownerStaffId}, #{c.branchId}, #{c.title}, 1, 0,
                    #{c.createdBy}, #{c.createdBy})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "c.id", keyColumn = "id")
    int insert(@Param("c") AssistantConversation conversation);

    @Select("""
            SELECT c.id, c.order_id, c.owner_staff_id, c.branch_id, c.title, c.status, c.message_count,
                   c.last_message_at, c.deleted_at, c.created_by, c.created_at, c.updated_by, c.updated_at,
                   u.real_name AS owner_name
              FROM assistant_conversation c
              LEFT JOIN sys_user u ON u.id = c.owner_staff_id
             WHERE c.id = #{id} AND c.deleted_at IS NULL
            """)
    AssistantConversation findById(@Param("id") long id);

    @Select("""
            SELECT c.id, c.order_id, c.owner_staff_id, c.branch_id, c.title, c.status, c.message_count,
                   c.last_message_at, c.deleted_at, c.created_by, c.created_at, c.updated_by, c.updated_at,
                   u.real_name AS owner_name
              FROM assistant_conversation c
              LEFT JOIN sys_user u ON u.id = c.owner_staff_id
             WHERE c.order_id = #{orderId} AND c.deleted_at IS NULL
             ORDER BY COALESCE(c.last_message_at, c.created_at) DESC, c.id DESC
             LIMIT #{limit} OFFSET #{offset}
            """)
    List<AssistantConversation> findPageByOrder(@Param("orderId") long orderId,
                                                @Param("offset") long offset, @Param("limit") int limit);

    @Select("""
            SELECT COUNT(*) FROM assistant_conversation
             WHERE order_id = #{orderId} AND deleted_at IS NULL
            """)
    long countByOrder(@Param("orderId") long orderId);

    /** 追加消息后更新计数与最后消息时间（单条 UPDATE，不做读改写）。 */
    @Update("""
            UPDATE assistant_conversation
               SET message_count = message_count + #{delta},
                   last_message_at = #{lastMessageAt},
                   updated_by = #{updatedBy}
             WHERE id = #{id} AND deleted_at IS NULL
            """)
    int bumpStats(@Param("id") long id, @Param("delta") int delta,
                  @Param("lastMessageAt") LocalDateTime lastMessageAt,
                  @Param("updatedBy") String updatedBy);

    /** 关闭（幂等：已关闭时返回 0，不视为错误）。 */
    @Update("""
            UPDATE assistant_conversation
               SET status = 2, updated_by = #{updatedBy}
             WHERE id = #{id} AND status = 1 AND deleted_at IS NULL
            """)
    int close(@Param("id") long id, @Param("updatedBy") String updatedBy);
}
