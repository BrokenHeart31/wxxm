package com.wxxm.it;

import com.wxxm.service.attachment.AttachmentService;
import com.wxxm.service.attachment.AttachmentStorage;
import com.wxxm.service.attachment.FileSignature;
import com.wxxm.service.attachment.scan.FakeScanProvider;
import com.wxxm.service.attachment.scan.ScanProvider;
import com.wxxm.service.attachment.scan.ScanStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 附件上传的**扫描收场**（`T-P316`）。
 *
 * <p>四条硬断言，逐条对应产品决策里的一句"禁止"：
 * <ol>
 *   <li>检出恶意 → `422` + 4501，**零落库、零落盘**（禁止"仅告警但入库"）；</li>
 *   <li>扫描不可用 → `503` + 4502，**零落库**（禁止"不可用时绕过扫描"）；</li>
 *   <li>扫描超时 → `503` + 4503 + `Retry-After`，**零落库**（禁止"超时当通过"）；</li>
 *   <li>协议异常 → `503` + 4504，**零落库**（禁止"结论未知仍放行"）。</li>
 * </ol>
 *
 * <p>**关于引擎**：本机没有 clamd，测试用 `FakeScanProvider`（`application-test.yml` 显式配置）。
 * 它验证的是"结论怎么收场"，不是"能不能检出病毒"；后者由 `ClamAvScanProviderTest`（真实 socket 协议）
 * 与 `ClamAVLiveIT`（需真实 clamd，默认不跑）承担。测试报告里对这一点有明确声明。
 */
@DisplayName("T-P316 附件扫描收场")
class AttachmentScanIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_461_000L;
    private static final long BASE_CUSTOMER = 9_461_200L;
    private static final long BASE_DEVICE = 9_461_300L;
    private static final long BASE_ORDER = 9_461_400L;
    private static final long BASE_REVISION = 9_461_500L;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** EICAR 标准测试串（无害），藏在 PDF 注释里以通过魔数白名单。 */
    private static final byte[] INFECTED_PDF = ("%PDF-1.7\n"
            + "% X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*\n"
            + "1 0 obj\n<<>>\nendobj\ntrailer\n<<>>\n%%EOF\n").getBytes(StandardCharsets.US_ASCII);

    private static final byte[] CLEAN_PDF = ("%PDF-1.7\n"
            + "1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF\n")
            .getBytes(StandardCharsets.US_ASCII);

    private static final byte[] PNG = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

    @Autowired
    private ScanProvider scanProvider;
    @Autowired
    private AttachmentStorage storage;

    @AfterEach
    void resetScanner() {
        if (scanProvider instanceof FakeScanProvider fake) {
            fake.reset();
        }
    }

    private FakeScanProvider fake() {
        return (FakeScanProvider) scanProvider;
    }

    private String tokenOf(long seq, long branchId, String role) throws Exception {
        String username = "it_scan_" + role.toLowerCase(java.util.Locale.ROOT) + "_" + seq;
        createUser(BASE_USER + seq, username, branchId, role);
        return login(username);
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String keyOf(byte[] content, FileSignature.Kind kind) {
        return FileSignature.storageKey(LocalDate.now().format(DAY), sha256(content), kind);
    }

    private long attachmentCount() {
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM attachment", Long.class);
        return value == null ? 0 : value;
    }

    // ---------------------------------------------------------------- 四种拒绝

    @Test
    @DisplayName("检出恶意（EICAR 藏在 PDF 里）：422 + 4501，零落库、零落盘")
    void shouldRejectInfectedFileWithoutAnyTrace() throws Exception {
        String token = tokenOf(1, BRANCH_MAIN, "TECH");
        long before = attachmentCount();
        String key = keyOf(INFECTED_PDF, FileSignature.Kind.PDF);

        mvc.perform(multipart("/attachments")
                        .file(new MockMultipartFile("file", "evidence.pdf", "application/pdf", INFECTED_PDF))
                        .param("bizType", "1").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(4501))
                .andExpect(jsonPath("$.data.reason").value("ATTACHMENT_INFECTED"))
                .andExpect(jsonPath("$.data.scanStatus").value("INFECTED"))
                .andExpect(jsonPath("$.data.retryable").value(false));

        assertThat(attachmentCount()).as("恶意文件不得产生附件记录").isEqualTo(before);
        assertThat(storage.exists(key)).as("恶意文件不得进入正式存储").isFalse();
    }

    @Test
    @DisplayName("扫描服务不可用：503 + 4502，零落库")
    void shouldRejectWhenScannerUnavailable() throws Exception {
        fake().forceStatus(ScanStatus.UNAVAILABLE);
        String token = tokenOf(2, BRANCH_MAIN, "TECH");
        long before = attachmentCount();

        mvc.perform(multipart("/attachments")
                        .file(new MockMultipartFile("file", "a.png", "image/png", PNG))
                        .param("bizType", "1").header("Authorization", "Bearer " + token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(4502))
                .andExpect(jsonPath("$.data.reason").value("SCAN_UNAVAILABLE"));

        assertThat(attachmentCount()).isEqualTo(before);
        assertThat(storage.exists(keyOf(PNG, FileSignature.Kind.PNG))).isFalse();
    }

    @Test
    @DisplayName("扫描超时：503 + 4503 + Retry-After: 1，零落库")
    void shouldRejectWhenScannerTimeout() throws Exception {
        fake().forceStatus(ScanStatus.TIMEOUT);
        String token = tokenOf(3, BRANCH_MAIN, "TECH");
        long before = attachmentCount();

        mvc.perform(multipart("/attachments")
                        .file(new MockMultipartFile("file", "a.png", "image/png", PNG))
                        .param("bizType", "1").header("Authorization", "Bearer " + token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(jsonPath("$.code").value(4503));

        assertThat(attachmentCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("扫描协议异常：503 + 4504，零落库（不得回退放行）")
    void shouldRejectWhenScannerProtocolError() throws Exception {
        fake().forceStatus(ScanStatus.ERROR);
        String token = tokenOf(4, BRANCH_MAIN, "TECH");
        long before = attachmentCount();

        mvc.perform(multipart("/attachments")
                        .file(new MockMultipartFile("file", "a.png", "image/png", PNG))
                        .param("bizType", "1").header("Authorization", "Bearer " + token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(4504))
                .andExpect(jsonPath("$.data.reason").value("SCAN_PROTOCOL_ERROR"));

        assertThat(attachmentCount()).isEqualTo(before);
    }

    // ---------------------------------------------------------------- 通过路径

    @Test
    @DisplayName("扫描通过：PDF 正常入库，storage_key 与 sha256 一致，落盘大小等于记录值")
    void shouldPersistCleanPdfWithConsistentKeyAndHash() throws Exception {
        String token = tokenOf(5, BRANCH_MAIN, "TECH");
        String expectedKey = keyOf(CLEAN_PDF, FileSignature.Kind.PDF);
        String expectedSha = sha256(CLEAN_PDF);

        String body = mvc.perform(multipart("/attachments")
                        .file(new MockMultipartFile("file", "报告.pdf", "application/pdf", CLEAN_PDF))
                        .param("bizType", "1").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.contentType").value("application/pdf"))
                .andExpect(jsonPath("$.data.sha256").value(expectedSha))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        long attachmentId = ((Number) com.jayway.jsonpath.JsonPath.read(body, "$.data.attachmentId")).longValue();
        String storedKey = jdbc.queryForObject("SELECT storage_key FROM attachment WHERE id = ?",
                String.class, attachmentId);
        Long size = jdbc.queryForObject("SELECT size_bytes FROM attachment WHERE id = ?", Long.class, attachmentId);

        assertThat(storedKey).isEqualTo(expectedKey);
        assertThat(storedKey).endsWith(expectedSha + ".pdf");
        assertThat(storage.exists(expectedKey)).isTrue();
        assertThat(storage.stat(expectedKey).sizeBytes()).isEqualTo(size).isEqualTo(CLEAN_PDF.length);
    }

    @Test
    @DisplayName("扫描通过后暂存归属：biz_id=0 → 建单 attachmentIds 认领到本单")
    void shouldClaimStagedAttachmentIntoNewOrder() throws Exception {
        String token = tokenOf(6, BRANCH_MAIN, "CS");
        createCustomer(BASE_CUSTOMER + 6, "IT 扫描客户6", "13950000006");
        createDevice(BASE_DEVICE + 6, BASE_CUSTOMER + 6, "SN-SCAN-6", null, 12, "JD");

        String uploaded = mvc.perform(multipart("/attachments")
                        .file(new MockMultipartFile("file", "证据.png", "image/png", PNG))
                        .param("bizType", "1").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bizId").value(0))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long attachmentId = ((Number) com.jayway.jsonpath.JsonPath.read(uploaded, "$.data.attachmentId")).longValue();

        String orderBody = """
                {"customerId":%d,
                 "device":{"brand":"ITBRAND","model":"ITMODEL","sn":"SN-SCAN-6"},
                 "faultDesc":"扫描通过后认领","attachmentIds":[%d],"requestId":"req-scan-6"}
                """.formatted(BASE_CUSTOMER + 6, attachmentId);
        String created = mvc.perform(postJson("/orders", token, "idem-scan-6", orderBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long orderId = ((Number) com.jayway.jsonpath.JsonPath.read(created, "$.data.orderId")).longValue();

        Long bizId = jdbc.queryForObject("SELECT biz_id FROM attachment WHERE id = ?", Long.class, attachmentId);
        assertThat(bizId).isEqualTo(orderId);
    }

    @Test
    @DisplayName("扫描通过后可按修订版本归属：biz_type=1 + biz_id=revision.id 上传即绑定")
    void shouldBindCleanAttachmentToDiagnosisRevision() throws Exception {
        String token = tokenOf(7, BRANCH_MAIN, "TECH");
        long orderId = BASE_ORDER + 7;
        createCustomer(BASE_CUSTOMER + 7, "IT 扫描客户7", "13950000007");
        createDevice(BASE_DEVICE + 7, BASE_CUSTOMER + 7, "SN-SCAN-7", null, 12, "JD");
        createOrder(orderId, BASE_CUSTOMER + 7, BASE_DEVICE + 7, BRANCH_MAIN, 20, 1, 1, 0);
        long revisionId = BASE_REVISION + 7;
        createDiagnosisRevision(revisionId, orderId, 1, "SCREEN", 1, true, "tech");

        mvc.perform(multipart("/attachments")
                        .file(new MockMultipartFile("file", "诊断图.png", "image/png", PNG))
                        .param("bizType", "1").param("bizId", String.valueOf(revisionId))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bizId").value((int) revisionId));
    }

    // ---------------------------------------------------------------- 流中断

    @Test
    @DisplayName("扫描通过但事务回滚：本次新写入的正式对象被清理（不留不可追溯文件）")
    void shouldDeleteNewlyStoredObjectWhenTransactionRollsBack() {
        byte[] content = ("%PDF-1.7\n% rollback-" + System.nanoTime() + "\n1 0 obj\n<<>>\nendobj\n%%EOF\n")
                .getBytes(StandardCharsets.US_ASCII);
        String key = keyOf(content, FileSignature.Kind.PDF);
        MultipartFile file = new MockMultipartFile("file", "rb.pdf", "application/pdf", content);
        AttachmentService service = attachmentServiceUnderTest();

        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThatThrownBy(() -> template.executeWithoutResult(status -> {
            // 上传本身成功（落盘 + 插入），随后人为让事务失败：模拟"提交阶段出错"
            service.upload(file, 1, null, null);
            throw new IllegalStateException("forced rollback");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(storage.exists(key)).as("回滚后不得留下无 attachment 行的正式对象").isFalse();
    }

    @Test
    @DisplayName("上传流中途断开：400（客户端请求不完整），不是 500、也不是放行")
    void shouldRejectBrokenUploadStream() {
        byte[] content = CLEAN_PDF;
        MultipartFile broken = new MockMultipartFile("file", "broken.pdf", "application/pdf", content) {
            @Override
            public InputStream getInputStream() throws IOException {
                InputStream delegate = super.getInputStream();
                return new FilterInputStream(delegate) {
                    private int served;

                    @Override
                    public int read(byte[] buffer, int offset, int length) throws IOException {
                        if (served >= 20) {
                            throw new IOException("client aborted");
                        }
                        int read = super.read(buffer, offset, Math.min(length, 20 - served));
                        if (read > 0) {
                            served += read;
                        }
                        return read;
                    }
                };
            }
        };

        assertThatThrownBy(() -> attachmentServiceUnderTest().upload(broken, 1, null, null))
                .isInstanceOf(com.wxxm.common.exception.BadRequestException.class)
                .hasMessageContaining("读取上传内容失败");
    }

    @Autowired
    private com.wxxm.service.attachment.AttachmentService attachmentService;
    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    private com.wxxm.service.attachment.AttachmentService attachmentServiceUnderTest() {
        return attachmentService;
    }
}
