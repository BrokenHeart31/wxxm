package com.wxxm.service.admin;

import com.wxxm.config.AssistantProperties;
import com.wxxm.config.KnowledgeProperties;
import com.wxxm.config.WxxmAttachmentProperties;
import com.wxxm.mapper.AdminQueryMapper;
import com.wxxm.service.ai.AiProviderService;
import com.wxxm.vo.admin.AdminViews;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 系统概览与运行状态（`P6` 第一轮 / 4.6、六.7、六.8）。
 *
 * <p><b>绝不返回密钥</b>：模型 API Key / 数据库口令 / 存储密钥只以"是否已就绪"表达。
 * 这是硬规则——配置页一旦能回显密钥，整个系统的凭据边界就破了（一次截图就够）。
 *
 * <p><b>重启语义</b>：本轮的配置全部来自进程启动参数（环境变量 / application.yml），
 * 因此页面上每一项都标 `restartRequired=true`，并明确提示"改配置需重启，不会即时生效"。
 * 不做"看起来能改、其实没生效"的假编辑。
 */
@Service
public class AdminSystemService {

    private final AdminQueryMapper query;
    private final WxxmAttachmentProperties attachment;
    private final KnowledgeProperties knowledge;
    private final AssistantProperties assistant;
    private final AiProviderService aiProviderService;
    private final String maxFileSize;
    private final String maxRequestSize;

    public AdminSystemService(AdminQueryMapper query,
                              WxxmAttachmentProperties attachment,
                              KnowledgeProperties knowledge,
                              AssistantProperties assistant,
                              AiProviderService aiProviderService,
                              @Value("${spring.servlet.multipart.max-file-size:20MB}") String maxFileSize,
                              @Value("${spring.servlet.multipart.max-request-size:25MB}") String maxRequestSize) {
        this.query = query;
        this.attachment = attachment;
        this.knowledge = knowledge;
        this.assistant = assistant;
        this.aiProviderService = aiProviderService;
        this.maxFileSize = maxFileSize;
        this.maxRequestSize = maxRequestSize;
    }

    /** 概览：只用真实计数。 */
    public AdminViews.Overview overview() {
        int active = query.countActiveUsers();
        int disabled = query.countDisabledUsers();
        return new AdminViews.Overview(active + disabled, active, disabled,
                query.countRoles(), query.countBranches(),
                query.countAuditToday(), query.countCloudCallsToday(), query.countConversations());
    }

    /**
     * 系统管理首页（`ROUND-2` / 2.2）：三段式，每段都能点进去处理。
     *
     * <p>刻意**不出现**：CLOUD_ONLY / BUDGET_ZERO / 启动参数来源 / 迁移版本 / 文件路径。
     * 那些是运维与开发需要的信息，放在「系统配置」的运维区，不进首页。
     *
     * @param principal 当前管理员（用于"当前网点"）
     * @return 首页数据
     */
    public AdminViews.Home home(com.wxxm.security.AuthPrincipal principal) {
        Long branchId = principal == null ? null : principal.branchId();
        String branchName = branchId == null ? null : query.findBranchName(branchId);
        long todayOrders = branchId == null ? query.countOrdersToday() : query.countOrdersTodayOfBranch(branchId);
        long blocked = query.countBlockedOrders();
        AdminViews.Core core = new AdminViews.Core(query.countActiveUsers(), branchName, todayOrders, blocked);

        List<AdminViews.ManageItem> manage = new ArrayList<>();
        long warrantyPending = query.countPendingWarranty();
        if (warrantyPending > 0) {
            manage.add(new AdminViews.ManageItem("保修结论待裁决",
                    warrantyPending + " 张工单的保修结论尚未确定，技师无法提交诊断。",
                    "warning", "/orders", "去处理"));
        }
        long qcPending = query.countQcPending();
        if (qcPending > 0) {
            manage.add(new AdminViews.ManageItem("等待质检",
                    qcPending + " 张工单已维修完成，等待质检判定。", "info", "/orders", "查看工单"));
        }
        long readyToDeliver = query.countReadyToDeliver();
        if (readyToDeliver > 0) {
            manage.add(new AdminViews.ManageItem("等待交付",
                    readyToDeliver + " 张工单已通过质检，等待客户取机。", "info", "/orders", "查看工单"));
        }
        if (blocked > 0) {
            manage.add(new AdminViews.ManageItem("阻塞中的工单",
                    blocked + " 张工单存在阻塞原因，需要人工跟进。", "danger", "/orders", "去查看"));
        }
        int disabled = query.countDisabledUsers();
        if (disabled > 0) {
            manage.add(new AdminViews.ManageItem("已停用账号",
                    disabled + " 个账号处于停用状态，确认是否仍需要保留。", "neutral",
                    "/system/users", "管理员工"));
        }
        for (Map<String, Object> row : query.findRecentStaffChanges(3)) {
            manage.add(new AdminViews.ManageItem("近期人员变更",
                    describeStaffChange(row), "neutral", "/system/audit", "查看审计"));
        }

        return new AdminViews.Home(core, manage, health());
    }

    /** 把一条审计行转成用户能读的一句话（不暴露动作码细节）。 */
    private static String describeStaffChange(Map<String, Object> row) {
        String action = String.valueOf(row.get("action"));
        String target = row.get("target") == null ? "" : String.valueOf(row.get("target"));
        String who = row.get("actor") == null ? "系统" : String.valueOf(row.get("actor"));
        String what = switch (action) {
            case "sys.user.create" -> "新建账号";
            case "sys.user.update" -> "修改账号资料";
            case "sys.user.status" -> "启用/停用账号";
            case "sys.user.roles" -> "调整角色";
            case "sys.user.reset-password" -> "重置口令";
            default -> action.startsWith("sys.role.assign") ? "调整角色授权" : "账号变更";
        };
        String when = row.get("occurred_at") == null ? "" : String.valueOf(row.get("occurred_at"));
        String time = when.length() >= 16 ? when.substring(5, 16).replace('T', ' ') : when;
        return who + " " + what + (target.isBlank() ? "" : "：" + target) + (time.isBlank() ? "" : "（" + time + "）");
    }

    /** 系统健康：五项，状态来自真实探测（AI 两项复用助手切换用的同一份探测结果）。 */
    private List<AdminViews.HealthItem> health() {
        List<AdminViews.HealthItem> items = new ArrayList<>();
        boolean dbOk = true;
        String dbDetail = "连接正常";
        try {
            query.currentSchema();
        } catch (RuntimeException ex) {
            dbOk = false;
            dbDetail = "数据库连接异常";
        }
        items.add(new AdminViews.HealthItem("db", "数据库", dbOk ? "ONLINE" : "OFFLINE",
                dbOk ? "在线" : "异常", dbDetail, "/system/config"));

        boolean writable = storageWritable();
        items.add(new AdminViews.HealthItem("storage", "文件存储",
                writable ? "ONLINE" : "OFFLINE", writable ? "在线" : "异常",
                writable ? "附件目录可写" : "附件目录不可写，上传会失败", "/system/config"));

        for (var option : aiProviderService.switchView().options()) {
            String key = option.cloud() ? "ai-cloud" : "ai-local";
            String label = option.cloud() ? "云端 AI" : "本地 AI";
            String detail = option.selectable()
                    ? (option.model() == null ? option.statusLabel() : option.model())
                    : (option.detail() == null ? option.statusLabel() : option.detail());
            items.add(new AdminViews.HealthItem(key, label, option.status(), option.statusLabel(),
                    detail, "/system/config"));
        }

        boolean kbReady = knowledge.getEmbedding().getProvider() != null
                && !knowledge.getEmbedding().getProvider().isBlank();
        items.add(new AdminViews.HealthItem("kb", "知识库检索", kbReady ? "ONLINE" : "UNCONFIGURED",
                kbReady ? "在线" : "未配置",
                kbReady ? "向量模型 " + knowledge.getEmbedding().getProvider() : "尚未配置向量模型",
                "/knowledge"));
        return items;
    }

    private boolean storageWritable() {
        try {
            Path path = Path.of(attachment.getRoot());
            return Files.exists(path) && Files.isWritable(path);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /** 运行状态 + 配置项 + 风险提示。 */
    public AdminViews.SystemView system() {
        AdminViews.Runtime runtime = runtime();
        List<AdminViews.ConfigItem> config = config(runtime);
        List<String> notices = new ArrayList<>();
        if (!runtime.cloudConfigured()) {
            notices.add("云端生成通道未配置凭据：当前只能使用本地模型，CLOUD_ONLY 请求会被拒绝。");
        }
        if (runtime.cloudConfigured() && !runtime.cloudEnabled()) {
            notices.add("云端凭据已配置，但管理员授权开关关闭：任何路由模式都不会访问云端。");
        }
        if ("fake".equalsIgnoreCase(runtime.scanProvider())) {
            notices.add("附件扫描使用 Fake 实现（仅开发/测试）：生产部署必须切换为真实 ClamAV。");
        }
        if (assistant.getLimits().getDailyCloudBudgetMicros() == 0
                || assistant.getLimits().getMonthlyCloudBudgetMicros() == 0) {
            notices.add("云端日/月预算限额为 0：云端调用会被预算闸门拒绝（BUDGET_ZERO）。");
        }
        notices.add("本页配置均来自进程启动参数；修改后需重启服务才会生效，页面不会即时改变运行状态。");
        return new AdminViews.SystemView(runtime, config, notices);
    }

    private AdminViews.Runtime runtime() {
        String root = attachment.getRoot();
        boolean writable = false;
        try {
            Path path = Path.of(root);
            writable = Files.exists(path) && Files.isWritable(path);
        } catch (RuntimeException ignored) {
            writable = false;
        }
        AssistantProperties.Cloud cloud = assistant.getProvider().getCloud();
        boolean configured = notBlank(cloud.getBaseUrl()) && notBlank(cloud.getApiKey()) && notBlank(cloud.getModel());
        return new AdminViews.Runtime(
                query.currentSchema(),
                query.currentDbUser(),
                query.schemaVersion(),
                attachment.getStorage().getProvider(),
                root,
                writable,
                attachment.getScan().getProvider(),
                knowledge.getEmbedding().getProvider(),
                knowledge.getEmbedding().getOllama().getModel(),
                knowledge.getEmbedding().getOllama().getDimension(),
                assistant.getProvider().getChat(),
                assistant.getProvider().getOllama().getModel(),
                configured,
                cloud.isEnabled(),
                assistant.getRouting().getMode(),
                assistant.getRouting().isAllowCloudFallback());
    }

    private List<AdminViews.ConfigItem> config(AdminViews.Runtime runtime) {
        List<AdminViews.ConfigItem> items = new ArrayList<>();
        items.add(new AdminViews.ConfigItem("db.schema", "数据库 schema", runtime.dbSchema(),
                "INFO", false, false, "应用连接的目标库"));
        items.add(new AdminViews.ConfigItem("db.user", "数据库账号", runtime.dbUser(),
                "INFO", false, false, "最小权限运行账号（无 DDL）"));
        items.add(new AdminViews.ConfigItem("db.version", "迁移版本", "V" + runtime.schemaVersion(),
                "INFO", false, false, "Flyway 已成功执行的最大版本"));
        items.add(new AdminViews.ConfigItem("storage.provider", "附件存储", runtime.storageProvider(),
                "READY", false, false, "当前只支持 local"));
        items.add(new AdminViews.ConfigItem("storage.root", "附件根目录", runtime.storageRoot(),
                runtime.storageWritable() ? "READY" : "WARNING", false, false,
                runtime.storageWritable() ? "目录可写" : "目录不存在或不可写"));
        items.add(new AdminViews.ConfigItem("scan.provider", "附件扫描引擎", runtime.scanProvider(),
                "fake".equalsIgnoreCase(runtime.scanProvider()) ? "WARNING" : "READY", false, false,
                "fake 仅限开发/测试"));
        items.add(new AdminViews.ConfigItem("kb.embedding", "知识库向量模型",
                runtime.embeddingProvider() + " / " + runtime.embeddingModel() + " (" + runtime.embeddingDimension() + "d)",
                "READY", false, false, "换模型需全量重建索引"));
        items.add(new AdminViews.ConfigItem("chat.local", "本地生成模型",
                runtime.chatProvider() + " / " + runtime.chatModel(),
                "READY", false, false, "CPU 推理，单次可能 30~190 秒"));
        items.add(new AdminViews.ConfigItem("chat.cloud", "云端通道凭据",
                runtime.cloudConfigured() ? "已配置" : "未配置",
                runtime.cloudConfigured() ? "READY" : "MISSING", true, true,
                "只显示是否就绪，永不回显 Key"));
        items.add(new AdminViews.ConfigItem("chat.cloud.enabled", "云端管理员授权",
                runtime.cloudEnabled() ? "已开启" : "已关闭",
                runtime.cloudEnabled() ? "READY" : "INFO", false, true,
                "关闭时任何模式都不访问云端"));
        items.add(new AdminViews.ConfigItem("routing.mode", "默认路由模式", runtime.routingMode(),
                "INFO", false, true, "LOCAL_ONLY / CLOUD_ONLY / AUTO"));
        items.add(new AdminViews.ConfigItem("routing.fallback", "云端降级",
                runtime.allowCloudFallback() ? "允许" : "不允许", "INFO", false, true,
                "允许 = 本地失败后可降级云端（前提是六闸全过）"));
        items.add(new AdminViews.ConfigItem("limits.daily_budget", "云端日预算（micros）",
                String.valueOf(assistant.getLimits().getDailyCloudBudgetMicros()), "INFO", false, true,
                "0 = 拒绝一切云端花费；负数 = 不限额"));
        items.add(new AdminViews.ConfigItem("limits.monthly_budget", "云端月预算（micros）",
                String.valueOf(assistant.getLimits().getMonthlyCloudBudgetMicros()), "INFO", false, true, "同上"));
        items.add(new AdminViews.ConfigItem("limits.rate", "单用户每分钟请求上限",
                String.valueOf(assistant.getLimits().getPerUserPerMinute()), "INFO", false, true,
                "进程内限流；多实例时按实例生效"));
        items.add(new AdminViews.ConfigItem("limits.input_chars", "单次输入字符上限",
                String.valueOf(assistant.getLimits().getMaxInputChars()), "INFO", false, true, "上下文预算法定上限"));
        items.add(new AdminViews.ConfigItem("upload.max_file", "单文件上传上限", maxFileSize,
                "INFO", false, true, "Servlet 层限制"));
        items.add(new AdminViews.ConfigItem("upload.max_request", "单请求上传上限", maxRequestSize,
                "INFO", false, true, "多文件合计限制"));
        return items;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
