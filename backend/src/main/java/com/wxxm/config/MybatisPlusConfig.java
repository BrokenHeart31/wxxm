package com.wxxm.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.wxxm.common.audit.AuditActor;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;

/**
 * MyBatis-Plus 配置：审计四字段统一赋值（AGENTS 6.3 / ADR-0042 第 6 条）+ 分页拦截器（`P1-2`）。
 *
 * <p>created_at / updated_at 由应用赋值，DDL 的 DEFAULT 只作手工 SQL 兜底（不加 ON UPDATE）。
 * 操作者只能是服务端判定的主体（AuditActor），不接受客户端传入。
 *
 * <p><b>为什么必须有分页拦截器</b>：`selectPage` 只是把 `Page` 参数传给插件链，
 * **没有拦截器时它退化成普通全量查询**——SQL 里既不会追加 `LIMIT`，也不会执行 `COUNT`，
 * 于是 `total` 恒为 0、`size` 不生效、接口返回整表。P6 三轮实测：`/admin/users?current=1&size=3`
 * 两次请求返回同一批 12 条、`total=0`；`/admin/audit-logs?size=5` 返回 41 条。
 *
 * <p>参数口径与业务层的 `MAX_PAGE_SIZE=100` 对齐：拦截器再兜一层，避免有人绕过服务层校验
 * 直接传 `size=100000` 把整表拉进内存。
 */
@Configuration
public class MybatisPlusConfig {

    /**
     * 分页插件（MySQL 方言）。
     *
     * <p>`overflow=false`：页码超出总页数时返回**空页**，而不是悄悄回到第一页——
     * 后者会让"翻到第 9 页却看到第 1 页的数据"，在审计场景是危险的误导。
     *
     * <p>`maxLimit=100`：与 `AdminUserService` / `AdminAuditService` 的上限一致。
     *
     * <p>只装一个 `PaginationInnerInterceptor`：重复安装会让同一条 SQL 被追加两次 `LIMIT`
     * （MySQL 直接语法错误），这是插件最常见的误配。
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.MYSQL);
        pagination.setMaxLimit(100L);
        pagination.setOverflow(false);
        interceptor.addInnerInterceptor(pagination);
        return interceptor;
    }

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
