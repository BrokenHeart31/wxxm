package com.wxxm.service.assistant;

import com.wxxm.common.exception.AssistantBudgetExceededException;
import com.wxxm.config.AssistantProperties;
import com.wxxm.mapper.AssistantBudgetAccountMapper;
import com.wxxm.mapper.AssistantBudgetReservationMapper;
import com.wxxm.mapper.AssistantBudgetReservationMapper.BudgetReservationRow;
import com.wxxm.mapper.ModelCallLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 云端预算闸门（`T-P502` / `ADR-0074`；**P5 四轮改为原子预留**，`ADR-0078`）。
 *
 * <p><b>解决的问题</b>：旧实现是"SUM 已花费 → 判定 → 出站 → 事后写日志"。
 * N 个并发请求都读到同一份余额，于是全部通过——审测实测限额 26970、已用 21970 时，
 * 5 个并发请求全部外发，花费达限额 163%。
 *
 * <p><b>现在的口径</b>（三段式，全部靠 MySQL 行锁串行化，跨线程/跨实例同时有效）：
 * <pre>
 *   ① reserve：开事务 → 锁日账本行 → 锁月账本行 → 读 used+reserved → 判定 → reserved += 预估上限 → 提交
 *   ② 出站：只有 ① 成功才允许 HTTP
 *   ③ settle / release：按真实 usage 结算，或未产生费用时全额释放（`WHERE status=1` 幂等）
 * </pre>
 *
 * <p><b>三条纪律</b>：
 * <ol>
 *   <li>限额 `0` = **不允许云端花费**（默认值，安全）；负数 = 不限额；</li>
 *   <li>查询/加锁失败 **fail-closed**，不允许"查不到就当没花钱"；</li>
 *   <li>预留过期可回收（懒清扫），避免进程崩溃后额度被永久占死。</li>
 * </ol>
 */
@Component
public class CloudBudgetService {

    private static final Logger log = LoggerFactory.getLogger(CloudBudgetService.class);

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");
    /** 账本键前缀（同库可能还有别的预算域，加前缀避免撞键）。 */
    private static final String KEY_PREFIX = "CLOUD:";

    private final ModelCallLogMapper callLogMapper;
    private final AssistantBudgetAccountMapper accountMapper;
    private final AssistantBudgetReservationMapper reservationMapper;
    private final AssistantProperties properties;
    private final AssistantProperties.Limits limits;

    public CloudBudgetService(ModelCallLogMapper callLogMapper,
                              AssistantBudgetAccountMapper accountMapper,
                              AssistantBudgetReservationMapper reservationMapper,
                              AssistantProperties properties) {
        this.callLogMapper = callLogMapper;
        this.accountMapper = accountMapper;
        this.reservationMapper = reservationMapper;
        this.properties = properties;
        this.limits = properties.getLimits();
    }

    /**
     * 当前预算状态（**只用于展示与快速失败**，不是并发安全点）。
     *
     * <p>真正的额度控制是 {@link #reserve}：即使这里显示"还有余额"，
     * 并发下也可能在预留时被拒——这是正确行为（以预留结果为准）。
     *
     * @return 状态快照（含在途预留）
     */
    public Status status() {
        long dailyLimit = limits.getDailyCloudBudgetMicros();
        long monthlyLimit = limits.getMonthlyCloudBudgetMicros();
        long dailyUsed;
        long monthlyUsed;
        long dailyReserved;
        long monthlyReserved;
        try {
            LocalDate today = LocalDate.now();
            AssistantBudgetAccountMapper.BudgetAccountRow day = accountMapper.find(dayKey(today));
            AssistantBudgetAccountMapper.BudgetAccountRow month = accountMapper.find(monthKey(today));
            // 账本存在就以账本为准（期初已并入）；不存在则回落到日志汇总（首次部署当天）
            dailyUsed = day != null ? day.usedMicros
                    : callLogMapper.sumEstimatedCostSince(today.atStartOfDay());
            monthlyUsed = month != null ? month.usedMicros
                    : callLogMapper.sumEstimatedCostSince(today.withDayOfMonth(1).atStartOfDay());
            dailyReserved = day == null ? 0 : day.reservedMicros;
            monthlyReserved = month == null ? 0 : month.reservedMicros;
        } catch (RuntimeException ex) {
            // fail-closed：查不到用量就不允许新的云端花费（不能把 DB 故障当成"没花钱"）
            log.error("云端预算用量查询失败，按不允许处理（fail-closed）", ex);
            return new Status(false, "BUDGET_UNAVAILABLE", 0L, dailyLimit, 0L, monthlyLimit, 0L, 0L);
        }
        if (dailyLimit == 0 || monthlyLimit == 0) {
            return new Status(false, "BUDGET_ZERO", dailyUsed, dailyLimit, monthlyUsed, monthlyLimit,
                    dailyReserved, monthlyReserved);
        }
        if (dailyLimit > 0 && dailyUsed + dailyReserved >= dailyLimit) {
            return new Status(false, "DAILY_BUDGET_EXCEEDED", dailyUsed, dailyLimit, monthlyUsed, monthlyLimit,
                    dailyReserved, monthlyReserved);
        }
        if (monthlyLimit > 0 && monthlyUsed + monthlyReserved >= monthlyLimit) {
            return new Status(false, "MONTHLY_BUDGET_EXCEEDED", dailyUsed, dailyLimit, monthlyUsed, monthlyLimit,
                    dailyReserved, monthlyReserved);
        }
        return new Status(true, "OK", dailyUsed, dailyLimit, monthlyUsed, monthlyLimit,
                dailyReserved, monthlyReserved);
    }

    /**
     * 原子预留一次云端调用的额度。
     *
     * <p>`SELECT ... FOR UPDATE` 锁住日/月账本行（固定先日后月，避免死锁），
     * 在持锁期间完成"读余额 → 判定 → 占额度 → 写预留行"，提交后才返回。
     *
     * @param estimateMicros 保守预估上限（micros）
     * @param requestId      业务请求标识
     * @param attemptNo      本次请求内第几次真实调用
     * @param provider       Provider 标识
     * @param model          模型标识
     * @return 预留凭据（结算/释放时使用）
     * @throws AssistantBudgetExceededException 额度不足（必须在出站前拒绝）
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Reservation reserve(long estimateMicros, String requestId, int attemptNo,
                               String provider, String model) {
        long dailyLimit = limits.getDailyCloudBudgetMicros();
        long monthlyLimit = limits.getMonthlyCloudBudgetMicros();
        if (dailyLimit == 0 || monthlyLimit == 0) {
            throw new AssistantBudgetExceededException("云端预算未配置（策略为 0，禁止云端花费）", "BUDGET_ZERO");
        }
        sweepExpired();

        LocalDate today = LocalDate.now();
        String dayKey = dayKey(today);
        String monthKey = monthKey(today);
        // 固定加锁顺序（day → month），避免两个事务交叉持锁死锁。
        // 首次创建时把该周期的历史花费并入账本（V15 上线当天不会低估预算）。
        AssistantBudgetAccountMapper.BudgetAccountRow day =
                lockOrCreate(dayKey, callLogMapper.sumEstimatedCostSince(today.atStartOfDay()));
        AssistantBudgetAccountMapper.BudgetAccountRow month =
                lockOrCreate(monthKey, callLogMapper.sumEstimatedCostSince(today.withDayOfMonth(1).atStartOfDay()));

        long dayCommitted = day == null ? 0 : day.usedMicros + day.reservedMicros;
        long monthCommitted = month == null ? 0 : month.usedMicros + month.reservedMicros;
        if (dailyLimit > 0 && dayCommitted + estimateMicros > dailyLimit) {
            throw new AssistantBudgetExceededException(
                    "云端每日预算不足（已用 " + dayCommitted + " + 本次预留 " + estimateMicros
                            + " > 限额 " + dailyLimit + "），已拒绝本次请求", "DAILY_BUDGET_EXCEEDED");
        }
        if (monthlyLimit > 0 && monthCommitted + estimateMicros > monthlyLimit) {
            throw new AssistantBudgetExceededException(
                    "云端每月预算不足（已用 " + monthCommitted + " + 本次预留 " + estimateMicros
                            + " > 限额 " + monthlyLimit + "），已拒绝本次请求", "MONTHLY_BUDGET_EXCEEDED");
        }

        accountMapper.addReserved(dayKey, estimateMicros);
        accountMapper.addReserved(monthKey, estimateMicros);

        AssistantProperties.Price price = properties.getProvider().getCloud().getPrice();
        BudgetReservationRow row = new BudgetReservationRow();
        row.reservationNo = UUID.randomUUID().toString();
        row.requestId = requestId;
        row.attemptNo = Math.max(1, attemptNo);
        row.provider = provider;
        row.model = model;
        row.dayKey = dayKey;
        row.monthKey = monthKey;
        row.reservedMicros = estimateMicros;
        row.priceVersion = price.getVersion();
        row.currency = price.getCurrency();
        row.expiresAt = LocalDateTime.now().plusSeconds(Math.max(30,
                properties.getLimits().getBudgetReservationTtlSeconds()));
        reservationMapper.insert(row);
        log.debug("预算预留 no={} requestId={} attempt={} amount={} dayCommitted={} monthCommitted={}",
                row.reservationNo, requestId, row.attemptNo, estimateMicros, dayCommitted, monthCommitted);
        return new Reservation(row.id, row.reservationNo, estimateMicros, dayKey, monthKey);
    }

    /**
     * 结算：把预留转为实际花费（`WHERE status = 1`，幂等）。
     *
     * @param reservation  预留凭据
     * @param actualMicros 实际（或估算）花费
     * @param estimated    是否为估算值
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void settle(Reservation reservation, long actualMicros, boolean estimated) {
        if (reservation == null) {
            return;
        }
        long actual = Math.max(0, actualMicros);
        if (reservationMapper.markSettled(reservation.id(), actual, estimated) != 1) {
            return; // 已被结算或释放：幂等返回
        }
        // 多占的部分退回；实际超过预留的部分照实计入（宁可账面多一点，也不能少记费用）
        accountMapper.settle(reservation.dayKey(), reservation.reservedMicros(), actual);
        accountMapper.settle(reservation.monthKey(), reservation.reservedMicros(), actual);
    }

    /**
     * 释放：调用没有产生费用（出站前失败 / 明确 4xx 拒绝）。
     *
     * <p>**注意**：网络超时等"结果不确定"的情况不得调用本方法——那可能已经被计费。
     * 应调用 {@link #settle} 按保守值计入，或让它自然过期（由 {@link #sweepExpired} 回收）。
     *
     * @param reservation 预留凭据
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void release(Reservation reservation) {
        if (reservation == null) {
            return;
        }
        if (reservationMapper.markReleased(reservation.id()) != 1) {
            return;
        }
        accountMapper.release(reservation.dayKey(), reservation.reservedMicros());
        accountMapper.release(reservation.monthKey(), reservation.reservedMicros());
    }


    /**
     * 锁定账本行；不存在则创建后重新锁定。
     *
     * <p>只保留一条加锁路径：`SELECT ... FOR UPDATE` → 没有 → `INSERT`（撞键说明别人刚建，
     * 再锁一次即可）。**不要**在同一事务里先 `INSERT IGNORE` 再 `FOR UPDATE`，
     * 那样并发下会形成插入意向锁与记录锁的交叉等待（实测会死锁并被映射成 409）。
     */
    private AssistantBudgetAccountMapper.BudgetAccountRow lockOrCreate(String key, long initialUsed) {
        AssistantBudgetAccountMapper.BudgetAccountRow row = accountMapper.lock(key);
        if (row != null) {
            return row;
        }
        try {
            accountMapper.insertRow(key, initialUsed);
        } catch (org.springframework.dao.DuplicateKeyException ignored) {
            // 并发下别人先创建：直接重读（下面的 lock 会拿到对方的行）
        }
        return accountMapper.lock(key);
    }

    /**
     * 回收过期预留（懒清扫，不依赖定时任务）。
     *
     * <p>进程崩溃/线程被杀时预留会悬空；超过 TTL 后由下一次预留把它退回。
     * 只回收 `status=1 且 expires_at < now` 的行，正常在途调用不受影响。
     *
     * @return 回收条数
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int sweepExpired() {
        int released = 0;
        for (BudgetReservationRow row : reservationMapper.findExpired()) {
            if (reservationMapper.markReleased(row.id) == 1) {
                accountMapper.release(row.dayKey, row.reservedMicros);
                accountMapper.release(row.monthKey, row.reservedMicros);
                released++;
                log.warn("回收过期预算预留 no={} amount={}（进程中断或结算缺失）",
                        row.reservationNo, row.reservedMicros);
            }
        }
        return released;
    }

    /**
     * 预留凭据。
     *
     * @param id             预留行 id
     * @param reservationNo  预留编号
     * @param reservedMicros 预留金额
     * @param dayKey         日账本键
     * @param monthKey       月账本键
     */
    public record Reservation(long id, String reservationNo, long reservedMicros,
                              String dayKey, String monthKey) {
    }

    /**
     * 预算状态快照。
     *
     * @param allowed         是否允许新的云端调用（**仅参考**，以 reserve 结果为准）
     * @param reason          原因闭集（OK / BUDGET_ZERO / DAILY_BUDGET_EXCEEDED /
     *                        MONTHLY_BUDGET_EXCEEDED / BUDGET_UNAVAILABLE）
     * @param dailyUsed       今日已结算
     * @param dailyLimit      日限额
     * @param monthlyUsed     本月已结算
     * @param monthlyLimit    月限额
     * @param dailyReserved   日在途预留
     * @param monthlyReserved 月在途预留
     */
    public record Status(boolean allowed, String reason, long dailyUsed, long dailyLimit,
                         long monthlyUsed, long monthlyLimit, long dailyReserved, long monthlyReserved) {

        /** 给用户看的简述（不含金额以外的东西）。 */
        public String describe() {
            return switch (reason) {
                case "OK" -> "预算正常";
                case "BUDGET_ZERO" -> "云端预算未配置（策略为 0，禁止云端花费）";
                case "DAILY_BUDGET_EXCEEDED" -> "云端每日预算已用尽";
                case "MONTHLY_BUDGET_EXCEEDED" -> "云端每月预算已用尽";
                default -> "云端预算状态不可用";
            };
        }
    }

    private static String dayKey(LocalDate date) {
        return KEY_PREFIX + "D:" + DAY.format(date);
    }

    private static String monthKey(LocalDate date) {
        return KEY_PREFIX + "M:" + MONTH.format(date);
    }
}
