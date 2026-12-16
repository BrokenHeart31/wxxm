package com.wxxm.service.ai;

import com.wxxm.common.JsonSupport;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.audit.AuditEvent;
import com.wxxm.common.audit.AuditRecorder;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.common.secret.SecretException;
import com.wxxm.common.secret.SecretVault;
import com.wxxm.config.AssistantProperties;
import com.wxxm.entity.AiProvider;
import com.wxxm.entity.SysSecret;
import com.wxxm.mapper.AiProviderMapper;
import com.wxxm.mapper.SysSecretMapper;
import com.wxxm.vo.ai.AiModelSwitchVO;
import com.wxxm.vo.ai.AiProviderView;
import com.wxxm.vo.ai.AiTestResultVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AI Provider 配置与健康探测（`ROUND-2` / 三 / `ADR-0088`）。
 *
 * <p><b>这一层解决三个具体问题</b>：
 * <ol>
 *   <li>用户要在助手窗口里真实切换本地 / 云端 —— 所以必须有一个地方回答"现在哪几个能用"；</li>
 *   <li>管理员要在页面上配置 DeepSeek —— 所以必须有写入路径，且**写入即生效**（不重启）；</li>
 *   <li>密钥不能出现在任何响应里 —— 所以密钥单独走 {@link SecretVault}，本类只输出掩码。</li>
 * </ol>
 *
 * <p><b>与既有 Provider 架构的关系</b>：本类**不新建一套模型调用系统**。
 * 它只产出"运行时规格"（地址 / 模型 / 明文 Key），由
 * {@code ReloadableCloudChatProvider} 用它构造既有的
 * {@code OpenAiCompatibleChatProvider}；本地仍是既有的 {@code OllamaChatProvider}。
 * 业务层（检索 / 上下文 / 审计 / 计费）完全不变。
 *
 * <p><b>探测成本</b>：状态查询带 30 秒缓存，避免助手每次打开都打一次外部请求；
 * "连接测试"与"刷新模型"强制绕过缓存。
 */
@Service
public class AiProviderService {

    private static final Logger log = LoggerFactory.getLogger(AiProviderService.class);

    /** 本地 Provider 标识（与 `ai_provider.provider_code` 一致）。 */
    public static final String OLLAMA = "ollama";
    /** 云端 Provider 标识（首期官方接入 DeepSeek）。 */
    public static final String DEEPSEEK = "deepseek";

    /** 状态闭集。 */
    public static final String ONLINE = "ONLINE";
    public static final String OFFLINE = "OFFLINE";
    public static final String UNCONFIGURED = "UNCONFIGURED";
    public static final String DISABLED = "DISABLED";

    private static final Duration CONNECT_TIMEOUT = Duration.ofMillis(2_000);
    private static final Duration READ_TIMEOUT = Duration.ofMillis(4_000);
    private static final long CACHE_TTL_MS = 30_000L;

    private final AiProviderMapper providerMapper;
    private final SysSecretMapper secretMapper;
    private final SecretVault vault;
    private final AuditRecorder audit;
    private final AssistantProperties properties;
    private final HttpClient http;

    /** 探测结果缓存（key = providerCode；避免每次开助手都打外部请求）。 */
    private final Map<String, CachedProbe> probeCache = new ConcurrentHashMap<>();

    public AiProviderService(AiProviderMapper providerMapper, SysSecretMapper secretMapper,
                             SecretVault vault, AuditRecorder audit, AssistantProperties properties) {
        this.providerMapper = providerMapper;
        this.secretMapper = secretMapper;
        this.vault = vault;
        this.audit = audit;
        this.properties = properties;
        this.http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    }

    // ================================================================== 读（管理页）

    /** 全部 Provider（含实时状态；本地/云端各一行）。 */
    public List<AiProviderView> list() {
        List<AiProviderView> out = new ArrayList<>();
        for (AiProvider row : providerMapper.findAll()) {
            out.add(toView(row, probe(row, false)));
        }
        return out;
    }

    /** 单个 Provider；不存在 404。 */
    public AiProviderView view(String code) {
        AiProvider row = require(code);
        return toView(row, probe(row, false));
    }

    // ================================================================== 读（助手切换）

    /**
     * 助手窗口的切换选项。
     *
     * <p><b>默认选中规则</b>（任务书 3.5）：云端已配置且已启用 → 默认云端；
     * 否则用已可用的本地模型。绝不把"未配置"显示成"已连接"。
     */
    public AiModelSwitchVO switchView() {
        List<AiProviderView> rows = list();
        List<AiModelSwitchVO.ModelOption> options = new ArrayList<>();
        for (AiProviderView row : rows) {
            boolean cloud = "CLOUD".equals(row.kind);
            boolean selectable = row.enabled && row.configured && ONLINE.equals(row.status);
            options.add(new AiModelSwitchVO.ModelOption(row.code, row.displayName, row.kind,
                    row.configured ? row.model : null, row.models, selectable, row.status,
                    row.statusLabel, row.statusDetail, cloud));
        }
        String defaultCode = options.stream()
                .filter(option -> option.cloud() && option.selectable())
                .map(AiModelSwitchVO.ModelOption::code)
                .findFirst()
                .orElseGet(() -> options.stream()
                        .filter(option -> !option.cloud() && option.selectable())
                        .map(AiModelSwitchVO.ModelOption::code)
                        .findFirst()
                        .orElse(OLLAMA));
        return new AiModelSwitchVO(options, defaultCode);
    }

    // ================================================================== 写

    /**
     * 保存 Provider 配置（写入即生效，不需要重启）。
     *
     * @param code 标识
     * @param baseUrl 服务地址（必填）
     * @param model 默认模型（必填）
     * @param models 候选模型（可空，逗号分隔或列表）
     * @param structuredOutput 结构化输出档位（可空 = 保持原值）
     * @param apiKey 新密钥；null/空 = 不修改；{@link #CLEAR_KEY} = 清除
     * @param enabled 是否启用
     * @param expectedVersion 乐观锁版本（可空 = 不校验）
     * @return 保存后的视图
     */
    @Transactional
    public AiProviderView update(String code, String baseUrl, String model, List<String> models,
                                 String structuredOutput, String apiKey, boolean enabled,
                                 Integer expectedVersion) {
        AiProvider row = require(code);
        String safeBaseUrl = requireText(baseUrl, "服务地址", 255);
        String safeModel = requireText(model, "模型", 128);
        if (!safeBaseUrl.startsWith("http://") && !safeBaseUrl.startsWith("https://")) {
            throw new BadRequestException("服务地址必须以 http:// 或 https:// 开头");
        }
        String options = joinModels(models);
        String structured = structuredOutput == null || structuredOutput.isBlank()
                ? (row.getStructuredOutput() == null ? "none" : row.getStructuredOutput())
                : structuredOutput.trim();
        if (!List.of("json_schema", "json_object", "none").contains(structured)) {
            throw new BadRequestException("结构化输出只支持 json_schema / json_object / none");
        }

        // 密钥先落库：配置与密钥必须同生共死，不能出现"地址改了、Key 还是旧的"
        writeSecret(row.getSecretName(), apiKey);

        int expected = expectedVersion == null
                ? (row.getRowVersion() == null ? 0 : row.getRowVersion())
                : expectedVersion;
        int updated = providerMapper.updateSettings(code, stripTrailingSlash(safeBaseUrl), safeModel,
                options, structured, enabled ? 1 : 0, expected, AuditActor.current());
        if (updated == 0) {
            AiProvider latest = require(code);
            throw new ConflictException("该配置已被其他管理员修改，请刷新后重试",
                    Map.of("currentVersion", latest.getRowVersion() == null ? 0 : latest.getRowVersion()));
        }
        audit.record(new AuditEvent(AuditActor.current(), "sys.ai.provider.update", code,
                Map.of("enabled", enabled, "model", safeModel,
                        "keyChanged", apiKey != null && !apiKey.isBlank())));
        log.info("AI Provider 配置已更新 code={} enabled={} model={} keyChanged={}",
                code, enabled, safeModel, apiKey != null && !apiKey.isBlank());
        reloadRuntime();
        AiProvider fresh = require(code);
        probeCache.remove(code);
        return toView(fresh, probe(fresh, true));
    }

    /** 清除云端密钥的哨兵值（前端"删除密钥"按钮用）。 */
    public static final String CLEAR_KEY = "__CLEAR__";

    /**
     * 连接测试（真实请求，不走缓存）。
     *
     * @param code 标识
     * @return 测试结果
     */
    public AiTestResultVO test(String code) {
        AiProvider row = require(code);
        Probe probe = probe(row, true);
        audit.record(new AuditEvent(AuditActor.current(), "sys.ai.provider.test", code,
                Map.of("status", probe.status())));
        return new AiTestResultVO(ONLINE.equals(probe.status()), probe.status(), probe.message(),
                probe.models(), probe.latencyMs());
    }

    /**
     * 刷新模型列表并回填候选（真实请求）。
     *
     * @param code 标识
     * @return 刷新后的视图（models 为本次探测结果）
     */
    @Transactional
    public AiProviderView refreshModels(String code) {
        AiProvider row = require(code);
        Probe probe = probe(row, true);
        if (!ONLINE.equals(probe.status())) {
            // 探测失败不改配置：把"连不上"写进 models 会让页面显示一份假清单
            return toView(row, probe);
        }
        String options = joinModels(probe.models());
        if (options != null) {
            providerMapper.updateModelOptions(code, options, AuditActor.current());
        }
        AiProvider fresh = require(code);
        return toView(fresh, probe);
    }

    // ================================================================== 运行时规格

    /**
     * 云端运行时规格。
     *
     * @return 规格；未配置 / 未启用 / 解密失败时返回 null（调用方按"云端不可用"处理）
     */
    /**
     * 云端运行时规格。
     *
     * <p><b>两个来源，一个口径</b>：
     * <ol>
     *   <li>在线配置（`ai_provider.enabled=1` + `sys_secret` 中的 Key）——管理员在页面上配的；</li>
     *   <li>部署配置（`wxxm.assistant.provider.cloud.*` 环境变量）——运维在启动参数里配的。</li>
     * </ol>
     * 在线配置优先（它是"当前运行值"），部署配置作为兜底（既有部署与环境变量密钥管理继续有效）。
     * 两者都没有就是不配置，返回 null —— 绝不用本地冒充云端。
     *
     * @return 规格；未配置 / 未启用 / 解密失败时返回 null
     */
    public RuntimeSpec cloudRuntime() {
        AiProvider row = providerMapper.findByCode(DEEPSEEK);
        AssistantProperties.Cloud limits = properties.getProvider().getCloud();
        if (row != null && row.getEnabled() != null && row.getEnabled() == 1) {
            String key = revealKey(row.getSecretName());
            if (isBlank(key)) {
                key = limits.getApiKey();
            }
            if (isBlank(key) || isBlank(row.getBaseUrl()) || isBlank(row.getModel())) {
                return null;
            }
            return new RuntimeSpec(DEEPSEEK, "CLOUD", stripTrailingSlash(row.getBaseUrl()), row.getModel(),
                    key, row.getStructuredOutput(), limits.getContextTokens(), limits.getTimeoutMs(),
                    limits.getMaxOutputTokens(), limits.isStreamIncludeUsage(),
                    limits.getStreamIdleTimeoutMs());
        }
        if (!envCloudReady(limits)) {
            return null;
        }
        // 部署式配置沿用其自身标识（默认 `openai-compatible`），
        // 这样历史 model_call_log 的 provider 口径不会因为"接入了切换器"而整体改名
        String envProviderId = isBlank(limits.getProviderId()) ? "openai-compatible" : limits.getProviderId();
        return new RuntimeSpec(envProviderId, "CLOUD", stripTrailingSlash(limits.getBaseUrl()),
                limits.getModel(), limits.getApiKey(), limits.getStructuredOutput(), limits.getContextTokens(),
                limits.getTimeoutMs(), limits.getMaxOutputTokens(), limits.isStreamIncludeUsage(),
                limits.getStreamIdleTimeoutMs());
    }

    /**
     * 本地运行时规格（地址 / 模型以在线配置为准，超时与上下文来自部署配置）。
     *
     * @return 规格（恒非空：本地 Provider 是默认路径，必须可构造）
     */
    public RuntimeSpec localRuntime() {
        AiProvider row = providerMapper.findByCode(OLLAMA);
        AssistantProperties.Ollama limits = properties.getProvider().getOllama();
        String baseUrl = row == null || isBlank(row.getBaseUrl())
                ? limits.getBaseUrl() : stripTrailingSlash(row.getBaseUrl());
        String model = row == null || isBlank(row.getModel()) ? limits.getModel() : row.getModel();
        return new RuntimeSpec(OLLAMA, "LOCAL", baseUrl, model, "",
                "none", limits.getContextTokens(), limits.getTimeoutMs(),
                limits.getMaxOutputTokens(), false, limits.getStreamIdleTimeoutMs());
    }

    /** 云端是否"已配置可调用"（不探测网络，只看配置与密钥）。 */
    public boolean cloudConfigured() {
        return cloudRuntime() != null;
    }

    /**
     * 部署式云端配置是否可用（`wxxm.assistant.provider.cloud.*` 齐备且已授权）。
     *
     * <p>与在线配置**并列**的合法来源：既有部署（含集成测试的 stub 云端）通过环境变量
     * 指定地址与密钥，本条路径必须继续生效，否则会把"已经能用的部署"降级成"未配置"。
     */
    private static boolean envCloudReady(AssistantProperties.Cloud cloud) {
        String chat = cloud.getChat() == null ? "" : cloud.getChat().trim().toLowerCase(Locale.ROOT);
        if (chat.isEmpty() || "none".equals(chat)) {
            return false;
        }
        return cloud.isEnabled() && !isBlank(cloud.getBaseUrl()) && !isBlank(cloud.getModel())
                && !isBlank(cloud.getApiKey());
    }

    /** 本地 Provider 的实际模型（以在线配置为准，回退到部署配置）。 */
    public String localModel() {
        AiProvider row = providerMapper.findByCode(OLLAMA);
        return row == null || isBlank(row.getModel())
                ? properties.getProvider().getOllama().getModel() : row.getModel();
    }

    /** 本地 Provider 的实际地址（以在线配置为准，回退到部署配置）。 */
    public String localBaseUrl() {
        AiProvider row = providerMapper.findByCode(OLLAMA);
        return row == null || isBlank(row.getBaseUrl())
                ? properties.getProvider().getOllama().getBaseUrl() : stripTrailingSlash(row.getBaseUrl());
    }

    /** 云端显示名（用于消息徽标）。 */
    public String cloudDisplayName() {
        AiProvider row = providerMapper.findByCode(DEEPSEEK);
        return row == null || isBlank(row.getDisplayName()) ? "DeepSeek" : row.getDisplayName();
    }

    // ================================================================== 内部

    private AiProvider require(String code) {
        AiProvider row = code == null ? null : providerMapper.findByCode(code);
        if (row == null) {
            throw new NotFoundException("模型配置不存在");
        }
        return row;
    }

    private void writeSecret(String secretName, String apiKey) {
        if (apiKey == null || apiKey.isBlank() || isBlank(secretName)) {
            return;
        }
        if (CLEAR_KEY.equals(apiKey.trim())) {
            SysSecret existing = secretMapper.findByName(secretName);
            if (existing != null) {
                secretMapper.deleteById(existing.getId());
            }
            log.info("AI Provider 凭证已清除");
            return;
        }
        String plain = apiKey.trim();
        if (plain.length() < 8) {
            throw new BadRequestException("API Key 看起来不完整（长度不足 8）");
        }
        String cipher = vault.encrypt(secretName, plain);
        String hint = vault.hintOf(plain);
        SysSecret existing = secretMapper.findByName(secretName);
        if (existing == null) {
            SysSecret row = new SysSecret();
            row.setSecretName(secretName);
            row.setCipherText(cipher);
            row.setKeyHint(hint);
            row.setCreatedBy(AuditActor.current());
            row.setUpdatedBy(AuditActor.current());
            secretMapper.insert(row);
        } else {
            existing.setCipherText(cipher);
            existing.setKeyHint(hint);
            existing.setUpdatedBy(AuditActor.current());
            secretMapper.updateById(existing);
        }
    }

    /** 读取明文（**只在服务端内部使用**，绝不返回前端）。 */
    private String revealKey(String secretName) {
        if (isBlank(secretName)) {
            return null;
        }
        SysSecret row = secretMapper.findByName(secretName);
        if (row == null || isBlank(row.getCipherText())) {
            return null;
        }
        try {
            return vault.decrypt(secretName, row.getCipherText());
        } catch (SecretException ex) {
            log.warn("AI Provider 凭证不可用：{}", ex.getMessage());
            return null;
        }
    }

    /** 运行时规格（重建 Provider 用）。 */
    public record RuntimeSpec(String providerId, String kind, String baseUrl, String model, String apiKey,
                              String structuredOutput, int contextTokens, int timeoutMs,
                              int maxOutputTokens, boolean streamIncludeUsage, long streamIdleTimeoutMs) {
    }

    /** 探测结果。 */
    private record Probe(String status, String message, List<String> models, Integer latencyMs) {
        static Probe of(String status, String message) {
            return new Probe(status, message, List.of(), null);
        }
    }

    private record CachedProbe(Probe probe, long at) {
    }

    /**
     * 探测 Provider 可用性。
     *
     * @param row     配置行
     * @param force   是否绕过缓存
     * @return 探测结果
     */
    private Probe probe(AiProvider row, boolean force) {
        boolean cloud = "CLOUD".equals(row.getProviderKind());
        if (cloud) {
            return probeCloudRow(row, force);
        }
        if (row.getEnabled() == null || row.getEnabled() != 1) {
            return Probe.of(DISABLED, "已停用");
        }
        if (!force) {
            CachedProbe cached = probeCache.get(row.getProviderCode());
            if (cached != null && System.currentTimeMillis() - cached.at() < CACHE_TTL_MS) {
                return cached.probe();
            }
        }
        Probe result = probeLocal(row);
        probeCache.put(row.getProviderCode(), new CachedProbe(result, System.currentTimeMillis()));
        return result;
    }

    /**
     * 云端探测：在线配置优先；未启用时看部署配置是否在托管。
     *
     * <p>这条分支决定了页面上写"在线 / 未配置 / 已停用"中的哪一个。
     * 判定必须与 {@link #cloudRuntime()} 完全一致，否则会出现
     * "状态显示在线、实际调用报未配置"这种最伤人的不一致。
     */
    private Probe probeCloudRow(AiProvider row, boolean force) {
        AssistantProperties.Cloud limits = properties.getProvider().getCloud();
        boolean dbEnabled = row.getEnabled() != null && row.getEnabled() == 1;
        String baseUrl;
        String key;
        if (dbEnabled) {
            baseUrl = row.getBaseUrl();
            key = revealKey(row.getSecretName());
            if (isBlank(key)) {
                key = limits.getApiKey();
            }
            if (isBlank(key)) {
                return Probe.of(UNCONFIGURED, "尚未填写 API Key");
            }
        } else if (envCloudReady(limits)) {
            baseUrl = limits.getBaseUrl();
            key = limits.getApiKey();
        } else {
            return Probe.of(DISABLED, "已停用");
        }
        if (!force) {
            CachedProbe cached = probeCache.get(row.getProviderCode());
            if (cached != null && System.currentTimeMillis() - cached.at() < CACHE_TTL_MS) {
                return cached.probe();
            }
        }
        Probe result = probeCloud(baseUrl, key, dbEnabled ? row.getModel() : limits.getModel());
        probeCache.put(row.getProviderCode(), new CachedProbe(result, System.currentTimeMillis()));
        return result;
    }

    private static Probe modelProbe(List<String> models, String requested, boolean local, int cost) {
        boolean available = models.contains(requested) || (local && !isBlank(requested)
                && !requested.contains(":") && models.contains(requested + ":latest"));
        if (!available) {
            return new Probe(OFFLINE, models.isEmpty() ? "服务未返回可用模型" : "当前模型不可用，请重新选择", models, cost);
        }
        return new Probe(ONLINE, "已连接，模型可用", models, cost);
    }

    private Probe probeLocal(AiProvider row) {
        String url = stripTrailingSlash(row.getBaseUrl()) + "/api/tags";
        long start = System.currentTimeMillis();
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(READ_TIMEOUT).GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            Integer cost = (int) (System.currentTimeMillis() - start);
            if (response.statusCode() != 200) {
                return new Probe(OFFLINE, "本地服务返回 " + response.statusCode(), List.of(), cost);
            }
            List<String> models = parseOllamaModels(response.body());
            return modelProbe(models, row.getModel(), true, cost);
        } catch (HttpTimeoutException ex) {
            return new Probe(OFFLINE, "连接超时，请确认本地模型服务已启动", List.of(), null);
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new Probe(OFFLINE, "无法连接本地模型服务", List.of(), null);
        } catch (RuntimeException ex) {
            return new Probe(OFFLINE, "服务地址无法解析", List.of(), null);
        }
    }

    private Probe probeCloud(String baseUrl, String key, String model) {
        String url = stripTrailingSlash(baseUrl) + "/models";
        long start = System.currentTimeMillis();
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(READ_TIMEOUT)
                    .header("Authorization", "Bearer " + key)
                    .header("Accept", "application/json")
                    .GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            Integer cost = (int) (System.currentTimeMillis() - start);
            int status = response.statusCode();
            if (status == 200) {
                List<String> models = parseOpenAiModels(response.body());
                return modelProbe(models, model, false, cost);
            }
            return new Probe(OFFLINE, httpMessage(status), List.of(), cost);
        } catch (HttpTimeoutException ex) {
            return new Probe(OFFLINE, "连接超时，请检查网络或代理", List.of(), null);
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new Probe(OFFLINE, "无法连接云端服务", List.of(), null);
        } catch (RuntimeException ex) {
            return new Probe(OFFLINE, "服务地址无法解析", List.of(), null);
        }
    }

    /** HTTP 状态 → 用户可读原因（不透传响应体：可能含请求片段与内部信息）。 */
    private static String httpMessage(int status) {
        return switch (status) {
            case 401 -> "API Key 无效或已过期";
            case 402 -> "账户余额不足";
            case 403 -> "该 Key 没有访问权限";
            case 404 -> "服务地址不正确（找不到接口）";
            case 429 -> "请求过于频繁，已被限流";
            default -> status >= 500 ? "云端服务暂时不可用（" + status + "）" : "连接失败（" + status + "）";
        };
    }

    private static List<String> parseOllamaModels(String body) {
        List<String> out = new ArrayList<>();
        try {
            JsonNode root = JsonSupport.readTree(body);
            JsonNode models = root.get("models");
            if (models != null && models.isArray()) {
                for (JsonNode item : models) {
                    JsonNode name = item.get("name");
                    if (name != null && !name.asString().isBlank()) {
                        out.add(name.asString());
                    }
                }
            }
        } catch (RuntimeException ex) {
            log.debug("解析本地模型列表失败", ex);
        }
        return out;
    }

    private static List<String> parseOpenAiModels(String body) {
        Set<String> out = new LinkedHashSet<>();
        try {
            JsonNode root = JsonSupport.readTree(body);
            JsonNode data = root.get("data");
            if (data != null && data.isArray()) {
                for (JsonNode item : data) {
                    JsonNode id = item.get("id");
                    if (id != null && !id.asString().isBlank()) {
                        out.add(id.asString());
                    }
                }
            }
        } catch (RuntimeException ex) {
            log.debug("解析云端模型列表失败", ex);
        }
        return new ArrayList<>(out);
    }

    private AiProviderView toView(AiProvider row, Probe probe) {
        AiProviderView view = new AiProviderView();
        view.code = row.getProviderCode();
        view.kind = row.getProviderKind();
        view.displayName = row.getDisplayName();
        view.baseUrl = row.getBaseUrl();
        view.model = row.getModel();
        view.structuredOutput = row.getStructuredOutput();
        boolean cloud = "CLOUD".equals(row.getProviderKind());
        boolean enabled = row.getEnabled() != null && row.getEnabled() == 1;
        AssistantProperties.Cloud limits = properties.getProvider().getCloud();
        boolean envManaged = cloud && !enabled && envCloudReady(limits);
        view.enabled = enabled || envManaged;
        SysSecret secret = isBlank(row.getSecretName()) ? null : secretMapper.findByName(row.getSecretName());
        boolean hasDbKey = secret != null && !isBlank(secret.getCipherText());
        view.configured = !cloud || hasDbKey || !isBlank(limits.getApiKey());
        view.keyHint = hasDbKey ? secret.getKeyHint() : (envManaged ? "由部署环境提供" : (cloud && !isBlank(limits.getApiKey()) ? "由部署环境提供" : null));
        view.status = probe.status();
        view.statusLabel = statusLabel(probe.status());
        view.statusDetail = probe.message();
        view.latencyMs = probe.latencyMs();
        view.version = row.getRowVersion() == null ? 0 : row.getRowVersion();
        view.restartRequired = false;

        List<String> models = new ArrayList<>();
        if (probe.models() != null && !probe.models().isEmpty()) {
            models.addAll(probe.models());
        } else if (!isBlank(row.getModelOptions())) {
            for (String piece : row.getModelOptions().split(",")) {
                if (!piece.isBlank()) {
                    models.add(piece.trim());
                }
            }
        }
        view.models = models;
        return view;
    }

    private static String statusLabel(String status) {
        return switch (status) {
            case ONLINE -> "在线";
            case OFFLINE -> "异常";
            case UNCONFIGURED -> "未配置";
            case DISABLED -> "已停用";
            default -> status;
        };
    }

    private static String joinModels(List<String> models) {
        if (models == null || models.isEmpty()) {
            return null;
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String item : models) {
            if (item != null && !item.isBlank()) {
                unique.add(item.trim());
            }
        }
        return unique.isEmpty() ? null : String.join(",", unique);
    }

    private static String requireText(String value, String field, int max) {
        if (value == null || value.isBlank()) {
            throw new BadRequestException(field + "不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > max) {
            throw new BadRequestException(field + "长度不得超过 " + max);
        }
        return trimmed;
    }

    private static String stripTrailingSlash(String url) {
        String value = url == null ? "" : url.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** 归一化 Provider 编码（大小写不敏感）。 */
    public static String normalizeCode(String code) {
        return code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------ 运行时重载挂钩

    /** 配置变更后重建 Provider；由装配层注入（避免 service → config 的反向依赖）。 */
    private Runnable runtimeReloader = () -> { };

    /** 注册重载回调（装配层调用一次）。 */
    public void onRuntimeReload(Runnable reloader) {
        this.runtimeReloader = reloader == null ? () -> { } : reloader;
    }

    private void reloadRuntime() {
        try {
            runtimeReloader.run();
        } catch (RuntimeException ex) {
            // 重载失败不能回滚已提交的配置：本实例下一轮调度会再次尝试
            log.warn("AI Provider 运行时重载失败，将在下一轮调度重试", ex);
        }
    }

    /** 清除探测缓存（配置变更后调用）。 */
    public void evictCache() {
        probeCache.clear();
    }

    /** 供调度调用：定期重载运行时（多实例收敛）。 */
    public void reloadIfChanged() {
        reloadRuntime();
    }

    /**
     * 每 10 秒对齐一次模型列表（多实例：A 实例改了配置，B 实例最迟 10 秒生效）。
     *
     * <p>只重载 Provider 引用，不查库、不探测网络（`cloudRuntime()` 走一次主键查询）。
     */
    @Scheduled(fixedDelay = 10_000L, initialDelay = 10_000L)
    public void scheduledReload() {
        reloadIfChanged();
    }

    /**
     * 把"从未被管理员改过"的本地行对齐到部署值（`ADR-0087` 的同一条思路）。
     *
     * <p>为什么需要：种子行写的是默认地址与默认模型；如果部署时通过
     * `WXXM_OLLAMA_URL` / `WXXM_ASSISTANT_MODEL` 指定了别的值，而种子行仍然"看起来有值"，
     * 就会让在线配置**静默覆盖**部署配置，表现为"环境变量改了不生效"。
     * 判据是 `row_version = 0`（从未保存过）且值仍等于种子默认值——只要管理员动过一次，
     * 就再也不对齐，避免把人的选择改回去。
     */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void alignLocalWithDeployment() {
        AiProvider row = providerMapper.findByCode(OLLAMA);
        if (row == null || (row.getRowVersion() != null && row.getRowVersion() > 0)) {
            return;
        }
        AssistantProperties.Ollama limits = properties.getProvider().getOllama();
        String seededUrl = "http://127.0.0.1:11434";
        String seededModel = "qwen3:4b-instruct";
        String targetUrl = isBlank(limits.getBaseUrl()) ? seededUrl : stripTrailingSlash(limits.getBaseUrl());
        String targetModel = isBlank(limits.getModel()) ? seededModel : limits.getModel().trim();
        boolean urlDiffers = seededUrl.equals(row.getBaseUrl()) && !seededUrl.equals(targetUrl);
        boolean modelDiffers = seededModel.equals(row.getModel()) && !seededModel.equals(targetModel);
        if (!urlDiffers && !modelDiffers) {
            return;
        }
        providerMapper.updateSettings(OLLAMA,
                urlDiffers ? targetUrl : row.getBaseUrl(),
                modelDiffers ? targetModel : row.getModel(),
                row.getModelOptions(), row.getStructuredOutput(),
                row.getEnabled() == null ? 1 : row.getEnabled(),
                row.getRowVersion() == null ? 0 : row.getRowVersion(),
                "system");
        log.info("本地 Provider 已对齐部署配置 urlChanged={} modelChanged={}", urlDiffers, modelDiffers);
        reloadRuntime();
    }

    /** 字符集统一为 UTF-8 的 JSON 响应（测试与调试用）。 */
    static String utf8(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
