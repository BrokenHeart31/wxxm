package com.wxxm.service.attachment;

import java.io.InputStream;

/**
 * 附件存储抽象（`T-P317` / `R50` / `ADR-0067`）。
 *
 * <p><b>为什么要有这一层</b>：抽取前业务层（{@link AttachmentService}）直接持有本地目录，
 * 用的是 `Path#resolve` + `Files#newInputStream`，于是"附件存在哪"和"附件能不能下"被焊死在一起：
 * 上对象存储要改业务代码，多实例部署则根本不成立（本地盘不共享）。
 * 本接口把**"字节存到哪"**从业务里摘出来，业务只认 {@code storage_key}。
 *
 * <p><b>四条硬约束（实现方必须同时成立）</b>
 * <ol>
 *   <li><b>不暴露物理位置</b>：接口不返回绝对路径、URL、bucket、对象存储内部标识；
 *       {@link #provider()} 只回一个稳定的枚举式名字（当前只有 {@code local}），用于日志与健康检查；</li>
 *   <li><b>键即唯一寻址</b>：{@code storageKey} 是相对键（`att/yyyyMMdd/{sha256}{ext}`），
 *       与实现无关、与操作系统无关；**不得**把 URL 当键，也**不得**用原始文件名构成键；</li>
 *   <li><b>流式</b>：写入与读取都只经 {@link InputStream}，不提供"读成 byte[]"的方法——
 *       一旦提供，调用方就会用它，10MB 上限的保护会随数据量增长而失效；</li>
 *   <li><b>失败语义明确</b>：见 {@link StorageException} 的五个子类；
 *       <b>写入失败不得留下可被当作有效附件的半成品</b>。</li>
 * </ol>
 *
 * <p><b>契约测试</b>：{@code AttachmentStorageContractTest} 是同一套契约，任何新实现
 * （MinIO / S3）都必须先跑通它再谈接入业务。本轮**只交付 local 实现**。
 */
public interface AttachmentStorage {

    /**
     * 实现标识（稳定值，用于日志与健康检查）。
     *
     * @return 当前只有 {@code local}
     */
    String provider();

    /**
     * 写入对象。
     *
     * <p>语义要求：
     * <ul>
     *   <li><b>幂等覆盖</b>：同键同内容重复写入等价于一次写入（内容寻址天然如此）；</li>
     *   <li><b>原子可见</b>：写入过程中不得有其他读者看到半成品；</li>
     *   <li><b>自校验</b>：实现必须**边写边算** SHA-256 与字节数，与入参不一致时拒绝提交并清理临时产物；</li>
     *   <li><b>不采信调用方</b>：{@code expectedSize} 是上限而非承诺，超出即中止，避免磁盘被写满。</li>
     * </ul>
     *
     * @param storageKey      相对键（不可为空、不可绝对、不可含 `..`）
     * @param content         内容流（**由调用方关闭**）
     * @param expectedSize    期望字节数（<=0 视为非法）
     * @param expectedSha256  期望 SHA-256（小写 hex）
     * @return 实际落库的对象元数据
     * @throws StorageException.InvalidKey   键非法（越界 / 空 / 绝对路径）
     * @throws StorageException.Integrity    实际大小或哈希与期望不一致
     * @throws StorageException.WriteFailed  落盘失败（无半成品残留）
     * @throws StorageException.Unavailable  存储后端不可写
     */
    StoredObject store(String storageKey, InputStream content, long expectedSize, String expectedSha256);

    /**
     * 打开对象内容流（**调用方关闭**）。
     *
     * @param storageKey 相对键
     * @return 内容流（不缓冲整文件）
     * @throws StorageException.InvalidKey 键非法
     * @throws StorageException.NotFound   对象不存在
     */
    InputStream open(String storageKey);

    /**
     * 对象是否存在。
     *
     * @param storageKey 相对键
     * @return 存在且是常规对象时 true
     * @throws StorageException.InvalidKey 键非法
     */
    boolean exists(String storageKey);

    /**
     * 读取元数据（不读内容）。
     *
     * @param storageKey 相对键
     * @return 元数据
     * @throws StorageException.InvalidKey 键非法
     * @throws StorageException.NotFound   对象不存在
     */
    StorageMetadata stat(String storageKey);

    /**
     * 删除对象（**幂等**：不存在视为成功）。
     *
     * <p>注意：本方法只删**存储对象**，不碰数据库行。附件的逻辑删除属业务层职责
     * （当前系统**没有**附件删除端点，见 `docs/design/29-attachment-storage-abstraction.md §2.6`）。
     *
     * @param storageKey 相对键
     * @throws StorageException.InvalidKey 键非法
     * @throws StorageException.WriteFailed 删除失败（权限 / 占用）
     */
    void delete(String storageKey);

    /**
     * 启动自检：后端可用即返回，不可用即抛异常（**不降级**）。
     *
     * <p>本地实现会建目录并做一次"写一个临时文件再删"的探针：
     * `Files#isWritable` 在 Windows 上会因 ACL / 句柄误报，只有真写一次才可信。
     *
     * @throws StorageException.Unavailable 后端不可用
     */
    void verifyAvailable();
}
