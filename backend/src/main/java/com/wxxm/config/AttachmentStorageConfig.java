package com.wxxm.config;

import com.wxxm.service.attachment.AttachmentStorage;
import com.wxxm.service.attachment.LocalAttachmentStorage;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Locale;

/**
 * 附件存储实现的**唯一装配点**（`T-P317` / `ADR-0067`）。
 *
 * <p>选择规则（四条，缺一不可）：
 * <ol>
 *   <li>默认 `local`：不配也能起，行为与抽取前完全一致；</li>
 *   <li><b>未知 provider 启动失败</b>：拼错（`Local`/`LOCAL `、`locl`）不该被当成 local 放过去；</li>
 *   <li><b>已规划但未实现的值显式失败</b>：`minio`/`s3` 直接报"尚未实现"，
 *       <b>不允许静默回退到 local</b>——那会让运维以为附件已经进了对象存储；</li>
 *   <li><b>只能由配置决定</b>：没有任何请求参数、Header、数据库字段能让单次调用换实现。</li>
 * </ol>
 *
 * <p>本轮**不引入** MinIO/S3 依赖，也不建空壳实现类：一个不会被实例化的
 * `MinioStorageProvider` 只能证明"类名存在"，不能证明"能用"，属自欺。
 */
@Configuration
@EnableConfigurationProperties(WxxmAttachmentProperties.class)
public class AttachmentStorageConfig {

    /**
     * 按配置装配存储实现。
     *
     * @param properties 附件配置
     * @return 存储实现
     * @throws IllegalStateException provider 未知或尚未实现（**启动即失败**）
     */
    @Bean
    public AttachmentStorage attachmentStorage(WxxmAttachmentProperties properties) {
        String raw = properties.getStorage() == null ? null : properties.getStorage().getProvider();
        String provider = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        return switch (provider) {
            case LocalAttachmentStorage.PROVIDER -> new LocalAttachmentStorage(properties.getRoot());
            case "minio", "s3" -> throw new IllegalStateException(
                    "附件存储 provider=" + raw + " 尚未实现（T-P317 只交付 local 实现）。"
                            + "本项目拒绝在未实现时静默回退到 local：请把 "
                            + "wxxm.attachment.storage.provider 改回 local，"
                            + "或先完成该实现并通过 Provider 契约测试");
            default -> throw new IllegalStateException(
                    "未知的附件存储 provider：" + raw + "。只支持 local（MinIO/S3 尚未实现）");
        };
    }
}
