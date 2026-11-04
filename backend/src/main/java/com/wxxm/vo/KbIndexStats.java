package com.wxxm.vo;

/**
 * 索引一致性统计（MyBatis 结果载体，`T-P403` 二轮）。
 *
 * <p>用可变 POJO 而不是 record：MyBatis 依靠 setter/字段注入，record 需要构造器自动映射，
 * 在现有配置下不可靠（列别名与参数名必须严格一致）。对外响应另用
 * {@link KnowledgeIndexStatusVO}，两者职责分开。
 */
public class KbIndexStats {

    /** 可用文档总数（enabled=1 且未删除）。 */
    public int total;
    /** 已索引且模型与当前一致。 */
    public int indexed;
    /** 已索引但模型/维度与当前不一致（换模型后尚未重建）。 */
    public int stale;
    /** 上次索引失败。 */
    public int failed;
    /** 待索引 / 索引中。 */
    public int pending;
}
