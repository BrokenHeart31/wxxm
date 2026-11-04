package com.wxxm.service.attachment;

import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.AttachmentInfectedException;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.ForbiddenException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.common.exception.ScanProtocolException;
import com.wxxm.common.exception.ScanTimeoutException;
import com.wxxm.common.exception.ScanUnavailableException;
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
import com.wxxm.service.attachment.scan.ScanInputException;
import com.wxxm.service.attachment.scan.ScanProvider;
import com.wxxm.service.attachment.scan.ScanResult;
import com.wxxm.service.attachment.scan.ScanStatus;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.vo.AttachmentVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 附件上传与读取（`endpoints-qc-report.md §9`，`T-P310`；存储抽象见 `T-P317`；扫描见 `T-P316`）。
 *
 * <p><b>边界（重要）</b>：本类**只负责"文件进库 + 元数据落行"**，不改变任何业务归属。
 * 业务侧认领仍是各端点用条件更新完成（`AttachmentMapper#claimForOrder` 等，`ADR-0046`），
 * 因此上传成功后 `biz_id` 只可能是 `0`（暂存）或调用方显式指定的**已存在**对象 id。
 *
 * <p><b>与存储后端的关系（`T-P317` / `ADR-0067`）</b>：本类只依赖
 * {@link AttachmentStorage} 接口，**不再出现** `Path` / `Files` / `File` / 绝对路径拼接。
 *
 * <p><b>与扫描的关系（`T-P316` / `ADR-0069`）</b>：顺序是硬约束——
 * <pre>
 *   大小 → 魔数 → 归属权限 → **扫描** → 暂存去重 → 存储 → 落库
 * </pre>
 * 扫描之前**不写任何字节到正式存储、不写任何 attachment 行**；扫描非 `CLEAN` 一律抛异常，
 * 由 `GlobalExceptionHandler` 映射成 422 / 503。这里没有"仅告警继续"的分支，也不允许将来加。
 *
 * <p><b>读几次流</b>：① 12 字节嗅探；② 扫描（同遍计算 SHA-256，内存恒定 64KB）；
 * ③ 落盘（provider 复算 SHA-256 与声明比对，内存恒定 64KB）。最多 10MB，故最坏 20MB 顺序读，
 * 堆占用与文件大小无关。第 ③ 步的哈希必须等于第 ② 步，否则拒绝提交——这同时封住了
 * "扫描的字节"与"落盘的字节"不是同一份的 TOCTOU 窗口。
 *
 * <p>权限口径：
 * <ul>
 *   <li>`attachment:upload`（全部内部角色）由控制器 `@PreAuthorize` 拦住；</li>
 *   <li>带 `bizId` 上传时，额外要求对该对象所属工单有**写**权限（`OrderAccessGuard#requireWrite`）；</li>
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

    /** 类型嗅探需要的头字节数（WebP 需要 12 字节才能看到 `WEBP` 标记）。 */
    private static final int SNIFF_HEAD_BYTES = 12;

    /** 流读取缓冲：与存储/扫描一致，内存占用与文件大小无关。 */
    private static final int STREAM_BUFFER_BYTES = 64 * 1024;

    /** `biz_type` 闭集（`ck_att_type`）。 */
    private static final int TYPE_DIAGNOSIS = 1;
    private static final int TYPE_QC = 2;
    private static final int TYPE_DELIVERY_SIGN = 3;
    private static final int TYPE_AFTER_SALES = 4;
    private static final int TYPE_CUSTOMER_ID = 5;

    private final AttachmentMapper attachmentMapper;
    private final AttachmentStorage storage;
    private final ScanProvider scanProvider;
    private final OrderAccessGuard accessGuard;
    private final RepairOrderMapper repairOrderMapper;
    private final DiagnosisRevisionMapper diagnosisRevisionMapper;
    private final QcCheckMapper qcCheckMapper;
    private final AfterSalesCaseMapper afterSalesCaseMapper;
    private final CustomerMapper customerMapper;
    private final StaffDirectory staffDirectory;

    public AttachmentService(AttachmentMapper attachmentMapper,
                             AttachmentStorage storage,
                             ScanProvider scanProvider,
                             OrderAccessGuard accessGuard,
                             RepairOrderMapper repairOrderMapper,
                             DiagnosisRevisionMapper diagnosisRevisionMapper,
                             QcCheckMapper qcCheckMapper,
                             AfterSalesCaseMapper afterSalesCaseMapper,
                             CustomerMapper customerMapper,
                             StaffDirectory staffDirectory) {
        this.attachmentMapper = attachmentMapper;
        this.storage = storage;
        this.scanProvider = scanProvider;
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

        // ① 魔数嗅探（只读前 12 字节）：类型不在白名单的请求不该占用扫描资源
        FileSignature.Kind kind = sniff(file);
        FileSignature.requireDeclaredMatches(file.getContentType(), kind);

        // ② 归属与权限：先判权限，越权请求不进入扫描（也不产生任何 I/O 之外的副作用）
        long resolvedBizId = resolveTargetBizId(bizType, bizId, principal);
        String uploader = AuditActor.current();

        // ③ 扫描（fail-closed）：非 CLEAN 直接抛出，此时**存储无文件、数据库无行**
        String sha256 = scanOrReject(file, bizType);

        // ④ 暂存去重：同一上传人、同一内容、仍处暂存态才复用（已归属的图允许再传一份）
        Attachment existing = attachmentMapper.findStagedBySha(uploader, sha256, bizType);
        if (existing != null && existing.bizId != null && existing.bizId == 0L) {
            log.info("附件上传命中暂存去重 attachmentId={} bizType={} size={}",
                    existing.id, bizType, file.getSize());
            return toVO(existing, true);
        }

        String key = FileSignature.storageKey(LocalDate.now().format(DAY), sha256, kind);
        Attachment row = new Attachment();
        row.bizType = bizType;
        row.bizId = resolvedBizId;
        row.fileName = FileSignature.sanitizeFileName(file.getOriginalFilename());
        row.contentType = kind.mime();
        row.sizeBytes = file.getSize();
        row.sha256 = sha256;
        row.storageKey = key;
        row.uploadedBy = uploader;
        row.createdBy = uploader;
        row.updatedBy = uploader;
        attachmentMapper.insert(row);

        // ⑤ 落盘：provider 复算 SHA-256/字节数，与扫描那遍比对（不一致即拒绝提交）
        storeOrRollback(row, file, key, file.getSize(), sha256);

        log.info("附件上传成功 attachmentId={} bizType={} bizId={} size={} sha256={} scan={} stored=true",
                row.id, bizType, resolvedBizId, file.getSize(), sha256, ScanStatus.CLEAN);
        return toVO(attachmentMapper.findById(row.id), false);
    }

    /**
     * 读取附件（下载）。
     *
     * <p>返回**流**而不是 `byte[]`：10MB 上限之下把整文件读进堆也许还能跑，
     * 但那让"上限"成了唯一的内存保护；流式返回由容器按块搬运（`T-P317`）。
     *
     * @param id        附件 id
     * @param principal 已认证主体
     * @return 内容流（由控制器负责关闭）与元数据
     */
    public AttachmentContent open(Long id, AuthPrincipal principal) {
        Attachment row = attachmentMapper.findById(id);
        if (row == null) {
            throw new NotFoundException("附件不存在");
        }
        requireReadable(row, principal);
        String key = row.storageKey;
        if (key == null || key.isBlank()) {
            log.error("附件行缺少 storage_key attachmentId={}", id);
            throw new NotFoundException("附件文件不可用");
        }
        try {
            // 先 stat 拿实际大小，再 open：Content-Length 用**存储实测值**，不用库里的历史值
            StorageMetadata meta = storage.stat(key);
            return new AttachmentContent(row, storage.open(key), meta.sizeBytes());
        } catch (StorageException.NotFound | StorageException.InvalidKey ex) {
            // 对客户端统一 404（与抽取前一致）；区别只体现在日志与对账工具的分类里
            log.error("附件对象缺失 attachmentId={} provider={} reason={}",
                    id, storage.provider(), ex.getClass().getSimpleName());
            throw new NotFoundException("附件文件不可用");
        } catch (StorageException ex) {
            log.error("附件读取失败 attachmentId={} provider={} reason={}",
                    id, storage.provider(), ex.getClass().getSimpleName(), ex);
            throw new IllegalStateException("附件读取失败", ex);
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
     * 嗅探文件类型（只读前 12 字节，不缓冲整文件）。
     *
     * @param file 上传文件
     * @return 嗅探类型
     * @throws BadRequestException 读取失败 / 不在白名单
     */
    private static FileSignature.Kind sniff(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            return FileSignature.sniff(in.readNBytes(SNIFF_HEAD_BYTES));
        } catch (IOException ex) {
            throw new BadRequestException("读取上传内容失败");
        }
    }

    /**
     * 扫描并计算 SHA-256（同一遍流），非 `CLEAN` 一律抛出。
     *
     * <p>这一遍的哈希就是内容寻址键与 `attachment.sha256` 的来源；落盘时 provider 会再算一次
     * 并与之比对，因此"被扫描的字节"与"被保存的字节"必须是同一份，否则上传失败。
     *
     * @param file    上传文件
     * @param bizType 业务类型（仅用于日志）
     * @return 内容 SHA-256（小写 hex）
     * @throws BadRequestException 上传流读取失败 / 实读字节数与声明不一致
     */
    private String scanOrReject(MultipartFile file, int bizType) {
        long declared = file.getSize();
        long startedAt = System.nanoTime();
        MessageDigest digest = newSha256();
        long actual;
        ScanResult result;
        try (InputStream raw = file.getInputStream();
             CountingInputStream counting = new CountingInputStream(
                     new BufferedInputStream(new java.security.DigestInputStream(raw, digest),
                             STREAM_BUFFER_BYTES))) {
            result = scanProvider.scan(counting, declared);
            actual = counting.count();
        } catch (ScanInputException | IOException ex) {
            // 客户端断流 / 容器提前关闭：请求不完整，400（不是扫描服务故障）
            log.warn("附件读取中断 bizType={} size={} reason={}", bizType, declared,
                    ex.getClass().getSimpleName());
            throw new BadRequestException("读取上传内容失败");
        }
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
        if (result == null) {
            // 契约上 provider 不得返回 null；真出现也按"结论不可信"拒绝，而不是 NPE 冒成 500
            log.error("附件扫描返回 null provider={} bizType={} size={}", scanProvider.provider(), bizType, declared);
            throw new ScanProtocolException();
        }
        if (!result.allowsStorage()) {
            // 关键日志：结论类别 + 安全标识 + "未落存储"，不含文件名与路径
            log.warn("附件扫描拒绝 status={} provider={} bizType={} size={} threat={} ms={} stored=false",
                    result.status(), scanProvider.provider(), bizType, declared,
                    result.threatName(), elapsedMs);
            throw reject(result);
        }
        if (actual != declared) {
            log.warn("附件扫描字节数与声明不一致 bizType={} declared={} actual={}", bizType, declared, actual);
            throw new BadRequestException("读取上传内容失败");
        }
        String sha256 = HexFormat.of().formatHex(digest.digest());
        log.info("附件扫描通过 provider={} bizType={} size={} sha256={} ms={}",
                scanProvider.provider(), bizType, declared, sha256, elapsedMs);
        return sha256;
    }

    /**
     * 把扫描结论翻译成 HTTP 语义明确的异常（`ADR-0069`）。
     *
     * @param result 非 CLEAN 结论
     * @return 对应异常
     */
    private static RuntimeException reject(ScanResult result) {
        if (result.status() == ScanStatus.INFECTED) {
            return new AttachmentInfectedException(result.threatName());
        }
        if (result.status() == ScanStatus.UNAVAILABLE) {
            return new ScanUnavailableException();
        }
        if (result.status() == ScanStatus.TIMEOUT) {
            return new ScanTimeoutException();
        }
        // ERROR（以及任何将来新增的非 CLEAN 值）：结论不可信 → 拒绝，绝不回退放行
        return new ScanProtocolException();
    }

    /**
     * 落盘，并在事务回滚时清理**本次新写入**的对象。
     *
     * <p>为什么需要清理：`store` 之后如果提交失败（连接断、约束冲突），磁盘上会留下一个没有任何
     * `attachment` 行指向的文件——这正是 `R51` 的"孤儿文件"，且**不可追溯**。
     * 清理是保守的：只有当"写之前不存在该键"且"回滚后仍无任何行引用该键"时才删，
     * 避免把内容寻址共享的对象删掉（同一 `sha256` 可能被多条附件行引用）。
     *
     * @param row  已插入的附件行（提供 id 用于日志）
     * @param file 上传文件
     * @param key  存储键
     * @param size 声明大小
     * @param sha  扫描那遍算出的 SHA-256
     */
    private void storeOrRollback(Attachment row, MultipartFile file, String key, long size, String sha) {
        boolean preexisting;
        try {
            preexisting = storage.exists(key);
        } catch (StorageException ex) {
            // 键由服务端生成，理论上不会非法；真出现也按"已存在"处理，避免误删别人的对象
            preexisting = true;
        }
        try (InputStream content = file.getInputStream()) {
            storage.store(key, content, size, sha);
        } catch (StorageException ex) {
            log.error("附件落盘失败 attachmentId={} size={} provider={} reason={}",
                    row.id, size, storage.provider(), ex.getClass().getSimpleName(), ex);
            throw new IllegalStateException("附件写入失败", ex);
        } catch (IOException ex) {
            log.error("附件流读取失败 attachmentId={} size={}", row.id, size, ex);
            throw new IllegalStateException("附件写入失败", ex);
        }
        if (!preexisting) {
            registerRollbackCleanup(row.id, key);
        }
    }

    /**
     * 注册"回滚后删除本次新写入对象"的钩子。
     *
     * <p>只在事务同步生效时注册（单测直接调 service 时没有事务，不需要）。
     * 清理失败只记日志，不抛出：此时原始失败才是要报告的，清理失败会由对账工具暴露（`R51`）。
     *
     * @param attachmentId 附件 id（仅日志）
     * @param key          存储键
     */
    private void registerRollbackCleanup(Long attachmentId, String key) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != TransactionSynchronization.STATUS_ROLLED_BACK) {
                    return;
                }
                try {
                    if (attachmentMapper.countByStorageKey(key) == 0) {
                        storage.delete(key);
                        log.warn("附件事务回滚，已清理本次新写入的对象 attachmentId={} provider={}",
                                attachmentId, storage.provider());
                    } else {
                        log.warn("附件事务回滚，但对象仍被其它附件行引用，保留 attachmentId={}", attachmentId);
                    }
                } catch (RuntimeException ex) {
                    log.error("附件事务回滚后的对象清理失败 attachmentId={} reason={}",
                            attachmentId, ex.getClass().getSimpleName());
                }
            }
        });
    }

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

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 缺少 SHA-256", ex);
        }
    }

    /**
     * 计数流：统计**真正交给扫描器**的字节数，用于与声明大小对账。
     *
     * <p>放在缓冲流外层（而不是最底层），统计的是"扫描器读到了多少"，
     * 而不是"底层文件被预读了多少"。
     */
    private static final class CountingInputStream extends FilterInputStream {

        private long count;

        private CountingInputStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) {
                count++;
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = super.read(buffer, offset, length);
            if (read > 0) {
                count += read;
            }
            return read;
        }

        long count() {
            return count;
        }
    }

    /**
     * 下载结果载体。
     *
     * <p>{@code sizeBytes} 是**存储实测值**（不是库里的 {@code size_bytes}）：
     * 两者不一致时以实际能为响应写多少为准，避免 `Content-Length` 与实际字节数不符导致客户端挂起。
     *
     * @param meta      元数据
     * @param stream    内容流（**调用方负责关闭**）
     * @param sizeBytes 实际字节数
     */
    public record AttachmentContent(Attachment meta, InputStream stream, long sizeBytes) {
    }
}
