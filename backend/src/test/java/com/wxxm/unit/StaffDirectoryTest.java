package com.wxxm.unit;

import com.wxxm.service.staff.StaffDirectory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 审计主体显示名解析（`T-P315` / `ADR-0065`）。
 *
 * <p>钉住三件事：
 * ① 只有 `STAFF:{id}` 才会去查库（客户/系统/未知不得误判）；
 * ② 一批 id **只发一条 SQL**（不是 N+1）；
 * ③ 落库原值永不被姓名替换（本类不写任何表）。
 */
class StaffDirectoryTest {

    @Test
    @DisplayName("只认 STAFF:{id}，其余形态一律返回 null")
    void shouldParseOnlyStaffPrefix() {
        assertThat(StaffDirectory.parseStaffId("STAFF:2")).isEqualTo(2L);
        assertThat(StaffDirectory.parseStaffId("STAFF:100")).isEqualTo(100L);
        assertThat(StaffDirectory.parseStaffId(" STAFF:7 ")).isEqualTo(7L);

        assertThat(StaffDirectory.parseStaffId(null)).isNull();
        assertThat(StaffDirectory.parseStaffId("")).isNull();
        assertThat(StaffDirectory.parseStaffId("CUSTOMER:12")).isNull();
        assertThat(StaffDirectory.parseStaffId("system")).isNull();
        assertThat(StaffDirectory.parseStaffId("SERVICE")).isNull();
        assertThat(StaffDirectory.parseStaffId("STAFF:abc")).isNull();
        assertThat(StaffDirectory.parseStaffId("STAFF:")).isNull();
        // 形近但非法的前缀不得被当成员工
        assertThat(StaffDirectory.parseStaffId("STAFFX:1")).isNull();
    }

    @Test
    @DisplayName("没有任何 STAFF 主体时不查库（避免无意义 SQL）")
    void shouldNotQueryWhenNoStaffActor() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        StaffDirectory directory = new StaffDirectory(jdbc);

        assertThat(directory.resolveByActors(List.of("CUSTOMER:12", "system", "SERVICE"))).isEmpty();
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("空 id 集合直接返回，不发 SQL")
    void shouldNotQueryOnEmptyIds() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        StaffDirectory directory = new StaffDirectory(jdbc);

        assertThat(directory.byIds(List.of())).isEmpty();
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("一页多条记录只发一条 IN 查询（不是 N+1）")
    void shouldIssueExactlyOneQueryPerBatch() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        StaffDirectory directory = new StaffDirectory(jdbc);

        // 5 条审计记录里出现 3 个不同员工 + 1 个客户 + 1 个系统
        directory.resolveByActors(List.of("STAFF:1", "STAFF:2", "STAFF:3", "CUSTOMER:9", "system"));

        verify(jdbc, times(1))
                .query(anyString(), any(RowCallbackHandler.class), any(Object[].class));
    }
}
