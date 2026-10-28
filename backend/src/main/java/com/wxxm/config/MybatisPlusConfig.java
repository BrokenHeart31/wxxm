package com.wxxm.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.wxxm.common.audit.AuditActor;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;

/**
 * MyBatis-Plus 配置：审计四字段统一赋值（AGENTS 6.3 / ADR-0042 第 6 条）。
 *
 * <p>created_at / updated_at 由应用赋值，DDL 的 DEFAULT 只作手工 SQL 兜底（不加 ON UPDATE）。
 * 操作者只能是服务端判定的主体（AuditActor），不接受客户端传入。
 */
@Configuration
public class MybatisPlusConfig {

    @Bean
    public MetaObjectHandler auditMetaObjectHandler() {
        return new MetaObjectHandler() {
            @Override
            public void insertFill(MetaObject metaObject) {
                LocalDateTime now = LocalDateTime.now();
                String actor = AuditActor.current();
                setFieldValByName("createdBy", actor, metaObject);
                setFieldValByName("createdAt", now, metaObject);
                setFieldValByName("updatedBy", actor, metaObject);
                setFieldValByName("updatedAt", now, metaObject);
            }

            @Override
            public void updateFill(MetaObject metaObject) {
                setFieldValByName("updatedBy", AuditActor.current(), metaObject);
                setFieldValByName("updatedAt", LocalDateTime.now(), metaObject);
            }
        };
    }
}
