package com.wxxm.service.attachment.scan;

import java.io.InputStream;

/**
 * 病毒扫描抽象（`T-P316` / `R49` / `ADR-0069`）。
 *
 * <p><b>唯一职责</b>：把"这段字节有没有恶意内容"变成一个**可判别**的结论，
 * 不负责存储、不负责拒绝、不负责 HTTP。拒绝策略在业务层（`AttachmentService`），
 * 因为"拒绝之后业务怎么表现"是产品语义，不是扫描器语义。
 *
 * <p><b>四条硬约束（实现方必须同时成立）</b>
 * <ol>
 *   <li><b>只有真扫完才能回 {@link ScanStatus#CLEAN}</b>：连接失败、超时、空响应、无法解析、
 *       病毒库未就绪一律不得返回 CLEAN；实现**不得**在异常路径上"降级放行"；</li>
 *   <li><b>流式</b>：只经 {@link InputStream} 读取，不提供 `byte[]` 入口；内存占用与文件大小无关；</li>
 *   <li><b>不关闭传入的流</b>：生命周期归调用方（与 {@code AttachmentStorage} 同一约定）；</li>
 *   <li><b>不隐藏失败语义</b>：服务侧失败（连不上/超时/协议异常）用 {@link ScanResult} 的五值表达；
 *       **上传流本身**读取失败（客户端断流）抛 {@link ScanInputException}，与"扫描服务故障"区分开——
 *       前者是 `400`，后者是 `503`。</li>
 * </ol>
 *
 * <p><b>不在本接口内做的事</b>：缓存扫描结果、异步队列、隔离区。第一版是同步拒收（`ADR-0069`），
 * 加这些能力会引入"待扫描附件"这一持久化状态，与产品决策冲突。
 */
public interface ScanProvider {

    /**
     * 实现标识（稳定值，用于日志与健康检查）。
     *
     * @return {@code clamav} / {@code fake}
     */
    String provider();

    /**
     * 扫描一段内容。
     *
     * <p>实现必须读完整个流（或读到明确的拒绝点）后再返回结论；返回 {@link ScanStatus#CLEAN}
     * 意味着**整段内容**都已被引擎扫描过。
     *
     * @param content      内容流（**不关闭**；由调用方关闭）
     * @param declaredSize 声明字节数（用于与实读字节数对账；<=0 表示未知）
     * @return 扫描结论（永不为 null）
     * @throws ScanInputException 上传流本身读取失败（客户端断流），**不是**扫描服务故障
     */
    ScanResult scan(InputStream content, long declaredSize);

    /**
     * 就绪探测（启动自检 / 排障用，**不得**抛异常）。
     *
     * @return 就绪快照；不可用时 {@code ready=false} 且 {@code detail} 说明原因
     */
    ScanReadiness readiness();
}
