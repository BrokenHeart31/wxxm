package com.wxxm.mapper;

import com.wxxm.entity.QuoteItem;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * `quote_item` 访问（DDL `V4__diagnosis_quote.sql` §3.15）。
 *
 * <p>写纪律：只有 `DRAFT` 父版本允许 `DELETE` + 重插（`trg_quote_item_bu/bd` 会拒绝非草稿父版本的改动），
 * 因此 {@link #deleteByVersion} 只应在"确认父版本 `status=1`"之后调用。
 */
@Mapper
public interface QuoteItemMapper {

    String COLUMNS = "id, quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot, "
            + "unit_price, qty, amount, created_by, created_at, updated_by, updated_at";

    /**
     * 插入一行明细。
     *
     * @param item 明细（`lineNo` 从 1 连续）
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO quote_item (quote_version_id, line_no, item_type, part_id, name_snapshot, unit_snapshot,
                                    unit_price, qty, amount, created_by, created_at, updated_by, updated_at)
            VALUES (#{quoteVersionId}, #{lineNo}, #{itemType}, #{partId}, #{nameSnapshot}, #{unitSnapshot},
                    #{unitPrice}, #{qty}, #{amount}, #{createdBy}, NOW(3), #{createdBy}, NOW(3))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(QuoteItem item);

    /**
     * 删除某版本的全部明细（仅草稿可删）。
     *
     * @param quoteVersionId 版本 id
     * @return 影响行数
     */
    @Delete("DELETE FROM quote_item WHERE quote_version_id = #{quoteVersionId}")
    int deleteByVersion(@Param("quoteVersionId") Long quoteVersionId);

    /**
     * 按版本读取明细（`line_no ASC`）。
     *
     * @param quoteVersionId 版本 id
     * @return 明细列表
     */
    @Select("SELECT " + COLUMNS + " FROM quote_item WHERE quote_version_id = #{quoteVersionId} "
            + "ORDER BY line_no ASC")
    List<QuoteItem> findByVersion(@Param("quoteVersionId") Long quoteVersionId);
}
