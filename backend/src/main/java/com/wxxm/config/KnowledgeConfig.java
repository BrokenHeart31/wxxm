package com.wxxm.config;

import com.wxxm.service.knowledge.chunk.ChunkSplitter;
import com.wxxm.service.knowledge.embed.EmbeddingProvider;
import com.wxxm.service.knowledge.embed.HashingEmbeddingProvider;
import com.wxxm.service.knowledge.embed.OllamaEmbeddingProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.time.Duration;
import java.util.Locale;

/**
 * 知识库装配（`T-P403` / `ADR-0070`）。
 *
 * <p>Embedding 选择规则与附件扫描同构（`ADR-0069` 的经验）：
 * <ol>
 *   <li>默认 `ollama`：不配置 = 预期真实模型，**不是**"不向量化"；</li>
 *   <li>未知值启动失败；</li>
 *   <li>`hashing`（非语义基线）在 `prod` 下启动失败——生产用词法向量冒充语义检索，
 *       比"索引失败"更危险，因为没人会发现；</li>
 *   <li>维度必须为正：维度写进索引，事后改它等于让旧向量全部不可比。</li>
 * </ol>
 */
@Configuration
@EnableConfigurationProperties(KnowledgeProperties.class)
public class KnowledgeConfig {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeConfig.class);

    @Bean
    public EmbeddingProvider embeddingProvider(KnowledgeProperties properties, Environment environment) {
        KnowledgeProperties.Embedding embedding = properties.getEmbedding();
        String raw = embedding.getProvider();
        String provider = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        boolean production = environment.acceptsProfiles(Profiles.of("prod", "production"));
        return switch (provider) {
            case "ollama" -> {
                KnowledgeProperties.Ollama ollama = embedding.getOllama();
                if (ollama.getDimension() <= 0) {
                    throw new IllegalStateException("wxxm.knowledge.embedding.ollama.dimension 必须为正");
                }
                if (ollama.getTimeoutSeconds() <= 0) {
                    throw new IllegalStateException("wxxm.knowledge.embedding.ollama.timeout-seconds 必须为正");
                }
                if (embedding.getBatchSize() < 1 || embedding.getBatchSize() > 100) {
                    throw new IllegalStateException("wxxm.knowledge.embedding.batch-size 应在 1~100");
                }
                yield new OllamaEmbeddingProvider(ollama.getBaseUrl(), ollama.getModel(),
                        ollama.getDimension(), Duration.ofSeconds(ollama.getTimeoutSeconds()));
            }
            case "hashing" -> {
                if (production) {
                    throw new IllegalStateException(
                            "附件知识库 embedding provider=hashing 不能用于生产：它是词法向量，不是语义模型。"
                                    + "生产请接 Ollama embedding 模型（如 bge-m3），并重建索引（ADR-0070）");
                }
                log.warn("知识库使用 HashingEmbeddingProvider（词法向量，非语义）：仅限开发/测试");
                yield new HashingEmbeddingProvider();
            }
            default -> throw new IllegalStateException(
                    "未知的 embedding provider：" + raw + "。只支持 ollama / hashing（后者仅开发测试）");
        };
    }

    @Bean
    public ChunkSplitter chunkSplitter(KnowledgeProperties properties) {
        KnowledgeProperties.Chunk chunk = properties.getChunk();
        return new ChunkSplitter(chunk.getMaxChars(), chunk.getOverlapChars(), chunk.getTableMaxChars());
    }
}
