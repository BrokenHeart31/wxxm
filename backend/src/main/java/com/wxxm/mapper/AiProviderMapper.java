package com.wxxm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wxxm.entity.AiProvider;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/** AI Provider 配置读写（`V19`）；写路径用 `row_version` 做乐观并发。 */
@Mapper
public interface AiProviderMapper extends BaseMapper<AiProvider> {

    @Select("SELECT * FROM ai_provider ORDER BY provider_kind DESC, provider_code ASC")
    List<AiProvider> findAll();

    @Select("SELECT * FROM ai_provider WHERE provider_code = #{code} LIMIT 1")
    AiProvider findByCode(@Param("code") String code);

    /**
     * 条件更新：版本不符影响 0 行（调用方翻成 409，与员工账户的并发口径一致）。
     *
     * @return 影响行数
     */
    @Update("""
            UPDATE ai_provider
               SET base_url = #{baseUrl},
                   model = #{model},
                   model_options = #{modelOptions},
                   structured_output = #{structuredOutput},
                   enabled = #{enabled},
                   row_version = row_version + 1,
                   updated_by = #{actor},
                   updated_at = CURRENT_TIMESTAMP(3)
             WHERE provider_code = #{code} AND row_version = #{expectedVersion}
            """)
    int updateSettings(@Param("code") String code,
                       @Param("baseUrl") String baseUrl,
                       @Param("model") String model,
                       @Param("modelOptions") String modelOptions,
                       @Param("structuredOutput") String structuredOutput,
                       @Param("enabled") int enabled,
                       @Param("expectedVersion") int expectedVersion,
                       @Param("actor") String actor);

    /** 只回填候选模型列表（"刷新模型"按钮用，不改其它字段，也不推进 row_version）。 */
    @Update("""
            UPDATE ai_provider
               SET model_options = #{modelOptions},
                   updated_by = #{actor},
                   updated_at = CURRENT_TIMESTAMP(3)
             WHERE provider_code = #{code}
            """)
    int updateModelOptions(@Param("code") String code,
                           @Param("modelOptions") String modelOptions,
                           @Param("actor") String actor);
}
