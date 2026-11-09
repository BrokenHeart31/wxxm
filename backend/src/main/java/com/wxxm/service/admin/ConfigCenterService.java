package com.wxxm.service.admin;

import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.audit.AuditEvent;
import com.wxxm.common.audit.AuditRecorder;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.ConflictException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.config.AssistantProperties;
import com.wxxm.dto.admin.AdminRequests;
import com.wxxm.entity.SysConfig;
import com.wxxm.entity.SysConfigHistory;
import com.wxxm.mapper.SysConfigHistoryMapper;
import com.wxxm.mapper.SysConfigMapper;
import com.wxxm.vo.admin.AdminViews;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import jakarta.annotation.PostConstruct;
import org.slf4j.MDC;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 配置中心（`T-P616` / 5.2）。
 *
 * <p><b>边界（先说不做什么）</b>：数据库口令、JWT 密钥、模型 API Key、对象存储 Secret
 * **永远不进本表**，也不提供在线修改入口。理由不是"麻烦"，而是：
 * 一旦密钥可被在线读出/改写，任何一次管理员账号失陷都会升级为"全部凭据失陷"，
 * 且密钥轮换会与业务变更混在同一条审计里，无法分离。这些项仍在环境变量，
 * 配置页只显示"已配置/未配置"。
 *
 * <p><b>只放"改了立刻生效"的项</b>：本轮 5 个键全部是运行期读取的属性
 * （`AssistantProperties`），由 {@link #apply(SysConfig)} 直接写入内存配置对象，
 * 5 秒调度让多实例收敛。需要重启才生效的（端口、数据源、multipart 上限）不进来——
 * 做"能改但要重启"的入口，等于制造"改了没反应"的困惑。
 *
 * <p><b>优先级</b>：DB 值覆盖环境变量（仅限本表内的键）。这是显式裁决：
 * 环境变量是"部署默认值"，DB 是"运行期当前值"；页面把 `source` 标成 `DB`，
 * 不让人猜"到底哪个生效"。表外的键没有 DB 行，因此仍然是环境变量说了算。
 *
 * <p><b>回滚</b>：历史表按 `new_version` 定位某一次变更后的值，回滚 = 用旧值再写一次
 * （版本继续 +1，而不是把版本号退回去）。版本号单调递增，审计链才不会被"时间倒流"打乱。
 */
@Service
public class ConfigCenterService {

    private static final Logger log = LoggerFactory.getLogger(ConfigCenterService.class);

    /** 密钥类键名的硬拒绝（即使有人误插了这样的行，也不允许通过接口读写）。 */
    private static final List<String> SECRET_HINTS = List.of(
            "password", "secret", "apikey", "api-key", "token", "credential", "private-key");

    private final SysConfigMapper configMapper;
    private final SysConfigHistoryMapper historyMapper;
    private final AssistantProperties assistant;
    private final AuditRecorder audit;

    /** 已应用的版本（键 -> value_version），用于 5 秒调度只应用变化项。 */
    private final Map<String, Integer> appliedVersions = new ConcurrentHashMap<>();

    /**
     * **部署配置的原始值**（启动时、应用 DB 之前抓取一次）。
     *
     * <p>用途有两个：① 把"尚未被管理员接管"的种子行对齐到真实部署值（否则 ENV 改了不生效）；
     * ② 在页面上解释"部署值是 X，当前由配置中心负责"。抓完快照后 `AssistantProperties`
     * 会被 DB 值覆盖，所以必须在此之前保存。
     */
    private final Map<String, String> deploymentValues = new ConcurrentHashMap<>();

    public ConfigCenterService(SysConfigMapper configMapper, SysConfigHistoryMapper historyMapper,
                               AssistantProperties assistant, AuditRecorder audit) {
        this.configMapper = configMapper;
        this.historyMapper = historyMapper;
        this.assistant = assistant;
        this.audit = audit;
    }

    /**
     * 抓取部署配置快照（`@PostConstruct` 早于任何 `apply`）。
     *
     * <p>这里刻意**不用** `System.getenv` 逐 key 读环境变量：值可能来自 `application.yml`
     * 的占位符，也可能来自 profile 覆盖，唯一可靠的来源是**已经绑定好的配置对象**。
     */
    @PostConstruct
    void snapshotDeploymentValues() {
        deploymentValues.put("assistant.routing.mode", String.valueOf(assistant.getRouting().getMode()));
        deploymentValues.put("assistant.cloud.enabled",
                String.valueOf(assistant.getProvider().getCloud().isEnabled()));
        deploymentValues.put("assistant.limits.daily-cloud-budget-micros",
                String.valueOf(assistant.getLimits().getDailyCloudBudgetMicros()));
        deploymentValues.put("assistant.limits.monthly-cloud-budget-micros",
                String.valueOf(assistant.getLimits().getMonthlyCloudBudgetMicros()));
        deploymentValues.put("assistant.limits.per-user-per-minute",
                String.valueOf(assistant.getLimits().getPerUserPerMinute()));
    }

    // ------------------------------------------------------------------ 读

    /** 可在线管理的配置项（全部来自 DB，`source=DB`）。 */
    public List<AdminViews.ConfigView> list() {
        List<AdminViews.ConfigView> out = new ArrayList<>();
        for (SysConfig row : configMapper.findAll()) {
            out.add(toView(row));
        }
        return out;
    }

    /** 变更历史（默认最近 50 条）。 */
    public List<AdminViews.ConfigHistoryView> history(String key) {
        row(key);
        List<AdminViews.ConfigHistoryView> out = new ArrayList<>();
        for (SysConfigHistory h : historyMapper.findRecent(key, 50)) {
            out.add(new AdminViews.ConfigHistoryView(h.getId(), h.getConfigKey(), h.getAction(),
                    h.getOldValue(), h.getNewValue(), h.getOldVersion(), h.getNewVersion(),
                    h.getChangedBy(), h.getChangedAt(), h.getReason()));
        }
        return out;
    }

    // ------------------------------------------------------------------ 写

    /** 修改一个配置值。 */
    @Transactional
    public AdminViews.ConfigView update(String key, AdminRequests.ConfigUpdate req) {
        if (req == null || req.value() == null) {
            throw new BadRequestException("value 必填");
        }
        if (req.expectedVersion() == null) {
            throw new BadRequestException("expectedVersion 必填（先读取当前版本再提交）");
        }
        String reason = requireReason(req.reason());
        SysConfig row = row(key);
        if (row.getRestartRequired() != null && row.getRestartRequired() == 1) {
            throw new BadRequestException("该项需要重启才生效，本页不提供在线修改");
        }
        String normalized = validate(row, req.value());
        if (normalized.equals(row.getConfigValue())) {
            return toView(row);
        }
        int affected = configMapper.updateValue(key, normalized, req.expectedVersion(), AuditActor.current());
        if (affected != 1) {
            throw new ConflictException("配置已被其他管理员修改，请刷新后重试",
                    Map.of("currentVersion", currentVersion(key)));
        }
        SysConfig updated = row(key);
        insertHistory(key, "UPDATE", row.getConfigValue(), normalized,
                row.getValueVersion(), updated.getValueVersion(), reason);
        apply(updated);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("before", row.getConfigValue());
        detail.put("after", normalized);
        detail.put("version", updated.getValueVersion());
        detail.put("reason", reason);
        audit.record(new AuditEvent(AuditActor.current(), "sys.config.update", key, detail));
        return toView(updated);
    }

    /** 回滚到某个历史版本的值（版本继续递增）。 */
    @Transactional
    public AdminViews.ConfigView rollback(String key, AdminRequests.ConfigRollback req) {
        if (req == null || req.targetVersion() == null) {
            throw new BadRequestException("targetVersion 必填");
        }
        String reason = requireReason(req.reason());
        SysConfig row = row(key);
        SysConfigHistory target = historyMapper.findByNewVersion(key, req.targetVersion());
        String targetValue;
        if (target != null) {
            targetValue = target.getNewValue();
        } else {
            // 初始版本没有"变更后"历史行，但第一次修改的历史行记着 old_value。
            SysConfigHistory first = historyMapper.findByOldVersion(key, req.targetVersion());
            if (first == null) {
                throw new NotFoundException("找不到该版本的配置记录：" + req.targetVersion());
            }
            targetValue = first.getOldValue();
            if (targetValue == null) {
                throw new NotFoundException("该版本没有可回滚的值：" + req.targetVersion());
            }
        }
        String normalized = validate(row, targetValue);
        if (normalized.equals(row.getConfigValue())) {
            return toView(row);
        }
        int affected = configMapper.updateValue(key, normalized, row.getValueVersion(), AuditActor.current());
        if (affected != 1) {
            throw new ConflictException("配置已被其他管理员修改，请刷新后重试",
                    Map.of("currentVersion", currentVersion(key)));
        }
        SysConfig updated = row(key);
        insertHistory(key, "ROLLBACK", row.getConfigValue(), normalized,
                row.getValueVersion(), updated.getValueVersion(), reason + "（回滚至 v" + req.targetVersion() + "）");
        apply(updated);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("before", row.getConfigValue());
        detail.put("after", normalized);
        detail.put("targetVersion", req.targetVersion());
        detail.put("reason", reason);
        audit.record(new AuditEvent(AuditActor.current(), "sys.config.rollback", key, detail));
        return toView(updated);
    }

    // ------------------------------------------------------------------ 应用

    /**
     * 启动时把配置应用到内存。
     *
     * <p>顺序是硬约束：**先对齐、再应用**。
     * <ol>
     *   <li>`reconcileDeploymentValues()`：把仍处于种子态（`value_version=1`）的行对齐到部署值，
     *       并写回 `default_value`；</li>
     *   <li>`refresh()`：把最终值写入内存配置对象。</li>
     * </ol>
     * 反过来的话，第一步就会把 DB 里的旧种子值（如预算 0）写进内存，之后再怎么对齐都不生效。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void applyOnStartup() {
        try {
            reconcileDeploymentValues();
            refresh();
        } catch (RuntimeException ex) {
            // 启动阶段表可能尚未迁移（如只跑单测切片）：只告警，不阻断启动。
            log.warn("配置中心启动应用失败（可能未迁移 V17）：{}", ex.getMessage());
        }
    }

    /**
     * 把"未被管理员接管"的配置行对齐到**部署配置值**（`ADR-0087`）。
     *
     * <p>解决的是这样一个陷阱：V17 种子把 `assistant.cloud.enabled=false`、两个预算 `0`
     * 写进了库，而服务层是"DB 覆盖 ENV"。于是运维用环境变量开启云端/调高预算时，
     * 改动**不会生效**，页面还显示 DB 里的 0——不是报错，是静默失效。
     *
     * <p>口径（配置来源模型）：
     * <ul>
     *   <li>`value_version = 1`：管理员从未改过 → 该键属于**部署配置**，DB 行只是它的镜像，
     *       启动时对齐（页面 `source=ENV`）；</li>
     *   <li>`value_version > 1`：管理员改过 → 该键由**配置中心**负责，部署值不再覆盖
     *       （页面 `source=DB`，并提示部署值不同）；</li>
     *   <li>密钥类（DB 口令 / JWT 密钥 / 云 API Key）**永不进表**，只从环境读，页面只显示
     *       "已配置/未配置"（`SECRET_ENV`）。</li>
     * </ul>
     * 这样既不会"配了不生效"，也不会"管理员改了却被环境变量反弹"。
     */
    void reconcileDeploymentValues() {
        for (SysConfig row : configMapper.findAll()) {
            if (row.getValueVersion() != null && row.getValueVersion() > 1) {
                continue; // 已被管理员接管：部署值不得覆盖
            }
            String deployed = deploymentValues.get(row.getConfigKey());
            if (deployed == null || deployed.equals(row.getConfigValue())) {
                continue;
            }
            int affected = configMapper.reconcileSeedValue(row.getConfigKey(), deployed, "startup");
            if (affected == 1) {
                log.info("配置按部署值初始化 key={} deployment={}（此前库内为 {}，管理员未接管）",
                        row.getConfigKey(), deployed, row.getConfigValue());
            }
        }
    }

    /**
     * 每 5 秒把发生变化的 DB 值应用到本实例。
     *
     * <p>多实例同步靠"都读同一张表"，不依赖广播；单次查询是主键级小表，成本可忽略。
     * 失败只记日志：配置读取失败不能让整个应用停摆（下一次 tick 会重试）。
     */
    @Scheduled(fixedDelay = 5_000L, initialDelay = 5_000L)
    public void refresh() {
        List<SysConfig> rows = configMapper.findAll();
        for (SysConfig row : rows) {
            Integer applied = appliedVersions.get(row.getConfigKey());
            if (applied == null || !applied.equals(row.getValueVersion())) {
                apply(row);
            }
        }
    }

    /**
     * 把一个配置值写入内存对象。
     *
     * <p>只处理已知键；未知键不猜测语义（打日志）。这保证了"表里多一行"不会产生
     * 不可解释的行为。
     */
    public void apply(SysConfig row) {
        String key = row.getConfigKey();
        String value = row.getConfigValue();
        try {
            switch (key) {
                case "assistant.routing.mode" -> assistant.getRouting().setMode(value);
                case "assistant.cloud.enabled" ->
                        assistant.getProvider().getCloud().setEnabled(Boolean.parseBoolean(value));
                case "assistant.limits.daily-cloud-budget-micros" ->
                        assistant.getLimits().setDailyCloudBudgetMicros(Long.parseLong(value));
                case "assistant.limits.monthly-cloud-budget-micros" ->
                        assistant.getLimits().setMonthlyCloudBudgetMicros(Long.parseLong(value));
                case "assistant.limits.per-user-per-minute" ->
                        assistant.getLimits().setPerUserPerMinute(Integer.parseInt(value));
                default -> {
                    log.warn("配置中心遇到未知键，未应用：{}", key);
                    return;
                }
            }
            appliedVersions.put(key, row.getValueVersion());
        } catch (RuntimeException ex) {
            log.error("配置应用失败 key={} value={} err={}", key, value, ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ 内部

    private AdminViews.ConfigView toView(SysConfig row) {
        List<String> enums = row.getEnumValues() == null || row.getEnumValues().isBlank()
                ? List.of()
                : Arrays.stream(row.getEnumValues().split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        int version = row.getValueVersion() == null ? 1 : row.getValueVersion();
        String deployed = deploymentValues.get(row.getConfigKey());
        String source = version > 1 ? "DB" : (deployed == null ? "DEFAULT" : "ENV");
        boolean differs = deployed != null && !deployed.equals(row.getConfigValue());
        return new AdminViews.ConfigView(
                row.getConfigKey(), row.getConfigGroup(), row.getLabel(), row.getDescription(),
                row.getValueType(), row.getConfigValue(), row.getDefaultValue(), enums,
                row.getMinValue(), row.getMaxValue(), version,
                row.getRestartRequired() != null && row.getRestartRequired() == 1,
                source, row.getUpdatedBy(), row.getUpdatedAt(), true,
                deployed, differs);
    }

    private SysConfig row(String key) {
        String normalized = key == null ? "" : key.trim();
        if (normalized.isEmpty()) {
            throw new BadRequestException("配置键必填");
        }
        String lower = normalized.toLowerCase(Locale.ROOT);
        for (String hint : SECRET_HINTS) {
            if (lower.contains(hint)) {
                throw new BadRequestException("密钥类配置不允许走配置中心（请使用环境变量）");
            }
        }
        SysConfig row = configMapper.findByKey(normalized);
        if (row == null) {
            throw new NotFoundException("配置项不存在：" + normalized);
        }
        return row;
    }

    private int currentVersion(String key) {
        SysConfig row = configMapper.findByKey(key);
        return row == null || row.getValueVersion() == null ? 0 : row.getValueVersion();
    }

    private String validate(SysConfig row, String raw) {
        String value = raw == null ? "" : raw.trim();
        String type = row.getValueType();
        if (type == null) {
            throw new IllegalStateException("配置类型缺失：" + row.getConfigKey());
        }
        switch (type) {
            case "BOOL" -> {
                if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
                    throw new BadRequestException("该项只能是 true / false");
                }
                return value.toLowerCase(Locale.ROOT);
            }
            case "INT" -> {
                long parsed;
                try {
                    parsed = Long.parseLong(value);
                } catch (NumberFormatException ex) {
                    throw new BadRequestException("该项必须是整数");
                }
                if (row.getMinValue() != null && parsed < row.getMinValue()) {
                    throw new BadRequestException("不得小于 " + row.getMinValue());
                }
                if (row.getMaxValue() != null && parsed > row.getMaxValue()) {
                    throw new BadRequestException("不得大于 " + row.getMaxValue());
                }
                return String.valueOf(parsed);
            }
            case "ENUM" -> {
                List<String> allowed = row.getEnumValues() == null ? List.of()
                        : Arrays.stream(row.getEnumValues().split(",")).map(String::trim).toList();
                if (!allowed.contains(value)) {
                    throw new BadRequestException("只能是：" + String.join(" / ", allowed));
                }
                return value;
            }
            case "STRING" -> {
                if (value.length() > 200) {
                    throw new BadRequestException("长度不得超过 200");
                }
                return value;
            }
            default -> throw new IllegalStateException("未知配置类型：" + type);
        }
    }

    private static String requireReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() < 2 || trimmed.length() > 200) {
            throw new BadRequestException("变更原因需为 2~200 字（运行期配置必须留痕）");
        }
        return trimmed;
    }

    private void insertHistory(String key, String action, String oldValue, String newValue,
                               Integer oldVersion, Integer newVersion, String reason) {
        SysConfigHistory history = new SysConfigHistory();
        history.setConfigKey(key);
        history.setAction(action);
        history.setOldValue(oldValue);
        history.setNewValue(newValue);
        history.setOldVersion(oldVersion);
        history.setNewVersion(newVersion);
        history.setChangedBy(AuditActor.current());
        history.setChangedAt(LocalDateTime.now());
        history.setReason(reason);
        history.setTraceId(MDC.get("traceId"));
        historyMapper.insert(history);
    }
}
