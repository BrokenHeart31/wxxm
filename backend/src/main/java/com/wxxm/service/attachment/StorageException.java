package com.wxxm.service.attachment;

/**
 * 存储层异常的**唯一基类**（`T-P317` / `ADR-0067`）。
 *
 * <p><b>为什么要分类而不是一把 {@code IOException}</b>：抽取前的调用方只能拿到
 * {@code IOException}，于是"文件不存在""根目录不可写""哈希对不上"在 HTTP 层全被收敛成同一个 404。
 * 那不是契约，是**信息丢失**：运维无法从日志区分"用户点了一个已删除的附件"和"磁盘坏了"。
 *
 * <p>五个子类的语义与期望处置：
 *
 * <table border="1">
 *   <caption>失败语义</caption>
 *   <tr><th>子类</th><th>含义</th><th>业务层处置</th></tr>
 *   <tr><td>{@link InvalidKey}</td><td>键为空 / 绝对路径 / 含 {@code ..} / 解析后越界</td>
 *       <td>库里的键是服务端生成的，出现即数据腐坏 → 500（**不**对它做 404 掩盖）</td></tr>
 *   <tr><td>{@link NotFound}</td><td>对象不存在</td><td>下载 404；对账工具计 MISSING_FILE</td></tr>
 *   <tr><td>{@link Integrity}</td><td>实测大小或 SHA-256 与期望不一致</td>
 *       <td>上传 500 + 不入库；对账工具计 SIZE/HASH_MISMATCH</td></tr>
 *   <tr><td>{@link WriteFailed}</td><td>落盘 / 删除失败（权限、占用、磁盘满）</td><td>上传 500 + 事务回滚</td></tr>
 *   <tr><td>{@link Unavailable}</td><td>后端整体不可用（目录不可写 / 未来对象存储连不上）</td>
 *       <td>启动即失败（fail-fast），不在运行期降级</td></tr>
 * </table>
 *
 * <p>**消息里不得出现绝对路径**（可以出现键的相对形态）：异常会进日志，也会被上层拼进
 * `IllegalStateException` 的消息，最终可能出现在排障界面。
 */
public class StorageException extends RuntimeException {

    public StorageException(String message) {
        super(message);
    }

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }

    /** 键非法：空 / 绝对 / 含 `..` / 解析后越界。 */
    public static class InvalidKey extends StorageException {
        public InvalidKey(String message) {
            super(message);
        }
    }

    /** 对象不存在。 */
    public static class NotFound extends StorageException {
        public NotFound(String message) {
            super(message);
        }
    }

    /** 内容与期望不一致（大小或 SHA-256）。 */
    public static class Integrity extends StorageException {
        public Integrity(String message) {
            super(message);
        }
    }

    /** 写入 / 删除失败。 */
    public static class WriteFailed extends StorageException {
        public WriteFailed(String message) {
            super(message);
        }

        public WriteFailed(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** 存储后端整体不可用。 */
    public static class Unavailable extends StorageException {
        public Unavailable(String message) {
            super(message);
        }

        public Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
