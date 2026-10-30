package com.wxxm.service.attachment;

import com.wxxm.common.exception.BadRequestException;

import java.util.Locale;

/**
 * 上传文件的三项**纯函数**校验：尺寸、魔术字节、文件名消毒。
 *
 * <p>设计原则（`AGENTS §7.2` 的"确定性优先"在文件面的落地）：
 * <ol>
 *   <li>**不采信客户端声明**：`Content-Type` 与文件名扩展名都只是"客户端的说法"，
 *       真正的类型由 {@link #sniff} 从文件头字节判定；声明与嗅探不一致 → 拒绝（不"取其一"）；</li>
 *   <li>**闭集**：只接受 JPEG / PNG / WebP / PDF 四种，其余一律 `400`，不做"大概像图片就放行"；</li>
 *   <li>**不含 IO**：本类不读磁盘、不碰 Spring 上下文，可脱离框架单测。</li>
 * </ol>
 *
 * <p>**为什么不是"按扩展名判断"**：扩展名来自用户，`evil.pdf` 可以是一个 HTML 文件；
 * 反过来 `photo` 无扩展名也可能是合法 JPEG。两者都不能作为安全判据。
 */
public final class FileSignature {

    /** 单文件上限：10MB（`api-spec §1.1` / `C-12`，契约冻结值，不做运行期放宽）。 */
    public static final long MAX_SIZE_BYTES = 10L * 1024 * 1024;

    /** 允许的嗅探类型。 */
    public enum Kind {
        JPEG("image/jpeg", ".jpg"),
        PNG("image/png", ".png"),
        WEBP("image/webp", ".webp"),
        PDF("application/pdf", ".pdf");

        private final String mime;
        private final String extension;

        Kind(String mime, String extension) {
            this.mime = mime;
            this.extension = extension;
        }

        /** 写入 `attachment.content_type` 的 MIME。 */
        public String mime() {
            return mime;
        }

        /** 存储键使用的扩展名（由类型推导，**不用**用户文件名）。 */
        public String extension() {
            return extension;
        }
    }

    private FileSignature() {
    }

    /**
     * 尺寸校验（写库前拦掉，避免 `ck_att_size` 的 `3819` 冒成 `500`）。
     *
     * @param size 字节数
     * @throws BadRequestException 为 0 或超上限
     */
    public static void requireAllowedSize(long size) {
        if (size <= 0) {
            throw new BadRequestException("文件为空，不能上传");
        }
        if (size > MAX_SIZE_BYTES) {
            throw new BadRequestException("文件超过 10MB 上限");
        }
    }

    /**
     * 从文件头嗅探类型。
     *
     * <p>只读取前 12 字节；不足则判为不支持（不猜测）。
     *
     * @param head 文件头字节（至少前 12 字节，可更短）
     * @return 嗅探出的类型
     * @throws BadRequestException 不在白名单
     */
    public static Kind sniff(byte[] head) {
        if (head == null || head.length < 4) {
            throw new BadRequestException("文件内容过短，无法识别类型");
        }
        // JPEG: FF D8 FF
        if ((head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) {
            return Kind.JPEG;
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if ((head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G'
                && head.length >= 8 && (head[4] & 0xFF) == 0x0D && (head[5] & 0xFF) == 0x0A
                && (head[6] & 0xFF) == 0x1A && (head[7] & 0xFF) == 0x0A) {
            return Kind.PNG;
        }
        // WebP: "RIFF" .... "WEBP"
        if (head.length >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') {
            return Kind.WEBP;
        }
        // PDF: "%PDF-"
        if (head[0] == '%' && head[1] == 'P' && head[2] == 'D' && head[3] == 'F') {
            return Kind.PDF;
        }
        throw new BadRequestException("仅支持 JPG / PNG / WebP / PDF");
    }

    /**
     * 校验客户端声明的 MIME 与嗅探结果一致。
     *
     * <p>声明为空时放行（部分客户端不带 `Content-Type`）；声明了不一致 → 拒绝。
     * 这样既不因缺头部误伤，也不接受"声明 PDF 实际是 HTML"。
     *
     * @param declared 客户端声明（可空）
     * @param actual   嗅探结果
     * @throws BadRequestException 声明与内容不符
     */
    public static void requireDeclaredMatches(String declared, Kind actual) {
        if (declared == null || declared.isBlank()) {
            return;
        }
        String normalized = declared.toLowerCase(Locale.ROOT).trim();
        int semicolon = normalized.indexOf(';');
        if (semicolon >= 0) {
            normalized = normalized.substring(0, semicolon).trim();
        }
        // image/jpg 是常见别名，归一化后再比较
        if ("image/jpg".equals(normalized)) {
            normalized = "image/jpeg";
        }
        if (!actual.mime().equals(normalized)) {
            throw new BadRequestException("文件内容与声明的类型不一致");
        }
    }

    /**
     * 文件名消毒：去路径、去控制字符、限长，保留扩展名。
     *
     * <p>只用于**展示**与 `Content-Disposition`；实际存储键不含用户文件名，
     * 因此这里不需要（也不应该）尝试"还原一个安全的路径"。
     *
     * @param raw 客户端提供的文件名（可空）
     * @return 可用于展示的名字，永不为空、永不含 `/` `\` 与控制字符
     */
    public static String sanitizeFileName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "attachment";
        }
        String name = raw;
        // 取最后一段：同时处理 Windows 与 POSIX 分隔符（含浏览器可能传来的完整路径）
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        StringBuilder cleaned = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            // 控制字符（含 \0）与双向覆盖字符一律丢弃：前者可截断路径，后者可伪装扩展名
            if (ch < 0x20 || ch == 0x7F || (ch >= 0x202A && ch <= 0x202E) || (ch >= 0x2066 && ch <= 0x2069)) {
                continue;
            }
            cleaned.append(ch);
        }
        name = cleaned.toString().trim();
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
            return "attachment";
        }
        if (name.length() > 255) {
            int dot = name.lastIndexOf('.');
            String ext = dot > 0 && name.length() - dot <= 16 ? name.substring(dot) : "";
            int keep = 255 - ext.length();
            name = name.substring(0, Math.max(keep, 1)) + ext;
        }
        return name;
    }

    /**
     * 生成存储键 `att/{yyyyMMdd}/{sha256}{ext}`（`endpoints-qc-report.md §9 ⑭`）。
     *
     * @param dayKey 日期分段（`yyyyMMdd`）
     * @param sha256 内容哈希（小写 hex）
     * @param kind   嗅探类型
     * @return 存储键（相对根目录，分隔符固定 `/`）
     */
    public static String storageKey(String dayKey, String sha256, Kind kind) {
        return "att/" + dayKey + "/" + sha256 + kind.extension();
    }
}
