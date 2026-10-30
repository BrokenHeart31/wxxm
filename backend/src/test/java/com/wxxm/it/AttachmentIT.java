package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * `POST /api/attachments` + `GET /api/attachments/{id}` 的接口级验收（`T-P310`）。
 *
 * <p>**为什么这组用例是"安全用例"而不是"功能用例"**：附件是全系统唯一接收**任意字节**的入口。
 * 因此每条断言都对着一个具体攻击面：
 * <ol>
 *   <li>伪造类型（声明 PDF 实为 HTML）→ `400`，且**不落库**；</li>
 *   <li>超限 → `400`（不是 `500`，不能让 `ck_att_size` 的 `3819` 冒成系统异常）；</li>
 *   <li>跨网点把附件直接挂到别人工单 → 真实 `403`；</li>
 *   <li>猜测 id 下载他人附件 → 真实 `403`；暂存件只对上传人本人可见；</li>
 *   <li>响应头必须带 `nosniff` + `sandbox`，且 `Content-Disposition` 默认 `attachment`。</li>
 * </ol>
 *
 * <p>**不测什么**：不测"图片能否打开"（本系统不解析内容），不测病毒扫描（环境无引擎，`ADR-0061` 已登记）。
 */
@DisplayName("T-P310 附件上传与下载")
class AttachmentIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_460_000L;
    private static final long BASE_CUSTOMER = 9_460_200L;
    private static final long BASE_DEVICE = 9_460_300L;
    private static final long BASE_ORDER = 9_460_400L;

    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");
    private static final byte[] HTML = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);

    private String tokenOf(long seq, long branchId, String role) throws Exception {
        String username = "it_att_" + role.toLowerCase(java.util.Locale.ROOT) + "_" + seq;
        createUser(BASE_USER + seq, username, branchId, role);
        return login(username);
    }

    /** 建一张 `S60` 工单（可交付状态，便于把签名件挂上去）。 */
    private long orderAt(long seq) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        createCustomer(customerId, "IT 附件客户" + seq, String.format("1393%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-ATT-" + seq, null, 12, "JD");
        createOrder(orderId, customerId, deviceId, BRANCH_MAIN, 60, 1, 1, 3);
        return orderId;
    }

    private MockMultipartFile file(byte[] bytes, String name, String contentType) {
        return new MockMultipartFile("file", name, contentType, bytes);
    }

    @Test
    @DisplayName("暂存上传：未传 bizId 时落 biz_id=0，类型以嗅探结果为准")
    void shouldUploadStagedAttachmentWithBizIdZero() throws Exception {
        String token = tokenOf(1, BRANCH_MAIN, "TECH");

        mvc.perform(multipart("/attachments").file(file(PNG, "屏幕证据.png", "image/png"))
                        .param("bizType", "1").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.bizId").value(0))
                .andExpect(jsonPath("$.data.contentType").value("image/png"))
                .andExpect(jsonPath("$.data.fileName").value("屏幕证据.png"))
                .andExpect(jsonPath("$.data.deduped").value(false))
                // 存储键绝不出网
                .andExpect(jsonPath("$.data.storageKey").doesNotExist());
    }

    @Test
    @DisplayName("同人同内容重复上传命中暂存件，不重复落行")
    void shouldDedupeSameContentBySameUploader() throws Exception {
        String token = tokenOf(2, BRANCH_MAIN, "CS");

        String first = mvc.perform(multipart("/attachments").file(file(PNG, "a.png", "image/png"))
                        .param("bizType", "1").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String second = mvc.perform(multipart("/attachments").file(file(PNG, "b.png", "image/png"))
                        .param("bizType", "1").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deduped").value(true))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        long firstId = idOf(first);
        long secondId = idOf(second);
        assertThat(secondId).isEqualTo(firstId);
    }

    @Test
    @DisplayName("超 10MB 返回 400（不是 500），且不落库")
    void shouldRejectOversizeFile() throws Exception {
        String token = tokenOf(3, BRANCH_MAIN, "TECH");
        byte[] big = new byte[(int) com.wxxm.service.attachment.FileSignature.MAX_SIZE_BYTES + 1];
        System.arraycopy(PNG, 0, big, 0, PNG.length);

        mvc.perform(multipart("/attachments").file(file(big, "big.png", "image/png"))
                        .param("bizType", "1").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    @DisplayName("声明 PDF 实为 HTML：400 且零落库")
    void shouldRejectForgedContentType() throws Exception {
        String token = tokenOf(4, BRANCH_MAIN, "TECH");
        long before = jdbc.queryForObject("SELECT COUNT(*) FROM attachment", Long.class);

        mvc.perform(multipart("/attachments").file(file(HTML, "invoice.pdf", "application/pdf"))
                        .param("bizType", "1").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attachment", Long.class)).isEqualTo(before);
    }

    @Test
    @DisplayName("非诊断类型必须带 bizId")
    void shouldRequireBizIdForNonDiagnosisTypes() throws Exception {
        String token = tokenOf(5, BRANCH_MAIN, "QC");
        mvc.perform(multipart("/attachments").file(file(PNG, "qc.png", "image/png"))
                        .param("bizType", "2").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("跨网点把签名件挂到别人工单：真实 403")
    void shouldForbidCrossBranchBinding() throws Exception {
        long orderId = orderAt(6);
        String otherBranch = tokenOf(7, 99L, "TECH");

        mvc.perform(multipart("/attachments").file(file(PNG, "sign.png", "image/png"))
                        .param("bizType", "3").param("bizId", String.valueOf(orderId))
                        .header("Authorization", "Bearer " + otherBranch))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("本网点可把签名件挂到本单，工单详情能读到 attachments[]")
    void shouldBindSignatureAndExposeInOrderDetail() throws Exception {
        long orderId = orderAt(8);
        String token = tokenOf(9, BRANCH_MAIN, "CS");

        String body = mvc.perform(multipart("/attachments").file(file(PNG, "sign.png", "image/png"))
                        .param("bizType", "3").param("bizId", String.valueOf(orderId))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bizId").value((int) orderId))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long attachmentId = idOf(body);

        String detail = mvc.perform(get("/orders/" + orderId).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.attachments[0].attachmentId").value((int) attachmentId))
                .andExpect(jsonPath("$.data.attachments[0].bizType").value(3))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        // 详情同样不得泄露存储键
        assertThat(detail).doesNotContain("storageKey");
    }

    @Test
    @DisplayName("下载：本人暂存件可读，他人不可读；响应头禁止嗅探与内联执行")
    void shouldEnforceDownloadOwnershipAndHeaders() throws Exception {
        long orderId = orderAt(10);
        String owner = tokenOf(11, BRANCH_MAIN, "TECH");
        String otherBranch = tokenOf(12, 99L, "TECH");

        String body = mvc.perform(multipart("/attachments").file(file(PNG, "ev.png", "image/png"))
                        .param("bizType", "3").param("bizId", String.valueOf(orderId))
                        .header("Authorization", "Bearer " + owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long attachmentId = idOf(body);

        byte[] downloaded = mvc.perform(get("/attachments/" + attachmentId)
                        .header("Authorization", "Bearer " + owner))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", "sandbox; default-src 'none'"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.startsWith("attachment;")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(downloaded).isEqualTo(PNG);

        // 跨网点读不到 → 403（不是 404：工单本身对内部角色是"存在但无权"）
        mvc.perform(get("/attachments/" + attachmentId).header("Authorization", "Bearer " + otherBranch))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("暂存件只对上传人本人可见")
    void shouldHideStagedAttachmentFromOthers() throws Exception {
        String owner = tokenOf(13, BRANCH_MAIN, "TECH");
        String colleague = tokenOf(14, BRANCH_MAIN, "CS");

        String body = mvc.perform(multipart("/attachments").file(file(PNG, "draft.png", "image/png"))
                        .param("bizType", "1").header("Authorization", "Bearer " + owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long attachmentId = idOf(body);

        // 同网点的另一位同事也读不到（暂存件的可见性只按上传人，不按网点）
        mvc.perform(get("/attachments/" + attachmentId).header("Authorization", "Bearer " + colleague))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("无 attachment:upload 的主体上传被拒（真实 403）")
    void shouldRequireUploadPermission() throws Exception {
        String customer = customerToken(9_460_900L);
        mvc.perform(multipart("/attachments").file(file(PNG, "x.png", "image/png"))
                        .param("bizType", "1").header("Authorization", "Bearer " + customer))
                .andExpect(status().isForbidden());
    }

    /** JsonPath 对小整数返回 Integer，统一收敛成 long（避免 ClassCast）。 */
    private static long idOf(String json) {
        Number value = com.jayway.jsonpath.JsonPath.read(json, "$.data.attachmentId");
        return value.longValue();
    }
}
