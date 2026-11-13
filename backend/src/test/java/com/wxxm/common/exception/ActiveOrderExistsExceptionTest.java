package com.wxxm.common.exception;

import com.wxxm.common.ApiCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 「同一设备已有未结束工单」的冲突语义（`ADR-0090` / `R115`）。
 *
 * <p>这条约束真正的并发保证在数据库行锁上（`DeviceMapper#lockActiveById` 的 `FOR UPDATE`），
 * 单测覆盖不到；这里锁死的是**冲突被拒绝时的可观测形态**：
 * 码是多少、`reason` 叫什么、返回了哪些字段、**没有**返回哪些字段。
 *
 * <p>为什么值得单独测：前端按 `data.reason` 分支（不解析中文），运维按码查日志，
 * 而"不要把客户/金额带进冲突响应"是安全要求——三件事都容易在后续改动里被顺手改掉。
 */
@DisplayName("建单冲突：同一设备已有活动工单")
class ActiveOrderExistsExceptionTest {

    @Test
    @DisplayName("码是 4202（重复操作），不是 4106（版本过期）")
    void shouldUseDuplicateOperationCode() {
        ActiveOrderExistsException ex = new ActiveOrderExistsException(8200003L, "WX2026100100001", 30, "待客户确认");

        assertThat(ex.getCode())
                .as("4106 的处置是'刷新重试'，这里应当是'去处理那张已存在的单'，两者不能混")
                .isEqualTo(ApiCode.DUPLICATE_OPERATION)
                .isNotEqualTo(ApiCode.VERSION_CONFLICT);
    }

    @Test
    @DisplayName("data 带 reason 与已有工单的可识别信息")
    void shouldExposeReasonAndExistingOrder() {
        ActiveOrderExistsException ex = new ActiveOrderExistsException(8200003L, "WX2026100100001", 30, "待客户确认");

        assertThat(ex.getData()).isInstanceOf(Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) ex.getData();

        assertThat(data.get("reason")).isEqualTo(ActiveOrderExistsException.REASON);
        assertThat(data.get("orderId")).isEqualTo(8200003L);
        assertThat(data.get("orderNo")).isEqualTo("WX2026100100001");
        assertThat(data.get("statusCode")).isEqualTo(30);
        assertThat(data.get("statusLabel")).isEqualTo("待客户确认");
    }

    @Test
    @DisplayName("响应里不含客户、设备与金额（跨网点撞到冲突也不该读到别人单子的内容）")
    void shouldNotLeakSensitiveFields() {
        ActiveOrderExistsException ex = new ActiveOrderExistsException(1L, "WX1", 20, "诊断中");

        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) ex.getData();

        assertThat(data.keySet())
                .containsExactlyInAnyOrder("reason", "orderId", "orderNo", "statusCode", "statusLabel")
                .doesNotContain("customerName", "phone", "deviceSn", "amount", "paidAmount");
    }

    @Test
    @DisplayName("文案直接给出下一步：处理完或撤销后再建单")
    void shouldExplainWhatToDoNext() {
        ActiveOrderExistsException ex = new ActiveOrderExistsException(9L, "WX2026100100009", 40, "维修中");

        assertThat(ex.getMessage())
                .contains("WX2026100100009")
                .contains("维修中")
                .contains("撤销");
    }
}
