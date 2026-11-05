package com.wxxm.service.assistant.pii;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 出站 PII 脱敏（`P5 四轮` / `ADR-0077`）——**云端出站前的最后一道、也是唯一一道处理**。
 *
 * <p><b>设计要点</b>
 * <ol>
 *   <li><b>先结构化、再模式</b>：本工单已知的客户姓名/手机号/序列号先按字面精确替换，
 *       再跑通用正则。理由见 {@link StructuredPii}——正则认不出"张伟"。</li>
 *   <li><b>一次处理整段出站文本</b>：调用方把"历史 + 工单 + 知识 + 问题"拼成**一份**文本后
 *       交给本类，返回的 {@link SanitizationResult#sanitizedText()} 就是发出去的那份。
 *       这样"检查 A、发送 B"在结构上不可能发生。</li>
 *   <li><b>无法判定就拒绝</b>：{@link #UNCLASSIFIED_LONG_DIGITS} 这类既不是手机号、
 *       也不是证件号的长数字（可能是账号/单据号），不猜、不放过，直接置
 *       {@code cloudSafe=false}，由上层拒绝云端并提示改用本地。</li>
 * </ol>
 *
 * <p><b>明确的能力边界</b>（写在代码里，避免过度承诺）：无标签的人名/地址靠启发式规则
 * （"客户张伟"、"某某路 88 号"）与结构化已知值覆盖；对**完全未知的第三方**姓名，
 * 通用规则无法保证 100% 识别。因此本类只对"已识别"负责，产品侧仍保留人工确认与
 * LOCAL_ONLY 通道（ADR-0077 §风险）。
 */
@Component
public class PiiSanitizer {

    private static final Logger log = LoggerFactory.getLogger(PiiSanitizer.class);

    /** 策略版本：变更规则时必须同步 +1，落 `model_call_log.pii_strategy` 以便复算。 */
    public static final String STRATEGY_VERSION = "pii-v1";

    /** 邮箱。 */
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    /** 18 位身份证（末位可为 X）。 */
    private static final Pattern ID_CARD_18 = Pattern.compile("(?<!\\d)\\d{17}[\\dXx](?!\\d)");
    /** 手机号（11 位，1[3-9] 开头）。 */
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)");
    /** 银行卡/账号（16~19 位连续数字；在身份证与手机号之后执行）。 */
    private static final Pattern BANK_CARD = Pattern.compile("(?<!\\d)\\d{16,19}(?!\\d)");
    /** IMEI / 15 位设备标识。 */
    private static final Pattern IMEI = Pattern.compile("(?<!\\d)\\d{15}(?!\\d)");
    /** 无法判定类别的长数字（12~14 位或 20 位以上）：不猜，直接拒绝外发。 */
    private static final Pattern UNCLASSIFIED_LONG_DIGITS = Pattern.compile("(?<!\\d)(?:\\d{12,14}|\\d{20,})(?!\\d)");

    /** 带标签的姓名：客户：张伟 / 联系人:李四。 */
    private static final Pattern LABELED_NAME = Pattern.compile(
            "(客户|联系人|收货人|收件人|机主|姓名)\\s*[:：]\\s*[\\u4E00-\\u9FFF·]{2,6}");
    /** 无标签姓名："客户张伟，"——要求后面是分隔符，避免把"客户反馈"当成人名。 */
    private static final Pattern UNLABELED_NAME = Pattern.compile(
            "(客户|联系人|收货人|收件人|机主)([\\u4E00-\\u9FFF·]{2,3})(?=[，。、；：,.;\\s]|$)");
    /** 称呼式姓名："张先生 / 王师傅"。 */
    private static final Pattern HONORIFIC_NAME = Pattern.compile(
            "([\\u4E00-\\u9FFF]{1,2})(先生|女士|小姐|师傅)");
    /** 带标签的地址。 */
    private static final Pattern LABELED_ADDRESS = Pattern.compile(
            "(地址|住址|收货地址|收件地址)\\s*[:：]?\\s*[^\\n，。;；]{4,40}");
    /** 带"省/市/区/县 + 路/街/小区…"的完整地址。 */
    private static final Pattern ADDRESS_FULL = Pattern.compile(
            "[\\u4E00-\\u9FFF]{2,8}(?:省|市|区|县)[\\u4E00-\\u9FFF0-9]{0,20}"
                    + "(?:路|街|巷|道|小区|花园|大厦|公寓|广场|苑|村)[\\u4E00-\\u9FFF0-9]{0,12}"
                    + "(?:\\d{1,4}\\s*(?:号|栋|单元|室|楼))?");
    /** "某某路 88 号 / 某某街 12 弄"（无省市区前缀）。 */
    private static final Pattern ADDRESS_STREET_NO = Pattern.compile(
            "[\\u4E00-\\u9FFF]{2,8}(?:路|街|巷|道)\\s*\\d{1,4}\\s*(?:号|弄)");
    /** "某某小区 3 栋 2 单元 501"。 */
    private static final Pattern ADDRESS_COMMUNITY = Pattern.compile(
            "[\\u4E00-\\u9FFF]{2,8}(?:小区|花园|公寓|大厦|广场)[\\u4E00-\\u9FFF0-9]{0,10}"
                    + "(?:\\d{1,3}\\s*(?:栋|号楼|单元|室))?");
    /** 带标签的序列号。 */
    private static final Pattern LABELED_SN = Pattern.compile(
            "(SN|S/N|序列号|机身号|IMEI)\\s*[:：]?\\s*[A-Za-z0-9-]{6,32}", Pattern.CASE_INSENSITIVE);

    /** 人名启发式的停用词（这些是动作/角色，不是名字）。 */
    private static final Set<String> NAME_STOPWORDS = Set.of(
            "反馈", "来电", "反映", "投诉", "要求", "希望", "表示", "认为", "同意", "拒绝",
            "确认", "签字", "签收", "维修", "安装", "配送", "客服", "技术", "工程", "上门",
            "负责", "联系", "电话", "手机", "地址", "屏幕", "电池", "主板", "排线", "说明",
            "描述", "介绍", "咨询", "询问", "到店", "取机", "送修", "已", "在", "说", "称");

    /** 称呼式停用词。 */
    private static final Set<String> HONORIFIC_STOPWORDS = Set.of(
            "维修", "安装", "配送", "客服", "技术", "工程", "负责", "上门", "值班", "当班");

    /**
     * 执行脱敏。
     *
     * @param text  待出站的**完整**文本（历史 + 工单 + 知识 + 问题）
     * @param known 本工单已知的结构化个人资料（可为 {@link StructuredPii#EMPTY}）
     * @return 脱敏结果（其 `sanitizedText` 即出站文本）
     */
    public SanitizationResult sanitize(String text, StructuredPii known) {
        if (text == null || text.isEmpty()) {
            return SanitizationResult.empty(STRATEGY_VERSION);
        }
        StructuredPii pii = known == null ? StructuredPii.EMPTY : known;
        Counters counter = new Counters();
        Set<String> categories = new LinkedHashSet<>();
        String out = text;

        // ---- 1) 结构化已知值：精确替换（最长优先，已在 StructuredPii 排好序）----
        out = replaceKnown(out, pii.names(), "[客户]", PiiCategory.NAME, categories, counter);
        out = replaceKnown(out, pii.phones(), "[手机号]", PiiCategory.PHONE, categories, counter);
        out = replaceKnown(out, pii.serials(), "[序列号]", PiiCategory.DEVICE_SN, categories, counter);
        out = replaceKnown(out, pii.emails(), "[邮箱]", PiiCategory.EMAIL, categories, counter);
        out = replaceKnown(out, pii.addresses(), "[地址]", PiiCategory.ADDRESS, categories, counter);

        // ---- 2) 模式识别（顺序不可随意调整：先精后宽）----
        out = replacePattern(out, EMAIL, "[邮箱]", PiiCategory.EMAIL, categories, counter);
        out = replacePattern(out, ID_CARD_18, "[证件号]", PiiCategory.ID_CARD, categories, counter);
        out = replacePattern(out, PHONE, "[手机号]", PiiCategory.PHONE, categories, counter);
        out = replacePattern(out, BANK_CARD, "[银行卡]", PiiCategory.BANK_CARD, categories, counter);
        out = replacePattern(out, IMEI, "[设备标识]", PiiCategory.DEVICE_SN, categories, counter);

        // ---- 3) 姓名 / 地址（含无标签写法）----
        out = replaceLabeledName(out, categories, counter);
        out = replaceUnlabeledName(out, categories, counter);
        out = replaceHonorificName(out, categories, counter);
        out = replacePattern(out, LABELED_SN, "[序列号]", PiiCategory.DEVICE_SN, categories, counter);
        out = replaceLabeledAddress(out, categories, counter);
        out = replacePattern(out, ADDRESS_FULL, "[地址]", PiiCategory.ADDRESS, categories, counter);
        out = replacePattern(out, ADDRESS_STREET_NO, "[地址]", PiiCategory.ADDRESS, categories, counter);
        out = replacePattern(out, ADDRESS_COMMUNITY, "[地址]", PiiCategory.ADDRESS, categories, counter);

        // ---- 4) 残留检测：能不能发，由这里决定 ----
        boolean residualRisk = false;
        if (UNCLASSIFIED_LONG_DIGITS.matcher(out).find()) {
            // 12~14 位或 20+ 位长数字：可能是账号/单据号/证件，无法判定 → 不外发
            categories.add(PiiCategory.UNCLASSIFIED_ID);
            residualRisk = true;
        }
        if (residualPii(out)) {
            // 掩码没盖住：宁可拒绝，也不能默认"应该没问题"
            residualRisk = true;
        }
        for (String value : pii.allValues()) {
            if (value.length() >= 4 && out.contains(value)) {
                // 已知结构化值仍原样存在 → 替换逻辑有漏，拒绝外发
                residualRisk = true;
                break;
            }
        }

        if (residualRisk) {
            log.warn("出站脱敏存在无法可靠处理的内容，拒绝云端外发 categories={} replacements={}",
                    categories, counter.value);
        }
        return new SanitizationResult(out, !residualRisk, categories, residualRisk, counter.value,
                STRATEGY_VERSION);
    }

    /**
     * 仅做残留检测（不修改文本），供测试与断言使用。
     *
     * @param text 文本
     * @return 是否仍含高置信度 PII
     */
    public boolean containsHighConfidencePii(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        return residualPii(text) || UNCLASSIFIED_LONG_DIGITS.matcher(text).find();
    }

    // ------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------

    private boolean residualPii(String text) {
        return EMAIL.matcher(text).find()
                || ID_CARD_18.matcher(text).find()
                || PHONE.matcher(text).find()
                || BANK_CARD.matcher(text).find()
                || IMEI.matcher(text).find();
    }

    private static String replaceKnown(String text, List<String> values, String token, String category,
                                       Set<String> categories, Counters counter) {
        String out = text;
        for (String value : values) {
            if (value == null || value.isBlank() || value.length() < 2) {
                continue;
            }
            String next = out.replace(value, token);
            if (!next.equals(out)) {
                counter.value += countOccurrences(out, value);
                categories.add(category);
                out = next;
            }
        }
        return out;
    }

    private static String replacePattern(String text, Pattern pattern, String token, String category,
                                         Set<String> categories, Counters counter) {
        Matcher matcher = pattern.matcher(text);
        StringBuilder sb = new StringBuilder(text.length());
        int hits = 0;
        while (matcher.find()) {
            hits++;
            matcher.appendReplacement(sb, Matcher.quoteReplacement(token));
        }
        if (hits == 0) {
            return text;
        }
        matcher.appendTail(sb);
        counter.value += hits;
        categories.add(category);
        return sb.toString();
    }

    /** 带标签姓名：整体替换为 "[客户]"（保留标签会让"客户："这种前缀仍在，但值已没有）。 */
    private static String replaceLabeledName(String text, Set<String> categories, Counters counter) {
        Matcher matcher = LABELED_NAME.matcher(text);
        StringBuilder sb = new StringBuilder(text.length());
        int hits = 0;
        while (matcher.find()) {
            String raw = matcher.group();
            int sep = Math.max(raw.indexOf(':'), raw.indexOf('：'));
            String label = sep > 0 ? raw.substring(0, sep + 1) : "客户：";
            hits++;
            matcher.appendReplacement(sb, Matcher.quoteReplacement(label + "[客户]"));
        }
        if (hits == 0) {
            return text;
        }
        matcher.appendTail(sb);
        counter.value += hits;
        categories.add(PiiCategory.NAME);
        return sb.toString();
    }

    /** 无标签姓名："客户张伟，" → "客户[客户]，"。 */
    private static String replaceUnlabeledName(String text, Set<String> categories, Counters counter) {
        Matcher matcher = UNLABELED_NAME.matcher(text);
        StringBuilder sb = new StringBuilder(text.length());
        int hits = 0;
        while (matcher.find()) {
            String candidate = matcher.group(2);
            if (NAME_STOPWORDS.contains(candidate)) {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group()));
                continue;
            }
            hits++;
            matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group(1) + "[客户]"));
        }
        if (hits == 0) {
            return text;
        }
        matcher.appendTail(sb);
        counter.value += hits;
        categories.add(PiiCategory.NAME);
        return sb.toString();
    }

    /** 称呼式姓名："张先生" → "[客户]先生"。 */
    private static String replaceHonorificName(String text, Set<String> categories, Counters counter) {
        Matcher matcher = HONORIFIC_NAME.matcher(text);
        StringBuilder sb = new StringBuilder(text.length());
        int hits = 0;
        while (matcher.find()) {
            String candidate = matcher.group(1);
            if (HONORIFIC_STOPWORDS.contains(candidate)) {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group()));
                continue;
            }
            hits++;
            matcher.appendReplacement(sb, Matcher.quoteReplacement("[客户]" + matcher.group(2)));
        }
        if (hits == 0) {
            return text;
        }
        matcher.appendTail(sb);
        counter.value += hits;
        categories.add(PiiCategory.NAME);
        return sb.toString();
    }

    /** 带标签地址：保留标签、替换值。 */
    private static String replaceLabeledAddress(String text, Set<String> categories, Counters counter) {
        Matcher matcher = LABELED_ADDRESS.matcher(text);
        StringBuilder sb = new StringBuilder(text.length());
        int hits = 0;
        while (matcher.find()) {
            String raw = matcher.group();
            String label = matcher.group(1);
            hits++;
            matcher.appendReplacement(sb, Matcher.quoteReplacement(label + "：[地址]"));
        }
        if (hits == 0) {
            return text;
        }
        matcher.appendTail(sb);
        counter.value += hits;
        categories.add(PiiCategory.ADDRESS);
        return sb.toString();
    }

    private static int countOccurrences(String text, String needle) {
        int hits = 0;
        int from = 0;
        while (true) {
            int at = text.indexOf(needle, from);
            if (at < 0) {
                return hits;
            }
            hits++;
            from = at + needle.length();
        }
    }

    /** 计数器（lambda 里改不了 int）。 */
    private static final class Counters {
        int value;
    }

    /** 供日志/测试：把类别集合转成稳定顺序的字符串。 */
    public static String describe(Set<String> categories) {
        return categories == null ? "" : String.join(",", categories).toUpperCase(Locale.ROOT);
    }
}
