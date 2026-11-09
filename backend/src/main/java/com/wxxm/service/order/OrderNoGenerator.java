package com.wxxm.service.order;

import com.wxxm.mapper.OrderSeqMapper;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 单号发号器（`endpoints-order.md §1 ⑧`、`C-13`）。
 *
 * <p>形态：`WX` + `yyyyMMdd` + 6 位当日序号（左补零），共 16 字符（`VARCHAR(32)` 内）。
 *
 * <p>**必须与订单 INSERT 同事务**：`UPDATE branch` 已持行锁，因此"发号 → 插入订单"之间的窗口不会有
 * 第二个请求拿到同一个号。三类单号（`WX` 工单 / `WG` 报告 / `SH` 售后）**共用同一计数器**，
 * 靠前缀区分故全局唯一；**禁止** `MAX(id)+1` 猜测，也**禁止**再建第二个计数器（`C-13`）。
 *
 * <p>不解析、不排序、不复用已取消单的号。
 */
@Component
public class OrderNoGenerator {

    /** 工单号前缀。 */
    public static final String PREFIX_ORDER = "WX";
    /** 报告号前缀（`T-P212` 复用同一计数器）。 */
    public static final String PREFIX_REPORT = "WG";
    /** 售后事件号前缀（`T-P211` 复用同一计数器）。 */
    public static final String PREFIX_CASE = "SH";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT);

    private final OrderSeqMapper orderSeqMapper;

    public OrderNoGenerator(OrderSeqMapper orderSeqMapper) {
        this.orderSeqMapper = orderSeqMapper;
    }

    /**
     * 生成下一个工单号（`WX{yyyyMMdd}{6位}`）。
     *
     * @param actor 操作者（写计数器行的 `updated_by`）
     * @return 单号
     * @throws IllegalStateException 计数器读不回（数据问题，不是客户端错）
     */
    public String nextOrderNo(String actor) {
        return next(PREFIX_ORDER, actor);
    }

    /**
     * 生成下一个报告号（`WG{yyyyMMdd}{6位}`，版本级唯一，`T-P212` 用）。
     *
     * @param actor 操作者
     * @return 单号
     */
    public String nextReportNo(String actor) {
        return next(PREFIX_REPORT, actor);
    }

    /**
     * 生成下一个售后事件号（`SH{yyyyMMdd}{6位}`，`T-P211` 用）。
     *
     * @param actor 操作者
     * @return 单号
     */
    public String nextCaseNo(String actor) {
        return next(PREFIX_CASE, actor);
    }

    /**
     * 发号：全局计数 +1 后拼装。
     *
     * <p>**必须与业务 INSERT 同事务**（调用点都在 `@Transactional` 服务方法里）：
     * `order_seq` 当天的行锁一直持有到提交，"自增 → 读回 → 插入"之间不会被插队。
     * 跨日由 SQL 的 `CURDATE()` 判定，不依赖 JVM 时钟与库时钟一致以外的假设。
     */
    private String next(String prefix, String actor) {
        orderSeqMapper.bumpToday(actor);
        Integer seq = orderSeqMapper.currentSeq();
        if (seq == null) {
            throw new IllegalStateException("发号失败：读不到 order_seq 当日计数（应为同事务可见）");
        }
        return prefix + LocalDate.now().format(DATE) + String.format(Locale.ROOT, "%06d", seq);
    }
}
