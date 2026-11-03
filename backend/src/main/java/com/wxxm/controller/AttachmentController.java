package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.attachment.AttachmentService;
import com.wxxm.vo.AttachmentVO;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * 附件端点（`docs/api/endpoints-qc-report.md §9`；下载为 `T-P310` 只读补口，`ADR-0061`）。
 *
 * <p>两条安全红线：
 * <ol>
 *   <li>**不按路径取文件**：下载只接受 `attachmentId`，服务端反查归属并复用 `OrderAccessGuard`
 *       的读权限；`storage_key` 从不出网，也不接受客户端拼接；</li>
 *   <li>**不信任文件内容**：响应对所有附件带 `X-Content-Type-Options: nosniff` +
 *       `Content-Security-Policy: sandbox`；`Content-Disposition` 默认 `attachment`，
 *       只有图片（JPEG/PNG/WebP）在显式请求 `inline=true` 时才内联，PDF 永远下载。</li>
 * </ol>
 */
@RestController
@RequestMapping("/attachments")
public class AttachmentController {

    /** 可内联预览的类型（这三种格式不能携带脚本；PDF 与 SVG 不在内）。 */
    private static final Set<String> INLINE_TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    private final AttachmentService attachmentService;

    public AttachmentController(AttachmentService attachmentService) {
        this.attachmentService = attachmentService;
    }

    /**
     * 上传附件（`multipart/form-data`，**无幂等键**，按 `sha256` 去重）。
     *
     * @param file      `file` part
     * @param bizType   1~5
     * @param bizId     目标对象 id（仅 `bizType=1` 可省略 → 暂存 `biz_id=0`）
     * @param principal 已认证主体
     * @return `{attachmentId,fileName,contentType,sizeBytes,sha256,bizType,bizId,deduped}`
     */
    @PostMapping
    @PreAuthorize("hasAuthority('attachment:upload')")
    public R<AttachmentVO> upload(@RequestParam("file") MultipartFile file,
                                  @RequestParam("bizType") Integer bizType,
                                  @RequestParam(name = "bizId", required = false) Long bizId,
                                  @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(attachmentService.upload(file, bizType, bizId, principal));
    }

    /**
     * 下载/预览附件。
     *
     * <p><b>流式返回（`T-P317`）</b>：内容不再先读成 `byte[]` 再写响应，而是由
     * {@link InputStreamResource} 直接搬运；`Content-Length` 取**存储实测大小**。
     * 响应头、状态码、`inline` 规则与抽取前逐项一致（契约 `v2.3` 未变）。
     *
     * @param id        附件 id
     * @param inline    是否内联（仅图片类型生效）
     * @param principal 已认证主体
     * @return 文件字节流
     */
    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<InputStreamResource> download(@PathVariable("id") Long id,
                                                        @RequestParam(name = "inline", required = false, defaultValue = "false") boolean inline,
                                                        @AuthenticationPrincipal AuthPrincipal principal) {
        AttachmentService.AttachmentContent content = attachmentService.open(id, principal);
        String contentType = content.meta().contentType == null
                ? MediaType.APPLICATION_OCTET_STREAM_VALUE : content.meta().contentType;
        boolean asInline = inline && INLINE_TYPES.contains(contentType);
        String disposition = (asInline ? "inline" : "attachment") + "; filename*=UTF-8''"
                + encodeFileName(content.meta().fileName);

        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, contentType);
        headers.set(HttpHeaders.CONTENT_DISPOSITION, disposition);
        headers.set(HttpHeaders.CONTENT_LENGTH, String.valueOf(content.sizeBytes()));
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Content-Security-Policy", "sandbox; default-src 'none'");
        headers.set(HttpHeaders.CACHE_CONTROL, "private, no-store");
        return new ResponseEntity<>(new InputStreamResource(content.stream()), headers, HttpStatus.OK);
    }

    private static String encodeFileName(String name) {
        String source = name == null || name.isBlank() ? "attachment" : name;
        try {
            return URLEncoder.encode(source, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (UnsupportedEncodingException ex) {
            return "attachment";
        }
    }
}
