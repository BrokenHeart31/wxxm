package com.wxxm.service.attachment;

import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.entity.AfterSalesCase;
import com.wxxm.entity.Attachment;
import com.wxxm.entity.Customer;
import com.wxxm.entity.DiagnosisRevision;
import com.wxxm.entity.QcCheck;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.AfterSalesCaseMapper;
import com.wxxm.service.staff.StaffDirectory;
import com.wxxm.mapper.AttachmentMapper;
import com.wxxm.mapper.CustomerMapper;
import com.wxxm.mapper.DiagnosisRevisionMapper;
import com.wxxm.mapper.QcCheckMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.vo.AttachmentVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * 附件上传与读取（`endpoints-qc-report.md §9`，`T-P310`）。
 *
 * <p><b>边界（重要）</b>：本类**只负责"文件进库 + 元数据落行"**，不改变任何业务归属。
 * 业务侧认领仍是各端点用条件更新完成（`AttachmentMapper#claimForOrder` 等，`ADR-0046`），
 * 因此上传成功后 `biz_id` 只可能是 `0`（暂存）或调用方显式指定的**已存在**对象 id。
 *
 * <p>权限口径：
 * <ul>
 *   <li>`attachment:upload`（全部内部角色）由控制器 `@PreAuthorize` 拦住；</li>
 *   <li>带 `bizId` 上传时，额外要求对该对象所属工单有**写**权限（`OrderAccessGuard#requireWrite`），
 *       否则会出现"能上传到别人网点工单"的越权面；</li>
 *   <li>下载按对象归属反查工单并复用**同一套读权限**（`requireRead`）；暂存件只对上传人本人可见。</li>
 * </ul>
 *
 * <p><b>已知边界</b>：去重只在服务层（`idx_att_sha` 是普通索引），并发上传同一文件可能落两行；
 * 与契约 §9 ⑨ 一致，不声称数据库保证唯一。
 */
@Service
public class AttachmentService {

    private static final Logger log = LoggerFactory.getLogger(AttachmentService.class);

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** `biz_type` 闭集（`ck_att_type`）。 */
    private static final int TYPE_DIAGNOSIS = 1;
    private static final int TYPE_QC = 2;
    private static final int TYPE_DELIVERY_SIGN = 3;
    private static final int TYPE_AFTER_SALES = 4;
    private static final int TYPE_CUSTOMER_ID = 5;

    private final AttachmentMapper attachmentMapper;
    private final AttachmentStorage storage;
    private final OrderAccessGuard accessGuard;
    private final RepairOrderMapper repairOrderMapper;
    private final DiagnosisRevisionMapper diagnosisRevisionMapper;
    private final QcCheckMapper qcCheckMapper;
    private final AfterSalesCaseMapper afterSalesCaseMapper;
    private final CustomerMapper customerMapper;
    private final StaffDirectory staffDirectory;

    public AttachmentService(AttachmentMapper attachmentMapper,
                             AttachmentStorage storage,
                             OrderAccessGuard accessGuard,
                             RepairOrderMapper repairOrderMapper,
                             DiagnosisRevisionMapper diagnosisRevisionMapper,
                             QcCheckMapper qcCheckMapper,
                             AfterSalesCaseMapper afterSalesCaseMapper,
                             CustomerMapper customerMapper,
                             StaffDirectory staffDirectory) {
        this.attachmentMapper = attachmentMapper;
        this.storage = storage;
        this.accessGuard = accessGuard;
        this.repairOrderMapper = repairOrderMapper;
        this.diagnosisRevisionMapper = diagnosisRevisionMapper;
        this.qcCheckMapper = qcCheckMapper;
        this.afterSalesCaseMapper = afterSalesCaseMapper;
        this.customerMapper = customerMapper;
        this.staffDirectory = staffDirectory;
    }

    /**
     * 上传一个文件。
     *
     * @param file       multipart 文件（必填）
     * @param bizType    1~5（必填）
     * @param bizId      目标对象 id；仅 `bizType=1` 可省略（落 `biz_id=0` 暂存）
     * @param principal  已认证主体
     * @return 元数据视图（`deduped=true` 表示命中同人同内容暂存件）
     */
    @Transactional
    public AttachmentVO upload(MultipartFile file, Integer bizType, Long bizId, AuthPrincipal principal) {
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("file 必填且不能为空");
        }
        if (bizType == null || bizType < TYPE_DIAGNOSIS || bizType > TYPE_CUSTOMER_ID) {
            throw new BadRequestException("bizType 只能是 1(诊断) / 2(质检) / 3(交付签名) / 4(售后) / 5(客户证件)");
        }
        FileSignature.requireAllowedSize(file.getSize());

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new BadRequestException("读取上传内容失败");
        }
        FileSignature.Kind kind = FileSignature.sniff(bytes);
        FileSignature.requireDeclaredMatches(file.getContentType(), kind);

        long resolvedBizId = resolveTargetBizId(bizType, bizId, principal);
        String sha256 = AttachmentStorage.sha256Hex(bytes);
        String uploader = AuditActor.current();

        Attachment existing = attachmentMapper.findStagedBySha(uploader, sha256, bizType);
        if (existing != null && existing.bizId != null && existing.bizId == 0L) {
            return toVO(existing, true);
        }

        String key = FileSignature.storageKey(LocalDate.now().format(DAY), sha256, kind);
        Attachment row = new Attachment();
        row.bizType = bizType;
        row.bizId = resolvedBizId;
        row.fileName = FileSignature.sanitizeFileName(file.getOriginalFilename());
        row.contentType = kind.mime();
        row.sizeBytes = (long) bytes.length;
        row.sha256 = sha256;
        row.storageKey = key;
        row.uploadedBy = uploader;
        row.createdBy = uploader;
        row.updatedBy = uploader;
        attachmentMapper.insert(row);

        try {
            storage.write(key, new ByteArrayInputStream(bytes));
        } catch (IOException ex) {
            // 落盘失败：库行随事务回滚（不留下"有元数据没文件"的孤儿记录）
            // 只记 attachmentId 与大小：storage_key 会进服务端日志的话，运维日志就等于一份可枚举路径清单
            log.error("附件落盘失败 attachmentId={} size={}", row.id, bytes.length, ex);
            throw new IllegalStateException("附件写入失败", ex);
        }
        log.info("附件上传成功 attachmentId={} bizType={} bizId={} size={} sha256={}",
                row.id, bizType, resolvedBizId, bytes.length, sha256);
        return toVO(attachmentMapper.findById(row.id), false);
    }

    /**
     * 读取附件（下载）。
     *
     * @param id        附件 id
     * @param principal 已认证主体
     * @return 内容与元数据
     */
    public AttachmentContent open(Long id, AuthPrincipal principal) {
        Attachment row = attachmentMapper.findById(id);
        if (row == null) {
            throw new NotFoundException("附件不存在");
        }
        requireReadable(row, principal);
        try {
            Path path = storage.resolve(row.storageKey);
            byte[] bytes = Files.readAllBytes(path);
            return new AttachmentContent(row, bytes);
        } catch (IOException ex) {
            log.error("附件读取失败 attachmentId={} key={}", id, row.storageKey, ex);
            throw new NotFoundException("附件文件不可用");
        }
    }

    /**
     * 本单可见附件（只读补口，供工单详情展示；调用方已校验过工单读权限）。
     *
     * @param order 工单
     * @return 附件列表（按上传顺序）
     */
    public List<AttachmentVO> listForOrder(RepairOrder order) {
        List<Long> revisionIds = diagnosisRevisionMapper.findIdsByOrder(order.id);
        List<Attachment> rows = attachmentMapper.findByOrder(order.id, revisionIds);
        // 一次 IN 查询解析整页上传人姓名（ADR-0065 / T-P315），不逐条查
        Map<Long, StaffDirectory.StaffRef> staff =
                staffDirectory.resolveByActors(rows.stream().map(r -> r.uploadedBy).toList());
        return rows.stream()
                .map(row -> toVO(row, false, staff))
                .toList();
    }

    // ================================================================ 内部

    /**
     * 解析并校验 `bizId`：`bizType=1` 且未传时落 `0`（暂存），其余必须带**已存在**对象。
     */
    private long resolveTargetBizId(int bizType, Long bizId, AuthPrincipal principal) {
        if (bizId == null) {
            if (bizType == TYPE_DIAGNOSIS) {
                return 0L;
            }
            throw new BadRequestException("bizType=" + bizType + " 必须提供 bizId");
        }
        if (bizId <= 0) {
            if (bizType == TYPE_DIAGNOSIS && bizId == 0L) {
                return 0L;
            }
            throw new BadRequestException("bizId 必须是已存在的业务对象 id");
        }
        RepairOrder order = resolveOrderOf(bizType, bizId);
        if (order == null) {
            // `bizType=5` 的对象是客户，不挂在工单上：只允许跨网点角色（管理员/服务经理）
            if (bizType == TYPE_CUSTOMER_ID) {
                Customer customer = customerMapper.findEntityById(bizId);
                if (customer == null) {
                    throw new NotFoundException("客户不存在");
                }
                requireCustomerDocPermission(principal);
                return bizId;
            }
            throw new NotFoundException("目标业务对象不存在");
        }
        accessGuard.requireWrite(order, principal);
        return bizId;
    }

    /**
     * 反查附件所属工单（下载鉴权用）。
     *
     * @return 所属工单；暂存件或客户证件返回 null
     */
    private RepairOrder resolveOrderOf(int bizType, long bizId) {
        if (bizId <= 0) {
            return null;
        }
        switch (bizType) {
            case TYPE_DIAGNOSIS -> {
                RepairOrder byOrder = repairOrderMapper.findById(bizId);
                if (byOrder != null) {
                    return byOrder;
                }
                DiagnosisRevision revision = diagnosisRevisionMapper.findById(bizId);
                return revision == null ? null : repairOrderMapper.findById(revision.orderId);
            }
            case TYPE_QC -> {
                QcCheck check = qcCheckMapper.findById(bizId);
                return check == null ? null : repairOrderMapper.findById(check.orderId);
            }
            case TYPE_DELIVERY_SIGN -> {
                return repairOrderMapper.findById(bizId);
            }
            case TYPE_AFTER_SALES -> {
                AfterSalesCase row = afterSalesCaseMapper.findEntityById(bizId);
                return row == null ? null : repairOrderMapper.findById(row.orderId);
            }
            default -> {
                return null;
            }
        }
    }

    /** 下载鉴权：能读所属工单即可读附件；暂存件只对上传人本人开放。 */
    private void requireReadable(Attachment row, AuthPrincipal principal) {
        long bizId = row.bizId == null ? 0L : row.bizId;
        if (bizId == 0L) {
            if (!AuditActor.current().equals(row.uploadedBy)) {
                throw new ForbiddenException("暂存附件仅上传人本人可见");
            }
            return;
        }
        RepairOrder order = resolveOrderOf(row.bizType == null ? 0 : row.bizType, bizId);
        if (order != null) {
            accessGuard.requireRead(order, principal);
            return;
        }
        if (row.bizType != null && row.bizType == TYPE_CUSTOMER_ID) {
            requireCustomerDocPermission(principal);
            return;
        }
        throw new NotFoundException("附件不存在");
    }

    /** 客户证件类附件的读取/写入权限：仅跨网点角色（`ADMIN`/`MGR`）。 */
    private void requireCustomerDocPermission(AuthPrincipal principal) {
        boolean allowed = principal != null && principal.roles() != null
                && (principal.roles().contains("ADMIN") || principal.roles().contains("MGR"));
        if (!allowed) {
            throw new ForbiddenException("客户证件附件仅管理员/服务经理可操作");
        }
    }

    private AttachmentVO toVO(Attachment row, boolean deduped) {
        return toVO(row, deduped,
                staffDirectory.resolveByActors(List.of(row.uploadedBy == null ? "" : row.uploadedBy)));
    }

    private static AttachmentVO toVO(Attachment row, boolean deduped, Map<Long, StaffDirectory.StaffRef> staff) {
        Long staffId = StaffDirectory.parseStaffId(row.uploadedBy);
        StaffDirectory.StaffRef ref = staffId == null ? null : staff.get(staffId);
        return new AttachmentVO(row.id, row.bizType, row.bizId == null ? 0L : row.bizId,
                row.fileName, row.contentType, row.sizeBytes == null ? 0L : row.sizeBytes,
                row.sha256, row.uploadedBy,
                ref == null ? null : ref.displayName(),
                ref == null ? null : ref.active(),
                row.createdAt == null ? null : row.createdAt.toString(), deduped);
    }

    /**
     * 下载结果载体。
     *
     * @param meta  元数据
     * @param bytes 文件内容
     */
    public record AttachmentContent(Attachment meta, byte[] bytes) {
    }
}
