package com.wxxm.mapper;

import com.wxxm.entity.Part;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;

@Mapper
public interface PartReceiptMapper {
    @Select("SELECT id, status FROM part WHERE code=#{code} AND deleted_at IS NULL FOR UPDATE")
    Part lockPart(@Param("code") String code);

    @Insert("""
            INSERT INTO part (code,name,unit,ref_price,device_kind,category,compatible_brand,compatible_model,created_by,updated_by)
            VALUES (#{code},#{name},#{unit},#{price},#{kind},#{category},#{brand},#{model},#{actor},#{actor})
            """)
    void addPart(@Param("code") String code, @Param("name") String name, @Param("unit") String unit,
                 @Param("price") BigDecimal price, @Param("kind") String kind, @Param("category") String category,
                 @Param("brand") String brand, @Param("model") String model, @Param("actor") String actor);

    @Insert("""
            INSERT INTO part_stock (part_id,branch_id,created_by,updated_by) VALUES (#{part},#{branch},#{actor},#{actor})
            ON DUPLICATE KEY UPDATE id=id
            """)
    void ensureStock(@Param("part") long part, @Param("branch") long branch, @Param("actor") String actor);

    @Insert("""
            INSERT INTO part_stock_txn (part_id,branch_id,txn_type,qty,before_on_hand,after_on_hand,
              before_reserved,after_reserved,reason_note,biz_key,operator,created_by,updated_by)
            SELECT part_id,branch_id,1,#{qty},qty_on_hand,qty_on_hand+#{qty},qty_reserved,qty_reserved,
              #{receipt},#{biz},#{actor},#{actor},#{actor} FROM part_stock WHERE id=#{stock}
            """)
    int append(@Param("stock") long stock, @Param("qty") BigDecimal qty, @Param("receipt") String receipt,
               @Param("biz") String biz, @Param("actor") String actor);

    @Update("""
            UPDATE part_stock SET qty_on_hand=qty_on_hand+#{qty},version=version+1,
                   updated_by=#{actor}, updated_at=NOW(3) WHERE id=#{stock} AND version=#{version}
            """)
    int increment(@Param("stock") long stock, @Param("version") int version,
                  @Param("qty") BigDecimal qty, @Param("actor") String actor);
}
