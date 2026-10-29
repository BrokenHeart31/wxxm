package com.wxxm.service.order;

import com.wxxm.mapper.BranchSeqMapper;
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

    private final BranchSeqMapper branchSeqMapper;

    public OrderNoGenerator(BranchSeqMapper branchSeqMapper) {
        this.branchSeqMapper = branchSeqMapper;
    }

    /**
     * 生成下一个工单号（`WX{yyyyMMdd}{6位}`）。
     *
     * @param branchId 主体网点 id
     * @param actor    操作者（写 `branch.updated_by`）
     * @return 单号
     * @throws IllegalStateException 网点不存在（数据问题，不是客户端错）
     */
    public String nextOrderNo(Long branchId, String actor) {
        return next(PREFIX_ORDER, branchId, actor);
    }

    /**
     * 生成下一个报告号（`WG{yyyyMMdd}{6位}`，版本级唯一，`T-P212` 用）。
     *
     * @param branchId 网点 id
     * @param actor    操作者
     * @return 单号
     */
    public String nextReportNo(Long branchId, String actor) {
        return next(PREFIX_REPORT, branchId, actor);
    }

    /**
     * 生成下一个售后事件号（`SH{yyyyMMdd}{6位}`，`T-P211` 用）。
     *
     * @param branchId 网点 id
     * @param actor    操作者
     * @return 单号
     */
    public String nextCaseNo(Long branchId, String actor) {
        return next(PREFIX_CASE, branchId, actor);
    }

    private String next(String prefix, Long branchId, String actor) {
        int affected = branchSeqMapper.bumpToday(branchId, actor);
        if (affected != 1) {
            throw new IllegalStateException("网点不存在，无法发号：branchId=" + branchId);
        }
        Integer seq = branchSeqMapper.currentSeq(branchId);
        if (seq == null) {
            throw new IllegalStateException("发号失败：读不到 branch.seq_value，branchId=" + branchId);
        }
        return prefix + LocalDate.now().format(DATE) + String.format(Locale.ROOT, "%06d", seq);
    }
}
