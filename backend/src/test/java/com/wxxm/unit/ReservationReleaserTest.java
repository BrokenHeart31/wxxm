package com.wxxm.unit;

import com.wxxm.common.exception.BizKeyConflictException;
import com.wxxm.common.exception.ConcurrentInsertConflictException;
import com.wxxm.entity.PartStock;
import com.wxxm.mapper.PartLedgerMapper;
import com.wxxm.mapper.PartStockMapper;
import com.wxxm.service.order.ReservationReleaser;
import com.wxxm.vo.OutstandingPartRow;
import com.wxxm.vo.PartTxnKeyRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * `uk_pst_biz_key` 冲突的**四分类语义**单测（审计 `A-07`；契约 `api-spec §3.2`）。
 *
 * <p>为什么用 mock 而不是集成测试：这四条分支里，"同键同参"要求库内已有一条与本次意图**完全一致**的
 * 释放流水、同时台账仍显示未结预留——真实数据流里几乎不可能自然出现（一次 `releaseAll` 会把预留清零），
 * 靠造数据只能得到"看起来通过"的假绿。用桩把 `findTxnByBizKey` / `insertReleaseTxn` 精确摆到
 * 每个分支的入口，才能**一次只验证一个判据**。
 *
 * <p>四条语义（对应把 `1062` 三分之后的行为）：
 * <ol>
 *   <li>同键同参 → **幂等跳过**：不重复扣预留、不写第二条流水；</li>
 *   <li>同键异参 → `BizKeyConflictException`（HTTP `422` + `4202` + `BIZ_KEY_CONFLICT`，不可重试）；</li>
 *   <li>并发撞键且参数一致 → `ConcurrentInsertConflictException`（`409` + `4202`，可重试）；</li>
 *   <li>并发撞键但参数不一致 → `BizKeyConflictException`（仍是 422，不是 500）。</li>
 * </ol>
 */
class ReservationReleaserTest {

    private static final long ORDER_ID = 100L;
    private static final long PART_ID = 1L;
    private static final long BRANCH_ID = 1L;
    private static final String REQUEST_ID = "req-pbc-000001";
    private static final String BIZ_KEY = ORDER_ID + ":" + PART_ID + ":3:" + REQUEST_ID;

    private PartLedgerMapper ledger;
    private PartStockMapper stockMapper;
    private ReservationReleaser releaser;

    @BeforeEach
    void setUp() {
        ledger = mock(PartLedgerMapper.class);
        stockMapper = mock(PartStockMapper.class);
        releaser = new ReservationReleaser(ledger, stockMapper);

        OutstandingPartRow outstanding = new OutstandingPartRow();
        outstanding.partId = PART_ID;
        outstanding.outstanding = new BigDecimal("2.00");
        when(ledger.findOutstanding(ORDER_ID)).thenReturn(List.of(outstanding));
    }

    private static PartTxnKeyRow existing(int reasonCode, String qty) {
        PartTxnKeyRow row = new PartTxnKeyRow();
        row.id = 9001L;
        row.partId = PART_ID;
        row.branchId = BRANCH_ID;
        row.orderId = ORDER_ID;
        row.txnType = 3;
        row.qty = new BigDecimal(qty);
        row.reasonCode = reasonCode;
        return row;
    }

    private static PartStock stock() {
        PartStock s = new PartStock();
        s.setPartId(PART_ID);
        s.setBranchId(BRANCH_ID);
        s.setQtyOnHand(new BigDecimal("10.00"));
        s.setQtyReserved(new BigDecimal("2.00"));
        return s;
    }

    @Test
    @DisplayName("同键同参：幂等跳过——不扣预留、不写第二条流水、返回空列表")
    void shouldSkipWhenSameBizKeyAndSameParams() {
        when(ledger.findTxnByBizKey(BIZ_KEY)).thenReturn(existing(1, "2.00"));

        List<Long> released = releaser.releaseAll(ORDER_ID, BRANCH_ID, 1, REQUEST_ID);

        assertThat(released).isEmpty();
        verify(ledger, never()).releaseStock(anyLong(), anyLong(), any(), any());
        verify(ledger, never()).insertReleaseTxn(any());
    }

    @Test
    @DisplayName("同键异参（原因码不同）：BizKeyConflictException，且在任何扣减之前就失败")
    void shouldRejectWhenSameBizKeyWithDifferentReason() {
        when(ledger.findTxnByBizKey(BIZ_KEY)).thenReturn(existing(2, "2.00"));

        assertThatThrownBy(() -> releaser.releaseAll(ORDER_ID, BRANCH_ID, 1, REQUEST_ID))
                .isInstanceOf(BizKeyConflictException.class)
                .hasMessageContaining(BIZ_KEY);

        verify(ledger, never()).releaseStock(anyLong(), anyLong(), any(), any());
    }

    @Test
    @DisplayName("同键异参（数量不同）：BizKeyConflictException（数量按 compareTo 比较，不是 toString）")
    void shouldRejectWhenSameBizKeyWithDifferentQty() {
        when(ledger.findTxnByBizKey(BIZ_KEY)).thenReturn(existing(1, "1.50"));

        assertThatThrownBy(() -> releaser.releaseAll(ORDER_ID, BRANCH_ID, 1, REQUEST_ID))
                .isInstanceOf(BizKeyConflictException.class);
    }

    @Test
    @DisplayName("并发撞键且参数一致 -> 409/4202（ConcurrentInsertConflictException，可重试）")
    void shouldMapConcurrentDuplicateToConcurrentInsertConflict() {
        // 快照读（预检）看不到并发行；插入撞 1062 后用**当前读**回读，才拿到同参行
        when(ledger.findTxnByBizKey(BIZ_KEY)).thenReturn(null);
        when(ledger.findTxnByBizKeyForUpdate(BIZ_KEY)).thenReturn(existing(1, "2.00"));
        when(stockMapper.findByPartAndBranchForUpdate(PART_ID, BRANCH_ID)).thenReturn(stock());
        when(ledger.releaseStock(eq(PART_ID), eq(BRANCH_ID), any(), any())).thenReturn(1);
        when(ledger.insertReleaseTxn(any())).thenThrow(new DataIntegrityViolationException("uk_pst_biz_key"));

        assertThatThrownBy(() -> releaser.releaseAll(ORDER_ID, BRANCH_ID, 1, REQUEST_ID))
                .isInstanceOf(ConcurrentInsertConflictException.class)
                .hasMessageContaining("并发");
    }

    @Test
    @DisplayName("并发撞键但参数不一致 -> 仍为 422（BizKeyConflictException），不落 500")
    void shouldMapConcurrentMismatchToBizKeyConflict() {
        when(ledger.findTxnByBizKey(BIZ_KEY)).thenReturn(null);
        when(ledger.findTxnByBizKeyForUpdate(BIZ_KEY)).thenReturn(existing(2, "2.00"));
        when(stockMapper.findByPartAndBranchForUpdate(PART_ID, BRANCH_ID)).thenReturn(stock());
        when(ledger.releaseStock(eq(PART_ID), eq(BRANCH_ID), any(), any())).thenReturn(1);
        when(ledger.insertReleaseTxn(any())).thenThrow(new DataIntegrityViolationException("uk_pst_biz_key"));

        assertThatThrownBy(() -> releaser.releaseAll(ORDER_ID, BRANCH_ID, 1, REQUEST_ID))
                .isInstanceOf(BizKeyConflictException.class);
    }

    @Test
    @DisplayName("并发回读遇死锁（MySQL 1213）-> 仍映射 409/4202，不落 500")
    void shouldMapDeadlockDuringRereadToConcurrentInsertConflict() {
        when(ledger.findTxnByBizKey(BIZ_KEY)).thenReturn(null);
        when(stockMapper.findByPartAndBranchForUpdate(PART_ID, BRANCH_ID)).thenReturn(stock());
        when(ledger.releaseStock(eq(PART_ID), eq(BRANCH_ID), any(), any())).thenReturn(1);
        when(ledger.insertReleaseTxn(any())).thenThrow(new DataIntegrityViolationException("uk_pst_biz_key"));
        // 1062 的失败 INSERT 留下共享锁；FOR UPDATE 求排他锁时与并发方互等 → 1213
        when(ledger.findTxnByBizKeyForUpdate(BIZ_KEY)).thenThrow(
                new org.springframework.dao.DeadlockLoserDataAccessException("Deadlock found", new RuntimeException()));

        assertThatThrownBy(() -> releaser.releaseAll(ORDER_ID, BRANCH_ID, 1, REQUEST_ID))
                .isInstanceOf(ConcurrentInsertConflictException.class)
                .hasMessageContaining("锁冲突");
    }

    @Test
    @DisplayName("正常路径：无既有流水时扣减预留并写 1 条 RELEASE 流水")
    void shouldReleaseOnceWhenNoExistingTxn() {
        when(ledger.findTxnByBizKey(BIZ_KEY)).thenReturn(null);
        when(stockMapper.findByPartAndBranchForUpdate(PART_ID, BRANCH_ID)).thenReturn(stock());
        when(ledger.releaseStock(eq(PART_ID), eq(BRANCH_ID), any(), any())).thenReturn(1);

        List<Long> released = releaser.releaseAll(ORDER_ID, BRANCH_ID, 1, REQUEST_ID);

        assertThat(released).containsExactly(PART_ID);
        verify(ledger).insertReleaseTxn(any());
    }

    @Test
    @DisplayName("条件更新 0 行（预留不足）-> 4201，不写流水")
    void shouldFailLoudWhenReservedInsufficient() {
        when(ledger.findTxnByBizKey(BIZ_KEY)).thenReturn(null);
        when(stockMapper.findByPartAndBranchForUpdate(PART_ID, BRANCH_ID)).thenReturn(stock());
        when(ledger.releaseStock(eq(PART_ID), eq(BRANCH_ID), any(), any())).thenReturn(0);

        assertThatThrownBy(() -> releaser.releaseAll(ORDER_ID, BRANCH_ID, 1, REQUEST_ID))
                .isInstanceOf(com.wxxm.common.exception.BusinessException.class)
                .hasMessageContaining("预留量不足");
        verify(ledger, never()).insertReleaseTxn(any());
    }
    @Test
    @DisplayName("有未结预留但无库存余额行：fail-loud 且无库存变动")
    void shouldFailLoudWhenStockRowMissing() {
        when(ledger.findTxnByBizKey(BIZ_KEY)).thenReturn(null);
        when(stockMapper.findByPartAndBranchForUpdate(PART_ID, BRANCH_ID)).thenReturn(null);
        assertThatThrownBy(() -> releaser.releaseAll(ORDER_ID, BRANCH_ID, 1, REQUEST_ID))
                .isInstanceOf(com.wxxm.common.exception.BusinessException.class)
                .hasMessageContaining("缺少库存余额行");
        verify(ledger, never()).releaseStock(anyLong(), anyLong(), any(), any());
        verify(ledger, never()).insertReleaseTxn(any());
    }

}
