package com.wxxm.service.assistant;

import com.wxxm.common.JsonSupport;
import com.wxxm.common.PageQuery;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.common.ApiCode;
import com.wxxm.entity.AssistantAdoption;
import com.wxxm.entity.AssistantConversation;
import com.wxxm.entity.AssistantMessage;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.AssistantAdoptionMapper;
import com.wxxm.mapper.AssistantConversationMapper;
import com.wxxm.mapper.AssistantMessageMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.security.DataScope;
import com.wxxm.security.DataScopeResolver;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.vo.AssistantAdoptionVO;
import com.wxxm.vo.AssistantAnalyzeVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * AI 建议 → 诊断草稿的采纳（`V14` / `ADR-0075`）。
 *
 * <p><b>只做一件事</b>：把"某条已校验的建议"复制成可编辑草稿并留痕。
 * 它**不**改工单状态、不改质保、不改报价、不扣库存、不做 QC、不退款、不签发报告。
 *
 * <p><b>四条拒绝规则</b>：
 * <ol>
 *   <li>建议不存在（下标越界 / 类别不符）→ 400；</li>
 *   <li>建议没有有效来源（`unverified` 或 refs 全失效）→ 4103（不允许把"无依据建议"变成诊断草稿）；</li>
 *   <li>跨工单 / 跨网点 / 无写权限 → 403 或 404；</li>
 *   <li>重复采纳 → **幂等返回既有草稿**（不新增、不报错）；已用于诊断的草稿不可重复回填。</li>
 * </ol>
 */
@Service
public class AssistantAdoptionService {

    private static final Logger log = LoggerFactory.getLogger(AssistantAdoptionService.class);

    private final AssistantAdoptionMapper adoptionMapper;
    private final AssistantMessageMapper messageMapper;
    private final AssistantConversationMapper conversationMapper;
    private final RepairOrderMapper orderMapper;
    private final OrderAccessGuard accessGuard;
    private final DataScopeResolver dataScopeResolver;

    public AssistantAdoptionService(AssistantAdoptionMapper adoptionMapper,
                                    AssistantMessageMapper messageMapper,
                                    AssistantConversationMapper conversationMapper,
                                    RepairOrderMapper orderMapper,
                                    OrderAccessGuard accessGuard,
                                    DataScopeResolver dataScopeResolver) {
        this.adoptionMapper = adoptionMapper;
        this.messageMapper = messageMapper;
        this.conversationMapper = conversationMapper;
        this.orderMapper = orderMapper;
        this.accessGuard = accessGuard;
        this.dataScopeResolver = dataScopeResolver;
    }

    /**
     * 采纳一条建议（幂等）。
     *
     * @param messageId 助手消息 id
     * @param kind      `INSPECTION_STEP` / `REPAIR_SUGGESTION`
     * @param index     建议下标（0 起）
     * @param principal 已认证主体
     * @return 草稿（新建或既有）
     */
    public AssistantAdoptionVO adopt(Long messageId, String kind, Integer index, AuthPrincipal principal) {
        int kindCode = parseKind(kind);
        if (index == null || index < 0) {
            throw new BadRequestException("index 必须是非负整数");
        }
        AssistantMessage message = messageMapper.findById(messageId);
        if (message == null) {
            throw new NotFoundException("助手消息不存在");
        }
        if (message.role == null || message.role != AssistantMessage.ROLE_ASSISTANT) {
            throw new BadRequestException("只能采纳助手消息中的建议");
        }
        AssistantConversation conversation = conversationMapper.findById(message.conversationId);
        if (conversation == null) {
            throw new NotFoundException("对话不存在");
        }
        RepairOrder order = orderMapper.findById(conversation.orderId);
        if (order == null) {
            throw new NotFoundException("工单不存在");
        }
        accessGuard.requireWrite(order, principal);

        // 幂等：先查来源（唯一键），命中直接返回既有草稿
        AssistantAdoption existing = adoptionMapper.findBySource(messageId, kindCode, index);
        if (existing != null) {
            return toVO(existing);
        }

        AssistantAnalyzeVO analysis = parseAnswer(message);
        List<AssistantAnalyzeVO.ItemVO> items = kindCode == AssistantAdoption.KIND_INSPECTION_STEP
                ? analysis.inspectionSteps() : analysis.repairSuggestions();
        if (items == null || index >= items.size()) {
            throw new BadRequestException("建议下标越界：该类建议共 "
                    + (items == null ? 0 : items.size()) + " 条");
        }
        AssistantAnalyzeVO.ItemVO item = items.get(index);
        if (item.unverified() || item.refs() == null || item.refs().isEmpty()) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                    "该建议没有有效来源支撑，不能采纳为诊断草稿（请人工核对后再填写诊断）");
        }
        List<Long> chunkIds = resolveChunkIds(analysis, item.refs());
        if (chunkIds.isEmpty()) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                    "该建议引用的知识块已不可追溯（可能已停用），不能采纳");
        }

        AssistantAdoption adoption = new AssistantAdoption();
        adoption.orderId = order.id;
        adoption.conversationId = conversation.id;
        adoption.messageId = message.id;
        adoption.suggestionKind = kindCode;
        adoption.suggestionIndex = index;
        adoption.suggestionText = truncate(item.text(), 1000);
        adoption.draftText = adoption.suggestionText;
        adoption.refs = String.join(",", item.refs());
        adoption.chunkIds = String.join(",", chunkIds.stream().map(String::valueOf).toList());
        adoption.provider = message.provider;
        adoption.model = message.model;
        adoption.requestId = message.requestId;
        adoption.adoptedBy = principal.id();
        adoption.createdBy = AuditActor.current();
        try {
            adoptionMapper.insert(adoption);
            log.info("建议采纳 id={} orderId={} messageId={} kind={} index={} by={}",
                    adoption.id, order.id, message.id, kindCode, index, principal.id());
            return toVO(adoptionMapper.findById(adoption.id));
        } catch (DataIntegrityViolationException duplicate) {
            // 并发重复点击：唯一键兜底，读回既有行（幂等，不 500）
            AssistantAdoption raced = adoptionMapper.findBySource(messageId, kindCode, index);
            if (raced != null) {
                return toVO(raced);
            }
            throw duplicate;
        }
    }

    /**
     * 编辑草稿文本（只允许草稿态；已用于诊断的不可改）。
     *
     * @param adoptionId 草稿 id
     * @param draftText  新文本（1~1000 字）
     * @param principal  已认证主体
     * @return 更新后的草稿
     */
    public AssistantAdoptionVO updateDraft(Long adoptionId, String draftText, AuthPrincipal principal) {
        AssistantAdoption adoption = require(adoptionId);
        RepairOrder order = orderMapper.findById(adoption.orderId);
        if (order == null) {
            throw new NotFoundException("工单不存在");
        }
        accessGuard.requireWrite(order, principal);
        requireEditor(adoption, principal);
        if (adoption.status != null && adoption.status == AssistantAdoption.STATUS_APPLIED) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "该草稿已用于诊断，不能再修改");
        }
        String text = draftText == null ? "" : draftText.trim();
        if (text.isEmpty() || text.length() > 1000) {
            throw new BadRequestException("草稿内容必须在 1~1000 字之间");
        }
        int affected = adoptionMapper.updateDraft(adoptionId, text, AuditActor.current());
        if (affected != 1) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "草稿状态已变化，请刷新后重试");
        }
        return toVO(adoptionMapper.findById(adoptionId));
    }

    /**
     * 某工单下的采纳列表（按 id 倒序）。
     *
     * @param orderId   工单
     * @param current   页码
     * @param size      条数
     * @param principal 已认证主体
     * @return 列表
     */
    public List<AssistantAdoptionVO> list(Long orderId, long current, long size, AuthPrincipal principal) {
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireRead(order, principal);
        PageQuery page = PageQuery.of(current, size);
        List<AssistantAdoption> rows = adoptionMapper.findPageByOrder(orderId, page.offset(), (int) size);
        List<AssistantAdoptionVO> out = new ArrayList<>(rows.size());
        for (AssistantAdoption row : rows) {
            out.add(toVO(row));
        }
        return out;
    }

    /** 采纳总数（分页元信息）。 */
    public long count(Long orderId, AuthPrincipal principal) {
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireRead(order, principal);
        return adoptionMapper.countByOrder(orderId);
    }

    /**
     * 诊断提交前的**前置校验**（在插入诊断版本之前调用）。
     *
     * <p>为什么要在写之前校验：若先插诊断再发现草稿已用过，异常虽会回滚事务，
     * 但测试/审计在同一事务内仍能看到"多出来的一版"；更重要的是，让失败**不产生任何写入**
     * 比"写了再回滚"更可靠。
     *
     * @param adoptionId 草稿 id
     * @param orderId    工单（必须一致）
     * @param principal  已认证主体
     * @return 草稿（供后续回填）
     * @throws BusinessException 不属于该工单 / 已使用（4103）
     */
    public AssistantAdoption validateForDiagnosis(Long adoptionId, Long orderId, AuthPrincipal principal) {
        AssistantAdoption adoption = require(adoptionId);
        if (!adoption.orderId.equals(orderId)) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "该采纳草稿不属于当前工单");
        }
        RepairOrder order = orderMapper.findById(adoption.orderId);
        if (order == null) {
            throw new NotFoundException("工单不存在");
        }
        accessGuard.requireWrite(order, principal);
        if (adoption.status != null && adoption.status == AssistantAdoption.STATUS_APPLIED) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                    "该采纳草稿已用于其它诊断版本，不能重复使用");
        }
        return adoption;
    }

    /**
     * 正式诊断提交时回填"已使用该草稿"（**由诊断服务在同一事务调用**）。
     *
     * @param adoptionId 草稿 id
     * @param orderId    工单（必须一致）
     * @param revisionId 新诊断版本 id
     * @param principal  已认证主体
     * @throws BusinessException 草稿不属于该工单 / 已使用过（4103）
     */
    public void applyToDiagnosis(Long adoptionId, Long orderId, Long revisionId, AuthPrincipal principal) {
        AssistantAdoption adoption = require(adoptionId);
        if (!adoption.orderId.equals(orderId)) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "该采纳草稿不属于当前工单");
        }
        RepairOrder order = orderMapper.findById(adoption.orderId);
        if (order == null) {
            throw new NotFoundException("工单不存在");
        }
        accessGuard.requireWrite(order, principal);
        int affected = adoptionMapper.markApplied(adoptionId, revisionId, AuditActor.current());
        if (affected != 1) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED,
                    "该采纳草稿已用于其它诊断版本，不能重复使用");
        }
        log.info("采纳草稿已用于诊断 adoptionId={} orderId={} revisionId={}", adoptionId, orderId, revisionId);
    }

    private AssistantAdoption require(Long adoptionId) {
        AssistantAdoption adoption = adoptionId == null ? null : adoptionMapper.findById(adoptionId);
        if (adoption == null) {
            throw new NotFoundException("采纳草稿不存在");
        }
        return adoption;
    }

    /** 编辑者：采纳人本人，或可跨网点的 ADMIN/MGR（同网点技师不自动获得编辑他人草稿的权力）。 */
    private void requireEditor(AssistantAdoption adoption, AuthPrincipal principal) {
        DataScope scope = dataScopeResolver.from(principal);
        if (scope.branchWide() || adoption.adoptedBy.equals(principal.id())) {
            return;
        }
        throw new ForbiddenException("只能编辑自己采纳的草稿");
    }

    private static int parseKind(String kind) {
        if (kind == null || kind.isBlank()) {
            throw new BadRequestException("kind 必填：INSPECTION_STEP / REPAIR_SUGGESTION");
        }
        return switch (kind.trim().toUpperCase()) {
            case "INSPECTION_STEP" -> AssistantAdoption.KIND_INSPECTION_STEP;
            case "REPAIR_SUGGESTION" -> AssistantAdoption.KIND_REPAIR_SUGGESTION;
            default -> throw new BadRequestException("kind 只能是 INSPECTION_STEP / REPAIR_SUGGESTION");
        };
    }

    private static AssistantAnalyzeVO parseAnswer(AssistantMessage message) {
        if (message.answerJson == null || message.answerJson.isBlank()) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "该消息没有可采纳的结构化建议");
        }
        try {
            return JsonSupport.fromJson(message.answerJson, AssistantAnalyzeVO.class);
        } catch (RuntimeException ex) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "该消息的结构化建议已损坏，不能采纳");
        }
    }

    /** 标签 → 本次回答里后端绑定的真实 chunkId（不是重新检索、也不是模型给的文档名）。 */
    private static List<Long> resolveChunkIds(AssistantAnalyzeVO analysis, List<String> refs) {
        List<Long> ids = new ArrayList<>();
        if (analysis.citations() == null) {
            return ids;
        }
        for (AssistantAnalyzeVO.CitationVO citation : analysis.citations()) {
            if (citation != null && refs.contains(citation.label()) && citation.chunkId() != null
                    && !ids.contains(citation.chunkId())) {
                ids.add(citation.chunkId());
            }
        }
        return ids;
    }

    private static String truncate(String text, int max) {
        String value = text == null ? "" : text.trim();
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static AssistantAdoptionVO toVO(AssistantAdoption adoption) {
        return new AssistantAdoptionVO(adoption.id, adoption.orderId, adoption.conversationId,
                adoption.messageId,
                adoption.suggestionKind != null && adoption.suggestionKind == AssistantAdoption.KIND_INSPECTION_STEP
                        ? "INSPECTION_STEP" : "REPAIR_SUGGESTION",
                adoption.suggestionIndex == null ? 0 : adoption.suggestionIndex,
                adoption.suggestionText, adoption.draftText,
                splitStrings(adoption.refs), splitLongs(adoption.chunkIds),
                adoption.provider, adoption.model, adoption.requestId,
                adoption.status != null && adoption.status == AssistantAdoption.STATUS_APPLIED ? "APPLIED" : "DRAFT",
                adoption.status != null && adoption.status == AssistantAdoption.STATUS_APPLIED ? "已用于诊断" : "草稿",
                adoption.adoptedBy, adoption.adoptedAt, adoption.appliedRevisionId, adoption.appliedAt);
    }

    private static List<String> splitStrings(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        for (String part : raw.split(",")) {
            if (!part.isBlank()) {
                out.add(part.trim());
            }
        }
        return out;
    }

    private static List<Long> splitLongs(String raw) {
        List<Long> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        for (String part : raw.split(",")) {
            if (!part.isBlank()) {
                try {
                    out.add(Long.parseLong(part.trim()));
                } catch (NumberFormatException ignored) {
                    // 历史脏数据不影响展示（证据链缺失已由 chunkIds 本身表达）
                }
            }
        }
        return out;
    }
}
