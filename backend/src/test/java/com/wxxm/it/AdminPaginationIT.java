package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理列表分页（`P1-2`）。
 *
 * <p><b>被修复的缺陷</b>：`MybatisPlusConfig` 只注册了 `MetaObjectHandler`，没有
 * `MybatisPlusInterceptor` + `PaginationInnerInterceptor`。于是 `selectPage` 静默退化成全量查询：
 * `total=0`、`size` 不生效、`page 1` 与 `page 2` 返回同一批数据。
 *
 * <p>本类验证的是**分页语义**，不是"接口能返回 200"：页长、总数、页数、跨页不重复、
 * 越界返回空页、排序稳定、筛选后总数正确。任一失败都说明拦截器没生效或参数被吞。
 */
@Tag("it")
@DisplayName("P1-2 管理列表分页")
class AdminPaginationIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_484_000L;
    private static final int TOTAL = 12;
    private static final String PREFIX = "it_page_";

    private String seedAndLogin() throws Exception {
        for (int i = 0; i < TOTAL; i++) {
            createUser(BASE_USER + i, PREFIX + i, BRANCH_MAIN, "TECH");
        }
        // 管理员本身也算一行，用关键字把它排除在外
        createUser(BASE_USER + 900, "it_page_admin", BRANCH_MAIN, "ADMIN");
        return login("it_page_admin");
    }

    private Page page(String token, String query) throws Exception {
        MvcResult result = mvc.perform(get("/admin/users?" + query)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        Number total = JsonPath.read(body, "$.data.total");
        Number pages = JsonPath.read(body, "$.data.pages");
        Number size = JsonPath.read(body, "$.data.size");
        Number current = JsonPath.read(body, "$.data.current");
        List<Number> ids = JsonPath.read(body, "$.data.records[*].id");
        return new Page(total.longValue(), pages.longValue(), size.longValue(), current.longValue(), ids);
    }

    private record Page(long total, long pages, long size, long current, List<Number> ids) {
    }

    @Test
    @DisplayName("页长生效：size=3 只返回 3 条，total 为真实匹配数")
    void shouldRespectPageSizeAndTotal() throws Exception {
        String token = seedAndLogin();

        Page first = page(token, "keyword=" + PREFIX + "&current=1&size=3");
        assertThat(first.ids()).hasSize(3);
        assertThat(first.size()).isEqualTo(3);
        assertThat(first.total()).isEqualTo(TOTAL + 1);
        assertThat(first.pages()).isEqualTo(5); // ceil(13/3) = 5（3,3,3,3,1）
    }

    @Test
    @DisplayName("跨页不重复：第 1 页与第 2 页的 id 集合不相交")
    void shouldReturnDifferentRowsPerPage() throws Exception {
        String token = seedAndLogin();

        Page p1 = page(token, "keyword=" + PREFIX + "&current=1&size=5");
        Page p2 = page(token, "keyword=" + PREFIX + "&current=2&size=5");
        assertThat(p1.ids()).hasSize(5);
        assertThat(p2.ids()).hasSize(5);
        assertThat(p1.ids()).doesNotContainAnyElementsOf(p2.ids());
    }

    @Test
    @DisplayName("最后一页按剩余条数返回，越界页返回空页（不回退到第一页）")
    void shouldHandleLastAndOverflowPages() throws Exception {
        String token = seedAndLogin();

        Page last = page(token, "keyword=" + PREFIX + "&current=3&size=5"); // 13 条 → 第 3 页 3 条
        assertThat(last.ids()).hasSize(3);

        Page overflow = page(token, "keyword=" + PREFIX + "&current=9&size=5");
        assertThat(overflow.ids()).isEmpty();
        assertThat(overflow.total()).isEqualTo(TOTAL + 1);
    }

    @Test
    @DisplayName("空结果：total=0、pages=0、records 为空")
    void shouldReturnEmptyPageForNoMatch() throws Exception {
        String token = seedAndLogin();

        Page empty = page(token, "keyword=no_such_user_xyz&current=1&size=10");
        assertThat(empty.total()).isZero();
        assertThat(empty.pages()).isZero();
        assertThat(empty.ids()).isEmpty();
    }

    @Test
    @DisplayName("排序稳定：id 倒序（新账号在前），翻页顺序可复现")
    void shouldKeepStableOrder() throws Exception {
        String token = seedAndLogin();

        Page p1 = page(token, "keyword=" + PREFIX + "&current=1&size=4");
        List<Number> ids = p1.ids();
        for (int i = 1; i < ids.size(); i++) {
            assertThat(ids.get(i).longValue()).isLessThan(ids.get(i - 1).longValue());
        }
        Page again = page(token, "keyword=" + PREFIX + "&current=1&size=4");
        assertThat(again.ids()).isEqualTo(ids);
    }

    @Test
    @DisplayName("筛选 + 分页组合：角色筛选后的 total 是筛选后的数量")
    void shouldCountFilteredRows() throws Exception {
        String token = seedAndLogin();

        Page tech = page(token, "keyword=" + PREFIX + "&roleCode=TECH&current=1&size=100");
        assertThat(tech.total()).isEqualTo(TOTAL);
        assertThat(tech.ids()).hasSize(TOTAL);

        Page admin = page(token, "keyword=" + PREFIX + "&roleCode=ADMIN&current=1&size=100");
        assertThat(admin.total()).isEqualTo(1);
    }

    @Test
    @DisplayName("审计按目标类型过滤：sys.user.* 归 USER，不再混进 CONFIG")
    void shouldFilterAuditByTargetType() throws Exception {
        String token = seedAndLogin();
        long targetId = BASE_USER + 1;
        // 产生一条 sys.user.status 审计
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/admin/users/" + targetId + "/status")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk());

        MvcResult user = mvc.perform(get("/admin/audit-logs?targetType=USER&action=sys.user&current=1&size=20")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn();
        String userBody = user.getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<String> userActions = JsonPath.read(userBody, "$.data.records[*].action");
        assertThat(userActions).contains("sys.user.status");
        assertThat(JsonPath.<Number>read(userBody, "$.data.total").longValue()).isGreaterThanOrEqualTo(1);

        MvcResult config = mvc.perform(get("/admin/audit-logs?targetType=CONFIG&action=sys.user&current=1&size=20")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn();
        String configBody = config.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<List<String>>read(configBody, "$.data.records[*].action"))
                .doesNotContain("sys.user.status");
    }

    @Test
    @DisplayName("审计列表同样受分页约束（size=5 不得返回全量）")
    void shouldPaginateAuditLogs() throws Exception {
        String token = seedAndLogin();
        // 造几条审计：登录本身就会写 auth.login
        for (int i = 0; i < 3; i++) {
            login("it_page_" + i);
        }

        MvcResult result = mvc.perform(get("/admin/audit-logs?current=1&size=5")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<Number> ids = JsonPath.read(body, "$.data.records[*].id");
        Number total = JsonPath.read(body, "$.data.total");
        assertThat(ids).hasSizeLessThanOrEqualTo(5);
        assertThat(total.longValue()).isGreaterThanOrEqualTo(ids.size());
    }
}
